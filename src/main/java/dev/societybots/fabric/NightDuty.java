package dev.societybots.fabric;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.societybots.core.Employment;
import dev.societybots.core.WagePricing;
import dev.societybots.core.WorkShifts;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;

/** Separate, scoped in-game overtime fee for an employed soldier. No automatic debit or officer authority. */
final class NightDuty {
    record Scope(UUID owner,UUID worker,UUID contract,UUID commander,String pin) {}
    private record Ticket(Scope scope,UUID op,long until,BigDecimal amount) {}
    private NightDuty() {}
    static LiteralArgumentBuilder<ServerCommandSource> command() {
        return CommandManager.literal("night-pay")
                .then(CommandManager.argument("order",StringArgumentType.word())
                .then(CommandManager.argument("worker",StringArgumentType.word())
                .then(CommandManager.argument("notes",StringArgumentType.word()).executes(ctx->offer(ctx.getSource(),
                        StringArgumentType.getString(ctx,"order"),StringArgumentType.getString(ctx,"worker"),
                        StringArgumentType.getString(ctx,"notes"))))));
    }
    static boolean night(ServerPlayerEntity bot) {
        return Math.floorMod(bot.getServerWorld().getTimeOfDay(),WagePricing.GAME_DAY_TICKS)>=WorkShifts.NIGHT_START;
    }
    static boolean permission(MinecraftServer server,Scope scope,boolean allowPost) {
        try {
            var stored=read(server,scope.worker());
            if(stored==null || !stored.scope().equals(scope) || server.getOverworld().getTime()>=stored.until()) return false;
            return settle(server,stored,allowPost)==Employment.Receipt.PAID;
        } catch(IOException | IllegalArgumentException invalid) { return false; }
    }
    private static int offer(ServerCommandSource source,String code,String name,String raw) {
        var owner=source.getPlayer();
        if(!LiveHiring.human(owner) || !raw.matches("[0-9]{1,9}(\\.[0-9]{1,4})?")) return 0;
        var amount=new BigDecimal(raw);
        if(amount.signum()<=0) return 0;
        var server=source.getServer();
        var bot=server.getPlayerManager().getPlayer(name);
        var stamp=SocietyBotsMod.ordinaryStamp(bot);
        var scope=stamp==null?null:MilitaryWork.nightScope(owner,bot,code);
        if(scope==null || !night(bot)) { say(owner,"没有匹配的在岗雇佣兵夜间任务。"); return 0; }
        try {
            var saved=read(server,scope.worker());
            long now=server.getOverworld().getTime();
            if(saved!=null && now<saved.until()) {
                if(!saved.scope().equals(scope) || saved.amount().compareTo(amount)!=0) {
                    say(owner,"这位雇佣兵已有一笔未结束的加班授权，不能改金额或换任务。"); return 0;
                }
                reply(owner,settle(server,saved,true));
                return 1;
            }
            long daylight=Math.floorMod(bot.getServerWorld().getTimeOfDay(),WagePricing.GAME_DAY_TICKS);
            var ticket=new Ticket(scope,UUID.randomUUID(),now+WagePricing.GAME_DAY_TICKS-daylight,amount);
            if(!SocietyBotsMod.requestNightConsent(scope.worker(),amount.toPlainString(),answer->server.execute(()->{
                if(!"accept".equals(answer) || !LiveHiring.human(owner) || !stamp.equals(SocietyBotsMod.ordinaryStamp(bot))
                        || !scope.equals(MilitaryWork.nightScope(owner,bot,code)) || !night(bot)
                        || server.getOverworld().getTime()>=ticket.until()) {
                    if(LiveHiring.human(owner)) say(owner,"当前任务或夜间条款未获同意，未扣款。");
                    return;
                }
                try {
                    var prior=read(server,scope.worker());
                    if(prior!=null && server.getOverworld().getTime()<prior.until()) return;
                    if(!HouseholdBank.authorize(owner,ticket.op(),scope.worker(),"note",amount,amount,ticket.until())) {
                        say(owner,"家庭银行没有签发本次加班授权，未支付。"); return;
                    }
                    write(server,ticket);
                    reply(owner,settle(server,ticket,true));
                } catch(IOException | IllegalArgumentException invalid) { say(owner,"加班账目不可用，未换编号重试。"); }
            }))) { say(owner,"模型当前不可用。"); return 0; }
            say(owner,"已请求 Bot 接受本次额外 "+amount.toPlainString()+" 央行券；未同意前不扣款。");
            return 1;
        } catch(IOException | IllegalArgumentException invalid) { say(owner,"加班账目不可用。"); return 0; }
    }
    private static Employment.Receipt settle(MinecraftServer server,Ticket t,boolean allowPost) {
        var s=t.scope();
        var adapter=HouseholdBank.connect(server,s.owner(),t.op());
        if(adapter==null) return Employment.Receipt.SERVER_UNAVAILABLE;
        var request=new Employment.Wage(s.owner(),s.worker(),t.amount(),0,"night-duty:"+t.op());
        var receipt=adapter.receipt(request,"note");
        return allowPost && receipt==Employment.Receipt.NOT_FOUND?adapter.post(request,"note"):receipt;
    }
    private static void reply(ServerPlayerEntity owner,Employment.Receipt receipt) {
        say(owner,switch(receipt) {
            case PAID -> "加班费确认到账；限定当前据点命令和本夜。";
            case INSUFFICIENT -> "家庭账户余额不足，未支付；Bot 可以不执行。";
            default -> "尚未确认到账；不会换交易编号重扣。";
        });
    }
    private static Ticket read(MinecraftServer server,UUID worker) throws IOException {
        var path=path(server,worker);
        if(Files.notExists(path)) return null;
        if(Files.size(path)>2048) throw new IOException("bad night journal");
        var row=Files.readString(path).strip().split("\\t",-1);
        try {
            if(row.length!=8 || !row[0].equals("night-v1") || !row[5].matches("[a-zA-Z0-9_./:,-]{1,180}"))
                throw new IllegalArgumentException("bad night data");
            var s=new Scope(UUID.fromString(row[1]),worker,UUID.fromString(row[2]),UUID.fromString(row[3]),row[5]);
            var amount=new BigDecimal(row[7]);
            new WagePricing.ContractPrice(worker,"note",amount,WagePricing.SERVER_MONTH_TICKS);
            return new Ticket(s,UUID.fromString(row[4]),Long.parseLong(row[6]),amount);
        } catch(IllegalArgumentException bad) { throw new IOException("bad night row",bad); }
    }
    private static void write(MinecraftServer server,Ticket t) throws IOException {
        var path=path(server,t.scope().worker());
        Files.createDirectories(path.getParent());
        var temp=Files.createTempFile(path.getParent(),"night-",".tmp");
        try {
            var s=t.scope();
            Files.writeString(temp,String.join("\t","night-v1",s.owner().toString(),s.contract().toString(),
                    s.commander().toString(),t.op().toString(),s.pin(),Long.toString(t.until()),t.amount().toPlainString())+"\n");
            try(var channel=FileChannel.open(temp,StandardOpenOption.WRITE)) { channel.force(true); }
            Files.move(temp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(temp); }
    }
    private static Path path(MinecraftServer server,UUID worker) {
        return server.getSavePath(WorldSavePath.ROOT).resolve("societybots-night-duty").resolve(worker+".tsv");
    }
    private static void say(ServerPlayerEntity p,String message) {
        p.sendMessage(Text.literal("【夜间加班】"+message),false);
    }
}
