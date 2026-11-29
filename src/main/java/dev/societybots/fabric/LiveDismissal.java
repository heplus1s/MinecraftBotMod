package dev.societybots.fabric;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.societybots.core.Payroll;
import dev.societybots.core.PayrollJournal;
import java.io.IOException;
import java.util.*;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

/** Owner-authenticated release of a hired Bot; never buys out or erases a due payroll item. */
final class LiveDismissal {
    private static final int PREVIEW_TICKS=1200, MAX_HOUSEHOLDS=256, CLEANUPS_PER_TICK=8;
    private record Offer(UUID owner,UUID worker,String name,Payroll.State terms,String code,long expires) {}
    private static final Map<MinecraftServer,Map<UUID,Offer>> PREVIEWS=new WeakHashMap<>();
    private static final Map<MinecraftServer,Integer> CURSORS=new WeakHashMap<>();
    private LiveDismissal() {}

    static void install() {
        ServerLifecycleEvents.SERVER_STOPPING.register(server->{ PREVIEWS.remove(server); CURSORS.remove(server); });
        ServerTickEvents.END_SERVER_TICK.register(server->{
            if(server.getTicks()%100!=41 || server.getPlayerManager().getPlayerList().stream().noneMatch(LiveHiring::human)) return;
            if(server.getOverworld()==null) return;
            var offers=PREVIEWS.get(server);
            long now=server.getOverworld().getTime();
            if(offers!=null) offers.values().removeIf(offer->now>=offer.expires());
            try {
                var ledger=LiveHiring.read(server);
                var queued=ledger.dismissalCleanups();
                if(queued.isEmpty()) return;
                int size=queued.size(), start=Math.floorMod(CURSORS.getOrDefault(server,0),size);
                int visited=0, attempted=0;
                while(visited<size && attempted<CLEANUPS_PER_TICK) {
                    var item=queued.get((start+visited++)%size);
                    var owner=server.getPlayerManager().getPlayer(item.owner());
                    if(!LiveHiring.human(owner)) continue;
                    cleanup(owner,ledger,item);
                    attempted++;
                }
                CURSORS.put(server,start+visited);
            } catch(IOException | IllegalArgumentException invalid) { /* Preserve the durable queue and retry. */ }
        });
    }
    static LiteralArgumentBuilder<ServerCommandSource> command() {
        return CommandManager.literal("dismiss")
            .then(CommandManager.literal("preview")
                .then(CommandManager.argument("bot",StringArgumentType.word()).executes(ctx->say(ctx.getSource(),
                        preview(ctx.getSource().getPlayer(),StringArgumentType.getString(ctx,"bot"))))))
            .then(CommandManager.literal("confirm")
                .then(CommandManager.argument("code",StringArgumentType.word()).executes(ctx->say(ctx.getSource(),
                        confirm(ctx.getSource().getPlayer(),StringArgumentType.getString(ctx,"code"))))));
    }
    private static int say(ServerCommandSource source,String message) {
        source.sendFeedback(()->Text.literal("【解雇】"+message),false);
        return 1;
    }
    private static Payroll.State current(PayrollJournal journal,UUID worker) {
        return journal.entries().stream().filter(row->row.agreement().bot().equals(worker)).findFirst().orElse(null);
    }
    static String preview(ServerPlayerEntity owner,String bot) {
        if(!LiveHiring.human(owner) || !owner.getServer().isOnThread() || bot==null)
            return "只有当前在线的签约家主可以处理解雇。";
        var server=owner.getServer();
        var saved=BotLifecycle.entries(server).stream().filter(row->row.name().equalsIgnoreCase(bot)
                || row.id().toString().equals(bot)).findFirst().orElse(null);
        if(saved==null) return "找不到已登记的 Bot。";
        try {
            var id=owner.getUuid();
            long now=server.getOverworld().getTime();
            var ledger=LiveHiring.read(server);
            var row=current(ledger,saved.id());
            var barrier=blocked(row,id,now);
            if(barrier!=null) return barrier;
            if(busy(server,saved.id())) return "Bot 有在执行的任务，请先结束或取消任务。";
            var choices=PREVIEWS.computeIfAbsent(server,key->new HashMap<>());
            choices.values().removeIf(offer->now>=offer.expires());
            if(choices.size()>=MAX_HOUSEHOLDS && !choices.containsKey(id)) return "待确认列表已满，请稍后再试。";
            var code=UUID.randomUUID().toString().substring(0,8);
            choices.put(id,new Offer(id,saved.id(),saved.name(),row,code,now+PREVIEW_TICKS));
            return "解雇 "+saved.name()+"：恢复独立，停止此合同后续发薪，解除管家或军官职务；不退已付工资。确认请输入 /botmod dismiss confirm "+code+"。";
        } catch(IOException | IllegalArgumentException invalid) { return "工资账本当前不可用，未变更。"; }
    }
    static String confirm(ServerPlayerEntity owner,String code) {
        return confirm(owner,code,()->{});
    }
    static String confirm(ServerPlayerEntity owner,String code,Runnable committed) {
        if(!LiveHiring.human(owner) || !owner.getServer().isOnThread() || code==null)
            return "只有当前在线的签约家主可以处理解雇。";
        var server=owner.getServer();
        var options=PREVIEWS.get(server);
        var choice=options==null?null:options.get(owner.getUuid());
        long now=server.getOverworld().getTime();
        if(choice==null || !choice.code().equals(code) || !choice.owner().equals(owner.getUuid()) || now>=choice.expires())
            return "确认码无效或已过期，请重新预览。";
        options.remove(owner.getUuid(),choice);
        try {
            var ledger=LiveHiring.read(server);
            var row=current(ledger,choice.worker());
            var barrier=blocked(row,owner.getUuid(),now);
            if(barrier!=null) return barrier;
            if(!choice.terms().equals(row)) return "合同或工资状态已变化，请重新预览。";
            if(busy(server,choice.worker())) return "Bot 正在执行任务，请先结束或取消任务。";
            if(!ledger.dismiss(row,owner.getUuid(),now)) return "未能保存解雇，合同没有变更。";
            var entry=new PayrollJournal.DismissalCleanup(choice.worker(),owner.getUuid(),row.agreement().contractId());
            boolean complete=cleanup(owner,ledger,entry);
            committed.run();
            return "已解雇 "+choice.name()+"，已恢复独立，本合同不会再发薪。"
                    +(complete?"原银行代付授权和对应领导席位均已清理。":"银行授权或席位的清理仍在重试，未扣款。");
        } catch(IOException | IllegalArgumentException invalid) { return "工资账本不可用，未完成解雇。"; }
    }
    private static String blocked(Payroll.State row,UUID owner,long now) {
        return switch(PayrollJournal.dismissalStatus(row,owner,now)) {
            case READY -> null;
            case INELIGIBLE -> "只能解雇你已签约的受雇 Bot；独立或买断身份不适用。";
            case PENDING_WAGE -> "有一笔工资仍在核对结果；等原编号结算后再解雇，请勿重复付款。";
            case WAGE_DUE -> "有已到期的工资，请先在发薪页结清，再解雇。";
        };
    }
    private static boolean busy(MinecraftServer server,UUID worker) {
        return WorkAssignments.busy(server,worker) || ConstructionWork.busy(server,worker) || MilitaryWork.busy(server,worker)
                || LiveWork.busy(server,worker) || LiveHiring.negotiating(server,worker)
                || LiveBuyout.locked(server,worker) || LiveRedemption.locked(server,worker);
    }
    private static boolean cleanup(ServerPlayerEntity owner,PayrollJournal ledger,PayrollJournal.DismissalCleanup entry) {
        if(!owner.getUuid().equals(entry.owner())) return false;
        var cleared=StaffEconomy.clearDismissedSeats(owner,entry.worker());
        var revoked=HouseholdBank.revokeDismissedContract(owner,entry.contract());
        return cleared && revoked && ledger.finishDismissalCleanup(entry);
    }
}
