package dev.societybots.fabric;

import dev.societybots.core.ChatWorkOrder;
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
        var matches=threads.values().stream().filter(p->p.owner().get()==owner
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
    private record Pending(WeakReference<ServerPlayerEntity> owner,String code,ChatWorkOrder.Draft draft,SiteAnchor anchor,long deadline,BlockPosOverride target) {}

    static boolean pendingOrder(MinecraftServer server,UUID bot) {
        return THREADS.getOrDefault(server,Map.of()).values().stream().anyMatch(p -> {
            var owner=p.owner().get();
            return p.draft().workers().contains(bot) && owner!=null && server.getOverworld().getTime()<p.deadline()
                    && server.getPlayerManager().getPlayer(owner.getUuid())==owner && canAsk(owner,p.draft());
        });
    }

    static boolean handle(ServerPlayerEntity sender,String text,Map<String,UUID> names) {
        var server=sender.getServer();
        if(server==null || !server.isOnThread() || !sender.isAlive()
                || server.getPlayerManager().getPlayer(sender.getUuid())!=sender) return false;
        var follow=FOLLOWUP.matcher(text.strip());
        long now=server.getOverworld().getTime();
        var pendingThreads=THREADS.get(server);
        var pending=pending(sender,null,null);
        var coords=POSITION.matcher(text.strip());
        if(coords.matches() && pending!=null && pending.owner().get()==sender && now<pending.deadline()
                && (pending.draft().kind()==ChatWorkOrder.Kind.MINE_DIAMONDS || pending.draft().kind()==ChatWorkOrder.Kind.COLLECT_WOOD)
                && (pending.draft().missing().orElse(null)==ChatWorkOrder.Draft.Missing.AREA || pending.draft().missing().isEmpty())) {
            var p=new net.minecraft.util.math.BlockPos(Integer.parseInt(coords.group(1)),Integer.parseInt(coords.group(2)),Integer.parseInt(coords.group(3)));
            var d=pending.draft();
            var anchor=pending.anchor();
            var world=sender.getServerWorld();
            var origin=new net.minecraft.util.math.BlockPos(anchor.x(),anchor.y(),anchor.z());
            if(!anchor.dimension().equals(world.getRegistryKey().getValue().toString()) || p.getSquaredDistance(origin)>4096
                    || p.getY()<world.getBottomY() || p.getY()>=world.getTopY() || !WorkWalk.loaded(world,p)) {
                reply(sender,"这个坐标太远、不在原维度或尚未加载。请给我附近的地点。"); return true;
            }
            var next=new ChatWorkOrder.Draft(d.workers(),d.kind(),COORD_LABEL,d.quota(),d.warehouse(),d.siteKind(),d.bearing(),d.asManyAsPossible());
            var updated=new Pending(pending.owner(),pending.code(),next,anchor,pending.deadline(),new BlockPosOverride(p));
            pendingThreads.put(key(updated),updated);
            describe(sender,updated);
            return true;
        }
        if(follow.matches()) {
            var threads=THREADS.get(server);
            var prior=pending(sender,follow.group(2),null);
            if("取消工单".equals(follow.group(1)) && (WorkAssignments.cancel(sender,follow.group(2)) || MilitaryWork.cancel(sender,follow.group(2)))) {
                reply(sender,"已停止这份正在执行的工单。"); return true;
            }
            if(prior==null || prior.owner().get()!=sender || now>=prior.deadline() || !prior.code().equals(follow.group(2))) {
                reply(sender,"没有匹配或未过期的工单。"); return true;
            }
            if("取消工单".equals(follow.group(1))) {
                threads.remove(key(prior));
                reply(sender,"已取消，未派工。");
                return true;
            }
            if(!canAsk(sender,prior.draft())) {
                threads.remove(key(prior));
                reply(sender,"人员或指挥权限已变化，未派工。"); return true;
            }
            if("确认工单".equals(follow.group(1))) {
                if(prior.draft().missing().isPresent()) reply(sender,question(prior));
                else dispatch(sender,prior,threads);
                return true;
            }
            var next=prior.draft().supplement(follow.group(3));
            if(next.isEmpty()) {
                reply(sender,"这项还没说清。"+question(prior));
                return true;
            }
            var target=prior.target();
            if(next.orElseThrow().location()==ChatWorkOrder.Location.BOT_FEET && prior.draft().location()!=ChatWorkOrder.Location.BOT_FEET) {
                if(prior.draft().workers().size()!=1) { reply(sender,"从脚下开始需要点名一位 Bot，请重新下令。"); return true; }
                var bot=server.getPlayerManager().getPlayer(prior.draft().workers().get(0));
                if(bot==null || bot.getServerWorld()!=sender.getServerWorld() || !bot.isAlive()
                        || !WorkWalk.loaded(bot.getServerWorld(),bot.getBlockPos())
                        || !bot.getServerWorld().canPlayerModifyAt(bot,bot.getBlockPos())
                        || !LandAuthority.mayWork(bot,bot.getBlockPos())) {
                    reply(sender,"Bot 脚下不在同一维度、尚未加载或没有作业权限，未派工。"); return true;
                }
                target=new BlockPosOverride(botFeet(bot));
                LOG.info("SB_CHAT_WORK location=BOT_FEET owner={} bot={} origin={}",sender.getUuid(),bot.getUuid(),target.position());
            }
            var updated=new Pending(new WeakReference<>(sender),prior.code(),next.orElseThrow(),prior.anchor(),prior.deadline(),target);
            threads.put(key(updated),updated);
            describe(sender,updated);
            return true;
        }
        var parsed=ChatWorkOrder.parse(text,names);
        if(parsed.isEmpty()) return false;
        var draft=parsed.orElseThrow();
        LOG.info("SB_CHAT_WORK recognized={} as_many={} quota={} owner={} workers={}",draft.kind(),draft.asManyAsPossible(),draft.quota(),sender.getUuid(),draft.workers());
        if(!canAsk(sender,draft)) { reply(sender,"点名的 Bot 不在你可指派的名单里，或不是现任军官。未派工。"); return true; }
        var newOrder=new Pending(new WeakReference<>(sender),UUID.randomUUID().toString().substring(0,8),draft,SiteAnchor.from(sender),now+2400,null);
        var threads=THREADS.computeIfAbsent(server,key->new HashMap<>());
        threads.values().removeIf(p->{
            var holder=p.owner().get();
            return now>=p.deadline() || holder==null || server.getPlayerManager().getPlayer(holder.getUuid())!=holder;
        });
        threads.remove(key(newOrder)); // Replace only this owner–worker thread; never inherit old answers.
        if(threads.size()>=64) { reply(sender,"等待处理的工单太多，请过一会重试。"); return true; }
        threads.put(key(newOrder),newOrder);
        draft.workers().forEach(id -> IndependentAutonomy.playerOrder(server.getPlayerManager().getPlayer(id)));
        describe(sender,newOrder);
        return true;
    }

    /** Recognize a nameless follow-up only when a matching question is outstanding. */
    static Optional<String> contextualReply(ServerPlayerEntity owner,String text,Set<UUID> listening,long now) {
        var prior=pending(owner,null,listening);
        if(prior==null || prior.owner().get()!=owner || now>=prior.deadline()
                || !listening.containsAll(prior.draft().workers())) return Optional.empty();
        String value=text.strip().replaceFirst("[。！!]$","");
        if(value.equals("取消工单") || value.equals("取消这个任务"))
            return Optional.of("取消工单 "+prior.code());
        var field=prior.draft().missing().orElse(null);
        if(field==null) return Set.of("确认","确认工单","确认这个任务").contains(value)
                ?Optional.of("确认工单 "+prior.code()):Optional.empty();
        value=switch(field) {
            case QUANTITY -> value.equals("尽可能多")?value:value.matches("(?:一共|总共|就|采|挖)?[1-9][0-9]{0,2}[颗根](?:就够|就行)?")
                    ?value.replaceFirst("^(一共|总共|就|采|挖)","").replaceFirst("(就够|就行)$",""):null;
            case BEARING -> value.matches("(?:往|向|就|朝)?(东北|东南|西南|西北|东|南|西|北)(?:方向)?")
                    ?value.replaceFirst("^(往|向|就|朝)",""):null;
            case AREA -> ChatWorkOrder.underFoot(value)?value:value.matches("(?:去|就是|就在|就)?[\\p{L}\\p{N}_-]{1,20}(?:林地|矿区)")
                    ?value.replaceFirst("^(去|就是|就在|就)",""):null;
            case WAREHOUSE -> value.matches("(?:放进|放到|送到|交到|放|送)[\\p{L}\\p{N}_-]{1,24}")
                    ?value.replaceFirst("^(放进|放到|送到|交到|放|送)",""):null;
            case MARKER -> value.matches("(?:目标是|标记是)[\\p{L}\\p{N}_-]{1,24}")
                    ?value.replaceFirst("^(目标是|标记是)",""):null;
        };
        return value!=null && prior.draft().supplement(value).isPresent()
                ?Optional.of("补充工单 "+prior.code()+" "+value):Optional.empty();
    }
    static Set<UUID> contextualWorkers(ServerPlayerEntity payer,String followup) {
        var follow=FOLLOWUP.matcher(followup);
        var prior=follow.matches()?pending(payer,follow.group(2),null):null;
        return prior==null || prior.owner().get()!=payer?Set.of():Set.copyOf(prior.draft().workers());
    }

    static boolean canAsk(ServerPlayerEntity sender,ChatWorkOrder.Draft order) {
        var snapshot=StaffEconomy.read(sender);
        if(!snapshot.ready()) return false;
        var server=sender.getServer();
        if(order.workers().stream().anyMatch(id->!SocietyBotsMod.isRegisteredOrdinary(server.getPlayerManager().getPlayer(id)))) return false;
        if(order.kind()==ChatWorkOrder.Kind.MINE_DIAMONDS || order.kind()==ChatWorkOrder.Kind.COLLECT_WOOD) {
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
            case QUANTITY -> order.draft().kind()==ChatWorkOrder.Kind.COLLECT_WOOD?"共采多少根原木？":"共挖多少颗钻石？";
            case WAREHOUSE -> "收齐后放进哪个箱子？";
            case BEARING -> "从你下令的位置，朝哪个方向侦察？";
            case MARKER -> "要清理的是哪一个已标记的目标？";
        }).orElse("");
        return prompt+" 直接回答就可以。";
    }

    private static void describe(ServerPlayerEntity sender,Pending order) {
        if(order.draft().missing().isEmpty()) {
            var threads=THREADS.get(sender.getServer());
            if(threads!=null) dispatch(sender,order,threads);
            return;
        }
        if(order.draft().missing().isPresent()) {
            LOG.info("SB_CHAT_WORK missing={} code={}",order.draft().missing().orElseThrow(),order.code());
            reply(sender,(order.draft().asManyAsPossible()?"尽可能多按安全上限 256 颗执行。":"")+question(order)); return; }
    }
    private static void dispatch(ServerPlayerEntity owner,Pending order,Map<ThreadKey,Pending> threads) {
        var draft=order.draft();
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
                if(depot==null) reply(owner,"未指定已登记仓库，收获保留在 Bot 自己的背包；背包满或路线不安全时停止。尽可能多按安全上限 256 颗执行。");
            }
            LOG.info("SB_CHAT_WORK confirmed={} code={} origin={} quota={} storage={}",draft.kind(),order.code(),area.position(),draft.quota(),depot==null?"INVENTORY":"DEPOT");
            if(draft.location()!=ChatWorkOrder.Location.BOT_FEET && draft.bearing()!=null && !pointsToward(order.anchor(),area,draft.bearing())) {
                reply(owner,"该工区不在你下令时位置对应的方向；请取消并改用正确的工区或方向。"); return;
            }
            reply(owner,WorkAssignments.start(order.code(),owner,draft,area,depot));
            threads.remove(key(order),order);
        } catch(IOException | IllegalArgumentException invalid) { reply(owner,"工区账本不可用，未派工。"); }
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
