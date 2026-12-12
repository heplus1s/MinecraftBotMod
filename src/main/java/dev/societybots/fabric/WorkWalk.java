package dev.societybots.fabric;

import dev.societybots.core.Routes;
import dev.societybots.core.MovementWatchdog;
import dev.societybots.core.WalkPlanning;
import dev.societybots.core.WorkProgress;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.entity.Entity;
import net.minecraft.entity.passive.HorseEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.Direction.Type;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.RaycastContext.FluidHandling;
import net.minecraft.world.RaycastContext.ShapeType;

/** @deprecated Legacy explicit-work adapter. Survival autonomy uses SurvivalWalk / PathGateway. */
@Deprecated
final class WorkWalk {
   private final ServerPlayerEntity bot;
   private final Vec3d observationStart;
   private final ServerWorld world;
   private final BlockPos target;
   private final HorseEntity horse;
   private final boolean point;
   private boolean tolerantPoint;
   private double pointRadius = 0.48;
   private final Vec3d targetFace;
   private final Direction targetSide;
   private final CarpetMotion motion;
   private UUID combatOwner;
   private Predicate<BlockPos> combatGate = var0 -> true;
   private Predicate<BlockPos> movementGate = pos -> true;
   private final long deadline;
   private Routes route;
   private final Set<Routes.Pos> interactionStands;
   private final MovementWatchdog<BlockPos> watchdog = new MovementWatchdog<>();
   private boolean intermediate;
   private boolean detouring;
   private boolean scouting;
   private int recoveries;
   private String reason = "planning";
   private WalkTerrain.Failure failure;
   private Vec3d failurePosition;
   private List<Routes.Node> steps;
   private int next;
   private long movingSince;

   private WorkWalk(ServerPlayerEntity var1, BlockPos var2, CarpetMotion var3, Set<Routes.Pos> var4, boolean var5, HorseEntity var6) {
      this(var1, var2, var3, var4, var5, var6, null, null);
   }

   private WorkWalk(ServerPlayerEntity var1, BlockPos var2, CarpetMotion var3, Set<Routes.Pos> var4, boolean var5, HorseEntity var6, Vec3d var7, Direction var8) {
      this.bot = var1;
      this.observationStart = var1.getPos();
      this.world = var1.getServerWorld();
      this.target = var2.toImmutable();
      this.motion = var3;
      this.point = var5;
      this.tolerantPoint = var5 && var6 == null;
      this.targetFace = var7;
      this.targetSide = var8;
      this.horse = var6;
      this.deadline = this.world.getTime() + 1600L;
      this.interactionStands = new HashSet<>(var4);
      this.planRoute();
   }

   private Routes routeFrom(final BlockPos var1, Set<Routes.Pos> var2) {
      return this.routeFrom(var1, var2, 12);
   }

   private Routes routeFrom(BlockPos from, Set<Routes.Pos> goals, int radius) {
      return WalkRoutes.search(from, goals, radius, pos -> loaded(this.world, pos), this::supportsMove,
         (at, to) -> (at.getY() == to.getY() || this.horse == null) && WalkTerrain.stepClear(this.world, at, to));
   }

   private BlockPos currentCell() {
      Entity mover = this.mover();
      return standingCell(mover, pos -> this.permissionFailure(pos) == null, this::supportsMove);
   }

   private static BlockPos standingCell(ServerPlayerEntity bot) {
      return standingCell(bot, pos -> loaded(bot.getServerWorld(), pos) && LandAuthority.mayTraverse(bot, pos), pos -> standable(bot, pos));
   }

   private static BlockPos flooredCell(Entity mover) {
      return BlockPos.ofFloored(mover.getX(), mover.getY() + 0.5, mover.getZ());
   }

   private static BlockPos standingCell(Entity mover, Predicate<BlockPos> allowed, Predicate<BlockPos> supported) {
      ServerWorld world = (ServerWorld)mover.getWorld();
      return WalkTerrain.standingCell(flooredCell(mover), mover.getBoundingBox(), mover.isOnGround(), allowed, supported,
         pos -> WalkTerrain.touchesFeet(mover.getBoundingBox(), mover.getY(), pos.down(),
            world.getBlockState(pos.down()).getCollisionShape(world, pos.down())));
   }

   private void planRoute() {
      BlockPos from = this.currentCell();
      if (this.scouting) {
         this.intermediate = false;
         this.route = this.routeFrom(from, this.interactionStands, 24);
         this.steps = null;
         return;
      }
      Routes.Pos waypoint = WalkPlanning.segment(node(from).pos(), node(this.target).pos());
      this.intermediate = !waypoint.equals(node(this.target).pos());
      Set<Routes.Pos> goals = new HashSet<>();
      if (this.intermediate) {
         BlockPos center = block(waypoint);
         List<BlockPos> candidates = new ArrayList<>();
         for (BlockPos pos : BlockPos.iterate(center.add(-2, -4, -2), center.add(2, 4, 2))) {
            if (this.supportsMove(pos) && pos.getSquaredDistance(this.target) < from.getSquaredDistance(this.target))
               candidates.add(pos.toImmutable());
         }
         candidates.sort(java.util.Comparator.comparingDouble(pos -> pos.getSquaredDistance(center)));
         candidates.stream().limit(8).forEach(pos -> goals.add(node(pos).pos()));
      } else {
         this.interactionStands.stream().filter(pos -> this.supportsMove(block(pos))).limit(64).forEach(goals::add);
      }
      this.route = goals.isEmpty() ? null : this.routeFrom(from, goals);
      this.steps = null;
   }

   /** Scouts must have a complete usable route, rather than just two standable endpoints. */
   boolean prepareScout() {
      this.scouting = true;
      this.planRoute();
      return WalkRoutes.finish(this.route);
   }

   private static boolean travelRange(ServerPlayerEntity bot, BlockPos target) {
      return WalkPlanning.inRange(node(bot.getBlockPos()).pos(), node(target).pos());
   }

   static Optional<WorkWalk> toInteraction(ServerPlayerEntity var0, BlockPos var1) {
      if (SocietyBotsMod.isRegisteredOrdinary(var0)
         && loaded(var0.getServerWorld(), var1)
         && travelRange(var0, var1)
         && standable(var0, standingCell(var0))) {
         Set var2 = approachStands(var0, var1);
         return var2.isEmpty() ? Optional.empty() : CarpetMotion.open(var0).map(var3 -> new WorkWalk(var0, var1, var3, var2, false, null));
      } else {
         return Optional.empty();
      }
   }

   static Optional<WorkWalk> toFaceInteraction(ServerPlayerEntity var0, BlockPos var1, Vec3d var2, Direction var3) {
      if (SocietyBotsMod.isRegisteredOrdinary(var0)
         && loaded(var0.getServerWorld(), var1)
         && travelRange(var0, var1)
         && standable(var0, standingCell(var0))) {
         Set var4 = approachStands(var0, var1, var2, var3);
         return var4.isEmpty() ? Optional.empty() : CarpetMotion.open(var0).map(var5 -> new WorkWalk(var0, var1, var5, var4, false, null, var2, var3));
      } else {
         return Optional.empty();
      }
   }

   static boolean arrived(BlockPos current, BlockPos target) {
      return dev.societybots.core.WorkProgress.arrived(current.getX(), current.getY(), current.getZ(),
         target.getX(), target.getY(), target.getZ());
   }

   private static Set<Routes.Pos> pointStands(ServerPlayerEntity bot, BlockPos target) {
      Set<Routes.Pos> stands = new HashSet<>();
      for (BlockPos pos : BlockPos.iterate(target.add(-1, -1, -1), target.add(1, 1, 1))) {
         if (standable(bot, pos)) stands.add(node(pos).pos());
      }
      return stands;
   }

   static Optional<WorkWalk> toPoint(ServerPlayerEntity bot, BlockPos target) {
      if (!SocietyBotsMod.isRegisteredOrdinary(bot)
            || !travelRange(bot, target)
            || !standable(bot, standingCell(bot))) return Optional.empty();
      Set<Routes.Pos> stands = pointStands(bot, target);
      return stands.isEmpty() ? Optional.empty()
         : CarpetMotion.open(bot).map(motion -> new WorkWalk(bot, target, motion, stands, true, null));
   }

   static Optional<WorkWalk> toExactPoint(ServerPlayerEntity bot, BlockPos target) {
      return toExactPoint(bot, target, 0.48);
   }

   static Optional<WorkWalk> toExactPoint(ServerPlayerEntity bot, BlockPos target, double radius) {
      if (!(radius > 0 && radius <= 0.48)) throw new IllegalArgumentException("point radius");
      if (!SocietyBotsMod.isRegisteredOrdinary(bot) || !standable(bot, target)
            || !standable(bot, standingCell(bot)) || !travelRange(bot, target))
         return Optional.empty();
      return CarpetMotion.open(bot).map(motion -> {
         WorkWalk walk = new WorkWalk(bot, target, motion, Set.of(node(target).pos()), true, null);
         walk.tolerantPoint = false;
         walk.pointRadius = radius;
         return walk;
      });
   }

   static Optional<WorkWalk> mounted(ServerPlayerEntity var0, HorseEntity var1, BlockPos var2) {
      return SocietyBotsMod.isRegisteredOrdinary(var0)
            && var1 != null
            && var0.getVehicle() == var1
            && var1.getWorld() == var0.getWorld()
            && var1.getBlockY() == var2.getY()
            && WalkPlanning.inRange(node(var1.getBlockPos()).pos(), node(var2).pos())
            && suitableGround(var0, var1.getBlockPos())
            && suitableGround(var0, var2)
         ? CarpetMotion.open(var0).map(var3 -> new WorkWalk(var0, var2, var3, Set.of(node(var2).pos()), true, var1))
         : Optional.empty();
   }

   static Optional<WorkWalk> combatPoint(ServerPlayerEntity var0, HorseEntity var1, BlockPos var2, UUID var3) {
      return combatPoint(var0, var1, var2, var3, var0x -> true);
   }

   static Optional<WorkWalk> combatPoint(ServerPlayerEntity var0, HorseEntity var1, BlockPos var2, UUID var3, Predicate<BlockPos> var4) {
      return var3 != null
            && var4.test(var2)
            && CombatBoundary.corridor(var0.getServerWorld(), var3, var1 == null ? var0.getBlockPos() : var1.getBlockPos(), var2)
         ? (var1 == null ? toExactPoint(var0, var2) : mounted(var0, var1, var2)).map(var3x -> {
            var3x.combatOwner = var3;
            var3x.combatGate = var4;
            var3x.planRoute();
            return (WorkWalk)var3x;
         })
         : Optional.empty();
   }

   private Entity mover() {
      return (Entity)(this.horse == null ? this.bot : this.horse);
   }

   WorkWalk restrict(Predicate<BlockPos> gate) {
      this.movementGate = gate;
      this.planRoute();
      return this;
   }

   private boolean supportsMove(BlockPos var1) {
      return (this.horse == null ? standable(this.bot, var1) : suitableGround(this.bot, var1))
         && this.movementGate.test(var1)
         && (this.combatOwner == null || CombatBoundary.safe(this.world, this.combatOwner, var1) && this.combatGate.test(var1));
   }

   private WalkTerrain.Failure permissionFailure(BlockPos pos) {
      if (!loaded(this.world, pos)) return new WalkTerrain.Failure(pos, "unloaded");
      if (!this.movementGate.test(pos)) return new WalkTerrain.Failure(pos, "movement_gate_denied");
      if (!LandAuthority.mayTraverse(this.bot, pos)) return new WalkTerrain.Failure(pos, "land_denied");
      return this.combatOwner != null && (!CombatBoundary.safe(this.world, this.combatOwner, pos) || !this.combatGate.test(pos))
         ? new WalkTerrain.Failure(pos, "combat_gate_denied") : null;
   }

   private WalkTerrain.Failure moveFailure(BlockPos pos) {
      WalkTerrain.Failure denied = this.permissionFailure(pos);
      if (denied != null) return denied;
      denied = WalkTerrain.standingFailure(this.world, pos);
      if (denied != null || this.horse == null) return denied;
      for (Direction direction : Type.HORIZONTAL) {
         BlockPos neighbor = pos.offset(direction);
         denied = this.permissionFailure(neighbor);
         if (denied == null) denied = WalkTerrain.standingFailure(this.world, neighbor);
         if (denied != null) return denied;
      }
      return WalkTerrain.clear(this.world, pos.up(2)) ? null : new WalkTerrain.Failure(pos.up(2), "headroom");
   }

   private static boolean suitableGround(ServerPlayerEntity var0, BlockPos var1) {
      if (!standable(var0, var1)) {
         return false;
      } else {
         for (Direction var2 : Type.HORIZONTAL) {
            if (!standable(var0, var1.offset(var2))) {
               return false;
            }
         }

         ServerWorld var4 = var0.getServerWorld();
         return WalkTerrain.clear(var4, var1.up(2));
      }
   }

   WorkWalk.Result tick() {
      Result result = tickObserved();
      if (result != Result.MOVING) this.motion.stop();
      WorkObservation.movement(this.bot, result.name(), this.reason, this.target, this.failure);
      if (result != Result.MOVING || this.world.getTime() % 100 == 0)
         WorkObservation.arrival(this.point ? "work_point" : "work_interaction", result.name(), this.bot, this.observationStart, this.target);
      return result;
   }

   private WorkWalk.Result tickObserved() {
      long now = this.world.getTime();
      Vec3d position = this.mover().getPos();
      if (this.failurePosition != null && position.subtract(this.failurePosition).horizontalLengthSquared() >= 0.25) {
         this.failure = null;
         this.failurePosition = null;
      }
      BlockPos current = this.currentCell();
      if (!SocietyBotsMod.isRegisteredOrdinary(this.bot) || this.bot.getServerWorld() != this.world
            || now >= this.deadline
            || (this.horse == null ? this.bot.hasVehicle() : this.bot.getVehicle() != this.horse || !this.horse.isAlive() || !this.horse.isSaddled())
            || this.mover().isTouchingWater()) {
         this.reason = now >= this.deadline ? "travel_deadline" : "actor_unavailable";
         return Result.BLOCKED;
      }
      WalkTerrain.Failure denied = this.permissionFailure(flooredCell(this.mover()));
      if (denied != null) {
         this.rememberFailure(denied);
         this.reason = denied.gate();
         return Result.BLOCKED;
      }
      denied = this.moveFailure(current);
      if (denied != null && (this.mover().isOnGround() || !denied.gate().equals("no_support"))) {
         this.rememberFailure(denied);
         return this.recover(denied.gate(), false);
      }
      if (this.watchdog.stalled(now, position.x, position.y, position.z)) return this.recover("stationary_200_ticks", true);
      // The route starts at the supporting neighbor. First walk onto it instead of skipping
      // that first node while the actor is still over the unsupported integer cell.
      BlockPos floored = flooredCell(this.mover());
      if (!current.equals(floored) && this.mover().isOnGround()) {
         this.rememberFailure(WalkTerrain.standingFailure(this.world, floored));
         this.reason = "aligning_supported_cell";
         Vec3d center = new Vec3d(current.getX() + 0.5, WalkTerrain.floorY(this.world, current), current.getZ() + 0.5);
         return this.motion.move(position, center) ? Result.MOVING : this.recover("motion_unavailable", false);
      }
      if (this.point
            ? (this.tolerantPoint ? arrived(current, this.target)
               : this.supportsMove(this.target) && pointNear(position,
                  new Vec3d(this.target.getX() + 0.5, WalkTerrain.floorY(this.world, this.target), this.target.getZ() + 0.5), this.pointRadius))
            : (this.targetFace == null ? reachable(this.bot, this.target)
               : visibleFace(this.bot, this.target, this.targetFace, this.targetSide) != null)) {
         this.reason = "arrived";
         return Result.REACHED;
      }
      if (this.route == null) return this.recover("no_safe_waypoint", false);
      if (this.steps == null) {
         Routes.State state = this.route.step(32);
         if (state == Routes.State.SEARCHING) { this.reason = "planning"; return Result.MOVING; }
         if (state != Routes.State.FOUND) return this.recover(state.name().toLowerCase(java.util.Locale.ROOT), false);
         this.steps = this.route.path();
         this.next = this.steps.size() == 1 && (!this.point || !this.tolerantPoint) ? 0 : 1;
         this.movingSince = now;
      }
      if (this.next >= this.steps.size()) {
         if (this.intermediate || this.detouring) {
            // A changed scout route is deferred after the ridge step has actually been walked.
            if (this.detouring && this.scouting) {
               this.reason = "scout_route_changed";
               return Result.BLOCKED;
            }
            this.detouring = false;
            this.planRoute();
            return Result.MOVING;
         }
         return this.recover("approach_not_reached", false);
      }
      if (now - this.movingSince > 50L) return this.recover("step_timeout", false);
      BlockPos destination = block(this.steps.get(this.next).pos());
      denied = this.moveFailure(destination);
      if (denied != null) { this.rememberFailure(denied); return this.recover(denied.gate(), false); }
      // Recheck the step's swept headroom after planning, including chunk unloads.
      BlockPos previous = block(this.steps.get(Math.max(0, this.next - 1)).pos());
      denied = previous.equals(destination) ? null : WalkTerrain.stepFailure(this.world, previous, destination);
      if (denied != null) { this.rememberFailure(denied); return this.recover(denied.gate(), false); }
      Vec3d heading = new Vec3d(destination.getX() + 0.5, WalkTerrain.floorY(this.world, destination), destination.getZ() + 0.5);
      double radius = this.point && !this.tolerantPoint && !this.intermediate && !this.detouring && destination.equals(this.target) ? this.pointRadius : 0.48;
      if (pointNear(position, heading, radius)) {
         this.motion.stop(); this.next++; this.movingSince = now;
         return Result.MOVING;
      }
      this.reason = this.detouring ? "unstick_backup" : this.intermediate ? "walking_segment" : "walking";
      return this.motion.move(position, heading) ? Result.MOVING : this.recover("motion_unavailable", false);
   }

   static boolean pointNear(Vec3d position, Vec3d heading, double radius) {
      return Math.hypot(position.x-heading.x,position.z-heading.z)<=radius && Math.abs(position.y-heading.y)<=0.6;
   }

   private Result recover(String cause, boolean force) {
      this.motion.stop();
      this.reason = cause;
      boolean twice = this.watchdog.failed(this.target);
      if (!this.point && !this.intermediate && !this.detouring && this.steps != null)
         this.interactionStands.remove(this.steps.get(this.steps.size() - 1).pos());
      boolean unsupported = cause.equals("no_support") && this.mover().isOnGround();
      if (!unsupported && !force && !twice && !this.detouring) {
         this.planRoute();
         return Result.MOVING;
      }
      if (this.recoveries++ >= 3) { this.reason = "backup_exhausted:" + cause; return Result.BLOCKED; }
      BlockPos from = this.currentCell();
      Vec3d position = this.mover().getPos();
      this.watchdog.progress(this.world.getTime(), position.x, position.y, position.z);
      // A backup is a permitted detour, never a replacement interaction or a teleport.
      Routes backup = WalkRoutes.ridge(from, this.recoveries, this::supportsMove, this::routeFrom);
      if (backup != null) {
         this.route = backup;
         this.steps = null; this.detouring = true;
         this.reason = "unstick_backup:" + cause;
         return Result.MOVING;
      }
      this.reason = "no_permitted_backup:" + cause;
      return Result.BLOCKED;
   }

   private void rememberFailure(WalkTerrain.Failure denied) {
      this.failure = denied;
      this.failurePosition = denied == null ? null : this.mover().getPos();
   }

   BlockPos destination() { return target; }

   void stop() {
      this.motion.stop();
   }

   private static Routes.Node node(BlockPos var0) {
      return new Routes.Node(new Routes.Pos(var0.getX(), var0.getY(), var0.getZ()), Routes.Mode.WALK);
   }

   private static BlockPos block(Routes.Pos var0) {
      return new BlockPos(var0.x(), var0.y(), var0.z());
   }

   private static boolean standable(ServerPlayerEntity bot, BlockPos pos) {
      return WalkTerrain.standable(bot.getServerWorld(), pos) && LandAuthority.mayTraverse(bot, pos);
   }

   private static Set<Routes.Pos> approachStands(ServerPlayerEntity var0, BlockPos var1) {
      return approachStands(var0, var1, null, null);
   }

   private static Set<Routes.Pos> approachStands(ServerPlayerEntity var0, BlockPos var1, Vec3d var2, Direction var3) {
      ServerWorld var4 = var0.getServerWorld();
      if (!travelRange(var0, var1)) {
         return Set.of();
      } else {
         Set<Routes.Pos> var6 = new HashSet<>();

         for (BlockPos var7 : BlockPos.iterate(
            new BlockPos(var1.getX() - 3, var1.getY() - 3, var1.getZ() - 3), new BlockPos(var1.getX() + 3, var1.getY() + 2, var1.getZ() + 3)
         )) {
            if (standable(var0, var7)) {
               if (var3 != null) {
                  BlockPos var9 = var1.offset(var3);
                  if (var7.equals(var9) || var7.up().equals(var9)) {
                     continue;
                  }
               }

               Vec3d var12 = Vec3d.ofBottomCenter(var7).add(0.0, var0.getStandingEyeHeight(), 0.0);
               Vec3d var10 = var2 == null ? Vec3d.ofCenter(var1) : inset(var1, var2);
               if (!(var12.squaredDistanceTo(var10) > 12.25) && loadedBetween(var4, var7, var1)) {
                  BlockHitResult var11 = var4.raycast(new RaycastContext(var12, var10, ShapeType.OUTLINE, FluidHandling.NONE, var0));
                  if (var11.getType() == net.minecraft.util.hit.HitResult.Type.BLOCK
                     && var11.getBlockPos().equals(var1)
                     && (var3 == null || var11.getSide() == var3)) {
                     var6.add(node(var7).pos());
                  }
               }
            }
         }

         return var6.stream().limit(64).collect(java.util.stream.Collectors.toSet());
      }
   }

   static boolean loaded(ServerWorld var0, BlockPos var1) {
      return WalkTerrain.loaded(var0, var1);
   }

   static boolean loadedBetween(ServerWorld var0, BlockPos var1, BlockPos var2) {
      for (int var3 = Math.min(var1.getX(), var2.getX()) >> 4; var3 <= Math.max(var1.getX(), var2.getX()) >> 4; var3++) {
         for (int var4 = Math.min(var1.getZ(), var2.getZ()) >> 4; var4 <= Math.max(var1.getZ(), var2.getZ()) >> 4; var4++) {
            if (!var0.getChunkManager().isChunkLoaded(var3, var4)) {
               return false;
            }
         }
      }

      return true;
   }

   private static Vec3d inset(BlockPos var0, Vec3d var1) {
      return var1.lerp(Vec3d.ofCenter(var0), 0.001);
   }

   static BlockHitResult visibleFace(ServerPlayerEntity var0, BlockPos var1, Vec3d var2, Direction var3) {
      ServerWorld var4 = var0.getServerWorld();
      Vec3d var5 = var0.getEyePos();
      Vec3d var6 = inset(var1, var2);
      if (!var0.getBoundingBox().intersects(new Box(var1.offset(var3)))
         && !(var5.squaredDistanceTo(var6) > 16.0)
         && loaded(var4, var1)
         && loadedBetween(var4, var0.getBlockPos(), var1)) {
         BlockHitResult var7 = var4.raycast(new RaycastContext(var5, var6, ShapeType.OUTLINE, FluidHandling.NONE, var0));
         return var7.getType() == net.minecraft.util.hit.HitResult.Type.BLOCK && var1.equals(var7.getBlockPos()) && var3 == var7.getSide() ? var7 : null;
      } else {
         return null;
      }
   }

   static boolean reachable(ServerPlayerEntity var0, BlockPos var1) {
      ServerWorld var2 = var0.getServerWorld();
      Vec3d var3 = var0.getEyePos();
      Vec3d var4 = Vec3d.ofCenter(var1);
      if (!(var3.squaredDistanceTo(var4) > 16.0) && loaded(var2, var1) && loadedBetween(var2, var0.getBlockPos(), var1)) {
         BlockHitResult var5 = var2.raycast(new RaycastContext(var3, var4, ShapeType.OUTLINE, FluidHandling.NONE, var0));
         return var5.getType() == net.minecraft.util.hit.HitResult.Type.BLOCK && var1.equals(var5.getBlockPos());
      } else {
         return false;
      }
   }

   static enum Result {
      MOVING,
      REACHED,
      BLOCKED;
   }
}
