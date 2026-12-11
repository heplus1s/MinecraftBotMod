package dev.societybots.fabric;

import dev.societybots.core.ChatWorkOrder;
import dev.societybots.core.DiamondMinePlan;
import dev.societybots.core.Employment;
import dev.societybots.core.WagePricing;
import dev.societybots.core.WorkShifts;
import dev.societybots.core.ResidentAuthority;
import java.util.*;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.entity.ItemEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;

/** One confirmed goal, multiple workers, actual observations and one model-selected action at a time. */
final class WorkAssignments {
    private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger("SocietyBots/ChatWork");
    private static final Map<MinecraftServer,Map<UUID,Worker>> LIVE=new WeakHashMap<>();
    private record Group(String code,ServerPlayerEntity owner,ChatWorkOrder.Draft draft,ServerWorld world,
                         WorkSites.Pin area,WorkSites.Pin depot,long expires) {}
    private static final class Order {
        Group group;
        int delivered;
        boolean reported;
        Order(Group group) { this.group=group; }
    }
    private record BlockTarget(BlockPos position,BlockState state) {}
    private record Action(String verb,String description,BlockTarget target,int inventorySlot,List<ItemEntity> sub) {}
    private static final class Break {
        final BlockTarget target;
        final ItemStack held;
        float progress;
        int ticks;
        Break(BlockTarget target,ItemStack held) { this.target=target; this.held=held; }
    }
    private static final class Worker {
        final Order order;
        final ServerPlayerEntity bot;
        final ResidentAuthority.Stamp stamp;
        final UUID contract;
        final int original;
        final Set<BlockPos> blocked=new HashSet<>();
        final Map<UUID,Integer> drops=new HashMap<>();
        final Set<UUID> observedDrops=new HashSet<>();
        WorkSites.Pin personalArea;
        WorkWalk motion;
        BlockPos walkingTarget;
        Break breaking;
        int inventorySeen,cargo,idle,lookWait,attempts,stairIndex;
        long next,revision,authorityAt;
        boolean inFlight,stopped,waged,resting;
        String fact="工单已确认，尚未执行。";
        Worker(Order order,ServerPlayerEntity bot,ResidentAuthority.Stamp stamp,UUID contract) {
            this.order=order; this.bot=bot; this.stamp=stamp; this.contract=contract; this.original=count(this); this.inventorySeen=original;
        }
        Group group() { return order.group; }
        WorkSites.Pin area() { return personalArea==null?group().area():personalArea; }
        void record(String fact) {
            this.fact=fact; this.next=group().world().getTime()+10;
            LiveWork.assignmentFact(group().owner(),bot,fact);

        }
        void stop() { stopped=true; if(motion!=null) motion.stop(); }
    }
    private WorkAssignments() {}
    static void install() {
        ServerTickEvents.END_SERVER_TICK.register(server->{
            var workers=LIVE.get(server);
            if(workers==null) return;
            var it=workers.values().iterator();
            while(it.hasNext()) {
                var worker=it.next();
                if(!tick(worker)) { worker.stop(); it.remove(); }
            }
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server->{
            var gone=LIVE.remove(server);
            if(gone!=null) gone.values().forEach(Worker::stop);
        });
    }
    static boolean busy(MinecraftServer server,UUID bot) {
        var workers=LIVE.get(server);
        return RegionalWorks.assigned(server,bot) || ProfessionActions.busy(server,bot) || workers!=null && workers.containsKey(bot);
    }
    static boolean controlsMotion(MinecraftServer server,UUID bot) {
        var workers=LIVE.get(server);
        var worker=workers==null?null:workers.get(bot);
        return RegionalWorks.assigned(server,bot) || ProfessionActions.controlsMotion(server,bot) || worker!=null && !worker.resting && !worker.stopped;
    }
    record StartResult(boolean started,String message) {}
    static StartResult start(String code,ServerPlayerEntity owner,ChatWorkOrder.Draft draft,WorkSites.Pin area,WorkSites.Pin depot) {
        return start(code,owner,draft,area,depot,Map.of());
    }
    static StartResult start(String code,ServerPlayerEntity owner,ChatWorkOrder.Draft draft,WorkSites.Pin area,WorkSites.Pin depot,Map<UUID,WorkSites.Pin> personalAreas) {
        var server=owner.getServer(); var world=owner.getServerWorld();
        if(!ChatOrderIntake.canAsk(owner,draft) || !area.in(world) || depot!=null && !depot.in(world)
                || !WorkWalk.loaded(world,area.position()) || depot!=null && !WorkWalk.loaded(world,depot.position()))
            return new StartResult(false,"工区、箱子或指派权限不可用，未派工。");
        if(draft.kind()==ChatWorkOrder.Kind.MINE_DIAMONDS) DiamondMinePlan.confirmed(draft);
        var order=new Order(new Group(code,owner,draft,world,area,depot,world.getTime()+48_000));
        var pending=new ArrayList<Worker>();
        var current=LIVE.getOrDefault(server,Map.of());
        var snapshot=StaffEconomy.read(owner);
        for(var id:draft.workers()) {
            var bot=server.getPlayerManager().getPlayer(id);
            var stamp=SocietyBotsMod.ordinaryStamp(bot);
            if(stamp!=null && bot.getServerWorld()==world) ProfessionActions.yieldRoutine(owner,id);
            var previous=current.get(id);
            boolean revising=previous!=null && !previous.stopped && previous.group().owner()==owner && previous.group().code().equals(code);
            var localArea=personalAreas.getOrDefault(id,area);
            if(stamp==null || bot.getServerWorld()!=world || !localArea.in(world) || !ChatOrderIntake.safeStart(bot,localArea.position()))
                return new StartResult(false,"Bot 或工区不在同一维度、尚未加载或不适合安全作业，未派工。");
            if(ProfessionActions.busy(server,id) || previous!=null && !revising && !previous.stopped
                    || ConstructionWork.busy(server,id) || MilitaryWork.busy(server,id) || LiveWork.busy(server,id) || LiveRedemption.locked(server,id))
                return new StartResult(false,"至少一位 Bot 正忙、不在线或不在同一维度，未派工。");
            var agreed=snapshot.civilianWork(id);
            if(agreed==null) return new StartResult(false,"至少一位 Bot 没有当前有效的工人合同，未派工。");
            if(draft.kind()==ChatWorkOrder.Kind.MINE_DIAMONDS && ironSlot(bot)<0
                    && !LiveWork.canCraftPickaxe(bot,Blocks.DIAMOND_ORE.getDefaultState())) {
                LOG.info("SB_CHAT_WORK blocked=IRON_PICKAXE_REQUIRED bot={}",bot.getUuid());
                return new StartResult(false,"需要可用铁镐或更好的镐。请交给 Bot，或给它 3 个铁锭、2 根木棍和附近可用工作台后重新下令；尚未开始挖掘。");
            }
            if(revising && previous.group().draft().kind()==draft.kind()
                    && previous.group().draft().workers().equals(draft.workers())) pending.add(previous);
            else pending.add(new Worker(order,bot,stamp,agreed.contract()));
        }
        var live=LIVE.computeIfAbsent(server,key->new LinkedHashMap<>());
        pending.forEach(worker->{
            var previous=live.get(worker.bot.getUuid());
            if(previous!=null) {
                previous.stop(); previous.inFlight=false; previous.revision++;
            }
            if(previous==worker) {
                // Keep delivered items, tracked drops and wages; only the route/intent observation changes.
                worker.order.group=order.group;
                worker.stopped=false; worker.motion=null; worker.walkingTarget=null; worker.breaking=null;
                worker.blocked.clear(); worker.stairIndex=0; worker.attempts=0; worker.idle=0; worker.lookWait=0;
            }
            worker.personalArea=personalAreas.get(worker.bot.getUuid());
            IndependentAutonomy.playerOrder(worker.bot);
            ResidentBreaks.interrupt(server,worker.bot.getUuid());
            live.put(worker.bot.getUuid(),worker);
            if(draft.kind()==ChatWorkOrder.Kind.MINE_DIAMONDS)
                LOG.info("SB_CHAT_WORK start=BINDING_WORK tool=IRON_PICKAXE_OR_BETTER method=STAIR_STEP origin={} bot={}",area.position(),worker.bot.getUuid());
            worker.record("已接工单 "+code+"，正在查看工具、工区与仓库。");
        });
        return new StartResult(true,"工单 "+code+" 已派给 "+pending.size()+" 位 Bot，共用 "+draft.quota()+" 件目标；"+(depot==null?"收获保留在 Bot 背包。":"按实际入库数量统计。"));
    }
    static List<String> summaries(ServerPlayerEntity owner) {
        var workers=LIVE.get(owner.getServer());
        if(workers==null) return List.of();
        return workers.values().stream().filter(w->w.group().owner()==owner)
                .map(w->"["+w.group().code()+"] "+w.bot.getName().getString()+" · "+
                        w.order.delivered+"/"+w.group().draft().quota()+(w.group().depot()==null?" 已保留 · ":" 已入库 · ")+w.fact).limit(24).toList();
    }
    static boolean stopEmployee(ServerPlayerEntity owner,UUID id) {
        var live=LIVE.get(owner.getServer()); var w=live==null?null:live.get(id);
        if(w==null || w.group().owner()!=owner) return false;
        w.record("发起人取消了工单。"); w.stop(); live.remove(id,w); return true;
    }
    static boolean cancel(ServerPlayerEntity owner,String code) {
        var workers=LIVE.get(owner.getServer());
        if(workers==null) return false;
        var stopped=workers.values().stream().filter(w->w.group().owner()==owner && w.group().code().equals(code)).toList();
        stopped.forEach(w->{w.record("发起人取消了工单。"); w.stop();});
        return !stopped.isEmpty();
    }

    static void invalidateTerritory(ServerWorld world, UUID formerOwner, ChunkPos parcel) {
        var workers=LIVE.get(world.getServer());
        if(workers==null) return;
        workers.values().removeIf(worker -> {
            var group=worker.group();
            if (group.world()!=world || !formerOwner.equals(group.owner().getUuid())
                    || !WorkSites.touches(worker.area(),parcel) && (group.depot()==null || !WorkSites.touches(group.depot(),parcel))) return false;
            worker.stop(); // Also invalidates in-flight model callbacks.
            return true;
        });
    }

    private static boolean tick(Worker w) {
        if(w.stopped) return false;
        var g=w.group(); var world=g.world(); long now=world.getTime();
        if(w.order.delivered>=g.draft().quota()) {
            w.record((g.depot()==null?"背包已保留 ":"已入库 ")+w.order.delivered+" 件，工单完成。");
            if(!w.order.reported) {
                w.order.reported=true;
                tell(g,w.fact);
            }
            return false;
        }
        if(now>=g.expires() || !available(w) || (now>=w.authorityAt && !refreshAuthority(w,now))) {
            done(w,"工单过期、玩家离线或人员权限已变化。"); return false;
        }
        reconcilePickups(w);
        boolean survival=AdvancedPriorities.survival(w.bot) || ResidentSurvival.busy(world.getServer(),w.bot.getUuid());
        if(survival || offShift(w)) {
            if(!w.resting) {
                w.resting=true;
                if(w.motion!=null) w.motion.stop();
                w.motion=null; w.walkingTarget=null;
                w.breaking=null; // Block-breaking progress is safely recomputed after work resumes.
                w.inFlight=false; w.revision++;
                w.record(survival?"生存优先：补给或避险后继续。":"已到受雇休息时间，暂停工单，白天返回。");
            }
            return true;
        }
        if(w.resting) {
            ResidentBreaks.interrupt(g.world().getServer(),w.bot.getUuid());
            w.resting=false;
            w.record("工作时段恢复，重新检查任务现场。");
        }
        if(w.motion!=null) {
            switch(w.motion.tick()) {
                case MOVING -> { return true; }
                case BLOCKED -> { w.blocked.add(w.walkingTarget); w.record("路线受阻，到不了目标。"); }
                case REACHED -> w.record("已到目标的交互距离。");
            }
            w.motion.stop(); w.motion=null; w.walkingTarget=null;
            return true;
        }
        if(w.breaking!=null) { progress(w); return true; }
        if(w.lookWait>0) {
            if(--w.lookWait==0) {
                w.record("破坏动作结束，已检查实际掉落。");
            }
            return true;
        }
        if(w.inFlight || now<w.next) return true;
        if(w.idle>=3 || w.attempts>=(g.draft().kind()==ChatWorkOrder.Kind.MINE_DIAMONDS?2048:80)) { done(w,"未找到可继续的动作。"+w.fact); return false; }
        var choices=menu(w);
        if(choices.isEmpty()) {
            w.idle++; w.record(w.cargo>0?"存货无法送达，请检查箱子、路线或领地。":"附近无可见目标，或工具、路线、领地权限不可用。");
            return true;
        }
        if(g.draft().kind()==ChatWorkOrder.Kind.MINE_DIAMONDS || g.draft().kind()==ChatWorkOrder.Kind.MINE_IRON) {
            w.attempts++;
            act(w,choices.values().iterator().next());
            return true;
        }
        w.inFlight=true;
        long rev=++w.revision;
        var labels=new LinkedHashMap<String,String>();
        choices.forEach((key,value)->labels.put(key,value.description()));
        String observation="已确认工单任务："+(g.draft().kind()==ChatWorkOrder.Kind.MINE_DIAMONDS?"采集钻石":"采集原木")
                +"；剩余入库目标 "+(g.draft().quota()-w.order.delivered)+"；此 Bot 持有待入库 "+w.cargo
                +"；主手 "+w.bot.getMainHandStack().getItem().getTranslationKey()+"；上一步实际结果："+w.fact;
        boolean started=SocietyBotsMod.requestConfirmedWorkStep(w.bot.getUuid(),rev,observation,labels,answer->
                world.getServer().execute(()->{
                    if(w.stopped || !w.inFlight || w.revision!=rev) return;
                    w.inFlight=false;
                    if(!available(w) || !refreshAuthority(w,world.getTime())) {
                        done(w,"人员或领地权限变化，未执行模型建议。");
                        w.stop();
                        return;
                    }
                    if(offShift(w) || AdvancedPriorities.survival(w.bot)) return;
                    var choice=choices.get(answer.orElse(""));
                    if(choice==null) { w.idle++; w.next=world.getTime()+40; w.record("动作模型没返回有效步骤，未执行。"); return; }
                    w.attempts++;
                    act(w,choice);
                }));
        if(!started) { w.inFlight=false; w.next=now+30; }
        return true;
    }

    private static Map<String,Action> menu(Worker w) {
        var options=new LinkedHashMap<String,Action>();
        var g=w.group(); var depot=g.depot()==null?null:g.depot().position(); var area=w.area();
        w.cargo=Math.min(w.cargo,Math.max(0,count(w)-w.original));
        if(depot!=null && w.cargo>0 && WorkWalk.loaded(g.world(),depot) && !w.blocked.contains(depot) && LandAuthority.mayWork(w.bot,depot)) {
            if(WorkWalk.reachable(w.bot,depot)) options.put("deposit",new Action("deposit","将本次收获放入已确认箱子",null,-1,List.of()));
            else options.put("go_depot",new Action("walk","沿可行短路去已确认仓库",new BlockTarget(depot,g.world().getBlockState(depot)),-1,List.of()));
        }
        var source=g.world();
        var ready=nearbyItems(w,4).stream().filter(e->w.drops.containsKey(e.getUuid())).toList();
        var collectable=ready.stream().filter(item->item.squaredDistanceTo(w.bot)<=2.25).toList();
        if(!collectable.isEmpty()) options.put("pickup",new Action("pickup","捡起刚才自己采集的掉落物",null,-1,collectable));
        else ready.stream().filter(e->workCovers(w,e.getBlockPos()) && !w.blocked.contains(e.getBlockPos())).findFirst().ifPresent(item->
                options.put("walk_drop",new Action("walk_point","走到已知掉落物附近",
                        new BlockTarget(item.getBlockPos(),Blocks.AIR.getDefaultState()),-1,List.of())));
        if(g.draft().kind()==ChatWorkOrder.Kind.MINE_DIAMONDS) {
            if(!options.isEmpty()) return options;
            stairMenu(w,options);
            return options;
        }
        var center=area.position();
        if(!area.covers(w.bot.getBlockPos()) && !w.blocked.contains(center) && WorkWalk.loaded(source,center))
            options.put("walk_area",new Action("walk_point","走到双方确认的工区中心",
                    new BlockTarget(center,Blocks.AIR.getDefaultState()),-1,List.of()));
        if(w.cargo>=g.draft().quota()-w.order.delivered || w.cargo>=64) return options;
        var ownPos=w.bot.getBlockPos();
        var candidates=new ArrayList<BlockTarget>();
        for(var candidate:BlockPos.iterate(area.position().add(-area.radius(),-Math.min(area.radius(),4),-area.radius()),
                area.position().add(area.radius(),Math.min(area.radius(),4),area.radius()))) {
            if(!candidate.isWithinDistance(ownPos,16) || w.blocked.contains(candidate) || !WorkWalk.loaded(source,candidate)) continue;
            var block=source.getBlockState(candidate);
            if(!resourceBlock(g.draft().kind(),block) || !visibleFace(source,candidate) || !mayBreak(w,candidate)) continue;
            candidates.add(new BlockTarget(candidate.toImmutable(),block));
        }
        candidates.sort(Comparator.comparingDouble(x->w.bot.squaredDistanceTo(Vec3d.ofCenter(x.position()))));
        int index=0;
        for(var target:candidates.stream().limit(4).toList()) {
            int slot=tool(w,target.state());
            if(slot<0) {
                if(g.draft().kind()!=ChatWorkOrder.Kind.COLLECT_WOOD && !options.containsKey("craft_tool")
                        && LiveWork.canCraftPickaxe(w.bot,target.state()))
                    options.put("craft_tool",new Action("craft","在附近工作台用现有材料合成适用的镐",target,-1,List.of()));
                continue;
            }
            var pos=target.position();
            var label=target.state().getBlock().getTranslationKey()+" "+pos.getX()+","+pos.getY()+","+pos.getZ();
            if(!WorkWalk.reachable(w.bot,pos)) options.put("go_"+index,new Action("walk","靠近 "+label,target,-1,List.of()));
            else if(!suitable(w,w.bot.getMainHandStack(),target.state())) options.put("equip_"+index,
                    new Action("equip","从自己的背包装备合适工具，准备处理 "+label,target,slot,List.of()));
            else options.put("break_"+index,new Action("break","用当前工具处理 "+label,target,slot,List.of()));
            index++;
        }
        return options;
    }

    private static boolean ironTool(ItemStack stack) {
        return (stack.isOf(Items.IRON_PICKAXE) || stack.isOf(Items.DIAMOND_PICKAXE) || stack.isOf(Items.NETHERITE_PICKAXE))
                && (!stack.isDamageable() || stack.getDamage()<stack.getMaxDamage()-1);
    }
    private static int ironSlot(ServerPlayerEntity bot) {
        for(int i=0;i<36;i++) if(ironTool(bot.getInventory().getStack(i))) return i;
        return -1;
    }
    private static BlockPos stairPoint(Worker w,int index) {
        var step=DiamondMinePlan.step(index);
        return w.area().position().add(step.x(),step.y(),step.z());
    }
    private static boolean workCovers(Worker w,BlockPos p) {
        if(w.group().draft().kind()!=ChatWorkOrder.Kind.MINE_DIAMONDS) return w.area().covers(p);
        var area=w.area();
        return Math.abs(p.getX()-area.position().getX())<=area.radius()
                && Math.abs(p.getZ()-area.position().getZ())<=area.radius()
                && p.getY()<=area.position().getY()+2 && p.getY()>=Math.max(w.group().world().getBottomY()+2,area.position().getY()-192);
    }
    private static boolean excavation(Worker w,BlockPos p,BlockState state) {
        if(w.group().draft().kind()!=ChatWorkOrder.Kind.MINE_DIAMONDS || w.stairIndex>=192) return false;
        var next=stairPoint(w,w.stairIndex+1);
        return p.getX()==next.getX() && p.getZ()==next.getZ() && p.getY()>=next.getY() && p.getY()<=next.getY()+2
                && (state.isOf(Blocks.STONE) || state.isOf(Blocks.DEEPSLATE) || state.isOf(Blocks.TUFF)
                    || state.isOf(Blocks.GRANITE) || state.isOf(Blocks.DIORITE) || state.isOf(Blocks.ANDESITE));
    }
    /** Never cut a support, a block under our body, or open into fluid/falling material. */
    private static boolean safeCut(Worker w,BlockPos p) {
        var world=w.group().world(); var feet=w.bot.getBlockPos();
        if(p.getX()==feet.getX() && p.getZ()==feet.getZ() && p.getY()<feet.getY()) return false;
        for(int i=0;i<=192;i++) if(p.equals(stairPoint(w,i).down())) return false;
        for(var near:BlockPos.iterate(p.add(-1,-1,-1),p.add(1,1,1))) {
            if(!WorkWalk.loaded(world,near) || !world.getFluidState(near).isEmpty()) return false;
        }
        var above=world.getBlockState(p.up());
        return !(above.getBlock() instanceof net.minecraft.block.FallingBlock) && !above.isOf(Blocks.LAVA)
                && !world.getBlockState(p).hasBlockEntity();
    }
    private static boolean supported(Worker w,BlockPos p) {
        var world=w.group().world(); var floor=p.down();
        return WorkWalk.loaded(world,floor) && world.getBlockState(floor).isFullCube(world,floor)
                && world.getFluidState(floor).isEmpty() && !world.getBlockState(floor).isOf(Blocks.MAGMA_BLOCK)
                && !(world.getBlockState(floor).getBlock() instanceof net.minecraft.block.FallingBlock)
                && LandAuthority.mayTraverse(w.bot,p);
    }
    private static void stairMenu(Worker w,Map<String,Action> options) {
        var world=w.group().world();
        int iron=ironSlot(w.bot);
        var ore=Blocks.DIAMOND_ORE.getDefaultState();
        if(iron<0) {
            if(LiveWork.canCraftPickaxe(w.bot,ore)) {
                LOG.info("SB_CHAT_WORK tool=IRON_PICKAXE step=CRAFT_PREPARE bot={}",w.bot.getUuid());
                options.put("craft_tool",new Action("craft","用现有铁锭和木棍合成铁镐",new BlockTarget(w.bot.getBlockPos(),ore),-1,List.of()));
            }
            else { done(w,"需要可用铁镐或更好的镐，已停止；现有物品保留。"); w.stop(); }
            return;
        }
        if(!ironTool(w.bot.getMainHandStack())) {
            LiveWork.equip(w.bot,iron);
            LOG.info("SB_CHAT_WORK tool=IRON_PICKAXE_OR_BETTER step=EQUIPPED method=STAIR_STEP bot={}",w.bot.getUuid());
            w.record("已装备铁镐或更好的镐，准备阶梯矿道。");
        }
        if(w.bot.getInventory().getEmptySlot()<0) { done(w,"背包已满，已停止；收获保留。"); w.stop(); return; }
        if(w.stairIndex<192 && w.bot.getBlockPos().equals(stairPoint(w,w.stairIndex+1))) w.stairIndex++;
        var current=stairPoint(w,w.stairIndex);
        if(!w.bot.getBlockPos().equals(current)) {
            if(!w.blocked.contains(current) && supported(w,current))
                options.put("stair_return",new Action("stair_walk","沿安全路线返回阶梯起点",new BlockTarget(current,Blocks.AIR.getDefaultState()),-1,List.of()));
            return;
        }
        // Only exposed nearby ore; safeCut preserves all stair supports and the standing block.
        for(var p:BlockPos.iterate(current.add(-2,-1,-2),current.add(2,2,2))) {
            if(!workCovers(w,p) || !WorkWalk.loaded(world,p) || w.blocked.contains(p)) continue;
            var state=world.getBlockState(p);
            if(resourceBlock(ChatWorkOrder.Kind.MINE_DIAMONDS,state) && safeCut(w,p) && mayBreak(w,p) && WorkWalk.reachable(w.bot,p)) {
                options.put("stair_ore",new Action("break","用铁镐采集阶梯旁的钻石矿",new BlockTarget(p.toImmutable(),state),iron,List.of()));
                return;
            }
        }
        if(w.stairIndex>=192) { done(w,"已到阶梯矿道安全深度上限，收获保留。"); w.stop(); return; }
        var next=stairPoint(w,w.stairIndex+1);
        if(!workCovers(w,next) || !supported(w,next)) { done(w,"阶梯前方无安全落脚点或越出工区，收获保留。"); w.stop(); return; }
        for(int height=2;height>=0;height--) {
            var p=next.up(height);
            if(!WorkWalk.loaded(world,p)) return;
            var state=world.getBlockState(p);
            if(state.isAir()) continue;
            if(w.blocked.contains(p) || !safeCut(w,p) || !mayBreak(w,p) || !WorkWalk.reachable(w.bot,p)
                    || !(excavation(w,p,state) || resourceBlock(ChatWorkOrder.Kind.MINE_DIAMONDS,state))) {
                done(w,"阶梯前方有危险、非矿道材料或权限受限，已停止；收获保留。"); w.stop(); return;
            }
            options.put("stair_cut",new Action("break","先清头部空间，再向前下降一级，禁止直井",new BlockTarget(p,state),iron,List.of()));
            return;
        }
        if(!w.blocked.contains(next)) options.put("stair_step",new Action("stair_walk","沿阶梯向前下降一级",new BlockTarget(next,Blocks.AIR.getDefaultState()),-1,List.of()));
    }

    private static void trace(Worker w,String step) {
        if (w.group().draft().kind()==ChatWorkOrder.Kind.MINE_DIAMONDS || w.group().draft().kind()==ChatWorkOrder.Kind.MINE_IRON)
            ProfessionTrace.step(w.bot,dev.societybots.core.BotOccupation.Profession.MINER,step);
    }
    private static void act(Worker w,Action action) {
        var target=action.target();
        switch(action.verb()) {
            case "walk","walk_point","stair_walk" -> {
                var p=target.position();
                w.motion=(action.verb().equals("stair_walk")?WorkWalk.toExactPoint(w.bot,p):action.verb().equals("walk_point")?WorkWalk.toPoint(w.bot,p):WorkWalk.toInteraction(w.bot,p)).orElse(null);
                if(w.motion==null) { w.blocked.add(p); w.idle++; w.record("未找到到目标的短路线。"); }
                else { w.idle=0; w.walkingTarget=p; w.record("开始实际走路。"); }
            }
            case "craft" -> {
                if(LiveWork.craftPickaxe(w.bot,target.state())) {
                    w.idle=0; w.record("已在工作台用 Bot 自己的材料合成镐。");
                } else { w.idle++; w.record("材料、工作台或空间变化，未合成。"); }
            }
            case "equip" -> {
                if(!ready(w,target) || !suitable(w,w.bot.getInventory().getStack(action.inventorySlot()),target.state())) {
                    w.idle++; w.record("目标或背包已变化，没有换工具。"); return;
                }
                LiveWork.equip(w.bot,action.inventorySlot());
                w.idle=0; w.record("已换为 "+w.bot.getMainHandStack().getItem().getTranslationKey()+"。");
            }
            case "break" -> {
                if(!ready(w,target) || !suitable(w,w.bot.getMainHandStack(),target.state()) || occupied(w,target.position())) {
                    w.idle++; w.record("目标、工具或使用权已变化，没有破坏方块。"); return;
                }
                w.breaking=new Break(target,w.bot.getMainHandStack());
                w.idle=0; w.record("正在用玩家动作处理一个方块。");
            }
            case "pickup" -> {
                int gain=0;
                for(var item:action.sub()) {
                    int cap=w.drops.getOrDefault(item.getUuid(),0);
                    if(cap<=0 || item.isRemoved() || item.getWorld()!=w.group().world() || !resourceItem(w,item.getStack())
                            || w.bot.squaredDistanceTo(item)>2.25 || !LandAuthority.mayWork(w.bot,item.getBlockPos())) continue;
                    int before=count(w);
                    item.onPlayerCollision(w.bot);
                    int moved=Math.min(cap,Math.max(0,count(w)-before));
                    gain+=moved;
                    if(item.isRemoved() || item.getStack().isEmpty()) w.drops.remove(item.getUuid());
                    else w.drops.put(item.getUuid(),Math.min(cap-moved,item.getStack().getCount()));
                }
                w.inventorySeen=count(w);
                if(gain<=0) { w.idle++; w.record("掉落物没有进入背包；可能距离过远或背包已满。"); }
                else { trace(w,"COLLECT"); w.cargo+=gain; if(w.group().depot()==null) w.order.delivered+=gain; w.idle=0; w.record("实际拾取 "+gain+" 件。"); }
            }
            case "deposit" -> {
                int allowed=Math.min(w.group().draft().quota()-w.order.delivered,Math.min(w.cargo,Math.max(0,count(w)-w.original)));
                int moved=WorkDelivery.deposit(w.bot,w.group().depot().position(),
                        item->resourceItem(w,item.toStack()),allowed);
                if(moved<=0) { w.idle++; w.record("没有入库：箱子满、位置或访问权限变化。"); }
                else { trace(w,"DEPOSIT_OR_SELL"); w.cargo-=moved; w.inventorySeen=count(w); w.order.delivered+=moved; w.idle=0; w.record("已实际入库 "+moved+" 件。"); }
            }
        }
    }
    private static void progress(Worker w) {
        var work=w.breaking; var target=work.target;
        if(++work.ticks>=200 || !ready(w,target) || w.bot.getMainHandStack()!=work.held || !suitable(w,work.held,target.state())) {
            w.breaking=null; w.blocked.add(target.position()); w.record("权限、工具或位置变化，停止这次破坏。"); return;
        }
        work.progress+=target.state().calcBlockBreakingDelta(w.bot,w.group().world(),target.position());
        if(work.progress<1) return;
        w.breaking=null;
        if(!refreshAuthority(w,w.group().world().getTime())) { w.record("人员权限已变更，没有破坏方块。"); return; }
        w.observedDrops.clear();
        nearbyItems(w,6).forEach(item->w.observedDrops.add(item.getUuid()));
        w.bot.swingHand(Hand.MAIN_HAND,true);
        if(w.bot.interactionManager.tryBreakBlock(target.position())) {
            for(var entity:nearbyItems(w,6)) {
                if(!w.observedDrops.contains(entity.getUuid()) && entity.squaredDistanceTo(Vec3d.ofCenter(target.position()))<=4
                        && w.drops.size()<128) {
                    int amount=entity.getStack().getCount();
                    w.drops.put(entity.getUuid(),amount);
                }
            }
            trace(w,"MINE");
            w.lookWait=12;
        } else {
            w.blocked.add(target.position()); w.record("游戏没有允许破坏这个方块。");
        }
    }
    // Vanilla may collect a tracked drop on any tick, not just during the post-break delay.
    private static void reconcilePickups(Worker w) {
        int present=count(w);
        int disappeared=0;
        var it=w.drops.entrySet().iterator();
        while(it.hasNext()) {
            var drop=it.next();
            var entity=w.group().world().getEntity(drop.getKey());
            int remaining=entity instanceof ItemEntity item && !item.isRemoved() && resourceItem(w,item.getStack())
                    ?Math.min(drop.getValue(),item.getStack().getCount()):0;
            disappeared+=drop.getValue()-remaining;
            if(remaining==0) it.remove(); else drop.setValue(remaining);
        }
        int gained=Math.min(disappeared,Math.max(0,present-w.inventorySeen));
        w.inventorySeen=present;
        if(gained>0) {
            trace(w,"COLLECT");
            w.cargo=Math.min(w.cargo+gained,Math.max(0,present-w.original));
            if(w.group().depot()==null) w.order.delivered+=gained;
            w.idle=0;
            w.record("游戏拾取了本工单的 "+gained+" 件掉落物。");
        }
    }

    private static List<ItemEntity> nearbyItems(Worker w,double radius) {
        return w.group().world().getEntitiesByClass(ItemEntity.class,w.bot.getBoundingBox().expand(radius),
                item->!item.isRemoved() && resourceItem(w,item.getStack()));
    }
    private static int count(Worker w) {
        int n=0;
        for(int i=0;i<36;i++) {
            var stack=w.bot.getInventory().getStack(i);
            if(resourceItem(w,stack)) n+=stack.getCount();
        }
        return n;
    }
    private static boolean available(Worker w) {
        var g=w.group(); var owner=g.owner();
        return owner.isAlive() && g.world().getServer().getPlayerManager().getPlayer(owner.getUuid())==owner
                && w.stamp.equals(SocietyBotsMod.ordinaryStamp(w.bot)) && w.bot.getServerWorld()==g.world();
    }
    private static boolean refreshAuthority(Worker w,long now) {
        w.authorityAt=now+20;
        var group=w.group();
        var snapshot=StaffEconomy.read(group.owner());
        if(!snapshot.ready()) return false;
        if(group.draft().workers().stream().anyMatch(id->snapshot.civilianWork(id)==null)) return false;
        var role=snapshot.civilianWork(w.bot.getUuid());
        if(role==null || !w.contract.equals(role.contract())) return false;
        w.waged=role.role().contract()==Employment.Scheme.WAGED;
        return true;
    }
    private static boolean offShift(Worker w) {
        return w.waged && Math.floorMod(w.group().world().getTimeOfDay(),WagePricing.GAME_DAY_TICKS)>=WorkShifts.NIGHT_START;
    }
    private static boolean ready(Worker w,BlockTarget target) {
        var p=target.position(); var world=w.group().world();
        return workCovers(w,p) && WorkWalk.reachable(w.bot,p) && mayBreak(w,p)
                && (resourceBlock(w.group().draft().kind(),target.state()) || excavation(w,p,target.state()))
                && (w.group().draft().kind()==ChatWorkOrder.Kind.COLLECT_WOOD || safeCut(w,p))
                && world.getBlockState(p).equals(target.state());
    }
    private static boolean occupied(Worker w,BlockPos p) {
        var all=LIVE.get(w.group().world().getServer());
        return all!=null && all.values().stream().anyMatch(other->other!=w && other.breaking!=null
                && other.group().world()==w.group().world() && other.breaking.target.position().equals(p));
    }
    private static boolean mayBreak(Worker w,BlockPos p) {
        var world=w.group().world();
        var chunk=world.getChunkManager().getWorldChunk(p.getX()>>4,p.getZ()>>4);
        return chunk!=null && !VillageSettlements.villagesIn(world,chunk) && WorkWalk.loaded(world,p) && world.canPlayerModifyAt(w.bot,p) && LandAuthority.mayWork(w.bot,p)
                && LandAuthority.mayPlacePublicRemains(world,w.bot.getUuid(),p) && !BlueprintProjects.reserved(world,p)
                && VillageSettlements.constructionClear(world,w.bot.getUuid(),p)
                && VillageSettlements.noForeignConstructionInBand(world,w.bot.getUuid(),p);
    }
    private static boolean visibleFace(ServerWorld world,BlockPos p) {
        for(var direction:Direction.values()) {
            var near=p.offset(direction);
            if(WorkWalk.loaded(world,near) && world.getBlockState(near).isAir()) return true;
        }
        return false;
    }
    private static boolean resourceBlock(ChatWorkOrder.Kind kind,BlockState state) {
        return kind==ChatWorkOrder.Kind.MINE_DIAMONDS ? state.isOf(Blocks.DIAMOND_ORE) || state.isOf(Blocks.DEEPSLATE_DIAMOND_ORE)
                :kind==ChatWorkOrder.Kind.MINE_IRON ? state.isOf(Blocks.IRON_ORE) || state.isOf(Blocks.DEEPSLATE_IRON_ORE)
                :state.isIn(BlockTags.LOGS);
    }
    private static boolean resourceItem(Worker w,ItemStack stack) {
        return w.group().draft().kind()==ChatWorkOrder.Kind.MINE_DIAMONDS?stack.isOf(Items.DIAMOND):
                w.group().draft().kind()==ChatWorkOrder.Kind.MINE_IRON?stack.isOf(Items.RAW_IRON) || stack.isOf(Items.IRON_ORE)
                        || stack.isOf(Items.DEEPSLATE_IRON_ORE):stack.isIn(ItemTags.LOGS);
    }
    private static boolean suitable(Worker w,ItemStack tool,BlockState block) {
        if(tool.isDamageable() && tool.getDamage()>=tool.getMaxDamage()-1) return false;
        if(w.group().draft().kind()==ChatWorkOrder.Kind.COLLECT_WOOD)
            return tool.isEmpty() || tool.getItem() instanceof net.minecraft.item.AxeItem;
        return (w.group().draft().kind()==ChatWorkOrder.Kind.MINE_IRON
                ?tool.getItem() instanceof net.minecraft.item.PickaxeItem:ironTool(tool)) && tool.isSuitableFor(block);
    }
    private static int tool(Worker w,BlockState block) {
        if(suitable(w,w.bot.getMainHandStack(),block)) return w.bot.getInventory().selectedSlot;
        int slot=-1; float speed=-1;
        for(int i=0;i<36;i++) {
            var stack=w.bot.getInventory().getStack(i);
            if(suitable(w,stack,block) && stack.getMiningSpeedMultiplier(block)>speed) {
                slot=i; speed=stack.getMiningSpeedMultiplier(block);
            }
        }
        return slot;
    }
    private static void done(Worker w,String why) { w.record(why); tell(w.group(),w.bot.getGameProfile().getName()+" 停止："+why); }
    private static void tell(Group g,String text) {
        if(g.world().getServer().getPlayerManager().getPlayer(g.owner().getUuid())==g.owner())
            g.owner().sendMessage(Text.literal("【工单 "+g.code()+"】"+text),false);
    }
}
