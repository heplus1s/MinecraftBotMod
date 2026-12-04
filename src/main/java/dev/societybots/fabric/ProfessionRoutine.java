package dev.societybots.fabric;

import dev.societybots.core.BotOccupation.Profession;
import dev.societybots.core.Employment;
import dev.societybots.core.PayrollJournal;
import dev.societybots.core.WagePricing;
import dev.societybots.core.WorkShifts;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.registry.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.WorldSavePath;

/** Standing authorization, separate from one-shot chat requests, bounded and limited to one game-day cycle. */
final class ProfessionRoutine {
    private static final String MAGIC="societybots-profession-routines-v1";
    private static final int MAX=64, MAX_PENDING=32;
    private static final String BOT="[@＠]([A-Za-z0-9_]{1,16})";
    private static final String PIN="([\\p{L}\\p{N}_-]{1,24})";
    private static final Pattern SET=Pattern.compile("^"+BOT+"[，,:：\\s]+(?:以后)?每天(?:在|去) *"+PIN+
            " +日常(?:干活|工作) +(?:最多)? *([1-9][0-9]?) *(?:次|件|步|批)?"+
            "(?: +(农作物|类型|物品) +([\\p{L}\\p{N}_./:-]{1,64}))?(?: +(送到|放进) +"+PIN+")?(?: +任务 +(种地|播种|开垦|收割|搬运|盘点|剪羊毛|喂养|繁殖|钓鱼|加工))?[。！!]?$");
    private static final Pattern ANSWER=Pattern.compile("^(确认日常|取消日常) +([0-9a-f]{8})[。！!]?$");
    private static final Pattern CONTROL=Pattern.compile("^"+BOT+"[，,:：\\s]+(暂停日常|查看日常|停止日常)[。！!]?$");
    private static final Pattern INTENT=Pattern.compile("^"+BOT+"[，,:：\\s]+(?:(?:以后)?每天).*日常(?:干活|工作).*");
    private static final Map<MinecraftServer,State> STATES=new WeakHashMap<>();
    private record Routine(UUID bot,UUID owner,UUID contract,Profession job,String site,String variant,int limit,
                           String destination,String scope,String destinationScope,boolean active,long day) {
        Routine {
            if(bot==null || owner==null || contract==null || bot.equals(owner) || !routineJob(job)
                    || !WorkSites.validLabel(site) || !validVariant(job,variant) || !validCount(job,limit)
                    || !validScope(scope) || day< -1) throw new IllegalArgumentException("invalid routine");
            if(job==Profession.TRANSPORTER) {
                if(!WorkSites.validLabel(destination) || !validScope(destinationScope) || site.equals(destination)
                        || scope.equals(destinationScope)) throw new IllegalArgumentException("invalid destination");
            } else if(!destination.isEmpty() || !destinationScope.isEmpty()) throw new IllegalArgumentException("unexpected destination");
        }
        Routine enabled(boolean on) { return new Routine(bot,owner,contract,job,site,variant,limit,destination,scope,destinationScope,on,day); }
        Routine attempted(long tickDay) { return new Routine(bot,owner,contract,job,site,variant,limit,destination,scope,destinationScope,active,tickDay); }
    }
    private record Draft(Routine routine,String code,long expires,ServerPlayerEntity owner,String name) {}
    private record Retry(long day,long next,int count) {}
    private static final class State {
        final Map<UUID,Routine> rows=new LinkedHashMap<>();
        final Map<UUID,Draft> pending=new HashMap<>();
        final Map<UUID,Retry> retries=new HashMap<>();
        final Map<UUID,String> latest=new HashMap<>(); // Runtime display only; not a progress receipt.
        int cursor;
    }

    private ProfessionRoutine() {}
    static void install() {
        ServerLifecycleEvents.SERVER_STARTED.register(server->{
            try { STATES.put(server,load(server)); }
            catch(IOException | IllegalArgumentException corrupt) { /* Fail closed on unreadable durable settings. */ }
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(STATES::remove);
        ServerTickEvents.END_SERVER_TICK.register(ProfessionRoutine::tick);
    }
    static boolean pauseEmployee(ServerPlayerEntity owner,UUID id) {
        var state=STATES.get(owner.getServer()); var prior=state==null?null:state.rows.get(id);
        if(prior==null) return true;
        if(!prior.owner().equals(owner.getUuid())) return false;
        return store(owner.getServer(),state,prior.enabled(false));
    }
    static boolean handle(ServerPlayerEntity owner,String raw) {
        if(!LiveHiring.human(owner) || !owner.getServer().isOnThread() || raw==null || raw.length()>256) return false;
        String text=raw.strip();
        var set=SET.matcher(text); var answer=ANSWER.matcher(text); var control=CONTROL.matcher(text);
        boolean setup=set.matches(), accept=answer.matches(), change=control.matches();
        if(!setup && !accept && !change) {
            if(!INTENT.matcher(text).matches()) return false;
            say(owner,"请说明工作地点和每日上限，例如 @LinBot 以后每天在 北田 日常干活 最多 8 次 类型 小麦。暂未设置。");
            return true;
        }
        var server=owner.getServer();
        var state=STATES.get(server);
        if(state==null) { say(owner,"日常设置文件不可用，未设置。"); return true; }
        var id=owner.getUuid();
        long now=server.getOverworld().getTime();
        if(accept) {
            var draft=state.pending.get(id);
            if(draft==null || draft.owner()!=owner || now>=draft.expires() || !draft.code().equals(answer.group(2))) {
                say(owner,"没有匹配或未过期的日常设置。");
                return true;
            }
            state.pending.remove(id,draft);
            if(answer.group(1).equals("取消日常")) { say(owner,"已取消设置，之前的日常不变。"); return true; }
            var plan=draft.routine();
            try {
                var signed=signed(owner,plan.bot(),LiveHiring.read(server));
                if(signed==null || !plan.contract().equals(signed.contractId()) || currentJob(owner,plan.bot())==null
                        || !scopesMatch(owner,plan)) {
                    say(owner,"合同、岗位或登记地点已变更，日常未开启。");
                    return true;
                }
                var prior=state.rows.get(plan.bot());
                if(prior==null && state.rows.size()>=MAX) { say(owner,"保存的日常设置已满。"); return true; }
                var updated=plan.attempted(prior==null?-1:prior.day());
                if(!store(server,state,updated)) { say(owner,"无法保存设置，日常未开启。"); return true; }
                ProfessionActions.stopRoutine(owner,draft.name());
                state.latest.remove(plan.bot());
                state.retries.remove(plan.bot());
                say(owner,draft.name()+" 的日常已开启。空闲、在工作时间且现场可用才行动；每游戏日最多 "+plan.limit()+"。");
            } catch(IOException | IllegalArgumentException unavailable) { say(owner,"合同或地点不可用，日常未开启。"); }
            return true;
        }
        String name=setup?set.group(1):control.group(1);
        var resident=BotLifecycle.entries(server).stream().filter(row->row.name().equalsIgnoreCase(name)).findFirst().orElse(null);
        if(resident==null) { say(owner,"没有这个已登记的 Bot。"); return true; }
        var botId=resident.id();
        if(change) {
            var prior=state.rows.get(botId);
            if(prior==null || !prior.owner().equals(id)) { say(owner,"该 Bot 没有你设置的日常。"); return true; }
            if(control.group(2).equals("查看日常")) {
                say(owner,resident.name()+"：日常"+(prior.active()?"已开启":"已暂停")+"，地点 "+prior.site()+
                        "，每日最多 "+prior.limit()+(prior.variant().isEmpty()?"":"，类型 "+prior.variant())+
                        (prior.destination().isEmpty()?"":"，目的 "+prior.destination())+"。"+
                        state.latest.getOrDefault(botId,""));
                return true;
            }
            if(!store(server,state,prior.enabled(false))) { say(owner,"保存暂停状态失败，原设置仍在。"); return true; }
            var draft=state.pending.get(id);
            if(draft!=null && draft.routine().bot().equals(botId)) state.pending.remove(id,draft);
            boolean stopped=ProfessionActions.stopRoutine(owner,resident.name());
            say(owner,"已暂停日常"+(stopped?"并停止本轮日常动作":"")+"；已发生的动作不会撤销。");
            return true;
        }
        String site=set.group(2), variant=Objects.requireNonNullElse(set.group(5),""),
                destination=Objects.requireNonNullElse(set.group(7),"");
        int limit=Integer.parseInt(set.group(3));
        try {
            var signed=signed(owner,botId,LiveHiring.read(server));
            var specialty=currentJob(owner,botId);
            var verb=set.group(8);
            var job=verb==null?specialty:ProfessionActions.actionFor(verb,variant,specialty);
            if(signed==null || specialty==null || !routineJob(job)) {
                say(owner,"这位 Bot 没有你的有效民用合同，或该任务暂不支持日常。可以明确注明「任务 种地」或「任务 搬运」。"); return true;
            }
            if(verb!=null && job==Profession.FARMER) {
                if(verb.equals("开垦") && !variant.isEmpty()) {
                    say(owner,"单独开垦不用选作物；要开垦并播种，请用「任务 种地」。");return true;
                }
                variant=dev.societybots.core.ProfessionOrderText.farmVariant(verb,variant);
            }
            if(verb!=null && job==Profession.SHEPHERD) variant=dev.societybots.core.ProfessionOrderText.animalVariant(verb,variant);
            if(!validVariant(job,variant) || !validCount(job,limit)) {
                say(owner,"这项任务不支持该类型或数量。普通岗位每日最多 16；搬运最多 32 件且须指定物品；盘点每天一次。");
                return true;
            }
            var area=WorkSites.get(owner,kind(job),site);
            var dest=destination.isEmpty()?null:WorkSites.get(owner,WorkSites.Kind.DEPOT,destination);
            if(area==null || job==Profession.TRANSPORTER && (dest==null || !area.dimension().equals(dest.dimension()))) {
                say(owner,"请先登记工作地点；搬运需要登记同维度的取货箱和目的箱。");
                return true;
            }
            var plan=new Routine(botId,id,signed.contractId(),job,site,variant,limit,destination,scope(area),scope(dest),true,-1);
            state.pending.values().removeIf(x->x.expires()<=now || !LiveHiring.human(x.owner()));
            if(state.pending.size()>=MAX_PENDING && !state.pending.containsKey(id)) { say(owner,"待确认的日常过多，请稍后再试。"); return true; }
            var code=UUID.randomUUID().toString().substring(0,8);
            state.pending.put(id,new Draft(plan,code,now+2400,owner,resident.name()));
            say(owner,resident.name()+" 的日常：在 "+site+"，每日最多 "+limit+(variant.isEmpty()?"":" "+variant)+
                    (destination.isEmpty()?"":"，送到 "+destination)+"。仅在你在线且允许工作时尝试。回复「确认日常 "+code+
                    "」或「取消日常 "+code+"」；确认前不会开始。");
        } catch(IOException | IllegalArgumentException invalid) { say(owner,"工作地点或日常参数不匹配。未开启日常。"); }
        return true;
    }

    private static void tick(MinecraftServer server) {
        if(server.getTicks()%100!=63 || server.getOverworld()==null) return;
        var state=STATES.get(server);
        if(state==null || state.rows.isEmpty()) return;
        long now=server.getOverworld().getTime(), day=now/WagePricing.GAME_DAY_TICKS;
        state.pending.values().removeIf(x->x.expires()<=now || !LiveHiring.human(x.owner()));
        if(server.getPlayerManager().getPlayerList().stream().noneMatch(LiveHiring::human)) return;
        var rows=new ArrayList<>(state.rows.values()); int n=rows.size();
        int begin=Math.floorMod(state.cursor++,n);
        PayrollJournal ledger=null;
        for(int i=0;i<n;i++){
            var plan=rows.get((begin+i)%n);
            if(!plan.active() || day<=plan.day()) continue;
            var retry=state.retries.get(plan.bot());
            if(retry!=null && retry.day()==day && (retry.count()>=3 || now<retry.next())) continue;
            var owner=server.getPlayerManager().getPlayer(plan.owner());
            var bot=server.getPlayerManager().getPlayer(plan.bot());
            if(!LiveHiring.human(owner) || SocietyBotsMod.ordinaryStamp(bot)==null
                    || owner.getServerWorld()!=bot.getServerWorld() || busy(server,bot)) continue;
            try {
                if(ledger==null) ledger=LiveHiring.read(server);
                var signed=signed(owner,plan.bot(),ledger);
                if(signed==null || !signed.contractId().equals(plan.contract()) || currentJob(owner,plan.bot())==null
                        || !scopesMatch(owner,plan)) continue;
                var world=bot.getServerWorld();
                if(signed.scheme()==Employment.Scheme.WAGED &&
                        Math.floorMod(world.getTimeOfDay(),WagePricing.GAME_DAY_TICKS)>=WorkShifts.NIGHT_START) continue;
                var site=WorkSites.get(owner,kind(plan.job()),plan.site());
                var dest=plan.destination().isEmpty()?null:WorkSites.get(owner,WorkSites.Kind.DEPOT,plan.destination());
                if(!site.in(world) || !WorkWalk.loaded(world,site.position())
                        || dest!=null && (!dest.in(world) || !WorkWalk.loaded(world,dest.position()))) continue;
                // Consume the invitation before asking the model: a restart or repeated chat cannot repeat a cycle.
                if(!store(server,state,plan.attempted(day))) continue;
                var name=bot.getGameProfile().getName();
                boolean started=ProfessionActions.startRoutine(owner,name,plan.job(),plan.site(),plan.limit(),plan.variant(),plan.destination());
                if(started) {
                    state.latest.remove(plan.bot());
                    state.retries.remove(plan.bot());
                    break; // At most one new routine each pass, even on a packed server.
                }
                // "False" proves the job was never inserted. Undo only the daily reservation; never retry an uncertain start.
                if(store(server,state,plan)) {
                    int count=retry!=null && retry.day()==day?retry.count()+1:1;
                    state.retries.put(plan.bot(),new Retry(day,now+200,count));
                    if(count>=3) {
                        state.latest.put(plan.bot(),"本周期未能开始；检查岗位、权限、工具或模型状态。");
                        say(owner,name+" 今天没能开始日常；请检查该工区是否可用，以及 Bot 的工具和模型状态。");
                    }
                }
            } catch(IOException | IllegalArgumentException unavailable) { /* Don't run from unverified or stale state. */ }
        }
    }
    private static boolean busy(MinecraftServer server,ServerPlayerEntity bot) {
        var id=bot.getUuid();
        return AdvancedPriorities.survival(bot) || ResidentSurvival.busy(server,id) || ProfessionActions.busy(server,id)
                || WorkAssignments.busy(server,id) || LiveWork.busy(server,id) || ConstructionWork.busy(server,id)
                || MilitaryWork.busy(server,id) || LiveHiring.negotiating(server,id) || LiveBuyout.locked(server,id)
                || LiveRedemption.locked(server,id);
    }
    private static Employment signed(ServerPlayerEntity owner,UUID bot,PayrollJournal journal) {
        var status=LiveHiring.employment(journal,bot);
        return owner.getUuid().equals(status.employer())
                && (status.scheme()==Employment.Scheme.WAGED || status.scheme()==Employment.Scheme.BUYOUT)?status:null;
    }
    private static Profession currentJob(ServerPlayerEntity owner,UUID bot) {
        var row=StaffEconomy.read(owner).civilianWork(bot);
        return row==null?null:row.role().profession();
    }
    private static boolean scopesMatch(ServerPlayerEntity owner,Routine p) throws IOException {
        if(!p.scope().equals(scope(WorkSites.get(owner,kind(p.job()),p.site())))) return false;
        return p.destination().isEmpty() ||
                p.destinationScope().equals(scope(WorkSites.get(owner,WorkSites.Kind.DEPOT,p.destination())));
    }
    private static String scope(WorkSites.Pin p) {
        if(p==null) return "";
        var at=p.position();
        return String.join(",",p.kind().name(),p.dimension(),Integer.toString(at.getX()),
                Integer.toString(at.getY()),Integer.toString(at.getZ()),Integer.toString(p.radius()));
    }
    private static boolean validScope(String raw) {
        return raw!=null && raw.matches("(?:AREA|DEPOT),[a-z0-9_.-]+:[a-z0-9_./-]+(?:,-?[0-9]{1,8}){4}");
    }
    private static boolean routineJob(Profession p) {
        if(p==null) return false;
        return switch(p) {
            case FARMER,FISHERMAN,SHEPHERD,CLERK,HOUSEHOLD_STEWARD,TRANSPORTER,ARMORER,BUTCHER,CARTOGRAPHER,CLERIC,
                    FLETCHER,LEATHERWORKER,LIBRARIAN,MASON,TOOLSMITH,WEAPONSMITH -> true;
            default -> false;
        };
    }
    private static WorkSites.Kind kind(Profession p) {
        return p==Profession.HOUSEHOLD_STEWARD || p==Profession.CLERK || p==Profession.TRANSPORTER?WorkSites.Kind.DEPOT:WorkSites.Kind.AREA;
    }
    private static boolean validCount(Profession p,int n) {
        return n>=1 && n<=switch(p) { case CLERK,HOUSEHOLD_STEWARD -> 1; case TRANSPORTER -> 32; default -> 16; };
    }
    private static boolean validVariant(Profession p,String v) {
        if(v==null || v.length()>64 || !v.matches("[\\p{L}\\p{N}_./:-]*")) return false;
        return switch(p) {
            case FARMER -> FarmProfession.supports(v);
            case FISHERMAN -> Set.of("","fish","钓鱼").contains(v);
            case SHEPHERD -> dev.societybots.core.ProfessionOrderText.supportsHusbandry(v);
            case CLERK,HOUSEHOLD_STEWARD -> v.isEmpty();
            case TRANSPORTER -> {
                var id=Identifier.tryParse(v);
                yield !v.isEmpty() && id!=null && Registries.ITEM.containsId(id) && !"minecraft:air".equals(id.toString());
            }
            default -> CraftProfessions.supports(p,v);
        };
    }
    private static Path file(MinecraftServer server) {
        return server.getSavePath(WorldSavePath.ROOT).resolve("societybots-profession-routines.tsv");
    }
    private static State load(MinecraftServer server) throws IOException {
        var state=new State(); var file=file(server);
        if(Files.notExists(file)) return state;
        if(Files.size(file)>128_000) throw new IOException("oversized routine store");
        var rows=Files.readAllLines(file);
        if(rows.isEmpty() || rows.size()>MAX+1 || !MAGIC.equals(rows.get(0))) throw new IOException("invalid routine store");
        for(var raw:rows.subList(1,rows.size())) {
            var r=raw.split("\\t",-1);
            if(r.length!=12 || !Set.of("0","1").contains(r[10])) throw new IOException("invalid routine row");
            var plan=new Routine(UUID.fromString(r[0]),UUID.fromString(r[1]),UUID.fromString(r[2]),Profession.valueOf(r[3]),
                    r[4],r[5],Integer.parseInt(r[6]),r[7],r[8],r[9],r[10].equals("1"),Long.parseLong(r[11]));
            if(state.rows.putIfAbsent(plan.bot(),plan)!=null) throw new IOException("duplicate routine");
        }
        return state;
    }
    private static boolean store(MinecraftServer server,State state,Routine change) {
        var prior=state.rows.put(change.bot(),change);
        var file=file(server);
        Path stage=null;
        try {
            var body=new StringBuilder(MAGIC).append('\n');
            for(var p:state.rows.values()) body.append(String.join("\t",p.bot().toString(),p.owner().toString(),p.contract().toString(),
                    p.job().name(),p.site(),p.variant(),Integer.toString(p.limit()),p.destination(),p.scope(),p.destinationScope(),
                    p.active()?"1":"0",Long.toString(p.day()))).append('\n');
            stage=Files.createTempFile(file.getParent(),"societybots-routines-",".tmp");
            Files.writeString(stage,body);
            try(var channel=FileChannel.open(stage,StandardOpenOption.WRITE)) { channel.force(true); }
            Files.move(stage,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch(IOException unavailable) {
            if(prior==null) state.rows.remove(change.bot()); else state.rows.put(change.bot(),prior);
            return false;
        } finally { if(stage!=null) try { Files.deleteIfExists(stage); } catch(IOException ignored) {} }
    }
    private static void say(ServerPlayerEntity owner,String text) {
        owner.sendMessage(Text.literal("【Bot 日常】"+text),false);
    }
}
