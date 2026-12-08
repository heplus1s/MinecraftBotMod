package dev.societybots.fabric;

import dev.societybots.core.CounterVisit;
import dev.societybots.core.Stage0Policy;
import dev.societybots.core.AdvancedArbitration;
import net.minecraft.block.entity.AbstractFurnaceBlockEntity;
import dev.societybots.core.IndependentAutonomyPolicy;
import dev.societybots.core.HarvestPickupLedger;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.LeavesBlock;
import net.minecraft.block.SweetBerryBushBlock;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.inventory.CraftingInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.recipe.CraftingRecipe;
import net.minecraft.registry.Registries;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.world.RaycastContext;
import net.minecraft.util.math.Direction;
import net.minecraft.world.chunk.WorldChunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Bounded local starter routine. Existing housing and nobility retain their own budgets and state. */
public final class IndependentAutonomy {
    private static final Logger LOG = LoggerFactory.getLogger("SocietyBots/Autonomy");
    private static final Map<MinecraftServer, Map<UUID, Session>> SESSIONS = new WeakHashMap<>();
    private static final int ACTIVE_DEADLINE = 360;
    private static final int REST = 40;
    private static final int MAX_CANDIDATES = 5;
    private static final int RANGE = 7;
    private static final int ANCHOR_RANGE = 24;
    private static final int TRADE_INTERVAL = 400;
    private static final int MARKET_STOCK = 4;

    private enum Goal { WOOD, ORE, IRON, FUEL, FOOD, MARKET, SCOUT }
    private record Drops(Map<UUID, ItemStack> items, int until) {}

    private record Job(Goal goal, BlockPos target, BlockState original, WorkWalk route, int deadline) {}

    private static final class Session {
        final ServerWorld world;
        final ServerPlayerEntity bot;
        final BlockPos start;
        final Map<BlockPos, Integer> retry = new HashMap<>();
        final Map<Item, Integer> gathered = new HashMap<>();
        final HarvestPickupLedger<Item> harvestDrops;
        BlockPos furnace;
        AbstractFurnaceBlockEntity furnaceEntity;
        int pendingIron;
        Stage0Policy.Step stage;
        AdvancedArbitration.Level priority;
        int nextTrade;
        Integer buildingRetry;
        int next;
        int cursor;
        Job job;
        Drops drops;
        float progress;
        String blockReason = "none";

        Session(ServerPlayerEntity bot) {
            this.bot = bot;
            this.world = bot.getServerWorld();
            this.start = bot.getBlockPos().toImmutable();
            this.harvestDrops = new HarvestPickupLedger<>(bot.getUuid(), 1024, 6000);
        }

        void stop() {
            if (job != null && job.route() != null) job.route().stop();
            job = null;
            progress = 0;
        }
    }

    private IndependentAutonomy() {}

    static void install() {
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            var sessions = SESSIONS.remove(server);
            if (sessions != null) sessions.values().forEach(Session::stop);
        });
        ServerTickEvents.START_SERVER_TICK.register(server -> SESSIONS.getOrDefault(server, Map.of()).values().forEach(s -> {
            if (s.job != null && (!AdvancedPriorities.eligible(s.bot) || preempted(s.bot))) s.stop();
        }));
        ServerTickEvents.END_SERVER_TICK.register(IndependentAutonomy::tick);
    }

    private static Session current(ServerPlayerEntity bot) {
        return SESSIONS.getOrDefault(bot.getServerWorld().getServer(), Map.of()).get(bot.getUuid());
    }

    static String diagnostic(ServerPlayerEntity bot) {
        Session s = current(bot);
        if (s == null) return "decision=no_active_session skill=none routine=none block_reason=unobserved";
        String decision = s.priority == null ? "unobserved" : s.priority.name();
        String routine = s.drops != null ? "COLLECT" : s.job != null ? s.job.goal().name() : "WAIT_OR_PLAN";
        return "decision=" + decision + " skill=" + (s.stage == null || s.priority != AdvancedArbitration.Level.STAGE0 ? "none" : s.stage.name())
            + " routine=" + routine + " target=" + (s.job == null ? "none" : s.job.target())
            + " block_reason=" + s.blockReason + " next_plan_tick=" + s.next;
    }

    /** The shared vanilla pickup point covers both collect() and later player collisions. */
    public static void pickedUp(ServerPlayerEntity player, ItemEntity item, int before, int remaining) {
        ServerWorld world = player.getServerWorld();
        int now = world.getServer().getTicks();
        for (Session s : SESSIONS.getOrDefault(world.getServer(), Map.of()).values()) {
            if (s.world != world) continue;
            var credit = s.harvestDrops.pickup(player.getUuid(), item.getUuid(), before, remaining, now);
            if (credit != null && s.bot == player && sellable(credit.item())) {
                s.gathered.merge(credit.item(), credit.count(), Integer::sum);
                ProfessionTrace.step(s.bot, dev.societybots.core.BotOccupation.Profession.MINER, "COLLECT");
            }
        }
    }

    public static void mergedDrops(ItemEntity target, ItemEntity source, int moved, int sourceRemaining) {
        if (!(target.getWorld() instanceof ServerWorld world) || !sellable(target.getStack().getItem())) return;
        int now = world.getServer().getTicks();
        for (Session s : SESSIONS.getOrDefault(world.getServer(), Map.of()).values()) {
            if (s.world == world) s.harvestDrops.merge(target.getUuid(), source.getUuid(), moved, sourceRemaining, now);
        }
    }

    static void yieldMotion(ServerPlayerEntity bot) {
        var s = current(bot);
        if (s != null) s.stop();
    }

    static String activity(ServerPlayerEntity bot) {
        if (bot == null || !AdvancedPriorities.eligible(bot)) return null;
        if (VillageSettlements.autonomousWalking(bot.getServerWorld(), bot.getUuid())) return "前往工地";
        Session session = current(bot);
        if (session == null) return null;
        if (session.drops != null) return "收拢物资";
        if (session.job == null) return preempted(bot) ? null : "整理补给";
        return switch (session.job.goal()) {
            case WOOD -> "采集木材";
            case ORE, IRON, FUEL -> "开采矿石";
            case FOOD -> "寻找食物";
            case MARKET -> "前往商店";
            case SCOUT -> "勘察附近";
        };
    }

    static void building(ServerPlayerEntity bot) {
        Session session = current(bot);
        if (session != null) {
            session.stop();
            session.next = bot.getServerWorld().getServer().getTicks() + REST;
        }
    }

    public static boolean mayRecruit(ServerPlayerEntity bot) {
        if (bot == null || !AdvancedPriorities.eligible(bot)) return false;
        ServerWorld world = bot.getServerWorld();
        MinecraftServer server = world.getServer();
        if (!LightBuyerAccess.liveIndependent(bot) || preempted(bot)
                || AdvancedPriorities.level(bot) != AdvancedArbitration.Level.FREE_AUTONOMY
                || LiveWars.recruitmentSealed(bot, bot.getBlockPos())
                || VillageSettlements.settledHome(world, bot.getUuid()) == null) return false;
        BigDecimal balance = VillageSettlements.titleSavings(server, bot.getUuid());
        BigDecimal reserve = VillageSettlements.titleReserve(server, bot.getUuid());
        return dev.societybots.core.ProfessionChains.mayRecruit(true, true,
                IndependentAutonomyPolicy.canRecruit(balance, reserve, VillageSettlements.newWorkerReserveMonths()),
                false, AdvancedPriorities.level(bot));
    }

    static boolean buildingPathPermitted(ServerPlayerEntity bot) {
        if (AdvancedPriorities.level(bot) != AdvancedArbitration.Level.FREE_AUTONOMY) return false;
        Session s = current(bot);
        return s == null || s.buildingRetry == null
                || IndependentAutonomyPolicy.ready(bot.getServerWorld().getServer().getTicks(), s.buildingRetry);
    }

    static void buildingPathFailed(ServerPlayerEntity bot) {
        Session s = current(bot);
        if (s != null) {
            int now = bot.getServerWorld().getServer().getTicks();
            s.buildingRetry = IndependentAutonomyPolicy.retryAfter(now);
            s.next = now + 1;
        }
    }

    public static boolean mayApproachWorker(ServerPlayerEntity bot, BlockPos target) {
        return safeWalk(bot, target) && VillageSettlements.machineryClear(bot.getServerWorld(), target);
    }

    static boolean mayHarvest(ServerPlayerEntity bot, BlockPos target) {
        return ownedOrUntouched(bot, target);
    }

    private static boolean preempted(ServerPlayerEntity bot) {
        ServerWorld world = bot.getServerWorld();
        MinecraftServer server = world.getServer();
        UUID id = bot.getUuid();
        return !AdvancedPriorities.autonomous(bot) || HiredStandby.assigned(server, id)
                || BlueprintProjects.explicitBusy(server, id) || ProfessionActions.busy(server, id)
                || VillageSettlements.autonomousWalking(world, id)
                || LiveHiring.negotiating(server, id) || ResidentSurvival.blocksAutonomy(bot)
                || bot.isUsingItem() || bot.hasVehicle();
    }

    private static void tick(MinecraftServer server) {
        Map<UUID, Session> sessions = SESSIONS.computeIfAbsent(server, unused -> new HashMap<>());
        Set<UUID> present = new HashSet<>();
        int now = server.getTicks();
        for (ServerPlayerEntity bot : server.getPlayerManager().getPlayerList()) {
            if (!AdvancedPriorities.eligible(bot) || !bot.isAlive()) continue;
            UUID id = bot.getUuid();
            present.add(id);
            Session s = sessions.get(id);
            if (s == null || s.bot != bot || s.world != bot.getServerWorld()) {
                if (s != null) s.stop();
                s = new Session(bot);
                sessions.put(id, s);
            }
            s.harvestDrops.expire(now);
            var priority = AdvancedPriorities.level(bot);
            if (s.priority != priority) {
                s.priority = priority;
                LOG.info("SB_ARBITRATION bot={} level={}",bot.getName().getString(),priority);
            }
            if (preempted(bot)) {
                s.stop();
                s.blockReason = "preempted:" + priority;
                s.next = now + REST;
                continue;
            }
            HiredStandby.yieldMotion(bot);
            ResidentBreaks.interrupt(server, id);
            // Server tick callback runs after all existing explicit work handlers.
            if (s.job != null) {
                advance(s, now);
            } else if (s.drops != null) {
                collect(s, now);
            } else if (now >= s.next) {
                plan(s, now);
            }
        }
        sessions.entrySet().removeIf(entry -> {
            if (present.contains(entry.getKey())) return false;
            entry.getValue().stop();
            return true;
        });
        if (sessions.isEmpty()) SESSIONS.remove(server);
    }

    private static void plan(Session s, int now) {
        s.blockReason = "none";
        s.retry.values().removeIf(deadline -> IndependentAutonomyPolicy.ready(now, deadline));
        s.next = now + REST;
        // Seek scarce timber first, then exposed ore with a suitable real tool, then scout.
        BlockPos home = VillageSettlements.settledHome(s.world, s.bot.getUuid());
        BlockPos anchor = home == null ? s.start : home;
        if (ResidentSurvival.needsForage(s.bot)) {
            if (!chooseResource(s, now, anchor, Goal.FOOD)) chooseScout(s, now, anchor);
            return;
        }
        if (stage0Needed(s.bot)) { stage0(s, now, anchor); return; }
        if (considerMarket(s, now)) return;
        int timber = 0;
        for (int slot = 0; slot < 36; slot++) {
            ItemStack stack = s.bot.getInventory().getStack(slot);
            if (stack.getItem() instanceof net.minecraft.item.BlockItem block
                    && block.getBlock().getDefaultState().isIn(BlockTags.LOGS)) timber += stack.getCount();
        }
        boolean pickaxe = false;
        for (int slot = 0; slot < 36 && !pickaxe; slot++) {
            pickaxe = s.bot.getInventory().getStack(slot).isSuitableFor(Blocks.COAL_ORE.getDefaultState());
        }
        if (!pickaxe && craftStarter(s.bot)) return;
        IndependentAutonomyPolicy.choose(timber < 16, () -> chooseResource(s, now, anchor, Goal.WOOD),
                pickaxe && s.gathered.values().stream().mapToInt(Integer::intValue).sum() < 32,
                () -> chooseResource(s, now, anchor, Goal.ORE), () -> {
                    chooseScout(s, now, anchor);
                    return s.job != null;
                });
    }

    private static boolean chooseResource(Session s, int now, BlockPos anchor, Goal goal) {
        BlockPos center = s.bot.getBlockPos();
        ArrayList<BlockPos> candidates = new ArrayList<>();
        for (BlockPos p : BlockPos.iterate(center.add(-RANGE, -2, -RANGE), center.add(RANGE, 4, RANGE))) {
            if (s.retry.containsKey(p) || !withinAnchor(s, anchor, p) || !WorkWalk.loaded(s.world, p)) continue;
            BlockState state = s.world.getBlockState(p);
            if (matches(s.world, p, state, goal)) candidates.add(p.toImmutable());
        }
        candidates.sort(Comparator.comparingDouble(p -> p.getSquaredDistance(center)));
        int tried = 0;
        for (BlockPos p : candidates) {
            if (tried++ >= MAX_CANDIDATES) break;
            BlockState state = s.world.getBlockState(p);
            if (!ownedOrUntouched(s.bot, p) || ((goal == Goal.ORE || goal == Goal.IRON || goal == Goal.FUEL) && tool(s.bot, state) < 0)) {
                defer(s, p, now);
                continue;
            }
            boolean close = WorkWalk.reachable(s.bot, p);
            BlockPos foodStand = goal == Goal.FOOD ? foodStance(s.bot, p) : null;
            if (goal == Goal.FOOD && !ResidentSurvival.forageRange(s.bot, p) && foodStand == null) {
                defer(s, p, now);
                continue;
            }
            WorkWalk route = close ? null : (foodStand == null ? WorkWalk.toInteraction(s.bot, p) : WorkWalk.toExactPoint(s.bot, foodStand))
                    .map(r -> r.restrict(pos -> safeWalk(s.bot, pos))).orElse(null);
            if (close || route != null) {
                if (goal == Goal.FOOD && close && !ResidentSurvival.forageRange(s.bot, p)) {
                    // The self-care forager deliberately interacts only from the adjacent stance.
                    BlockPos stance = foodStance(s.bot, p);
                    if (stance == null) {
                        defer(s, p, now);
                        continue;
                    }
                    route = WorkWalk.toExactPoint(s.bot, stance).map(r -> r.restrict(pos -> safeWalk(s.bot, pos))).orElse(null);
                    if (route == null) {
                        defer(s, p, now);
                        continue;
                    }
                }
                s.job = new Job(goal, p, state, route, now + ACTIVE_DEADLINE);
                return true;
            }
            defer(s, p, now);
        }
        return false;
    }

    private static BlockPos foodStance(ServerPlayerEntity bot, BlockPos p) {
        if (bot.getBlockY() != p.getY()) return null;
        for (Direction direction : Direction.Type.HORIZONTAL) {
            BlockPos side = p.offset(direction);
            if (safeWalk(bot, side) && WorkWalk.toPoint(bot, side).isPresent()) return side;
        }
        return null;
    }

    private static void chooseScout(Session s, int now, BlockPos anchor) {
        int first = Math.floorMod(s.cursor++, 8);
        for (int i = 0; i < 24; i++) {
            int angle = Math.floorMod(first + i, 8);
            int radius = i < 8 ? 5 : i < 16 ? 3 : 1;
            int dx = new int[]{1, 1, 0, -1, -1, -1, 0, 1}[angle] * radius;
            int dz = new int[]{0, 1, 1, 1, 0, -1, -1, -1}[angle] * radius;
            BlockPos pos = s.bot.getBlockPos().add(dx, 0, dz);
            if (s.retry.containsKey(pos) || !withinAnchor(s, anchor, pos) || !safeWalk(s.bot, pos)) continue;
            WorkWalk route = WorkWalk.toPoint(s.bot, pos).map(r -> r.restrict(p -> safeWalk(s.bot, p))).orElse(null);
            if (route != null) {
                s.job = new Job(Goal.SCOUT, pos, null, route, now + ACTIVE_DEADLINE);
                return;
            }
            defer(s, pos, now);
        }
    }

    private static boolean withinAnchor(Session s, BlockPos anchor, BlockPos p) {
        BlockPos at = s.bot.getBlockPos();
        int radius = Math.max(ANCHOR_RANGE, (int) Math.ceil(Math.hypot(at.getX() - anchor.getX(), at.getZ() - anchor.getZ())));
        return Math.hypot(p.getX() - anchor.getX(), p.getZ() - anchor.getZ()) <= radius;
    }

    private static boolean safeWalk(ServerPlayerEntity bot, BlockPos pos) {
        return IndependentAutonomyPolicy.mayTraverse(WorkWalk.loaded(bot.getServerWorld(), pos),
                () -> LandAuthority.mayWork(bot, pos), () -> !village(bot.getServerWorld(), pos));
    }

    private static boolean village(ServerWorld world, BlockPos pos) {
        WorldChunk chunk = world.getChunkManager().getWorldChunk(pos.getX() >> 4, pos.getZ() >> 4);
        return chunk == null || VillageSettlements.villagesIn(world, chunk);
    }

    private static boolean ownedOrUntouched(ServerPlayerEntity bot, BlockPos pos) {
        ServerWorld world = bot.getServerWorld();
        // The whole-chunk survey is a settlement siting rule, not a harvest rule.
        // Keep claims, native villages, active blueprints and nearby construction protected.
        return safeWalk(bot, pos) && world.canPlayerModifyAt(bot, pos)
                && !BlueprintProjects.reserved(world, pos)
                && VillageSettlements.constructionClear(world, bot.getUuid(), pos);
    }

    private static boolean matches(ServerWorld world, BlockPos pos, BlockState state, Goal goal) {
        if (goal == Goal.FOOD) return state.isOf(Blocks.SWEET_BERRY_BUSH) && state.get(SweetBerryBushBlock.AGE) == 3;
        if (state.hasBlockEntity()) return false;
        if (goal == Goal.ORE || goal == Goal.IRON || goal == Goal.FUEL) {
            if (goal == Goal.IRON && !(state.isOf(Blocks.IRON_ORE) || state.isOf(Blocks.DEEPSLATE_IRON_ORE))) return false;
            if (goal == Goal.FUEL && !(state.isOf(Blocks.COAL_ORE) || state.isOf(Blocks.DEEPSLATE_COAL_ORE))) return false;
            // Plain stone cannot be distinguished from player-placed masonry here.
            if (!(state.isOf(Blocks.COAL_ORE) || state.isOf(Blocks.IRON_ORE) || state.isOf(Blocks.COPPER_ORE)
                    || state.isOf(Blocks.DEEPSLATE_COAL_ORE) || state.isOf(Blocks.DEEPSLATE_IRON_ORE)
                    || state.isOf(Blocks.DEEPSLATE_COPPER_ORE))) return false;
            for (Direction d : Direction.values()) {
                BlockPos neighbor = pos.offset(d);
                if (WorkWalk.loaded(world, neighbor) && world.getBlockState(neighbor).isAir()) return true;
            }
            return false;
        }
        if (!state.isIn(BlockTags.LOGS)) return false;
        // Do not harvest placed beams: require natural, rooted trunk and non-persistent leaves.
        BlockPos ground = pos.down();
        for (int i = 0; i < 3 && WorkWalk.loaded(world, ground) && world.getBlockState(ground).isIn(BlockTags.LOGS); i++) {
            ground = ground.down();
        }
        if (!WorkWalk.loaded(world, ground) || !world.getBlockState(ground).isIn(BlockTags.DIRT)) return false;
        for (BlockPos leaf : BlockPos.iterate(pos.add(-2, 1, -2), pos.add(2, 5, 2))) {
            if (WorkWalk.loaded(world, leaf)) {
                BlockState nearby = world.getBlockState(leaf);
                if (nearby.contains(LeavesBlock.PERSISTENT) && !nearby.get(LeavesBlock.PERSISTENT)) return true;
            }
        }
        return false;
    }

    private static int tool(ServerPlayerEntity bot, BlockState state) {
        for (int slot = 0; slot < 36; slot++) {
            if (bot.getInventory().getStack(slot).isSuitableFor(state)) return slot;
        }
        return -1;
    }

    private static void advance(Session s, int now) {
        Job job = s.job;
        if (now >= job.deadline() || !safeWalk(s.bot, job.target())) {
            fail(s, job, now);
            return;
        }
        if (job.route() != null) {
            WorkWalk.Result step = job.route().tick();
            if (step == WorkWalk.Result.MOVING) return;
            job.route().stop();
            if (step == WorkWalk.Result.BLOCKED) {
                fail(s, job, now);
                return;
            }
            if (job.goal() == Goal.MARKET) {
                s.stop();
                sell(s, now);
                return;
            }
            if (job.goal() == Goal.SCOUT) {
                LOG.debug("BOT_AUTONOMY scout {} {}", s.bot.getName().getString(), job.target());
                s.stop();
                s.next = now + REST;
                return;
            }
            s.job = new Job(job.goal(), job.target(), job.original(), null, job.deadline());
        }
        if (job.goal() == Goal.FOOD) {
            if (ownedOrUntouched(s.bot, job.target()) && ResidentSurvival.forageRange(s.bot, job.target())) {
                // ResidentSurvival performs/collects the actual berry harvest on its own cadence.
                s.stop();
                s.next = now + REST;
            } else fail(s, job, now);
            return;
        }
        BlockState state = s.world.getBlockState(job.target());
        if (!state.equals(job.original()) || !WorkWalk.reachable(s.bot, job.target()) || !s.world.canPlayerModifyAt(s.bot, job.target())) {
            fail(s, job, now);
            return;
        }
        int slot = tool(s.bot, state);
        if (slot >= 0) LiveWork.equip(s.bot, slot);
        if (state.isToolRequired() && !s.bot.getMainHandStack().isSuitableFor(state)) {
            fail(s, job, now);
            return;
        }
        float delta = state.calcBlockBreakingDelta(s.bot, s.world, job.target());
        if (!(delta > 0)) {
            fail(s, job, now);
            return;
        }
        s.progress += delta;
        if (now % 8 == 0) s.bot.swingHand(Hand.MAIN_HAND, true);
        if (s.progress < 1) return;
        Box box = new Box(job.target()).expand(1);
        Set<UUID> before = new HashSet<>();
        for (ItemEntity item : s.world.getEntitiesByClass(ItemEntity.class, box, e -> !e.isRemoved())) before.add(item.getUuid());
        if (ownedOrUntouched(s.bot, job.target()) && matches(s.world, job.target(), state, job.goal())
                && s.bot.interactionManager.tryBreakBlock(job.target())) {
            Map<UUID, ItemStack> drops = new HashMap<>();
            for (ItemEntity item : s.world.getEntitiesByClass(ItemEntity.class, box, e -> !e.isRemoved() && !before.contains(e.getUuid()))) {
                if (drops.size() >= 8) break;
                drops.put(item.getUuid(), item.getStack().copy());
                if (sellable(item.getStack().getItem())) {
                    s.harvestDrops.track(item.getUuid(), item.getStack().getItem(), item.getStack().getCount(), now);
                }
            }
            if (!drops.isEmpty()) s.drops = new Drops(drops, now + REST);
            if (stage0Needed(s.bot)) LOG.info("SB_STAGE0 bot={} harvested={} pos={}",s.bot.getName().getString(),job.goal(),job.target());
            if (job.goal() == Goal.ORE) ProfessionTrace.step(s.bot, dev.societybots.core.BotOccupation.Profession.MINER, "MINE");
            LOG.info("BOT_AUTONOMY harvested {} {} {}", s.bot.getName().getString(), job.goal(), job.target());
            s.stop();
            s.next = now + REST;
        } else {
            fail(s, job, now);
        }
    }

    private static void collect(Session s, int now) {
        Drops drops = s.drops;
        boolean expired = now >= drops.until();
        if (!expired) drops.items().entrySet().removeIf(entry -> {
            if (!(s.world.getEntity(entry.getKey()) instanceof ItemEntity item) || item.isRemoved()) return true;
            ItemStack expected = entry.getValue();
            if (item.getStack().getCount() > expected.getCount() || !ItemStack.canCombine(item.getStack(), expected)) return true;
            entry.setValue(item.getStack().copy());
            if (!safeWalk(s.bot, item.getBlockPos()) || !s.bot.getBoundingBox().expand(1.5).intersects(item.getBoundingBox())) return false;
            if (item.cannotPickup() || !WorkWalk.loadedBetween(s.world, s.bot.getBlockPos(), item.getBlockPos())) return false;
            if (s.world.raycast(new RaycastContext(s.bot.getEyePos(), item.getBoundingBox().getCenter(),
                    RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, s.bot)).getType() == HitResult.Type.MISS) {
                item.onPlayerCollision(s.bot);
            }
            if (!item.isRemoved()) entry.setValue(item.getStack().copy());
            return item.isRemoved();
        });
        if (expired || drops.items().isEmpty()) s.drops = null;
    }

    private static boolean sellable(Item item) {
        return item == Items.COAL || item == Items.RAW_IRON || item == Items.RAW_COPPER;
    }

    private static boolean considerMarket(Session s, int now) {
        s.gathered.replaceAll((item, n) -> Math.min(n, count(s.bot, item)));
        if (now < s.nextTrade || s.gathered.values().stream().noneMatch(n -> n >= MARKET_STOCK)) return false;
        if (!FabricLoader.getInstance().isModLoaded("shopmod")) {
            s.nextTrade = now + TRADE_INTERVAL;
            LOG.info("SB_SHOP bot={} status=SHOPMOD_ABSENT items=retained",s.bot.getName().getString());
            return false;
        }
        s.nextTrade = now + TRADE_INTERVAL;
        if (WorldCounters.nearby(s.bot, CounterVisit.Service.SHOP)) return sell(s, now);
        WorkWalk next = WorldCounters.nearbyShopStand(s.bot, p -> safeWalk(s.bot, p)).orElse(null);
        if (next == null) {
            LOG.info("SB_SHOP bot={} status=NO_REGISTERED_SHOP items=retained",s.bot.getName().getString());
            return false;
        }
        s.job = new Job(Goal.MARKET, next.destination(), null, next, now + ACTIVE_DEADLINE);
        return true;
    }

    private static boolean sell(Session s, int now) {
        s.nextTrade = now + TRADE_INTERVAL;
        if (!WorldCounters.nearby(s.bot, CounterVisit.Service.SHOP)) return false;
        for (Item item : java.util.List.of(Items.COAL, Items.RAW_IRON, Items.RAW_COPPER)) {
            int before = count(s.bot, item);
            int qty = Math.min(Math.min(s.gathered.getOrDefault(item, 0), before), 8);
            if (!dev.societybots.core.ProfessionChains.maySell(FabricLoader.getInstance().isModLoaded("shopmod"),
                    WorldCounters.nearby(s.bot, CounterVisit.Service.SHOP), s.gathered.getOrDefault(item,0), before)) continue;
            String key = Registries.ITEM.getId(item).toString();
            try {
                var result = dev.societybots.core.ShopOutputSale.sell(
                        FabricLoader.getInstance().isModLoaded("shopmod"),
                        () -> WorldCounters.nearby(s.bot, CounterVisit.Service.SHOP),s.bot.getUuid(),key,qty);
                LOG.info("SB_SHOP bot={} status={} item={} quantity={} total={}",
                        s.bot.getName().getString(),result.status(),key,qty,result.total());
                if (result.status().equals("QUOTE_REFUSED")) continue;
                if (result.sold()) ProfessionTrace.step(s.bot, dev.societybots.core.BotOccupation.Profession.MINER, "DEPOSIT_OR_SELL");
                return result.sold();
            } finally {
                int consumed = Math.max(0, before - count(s.bot, item));
                s.gathered.computeIfPresent(item, (unused, recorded) -> Math.max(0, recorded - consumed));
            }
        }
        return false;
    }

    static boolean stage0Needed(ServerPlayerEntity bot) {
        return !ironPick(bot) || count(bot, Items.IRON_SHOVEL) == 0 || count(bot, Items.IRON_SWORD) == 0;
    }

    private static boolean ironPick(ServerPlayerEntity bot) {
        return count(bot, Items.IRON_PICKAXE) + count(bot, Items.DIAMOND_PICKAXE) + count(bot, Items.NETHERITE_PICKAXE) > 0;
    }
    private static boolean stonePick(ServerPlayerEntity bot) {
        return ironPick(bot) || count(bot, Items.STONE_PICKAXE) > 0;
    }
    private static boolean woodPick(ServerPlayerEntity bot) { return count(bot, Items.WOODEN_PICKAXE) > 0; }
    private static BlockPos table(ServerPlayerEntity bot) {
        var world = bot.getServerWorld();
        for (var p : BlockPos.iterate(bot.getBlockPos().add(-4,-2,-4), bot.getBlockPos().add(4,2,4)))
            if (WorkWalk.loaded(world,p) && world.getBlockState(p).isOf(Blocks.CRAFTING_TABLE)
                    && ownedOrUntouched(bot,p) && WorkWalk.reachable(bot,p)) return p.toImmutable();
        return null;
    }
    private static int ironNeeded(ServerPlayerEntity bot) {
        return (ironPick(bot) ? 0 : 3) + (count(bot,Items.IRON_SHOVEL) > 0 ? 0 : 1)
                + (count(bot,Items.IRON_SWORD) > 0 ? 0 : 2);
    }
    private static boolean furnaceReady(Session s) {
        return s.furnace != null && WorkWalk.loaded(s.world,s.furnace)
                && s.world.getBlockEntity(s.furnace) == s.furnaceEntity && s.furnaceEntity != null
                && s.world.getBlockState(s.furnace).isOf(Blocks.FURNACE);
    }
    private static void stage0(Session s, int now, BlockPos anchor) {
        var bot = s.bot;
        var step = Stage0Policy.next(woodPick(bot),stonePick(bot),furnaceReady(s),
                count(bot,Items.IRON_INGOT) >= ironNeeded(bot),!stage0Needed(bot));
        if (s.stage != step) {
            s.stage = step;
            LOG.info("SB_STAGE0 bot={} step={}",bot.getName().getString(),step);
        }
        // Maintain sticks and a real reachable bench, using existing vanilla recipe validation.
        if (craftStarter(bot)) return;
        if (table(bot) == null) {
            var placed = CraftProfessions.stage0Place(bot,Items.CRAFTING_TABLE);
            if (placed != null) { LOG.info("SB_STAGE0 bot={} placed=crafting_table pos={}",bot.getName().getString(),placed); return; }
            if (!chooseResource(s,now,anchor,Goal.WOOD)) chooseScout(s,now,anchor);
            return;
        }
        if ((step == Stage0Policy.Step.STONE_TOOLS || step == Stage0Policy.Step.IRON_TOOLS)
                && count(bot,Items.STICK) < 2) {
            if (!chooseResource(s,now,anchor,Goal.WOOD)) chooseScout(s,now,anchor);
            return;
        }
        switch (step) {
            case WOOD -> {
                if (!chooseResource(s,now,anchor,Goal.WOOD)) chooseScout(s,now,anchor);
            }
            case STONE_TOOLS, FURNACE -> {
                Item output = step == Stage0Policy.Step.STONE_TOOLS ? Items.STONE_PICKAXE : Items.FURNACE;
                if (step == Stage0Policy.Step.FURNACE && count(bot,Items.FURNACE) > 0) {
                    var placed = CraftProfessions.stage0Place(bot,Items.FURNACE);
                    if (placed != null && s.world.getBlockEntity(placed) instanceof AbstractFurnaceBlockEntity furnace) {
                        s.furnace = placed; s.furnaceEntity = furnace; s.pendingIron = 0;
                        LOG.info("SB_STAGE0 bot={} placed=furnace pos={}",bot.getName().getString(),placed);
                    }
                } else if (CraftProfessions.stage0Craft(bot,output)) {
                    LOG.info("SB_STAGE0 bot={} crafted={}",bot.getName().getString(),Registries.ITEM.getId(output));
                } else {
                    // Existing autonomy deliberately rejects plain stone: no natural/placed provenance port exists.
                    // Do not silently relabel masonry VERIFIED_NATURAL. Inventory cobble/blackstone/deepslate is usable.
                    LOG.info("SB_STAGE0 bot={} blocked=natural_stone_provenance_or_materials step={}",bot.getName().getString(),step);
                    s.blockReason = "natural_stone_provenance_or_materials";
                    s.next = now + 200;
                }
            }
            case SMELT -> {
                if (!WorkWalk.reachable(bot,s.furnace) || !ownedOrUntouched(bot,s.furnace)) {
                    var route = WorkWalk.toInteraction(bot,s.furnace).map(r -> r.restrict(p -> safeWalk(bot,p))).orElse(null);
                    if (route != null) s.job = new Job(Goal.SCOUT,s.furnace,null,route,now + ACTIVE_DEADLINE);
                    return;
                }
                var furnace = s.furnaceEntity;
                var output = furnace.getStack(2);
                if (s.pendingIron > 0 && output.isOf(Items.IRON_INGOT) && !output.hasNbt()) {
                    int take = Math.min(s.pendingIron,output.getCount());
                    var collected = output.copy(); collected.setCount(take);
                    int before = collected.getCount();
                    bot.getInventory().insertStack(collected);
                    int moved = before - collected.getCount();
                    furnace.removeStack(2,moved); s.pendingIron -= moved;
                    furnace.markDirty(); bot.getInventory().markDirty();
                    if (moved > 0) LOG.info("SB_STAGE0 bot={} smelted=iron_ingot count={}",bot.getName().getString(),moved);
                    return;
                }
                if (!output.isEmpty() && !output.isOf(Items.IRON_INGOT)) return;
                if (furnace.getStack(1).isEmpty() && count(bot,Items.COAL) > 0) {
                    transferOne(bot,Items.COAL,furnace,1);
                    LOG.info("SB_STAGE0 bot={} furnace=fuel",bot.getName().getString());
                }
                if (s.pendingIron == 0 && furnace.getStack(0).isEmpty() && output.isEmpty() && count(bot,Items.RAW_IRON) > 0) {
                    var recipe = s.world.getRecipeManager().getFirstMatch(net.minecraft.recipe.RecipeType.SMELTING,
                            new net.minecraft.inventory.SimpleInventory(new ItemStack(Items.RAW_IRON)),s.world).orElse(null);
                    if (recipe != null && recipe.getOutput(s.world.getRegistryManager()).isOf(Items.IRON_INGOT)) {
                        transferOne(bot,Items.RAW_IRON,furnace,0); s.pendingIron++;
                        LOG.info("SB_STAGE0 bot={} furnace=waiting_real_smelt pos={}",bot.getName().getString(),s.furnace);
                    }
                }
                if (count(bot,Items.COAL) == 0 && furnace.getStack(1).isEmpty()) {
                    if (!chooseResource(s,now,anchor,Goal.FUEL)) chooseScout(s,now,anchor);
                } else if (s.pendingIron == 0 && count(bot,Items.RAW_IRON) == 0) {
                    if (!chooseResource(s,now,anchor,Goal.IRON)) chooseScout(s,now,anchor);
                }
            }
            case IRON_TOOLS -> {
                Item output = !ironPick(bot) ? Items.IRON_PICKAXE : count(bot,Items.IRON_SHOVEL) == 0 ? Items.IRON_SHOVEL : Items.IRON_SWORD;
                if (CraftProfessions.stage0Craft(bot,output)) {
                    LOG.info("SB_STAGE0 bot={} crafted={}",bot.getName().getString(),Registries.ITEM.getId(output));
                    if (!stage0Needed(bot)) LOG.info("SB_STAGE0 bot={} step=COMPLETE",bot.getName().getString());
                } else if (!chooseResource(s,now,anchor,Goal.WOOD)) chooseScout(s,now,anchor);
            }
            case COMPLETE -> { }
        }
    }
    private static void transferOne(ServerPlayerEntity bot, Item item, AbstractFurnaceBlockEntity furnace, int target) {
        if (!furnace.getStack(target).isEmpty()) return;
        for (int slot = 0; slot < 36; slot++) {
            var stack = bot.getInventory().getStack(slot);
            if (!stack.isOf(item) || stack.hasNbt()) continue;
            furnace.setStack(target,stack.split(1));
            furnace.markDirty(); bot.getInventory().markDirty(); return;
        }
    }

    private static boolean craftStarter(ServerPlayerEntity bot) {
        if (bot.getInventory().getEmptySlot() < 0) return false;
        Item planks = null;
        for (int slot = 0; slot < 36; slot++) {
            ItemStack stack = bot.getInventory().getStack(slot);
            if (stack.getItem() instanceof net.minecraft.item.BlockItem block
                    && !stack.hasNbt() && block.getBlock().getDefaultState().isIn(BlockTags.PLANKS)
                    && (planks == null || count(bot, stack.getItem()) > count(bot, planks))) planks = stack.getItem();
        }
        if (planks != null) {
            int n = count(bot, planks);
            if (count(bot, Items.CRAFTING_TABLE) == 0 && table(bot) == null && n >= 4) {
                return craft(bot, new Identifier("minecraft:crafting_table"), Items.CRAFTING_TABLE, 2,
                        Map.of(0, planks, 1, planks, 2, planks, 3, planks));
            }
            if (count(bot, Items.STICK) < 2 && n >= 2) {
                return craft(bot, new Identifier("minecraft:stick"), Items.STICK, 2, Map.of(0, planks, 2, planks));
            }
            if (!woodPick(bot) && !stonePick(bot) && count(bot, Items.STICK) >= 2 && n >= 3) {
                return craft(bot, new Identifier("minecraft:wooden_pickaxe"), Items.WOODEN_PICKAXE, 3,
                        Map.of(0, planks, 1, planks, 2, planks, 4, Items.STICK, 7, Items.STICK));
            }
        }
        for (int slot = 0; slot < 36; slot++) {
            ItemStack stack = bot.getInventory().getStack(slot);
            if (!(stack.getItem() instanceof net.minecraft.item.BlockItem block) || stack.hasNbt()
                    || !block.getBlock().getDefaultState().isIn(BlockTags.LOGS)) continue;
            Identifier log = Registries.ITEM.getId(stack.getItem());
            String species = log.getPath().replaceFirst("^stripped_", "").replaceFirst("_(log|wood|stem|hyphae)$", "");
            Identifier recipe = new Identifier("minecraft", species + "_planks");
            if (!log.getNamespace().equals("minecraft") || !Registries.ITEM.containsId(recipe)) continue;
            if (craft(bot, recipe, Registries.ITEM.get(recipe), 2, Map.of(0, stack.getItem()))) return true;
        }
        return false;
    }

    private static int count(ServerPlayerEntity bot, Item item) {
        int count = 0;
        for (int slot = 0; slot < 36; slot++) {
            ItemStack stack = bot.getInventory().getStack(slot);
            if (stack.isOf(item) && IndependentAutonomyPolicy.countableStack(stack.isDamageable(),
                    stack.hasNbt() ? stack.getNbt().getKeys() : Set.of())) count += stack.getCount();
        }
        return count;
    }

    private static boolean craft(ServerPlayerEntity bot, Identifier id, Item output, int size, Map<Integer, Item> layout) {
        if (size == 3 && table(bot) == null) return false;
        var world = bot.getServerWorld();
        var inventory = bot.getInventory();
        int empty = inventory.getEmptySlot();
        if (empty < 0 || !(world.getRecipeManager().get(id).orElse(null) instanceof CraftingRecipe recipe)) return false;
        var holder = new ScreenHandler(null, -1) {
            public boolean canUse(PlayerEntity player) { return false; }
            public ItemStack quickMove(PlayerEntity player, int slot) { return ItemStack.EMPTY; }
        };
        var grid = new CraftingInventory(holder, size, size);
        Map<Item, Integer> needed = new HashMap<>();
        layout.forEach((slot, item) -> {
            grid.setStack(slot, new ItemStack(item));
            needed.merge(item, 1, Integer::sum);
        });
        if (needed.entrySet().stream().anyMatch(entry -> count(bot, entry.getKey()) < entry.getValue())
                || !recipe.matches(grid, world) || recipe.getRemainder(grid).stream().anyMatch(stack -> !stack.isEmpty())) return false;
        ItemStack result = recipe.craft(grid, world.getRegistryManager());
        if (!result.isOf(output) || result.getCount() > 4) return false;
        for (var entry : needed.entrySet()) {
            int count = entry.getValue();
            for (int slot = 0; slot < 36 && count > 0; slot++) {
                ItemStack stack = inventory.getStack(slot);
                if (!stack.isOf(entry.getKey()) || stack.hasNbt()) continue;
                int take = Math.min(count, stack.getCount());
                inventory.removeStack(slot, take);
                count -= take;
            }
        }
        inventory.setStack(empty, result);
        inventory.markDirty();
        if (stage0Needed(bot)) LOG.info("SB_STAGE0 bot={} crafted={}",bot.getName().getString(),id);
        LOG.info("BOT_AUTONOMY crafted {} {}", bot.getName().getString(), id);
        return true;
    }

    private static void defer(Session s, BlockPos pos, int now) {
        if (s.retry.size() >= 48) s.retry.clear();
        s.retry.put(pos.toImmutable(), IndependentAutonomyPolicy.retryAfter(now));
    }

    private static void fail(Session s, Job job, int now) {
        s.blockReason = "target_failed_or_changed";
        defer(s, job.target(), now);
        s.stop();
        s.next = now + 1;
    }
}
