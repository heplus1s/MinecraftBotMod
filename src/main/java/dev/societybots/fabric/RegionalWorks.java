package dev.societybots.fabric;

import dev.societybots.core.*;
import dev.societybots.core.ExcavationPlan.*;
import dev.societybots.militia.*;
import java.util.*;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.block.*;
import net.minecraft.entity.*;
import net.minecraft.inventory.*;
import net.minecraft.item.*;
import net.minecraft.nbt.*;
import net.minecraft.registry.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.*;
import net.minecraft.world.PersistentState;

/** Durable top-down regional jobs. World mutations only use actual worker tools, stock and cargo. */
public final class RegionalWorks extends PersistentState {
 private static final String KEY="societybots_regional_works";
 static final class Job {
  final UUID id,owner;final BlockPos supply,dump;final ExcavationPlan plan;
  final Map<UUID,UUID> workers=new LinkedHashMap<>();
  final LinkedHashSet<BlockPos> seals=new LinkedHashSet<>();
  final LinkedHashSet<BlockPos> pickups=new LinkedHashSet<>();
  final Map<UUID,Runtime> live=new HashMap<>();
  int surveyed;long epoch;boolean cancelled;
  Job(UUID id,UUID owner,BlockPos supply,BlockPos dump,ExcavationPlan plan) {this.id=id;this.owner=owner;this.supply=supply;this.dump=dump;this.plan=plan;}
 }
 private static final class Runtime { WorkWalk walk;BlockPos target;int index=-1;float progress;BlockState expected;boolean hauling;long leaseUntil; }
 private final Map<UUID,Job> jobs=new LinkedHashMap<>();
 private static RegionalWorks get(ServerWorld w){return w.getPersistentStateManager().getOrCreate(RegionalWorks::read,RegionalWorks::new,KEY);}
 public static boolean assigned(MinecraftServer server,UUID worker) {
  if(server==null||worker==null)return false;
  for(var world:server.getWorlds()) for(var j:get(world).jobs.values())if(!j.cancelled&&j.workers.containsKey(worker))return true;return false;
 }
 public static boolean mayTraverse(ServerWorld world,UUID worker,BlockPos point){
  for(var job:get(world).jobs.values())if(!job.cancelled&&job.workers.containsKey(worker)&&LightUnitEconomy.ownedBy(world.getServer(),worker,job.owner)&&allowed(world,job,point))return true;return false;
 }
 static void install() {
  ServerTickEvents.END_SERVER_TICK.register(server->{for(var world:server.getWorlds())get(world).tick(world);});
 }
 static UUID start(ServerPlayerEntity owner,List<UUID> workers,Bounds bounds,Set<String> whitelist,BlockPos supply,BlockPos dump) {
  if(!LiveHiring.human(owner)||workers.isEmpty()||workers.size()>32||new HashSet<>(workers).size()!=workers.size())throw new IllegalArgumentException("1–32 distinct owned workers required");
  var w=owner.getServerWorld();var state=get(w);var plan=new ExcavationPlan(bounds,whitelist,new BitSet());
  if(state.jobs.size()>=24)throw new IllegalArgumentException("regional project slots occupied");
  Predicate<BlockPos> permit=p->LandAuthority.mayDoExplicitWork(w,owner.getUuid(),p);
  if(!LightWork.containerAvailable(w,supply,permit)||!LightWork.containerAvailable(w,dump,permit))throw new IllegalArgumentException("loaded authorized supply and dump required");
  var signed=StaffEconomy.read(owner);var j=new Job(UUID.randomUUID(),owner.getUuid(),supply,dump,plan);
  j.epoch=TerritoryTransferCleanup.bindingEpoch(w);
  for(var id:workers) {
   var actor=w.getEntity(id);if(actor==null) actor=w.getServer().getPlayerManager().getPlayer(id);
   if(assigned(w.getServer(),id)||BlueprintProjects.crewAssigned(w,id)||BlueprintProjects.explicitBusy(w.getServer(),id))throw new IllegalArgumentException("worker busy");
   if(actor instanceof ServerPlayerEntity bot) {
    var contract=signed.civilianWork(id);
    if(contract==null||SocietyBotsMod.ordinaryStamp(bot)==null||bot.getServerWorld()!=w)throw new IllegalArgumentException("current civilian contract required");
    j.workers.put(id,contract.contract());IndependentAutonomy.playerOrder(bot);
   } else if(actor instanceof LightUnitEntity light && light.blueprintAvailable(owner.getUuid())) j.workers.put(id,owner.getUuid());
   else throw new IllegalArgumentException("idle owned light worker or signed Bot required");
  }
  // Reject overlapping work orders before any item or block changes.
  for(var other:state.jobs.values())if(intersects(bounds,other.plan.bounds()))throw new IllegalArgumentException("regional work overlap");
  state.jobs.put(j.id,j);state.markDirty();return j.id;
 }
 private static boolean intersects(Bounds a,Bounds b) {return a.min().x()<=b.max().x()&&a.max().x()>=b.min().x()&&a.min().y()<=b.max().y()&&a.max().y()>=b.min().y()&&a.min().z()<=b.max().z()&&a.max().z()>=b.min().z();}
 static boolean cancel(ServerPlayerEntity owner,String prefix) {
  var state=get(owner.getServerWorld());var matches=state.jobs.values().stream().filter(j->j.owner.equals(owner.getUuid())&&j.id.toString().startsWith(prefix)).toList();
  if(matches.size()!=1)return false;var job=matches.get(0);job.live.values().forEach(r->{if(r.walk!=null)r.walk.stop();});state.jobs.remove(job.id);state.markDirty();return true;
 }
 private static BlockPos block(Point p){return new BlockPos(p.x(),p.y(),p.z());}
 private static boolean allowed(ServerWorld w,Job j,BlockPos p){return !TerritoryTransferCleanup.invalidatedBinding(w,j.owner,p,j.epoch)&&LandAuthority.mayDoExplicitWork(w,j.owner,p);}
 private void tick(ServerWorld w) {
  int surveyBudget=128;
  for(var job:List.copyOf(jobs.values())) {
   var owner=w.getServer().getPlayerManager().getPlayer(job.owner);
   if(job.cancelled||!LiveHiring.human(owner)||owner.getServerWorld()!=w) { stop(job);continue; }
   if(!allowed(w,job,job.supply)||!allowed(w,job,job.dump)){stop(job);continue;}
   // Seal survey is a DAG barrier: no worker digs before the whole bounded survey is complete.
   while(job.surveyed<job.plan.size()&&surveyBudget>0) {
    var p=block(job.plan.point(job.surveyed));if(!allowed(w,job,p)||!scanSeals(w,job,p))break;
    job.surveyed++;surveyBudget--;markDirty();
   }
   if(job.surveyed<job.plan.size())continue;
   var contracts=StaffEconomy.read(owner);
   for(var id:job.workers.keySet()) {
    var bot=w.getServer().getPlayerManager().getPlayer(id);
    if(bot!=null&&SocietyBotsMod.ordinaryStamp(bot)!=null) botTick(w,job,bot,contracts);
   }
   if(job.plan.queue().first()>=job.plan.size()&&job.seals.isEmpty()&&allUnloaded(w,job)) {stop(job);jobs.remove(job.id);markDirty();}
  }
 }
 private static boolean scanSeals(ServerWorld w,Job j,BlockPos p) {
  if(BlueprintProjects.reserved(w,p))return false;
  var state=w.getBlockState(p);
  if(!j.plan.whitelist().isEmpty()&&!j.plan.whitelist().contains(Registries.BLOCK.getId(state.getBlock()).toString()))return true;
  for(var direction:Direction.values()) {
   var adjacent=p.offset(direction);if(!WorkWalk.loaded(w,adjacent)||!allowed(w,j,adjacent))return false;
   if(!w.getFluidState(adjacent).isEmpty()) j.seals.add(adjacent.toImmutable());
  }
  if(!state.getFluidState().isEmpty())j.seals.add(p);return true;
 }
 private static void stop(Job j){j.live.values().forEach(r->{if(r.walk!=null){r.walk.stop();r.walk=null;}r.progress=0;});}
 private static boolean allUnloaded(ServerWorld w,Job j) {
  if(!j.pickups.isEmpty())return false;
  for(var id:j.workers.keySet()) {
   var e=w.getEntity(id);if(e==null)return false;
   if(e instanceof LightUnitEntity light&&!empty(light.engineeringCargo()))return false;
   if(e instanceof ServerPlayerEntity bot&&!emptyCargo(bot.getInventory()))return false;
  }
  return true;
 }
 private static boolean empty(Inventory inv){for(int i=0;i<inv.size();i++)if(!inv.getStack(i).isEmpty())return false;return true;}
 private static boolean cargo(ItemStack s){return !s.isEmpty()&&!(s.getItem() instanceof ToolItem)&&!s.isFood();}
 private static boolean emptyCargo(Inventory inv){int reserve=16;for(int i=0;i<Math.min(36,inv.size());i++){var stack=inv.getStack(i);if(!cargo(stack))continue;if(stack.isOf(Items.COBBLESTONE)&&stack.getCount()<=reserve){reserve-=stack.getCount();continue;}return false;}return true;}
 private static void unloadBot(ServerWorld w,Job j,ServerPlayerEntity bot) {
  int reserve=16;for(int i=0;i<36;i++){var stack=bot.getInventory().getStack(i);if(!cargo(stack))continue;
   int keep=stack.isOf(Items.COBBLESTONE)?Math.min(reserve,stack.getCount()):0;reserve-=keep;
   if(keep==0)LightWork.put(w,j.dump,p->allowed(w,j,p),stack);
   else if(stack.getCount()>keep){var transfer=stack.split(stack.getCount()-keep);LightWork.put(w,j.dump,p->allowed(w,j,p),transfer);stack.increment(transfer.getCount());}
  }bot.getInventory().markDirty();
 }
 private static boolean full(Inventory inv){for(int i=0;i<Math.min(36,inv.size());i++)if(inv.getStack(i).isEmpty())return false;return true;}
 private BlockPos next(ServerWorld w,Job j,UUID worker) {
  var r=j.live.computeIfAbsent(worker,k->new Runtime());
  if(j.seals.removeIf(p->WorkWalk.loaded(w,p)&&w.getFluidState(p).isEmpty()))markDirty();
  if(!j.seals.isEmpty())return j.seals.iterator().next();
  if(r.index>=0&&r.leaseUntil<w.getTime()){r.index=-1;r.progress=0;}
  var candidates=j.plan.queue().candidates();
  if(r.index>=0&&j.plan.queue().ready(r.index)) candidates=List.of(r.index);
  for(int index:candidates) {
   var p=block(j.plan.point(index));if(!allowed(w,j,p))continue;
   var s=w.getBlockState(p);
   String kind=Registries.BLOCK.getId(s.getBlock()).toString();
   if(s.isAir()||!j.plan.whitelist().isEmpty()&&!j.plan.whitelist().contains(kind)){j.plan.queue().complete(index);markDirty();continue;}
   if(!j.plan.mayDig(kind,s.isAir(),!s.getFluidState().isEmpty(),s.hasBlockEntity()||s.getHardness(w,p)<0||BlueprintProjects.reserved(w,p))){
    if(!s.hasBlockEntity()&&s.getHardness(w,p)>=0&&!s.getFluidState().isEmpty()){j.seals.add(p);markDirty();return p;}continue;
   }
   if(j.live.entrySet().stream().anyMatch(e->!e.getKey().equals(worker)&&e.getValue().index==index&&e.getValue().leaseUntil>=w.getTime()))continue;
   if(!scanSeals(w,j,p))return null;
   if(!j.seals.isEmpty()){markDirty();return j.seals.iterator().next();}
   r.index=index;r.leaseUntil=w.getTime()+100;return p;
  }
  return null;
 }
 private static boolean safeDig(ServerWorld w,Job j,BlockPos p,Entity actor) {
  if(!visible(w,actor,p)||!allowed(w,j,p)||w.getBlockState(p).hasBlockEntity()||w.getBlockState(p).getHardness(w,p)<0||!w.getFluidState(p).isEmpty())return false;
  for(var d:Direction.values()) {var n=p.offset(d);if(!WorkWalk.loaded(w,n)||!w.getFluidState(n).isEmpty())return false;}
  // Never remove any actor's footing or trigger a gravity collapse onto workers.
  if(!w.getOtherEntities(null,new Box(p).stretch(0,2,0),Entity::isAlive).isEmpty())return false;
  return !(w.getBlockState(p.up()).getBlock() instanceof FallingBlock)&&!p.equals(actor.getBlockPos().down());
 }
 private static boolean visible(ServerWorld w,Entity actor,BlockPos point) {
  return visible(w,actor,actor.getEyePos(),point);
 }
 private static boolean visible(ServerWorld w,Entity actor,Vec3d eye,BlockPos point) {
  if(!point.isWithinDistance(eye,4.5))return false;
  var hit=w.raycast(new net.minecraft.world.RaycastContext(eye,Vec3d.ofCenter(point),net.minecraft.world.RaycastContext.ShapeType.OUTLINE,net.minecraft.world.RaycastContext.FluidHandling.ANY,actor));
  return hit.getType()==net.minecraft.util.hit.HitResult.Type.BLOCK&&hit.getBlockPos().equals(point);
 }
 private static BlockPos digFooting(ServerWorld w,Job j,BlockPos target,Entity actor) {
  return digFooting(target,actor.getPos(),feet->{
   if(!WalkTerrain.standable(w,feet)||!allowed(w,j,feet)||!allowed(w,j,feet.up())||!allowed(w,j,feet.down()))return false;
   double floor=WalkTerrain.floorY(w,feet),half=actor.getWidth()/2.0;
   var body=new Box(feet.getX()+.5-half,floor,feet.getZ()+.5-half,feet.getX()+.5+half,floor+actor.getHeight(),feet.getZ()+.5+half);
   var eye=new Vec3d(feet.getX()+.5,floor+actor.getEyeY()-actor.getY(),feet.getZ()+.5);
   return !body.intersects(new Box(target).stretch(0,2,0))&&w.getOtherEntities(actor,body,Entity::isAlive).isEmpty()&&visible(w,actor,eye,target);
  });
 }
 /** Bounded interaction stands, preferring face neighbors; never stand over the block being dug. */
 static BlockPos digFooting(BlockPos target,Vec3d actor,Predicate<BlockPos> usable) {
  BlockPos best=null;int horizontal=Integer.MAX_VALUE;double distance=Double.POSITIVE_INFINITY;
  for(var feet:BlockPos.iterate(target.add(-3,-2,-3),target.add(3,3,3))) {
   int dx=feet.getX()-target.getX(),dz=feet.getZ()-target.getZ(),offset=dx*dx+dz*dz;
   if(offset==0||offset>horizontal||!usable.test(feet))continue;
   double candidate=feet.getSquaredDistance(actor);
   if(offset<horizontal||candidate<distance){best=feet.toImmutable();horizontal=offset;distance=candidate;}
  }
  return best;
 }
 private static int toolSlot(Inventory inv,BlockState s) {
  for(int i=0;i<Math.min(36,inv.size());i++) {var stack=inv.getStack(i);if(stack.getItem() instanceof PickaxeItem&&(!s.isToolRequired()||stack.isSuitableFor(s))&&(!stack.isDamageable()||stack.getDamage()<stack.getMaxDamage()-1))return i;}return -1;
 }
 private static int sealSlot(Inventory inv){for(int i=0;i<Math.min(36,inv.size());i++)if(inv.getStack(i).isOf(Items.COBBLESTONE)&&!inv.getStack(i).hasNbt())return i;return -1;}
 private void botTick(ServerWorld w,Job j,ServerPlayerEntity bot,StaffEconomy.Snapshot contracts) {
  var signed=contracts.civilianWork(bot.getUuid());var r=j.live.computeIfAbsent(bot.getUuid(),k->new Runtime());
  if(LiveRedemption.locked(w.getServer(),bot.getUuid())||signed==null||!signed.contract().equals(j.workers.get(bot.getUuid()))||AdvancedPriorities.survival(bot)
    ||ResidentSurvival.busy(w.getServer(),bot.getUuid())||signed.role().contract()==Employment.Scheme.WAGED&&Math.floorMod(w.getTimeOfDay(),24000)>=WorkShifts.NIGHT_START) {if(r.walk!=null)r.walk.stop();r.walk=null;return;}
  // Retain tools/food/seal stock. Every other stack travels physically to the designated dump.
  boolean done=j.plan.queue().first()>=j.plan.size()&&j.seals.isEmpty();
  if(full(bot.getInventory())||done&&!emptyCargo(bot.getInventory())) {
   if(!walk(bot,r,j.dump))return;
   unloadBot(w,j,bot);return;
  }
  if(!j.pickups.isEmpty()) {
   var area=j.pickups.iterator().next();if(!allowed(w,j,area))return;
   var drops=w.getEntitiesByClass(ItemEntity.class,new Box(area).expand(2),e->e.isAlive()&&!e.getStack().isEmpty());
   if(drops.isEmpty()){j.pickups.remove(area);markDirty();}else{
    var target=drops.get(0).getBlockPos();if(r.walk==null||!target.equals(r.target)){if(r.walk!=null)r.walk.stop();r.walk=WorkWalk.toPoint(bot,target).orElse(null);r.target=target;}
    if(r.walk!=null&&r.walk.tick()!=WorkWalk.Result.MOVING){r.walk.stop();r.walk=null;}return;
   }
  }
  BlockPos p=next(w,j,bot.getUuid());if(p==null)return;
  boolean seal=j.seals.contains(p);int slot=seal?sealSlot(bot.getInventory()):toolSlot(bot.getInventory(),w.getBlockState(p));
  if(slot<0) {
   if(!walk(bot,r,j.supply))return;
   ItemStack stock=LightWork.take(w,j.supply,n->allowed(w,j,n),s->seal?s.isOf(Items.COBBLESTONE)&&!s.hasNbt():s.getItem() instanceof PickaxeItem&&(!w.getBlockState(p).isToolRequired()||s.isSuitableFor(w.getBlockState(p))),seal?16:1);
   if(!stock.isEmpty()){bot.getInventory().insertStack(stock);if(!stock.isEmpty())LightWork.put(w,j.supply,n->allowed(w,j,n),stock);}return;
  }
  if(seal){if(!walk(bot,r,p))return;}else if(!walkDig(w,j,bot,r,p))return;
  LiveWork.equip(bot,slot);var held=bot.getMainHandStack();
  if(seal){seal(w,j,p,held,bot);return;}
  var s=w.getBlockState(p);if(!safeDig(w,j,p,bot)||!j.plan.queue().ready(r.index)||s.isToolRequired()&&!held.isSuitableFor(s)){r.progress=0;return;}
  if(r.expected!=s){r.expected=s;r.progress=0;}r.progress+=s.calcBlockBreakingDelta(bot,w,p);
  if(r.progress>=1&&BlueprintProjects.throttle(w,true,1)&&bot.interactionManager.tryBreakBlock(p)) {j.plan.queue().complete(r.index);j.pickups.add(p);r.index=-1;r.progress=0;markDirty();}
 }
 private static boolean walk(ServerPlayerEntity bot,Runtime r,BlockPos target) {
  if(target.isWithinDistance(bot.getEyePos(),3.5)) {if(r.walk!=null)r.walk.stop();r.walk=null;return true;}
  if(r.walk==null||!target.equals(r.target)){if(r.walk!=null)r.walk.stop();r.walk=WorkWalk.toInteraction(bot,target).orElse(null);r.target=target;}
  if(r.walk!=null&&r.walk.tick()!=WorkWalk.Result.MOVING){r.walk.stop();r.walk=null;}return false;
 }
 private static boolean walkDig(ServerWorld w,Job j,ServerPlayerEntity bot,Runtime r,BlockPos target) {
  var feet=digFooting(w,j,target,bot);
  if(feet==null){if(r.walk!=null)r.walk.stop();r.walk=null;r.progress=0;return false;}
  if(r.walk==null||!feet.equals(r.target)){if(r.walk!=null)r.walk.stop();r.walk=WorkWalk.toExactPoint(bot,feet,.18).orElse(null);r.target=feet;}
  if(r.walk==null)return false;
  var result=r.walk.tick();if(result==WorkWalk.Result.MOVING)return false;
  r.walk.stop();r.walk=null;return result==WorkWalk.Result.REACHED;
 }
 private void seal(ServerWorld w,Job j,BlockPos p,ItemStack stack,Entity actor) {
  if(!allowed(w,j,p)||!j.seals.contains(p))return;
  if(w.getFluidState(p).isEmpty()){j.seals.remove(p);markDirty();return;}
  if(!visible(w,actor,p)||!stack.isOf(Items.COBBLESTONE)||stack.hasNbt()||!p.isWithinDistance(actor.getEyePos(),3.5)||!w.getOtherEntities(null,new Box(p),Entity::isAlive).isEmpty()||!BlueprintProjects.throttle(w,false,1))return;
  if(!(w.getBlockState(p).getBlock() instanceof FluidBlock)||w.getBlockState(p).hasBlockEntity())return;
  boolean supported=false;for(var direction:Direction.values()){var neighbor=p.offset(direction);if(WorkWalk.loaded(w,neighbor)&&w.getBlockState(neighbor).isFullCube(w,neighbor)){supported=true;break;}}
  if(!supported)return;
  if(w.setBlockState(p,Blocks.COBBLESTONE.getDefaultState(),3)){stack.decrement(1);j.seals.remove(p);markDirty();}
 }
 /** Called within the light worker's paid/owned work loop so it shares food and recovery checks. */
 public static boolean lightTick(ServerWorld w,LightUnitEntity light,UUID owner) {
  var state=get(w);var j=state.jobs.values().stream().filter(x->!x.cancelled&&x.workers.containsKey(light.unitId())&&x.owner.equals(owner)).findFirst().orElse(null);if(j==null)return false;
  if(!LightUnitEconomy.ownedBy(w.getServer(),light.unitId(),owner)||!allowed(w,j,j.supply)||j.surveyed<j.plan.size()||!light.engineeringReady())return true;
  var runtime=j.live.computeIfAbsent(light.unitId(),k->new Runtime());
  var inv=light.engineeringCargo();boolean done=j.plan.queue().first()>=j.plan.size()&&j.seals.isEmpty();
  if(full(inv)||done&&!empty(inv))runtime.hauling=true;
  if(runtime.hauling) {
   if(light.engineeringApproach(w,j.dump)){for(int i=0;i<inv.size();i++)LightWork.put(w,j.dump,p->allowed(w,j,p),inv.getStack(i));if(empty(inv))runtime.hauling=false;}return true;
  }
  var p=state.next(w,j,light.unitId());if(p==null)return true;boolean seal=j.seals.contains(p);var tools=light.engineeringSupplies();int slot=seal?sealSlot(tools):toolSlot(tools,w.getBlockState(p));
  if(slot<0){if(light.engineeringApproach(w,j.supply)) {var stock=LightWork.take(w,j.supply,n->allowed(w,j,n),s->seal?s.isOf(Items.COBBLESTONE)&&!s.hasNbt():s.getItem() instanceof PickaxeItem&&(!w.getBlockState(p).isToolRequired()||s.isSuitableFor(w.getBlockState(p))),seal?16:1);var remainder=tools.addStack(stock);if(!remainder.isEmpty())LightWork.put(w,j.supply,n->allowed(w,j,n),remainder);}return true;}
  if(seal){if(!light.engineeringApproach(w,p))return true;}else{
   var feet=digFooting(w,j,p,light);if(feet==null){runtime.progress=0;light.engineeringPause();return true;}
   if(!light.engineeringApproachFooting(w,feet))return true;
  }
  var tool=tools.getStack(slot);
  if(seal){state.seal(w,j,p,tool,light);return true;}
  var r=j.live.get(light.unitId());var s=w.getBlockState(p);
  if(!safeDig(w,j,p,light)||!j.plan.queue().ready(r.index)||s.isToolRequired()&&!tool.isSuitableFor(s)){r.progress=0;return true;}
  if(r.expected!=s){r.expected=s;r.progress=0;}
  r.progress+=s.getHardness(w,p)==0?1:tool.getMiningSpeedMultiplier(s)/(s.getHardness(w,p)*30);
  if(r.progress<1)return true;
  var loot=Block.getDroppedStacks(s,w,p,null,light,tool);var simulated=new SimpleInventory(inv.size());
  for(int i=0;i<inv.size();i++)simulated.setStack(i,inv.getStack(i).copy());
  for(var stack:loot)if(!simulated.addStack(stack.copy()).isEmpty()){runtime.hauling=true; // Haul even a partly filled inventory when this drop does not fit.
   if(light.engineeringApproach(w,j.dump))for(int i=0;i<inv.size();i++)LightWork.put(w,j.dump,n->allowed(w,j,n),inv.getStack(i));return true;}
  if(BlueprintProjects.throttle(w,true,1)&&w.breakBlock(p,false,light)) {
   for(var stack:loot){var remainder=inv.addStack(stack);if(!remainder.isEmpty())light.dropStack(remainder);}
   s.onStacksDropped(w,p,tool,true);tool.damage(1,light,e->e.sendEquipmentBreakStatus(EquipmentSlot.MAINHAND));light.engineeringSpent();
   j.plan.queue().complete(r.index);r.index=-1;r.progress=0;state.markDirty();
  }
  return true;
 }
 @Override public NbtCompound writeNbt(NbtCompound nbt) {
  var rows=new NbtList();for(var j:jobs.values()) {var r=new NbtCompound();r.putUuid("id",j.id);r.putUuid("owner",j.owner);r.putLong("supply",j.supply.asLong());r.putLong("dump",j.dump.asLong());
   r.putLong("min",block(j.plan.bounds().min()).asLong());r.putLong("max",block(j.plan.bounds().max()).asLong());r.putLongArray("done",j.plan.queue().completed().toLongArray());r.putInt("surveyed",j.surveyed);r.putLong("epoch",j.epoch);
   r.putLongArray("pickups",j.pickups.stream().mapToLong(BlockPos::asLong).toArray());r.putLongArray("seals",j.seals.stream().mapToLong(BlockPos::asLong).toArray());var kinds=new NbtList();j.plan.whitelist().stream().sorted().forEach(k->kinds.add(NbtString.of(k)));r.put("whitelist",kinds);
   var workers=new NbtList();j.workers.forEach((id,contract)->{var row=new NbtCompound();row.putUuid("id",id);row.putUuid("contract",contract);workers.add(row);});r.put("workers",workers);rows.add(r);}
  nbt.put("jobs",rows);return nbt;
 }
 static RegionalWorks read(NbtCompound nbt) {
  var state=new RegionalWorks();var rows=nbt.getList("jobs",10);for(int i=0;i<Math.min(24,rows.size());i++)try{
   var r=rows.getCompound(i);var min=BlockPos.fromLong(r.getLong("min"));var max=BlockPos.fromLong(r.getLong("max"));var kinds=new HashSet<String>();var list=r.getList("whitelist",8);for(int k=0;k<list.size();k++)kinds.add(list.getString(k));
   var plan=new ExcavationPlan(new Bounds(new Point(min.getX(),min.getY(),min.getZ()),new Point(max.getX(),max.getY(),max.getZ())),kinds,BitSet.valueOf(r.getLongArray("done")));
   var j=new Job(r.getUuid("id"),r.getUuid("owner"),BlockPos.fromLong(r.getLong("supply")),BlockPos.fromLong(r.getLong("dump")),plan);j.surveyed=r.getInt("surveyed");j.epoch=r.getLong("epoch");if(j.surveyed<0||j.surveyed>plan.size())throw new IllegalArgumentException("survey");
   for(long p:r.getLongArray("pickups"))j.pickups.add(BlockPos.fromLong(p));for(long p:r.getLongArray("seals"))j.seals.add(BlockPos.fromLong(p));var workers=r.getList("workers",10);if(workers.size()<1||workers.size()>32)throw new IllegalArgumentException("workers");
   for(int k=0;k<workers.size();k++){var row=workers.getCompound(k);j.workers.put(row.getUuid("id"),row.getUuid("contract"));}state.jobs.put(j.id,j);
  }catch(RuntimeException invalid){org.slf4j.LoggerFactory.getLogger("SocietyBots/RegionalWorks").warn("Invalid saved regional work",invalid);}return state;
 }
}
