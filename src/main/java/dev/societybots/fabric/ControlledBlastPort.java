package dev.societybots.fabric;

import dev.societybots.core.ControlledBlast;
import dev.societybots.core.ExcavationPlan.Point;
import java.util.*;
import net.minecraft.block.Blocks;
import net.minecraft.block.LeverBlock;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.TntEntity;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.*;
import net.minecraft.world.RaycastContext;

/** Survival item use and a prepared, unpowered redstone circuit. The human walks; this port never moves them.
 * Vanilla TNT ticking/explosions and companion protection hooks retain ownership of detonation and drops. */
final class ControlledBlastPort implements ControlledBlast.Port {
 static final double RETREAT = 16;
 private final ServerWorld world;
 private final UUID issuer;
 private final BlockPos lever;
 private final long epoch;
 private final Set<BlockPos> placed = new LinkedHashSet<>();
 private final Set<UUID> priorDrops = new HashSet<>();
 private final Set<BlockPos> observedPriming = new HashSet<>();
 private final Map<UUID,TntEntity> primed = new HashMap<>();
 private boolean triggered;
 private long ignition = -1;

 ControlledBlastPort(ServerPlayerEntity actor, BlockPos lever) {
  world=actor.getServerWorld();issuer=actor.getUuid();this.lever=lever.toImmutable();
  epoch=TerritoryTransferCleanup.bindingEpoch(world);
  if(!validLever())throw new IllegalArgumentException("loaded, authorized, unpowered lever required");
 }
 private ServerPlayerEntity actor() {
  var p=world.getServer().getPlayerManager().getPlayer(issuer);
  return LiveHiring.human(p)&&p.isAlive()&&p.getServerWorld()==world&&!p.isCreative()&&!p.isSpectator()?p:null;
 }
 static BlockPos block(Point p){return new BlockPos(p.x(),p.y(),p.z());}
 private boolean allowed(BlockPos p) {
  return WorkWalk.loaded(world,p)&&!TerritoryTransferCleanup.invalidatedBinding(world,issuer,p,epoch)
   &&LandAuthority.mayDoExplicitWork(world,issuer,p)&&!BlueprintProjects.reserved(world,p);
 }
 public boolean land(Point p){return allowed(block(p));}
 private boolean validLever(){return allowed(lever)&&world.getBlockState(lever).isOf(Blocks.LEVER)&&!world.getBlockState(lever).get(LeverBlock.POWERED);}
 public boolean survivalConsumables(int count) {
  var p=actor();if(p==null||count<1||count>4||!validLever())return false;
  int held=0;for(int i=0;i<36;i++)if(p.getInventory().getStack(i).isOf(Items.TNT)&&!p.getInventory().getStack(i).hasNbt())held+=p.getInventory().getStack(i).getCount();
  return held>=Math.max(0,count-placed.size());
 }
 private BlockHitResult visible(ServerPlayerEntity p,BlockPos target) {
  if(!allowed(target)||!target.isWithinDistance(p.getEyePos(),4.5))return null;
  var hit=world.raycast(new RaycastContext(p.getEyePos(),Vec3d.ofCenter(target),RaycastContext.ShapeType.OUTLINE,RaycastContext.FluidHandling.ANY,p));
  return hit.getType()==HitResult.Type.BLOCK&&hit.getBlockPos().equals(target)?hit:null;
 }
 public boolean place(List<Point> points) {
  var p=actor();if(p==null||points.isEmpty()||points.size()>4||!validLever())return false;
  for(var point:points) {
   var pos=block(point);
   if(placed.contains(pos)) {if(!world.getBlockState(pos).isOf(Blocks.TNT))return false;continue;}
   if(!ControlledBlast.inset(point,this::land)||!allowed(pos.down())||!world.getBlockState(pos).isAir()
     ||!world.getFluidState(pos).isEmpty()||world.isReceivingRedstonePower(pos)
     ||!world.getBlockState(pos.down()).isFullCube(world,pos.down())
     ||!world.getOtherEntities(null,new Box(pos),e->e instanceof LivingEntity||e instanceof TntEntity).isEmpty())return false;
   // Keep placement away from existing explosives, fire and lava, including across the batch.
   for(var near:BlockPos.iterate(pos.add(-6,-2,-6),pos.add(6,2,6))) {
    if(!WorkWalk.loaded(world,near))return false;
    var state=world.getBlockState(near);
    if(state.isOf(Blocks.FIRE)||state.isOf(Blocks.SOUL_FIRE)||state.isOf(Blocks.LAVA)
      ||state.isOf(Blocks.TNT)&&!placed.contains(near))return false;
   }
   var hit=visible(p,pos.down());if(hit==null||hit.getSide()!=Direction.UP)return false;
   int slot=-1;for(int i=0;i<36;i++)if(p.getInventory().getStack(i).isOf(Items.TNT)&&!p.getInventory().getStack(i).hasNbt()){slot=i;break;}
   if(slot<0)return false;
   // Move the actual stack through the vanilla inventory API, retaining the selected slot afterward.
   int selected=p.getInventory().selectedSlot;p.getInventory().swapSlotWithHotbar(slot);
   try {
    int before=p.getMainHandStack().getCount();
    p.interactionManager.interactBlock(p,world,p.getMainHandStack(),Hand.MAIN_HAND,hit);
    if(!world.getBlockState(pos).isOf(Blocks.TNT)||p.getMainHandStack().getCount()!=before-1)return false;
    placed.add(pos);
   } finally {p.getInventory().selectedSlot=selected;p.getInventory().markDirty();}
  }
  return true;
 }
 public boolean retreated(List<Point> points) {
  if(actor()==null||!allowed(lever))return false;
  for(var point:points) {
   var pos=block(point);
   if(pos.isWithinDistance(Vec3d.ofCenter(lever),RETREAT+1)
      ||!world.getOtherEntities(null,new Box(pos).expand(RETREAT),e->e instanceof LivingEntity&&e.isAlive()).isEmpty())return false;
  }
  return true;
 }
 public boolean detonate(List<Point> points) {
  var p=actor();if(p==null||!retreated(points))return false;
  if(triggered)return observedPriming(points);
  if(!validLever())return false;
  var hit=visible(p,lever);if(hit==null)return false;
  for(var point:points)for(var drop:world.getEntitiesByClass(ItemEntity.class,new Box(block(point)).expand(8),e->true))priorDrops.add(drop.getUuid());
  // Lever interaction is vanilla redstone ignition: no forced explosion, priming, or protection bypass.
  p.interactionManager.interactBlock(p,world,p.getMainHandStack(),Hand.MAIN_HAND,hit);
  if(!world.getBlockState(lever).isOf(Blocks.LEVER)||!world.getBlockState(lever).get(LeverBlock.POWERED))return false;
  triggered=true;ignition=world.getTime();return observedPriming(points);
 }
 private boolean observedPriming(List<Point> points) {
  for(var point:points) {
   var pos=block(point);
   var entities=world.getEntitiesByClass(TntEntity.class,new Box(pos).expand(2),Entity::isAlive);
   if(!world.getBlockState(pos).isOf(Blocks.TNT)&&!entities.isEmpty()) {
    observedPriming.add(pos);for(var tnt:entities)primed.put(tnt.getUuid(),tnt);
   }
  }
  return points.stream().allMatch(p->observedPriming.contains(block(p))&&!world.getBlockState(block(p)).isOf(Blocks.TNT));
 }
 public boolean cleared(List<Point> points) {
  return clear(points,false);
 }
 boolean abandonedClearance(List<Point> points) {return clear(points,true);}
 private boolean clear(List<Point> points,boolean abandoned) {
  var p=actor();if(p==null||!abandoned&&!triggered||triggered&&world.getTime()-ignition<100)return false;
  // Wait for vanilla fuses; never delete a primed entity to claim completion.
  for(var entry:primed.entrySet()) {
   if(world.getEntity(entry.getKey()) instanceof TntEntity reloaded)entry.setValue(reloaded);
   var entity=entry.getValue();
   if(entity.isAlive()||entity.getRemovalReason()!=Entity.RemovalReason.DISCARDED&&entity.getRemovalReason()!=Entity.RemovalReason.KILLED)return false;
  }
  for(var point:points) {
   var pos=block(point);
   for(int x=(pos.getX()-16)>>4;x<=(pos.getX()+16)>>4;x++)for(int z=(pos.getZ()-16)>>4;z<=(pos.getZ()+16)>>4;z++)
    if(!world.getChunkManager().isChunkLoaded(x,z))return false;
   if(!world.getEntitiesByClass(TntEntity.class,new Box(pos).expand(16),e->true).isEmpty())return false;
  }
  boolean clear=true;
  for(var pos:placed) {
   if(!allowed(pos))return false;
   if(world.getBlockState(pos).isOf(Blocks.TNT)) {
    if(visible(p,pos)!=null&&BlueprintProjects.throttle(world,true,1))p.interactionManager.tryBreakBlock(pos);
    clear=false;
   }
   for(var drop:world.getEntitiesByClass(ItemEntity.class,new Box(pos).expand(8),e->!priorDrops.contains(e.getUuid()))) {
    if(allowed(drop.getBlockPos())&&drop.squaredDistanceTo(p)<=4)drop.onPlayerCollision(p);
    if(drop.isAlive())clear=false;
   }
  }
  if(clear){placed.clear();priorDrops.clear();observedPriming.clear();primed.clear();triggered=false;ignition=-1;}
  return clear;
 }
}
