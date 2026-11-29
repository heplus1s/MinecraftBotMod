package dev.societybots.fabric;

import dev.societybots.core.Provisioning;
import java.lang.reflect.Method;
import java.math.BigInteger;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;

/** Optional Central Bank Mod savings API; no command, ledger-file edit or fallback payment. */
final class UpkeepBank implements Provisioning.Bank {
    private static final String API="dev.jdguo.bank.api.MarketSettlement";
    private static final String NOTE="note";
    private static final Set<String> DECLINED=Set.of("insufficient_funds","bad_account","bad_reference","unknown_currency","bad_amount");
    private final MinecraftServer server;
    UpkeepBank(MinecraftServer server) { this.server=server; }
    @Override public Provisioning.Receipt transfer(Provisioning.Posting p) {
        return call(true,p);
    }
    @Override public Provisioning.Receipt receipt(Provisioning.Posting p) {
        return call(false,p);
    }
    private Provisioning.Receipt call(boolean write,Provisioning.Posting p) {
        if(!server.isOnThread() || !FabricLoader.getInstance().isModLoaded("bankmod")) return Provisioning.Receipt.UNKNOWN;
        try {
            var type=Class.forName(API);
            Method method=write?type.getMethod("transfer",UUID.class,UUID.class,String.class,BigInteger.class,String.class)
                    :type.getMethod("marketReceipt",String.class);
            var result=write?method.invoke(null,p.from(),p.to(),NOTE,p.amount(),p.reference())
                    :method.invoke(null,p.reference());
            if(result==null) return Provisioning.Receipt.UNKNOWN;
            var response=result.getClass();
            if(Boolean.TRUE.equals(response.getMethod("success").invoke(result))) return Provisioning.Receipt.PAID;
            String code=String.valueOf(response.getMethod("code").invoke(result));
            return write && DECLINED.contains(code)?Provisioning.Receipt.DECLINED:Provisioning.Receipt.UNKNOWN;
        } catch(ReflectiveOperationException | RuntimeException | LinkageError ex) { return Provisioning.Receipt.UNKNOWN; }
    }
}
