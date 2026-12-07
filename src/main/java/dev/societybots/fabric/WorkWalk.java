package dev.societybots.fabric;

import dev.societybots.core.Routes;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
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

final class WorkWalk {
   private final ServerPlayerEntity bot;
   private final Vec3d observationStart;
   private final ServerWorld world;
   private final BlockPos target;
   private final HorseEntity horse;
   private final boolean point;
   private boolean tolerantPoint;
   private final Vec3d targetFace;
   private final Direction targetSide;
   private final CarpetMotion motion;
   private UUID combatOwner;
   private Predicate<BlockPos> combatGate = var0 -> true;
   private Predicate<BlockPos> movementGate = pos -> true;
   private final long deadline;
   private Routes route;
   private final Set<Routes.Pos> interactionStands;
   private int interactionRetries;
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
      this.deadline = this.world.getTime() + 360L;
      this.interactionStands = (Set<Routes.Pos>)(var5 ? Set.of() : new HashSet<>(var4));
      this.route = this.routeFrom(this.mover().getBlockPos(), var4);
   }

   private Routes routeFrom(final BlockPos var1, Set<Routes.Pos> var2) {
      return new Routes(
         new Routes.View() {
            @Override
            public boolean loaded(Routes.Pos var1x) {
               return WorkWalk.loaded(WorkWalk.this.world, WorkWalk.block(var1x));
            }

            @Override
            public boolean permitted(Routes.Node var1x) {
               BlockPos var2x = WorkWalk.block(var1x.pos());
               return Math.abs((long)var2x.getX() - var1.getX()) <= 20L
                  && Math.abs((long)var2x.getZ() - var1.getZ()) <= 20L
                  && Math.abs((long)var2x.getY() - var1.getY()) <= 4L
                  && WorkWalk.this.supportsMove(var2x);
            }

            @Override
            public List<Routes.Arc> observedEdges(Routes.Node var1x) {
               ArrayList var2x = new ArrayList(4);

               for (Direction var3 : Type.HORIZONTAL) {
                  BlockPos from = WorkWalk.block(var1x.pos());
                  for (int dy = -1; dy <= 1; dy++) {
                     BlockPos to = from.offset(var3).up(dy);
                     // Headroom over the lower cell is required for a one-block step.
                     BlockPos clearance = dy > 0 ? from.up(2) : to.up(2);
                     if (dy == 0 || WorkWalk.this.horse == null && WorkWalk.loaded(world, clearance)
                           && world.getBlockState(clearance).isAir()) {
                        var2x.add(new Routes.Arc(WorkWalk.node(to), dy == 0 ? 1 : 2));
                     }
                  }
               }

               return var2x;
            }
         },
         node(var1),
         var2,
         512
      );
   }

   static Optional<WorkWalk> toInteraction(ServerPlayerEntity var0, BlockPos var1) {
      if (SocietyBotsMod.isRegisteredOrdinary(var0)
         && loaded(var0.getServerWorld(), var1)
         && !(var0.squaredDistanceTo(Vec3d.ofCenter(var1)) > 256.0)
         && standable(var0, var0.getBlockPos())) {
         Set var2 = approachStands(var0, var1);
         return var2.isEmpty() ? Optional.empty() : CarpetMotion.open(var0).map(var3 -> new WorkWalk(var0, var1, var3, var2, false, null));
      } else {
         return Optional.empty();
      }
   }

   static Optional<WorkWalk> toFaceInteraction(ServerPlayerEntity var0, BlockPos var1, Vec3d var2, Direction var3) {
      if (SocietyBotsMod.isRegisteredOrdinary(var0)
         && loaded(var0.getServerWorld(), var1)
         && !(var0.squaredDistanceTo(Vec3d.ofCenter(var1)) > 256.0)
         && standable(var0, var0.getBlockPos())) {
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
            || bot.squaredDistanceTo(Vec3d.ofCenter(target)) > 256.0
            || !standable(bot, bot.getBlockPos())) return Optional.empty();
      Set<Routes.Pos> stands = pointStands(bot, target);
      return stands.isEmpty() ? Optional.empty()
         : CarpetMotion.open(bot).map(motion -> new WorkWalk(bot, target, motion, stands, true, null));
   }

   static Optional<WorkWalk> toExactPoint(ServerPlayerEntity bot, BlockPos target) {
      if (!SocietyBotsMod.isRegisteredOrdinary(bot) || !standable(bot, target)
            || !standable(bot, bot.getBlockPos()) || bot.squaredDistanceTo(Vec3d.ofCenter(target)) > 256.0)
         return Optional.empty();
      return CarpetMotion.open(bot).map(motion -> {
         WorkWalk walk = new WorkWalk(bot, target, motion, Set.of(node(target).pos()), true, null);
         walk.tolerantPoint = false;
         return walk;
      });
   }

   static Optional<WorkWalk> mounted(ServerPlayerEntity var0, HorseEntity var1, BlockPos var2) {
      return SocietyBotsMod.isRegisteredOrdinary(var0)
            && var1 != null
            && var0.getVehicle() == var1
            && var1.getWorld() == var0.getWorld()
            && var1.getBlockY() == var2.getY()
            && !(var1.squaredDistanceTo(Vec3d.ofCenter(var2)) > 256.0)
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
            var3x.route = var3x.routeFrom(var3x.mover().getBlockPos(), Set.of(node(var2).pos()));
            return (WorkWalk)var3x;
         })
         : Optional.empty();
   }

   private Entity mover() {
      return (Entity)(this.horse == null ? this.bot : this.horse);
   }

   WorkWalk restrict(Predicate<BlockPos> gate) {
      this.movementGate = gate;
      this.route = routeFrom(this.mover().getBlockPos(), this.point ? (this.tolerantPoint ? pointStands(this.bot, this.target) : Set.of(node(this.target).pos())) : this.interactionStands);
      return this;
   }

   private boolean supportsMove(BlockPos var1) {
      return this.movementGate.test(var1) && (this.combatOwner == null || CombatBoundary.safe(this.world, this.combatOwner, var1) && this.combatGate.test(var1))
         && (this.horse == null ? standable(this.bot, var1) : suitableGround(this.bot, var1));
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
         return loaded(var4, var1.up(2)) && var4.getBlockState(var1.up(2)).isAir();
      }
   }

   WorkWalk.Result tick() {
      Result result = tickObserved();
      if (result != Result.MOVING || this.world.getTime() % 100 == 0)
         WorkObservation.arrival(this.point ? "work_point" : "work_interaction", result.name(), this.bot, this.observationStart, this.target);
      return result;
   }

   private WorkWalk.Result tickObserved() {
      long var1 = this.world.getTime();
      if (!SocietyBotsMod.isRegisteredOrdinary(this.bot)
         || this.bot.getServerWorld() != this.world
         || var1 >= this.deadline
         || (this.horse == null ? this.bot.hasVehicle() : this.bot.getVehicle() != this.horse || !this.horse.isAlive() || !this.horse.isSaddled())
         || this.mover().isTouchingWater()
         || !this.supportsMove(this.mover().getBlockPos())) {
         return WorkWalk.Result.BLOCKED;
      } else if (this.point
         ? !(this.tolerantPoint ? arrived(this.mover().getBlockPos(), this.target)
            : this.mover().getPos().squaredDistanceTo(Vec3d.ofBottomCenter(this.target)) <= 0.2304)
         : (this.targetFace == null ? !reachable(this.bot, this.target) : visibleFace(this.bot, this.target, this.targetFace, this.targetSide) == null)) {
         if (this.steps == null) {
            Routes.State var3 = this.route.step(16);
            if (var3 == Routes.State.SEARCHING) {
               return WorkWalk.Result.MOVING;
            }

            if (var3 != Routes.State.FOUND) {
               return WorkWalk.Result.BLOCKED;
            }

            this.steps = this.route.path();
            this.next = !this.point && this.steps.size() == 1 ? 0 : 1;
            this.movingSince = var1;
         }

         if (var1 - this.movingSince <= 30L && this.next < this.steps.size()) {
            BlockPos var9 = block(this.steps.get(Math.max(0, this.next - 1)).pos());
            BlockPos var4 = block(this.steps.get(this.next).pos());
            BlockPos var5 = this.mover().getBlockPos();
            if ((var5.equals(var9) || var5.equals(var4)) && this.supportsMove(var4)) {
               Vec3d var6 = Vec3d.ofBottomCenter(var4);
               double var7 = !this.point && this.next == this.steps.size() - 1 ? 0.1 : 0.26;
               if (this.mover().getPos().squaredDistanceTo(var6) <= var7 * var7) {
                  this.motion.stop();
                  this.next++;
                  this.movingSince = var1;
                  return WorkWalk.Result.MOVING;
               } else {
                  return this.motion.move(this.mover().getPos(), var6) ? WorkWalk.Result.MOVING : WorkWalk.Result.BLOCKED;
               }
            } else {
               return this.retryInteraction();
            }
         } else {
            return this.retryInteraction();
         }
      } else {
         this.motion.stop();
         return WorkWalk.Result.REACHED;
      }
   }

   private WorkWalk.Result retryInteraction() {
      if (!this.point
         && this.interactionRetries < 3
         && this.steps != null
         && this.interactionStands.remove(this.steps.get(this.steps.size() - 1).pos())
         && !this.interactionStands.isEmpty()) {
         this.motion.stop();
         this.interactionRetries++;
         this.route = this.routeFrom(this.mover().getBlockPos(), this.interactionStands);
         this.steps = null;
         return WorkWalk.Result.MOVING;
      } else {
         return WorkWalk.Result.BLOCKED;
      }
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

   private static boolean standable(ServerPlayerEntity var0, BlockPos var1) {
      ServerWorld var2 = var0.getServerWorld();
      BlockPos var3 = var1.down();
      if (loaded(var2, var1) && loaded(var2, var1.up()) && loaded(var2, var3)) {
         BlockState var4 = var2.getBlockState(var3);
         return var2.getBlockState(var1).isAir()
            && var2.getBlockState(var1.up()).isAir()
            && var4.getFluidState().isEmpty()
            && !var4.isOf(Blocks.MAGMA_BLOCK)
            && !var4.isOf(Blocks.ICE)
            && !var4.isOf(Blocks.PACKED_ICE)
            && !var4.isOf(Blocks.BLUE_ICE)
            && var4.isFullCube(var2, var3)
            && LandAuthority.mayTraverse(var0, var1);
      } else {
         return false;
      }
   }

   private static Set<Routes.Pos> approachStands(ServerPlayerEntity var0, BlockPos var1) {
      return approachStands(var0, var1, null, null);
   }

   private static Set<Routes.Pos> approachStands(ServerPlayerEntity var0, BlockPos var1, Vec3d var2, Direction var3) {
      ServerWorld var4 = var0.getServerWorld();
      BlockPos var5 = var0.getBlockPos();
      if (Math.abs((long)var1.getY() - var5.getY()) > 3L) {
         return Set.of();
      } else {
         HashSet var6 = new HashSet();

         for (BlockPos var7 : BlockPos.iterate(
            new BlockPos(var1.getX() - 3, var5.getY() - 1, var1.getZ() - 3), new BlockPos(var1.getX() + 3, var5.getY() + 1, var1.getZ() + 3)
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

         return Set.copyOf(var6);
      }
   }

   static boolean loaded(ServerWorld var0, BlockPos var1) {
      return !var0.isOutOfHeightLimit(var1) && var0.getWorldBorder().contains(var1) && var0.getChunkManager().isChunkLoaded(var1.getX() >> 4, var1.getZ() >> 4);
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
