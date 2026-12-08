package dev.societybots.fabric;

import dev.societybots.core.ChatWorkOrder;
import dev.societybots.core.Mentions;
import dev.societybots.core.OrderLanguage;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.*;
import java.util.regex.Pattern;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

/** Live clarification only. Text labels are not permission grants or proof of a resolved location. */
final class ChatOrderIntake {
    private ChatOrderIntake() {}
    private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger("SocietyBots/ChatWork");
    private static final Map<MinecraftServer,Map<ThreadKey,Pending>> THREADS=new WeakHashMap<>();
    private static final Pattern FOLLOWUP=Pattern.compile("^(补充工单|取消工单|确认工单) +([a-f0-9]{8})(?: +(.{1,48}))?$");
    private static final Pattern POSITION=Pattern.compile("^(?:(?:就在|在|是|坐标[：:]?)\\s*)?(-?\\d{1,8})[ ,，]+(-?\\d{1,4})[ ,，]+(-?\\d{1,8})(?:\\s*(?:那边|那里))?[。！!]?$");
    private static final String COORD_LABEL="坐标标记";
    private record ThreadKey(UUID owner,List<UUID> workers) {
        ThreadKey { workers=List.copyOf(workers); }
    }
    private static ThreadKey key(Pending pending) {
        return new ThreadKey(pending.owner().get().getUuid(),pending.draft().workers());
    }
    /** Nameless answers must have exactly one matching pending question; codes disambiguate others. */
    private static Pending pending(ServerPlayerEntity owner,String code,Set<UUID> listening) {
        var threads=THREADS.get(owner.getServer());
        if(threads==null) return null;
        var matches=threads.values().stream().filter(p->p.owner().get()==owner && !p.draft().workers().isEmpty()
                && owner.getServer().getOverworld().getTime()<p.deadline()
                && (code==null || code.equals(p.code()))
                && (listening==null || listening.containsAll(p.draft().workers()))).toList();
        return matches.size()==1?matches.get(0):null;
    }
    private record SiteAnchor(String dimension,int x,int y,int z) {
        static SiteAnchor from(ServerPlayerEntity owner) {
            var p=owner.getBlockPos();
            return new SiteAnchor(owner.getServerWorld().getRegistryKey().getValue().toString(),p.getX(),p.getY(),p.getZ());
        }
    }
    private record BlockPosOverride(net.minecraft.util.math.BlockPos position) {}
    private record Pending(WeakReference<ServerPlayerEntity> owner,String code,ChatWorkOrder.Draft draft,SiteAnchor anchor,long deadline,BlockPosOverride target,boolean dispatched) {}

    static boolean pendingOrder(MinecraftServer server,UUID bot) {
        return THREADS.getOrDefault(server,Map.of()).values().stream().anyMatch(p -> {
            var owner=p.owner().get();
            return !p.dispatched() && p.draft().workers().contains(bot) && owner!=null && server.getOverworld().getTime()<p.deadline()
                    && server.getPlayerManager().getPlayer(owner.getUuid())==owner && canAsk(owner,p.draft());
        });
    }

    /** Keep an unaddressed work turn without choosing a worker or acquiring authority. */
    static boolean rememberUnaddressed(ServerPlayerEntity sender,String text) {
        var draft=ChatWorkOrder.parseBody(text,List.of());
        if(draft.isEmpty()) return false;
        var server=sender.getServer();
        var threads=THREADS.computeIfAbsent(server,k->new HashMap<>());
        prune(server,threads);
        var order=new Pending(new WeakReference<>(sender),UUID.randomUUID().toString().substring(0,8),draft.orElseThrow(),
                SiteAnchor.from(sender),server.getOverworld().getTime()+2400,null,false);
        if(threads.size()>=64 && !threads.containsKey(key(order))) return true;
        threads.put(key(order),order);
        reply(sender,"这句是给哪一位？告诉我名字就可以。");
        return true;
    }
    private static void prune(MinecraftServer server,Map<ThreadKey,Pending> threads) {
        long now=server.getOverworld().getTime();
        threads.values().removeIf(p->{
            var holder=p.owner().get();
            return now>=p.deadline() || holder==null || server.getPlayerManager().getPlayer(holder.getUuid())!=holder;
        });
    }
    static boolean handle(ServerPlayerEntity sender,String text,Map<String,UUID> names) {
        var server=sender.getServer();
        if(server==null || !server.isOnThread() || !sender.isAlive()
                || server.getPlayerManager().getPlayer(sender.getUuid())!=sender) return false;
        var threads=THREADS.computeIfAbsent(server,k->new HashMap<>());
        prune(server,threads);
        var address=Mentions.address(text,names.keySet());
        var workers=address.names().stream().map(names::get).distinct().toList();
        var follow=FOLLOWUP.matcher(OrderLanguage.normalize(text));
        var prior=follow.matches()?pending(sender,follow.group(2),null):
                workers.isEmpty()?pending(sender,null,null):pending(sender,null,Set.copyOf(workers));
        var unbound=threads.get(new ThreadKey(sender.getUuid(),List.of()));
        if(!follow.matches() && !workers.isEmpty() && unbound!=null && (prior==null || unbound.deadline()>prior.deadline())) prior=unbound;
        String value=workers.isEmpty()?OrderLanguage.body(text):address.body();
        if(follow.matches()) value=follow.group(3);
        if(follow.matches() && "取消工单".equals(follow.group(1))) {
            boolean stopped=WorkAssignments.cancel(sender,follow.group(2)) || MilitaryWork.cancel(sender,follow.group(2));
            if(prior!=null) threads.remove(key(prior));
            reply(sender,stopped?"好，停下了。":prior!=null?"已取消，未派工。":"没有匹配的工单。");
            return true;
        }
        if(follow.matches() && prior==null) { reply(sender,"没有匹配或未过期的工单。"); return true; }
        if(follow.matches() && "确认工单".equals(follow.group(1))) {
            if(!canAsk(sender,prior.draft())) { reply(sender,"人员或指挥权限已变化，未派工。"); return true; }
            if(prior.dispatched()) { reply(sender,"这份工单已在执行。"); return true; }
            preempt(sender,prior.draft()); describe(sender,prior); return true;
        }
        if(prior!=null && (workers.isEmpty() || workers.equals(prior.draft().workers()) || prior.draft().workers().isEmpty())) {
            var bound=prior.draft().workers().isEmpty()?ChatWorkOrder.forWorkers(prior.draft(),workers):prior.draft();
            var revised=value!=null && value.isBlank() && !workers.isEmpty() && prior.draft().workers().isEmpty()
                    ?Optional.of(bound):ChatWorkOrder.revise(bound,value);
            var coords=POSITION.matcher(value==null?"":value);
            BlockPosOverride target=null;
            if(coords.matches() && ChatWorkOrder.gathering(bound)) {
                var point=new net.minecraft.util.math.BlockPos(Integer.parseInt(coords.group(1)),Integer.parseInt(coords.group(2)),Integer.parseInt(coords.group(3)));
                var anchor=prior.anchor(); var world=sender.getServerWorld();
                var origin=new net.minecraft.util.math.BlockPos(anchor.x(),anchor.y(),anchor.z());
                if(!anchor.dimension().equals(world.getRegistryKey().getValue().toString()) || point.getSquaredDistance(origin)>4096
                        || point.getY()<world.getBottomY() || point.getY()>=world.getTopY() || !WorkWalk.loaded(world,point)) {
                    reply(sender,"这个坐标太远、不在原维度或尚未加载。请给我附近的地点。"); return true;
                }
                revised=Optional.of(new ChatWorkOrder.Draft(bound.workers(),bound.kind(),COORD_LABEL,bound.quota(),bound.warehouse(),bound.siteKind(),null,bound.asManyAsPossible()));
                target=new BlockPosOverride(point);
            }
            if(revised.isPresent() && !bound.workers().isEmpty()) {
                if(!canAsk(sender,revised.orElseThrow())) { reply(sender,"点名的 Bot 不在你可指派的名单里，未派工。"); return true; }
                var updated=new Pending(new WeakReference<>(sender),prior.code(),revised.orElseThrow(),prior.anchor(),
                        server.getOverworld().getTime()+2400,target,prior.dispatched());
                threads.remove(key(prior)); threads.put(key(updated),updated);
                preempt(sender,updated.draft()); describe(sender,updated); return true;
            }
        }
        var parsed=ChatWorkOrder.parse(text,names);
        if(parsed.isEmpty()) return SocietyBotsMod.requestGatherOrder(sender,text,names);
        return accept(sender,parsed.orElseThrow());
    }
    /** Model proposals enter the same owner/staff checks and preemption path as offline rules. */
    static boolean accept(ServerPlayerEntity sender,ChatWorkOrder.Draft draft) {
        if(stage(sender,draft)) describe(sender,THREADS.get(sender.getServer()).get(new ThreadKey(sender.getUuid(),draft.workers())));
        return true;
    }
    /** Hold a grounded fallback while extraction is in flight, so a named correction can replace it. */
    static boolean stage(ServerPlayerEntity sender,ChatWorkOrder.Draft draft) {
        if(!canAsk(sender,draft)) { reply(sender,"点名的 Bot 不在你可指派的名单里，或不是现任军官。未派工。"); return false; }
        var server=sender.getServer();
        var threads=THREADS.computeIfAbsent(server,k->new HashMap<>()); prune(server,threads);
        var prior=threads.get(new ThreadKey(sender.getUuid(),draft.workers()));
        var order=new Pending(new WeakReference<>(sender),prior==null?UUID.randomUUID().toString().substring(0,8):prior.code(),draft,
                SiteAnchor.from(sender),server.getOverworld().getTime()+2400,null,prior!=null && prior.dispatched());
        if(threads.size()>=64 && prior==null) { reply(sender,"等待处理的工单太多，请过一会重试。"); return false; }
        // One thread per owner/worker set; a correction retains the live order code.
        threads.put(key(order),order);
        preempt(sender,draft); return true;
    }
    private static void preempt(ServerPlayerEntity sender,ChatWorkOrder.Draft draft) {
        draft.workers().forEach(id -> IndependentAutonomy.playerOrder(sender.getServer().getPlayerManager().getPlayer(id)));
    }

    /** Named turns are resolved by handle; nameless turns need exactly one listening thread. */
    static Optional<String> contextualReply(ServerPlayerEntity owner,String text,Set<UUID> listening,long now) {
        var prior=pending(owner,null,listening);
        if(prior==null || now>=prior.deadline() || prior.draft().workers().isEmpty()) return Optional.empty();
        String value=OrderLanguage.body(text);
        if(value.equals("取消工单") || value.equals("取消这个任务")) return Optional.of("取消工单 "+prior.code());
        if(Set.of("确认","确认工单","确认这个任务").contains(value)) return Optional.of("确认工单 "+prior.code());
        return ChatWorkOrder.revise(prior.draft(),value).isPresent() || POSITION.matcher(value).matches()
                ?Optional.of("补充工单 "+prior.code()+" "+value):Optional.empty();
    }
    static Set<UUID> contextualWorkers(ServerPlayerEntity payer,String followup) {
        var follow=FOLLOWUP.matcher(followup);
        var prior=follow.matches()?pending(payer,follow.group(2),null):null;
        return prior==null || prior.owner().get()!=payer?Set.of():Set.copyOf(prior.draft().workers());
    }

    static boolean canAsk(ServerPlayerEntity sender,ChatWorkOrder.Draft order) {
        var snapshot=StaffEconomy.read(sender);
        if(order.workers().isEmpty() || !snapshot.ready()) return false;
        var server=sender.getServer();
        if(order.workers().stream().anyMatch(id->!SocietyBotsMod.isRegisteredOrdinary(server.getPlayerManager().getPlayer(id)))) return false;
        if(ChatWorkOrder.gathering(order)) {
            return order.workers().stream().allMatch(id->snapshot.civilianWork(id)!=null);
        }
        var officer=snapshot.tables().military().get(0).member();
        return officer!=null && order.workers().equals(List.of(officer.id()));
    }

    private static String question(Pending order) {
        var prompt=order.draft().missing().map(field->switch(field) {
            case AREA -> order.draft().kind()==ChatWorkOrder.Kind.COLLECT_WOOD
                    ?"以你下令时的位置为起点，指定方向的是哪一片林地？"
                    :order.draft().bearing()==null?"你要我在哪个矿区挖？也可以说：从你脚下开始挖。":
                    "以你下令时的位置为起点，指定方向的是哪个矿区？";
            case QUANTITY -> order.draft().kind()==ChatWorkOrder.Kind.COLLECT_WOOD?"共采多少根原木？":
                    order.draft().kind()==ChatWorkOrder.Kind.MINE_IRON?"共采多少块粗铁？":"共挖多少颗钻石？";
            case WAREHOUSE -> "收齐后放进哪个箱子？";
            case BEARING -> "从你下令的位置，朝哪个方向侦察？";
            case MARKER -> "要清理的是哪一个已标记的目标？";
        }).orElse("");
        return prompt+" 直接回答就可以。";
    }

    private static void describe(ServerPlayerEntity sender,Pending order) {
        if(ChatWorkOrder.gathering(order.draft()) || order.draft().missing().isEmpty()) {
            var threads=THREADS.get(sender.getServer());
            if(threads!=null) dispatch(sender,order,threads);
            return;
        }
        if(order.draft().missing().isPresent()) {
            LOG.info("SB_CHAT_WORK missing={} code={}",order.draft().missing().orElseThrow(),order.code());
            reply(sender,(order.draft().asManyAsPossible()?"尽可能多按安全上限 256 颗执行。":"")+question(order)); return; }
    }
    private static void dispatch(ServerPlayerEntity owner,Pending order,Map<ThreadKey,Pending> threads) {
        var draft=ChatWorkOrder.readyToStart(order.draft());
        try {
            if(draft.kind()==ChatWorkOrder.Kind.SCOUT || draft.kind()==ChatWorkOrder.Kind.CLEAR) {
                var kind=draft.siteKind()==ChatWorkOrder.SiteKind.OUTPOST?WorkSites.Kind.OUTPOST:WorkSites.Kind.HOSTILE_SITE;
                String marker=draft.areaOrMarker();
                WorkSites.Pin pin;
                if(draft.kind()==ChatWorkOrder.Kind.SCOUT) {
                    var nearest=WorkSites.all(owner,kind).entrySet().stream()
                            .filter(e->pointsToward(order.anchor(),e.getValue(),draft.bearing()))
                            .min(Comparator.comparingLong(e->groundDistance(order.anchor(),e.getValue()))).orElse(null);
                    marker=nearest==null?null:nearest.getKey();
                    pin=nearest==null?null:nearest.getValue();
                } else pin=WorkSites.get(owner,kind,marker);
                if(pin==null) { reply(owner,"没有匹配的同类游戏据点标记；请先登记。"); return; }
                reply(owner,MilitaryWork.start(owner,draft,pin,marker,order.code()));
                threads.remove(key(order),order);
                return;
            }
            if(draft.location()==ChatWorkOrder.Location.BOT_FEET && order.target()==null) {
                var personalAreas=new LinkedHashMap<UUID,WorkSites.Pin>();
                for(var id:draft.workers()) {
                    var bot=owner.getServer().getPlayerManager().getPlayer(id);
                    var point=order.draft().areaOrMarker()==null?defaultStart(bot):safeStart(bot,bot.getBlockPos())?botFeet(bot):null;
                    if(point==null || bot.getServerWorld()!=owner.getServerWorld()) {
                        reply(owner,"我这边暂时没有安全可作业的起点，未派工。"); return;
                    }
                    var area=new WorkSites.Pin(WorkSites.Kind.AREA,bot.getServerWorld().getRegistryKey().getValue().toString(),point,8);
                    personalAreas.put(id,area);
                }
                var depot=draft.warehouse()==null?null:WorkSites.get(owner,WorkSites.Kind.DEPOT,draft.warehouse());
                if(draft.warehouse()!=null && depot==null) { reply(owner,"我找不到那个交货箱，请指定已登记的仓库。"); return; }
                var result=WorkAssignments.start(order.code(),owner,draft,personalAreas.values().iterator().next(),depot,personalAreas);
                if(result.started()) {
                    markDispatched(order,draft,threads);
                    reply(owner,ChatWorkOrder.startAcknowledgement(draft.kind(),true,order.dispatched()));
                } else reply(owner,result.message());
                return;
            }
            var area=WorkSites.get(owner,WorkSites.Kind.AREA,draft.areaOrMarker());
            var world=owner.getServerWorld();
            var anchor=order.anchor();
            if(area==null || order.target()!=null) {
                var origin=new net.minecraft.util.math.BlockPos(anchor.x(),anchor.y(),anchor.z());
                var point=order.target()!=null?order.target().position():
                        SpokenWorkLocation.resolve(owner,draft.areaOrMarker(),origin);
                if(point!=null && anchor.dimension().equals(world.getRegistryKey().getValue().toString()))
                    area=new WorkSites.Pin(WorkSites.Kind.AREA,anchor.dimension(),point,8);
            }
            var depot=WorkSites.get(owner,WorkSites.Kind.DEPOT,draft.warehouse());
            if(area==null) {
                reply(owner,"我找不准那个采集位置。直接告诉我 x y z 坐标就可以。"); return;
            }
            if(depot==null && draft.warehouse()!=null) { reply(owner,"我找不到那个交货箱。为避免送错，请指定一个已登记的仓库。"); return; }
            if(depot==null && draft.asManyAsPossible()) {
                depot=WorkSites.all(owner,WorkSites.Kind.DEPOT).values().stream()
                        .filter(p->p.in(world) && WorkWalk.loaded(world,p.position()))
                        .findFirst().orElse(null);

            }
            LOG.info("SB_CHAT_WORK confirmed={} code={} origin={} quota={} storage={}",draft.kind(),order.code(),area.position(),draft.quota(),depot==null?"INVENTORY":"DEPOT");
            if(draft.location()!=ChatWorkOrder.Location.BOT_FEET && draft.bearing()!=null && !pointsToward(order.anchor(),area,draft.bearing())) {
                reply(owner,"该工区不在你下令时位置对应的方向；请取消并改用正确的工区或方向。"); return;
            }
            var result=WorkAssignments.start(order.code(),owner,draft,area,depot);
            if(result.started()) {
                markDispatched(order,draft,threads);
                reply(owner,ChatWorkOrder.startAcknowledgement(draft.kind(),false,order.dispatched()));
            } else reply(owner,result.message());
        } catch(IOException | IllegalArgumentException invalid) { reply(owner,"工区账本不可用，未派工。"); }
    }
    private static void markDispatched(Pending order,ChatWorkOrder.Draft draft,Map<ThreadKey,Pending> threads) {
        threads.put(key(order),new Pending(order.owner(),order.code(),draft,order.anchor(),order.deadline(),order.target(),true));
    }
    /** Read an existing safe paid home or persisted personal base; intake never creates a camp. */
    static net.minecraft.util.math.BlockPos defaultStart(ServerPlayerEntity bot) {
        if(bot==null || !bot.isAlive()) return null;
        var home=VillageSettlements.settledHome(bot.getServerWorld(),bot.getUuid());
        if(home==null || !safeStart(bot,home)) home=ResidentCamp.safeHome(bot);
        return ChatWorkOrder.defaultStart(home,botFeet(bot),point->safeStart(bot,point)).orElse(null);
    }
    static boolean safeStart(ServerPlayerEntity bot,net.minecraft.util.math.BlockPos point) {
        var world=bot.getServerWorld();
        var chunk=world.getChunkManager().getWorldChunk(point.getX()>>4,point.getZ()>>4);
        return chunk!=null && !VillageSettlements.villagesIn(world,chunk) && WorkWalk.loaded(world,point) && WalkTerrain.standable(world,point) && LandAuthority.mayTraverse(bot,point)
                && world.canPlayerModifyAt(bot,point) && LandAuthority.mayPlacePublicRemains(world,bot.getUuid(),point)
                && !BlueprintProjects.reserved(world,point) && VillageSettlements.constructionClear(world,bot.getUuid(),point)
                && VillageSettlements.noForeignConstructionInBand(world,bot.getUuid(),point);
    }
    private static long groundDistance(SiteAnchor a,WorkSites.Pin pin) {
        long x=(long)pin.position().getX()-a.x(), z=(long)pin.position().getZ()-a.z();
        return x*x+z*z;
    }
    private static net.minecraft.util.math.BlockPos botFeet(ServerPlayerEntity bot) {
        return bot.getBlockPos().toImmutable();
    }
    private static boolean pointsToward(SiteAnchor a,WorkSites.Pin pin,ChatWorkOrder.Bearing bearing) {
        if(!a.dimension().equals(pin.dimension())) return false;
        long dx=(long)pin.position().getX()-a.x(), dz=(long)pin.position().getZ()-a.z();
        if(dx==0 && dz==0) return false;
        long octant=Math.round(Math.atan2(dx,-dz)/(Math.PI/4));
        return ChatWorkOrder.Bearing.values()[Math.floorMod(octant,8)]==bearing;
    }
    private static void reply(ServerPlayerEntity p,String msg) {
        p.sendMessage(Text.literal("【Bot 工单】"+msg),false);
    }
}
