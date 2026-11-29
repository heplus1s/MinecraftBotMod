package dev.societybots.fabric;

import dev.societybots.core.BotOccupation;
import dev.societybots.core.Employment;
import dev.societybots.core.Provisioning;
import dev.societybots.core.Payroll;
import dev.societybots.core.PayrollJournal;
import dev.societybots.core.PayrollWindow;
import dev.societybots.core.StaffTables;
import java.io.IOException;
import java.util.*;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;

/** One server-thread entry point for scheduled pay and the same approved due period from the UI. */
final class BankPayroll {
    private static final int LIMIT=16;
    private static final Map<MinecraftServer,Integer> CURSOR=new WeakHashMap<>();
    private static final Map<MinecraftServer,Map<String,Long>> STEWARD_NEXT=new WeakHashMap<>();
    private BankPayroll() {}
    private record Books(PayrollJournal journal,Properties settings,Set<UUID> registered,List<Payroll.State> entries) {
        static Books open(MinecraftServer server) throws IOException {
            var root=server.getSavePath(WorldSavePath.ROOT);
            var journal=PayrollJournal.read(root.resolve("societybots-payroll.tsv"));
            var known=new HashSet<UUID>();
            BotLifecycle.entries(server).forEach(bot->known.add(bot.id()));
            return new Books(journal,StaffEconomy.readSettings(root),known,journal.entries());
        }
        Provisioning.Member steward(UUID owner) {
            var configured=settings.getProperty(owner+".seat.steward");
            if(configured==null) return null;
            var steward=UUID.fromString(configured);
            return registered.contains(steward) && journal.entries().stream().map(Payroll.State::agreement)
                    .anyMatch(e->steward.equals(e.bot()) && owner.equals(e.employer()) && e.scheme()==Employment.Scheme.WAGED)
                    ?new Provisioning.Member(steward,owner,new BotOccupation(Employment.Scheme.WAGED,owner,
                    BotOccupation.Labor.STANDARD,BotOccupation.Profession.HOUSEHOLD_STEWARD,BotOccupation.Branch.AUTO)):null;
        }
    }
    static void install() {
        ServerTickEvents.END_SERVER_TICK.register(server->{
            if(server.getTicks()%100==50) dev.societybots.militia.LightUnitEconomy.tick(server);
        });
        ServerTickEvents.END_SERVER_TICK.register(server->{
            var world=server.getOverworld();
            if(world==null || server.getTicks()%100!=0) return;
            try {
                var books=Books.open(server);
                var entries=books.entries();
                int size=entries.size();
                if(size==0) return;
                int start=Math.floorMod(CURSOR.getOrDefault(server,0),size);
                int visited=0,worked=0;
                long now=world.getTime();
                while(visited<size && worked<LIMIT) {
                    var state=entries.get((start+visited++)%size);
                    if(state.pending()==null && !automatic(books,state,now)) continue;
                    var result=step(server,books,state,now,null);
                    if(result==Payroll.Result.AWAITING_STEWARD) requestSteward(server,books,state,now,false);
                    worked++;
                }
                CURSOR.put(server,(start+visited)%size);
            } catch(IOException | IllegalArgumentException invalid) {
                // If saved policy cannot be read, do not guess or route payments elsewhere.
            }
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server->{ CURSOR.remove(server); STEWARD_NEXT.remove(server); });
    }
    private static boolean automatic(Books books,Payroll.State state,long now) {
        var e=state.agreement();
        return e.terms()!=null && now>=state.retryAfter()
                && PayrollWindow.automatic(now,e.nextPeriod(),StaffEconomy.paySchedule(books.settings(),e.employer()));
    }
    record Overview(int early,int due,int overdue) {}
    static Overview overview(ServerPlayerEntity owner) {
        try {
            var books=Books.open(owner.getServer());
            long now=owner.getServer().getOverworld().getTime();
            int early=0,due=0,overdue=0;
            for(var state:books.entries()) {
                var e=state.agreement();
                if(e.terms()==null || !owner.getUuid().equals(e.employer()) || !books.registered().contains(e.bot())) continue;
                switch(PayrollWindow.status(now,e.nextPeriod())) {
                    case EARLY -> early++;
                    case DUE, GRACE -> due++;
                    case OVERDUE -> overdue++;
                    default -> { }
                }
            }
            return new Overview(early,due,overdue);
        } catch(IOException | IllegalArgumentException invalid) { return new Overview(0,0,0); }
    }
    static Set<String> visibleDue(ServerPlayerEntity owner) {
        try {
            var server=owner.getServer();
            var books=Books.open(server);
            long now=server.getOverworld().getTime();
            var due=new LinkedHashSet<String>();
            for(var state:books.entries()) {
                var e=state.agreement();
                if(owner.getUuid().equals(e.employer()) && books.registered().contains(e.bot()))
                    Payroll.windowWage(state,now).ifPresent(wage->due.add(wage.reference()));
                if(due.size()>=LIMIT) break;
            }
            return Set.copyOf(due);
        } catch(IOException | IllegalArgumentException invalid) { return Set.of(); }
    }
    static String manual(ServerPlayerEntity owner,Set<String> shown) {
        if(shown.isEmpty()) return "打开列表时没有可发工资；已刷新。";
        try {
            var server=owner.getServer();
            var books=Books.open(server);
            int matched=0,recorded=0;
            String blocked="";
            long now=server.getOverworld().getTime();
            for(var state:books.entries()) {
                var e=state.agreement();
                if(!owner.getUuid().equals(e.employer())
                        || Payroll.windowWage(state,now).filter(wage->shown.contains(wage.reference())).isEmpty()) continue;
                matched++;
                var result=step(server,books,state,now,null);
                if(result==Payroll.Result.RECORDED) recorded++;
                else {
                    if(result==Payroll.Result.AWAITING_STEWARD) requestSteward(server,books,state,now,true);
                    blocked=switch(result) {
                    case AWAITING_STEWARD -> "已有管家，本期等待管家选择付款方式。";
                    case UNAUTHORIZED -> "没有有效的家庭银行代付授权。";
                    case STORAGE_UNAVAILABLE -> "工资账本不可用。";
                    case CHANNEL_UNAVAILABLE -> "该付款渠道暂不可用。";
                    case AWAITING_RECEIPT -> "银行尚未确认本期结果，未换编号重试。";
                    case PAYMENT_SHORT -> "余额或可用纸币不足，保留本期待补发。";
                    default -> "本期状态已变化。";
                };
                }
            }
            return matched==0?"列表中的工资已处理或合同已变化，未再次发放。"
                    :"已确认发放 "+recorded+" 笔。"+blocked;
        } catch(IOException | IllegalArgumentException invalid) { return "人员或工资账本不可用，未发薪。"; }
    }
    private static void requestSteward(MinecraftServer server,Books books,Payroll.State state,long now,boolean manual) {
        var agreement=state.agreement();
        var wage=Payroll.windowWage(state,now).orElseThrow();
        var steward=books.steward(wage.employer());
        if(steward==null) return;
        var actor=server.getPlayerManager().getPlayer(steward.id());
        var stamp=SocietyBotsMod.ordinaryStamp(actor);
        if(stamp==null) return;
        var limits=STEWARD_NEXT.computeIfAbsent(server,key->new HashMap<>());
        limits.values().removeIf(deadline->now>=deadline);
        if(limits.containsKey(wage.reference())) return;
        var bank=HouseholdBank.connect(server,wage.employer(),agreement.contractId());
        if(bank==null || !bank.canPost(wage,state.price().currency())) return;
        boolean paper;
        try {
            int amount=wage.amount().intValueExact();
            paper=amount>=1 && amount<=10_000 && "note".equals(state.price().currency()) && HouseholdCash.connect(server,wage.employer())!=null;
        } catch(ArithmeticException fraction) { paper=false; }
        if(!SocietyBotsMod.requestPayrollRoute(steward.id(),wage.amount().toPlainString(),state.price().currency(),paper,
                answer->server.execute(()->{
                    if(!stamp.equals(SocietyBotsMod.ordinaryStamp(actor))) return;
                    var channel=switch(answer.orElse("")) {
                        case "bank" -> Payroll.Channel.HOUSEHOLD_BANK;
                        case "paper" -> Payroll.Channel.HOUSEHOLD_CASH;
                        default -> null;
                    };
                    if(channel==null) return;
                    try {
                        var current=Books.open(server);
                        long tick=server.getOverworld().getTime();
                        current.entries().stream().filter(fresh->Payroll.windowWage(fresh,tick)
                                .filter(wage::equals).isPresent() && fresh.pending()==null && (manual || automatic(current,fresh,tick))).findFirst().ifPresent(fresh->
                                step(server,current,fresh,tick,new Payroll.Choice(steward.id(),channel)));
                    } catch(IOException | IllegalArgumentException invalid) { /* changed or unavailable */ }
                }))) return;
        limits.put(wage.reference(),now+600);
    }
    private static Payroll.Result step(MinecraftServer server,Books books,Payroll.State state,long now,Payroll.Choice choice) {
        var agreement=state.agreement();
        var wage=Payroll.windowWage(state,now).orElse(null);
        if(wage==null) return Payroll.Result.NOT_DUE;
        if(state.pending()==null && LiveRedemption.locked(server,wage.bot())) return Payroll.Result.UNAUTHORIZED;
        if(!books.registered().contains(wage.bot())) return Payroll.Result.UNAUTHORIZED;
        var bank=HouseholdBank.connect(server,wage.employer(),agreement.contractId());
        if(bank==null) return Payroll.Result.CHANNEL_UNAVAILABLE;
        var currency=state.price().currency();
        boolean prepared=state.pending()!=null;
        var steward=prepared?null:books.steward(wage.employer());
        if(!prepared && !bank.canPost(wage,currency)) return Payroll.Result.UNAUTHORIZED;
        if(!prepared && steward!=null && choice==null) return Payroll.Result.AWAITING_STEWARD;
        var cash=HouseholdCash.connect(server,wage.employer());
        var authority=new Payroll.Authority(wage.employer(),!prepared,steward,steward!=null);
        var result=Payroll.stepWindow(state,now,books.journal(),channel->channel==Payroll.Channel.HOUSEHOLD_BANK?bank:cash,
                authority,choice);
        if(result==Payroll.Result.PAYMENT_SHORT) {
            var owner=server.getPlayerManager().getPlayer(wage.employer());
            if(owner!=null) owner.sendMessage(Text.literal("【Bot 发薪】家庭余额或可用纸币不足，本期工资保留待补发。"),false);
        }
        if(result==Payroll.Result.RECORDED) {
            var owner=server.getPlayerManager().getPlayer(wage.employer());
            var route=prepared?state.pendingChannel():choice==null?Payroll.Channel.HOUSEHOLD_BANK:choice.channel();
            var processor=route==Payroll.Channel.HOUSEHOLD_BANK?bank:cash;
            var receipt=processor==null?Employment.Receipt.UNKNOWN:processor.receipt(wage,currency);
            if(receipt==Employment.Receipt.PAID && !prepared && choice!=null && steward!=null
                    && steward.id().equals(choice.authenticatedSteward()))
                LiveLeadership.confirmed(server,steward.id(),StaffTables.Seat.STEWARD,wage.reference());
            if(owner!=null && receipt==Employment.Receipt.INSUFFICIENT)
                owner.sendMessage(Text.literal("【Bot 发薪】所选家庭账户余额不足，本期 "+wage.amount().toPlainString()+" "+currency+" 未支付。"),false);
        }
        return result;
    }
}
