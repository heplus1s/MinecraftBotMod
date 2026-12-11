package dev.societybots.fabric;

import dev.societybots.survival.*;

import dev.societybots.core.CounterVisit;
import dev.societybots.core.SurvivalSkills;
import dev.societybots.core.SurvivalBrain;
import dev.societybots.core.SurvivalSkills.Skill;
import dev.societybots.core.SurvivalSkills.Status;
import dev.societybots.core.DiamondMinePlan;
import java.util.LinkedHashMap;
import java.util.ArrayDeque;
import dev.societybots.core.Stage0Policy;
import dev.societybots.core.AdvancedArbitration;
import net.minecraft.block.entity.AbstractFurnaceBlockEntity;
import dev.societybots.core.IndependentAutonomyPolicy;
import dev.societybots.core.HarvestPickupLedger;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.List;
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
    private static final int TRADE_INTERVAL = 400;
    private static final int MARKET_STOCK = 4;

    private enum Goal { WOOD, ORE, IRON, FUEL, FOOD, MARKET, SCOUT, STAIR, CUT }
    private record Drops(Map<UUID, ItemStack> items, int until) {}

    private record Job(Goal goal, BlockPos target, BlockState original, SurvivalWalk route, int deadline) {}

    private record PendingDecision(SurvivalBrain.Ticket ticket, SurvivalBrain.Snapshot snapshot,
                                   dev.societybots.core.ResidentAuthority.Stamp stamp,
                                   java.util.concurrent.CompletableFuture<SurvivalBrain.Reply> future) {}

    private static final class Session {
        final ServerWorld world;
        final ServerPlayerEntity bot;
        final SurvivalBrain brain;
        PendingDecision pendingDecision;
        final TargetScanner scanner=new TargetScanner();
        final GroundTreeScanner groundTrees=new GroundTreeScanner();
        int groundScanUntil;
        final FailureBlacklist blacklist=new FailureBlacklist();
        final EscapeController escape=new EscapeController();
        final ProgressWatch progressWatch=new ProgressWatch();
        final PriorityScheduler<Session> scheduler;
        final ScaffoldTearDown scaffoldCleanup=new ScaffoldTearDown();
        boolean suspended;
        int suspendedAt;
        String resourceGoal;

        final ArrayDeque<String> recentBlocks = new ArrayDeque<>();
        final Map<BlockPos, Integer> retry = new HashMap<>();
        final IndependentAutonomyScout scout = new IndependentAutonomyScout();
        final Map<Item, Integer> gathered = new HashMap<>();
        final HarvestPickupLedger<Item> harvestDrops;
        HarvestPickupLedger<Item> treeDrops;
        int collectedWood;
        BlockPos bench;
        BlockPos furnace;
        AbstractFurnaceBlockEntity furnaceEntity;
        Item pendingOutput;
        int pendingSmelt;
        Skill skill;
        UUID saleOwner;
        UUID saleContract;
        SurvivalSkills.Result result;
        int skillDeadline;
        int harvested;
        int initialTimber;
        int initialResources;
        final Map<BlockPos, BlockState> tree = new LinkedHashMap<>();
        final Set<BlockPos> treeWalkFailures=new HashSet<>();
        BlockPos treeRoot;
        BlockPos treeStand;
        BlockPos mineOrigin;
        int mineIndex;
        int mineRotation;
        SurvivalWalk pickupWalk;
        Stage0Policy.Step stage;
        AdvancedArbitration.Level priority;
        int nextTrade;
        Integer buildingRetry;
        int next;
        boolean waitingForScout;
        int cursor;
        int nextHomeCheck;
        int nextCamp;
        Job job;
        Drops drops;
        float progress;
        String blockReason = "none";

        Session(ServerPlayerEntity bot) {
            this.bot = bot;
            this.world = bot.getServerWorld();
            this.brain = new SurvivalBrain(bot.getServer().getTicks());
            this.scheduler=createScheduler();
            this.harvestDrops = new HarvestPickupLedger<>(bot.getUuid(), 1024, 6000);
        }

        void stop() {
            if (job != null && job.route() != null) job.route().stop();
            job = null;
            progress = 0;
            progressWatch.resume(world.getServer().getTicks(),bot.getX(),bot.getY(),bot.getZ());
            if (pickupWalk != null) pickupWalk.stop();
            pickupWalk = null;
        }

        void pauseWork() {
            if(suspended) return;
            suspended=true;suspendedAt=world.getServer().getTicks();
            if(job!=null && job.route()!=null) job.route().pause();
            if(pickupWalk!=null) pickupWalk.pause();
        }
        void resumeWork() {
            if(!suspended) return;
            int elapsed=world.getServer().getTicks()-suspendedAt;
            if(job!=null) job=new Job(job.goal(),job.target(),job.original(),job.route(),job.deadline()+elapsed);
            if(skill!=null) skillDeadline+=elapsed;
            if(job!=null && job.route()!=null) job.route().resume();
            if(pickupWalk!=null) pickupWalk.resume();
            progressWatch.resume(world.getServer().getTicks(),bot.getX(),bot.getY(),bot.getZ());suspended=false;
        }
        void retire() {
            scheduler.suspend(this);
            brain.interrupt(world.getServer().getTicks());
            SocietyBotsMod.cancelSurvivalDecision(bot.getUuid());
            stop();
        }
    }

    private IndependentAutonomy() {}

    private static PriorityScheduler<Session> createScheduler() {
        TaskNode<Session> care=new TaskNode<>() {
            protected boolean isDone(Session s) { return false; }
            protected TaskNode<Session> onTick(Session s) { s.pauseWork();return null; }
        };
        TaskNode<Session> food=new TaskNode<>() {
            Session forage;
            protected boolean isDone(Session s) { return false; }
            protected void onSuspend(Session s) { if(forage!=null) forage.pauseWork(); }
            protected void onResume(Session s) { if(forage!=null) forage.resumeWork(); }
            protected TaskNode<Session> onTick(Session s) {
                s.pauseWork();
                if(ResidentSurvival.blocksAutonomy(s.bot) || s.bot.isUsingItem()) return null;
                if(ResidentSurvival.needsForage(s.bot)) {
                    if(forage==null) { forage=new Session(s.bot);beginSkill(forage,Skill.FORAGE_AND_EAT,s.world.getServer().getTicks()); }
                    forage.resumeWork();
                    if(forage.skill==null) beginSkill(forage,Skill.FORAGE_AND_EAT,s.world.getServer().getTicks());
                    workTick(forage,s.world.getServer().getTicks());
                }
                return null;
            }
        };
        TaskNode<Session> work=new TaskNode<>() {
            protected boolean isDone(Session s) { return false; }
            protected void onSuspend(Session s) { s.pauseWork(); }
            protected void onResume(Session s) { s.resumeWork(); }
            protected TaskNode<Session> onTick(Session s) {
                s.resumeWork();
                String needed=neededResource(s);
                if(needed!=null) return new ResourceNode(needed);
                workTick(s,s.world.getServer().getTicks());return null;
            }
        };
        return new PriorityScheduler<>(List.of(
            new PriorityScheduler.Slot<>(PriorityScheduler.Chain.SAFETY,s->ResidentSurvival.safetyActive(s.bot),care),
            new PriorityScheduler.Slot<>(PriorityScheduler.Chain.FLEE,s->ResidentSurvival.fleeActive(s.bot),care),
            new PriorityScheduler.Slot<>(PriorityScheduler.Chain.FOOD,s->ResidentSurvival.needsForage(s.bot) || ResidentSurvival.busy(s.bot.getServer(),s.bot.getUuid()) || s.bot.isUsingItem(),food),
            new PriorityScheduler.Slot<>(PriorityScheduler.Chain.WORK,s->true,work)));
    }
    private static boolean cleanupApproach(Session s,int now) {
        var debt=SurvivalScaffolds.debt(s.bot).peekLast();
        if(debt==null || !debt.equals(s.bot.getBlockPos().down())) return false;
        for(Direction direction:Direction.Type.HORIZONTAL) for(int dy:new int[]{0,-1}) {
            var stance=s.bot.getBlockPos().offset(direction).up(dy);
            if(!safeWalk(s.bot,stance) || !WalkTerrain.standable(s.world,stance)) continue;
            var route=SurvivalWalk.toExactPoint(s.bot,stance).map(r->r.restrict(p->safeWalk(s.bot,p))).orElse(null);
            if(route!=null) { s.job=new Job(Goal.SCOUT,stance,null,route,now+400);return true; }
        }
        return false;
    }
    private static String neededResource(Session s) {
        // Hand chopping is complete in its own right. Crafting an axe here consumes its proof
        // of collection and lets ResourceTask.gather abandon the engaged tree for another one.
        if(!needsToolDependency(s.skill)) { s.resourceGoal=null;return null; }
        if(s.resourceGoal!=null && resourceContext(s).count(s.resourceGoal)==0) return s.resourceGoal;
        s.resourceGoal=null;
        if(s.skill==Skill.MINE_RESOURCE && !woodPick(s.bot) && !stonePick(s.bot) && !ironPick(s.bot)) s.resourceGoal="wooden_pickaxe";
        return s.resourceGoal;
    }
    static boolean needsToolDependency(Skill skill) { return skill==Skill.MINE_RESOURCE; }
    private static final class ResourceNode extends TaskNode<Session> {
        private final String item;
        private final ResourceTask resource;
        ResourceNode(String item) { this.item=item;this.resource=new ResourceTask(item,1); }
        protected boolean isDone(Session s) { return resourceContext(s).count(item)>0; }
        protected boolean sameTask(TaskNode<Session> other) { return other instanceof ResourceNode r && item.equals(r.item); }
        protected void onSuspend(Session s) { resource.suspend(resourceContext(s));s.pauseWork(); }
        protected void onResume(Session s) { resource.resume(resourceContext(s));s.resumeWork(); }
        protected TaskNode<Session> onTick(Session s) {
            s.resumeWork();
            int now=s.world.getServer().getTicks();
            if(s.job!=null || s.drops!=null) workTick(s,now);
            else if(now>=s.next) resource.tickTree(resourceContext(s));
            return null;
        }
    }
    private static ResourceTask.Context resourceContext(Session s) {
        return new ResourceTask.Context() {
            public int count(String item) {
                if(item.equals("log")) return timber(s.bot);
                if(item.equals("planks")) { int n=0;for(int i=0;i<36;i++) { var stack=s.bot.getInventory().getStack(i);if(!stack.hasNbt() && stack.getItem() instanceof net.minecraft.item.BlockItem b && b.getBlock().getDefaultState().isIn(BlockTags.PLANKS)) n+=stack.getCount(); }return n; }
                return IndependentAutonomy.count(s.bot,Registries.ITEM.get(new Identifier("minecraft",item)));
            }
            public boolean gather(String item) {
                int now=s.world.getServer().getTicks();
                return item.equals("cobblestone")?chooseStair(s,now):chooseResource(s,now,s.bot.getBlockPos(),item.equals("log")?Goal.WOOD:Goal.ORE);
            }
            public boolean hasTable() { return table(s.bot)!=null; }
            public boolean placeTable() { return ensureTable(s,s.world.getServer().getTicks()); }
            public boolean craft(String item) {
                if(item.equals("wooden_axe")) {
                    Item planks=inventoryWood(s.bot,false);
                    if(planks==null) return false;
                    return IndependentAutonomy.craft(s.bot,new Identifier("minecraft:wooden_axe"),Items.WOODEN_AXE,3,
                        Map.of(0,planks,1,planks,3,planks,4,Items.STICK,7,Items.STICK));
                }
                if(item.equals("stone_pickaxe")) return SurvivalRuntime.of(s.bot.getServer()).budget.action(s.bot.getUuid()) && CraftProfessions.stage0Craft(s.bot,Items.STONE_PICKAXE);
                return craftStarter(s);
            }
        };
    }
    private static void workTick(Session s,int now) {
        if(s.skill==Skill.CHOP_TREE && chopResult(s.harvested,s.collectedWood,false)==Status.SUCCESS)
            finishSkill(s,Status.SUCCESS,"tree_log_collected",now);
        else if(s.skill!=null && now>=s.skillDeadline) finishSkill(s,Status.BLOCKED,"skill_timeout",now);
        else if(s.job!=null) advance(s,now);
        else if(s.drops!=null) collect(s,now);
        else if(s.skill!=null && now>=s.next) plan(s,now);
        else if(s.skill==null && !SurvivalScaffolds.debt(s.bot).isEmpty()) {
            if(!cleanupApproach(s,now)) s.scaffoldCleanup.tickTree(SurvivalScaffolds.context(s.bot));
        }
    }
    static Status chopResult(int harvested,int collected,boolean expired) {
        return harvested>0 && collected>0?Status.SUCCESS:expired?Status.BLOCKED:Status.RUNNING;
    }


    static void install() {
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            SurvivalRuntime.close(server);
            var sessions = SESSIONS.remove(server);
            if (sessions != null) sessions.values().forEach(Session::retire);
        });
        ServerTickEvents.START_SERVER_TICK.register(server -> SESSIONS.getOrDefault(server, Map.of()).values().forEach(s -> {
            if (!AdvancedPriorities.eligible(s.bot) || preempted(s.bot)) {
                s.brain.interrupt(server.getTicks());
                SocietyBotsMod.cancelSurvivalDecision(s.bot.getUuid());
                s.pauseWork();
            }
        }));
        ServerTickEvents.END_SERVER_TICK.register(IndependentAutonomy::tick);
    }

    private static Session current(ServerPlayerEntity bot) {
        return SESSIONS.getOrDefault(bot.getServerWorld().getServer(), Map.of()).get(bot.getUuid());
    }

    /** Server-thread hook for pkg3. It cannot preempt a player's explicit order. */
    public static SurvivalSkills.Result requestSkill(ServerPlayerEntity bot, String id) {
        Skill skill = SurvivalSkills.find(id).orElseThrow(() -> new IllegalArgumentException("unknown survival skill: " + id));
        if (bot == null || bot.getServer() == null || !bot.getServer().isOnThread())
            return new SurvivalSkills.Result(skill, Status.BLOCKED, "server_thread_required", 0);
        int now = bot.getServer().getTicks();
        if (!AdvancedPriorities.eligible(bot) || !bot.isAlive() || explicitOrder(bot) || preempted(bot))
            return new SurvivalSkills.Result(skill, Status.BLOCKED, "higher_priority_order_or_self_care", now);
        var sessions = SESSIONS.computeIfAbsent(bot.getServer(), unused -> new HashMap<>());
        Session s = sessions.get(bot.getUuid());
        if (s == null || s.bot != bot || s.world != bot.getServerWorld()) {
            if (s != null) s.retire();
            s = new Session(bot);
            sessions.put(bot.getUuid(), s);
        }
        if (s.skill != null || s.job != null || s.drops != null)
            return new SurvivalSkills.Result(skill, Status.BLOCKED, "skill_busy", now);
        if (!s.scout.permits(skill, now))
            return new SurvivalSkills.Result(skill, Status.BLOCKED, "scout_cooldown", now);
        beginSkill(s, skill, now);
        return new SurvivalSkills.Result(skill, Status.RUNNING, "accepted", now);
    }

    /** Last terminal result survives the next fallback action, so a future brain can consume it. */
    public static SurvivalSkills.Result lastSkillResult(ServerPlayerEntity bot) {
        Session s = current(bot);
        return s == null ? null : s.result;
    }

    /** Explicit cargo authority uses the same sell_at_shop atom and registered-counter walk. */
    static SurvivalSkills.Result requestSale(ServerPlayerEntity owner,ServerPlayerEntity bot) {
        int now=owner.getServer().getTicks();
        var signed=bot==null?null:StaffEconomy.read(owner).civilianWork(bot.getUuid());
        if(!LiveHiring.human(owner) || !owner.getServer().isOnThread() || signed==null
                || !AdvancedPriorities.eligible(bot) || !bot.isAlive() || bot.getServerWorld()!=owner.getServerWorld()
                || explicitOrder(bot) || AdvancedPriorities.survival(bot) || ResidentSurvival.blocksAutonomy(bot)
                || bot.isUsingItem() || bot.hasVehicle())
            return new SurvivalSkills.Result(Skill.SELL_AT_SHOP,Status.BLOCKED,"人员、合同或当前任务不可用，未派工。",now);
        playerOrder(bot);
        var sessions=SESSIONS.computeIfAbsent(bot.getServer(),unused->new HashMap<>());
        var s=sessions.get(bot.getUuid());
        if(s==null || s.bot!=bot || s.world!=bot.getServerWorld()) {
            if(s!=null) s.retire();
            s=new Session(bot); sessions.put(bot.getUuid(),s);
        }
        beginSkill(s,Skill.SELL_AT_SHOP,now);
        s.saleOwner=owner.getUuid(); s.saleContract=signed.contract(); s.nextTrade=0;
        s.gathered.clear();
        for(Item item:java.util.List.of(Items.COAL,Items.RAW_IRON,Items.RAW_COPPER,Items.DIAMOND))
            s.gathered.put(item,count(bot,item));
        return new SurvivalSkills.Result(Skill.SELL_AT_SHOP,Status.RUNNING,"收到，我把背包矿石带去可交易的商店。",now);
    }

    private static boolean saleAuthorized(Session s) {
        if(s==null || s.skill!=Skill.SELL_AT_SHOP || s.saleOwner==null) return false;
        var owner=s.world.getServer().getPlayerManager().getPlayer(s.saleOwner);
        if(owner==null || !owner.isAlive() || owner.getServerWorld()!=s.world) return false;
        var signed=StaffEconomy.read(owner).civilianWork(s.bot.getUuid());
        return signed!=null && signed.contract().equals(s.saleContract);
    }

    private static void beginSkill(Session s, Skill skill, int now) {
        s.brain.interrupt(now);
        SocietyBotsMod.cancelSurvivalDecision(s.bot.getUuid());
        s.scanner.reset(SurvivalWalk.cell(s.bot.getBlockPos()));
        s.resourceGoal=null;
        // A fresh call can resume the same admitted tree even after its crown/root connectivity
        // changed through our own cuts. Every remaining block still passes live harvest checks.
        if(skill!=Skill.CHOP_TREE || s.treeStand==null || !SurvivalWalk.groundStance(SurvivalWalk.cell(s.bot.getBlockPos()),SurvivalWalk.cell(s.treeStand)))
            clearTree(s);
        if(skill==Skill.CHOP_TREE) s.treeWalkFailures.clear();
        s.treeDrops=skill==Skill.CHOP_TREE?new HarvestPickupLedger<>(s.bot.getUuid(),64,6000):null;
        s.collectedWood=0;
        s.skill = skill;
        s.waitingForScout = false;
        s.skillDeadline = now + 12000;
        s.harvested = 0;
        s.initialTimber = timber(s.bot);
        s.initialResources = resourceStock(s.bot);
        s.next = now;
    }

    private static void finishSkill(Session s, Status status, String reason, int now) {
        boolean unreachableTree=s.skill==Skill.CHOP_TREE && status==Status.BLOCKED && reason.equals("tree_walk_unreachable");
        if(unreachableTree) blacklistTree(s,now);
        boolean keepTree=!unreachableTree && s.skill==Skill.CHOP_TREE && !s.tree.isEmpty() && s.treeStand!=null
            && !reason.equals("player_order") && !reason.startsWith("preempted:")
            && SurvivalWalk.groundStance(SurvivalWalk.cell(s.bot.getBlockPos()),SurvivalWalk.cell(s.treeStand));
        s.scheduler.suspend(s);
        s.scout.observePosition(s.bot.getBlockPos(), now);
        if (s.skill != null) {
            if (s.skill == Skill.EXPLORE_WILDERNESS && status != Status.SUCCESS) s.scout.coolDown(now);
            s.scout.substituteFinished(s.skill, status, now);
            s.result = new SurvivalSkills.Result(s.skill, status, reason, now);
            LOG.info("SB_SKILL bot={} skill={} status={} reason={} tree_root={} stand={}", s.bot.getName().getString(), s.skill.id(), status, reason, s.treeRoot, s.treeStand);
            if (status != Status.SUCCESS) {
                s.recentBlocks.addLast(s.skill.id() + ":" + reason);
                while (s.recentBlocks.size() > 4) s.recentBlocks.removeFirst();
            }
        }
        if(s.saleOwner!=null) s.gathered.clear();
        s.saleOwner=null; s.saleContract=null;
        s.skill = null;
        if(!keepTree) clearTree(s);
        s.treeDrops=null;s.drops=null;
        s.stop();
        s.next = now + REST;
        s.blockReason = status == Status.SUCCESS ? "none" : reason;
    }
    private static void clearTree(Session s) {
        s.tree.clear();s.treeWalkFailures.clear();s.treeRoot=null;s.treeStand=null;
    }

    private static boolean explicitOrder(ServerPlayerEntity bot) {
        var server = bot.getServer(); var id = bot.getUuid();
        return HiredStandby.assigned(server, id) || WorkAssignments.busy(server, id)
                || LiveWork.busy(server, id) || ConstructionWork.busy(server, id) || MilitaryWork.busy(server, id)
                || BlueprintProjects.explicitBusy(server, id) || ProfessionActions.busy(server, id)
                || QuickWarOrders.hasOrder(server, id) || ChatOrderIntake.pendingOrder(server, id)
                || LiveWork.pendingOrder(server, id) || ProfessionActions.pendingOrder(server, id)
                || SocietyBotsMod.pendingChatOrder(bot);
    }

    /** Call when an authorized explicit order is accepted, before its first action/model request. */
    static void playerOrder(ServerPlayerEntity bot) {
        if (bot == null || bot.getServer() == null || !bot.getServer().isOnThread()) return;
        Session s = current(bot);
        if (s == null) return;
        int now = bot.getServer().getTicks();
        s.brain.interrupt(now);
        SocietyBotsMod.cancelSurvivalDecision(bot.getUuid());
        finishSkill(s, Status.BLOCKED, "player_order", now);
    }

    static String diagnostic(ServerPlayerEntity bot) {
        Session s = current(bot);
        if (s == null) return "decision=no_active_session skill=none routine=none block_reason=unobserved";
        String decision = s.priority == null ? "unobserved" : s.priority.name();
        String routine = s.drops != null ? "COLLECT" : s.job != null ? s.job.goal().name() : "WAIT_OR_PLAN";
        return "decision=" + decision + " skill=" + (s.skill == null ? "none" : s.skill.id())
            + " routine=" + routine + " target=" + (s.job == null ? "none" : s.job.target())
            + " block_reason=" + s.blockReason + " next_plan_tick=" + s.next
            + " last_result=" + (s.result == null ? "none" : s.result.id()+":"+s.result.status()+":"+s.result.reason())
            + " tree_root=" + s.treeRoot + " tree_stand=" + s.treeStand + " tree_collected=" + s.collectedWood
            + " home_base=" + ResidentCamp.stage(bot)
            + s.brain.diagnostic();
    }

    /** The shared vanilla pickup point covers both collect() and later player collisions. */
    public static void pickedUp(ServerPlayerEntity player, ItemEntity item, int before, int remaining) {
        ServerWorld world = player.getServerWorld();
        int now = world.getServer().getTicks();
        for (Session s : SESSIONS.getOrDefault(world.getServer(), Map.of()).values()) {
            if (s.world != world) continue;
            if(s.treeDrops!=null) {
                var wood=s.treeDrops.pickup(player.getUuid(),item.getUuid(),before,remaining,now);
                if(wood!=null && s.bot==player) s.collectedWood+=wood.count();
            }
            var credit = s.harvestDrops.pickup(player.getUuid(), item.getUuid(), before, remaining, now);
            if (credit != null && s.bot == player && sellable(credit.item())) {
                s.gathered.merge(credit.item(), credit.count(), Integer::sum);
                ProfessionTrace.step(s.bot, dev.societybots.core.BotOccupation.Profession.MINER, "COLLECT");
            }
        }
    }

    public static void mergedDrops(ItemEntity target, ItemEntity source, int moved, int sourceRemaining) {
        if (!(target.getWorld() instanceof ServerWorld world)) return;
        int now = world.getServer().getTicks();
        for (Session s : SESSIONS.getOrDefault(world.getServer(), Map.of()).values()) {
            if (s.world != world) continue;
            s.harvestDrops.merge(target.getUuid(), source.getUuid(), moved, sourceRemaining, now);
            if(s.treeDrops!=null) s.treeDrops.merge(target.getUuid(),source.getUuid(),moved,sourceRemaining,now);
            // The source UUID can disappear or grow into an older stack; keep following the real
            // vanilla merge target instead of treating disappearance as proof of our pickup.
            if(s.drops!=null && moved>0 && s.drops.items().containsKey(source.getUuid())) {
                s.drops.items().put(target.getUuid(),target.getStack().copy());
                if(sourceRemaining<=0) s.drops.items().remove(source.getUuid());
                else s.drops.items().put(source.getUuid(),source.getStack().copy());
            }
        }
    }

    static void yieldMotion(ServerPlayerEntity bot) {
        var s = current(bot);
        if (s != null) s.pauseWork();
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
            case ORE, IRON, FUEL, CUT, STAIR -> "开采矿石";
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

    static boolean homeWorkAllowed(ServerPlayerEntity bot) {
        return bot != null && bot.isAlive() && AdvancedPriorities.eligible(bot)
                && !bot.isCreative() && !bot.isSpectator() && !explicitOrder(bot) && !preempted(bot);
    }

    private static boolean preempted(ServerPlayerEntity bot) {
        ServerWorld world = bot.getServerWorld();
        MinecraftServer server = world.getServer();
        UUID id = bot.getUuid();
        var session=current(bot);
        boolean orderedSale=saleAuthorized(session);
        return session!=null && session.saleOwner!=null && !orderedSale
                || !AdvancedPriorities.autonomous(bot) && !orderedSale || explicitOrder(bot)
                || BlueprintProjects.explicitBusy(server, id) || ProfessionActions.busy(server, id)
                || VillageSettlements.autonomousWalking(world, id)
                || LiveHiring.negotiating(server, id) || ResidentSurvival.blocksAutonomy(bot)
                || bot.isUsingItem() || bot.hasVehicle();
    }

    private static void tick(MinecraftServer server) {
        Map<UUID, Session> sessions = SESSIONS.computeIfAbsent(server, unused -> new HashMap<>());
        Set<UUID> present = new HashSet<>();
        int now = server.getTicks();
        var residents=new ArrayList<>(server.getPlayerManager().getPlayerList());
        java.util.Collections.rotate(residents,residents.isEmpty()?0:now%residents.size());
        for (ServerPlayerEntity bot : residents) {
            if (!AdvancedPriorities.eligible(bot) || !bot.isAlive()) continue;
            UUID id = bot.getUuid();
            present.add(id);
            Session s = sessions.get(id);
            if (s == null || s.bot != bot || s.world != bot.getServerWorld()) {
                if (s != null) s.retire();
                s = new Session(bot);
                sessions.put(id, s);
            }
            pollDecision(s, now);
            s.harvestDrops.expire(now);
            if (now >= s.nextHomeCheck) {
                ResidentCamp.observe(bot);
                s.nextHomeCheck = now + 600;
            }
            if (Math.floorMod(now + id.hashCode(), 100) == 0) WorldCounters.observeShops(bot);
            var priority = AdvancedPriorities.level(bot);
            if (s.priority != priority) {
                s.priority = priority;
                LOG.info("SB_ARBITRATION bot={} level={}",bot.getName().getString(),priority);
            }
            if (preempted(bot)) {
                if(!explicitOrder(bot) && (ResidentSurvival.blocksAutonomy(bot) || bot.isUsingItem())) {
                    s.scheduler.tick(s);s.pauseWork();continue;
                }
                s.brain.interrupt(now);
                SocietyBotsMod.cancelSurvivalDecision(bot.getUuid());
                if (s.skill == Skill.FORAGE_AND_EAT && !explicitOrder(bot)
                        && (ResidentSurvival.busy(server, id) || bot.isUsingItem())) {
                    s.stop();
                    if (now >= s.skillDeadline) finishSkill(s, Status.BLOCKED, "self_care_timeout", now);
                    continue;
                }
                finishSkill(s, Status.BLOCKED, "preempted:" + priority, now);
                s.blockReason = "preempted:" + priority;
                s.next = now + REST;
                continue;
            }
            HiredStandby.yieldMotion(bot);
            ResidentBreaks.interrupt(server, id);
            // Server tick callback runs after all existing explicit work handlers.
            s.scheduler.tick(s);
            if(s.scheduler.current()!=PriorityScheduler.Chain.WORK) continue;
            if (!AdvancedPriorities.autonomous(bot)) continue;
            // Resolve useful work at the verified stand before camp movement, model proposals or
            // scout cooldowns can send a resident to the canopy or another resource locale.
            if(s.skill==null && s.job==null && s.drops==null && now>=s.next
                    && s.bot.getHungerManager().getFoodLevel()>=18 && (timber(bot)<16 || !s.tree.isEmpty())
                    && preferLocalChop(s,now)) continue;
            if (s.skill == null && s.job == null && s.drops == null && !s.brain.inFlight() && now >= s.nextCamp
                    && campMayRelocate(!s.tree.isEmpty(),now,s.next)) {
                s.nextCamp = now + 80;
                if (campStep(s, now)) continue;
            }
            think(s, now);
        }
        sessions.entrySet().removeIf(entry -> {
            if (present.contains(entry.getKey())) return false;
            entry.getValue().retire();
            return true;
        });
        SurvivalRuntime.probe(server);
        if (sessions.isEmpty()) SESSIONS.remove(server);
    }

    private static void think(Session s, int now) {
        s.scout.observePosition(s.bot.getBlockPos(), now);
        boolean running = s.skill != null || s.job != null || s.drops != null;
        if (!running && s.waitingForScout) {
            // Camp work can update next in the meantime; the scout deadline itself never slides.
            s.next = s.scout.retryAt(now);
            if (!IndependentAutonomyPolicy.ready(now, s.next) || preempted(s.bot)) return;
            s.waitingForScout = false;
            // Consume a fresh rules decision at expiry, including across the signed tick wrap.
            applyDecision(s, s.brain.rules(now, snapshot(s, now), "scout_retry"));
            return;
        }
        if (!running && !IndependentAutonomyPolicy.ready(now, s.next)) return;
        if (!s.brain.ready(now, running, preempted(s.bot), lastSkillResult(s.bot))) return;
        var snapshot = snapshot(s, now);
        if (!SocietyBotsMod.survivalModelEnabled() || !s.brain.modelReady(now)) {
            applyDecision(s, s.brain.rules(now, snapshot,
                    SocietyBotsMod.survivalModelEnabled() ? "model_cooldown" : "disabled"));
            return;
        }
        var ticket = s.brain.begin(now, s.result);
        s.pendingDecision = new PendingDecision(ticket, snapshot, SocietyBotsMod.ordinaryStamp(s.bot),
                SocietyBotsMod.requestSurvivalDecision(s.bot.getUuid(), snapshot.json()));
    }

    private static void pollDecision(Session s, int now) {
        var pending = s.pendingDecision;
        if (pending == null || !pending.future().isDone()) return;
        s.pendingDecision = null;
        var bot = s.bot;
        var server = s.world.getServer();
        boolean valid = current(bot) == s && bot.getServerWorld() == s.world
                && server.getPlayerManager().getPlayer(bot.getUuid()) == bot && bot.isAlive()
                && java.util.Objects.equals(pending.stamp(), SocietyBotsMod.ordinaryStamp(bot))
                && AdvancedPriorities.eligible(bot) && !preempted(bot)
                && s.skill == null && s.job == null && s.drops == null;
        if (!valid) s.brain.interrupt(now);
        s.brain.poll(pending.ticket(), now, pending.future(), valid ? snapshot(s, now) : pending.snapshot())
                .ifPresent(decision -> applyDecision(s, decision));
    }

    private static SurvivalBrain.Snapshot snapshot(Session s, int now) {
        int food = 0;
        for (int slot = 0; slot < 36; slot++) {
            var stack = s.bot.getInventory().getStack(slot);
            if (stack.isFood()) food += stack.getCount();
        }
        boolean toolsMissing = stage0Needed(s.bot);
        boolean home = VillageSettlements.settledHome(s.world, s.bot.getUuid()) != null;
        int stock = now < s.nextTrade ? 0 : s.gathered.entrySet().stream()
                .filter(e -> e.getValue() >= MARKET_STOCK && count(s.bot, e.getKey()) >= MARKET_STOCK)
                .mapToInt(e -> Math.min(e.getValue(), count(s.bot, e.getKey()))).sum();
        return new SurvivalBrain.Snapshot(s.skill == null ? "none" : s.skill.id(), s.result,
                timber(s.bot), resourceStock(s.bot), food, s.bot.getHungerManager().getFoodLevel(),
                toolsMissing, WorldCounters.rememberedShopAvailable(s.bot), stock, home,
                toolsMissing ? "starter_tools" : home ? "paid_worker_or_nobility" : ResidentCamp.stage(s.bot),
                new ArrayList<>(s.recentBlocks));
    }

    private static void applyDecision(Session s, SurvivalBrain.Decision decision) {
        int now = s.world.getServer().getTicks();
        s.scout.observePosition(s.bot.getBlockPos(), now);
        Skill selected = s.scout.automaticSkill(decision.choice().skill(), now, timber(s.bot), stage0Needed(s.bot));
        if (selected == null) {
            s.waitingForScout = true;
            s.next = s.scout.retryAt(now);
            s.blockReason = "scout_substitutes_exhausted";
            LOG.info("SB_BRAIN bot={} source={} skill=none accepted=WAIT reason={} next_plan_tick={}",
                    s.bot.getName().getString(), decision.source(), s.blockReason, s.next);
            return;
        }
        // requestSkill rechecks the live authority, self-care, inventory and execution gates.
        var result = requestSkill(s.bot, selected.id());
        if (result.status() != Status.RUNNING) s.blockReason = result.reason();
        LOG.info("SB_BRAIN bot={} source={} skill={} accepted={} fallback={}", s.bot.getName().getString(),
                decision.source(), selected.id(), result.status(), decision.failure());
    }

    private static void plan(Session s, int now) {
        s.blockReason = "none";
        s.retry.values().removeIf(deadline -> IndependentAutonomyPolicy.ready(now, deadline));
        s.scout.expire(now);
        s.next = now + REST;
        BlockPos home = VillageSettlements.settledHome(s.world, s.bot.getUuid());
        BlockPos personal = home == null ? ResidentCamp.safeHome(s.bot) : home;
        BlockPos anchor = personal == null ? s.bot.getBlockPos() : personal;
        if ((s.skill == Skill.CHOP_TREE || s.skill == Skill.MINE_RESOURCE)
                && s.bot.getInventory().getEmptySlot()<0) {
            finishSkill(s,Status.MISSING,"inventory_space",now);
            return;
        }
        if(s.skill==Skill.CHOP_TREE && s.harvested>0) {
            finishSkill(s,chopResult(s.harvested,s.collectedWood,true),s.collectedWood>0?"tree_log_collected":"tree_drops_missing",now);
            return;
        }
        if (!s.tree.isEmpty()) { continueTree(s, now); return; }
        switch (s.skill) {
            case CHOP_TREE -> {
                if (!chooseResource(s, now, anchor, Goal.WOOD)) finishSkill(s, Status.MISSING, "natural_tree", now);
            }
            case MINE_RESOURCE -> {
                if (s.harvested > 0) finishSkill(s, resourceStock(s.bot)>s.initialResources ? Status.SUCCESS : Status.BLOCKED,
                        resourceStock(s.bot)>s.initialResources ? "resource_collected" : "resource_drops_missing", now);
                else if (!chooseResource(s, now, anchor, Goal.ORE) && !chooseStair(s, now))
                    finishSkill(s, Status.MISSING, "safe_wilderness_or_suitable_pickaxe", now);
            }
            case CRAFT_AND_SMELT -> {
                if (!stage0Needed(s.bot)) finishSkill(s, Status.SUCCESS, "iron_tools_ready", now);
                else {
                    stage0(s, now, anchor);
                    if (s.job == null && !s.blockReason.equals("none"))
                        finishSkill(s, Status.MISSING, s.blockReason, now);
                }
            }
            case FORAGE_AND_EAT -> {
                if (!ResidentSurvival.needsForage(s.bot) && !ResidentSurvival.mustSuspend(s.bot))
                    finishSkill(s, Status.SUCCESS, "hunger_safe", now);
                else if (!chooseResource(s, now, anchor, Goal.FOOD))
                    finishSkill(s, Status.MISSING, "safe_food", now);
            }
            case EXPLORE_WILDERNESS -> {
                var selection = chooseScout(s, now, anchor);
                if (selection != IndependentAutonomyScout.Selection.FOUND)
                    finishSkill(s, Status.BLOCKED, selection.reason(), now);
            }
            case SELL_AT_SHOP -> {
                if (!considerMarket(s, now)) finishSkill(s, Status.MISSING, "sale_stock_or_legal_shop", now);
                else if (s.job == null) finishSkill(s, Status.SUCCESS, "sale_completed", now);
            }
            case ADVANCE_CAREER -> {
                if (!LightBuyerAccess.liveIndependent(s.bot)) finishSkill(s, Status.BLOCKED, "independent_resident_required", now);
                else if (stage0Needed(s.bot)) finishSkill(s, Status.MISSING, "starter_tools", now);
                else if (VillageSettlements.settledHome(s.world, s.bot.getUuid()) == null) {
                    if (!ResidentCamp.readyForPaidHome(s.bot)) {
                        if (!campStep(s, now)) finishSkill(s, Status.MISSING, s.blockReason, now);
                        return;
                    }
                    boolean moved = VillageSettlements.advanceCareerHome(s.bot);
                    finishSkill(s, moved ? Status.SUCCESS : Status.MISSING, moved ? "home_purchase_or_build_progress" : "land_reserve_site_or_materials", now);
                } else if (dev.societybots.militia.LightUnitEconomy.purchaseForCareer(s.bot)) {
                    finishSkill(s, Status.SUCCESS, "bank_worker_buyout_completed", now);
                } else {
                    boolean advanced = LiveNobility.advanceCareer(s.bot);
                    finishSkill(s, advanced ? Status.SUCCESS : Status.MISSING, advanced ? "nobility_application_submitted" : "paid_worker_or_nobility_qualification", now);
                }
            }
        }
    }

    private static boolean campStep(Session s, int now) {
        var step = ResidentCamp.advance(s.bot);
        s.blockReason = step.reason();
        if (step.walkTo() != null) {
            var route = SurvivalWalk.toExactPoint(s.bot, step.walkTo())
                    .map(walk -> walk.restrict(p -> safeWalk(s.bot, p))).orElse(null);
            if (route == null) return false;
            s.job = new Job(Goal.SCOUT, step.walkTo(), null, route, now + 1200);
            return true;
        }
        s.next = now + REST;
        return step.progressed();
    }

    private static int resourceStock(ServerPlayerEntity bot) {
        return count(bot,Items.COAL)+count(bot,Items.RAW_IRON)+count(bot,Items.RAW_COPPER)
                +count(bot,Items.DIAMOND)+count(bot,Items.COBBLESTONE)+count(bot,Items.COBBLED_DEEPSLATE);
    }

    private static int timber(ServerPlayerEntity bot) {
        int n = 0;
        for (int slot=0; slot<36; slot++) {
            var stack=bot.getInventory().getStack(slot);
            if (!stack.hasNbt() && stack.getItem() instanceof net.minecraft.item.BlockItem block
                    && block.getBlock().getDefaultState().isIn(BlockTags.LOGS)) n += stack.getCount();
        }
        return n;
    }

    private static TargetScanner.Sample scanSample(Session s,CellPos p) {
        BlockPos at=SurvivalWalk.block(p);
        if(!SurvivalWalk.loaded(s.world,at)) return new TargetScanner.Sample(TargetScanner.Kind.OTHER,"unloaded",false);
        var state=s.world.getBlockState(at);
        TargetScanner.Kind kind=state.isAir()?TargetScanner.Kind.AIR:state.isIn(BlockTags.DIRT)?TargetScanner.Kind.ROOT:
            state.isIn(BlockTags.LOGS)?TargetScanner.Kind.LOG:state.isIn(BlockTags.LEAVES)?
            (state.contains(LeavesBlock.PERSISTENT) && !state.get(LeavesBlock.PERSISTENT)?TargetScanner.Kind.NATURAL_LEAF:TargetScanner.Kind.PERSISTENT_LEAF):
            state.isOf(Blocks.FARMLAND)?TargetScanner.Kind.FARMLAND:state.isOf(Blocks.SWEET_BERRY_BUSH) && state.get(SweetBerryBushBlock.AGE)==3?TargetScanner.Kind.FOOD:
            oreState(state)?TargetScanner.Kind.ORE:TargetScanner.Kind.OTHER;
        return new TargetScanner.Sample(kind,kind==TargetScanner.Kind.LOG?"log":Registries.BLOCK.getId(state.getBlock()).toString(),true);
    }
    private static boolean oreState(BlockState state) {
        return state.isIn(BlockTags.COAL_ORES) || state.isIn(BlockTags.IRON_ORES) || state.isIn(BlockTags.COPPER_ORES)
            || state.isIn(BlockTags.GOLD_ORES) || state.isIn(BlockTags.REDSTONE_ORES) || state.isIn(BlockTags.LAPIS_ORES)
            || state.isIn(BlockTags.DIAMOND_ORES) || state.isIn(BlockTags.EMERALD_ORES);
    }
    private static boolean chooseResource(Session s,int now,BlockPos ignoredAnchor,Goal goal) {
        var budget=SurvivalRuntime.of(s.bot.getServer()).budget;
        if(goal==Goal.WOOD) {
            // Crafting's wood dependency uses the same chop atom and pickup proof as direct work.
            // This local admission precedes escape and the forest-wide scanner.
            if(s.skill==Skill.CRAFT_AND_SMELT) {
                finishSkill(s,Status.MISSING,"natural_tree_dependency",now);
                beginSkill(s,Skill.CHOP_TREE,now);
            }
            if(!s.tree.isEmpty()) { continueTree(s,now);return true; }
            if(acquireGroundTree(s,now)) { if(!s.tree.isEmpty()) continueTree(s,now);s.next=now+1;return true; }
            return false;
        }
        s.blacklist.clearExpired(now);
        // Finish the bounded six-connected component before selecting another part of the same tree/vein.
        if(s.blacklist.flooding()) {
            int tokens=0;while(tokens<48 && budget.scan()) tokens++;
            s.blacklist.floodStep(p->scanSample(s,p).family(),tokens);s.next=now+1;return true;
        }
        var phase=s.escape.phase(now);
        if(phase==EscapeController.Phase.COOLDOWN) { s.next=now+20;return true; }
        if(phase!=EscapeController.Phase.WORK) {
            if(chooseEscape(s,now)) return true;
            s.escape.failed(now);s.next=now+20;return true;
        }
        var candidates=s.scanner.step(SurvivalWalk.cell(s.bot.getBlockPos()),p->scanSample(s,p),p->s.blacklist.isBlocked(p,now),budget,48,
            Set.of(goal==Goal.FOOD?TargetScanner.Kind.FOOD:TargetScanner.Kind.ORE));
        for(var candidate:candidates) {
            boolean match=switch(goal) { case FOOD->candidate.kind()==TargetScanner.Kind.FOOD;
                default->candidate.kind()==TargetScanner.Kind.ORE; };
            if(!match) continue;
            BlockPos p=SurvivalWalk.block(candidate.pos());
            if(s.retry.containsKey(p) || !ownedOrUntouched(s.bot,p)) { s.scanner.consumed(candidate.pos());continue; }
            var state=s.world.getBlockState(p);
            if(goal!=Goal.FOOD && (!matches(s.world,p,state,goal) || tool(s.bot,state)<0 || !safeExcavation(s,p))) continue;
            // Cheap approach check before submitting A*: a loaded, permitted body stance with support.
            if(!cheapApproach(s,p)) { s.scanner.consumed(candidate.pos());continue; }
            boolean close=SurvivalWalk.reachable(s.bot,p);
            BlockPos foodStand=goal==Goal.FOOD?foodStance(s.bot,p):null;
            var route=close && goal!=Goal.FOOD?null:(foodStand==null?SurvivalWalk.toInteraction(s.bot,p):SurvivalWalk.toExactPoint(s.bot,foodStand)).map(r->r.restrict(at->safeWalk(s.bot,at))).orElse(null);
            if(close || route!=null) { s.job=new Job(goal,p,state,route,now+1600);s.scanner.consumed(candidate.pos());return true; }
        }
        s.next=now+1;
        return !s.scanner.done();
    }
    private static boolean cheapApproach(Session s,BlockPos p) {
        boolean wood=s.world.getBlockState(p).isIn(BlockTags.LOGS);
        if(wood && SurvivalWalk.verifiedGround(s.bot,SurvivalWalk.groundFeet(s.bot)) && SurvivalWalk.reachable(s.bot,p)) return true;
        if(!wood && SurvivalWalk.reachable(s.bot,p)) return true;
        for(var at:SurvivalWalk.interactionStances(SurvivalWalk.cell(p),SurvivalWalk.cell(p),s.bot.getStandingEyeHeight())) {
            var stance=SurvivalWalk.block(at);
            if(!SurvivalWalk.loaded(s.world,stance) || !SurvivalWalk.loaded(s.world,stance.down())) continue;
            if(wood && (!SurvivalWalk.groundStance(at,SurvivalWalk.cell(s.bot.getBlockPos()))
                    || SurvivalWalk.treeSupport(s.world.getBlockState(stance.down())))) continue;
            if(SurvivalWalk.loaded(s.world,stance) && safeWalk(s.bot,stance)
                    && safeWalk(s.bot,stance.up())
                    && WalkTerrain.standable(s.world,stance)) return true;
        }
        return false;
    }
    static boolean groundTreeTarget(BlockPos p,BlockPos feet) {
        long dx=p.getX()-feet.getX(),dz=p.getZ()-feet.getZ();
        return dx*dx+dz*dz<=64 && p.getY()>=feet.getY()-1 && p.getY()<=feet.getY()+4;
    }

    private static boolean preferLocalChop(Session s,int now) {
        if(s.tree.isEmpty() && !acquireGroundTree(s,now)) return false;
        if(s.tree.isEmpty()) return true; // Bounded recognition in progress; keep the safe stand.
        beginSkill(s,Skill.CHOP_TREE,now);
        continueTree(s,now);
        return true;
    }
    static boolean campMayRelocate(boolean admittedTree,int now,int nextWork) {
        return !admittedTree && IndependentAutonomyPolicy.ready(now,nextWork);
    }

    private static boolean acquireGroundTree(Session s,int now) {
        s.blacklist.clearExpired(now);
        if(s.blacklist.flooding()) {
            var budget=SurvivalRuntime.of(s.bot.getServer()).budget;
            int tokens=0;while(tokens<48 && budget.scan()) tokens++;
            s.blacklist.floodStep(p->scanSample(s,p).family(),tokens);
            return true;
        }
        if(!SurvivalWalk.verifiedGround(s.bot,SurvivalWalk.groundFeet(s.bot))) return false;
        var at=SurvivalWalk.cell(SurvivalWalk.groundFeet(s.bot));
        if(now>=s.groundScanUntil) { s.groundTrees.reset(at);s.groundScanUntil=now+200; }
        s.groundTrees.step(at,p->scanSample(s,p),SurvivalRuntime.of(s.bot.getServer()).budget,48);
        if(!s.groundTrees.done()) return true;
        var tree=s.groundTrees.tree(p->s.blacklist.isBlocked(p,now)).orElse(null);
        if(tree==null) return false;
        return prepareTree(s,tree,now);
    }
    private static boolean chooseEscape(Session s,int now) {
        int radius=s.escape.radius();
        int rotation=Math.floorMod(s.cursor++,4);
        Direction d=Direction.Type.HORIZONTAL.stream().skip(rotation).findFirst().orElse(Direction.NORTH);
        BlockPos p=s.bot.getBlockPos().offset(d,radius);
        if(!SurvivalWalk.loaded(s.world,p) || !safeWalk(s.bot,p)) return false;
        var route=SurvivalWalk.toExactPoint(s.bot,p).map(r->r.restrict(at->safeWalk(s.bot,at))).orElse(null);
        if(route==null) return false;
        if(s.escape.phase(now)==EscapeController.Phase.ABANDON_REGION) s.scanner.reset(SurvivalWalk.cell(p));
        s.job=new Job(Goal.SCOUT,p,null,route,now+1200);return true;
    }
    private static void blacklist(Session s,BlockPos p,int now) {
        var at=SurvivalWalk.cell(p);s.blacklist.reportFail(at,FailureBlacklist.Reason.PATH_FAIL,now);
        var sample=scanSample(s,at);
        if(sample.kind()==TargetScanner.Kind.LOG || sample.kind()==TargetScanner.Kind.ORE) s.blacklist.beginFlood(at,sample.family(),now);
    }

    private static void blacklistTree(Session s,int now) {
        blacklistTree(s.blacklist,s.treeRoot==null?null:SurvivalWalk.cell(s.treeRoot),
            s.tree.keySet().stream().map(SurvivalWalk::cell).toList(),p->scanSample(s,p),now);
        s.groundScanUntil=0;
    }
    static void blacklistTree(FailureBlacklist blacklist,CellPos root,Collection<CellPos> logs,
                              java.util.function.Function<CellPos,TargetScanner.Sample> read,int now) {
        CellPos seed=null;
        // Seed from surviving logs if earlier successful cuts have removed the original root.
        for(var p:logs) if(read.apply(p).kind()==TargetScanner.Kind.LOG) {
            blacklist.reportFail(p,FailureBlacklist.Reason.PATH_FAIL,now);
            if(seed==null) seed=p;
        }
        if(root!=null) {
            blacklist.reportFail(root,FailureBlacklist.Reason.PATH_FAIL,now);
            if(read.apply(root).kind()==TargetScanner.Kind.LOG) seed=root;
        }
        if(seed!=null) blacklist.beginFlood(seed,"log",now);
    }

    private static BlockPos foodStance(ServerPlayerEntity bot, BlockPos p) {
        if (bot.getBlockY() != p.getY()) return null;
        for (Direction direction : Direction.Type.HORIZONTAL) {
            BlockPos side = p.offset(direction);
            if (safeWalk(bot, side) && SurvivalWalk.toPoint(bot, side).isPresent()) return side;
        }
        return null;
    }

    private static IndependentAutonomyScout.Selection chooseScout(Session s, int now, BlockPos anchor) {
        var selection = s.scout.choose(s.bot.getBlockPos(), Math.floorMod(s.cursor++, 8), now,
                pos -> !s.retry.containsKey(pos) && safeWalk(s.bot, pos) && WalkTerrain.standable(s.world, pos)
                        && groundResourceScout(s.skill,s.bot.getBlockPos(),pos,
                            s.world.getBlockState(pos.down()).isIn(BlockTags.LEAVES) || s.world.getBlockState(pos.down()).isIn(BlockTags.LOGS))
                        && VillageSettlements.noConstructionInBand(s.world, pos),
                pos -> prepareScout(s, pos, now));
        // Also terminates a crafting fallback in this plan pass instead of waiting for its 6000-tick timeout.
        if (selection != IndependentAutonomyScout.Selection.FOUND) s.blockReason = selection.reason();
        return selection;
    }

    static boolean groundResourceScout(Skill skill,BlockPos start,BlockPos target,boolean treeSupport) {
        return skill!=Skill.CHOP_TREE && skill!=Skill.CRAFT_AND_SMELT && skill!=Skill.EXPLORE_WILDERNESS
            || !treeSupport && Math.abs(target.getY()-start.getY())<=1;
    }

    private static boolean prepareScout(Session s, BlockPos pos, int now) {
        var anchor=s.treeStand==null?SurvivalWalk.groundFeet(s.bot):s.treeStand;
        if(!SurvivalWalk.groundStance(SurvivalWalk.cell(pos),SurvivalWalk.cell(anchor))) return false;
        SurvivalWalk route = SurvivalWalk.toExactPoint(s.bot, pos)
            .map(r -> r.grounded(anchor).restrict(p -> safeWalk(s.bot, p))).orElse(null);
        if (route != null && route.prepareScout()) {
            s.job = new Job(Goal.SCOUT, pos, null, route, now + 1200);
            return true;
        }
        if (route != null) route.stop();
        return false;
    }

    private static boolean safeWalk(ServerPlayerEntity bot, BlockPos pos) {
        return IndependentAutonomyPolicy.mayTraverse(SurvivalWalk.loaded(bot.getServerWorld(), pos),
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
            if (!oreState(state)) return false;
            for (Direction d : Direction.values()) {
                BlockPos neighbor = pos.offset(d);
                if (SurvivalWalk.loaded(world, neighbor) && world.getBlockState(neighbor).isAir()) return true;
            }
            return false;
        }
        return state.isIn(BlockTags.LOGS); // Natural-tree admission belongs to TargetScanner connectivity.
    }

    private static int tool(ServerPlayerEntity bot, BlockState state) {
        if(bot.getMainHandStack().isSuitableFor(state)) return bot.getInventory().selectedSlot;
        for (int slot = 0; slot < 36; slot++) {
            if (bot.getInventory().getStack(slot).isSuitableFor(state)) return slot;
        }
        return -1;
    }

    private static void advance(Session s, int now) {
        Job job = s.job;
        if (now >= job.deadline() || !(job.goal() == Goal.MARKET ? shopWalk(s.bot, job.target()) : safeWalk(s.bot, job.target()))) {
            fail(s, job, now);
            return;
        }
        if (job.route() != null) {
            SurvivalWalk.Result step = job.route().tick();
            if (step == SurvivalWalk.Result.MOVING) return;
            job.route().stop();
            if (step == SurvivalWalk.Result.BLOCKED) {
                // An obsolete route can finish just as the bot enters harvest reach.
                // The normal live target/authority checks below still precede every cut.
                if(job.goal()!=Goal.WOOD || !SurvivalWalk.reachable(s.bot,job.target())) {
                    if(job.goal()==Goal.WOOD) treeWalkFailed(s,job,job.route().blockReason(),now);
                    else fail(s,job,now);
                    return;
                }
            }
            if (job.goal() == Goal.MARKET) {
                s.stop();
                boolean sold = sell(s, now);
                finishSkill(s, sold ? Status.SUCCESS : Status.BLOCKED, sold ? "sale_completed" : "live_shop_refused", now);
                return;
            }
            if (job.goal() == Goal.SCOUT) {
                s.escape.progress();s.scanner.reset(SurvivalWalk.cell(s.bot.getBlockPos()));
                LOG.debug("BOT_AUTONOMY scout {} {}", s.bot.getName().getString(), job.target());
                s.stop();
                if (s.skill == Skill.EXPLORE_WILDERNESS) finishSkill(s, Status.SUCCESS, "loaded_wilderness_reached", now);
                s.next = now + REST;
                return;
            }
            if (job.goal() == Goal.STAIR) {
                s.mineIndex++;
                s.stop();
                s.next = now + 1;
                return;
            }
            s.job = new Job(job.goal(), job.target(), job.original(), null, job.deadline());
        }
        if(job.goal()==Goal.WOOD && (s.treeStand==null || !SurvivalWalk.verifiedGround(s.bot,s.treeStand))) {
            treeWalkFailed(s,job,"tree_ground_stance_lost",now);return;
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
        if (!state.equals(job.original()) || !SurvivalWalk.reachable(s.bot, job.target()) || !s.world.canPlayerModifyAt(s.bot, job.target())) {
            fail(s, job, now);
            return;
        }
        int slot = tool(s.bot, state);
        if (slot >= 0 && slot!=s.bot.getInventory().selectedSlot) {
            if(SurvivalRuntime.of(s.bot.getServer()).budget.action(s.bot.getUuid())) LiveWork.equip(s.bot,slot);
            return;
        }
        if (state.isToolRequired() && !s.bot.getMainHandStack().isSuitableFor(state)) {
            fail(s, job, now);
            return;
        }
        float delta = state.calcBlockBreakingDelta(s.bot, s.world, job.target());
        if (!(delta > 0)) {
            fail(s, job, now);
            return;
        }
        if(s.progressWatch.stalled(now,s.bot.getX(),s.bot.getY(),s.bot.getZ(),true,s.progress)) { fail(s,job,now);return; }
        if(!SurvivalRuntime.of(s.bot.getServer()).budget.action(s.bot.getUuid())) return;
        s.progress += delta;
        if (now % 8 == 0) s.bot.swingHand(Hand.MAIN_HAND, true);
        if (s.progress < 1) return;
        Box box = new Box(job.target()).expand(1);
        Set<UUID> before = new HashSet<>();
        for (ItemEntity item : s.world.getEntitiesByClass(ItemEntity.class, box, e -> !e.isRemoved())) before.add(item.getUuid());
        if (ownedOrUntouched(s.bot, job.target()) && harvestMatches(s, job, state)
                && s.bot.interactionManager.tryBreakBlock(job.target())) {
            Map<UUID, ItemStack> drops = new HashMap<>();
            for (ItemEntity item : s.world.getEntitiesByClass(ItemEntity.class, box, e -> !e.isRemoved() && !before.contains(e.getUuid()))) {
                if (drops.size() >= 8) break;
                drops.put(item.getUuid(), item.getStack().copy());
                if(job.goal()==Goal.WOOD && s.treeDrops!=null && item.getStack().isOf(state.getBlock().asItem()))
                    s.treeDrops.track(item.getUuid(),item.getStack().getItem(),item.getStack().getCount(),now);
                if (sellable(item.getStack().getItem())) {
                    s.harvestDrops.track(item.getUuid(), item.getStack().getItem(), item.getStack().getCount(), now);
                }
            }
            if (!drops.isEmpty()) s.drops = new Drops(drops, now + 200);
            if (job.goal() != Goal.CUT || state.isOf(Blocks.STONE) || state.isOf(Blocks.DEEPSLATE)
                    || matches(s.world,job.target(),state,Goal.ORE)) s.harvested++;
            s.escape.progress();
            s.tree.remove(job.target());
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
        drops.items().entrySet().removeIf(entry -> {
            if (!(s.world.getEntity(entry.getKey()) instanceof ItemEntity item) || item.isRemoved()) return true;
            ItemStack expected = entry.getValue();
            if (!ItemStack.canCombine(item.getStack(), expected)) return true;
            entry.setValue(item.getStack().copy());
            if (!safeWalk(s.bot, item.getBlockPos()) || !s.bot.getBoundingBox().expand(1.5).intersects(item.getBoundingBox())) return false;
            if (item.cannotPickup() || !SurvivalWalk.loadedBetween(s.world, s.bot.getBlockPos(), item.getBlockPos())) return false;
            if (s.world.raycast(new RaycastContext(s.bot.getEyePos(), item.getBoundingBox().getCenter(),
                    RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, s.bot)).getType() == HitResult.Type.MISS) {
                item.onPlayerCollision(s.bot);
            }
            if (!item.isRemoved()) entry.setValue(item.getStack().copy());
            return item.isRemoved();
        });
        if(s.skill==Skill.CHOP_TREE && chopResult(s.harvested,s.collectedWood,false)==Status.SUCCESS) {
            finishSkill(s,Status.SUCCESS,"tree_log_collected",now);return;
        }
        if (expired || drops.items().isEmpty()) {
            if(s.pickupWalk!=null) s.pickupWalk.stop();s.pickupWalk=null;
            s.drops = null;
            if (expired && !drops.items().isEmpty()) finishSkill(s,
                s.skill==Skill.CHOP_TREE?chopResult(s.harvested,s.collectedWood,true):Status.BLOCKED,
                s.skill==Skill.CHOP_TREE && s.collectedWood>0?"tree_log_collected":"drops_not_collected", now);
        } else {
            if(s.pickupWalk!=null) {
                if(s.pickupWalk.tick()==SurvivalWalk.Result.MOVING) return;
                s.pickupWalk.stop();s.pickupWalk=null;
            }
            for (var id : drops.items().keySet()) {
                if (!(s.world.getEntity(id) instanceof ItemEntity item) || item.cannotPickup()
                        || !SurvivalWalk.loaded(s.world,item.getBlockPos())) continue;
                s.pickupWalk = (s.skill==Skill.CHOP_TREE && s.treeStand!=null
                    ?SurvivalWalk.toGroundPickup(s.bot,item.getBoundingBox(),s.treeStand):SurvivalWalk.toPoint(s.bot,item.getBlockPos()))
                    .map(r -> r.restrict(p -> safeWalk(s.bot,p))).orElse(null);
                if (s.pickupWalk != null) break;
            }
        }
    }

    private static boolean sellable(Item item) {
        return item == Items.COAL || item == Items.RAW_IRON || item == Items.RAW_COPPER || item == Items.DIAMOND || item == Items.COBBLESTONE || item == Items.COBBLED_DEEPSLATE;
    }

    private static boolean considerMarket(Session s, int now) {
        s.gathered.replaceAll((item, n) -> Math.min(n, count(s.bot, item)));
        int minimum=s.saleOwner==null?MARKET_STOCK:1;
        if (now < s.nextTrade || s.gathered.values().stream().noneMatch(n -> n >= minimum)) return false;
        if (!FabricLoader.getInstance().isModLoaded("shopmod")) {
            s.nextTrade = now + TRADE_INTERVAL;
            LOG.info("SB_SHOP bot={} status=SHOPMOD_ABSENT items=retained",s.bot.getName().getString());
            return false;
        }
        s.nextTrade = now + TRADE_INTERVAL;
        if (WorldCounters.nearby(s.bot, CounterVisit.Service.SHOP)) return sell(s, now);
        SurvivalWalk next = WorldCounters.nearbySurvivalShopStand(s.bot, p -> !s.retry.containsKey(p) && shopWalk(s.bot, p)).orElse(null);
        if (next == null) {
            LOG.info("SB_SHOP bot={} status=NO_REGISTERED_SHOP items=retained",s.bot.getName().getString());
            return false;
        }
        s.job = new Job(Goal.MARKET, next.destination(), null, next, now + 1800);
        return true;
    }

    private static boolean sell(Session s, int now) {
        s.nextTrade = now + TRADE_INTERVAL;
        if (!WorldCounters.nearby(s.bot, CounterVisit.Service.SHOP)) return false;
        for (Item item : java.util.List.of(Items.COAL, Items.RAW_IRON, Items.RAW_COPPER, Items.DIAMOND, Items.COBBLESTONE, Items.COBBLED_DEEPSLATE)) {
            int before = count(s.bot, item);
            int qty = LordBusiness.saleQuantity(s.bot,item,before,s.gathered.getOrDefault(item,0),8);
            if(qty<4)continue;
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
                if (result.sold()) { LordBusiness.sold(s.bot,result.total()); ProfessionTrace.step(s.bot, dev.societybots.core.BotOccupation.Profession.MINER, "DEPOSIT_OR_SELL"); }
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
            if (SurvivalWalk.loaded(world,p) && world.getBlockState(p).isOf(Blocks.CRAFTING_TABLE)
                    && ownedOrUntouched(bot,p) && SurvivalWalk.reachable(bot,p)) return p.toImmutable();
        return null;
    }
    private static int ironNeeded(ServerPlayerEntity bot) {
        return (ironPick(bot) ? 0 : 3) + (count(bot,Items.IRON_SHOVEL) > 0 ? 0 : 1)
                + (count(bot,Items.IRON_SWORD) > 0 ? 0 : 2);
    }
    private static boolean furnaceReady(Session s) {
        return s.furnace != null && SurvivalWalk.loaded(s.world,s.furnace)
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
        var nearbyBench=table(bot);
        if (nearbyBench!=null) s.bench=nearbyBench;
        if (craftStarter(s)) return;
        // Mining and smelting do not require standing beside a bench. Return to the witnessed bench
        // only when enough real stone/ingots have been collected for a crafting operation.
        if (step == Stage0Policy.Step.SMELT) { smelt(s,now,anchor); return; }
        int stones=count(bot,Items.COBBLESTONE)+count(bot,Items.COBBLED_DEEPSLATE)+count(bot,Items.BLACKSTONE);
        if (step == Stage0Policy.Step.STONE_TOOLS && stones < 3
                || step == Stage0Policy.Step.FURNACE && count(bot,Items.FURNACE)==0 && stones < 8) {
            if (!chooseStair(s,now)) s.blockReason="safe_wilderness_stone_or_materials";
            return;
        }
        if (!ensureTable(s,now)) {
            if (s.job == null && !chooseResource(s,now,anchor,Goal.WOOD)) s.blockReason="crafting_table_or_wood";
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
                    var placed = SurvivalRuntime.of(bot.getServer()).budget.action(bot.getUuid())?CraftProfessions.stage0Place(bot,Items.FURNACE):null;
                    if (placed != null && s.world.getBlockEntity(placed) instanceof AbstractFurnaceBlockEntity furnace) {
                        s.furnace = placed; s.furnaceEntity = furnace; s.pendingSmelt = 0; s.pendingOutput = null;
                        LOG.info("SB_STAGE0 bot={} placed=furnace pos={}",bot.getName().getString(),placed);
                    }
                } else if (SurvivalRuntime.of(bot.getServer()).budget.action(bot.getUuid()) && CraftProfessions.stage0Craft(bot,output)) {
                    LOG.info("SB_STAGE0 bot={} crafted={}",bot.getName().getString(),Registries.ITEM.getId(output));
                } else {
                    if (!chooseStair(s, now)) s.blockReason = "safe_wilderness_stone_or_materials";
                }
            }
            case SMELT -> smelt(s, now, anchor);
            case IRON_TOOLS -> {
                Item output = !ironPick(bot) ? Items.IRON_PICKAXE : count(bot,Items.IRON_SHOVEL) == 0 ? Items.IRON_SHOVEL : Items.IRON_SWORD;
                if (SurvivalRuntime.of(bot.getServer()).budget.action(bot.getUuid()) && CraftProfessions.stage0Craft(bot,output)) {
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

    private static boolean knownBench(Session s) {
        return s.bench!=null && SurvivalWalk.loaded(s.world,s.bench)
                && s.world.getBlockState(s.bench).isOf(Blocks.CRAFTING_TABLE) && ownedOrUntouched(s.bot,s.bench);
    }

    private static boolean ensureTable(Session s, int now) {
        var nearby=table(s.bot);
        if (nearby!=null) { s.bench=nearby; return true; }
        if (knownBench(s)) {
            var route=SurvivalWalk.toInteraction(s.bot,s.bench).map(r -> r.restrict(p -> safeWalk(s.bot,p))).orElse(null);
            if (route!=null) s.job=new Job(Goal.SCOUT,s.bench,null,route,now+1200);
            return false;
        }
        if(!SurvivalRuntime.of(s.bot.getServer()).budget.action(s.bot.getUuid())) return false;
        var placed=CraftProfessions.stage0Place(s.bot,Items.CRAFTING_TABLE);
        if (placed!=null) s.bench=placed;
        return placed!=null;
    }

    private static boolean craftStarter(Session s) {
        var bot=s.bot;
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
            if (count(bot, Items.CRAFTING_TABLE) == 0 && table(bot) == null && !knownBench(s) && n >= 4) {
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
        if (planks != null && count(bot, planks) >= 8) return false;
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

    static boolean craft(ServerPlayerEntity bot, Identifier id, Item output, int size, Map<Integer, Item> layout) {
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
        if(!SurvivalRuntime.of(bot.getServer()).budget.action(bot.getUuid())) return false;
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

    private static boolean shopWalk(ServerPlayerEntity bot, BlockPos pos) {
        return SurvivalWalk.loaded(bot.getServerWorld(), pos) && LandAuthority.mayTraverse(bot, pos);
    }

    /** Admission is tied to the local soil-rooted component, never a forest-wide crown. */
    private static boolean prepareTree(Session s, GroundTreeScanner.Tree tree,int now) {
        var root=SurvivalWalk.block(tree.root());
        if(s.blacklist.isBlocked(tree.root(),now) || tree.logs().stream().anyMatch(p->s.blacklist.isBlocked(p,now))) return false;
        if(!groundTreeTarget(root,SurvivalWalk.groundFeet(s.bot))) return false;
        if(!VillageSettlements.noForeignConstructionInBand(s.world,s.bot.getUuid(),root)) return false;
        for(var cell:tree.logs()) {
            var p=SurvivalWalk.block(cell);
            if(!SurvivalWalk.loaded(s.world,p) || !ownedOrUntouched(s.bot,p) || !s.world.getBlockState(p).isIn(BlockTags.LOGS)) return false;
        }
        if(!cheapApproach(s,root)) return false;
        s.treeRoot=root;s.treeStand=SurvivalWalk.groundFeet(s.bot);s.treeWalkFailures.clear();
        for(var p:tree.logs()) s.tree.put(SurvivalWalk.block(p),s.world.getBlockState(SurvivalWalk.block(p)));
        s.escape.progress();
        return true;
    }

    private static void continueTree(Session s, int now) {
        s.tree.entrySet().removeIf(e->!SurvivalWalk.loaded(s.world,e.getKey()) || !s.world.getBlockState(e.getKey()).equals(e.getValue()));
        s.treeWalkFailures.removeIf(p->SurvivalWalk.reachable(s.bot,p));
        var p=treeTarget(s.tree.keySet(),s.treeWalkFailures,at->SurvivalWalk.reachable(s.bot,at),s.bot.getBlockPos());
        if(p==null) {
            boolean collected=s.skill==Skill.CHOP_TREE?s.collectedWood>0:s.harvested>0 && timber(s.bot)>=s.initialTimber+s.harvested;
            if(collected && s.treeWalkFailures.isEmpty()) clearTree(s);
            finishSkill(s,collected?Status.SUCCESS:Status.BLOCKED,collected?"natural_tree_collected":"tree_walk_unreachable",now);
            return;
        }
        var original=s.tree.get(p);
        if (!SurvivalWalk.loaded(s.world,p) || !ownedOrUntouched(s.bot,p)
                || !s.world.getBlockState(p).equals(original)) {
            clearTree(s);
            finishSkill(s,Status.BLOCKED,"tree_changed_or_protected",now); return;
        }
        var route = SurvivalWalk.toInteraction(s.bot,p)
            .map(r -> r.grounded(s.treeStand).restrict(at -> safeWalk(s.bot,at))).orElse(null);
        if (route == null) {
            treeWalkFailed(s,new Job(Goal.WOOD,p,original,null,now+1600),"tree_route_unavailable",now);return;
        }
        s.job = new Job(Goal.WOOD,p,original,route,now+1600);
    }

    static BlockPos treeTarget(Collection<BlockPos> logs,Set<BlockPos> failed,java.util.function.Predicate<BlockPos> reachable,BlockPos feet) {
        BlockPos best=null;boolean bestReachable=false;
        for(BlockPos p:logs) {
            if(failed.contains(p)) continue;
            boolean close=reachable.test(p);
            // Cut the reachable trunk from below so its drops fall to ground rather than resting
            // on the uncut column. Retained admission lets the next skill resume after removing the root.
            if(!close && p.getY()>feet.getY()+5) continue;
            if(best==null || close && !bestReachable || close==bestReachable &&
                    (p.getY()!=best.getY() ? p.getY()<best.getY()
                        : p.getSquaredDistance(feet)<best.getSquaredDistance(feet))) {
                best=p;bestReachable=close;
            }
        }
        return best;
    }

    private static void treeWalkFailed(Session s,Job job,String reason,int now) {
        s.treeWalkFailures.add(job.target());
        s.blockReason="tree_approach:"+reason;
        LOG.debug("BOT_AUTONOMY tree approach {} {} {}",s.bot.getName().getString(),job.target(),reason);
        s.stop();s.next=now+1;
        // Try another surveyed log before declaring the entire natural tree unreachable.
    }

    private static BlockPos stairPoint(Session s, int index) {
        var step = DiamondMinePlan.step(index);
        int x=step.x(), z=step.z();
        for (int i=0; i<s.mineRotation; i++) { int old=x; x=-z; z=old; }
        return s.mineOrigin.add(x,step.y(),z);
    }

    private static boolean excavationMaterial(BlockState state) {
        return state.isOf(Blocks.STONE) || state.isOf(Blocks.DEEPSLATE) || state.isOf(Blocks.TUFF)
                || state.isOf(Blocks.GRANITE) || state.isOf(Blocks.DIORITE) || state.isOf(Blocks.ANDESITE)
                || state.isOf(Blocks.DIRT) || state.isOf(Blocks.GRASS_BLOCK);
    }

    /** Wilderness survey + per-cut live authority, fluid/falling-block and return-support checks. */
    private static boolean safeExcavation(Session s, BlockPos p) {
        var feet=s.bot.getBlockPos();
        if (p.getX()==feet.getX() && p.getZ()==feet.getZ() && p.getY()<feet.getY()) return false;
        if (!ownedOrUntouched(s.bot,p) || !LandAuthority.mayPlacePublicRemains(s.world,s.bot.getUuid(),p)
                || !VillageSettlements.noForeignConstructionInBand(s.world,s.bot.getUuid(),p)) return false;
        if (s.mineOrigin!=null)
            for (int i=0;i<=192;i++) if (p.equals(stairPoint(s,i).down())) return false;
        for (var near:BlockPos.iterate(p.add(-1,-1,-1),p.add(1,1,1))) {
            if (!SurvivalWalk.loaded(s.world,near) || !s.world.getFluidState(near).isEmpty()) return false;
        }
        return !s.world.getBlockState(p).hasBlockEntity()
                && !(s.world.getBlockState(p.up()).getBlock() instanceof net.minecraft.block.FallingBlock);
    }

    private static boolean chooseStair(Session s, int now) {
        if (s.bot.getInventory().getEmptySlot()<0 || tool(s.bot,Blocks.STONE.getDefaultState())<0) return false;
        if (s.mineOrigin==null || !s.bot.getBlockPos().isWithinDistance(stairPoint(s,s.mineIndex),64)) {
            s.mineOrigin=s.bot.getBlockPos().toImmutable(); s.mineIndex=0; s.mineRotation=Math.floorMod(s.cursor++,4);
        }
        if (s.mineIndex>=192) return false;
        var current=stairPoint(s,s.mineIndex);
        if (!s.bot.getBlockPos().equals(current)) {
            if (!safeWalk(s.bot,current)) return false;
            var route=SurvivalWalk.toExactPoint(s.bot,current).map(r -> r.restrict(p -> safeWalk(s.bot,p))).orElse(null);
            if (route==null) return false;
            s.job=new Job(Goal.SCOUT,current,null,route,now+1200);
            return true;
        }
        var next=stairPoint(s,s.mineIndex+1);
        var floor=next.down();
        if (!safeWalk(s.bot,next) || !SurvivalWalk.loaded(s.world,floor)
                || !LandAuthority.mayPlacePublicRemains(s.world,s.bot.getUuid(),next)
                || !s.world.getBlockState(floor).isFullCube(s.world,floor)
                || !s.world.getFluidState(floor).isEmpty() || s.world.getBlockState(floor).isOf(Blocks.MAGMA_BLOCK)
                || s.world.getBlockState(floor).getBlock() instanceof net.minecraft.block.FallingBlock) {
            s.mineOrigin=null;
            return false;
        }
        for (int height=2;height>=0;height--) {
            var p=next.up(height);
            if (!SurvivalWalk.loaded(s.world,p)) return false;
            var state=s.world.getBlockState(p);
            if (state.isAir()) continue;
            if (s.retry.containsKey(p) || !safeExcavation(s,p) || !SurvivalWalk.reachable(s.bot,p)
                    || !(excavationMaterial(state) || matches(s.world,p,state,Goal.ORE))
                    || state.isToolRequired() && tool(s.bot,state)<0) return false;
            s.job=new Job(Goal.CUT,p,state,null,now+ACTIVE_DEADLINE);
            return true;
        }
        var walk=SurvivalWalk.toExactPoint(s.bot,next).map(r -> r.restrict(p -> safeWalk(s.bot,p))).orElse(null);
        if (walk==null) return false;
        s.job=new Job(Goal.STAIR,next,null,walk,now+ACTIVE_DEADLINE);
        return true;
    }

    private static boolean harvestMatches(Session s, Job job, BlockState state) {
        if (job.goal()==Goal.WOOD) return state.equals(s.tree.get(job.target()));
        if (job.goal()==Goal.CUT) return safeExcavation(s,job.target())
                && (excavationMaterial(state) || matches(s.world,job.target(),state,Goal.ORE));
        return safeExcavation(s,job.target()) && matches(s.world,job.target(),state,job.goal());
    }

    private static Item inventoryWood(ServerPlayerEntity bot, boolean logs) {
        for (int slot=0;slot<36;slot++) {
            var stack=bot.getInventory().getStack(slot);
            if (!stack.hasNbt() && stack.getItem() instanceof net.minecraft.item.BlockItem block
                    && block.getBlock().getDefaultState().isIn(logs ? BlockTags.LOGS_THAT_BURN : BlockTags.PLANKS)
                    && (logs || AbstractFurnaceBlockEntity.canUseAsFuel(stack))) return stack.getItem();
        }
        return null;
    }

    private static void smelt(Session s, int now, BlockPos anchor) {
        var bot=s.bot;
        if (!SurvivalWalk.reachable(bot,s.furnace) || !ownedOrUntouched(bot,s.furnace)) {
            var route=SurvivalWalk.toInteraction(bot,s.furnace).map(r -> r.restrict(p -> safeWalk(bot,p))).orElse(null);
            if (route!=null) s.job=new Job(Goal.SCOUT,s.furnace,null,route,now+ACTIVE_DEADLINE);
            else s.blockReason="owned_furnace_unreachable";
            return;
        }
        var furnace=s.furnaceEntity;
        var output=furnace.getStack(2);
        if (s.pendingSmelt>0 && output.isOf(s.pendingOutput) && !output.hasNbt()) {
            var collected=output.copy(); collected.setCount(Math.min(s.pendingSmelt,output.getCount()));
            int before=collected.getCount(); bot.getInventory().insertStack(collected);
            int moved=before-collected.getCount(); furnace.removeStack(2,moved); s.pendingSmelt-=moved;
            furnace.markDirty(); bot.getInventory().markDirty();
            if (moved==0) s.blockReason="inventory_space";
            return;
        }
        if (!output.isEmpty() || s.pendingSmelt>0) return;
        Item log=inventoryWood(bot,true);
        Item fuel=count(bot,Items.COAL)>0 ? Items.COAL : count(bot,Items.CHARCOAL)>0 ? Items.CHARCOAL : inventoryWood(bot,false);
        boolean charcoal=count(bot,Items.COAL)+count(bot,Items.CHARCOAL)==0 && log!=null;
        Item input=charcoal ? log : Items.RAW_IRON;
        Item expected=charcoal ? Items.CHARCOAL : Items.IRON_INGOT;
        if (count(bot,input)==0) {
            if (!chooseResource(s,now,anchor,charcoal ? Goal.WOOD : Goal.IRON) && !chooseStair(s,now))
                s.blockReason="smelt_input";
            return;
        }
        if (fuel==null) {
            if (!chooseResource(s,now,anchor,Goal.FUEL) && !chooseResource(s,now,anchor,Goal.WOOD)) s.blockReason="smelt_fuel";
            return;
        }
        var recipe=s.world.getRecipeManager().getFirstMatch(net.minecraft.recipe.RecipeType.SMELTING,
                new net.minecraft.inventory.SimpleInventory(new ItemStack(input)),s.world).orElse(null);
        if (recipe==null || !recipe.getOutput(s.world.getRegistryManager()).isOf(expected)) { s.blockReason="smelt_recipe"; return; }
        if (furnace.getStack(1).isEmpty()) transferOne(bot,fuel,furnace,1);
        if (furnace.getStack(0).isEmpty()) {
            transferOne(bot,input,furnace,0);
            if (furnace.getStack(0).isOf(input)) { s.pendingSmelt=1; s.pendingOutput=expected; }
        }
    }

    private static void defer(Session s, BlockPos pos, int now) {
        if (s.retry.size() >= 48) s.retry.clear();
        s.retry.put(pos.toImmutable(), IndependentAutonomyPolicy.retryAfter(now));
    }

    private static void fail(Session s, Job job, int now) {
        if(job.goal()==Goal.WOOD) { treeWalkFailed(s,job,"target_failed_or_changed",now);return; }
        blacklist(s,job.target(),now);
        s.escape.failed(now);
        s.blockReason = job.route()!=null && !job.route().blockReason().equals("none")
                ? job.route().blockReason() : "target_failed_or_changed";
        s.scout.observePosition(s.bot.getBlockPos(), now);
        if (job.goal() == Goal.SCOUT) s.scout.routeFailed(job.target(), now);
        else defer(s, job.target(), now);
        s.stop();
        finishSkill(s, Status.BLOCKED, s.blockReason, now);
    }
}
