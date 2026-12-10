package dev.societybots.fabric;

import dev.societybots.core.ResidentAuthority;
import dev.societybots.core.SurvivalPolicy;
import java.util.*;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.block.Blocks;
import net.minecraft.block.CampfireBlock;
import net.minecraft.block.SweetBerryBushBlock;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

/** A registered survival resident can use its own food and back off a live threat on authorized paths. */
final class ResidentSurvival {
    private interface Retreat {
        WorkWalk.Result tick();
        void stop();
    }

    private record RouteRetreat(WorkWalk route) implements Retreat {
        @Override public WorkWalk.Result tick() { return route.tick(); }
        @Override public void stop() { route.stop(); }
    }

    /** When the route finder rejects the unsafe source itself, take one perpendicular, prevalidated step. */
    private record DirectRetreat(ServerPlayerEntity bot, BlockPos from, BlockPos to, CarpetMotion motion,
                                 long until) implements Retreat {
        @Override public WorkWalk.Result tick() {
            var world = bot.getServerWorld();
            if (world.getTime() >= until || bot.isTouchingWater() || bot.isInLava() || bot.hasVehicle()
                    || !safeStep(bot, to) || (!bot.getBlockPos().equals(from) && !bot.getBlockPos().equals(to)))
                return WorkWalk.Result.BLOCKED;
            var destination = Vec3d.ofBottomCenter(to);
            if (bot.getPos().squaredDistanceTo(destination) <= 0.48 * 0.48) return WorkWalk.Result.REACHED;
            return motion.move(bot.getPos(), destination) ? WorkWalk.Result.MOVING : WorkWalk.Result.BLOCKED;
        }
        @Override public void stop() { motion.stop(); }
    }

    private record SelfCare(ServerPlayerEntity bot, ServerWorld world, ResidentAuthority.Stamp stamp, long until,
                            Retreat retreat, ItemStack eating) {}
    private record ThreatSnapshot(String dimension, BlockPos pos, int ticks, boolean weak, List<Vec3d> sources) {}
    private record Forage(String dimension, long delayUntil, Map<UUID,Integer> drops) {}
    private static final Map<MinecraftServer, Map<UUID, SelfCare>> ACTIVE = new WeakHashMap<>();
    private static final Map<MinecraftServer, Integer> CURSORS = new WeakHashMap<>();
    private static final Map<ServerPlayerEntity, ThreatSnapshot> THREATS = new WeakHashMap<>();
    private static final Map<ServerPlayerEntity, Forage> FORAGES = new WeakHashMap<>();
    private static final double HOSTILE_RADIUS = 7;
    private static final double TERRAIN_RADIUS_SQUARED = 2.5;

    private ResidentSurvival() {}

    static void install() {
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            var active = ACTIVE.remove(server);
            if (active != null) active.values().forEach(ResidentSurvival::release);
            CURSORS.remove(server);
        });
        ServerTickEvents.END_SERVER_TICK.register(ResidentSurvival::tick);
    }

    static boolean busy(MinecraftServer server, UUID id) {
        var active = ACTIVE.get(server);
        return active != null && active.containsKey(id);
    }

    /** Read-only world senses plus bounded short-lived local cache; never invokes the model or loads chunks. */
    static boolean mustSuspend(ServerPlayerEntity bot) {
        if (!SocietyBotsMod.isRegisteredOrdinary(bot)) return false;
        return busy(bot.getServer(), bot.getUuid())
                || SurvivalPolicy.mustSuspend(urgentDanger(bot) || !threats(bot).isEmpty(),
                    bot.getHungerManager().getFoodLevel(), bot.getHealth());
    }

    static boolean safetyActive(ServerPlayerEntity bot) { return urgentDanger(bot); }
    static boolean fleeActive(ServerPlayerEntity bot) { return !threats(bot).isEmpty(); }

    static boolean blocksAutonomy(ServerPlayerEntity bot) {
        int hunger = bot.getHungerManager().getFoodLevel();
        return busy(bot.getServer(), bot.getUuid()) || urgentDanger(bot) || !threats(bot).isEmpty()
                || SurvivalPolicy.mustSuspend(false, hunger, bot.getHealth()) && findFood(bot, hunger) >= 0;
    }

    static boolean needsForage(ServerPlayerEntity bot) {
        int hunger = bot.getHungerManager().getFoodLevel();
        return SurvivalPolicy.mustSuspend(false, hunger, bot.getHealth()) && findFood(bot, hunger) < 0;
    }

    static boolean forageRange(ServerPlayerEntity bot, BlockPos pos) {
        return bot.getBlockY() == pos.getY() && !bot.getBlockPos().equals(pos)
                && bot.getPos().squaredDistanceTo(Vec3d.ofBottomCenter(pos)) < 1.7 && WorkWalk.reachable(bot, pos);
    }

    static void interrupt(MinecraftServer server, UUID id) {
        var active = ACTIVE.get(server);
        if (active != null) {
            var action = active.remove(id);
            if (action != null) release(action);
        }
    }

    private static void tick(MinecraftServer server) {
        var active = ACTIVE.computeIfAbsent(server, ignored -> new HashMap<>());
        var it = active.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            var action = entry.getValue();
            var bot = action.bot();
            if (!action.stamp().equals(SocietyBotsMod.ordinaryStamp(bot)) || bot.getServerWorld() != action.world()
                    || bot.getServerWorld().getTime() >= action.until() || operational(server, bot.getUuid())
                    || (action.eating() != null
                        ? !ownsMeal(action) || urgentDanger(bot) || server.getTicks() % 4 == 0 && !threats(bot).isEmpty()
                        : bot.hasVehicle() || action.retreat().tick() != WorkWalk.Result.MOVING)) {
                release(action);
                it.remove();
            }
        }
        if (server.getTicks() % 5 != 1) return;
        var roster = BotLifecycle.entries(server);
        if (roster.isEmpty()) return;
        int cursor = Math.floorMod(CURSORS.getOrDefault(server, 0), roster.size());
        int count = Math.min(4, roster.size()); // loaded, bounded scans only; rotate residents fairly
        CURSORS.put(server, (cursor + count) % roster.size());
        for (int i = 0; i < count; i++) {
            var id = roster.get((cursor + i) % roster.size()).id();
            var bot = server.getPlayerManager().getPlayer(id);
            if (active.containsKey(id) || bot == null || bot.isUsingItem()) continue;
            var stamp = SocietyBotsMod.ordinaryStamp(bot);
            if (stamp == null || operational(server, id)
                    || AdvancedPriorities.level(bot) != dev.societybots.core.AdvancedArbitration.Level.SELF_PRESERVATION) continue;
            var terrain = threats(bot);
            boolean unsafe = urgentDanger(bot) || !terrain.isEmpty();
            int hunger = bot.getHungerManager().getFoodLevel();
            int food = !unsafe && SurvivalPolicy.mustSuspend(false, hunger, bot.getHealth()) ? findFood(bot, hunger) : -1;
            var action = SurvivalPolicy.decide(false, unsafe, hunger, bot.getHealth(), food >= 0);
            long now = bot.getServerWorld().getTime();
            switch (action) {
                case RETREAT -> {
                    HiredStandby.yieldMotion(bot);
                    IndependentAutonomy.yieldMotion(bot);
                    initialRetreat(bot, terrain).ifPresent(walk -> {
                        ResidentBreaks.interrupt(server, id);
                        active.put(id, new SelfCare(bot, bot.getServerWorld(), stamp, now + 55, walk, null));
                    });
                }
                case EAT -> {
                    HiredStandby.yieldMotion(bot);
                    IndependentAutonomy.yieldMotion(bot);
                    // Neither escaping nor eating may race a live contract or movement holder.
                    ResidentBreaks.interrupt(server, id);
                    LiveWork.equip(bot, food);
                    var hand = bot.getMainHandStack();
                    var result = bot.interactionManager.interactItem(bot, bot.getServerWorld(), hand, Hand.MAIN_HAND);
                    if (result.isAccepted() && bot.isUsingItem() && bot.getActiveHand() == Hand.MAIN_HAND
                            && bot.getActiveItem() == bot.getMainHandStack())
                        active.put(id, new SelfCare(bot, bot.getServerWorld(), stamp, now + 60, null, bot.getActiveItem()));
                }
                case FORAGE -> {
                    ResidentBreaks.interrupt(server, id);
                    forage(bot);
                }
                case NONE -> { }
            }
        }
    }

    private static boolean operational(MinecraftServer server, UUID bot) {
        return WorkAssignments.controlsMotion(server, bot) || ProfessionActions.controlsMotion(server, bot) || ConstructionWork.controlsMotion(server, bot)
                || MilitaryWork.controlsMotion(server, bot) || LiveWork.busy(server, bot)
                || LiveHiring.negotiating(server, bot);
    }

    private static boolean ownsMeal(SelfCare action) {
        var bot = action.bot();
        return action.eating() != null && bot.isUsingItem() && bot.getActiveHand() == Hand.MAIN_HAND
                && bot.getActiveItem() == action.eating() && bot.getMainHandStack() == action.eating();
    }

    private static void release(SelfCare action) {
        if (action.retreat() != null) action.retreat().stop();
        if (ownsMeal(action)) action.bot().stopUsingItem(); // only cancel the particular food action we started
    }

    private static int findFood(ServerPlayerEntity bot, int currentFood) {
        if (currentFood >= 20) return -1;
        int best = -1, slot = -1;
        for (int i = 0; i < 36; i++) {
            var stack = bot.getInventory().getStack(i);
            if (stack.isEmpty() || !stack.isFood()) continue;
            var food = stack.getItem().getFoodComponent();
            // Conservative: do not use rotten flesh, poisonous foods, or special-effect food.
            if (food == null || !food.getStatusEffects().isEmpty()) continue;
            int score = SurvivalPolicy.foodPriority(currentFood, food.getHunger(),
                    Math.round(food.getSaturationModifier() * 10));
            if (score > best) { best = score; slot = i; }
        }
        return slot;
    }

    private static List<Vec3d> threats(ServerPlayerEntity bot) {
        var world = bot.getServerWorld();
        var p = bot.getBlockPos();
        var dimension = world.getRegistryKey().getValue().toString();
        int tick = world.getServer().getTicks();
        boolean weak = SurvivalPolicy.lowHealth(bot.getHealth());
        var last = THREATS.get(bot);
        if (last != null && dimension.equals(last.dimension()) && p.equals(last.pos()) && weak == last.weak()
                && tick >= last.ticks() && tick-last.ticks() < 4) return last.sources();
        var list = new ArrayList<Vec3d>();
        double radiusSquared = HOSTILE_RADIUS * HOSTILE_RADIUS;
        if (weak) {
            for (var hostile : world.getEntitiesByClass(HostileEntity.class, bot.getBoundingBox().expand(HOSTILE_RADIUS),
                    mob -> mob.isAlive() && mob.getTarget() == bot && bot.squaredDistanceTo(mob) <= radiusSquared && mob.canSee(bot))) {
                list.add(hostile.getPos());
                if (list.size() >= 12) break;
            }
        }
        for (var nearby : BlockPos.iterate(p.add(-1, -1, -1), p.add(1, 1, 1))) {
            var center = Vec3d.ofCenter(nearby);
            if (bot.getPos().squaredDistanceTo(center) <= TERRAIN_RADIUS_SQUARED
                    && WorkWalk.loaded(world, nearby) && dangerous(bot, nearby)) list.add(center);
        }
        var result = List.copyOf(list);
        THREATS.put(bot, new ThreatSnapshot(dimension, p.toImmutable(), tick, weak, result));
        return result;
    }

    private static boolean urgentDanger(ServerPlayerEntity bot) {
        return bot.isOnFire() || bot.isInLava() || bot.isSubmergedInWater() && bot.getAir() < 100;
    }

    /** Bare-hand vanilla interaction with a nearby mature sweet berry bush; no edible item is created by the mod. */
    private static void forage(ServerPlayerEntity bot) {
        var world = bot.getServerWorld();
        var dimension = world.getRegistryKey().getValue().toString();
        var pos = bot.getBlockPos();
        long now = world.getTime();
        var mark = FORAGES.get(bot);
        if (mark != null && mark.dimension().equals(dimension) && now < mark.delayUntil()) {
            for (var entry : mark.drops().entrySet()) {
                if (world.getEntity(entry.getKey()) instanceof ItemEntity item && !item.isRemoved() && !item.cannotPickup()
                        && item.getStack().isOf(Items.SWEET_BERRIES) && item.getStack().getCount() <= entry.getValue()
                        && bot.getBoundingBox().expand(1, 0.5, 1).intersects(item.getBoundingBox())
                        && WorkWalk.loaded(world,item.getBlockPos()) && LandAuthority.mayWork(bot,item.getBlockPos())
                        && world.raycast(new RaycastContext(bot.getEyePos(), item.getBoundingBox().getCenter(),
                            RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, bot)).getType() == HitResult.Type.MISS)
                    item.onPlayerCollision(bot);
            }
            return;
        }
        int empty = bot.getInventory().getEmptySlot();
        if (empty < 0 || bot.hasVehicle() || !bot.isOnGround() || bot.isTouchingWater() || bot.isOnFire()) return;
        BlockPos candidate = null;
        double best = 1.7;
        for (var p : BlockPos.iterate(pos.add(-1,0,-1),pos.add(1,0,1))) {
            double distance = bot.getPos().squaredDistanceTo(Vec3d.ofBottomCenter(p));
            if (p.equals(pos) || distance >= best || !WorkWalk.loaded(world,p)) continue;
            var state = world.getBlockState(p);
            if (!state.isOf(Blocks.SWEET_BERRY_BUSH) || state.get(SweetBerryBushBlock.AGE) != 3) continue;
            if (!world.canPlayerModifyAt(bot,p) || !LandAuthority.mayWork(bot,p) || !WorkWalk.reachable(bot,p)) continue;
            if (AdvancedPriorities.eligible(bot) && !IndependentAutonomy.mayHarvest(bot, p)) continue;
            candidate = p.toImmutable();
            best = distance;
        }
        if (candidate == null) return;
        var hit = world.raycast(new RaycastContext(bot.getEyePos(), Vec3d.ofCenter(candidate),
                RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, bot));
        if (hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(candidate)) return;
        var box = new Box(candidate).expand(.25,.5,.25);
        var before = new HashSet<UUID>();
        for (var entity : world.getEntitiesByClass(ItemEntity.class,box,e -> !e.isRemoved())) before.add(entity.getUuid());
        LiveWork.equip(bot,empty);
        if (!bot.getMainHandStack().isEmpty()) return;
        var result = bot.interactionManager.interactBlock(bot,world,bot.getMainHandStack(),Hand.MAIN_HAND,hit);
        if (!result.isAccepted()) return;
        var grown = world.getBlockState(candidate);
        if (!grown.isOf(Blocks.SWEET_BERRY_BUSH) || grown.get(SweetBerryBushBlock.AGE) >= 3) return;
        var drops = new HashMap<UUID,Integer>();
        for (var entity : world.getEntitiesByClass(ItemEntity.class,box,
                e -> !e.isRemoved() && !before.contains(e.getUuid()) && e.getStack().isOf(Items.SWEET_BERRIES))) {
            if (drops.size() >= 4) break;
            drops.put(entity.getUuid(), entity.getStack().getCount());
        }
        FORAGES.put(bot,new Forage(dimension, now + 100, Map.copyOf(drops)));
        bot.swingHand(Hand.MAIN_HAND,true);
    }

    private static boolean dangerous(ServerPlayerEntity bot, BlockPos p) {
        var state = bot.getServerWorld().getBlockState(p);
        return state.isOf(Blocks.FIRE) || state.isOf(Blocks.SOUL_FIRE) || state.isOf(Blocks.CACTUS)
                || state.isOf(Blocks.MAGMA_BLOCK) || state.isOf(Blocks.POWDER_SNOW)
                || state.getFluidState().isIn(FluidTags.LAVA)
                || (state.getBlock() instanceof CampfireBlock && state.get(CampfireBlock.LIT));
    }

    private static boolean safeStep(ServerPlayerEntity bot, BlockPos p) {
        var world = bot.getServerWorld();
        return WorkWalk.loaded(world, p) && WorkWalk.loaded(world, p.up()) && WorkWalk.loaded(world, p.down())
                && world.getBlockState(p).isAir() && world.getBlockState(p.up()).isAir()
                && world.getBlockState(p.down()).isFullCube(world, p.down())
                && !dangerous(bot, p.down()) && LandAuthority.mayWork(bot, p);
    }

    private static double clearance(Vec3d position, List<Vec3d> threats) {
        return threats.stream().mapToDouble(position::squaredDistanceTo).min().orElse(Double.POSITIVE_INFINITY);
    }

    private static Optional<Retreat> initialRetreat(ServerPlayerEntity bot, List<Vec3d> threats) {
        if (threats.isEmpty() || bot.hasVehicle() || !bot.isOnGround() || bot.isTouchingWater() || bot.isInLava())
            return Optional.empty();
        var here = bot.getBlockPos();
        double current = clearance(bot.getPos(), threats);
        record Escape(BlockPos pos, double clearance) {}
        var exits = new ArrayList<Escape>();
        for (var side : Direction.Type.HORIZONTAL) {
            var neighbor = here.offset(side);
            if (!safeStep(bot, neighbor)) continue;
            double score = clearance(Vec3d.ofBottomCenter(neighbor), threats);
            if (SurvivalPolicy.movesAway(current, score)) exits.add(new Escape(neighbor, score));
        }
        exits.sort(Comparator.comparingDouble(Escape::clearance).reversed());
        for (var exit : exits) {
            var walk = WorkWalk.toExactPoint(bot, exit.pos());
            if (walk.isPresent()) return Optional.of(new RouteRetreat(walk.orElseThrow()));
        }
        // A glass/stone-floor fire block or magma source has no legal pathfinder origin.
        // Never jump, enter liquids, step down/up, or traverse anything beyond the chosen adjacent cell.
        var world = bot.getServerWorld();
        if (!exits.isEmpty() && WorkWalk.loaded(world, here) && WorkWalk.loaded(world, here.down())
                && LandAuthority.mayWork(bot, here) && (dangerous(bot, here) || dangerous(bot, here.down()))
                && world.getBlockState(here).getCollisionShape(world, here).isEmpty()
                && world.getBlockState(here.down()).isFullCube(world, here.down())) {
            var target = exits.get(0).pos();
            return CarpetMotion.open(bot).map(motion -> new DirectRetreat(bot, here, target, motion, world.getTime() + 18));
        }
        return Optional.empty();
    }
}
