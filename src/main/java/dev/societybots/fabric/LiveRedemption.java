package dev.societybots.fabric;

import dev.societybots.core.Employment;
import dev.societybots.core.Payroll;
import dev.societybots.core.WagePricing;
import java.io.IOException;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;

/** A bought Bot may elect to use its own savings at the locked sale price; no player can do it for the Bot. */
final class LiveRedemption {
    private record Attempt(UUID contract,UUID resident,UUID owner,UUID operation,String currency,BigDecimal amount) {}
    private record API(Method funds,Method post,Method receipt,Method revokePayroll) {}
    private static final Map<MinecraftServer,Integer> CURSOR=new WeakHashMap<>();
    private static final Map<MinecraftServer,Map<UUID,Long>> NEXT=new WeakHashMap<>();
    private LiveRedemption() {}
    static void install() {
        ServerLifecycleEvents.SERVER_STOPPING.register(server->{ CURSOR.remove(server); NEXT.remove(server); });
        ServerTickEvents.END_SERVER_TICK.register(server->{
            if(server.getTicks()%120!=85) return;
            var roster=BotLifecycle.entries(server);
            if(roster.isEmpty()) return;
            int cursor=CURSOR.getOrDefault(server,0);
            var actor=roster.get(Math.floorMod(cursor,roster.size()));
            CURSOR.put(server,cursor+1);
            try {
                var current=read(server,actor.id());
                if(current!=null) { settle(server,current); return; }
                offer(server,actor.id());
            } catch(IOException | IllegalArgumentException invalid) { /* no withdrawal on bad stored terms */ }
        });
    }
    static boolean locked(MinecraftServer server,UUID resident) {
        try { return read(server,resident)!=null; }
        catch(IOException ignored) { return true; }
    }

    private static void offer(MinecraftServer server,UUID id) throws IOException {
        var bot=server.getPlayerManager().getPlayer(id);
        var stamp=SocietyBotsMod.ordinaryStamp(bot);
        if(stamp==null || busy(server,id)) return;
        var row=LiveHiring.read(server).entries().stream().filter(state->state.agreement().bot().equals(id)).findFirst().orElse(null);
        if(row==null || row.pending()!=null || row.agreement().scheme()!=Employment.Scheme.BUYOUT || LiveBuyout.locked(server,id)) return;
        long now=server.getOverworld().getTime();
        var next=NEXT.computeIfAbsent(server,key->new HashMap<>());
        if(now<next.getOrDefault(id,0L)) return;
        var terms=LiveBuyout.journal(server).sold(id,row.agreement().contractId()).orElse(null);
        if(terms==null || !row.agreement().employer().equals(terms.pending().employer())) return;
        var amount=terms.quote().lockedRedemption();
        var currency=terms.quote().currency();
        var api=api();
        if(api==null || !funds(api,bot,currency,amount)) return;
        var a=new Attempt(row.agreement().contractId(),id,row.agreement().employer(),UUID.randomUUID(),currency,amount);
        if(SocietyBotsMod.requestRedemptionConsent(id,amount.toPlainString(),currency,decision->server.execute(()->{
            if(!"redeem".equals(decision) || !stamp.equals(SocietyBotsMod.ordinaryStamp(bot)) || busy(server,id)) return;
            try {
                if(read(server,id)!=null || !permitted(server,a) || !funds(api,bot,currency,amount)) return;
                write(server,a);
                settle(server,a);
            } catch(IOException | IllegalArgumentException invalid) { /* persisted reference, if any, will be reconciled */ }
        }))) next.put(id,now+24_000);
    }
    static boolean canPost(ServerPlayerEntity resident,UUID owner,UUID key,String currency,BigDecimal amount) {
        if(!SocietyBotsMod.isRegisteredOrdinary(resident) || amount==null) return false;
        try {
            var server=resident.getServer();
            var a=read(server,resident.getUuid());
            return a!=null && a.operation().equals(key) && a.owner().equals(owner) && a.currency().equals(currency)
                    && a.amount().compareTo(amount)==0 && permitted(server,a);
        } catch(IOException | IllegalArgumentException invalid) { return false; }
    }

    /** Only the exact durable redemption may revoke its own former payroll mandate. */
    static boolean canRevokePayroll(MinecraftServer server,UUID resident,UUID owner,UUID contract,
                                    UUID operation,String currency,BigDecimal amount) {
        if(server==null || !server.isOnThread() || resident==null || amount==null) return false;
        try {
            var attempt=read(server,resident);
            if(attempt==null || !attempt.contract().equals(contract) || !attempt.owner().equals(owner)
                    || !attempt.operation().equals(operation) || !attempt.currency().equals(currency)
                    || attempt.amount().compareTo(amount)!=0) return false;
            var row=LiveHiring.read(server).entries().stream().filter(x->x.agreement().bot().equals(resident)).findFirst().orElse(null);
            if(row==null || row.pending()!=null || !contract.equals(row.agreement().contractId())
                    || !(row.agreement().scheme()==Employment.Scheme.INDEPENDENT && row.agreement().employer()==null
                      || row.agreement().scheme()==Employment.Scheme.BUYOUT && owner.equals(row.agreement().employer()))) return false;
            return LiveBuyout.journal(server).sold(resident,contract)
                    .filter(sale->owner.equals(sale.pending().employer()) && currency.equals(sale.quote().currency())
                            && amount.compareTo(sale.quote().lockedRedemption())==0).isPresent();
        } catch(IOException | IllegalArgumentException invalid) { return false; }
    }

    private static boolean permitted(MinecraftServer server,Attempt a) throws IOException {
        var row=LiveHiring.read(server).entries().stream().filter(x->x.agreement().bot().equals(a.resident())).findFirst().orElse(null);
        if(row==null || row.pending()!=null || row.agreement().scheme()!=Employment.Scheme.BUYOUT
                || !a.contract().equals(row.agreement().contractId()) || !a.owner().equals(row.agreement().employer())
                || LiveBuyout.locked(server,a.resident()) || busy(server,a.resident())) return false;
        var quote=LiveBuyout.journal(server).sold(a.resident(),a.contract()).map(terms->terms.quote()).orElse(null);
        return quote!=null && quote.currency().equals(a.currency()) && quote.lockedRedemption().compareTo(a.amount())==0;
    }

    private static void settle(MinecraftServer server,Attempt a) throws IOException {
        var api=api();
        if(api==null) return;
        String status=receipt(api,server,a);
        if("NOT_FOUND".equals(status) && permitted(server,a)) {
            var bot=server.getPlayerManager().getPlayer(a.resident());
            if(SocietyBotsMod.isRegisteredOrdinary(bot)) status=post(api,bot,a);
        }
        if("INSUFFICIENT".equals(status)) {
            Files.deleteIfExists(path(server,a.resident()));
            return;
        }
        if(!"PAID".equals(status)) return;
        var ledger=LiveHiring.read(server);
        var row=ledger.entries().stream().filter(x->x.agreement().bot().equals(a.resident())).findFirst().orElse(null);
        if(row==null || !row.agreement().contractId().equals(a.contract())) return;
        // Keep the durable attempt until BankMod has cleared the exact old mandate, even if the owner is offline.
        if(!"PAID".equals(outcome(api.revokePayroll(),server,a.resident(),a.owner(),a.contract(),a.operation(),a.currency(),a.amount()))) return;
        if(row.agreement().scheme()==Employment.Scheme.BUYOUT && a.owner().equals(row.agreement().employer()) && row.pending()==null) {
            var released=new Employment(a.contract(),a.resident(),null,Employment.Scheme.INDEPENDENT,null,0,0);
            if(!ledger.replace(row,new Payroll.State(released,row.price(),null))) return;
        } else if(row.agreement().scheme()!=Employment.Scheme.INDEPENDENT) return;
        Files.deleteIfExists(path(server,a.resident()));
        var owner=server.getPlayerManager().getPlayer(a.owner());
        if(LiveHiring.human(owner)) owner.sendMessage(Text.literal("【买断】Bot 已付清锁定赎身价，恢复独立。"),false);
    }

    private static boolean busy(MinecraftServer server,UUID id) {
        return ConstructionWork.busy(server,id) || WorkAssignments.busy(server,id) || MilitaryWork.busy(server,id) || LiveWork.busy(server,id);
    }
    private static API api() {
        if(!FabricLoader.getInstance().isModLoaded("bankmod")) return null;
        try {
            var c=Class.forName("dev.jdguo.bank.api.BotRedemption");
            return new API(c.getMethod("hasFunds",ServerPlayerEntity.class,String.class,BigDecimal.class),
                    c.getMethod("post",ServerPlayerEntity.class,UUID.class,UUID.class,String.class,BigDecimal.class),
                    c.getMethod("receipt",MinecraftServer.class,UUID.class,UUID.class,UUID.class,String.class,BigDecimal.class),
                    c.getMethod("revokePaidPayroll",MinecraftServer.class,UUID.class,UUID.class,UUID.class,UUID.class,String.class,BigDecimal.class));
        } catch(ReflectiveOperationException | LinkageError | RuntimeException invalid) { return null; }
    }
    private static boolean funds(API api,ServerPlayerEntity bot,String currency,BigDecimal amount) {
        try { return Boolean.TRUE.equals(api.funds().invoke(null,bot,currency,amount)); }
        catch(ReflectiveOperationException | LinkageError | RuntimeException invalid) { return false; }
    }
    private static String receipt(API api,MinecraftServer server,Attempt a) {
        return outcome(api.receipt(),server,a.resident(),a.owner(),a.operation(),a.currency(),a.amount());
    }
    private static String post(API api,ServerPlayerEntity bot,Attempt a) {
        return outcome(api.post(),bot,a.owner(),a.operation(),a.currency(),a.amount());
    }
    private static String outcome(Method api,Object... values) {
        try {
            var result=api.invoke(null,values);
            return result instanceof Enum<?> code?code.name():"UNAVAILABLE";
        } catch(ReflectiveOperationException | LinkageError | RuntimeException invalid) { return "UNAVAILABLE"; }
    }
    private static Path path(MinecraftServer server,UUID resident) {
        return server.getSavePath(WorldSavePath.ROOT).resolve("societybots-redemptions").resolve(resident+".tsv");
    }
    private static Attempt read(MinecraftServer server,UUID resident) throws IOException {
        var file=path(server,resident);
        if(Files.notExists(file)) return null;
        if(Files.size(file)>2048) throw new IOException("redemption journal too large");
        var parts=Files.readString(file).strip().split("\\t",-1);
        if(parts.length!=6 || !parts[0].equals("societybots-redemption-v1")) throw new IOException("invalid redemption journal");
        try {
            String currency=parts[4];
            var amount=new BigDecimal(parts[5]);
            new WagePricing.ContractPrice(resident,currency,amount,WagePricing.SERVER_MONTH_TICKS);
            return new Attempt(UUID.fromString(parts[1]),resident,UUID.fromString(parts[2]),UUID.fromString(parts[3]),currency,amount);
        } catch(IllegalArgumentException invalid) { throw new IOException("invalid redemption terms",invalid); }
    }
    private static void write(MinecraftServer server,Attempt a) throws IOException {
        var file=path(server,a.resident());
        Files.createDirectories(file.getParent());
        var stage=Files.createTempFile(file.getParent(),"redemption-",".tmp");
        try {
            var row=String.join("\t","societybots-redemption-v1",a.contract().toString(),a.owner().toString(),
                    a.operation().toString(),a.currency(),a.amount().toPlainString());
            Files.writeString(stage,row+"\n");
            try(var channel=FileChannel.open(stage,StandardOpenOption.WRITE)) { channel.force(true); }
            Files.move(stage,file,StandardCopyOption.ATOMIC_MOVE);
        } finally { Files.deleteIfExists(stage); }
    }
}
