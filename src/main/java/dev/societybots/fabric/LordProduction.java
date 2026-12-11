package dev.societybots.fabric;

import dev.societybots.core.LordEconomy;
import dev.societybots.militia.*;
import java.util.*;
import net.minecraft.block.*;
import net.minecraft.entity.*;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.item.*;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.*;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.GameRules;

/** Bounded physical production by idle owned light workers; explicit projects and military orders take priority. */
public final class LordProduction {
 private LordProduction() {}
 private static final Map<MinecraftServer,Map<UUID,Job>> JOBS=new WeakHashMap<>();
 private static final class Job {
  final UUID owner;final LordEconomy.Work work;final BlockPos anchor,depot;final long epoch,expires;
  BlockPos target;BlockState expected;float progress;int completed;boolean hauling;
  Job(UUID owner,LordEconomy.Work work,BlockPos anchor,BlockPos depot,long epoch,long expires){this.owner=owner;this.work=work;this.anchor=anchor;this.depot=depot;this.epoch=epoch;this.expires=expires;}
 }
 public static boolean assigned(MinecraftServer server,UUID id){return JOBS.getOrDefault(server,Map.of()).containsKey(id);}
 static List<LightUnitEntity> workers(ServerPlayerEntity lord) {
  return lord.getServerWorld().getEntitiesByClass(LightUnitEntity.class,lord.getBoundingBox().expand(48),
   w->w.productionWorker(lord.getUuid())).stream().sorted(Comparator.comparing(LightUnitEntity::unitId)).limit(12).toList();
 }
 static boolean dispatch(ServerPlayerEntity lord,LightUnitEntity worker,LordEconomy.Work work) {
  var world=lord.getServerWorld();if(!LiveNobility.mayLead(lord.getServer(),lord.getUuid())||!worker.productionAvailable(lord.getUuid())||worker.getWorld()!=world)return false;
  BlockPos depot=null;
  for(var p:BlockPos.iterate(worker.getBlockPos().add(-8,-2,-8),worker.getBlockPos().add(8,2,8)))
   if(LightWork.ownerWorksite(world,lord.getUuid(),p)&&LightWork.containerAvailable(world,p,n->LightWork.ownerWorksite(world,lord.getUuid(),n))){depot=p.toImmutable();break;}
  if(depot==null)return false;
  var job=new Job(lord.getUuid(),work,worker.getBlockPos().toImmutable(),depot,TerritoryTransferCleanup.bindingEpoch(world),world.getTime()+2400);
  worker.engineeringPause();
  job.hauling=!worker.engineeringCargo().isEmpty();
  JOBS.computeIfAbsent(lord.getServer(),s->new HashMap<>()).put(worker.unitId(),job);return true;
 }
 private static boolean allowed(ServerWorld world,LightUnitEntity worker,Job job,BlockPos pos) {
  return LightUnitEconomy.ownedBy(world.getServer(),worker.unitId(),job.owner)
   &&!TerritoryTransferCleanup.invalidatedBinding(world,job.owner,pos,job.epoch)
   &&LightWork.safeNatural(world,worker.unitId(),job.owner,pos);
 }
 private static boolean target(ServerWorld world,LightUnitEntity worker,Job job,BlockPos p) {
  if(!allowed(world,worker,job,p))return false;
  var s=world.getBlockState(p);
  if(s.hasBlockEntity()||!s.getFluidState().isEmpty()||s.getHardness(world,p)<0)return false;
  return switch(job.work) {
   case LUMBER -> LightWork.naturalTarget(world,worker.unitId(),job.owner,p,true);
   case FARMING -> LightWork.ownerWorksite(world,job.owner,p)
    &&LightWork.crop(world,p,n->allowed(world,worker,job,n))==LightWork.Crop.MATURE_WHEAT;
   case MINING -> s.isOf(Blocks.STONE)||s.isOf(Blocks.DEEPSLATE)||s.isIn(BlockTags.COAL_ORES)||s.isIn(BlockTags.IRON_ORES)||s.isIn(BlockTags.COPPER_ORES);
  };
 }
 private static int tool(SimpleInventory tools,BlockState block,LordEconomy.Work work) {
  for(int i=0;i<tools.size();i++) {
   var stack=tools.getStack(i);
   if((work==LordEconomy.Work.MINING?stack.getItem() instanceof PickaxeItem:stack.getItem() instanceof AxeItem)
    &&(!block.isToolRequired()||stack.isSuitableFor(block))&&(!stack.isDamageable()||stack.getDamage()<stack.getMaxDamage()-1))return i;
  }return -1;
 }
 private static boolean fits(SimpleInventory inv,List<ItemStack> loot) {
  var copy=new SimpleInventory(inv.size());for(int i=0;i<inv.size();i++)copy.setStack(i,inv.getStack(i).copy());
  for(var stack:loot)if(!copy.addStack(stack.copy()).isEmpty())return false;return true;
 }
 public static boolean lightTick(ServerWorld world,LightUnitEntity worker,UUID owner) {
  var jobs=JOBS.get(world.getServer());var job=jobs==null?null:jobs.get(worker.unitId());if(job==null)return false;
  if(!Objects.equals(owner,job.owner)||!LightUnitEconomy.ownedBy(world.getServer(),worker.unitId(),owner)
    ||!LiveNobility.mayLead(world.getServer(),owner)||BlueprintProjects.crewAssigned(world,worker.unitId())||RegionalWorks.assigned(world.getServer(),worker.unitId())) {
   jobs.remove(worker.unitId());worker.engineeringPause();return true;
  }
  if(!worker.engineeringReady()||!world.getGameRules().getBoolean(GameRules.DO_TILE_DROPS)||!LightWork.ownerWorksite(world,owner,job.depot)
    ||TerritoryTransferCleanup.invalidatedBinding(world,owner,job.depot,job.epoch)){worker.engineeringPause();return true;}
  var cargo=worker.engineeringCargo();if(job.completed>=8||world.getTime()>=job.expires)job.hauling=true;
  if(job.hauling) {
   if(cargo.isEmpty()){jobs.remove(worker.unitId());worker.engineeringPause();return true;}
   if(worker.engineeringApproach(world,job.depot)) {
    for(int i=0;i<cargo.size();i++)LightWork.put(world,job.depot,p->allowed(world,worker,job,p),cargo.getStack(i));
    LordBusiness.pickup(world,owner,job.depot);
    if(cargo.isEmpty()){jobs.remove(worker.unitId());worker.engineeringPause();}
   }return true;
  }
  if(job.target==null||!target(world,worker,job,job.target)) {
   job.target=null;job.progress=0;
   for(var p:BlockPos.iterate(job.anchor.add(-8,-2,-8),job.anchor.add(8,5,8)))if(target(world,worker,job,p)){job.target=p.toImmutable();break;}
   if(job.target==null){job.hauling=true;worker.engineeringPause();return true;}
  }
  var p=job.target;var state=world.getBlockState(p);var tools=worker.engineeringSupplies();
  int slot=job.work==LordEconomy.Work.FARMING?-1:tool(tools,state,job.work);
  if(slot<0&&job.work!=LordEconomy.Work.FARMING) {
   if(worker.engineeringApproach(world,job.depot)) {
    var stock=LightWork.take(world,job.depot,n->allowed(world,worker,job,n),s->(job.work==LordEconomy.Work.MINING?s.getItem() instanceof PickaxeItem:s.getItem() instanceof AxeItem)
     &&(!state.isToolRequired()||s.isSuitableFor(state))&&(!s.isDamageable()||s.getDamage()<s.getMaxDamage()-1),1);
    var rest=tools.addStack(stock);if(!rest.isEmpty())worker.dropStack(rest);
   }return true;
  }
  if(!worker.engineeringApproach(world,p))return true;
  var hit=world.raycast(new RaycastContext(worker.getEyePos(),Vec3d.ofCenter(p),RaycastContext.ShapeType.OUTLINE,RaycastContext.FluidHandling.ANY,worker));
  if(!p.isWithinDistance(worker.getEyePos(),4.5)||!hit.getBlockPos().equals(p)
   ||!target(world,worker,job,p)||!world.getOtherEntities(worker,new Box(p).stretch(0,2,0),Entity::isAlive).isEmpty()
   ||p.equals(worker.getBlockPos().down())||world.getBlockState(p.up()).getBlock() instanceof FallingBlock){worker.engineeringPause();return true;}
  for(var d:Direction.values())if(!allowed(world,worker,job,p.offset(d))||!world.getFluidState(p.offset(d)).isEmpty()){worker.engineeringPause();return true;}
  var held=slot<0?ItemStack.EMPTY:tools.getStack(slot);
  if(job.expected!=state){job.expected=state;job.progress=0;}
  job.progress+=state.getHardness(world,p)==0?1:held.getMiningSpeedMultiplier(state)/(state.getHardness(world,p)*30);
  if(job.progress<1)return true;
  var loot=Block.getDroppedStacks(state,world,p,null,worker,held);
  if(!fits(cargo,loot)){job.hauling=true;return true;}
  if(!BlueprintProjects.throttle(world,true,1))return true;
  if(world.breakBlock(p,false,worker)) {
   for(var stack:loot){var rest=cargo.addStack(stack);if(!rest.isEmpty())worker.dropStack(rest);}
   state.onStacksDropped(world,p,held,true);
   if(!held.isEmpty())held.damage(1,worker,e->e.sendEquipmentBreakStatus(EquipmentSlot.MAINHAND));
   if(job.work==LordEconomy.Work.FARMING)for(int i=0;i<cargo.size();i++)if(cargo.getStack(i).isOf(Items.WHEAT_SEEDS)) {
    LightWork.sowWheat(world,p,n->allowed(world,worker,job,n),cargo.getStack(i));break;
   }
   worker.engineeringSpent();job.completed++;job.target=null;job.progress=0;
  }
  return true;
 }
}
