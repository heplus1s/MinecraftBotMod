package dev.societybots.fabric;

import dev.societybots.core.Employment;
import dev.societybots.core.Payroll;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;

final class HouseholdCash implements Payroll.Bank {
    private record API(Method deposit,Method balance,Method post,Method receipt) {}
    private static final String ADDON="societybots", PURPOSE="household";
    private final MinecraftServer server;
    private final UUID owner;
    private final API api;
    private HouseholdCash(MinecraftServer server,UUID owner,API api) { this.server=server; this.owner=owner; this.api=api; }
    static HouseholdCash connect(MinecraftServer server,UUID owner) {
        var api=bind();
        return api==null?null:new HouseholdCash(server,owner,api);
    }
    static boolean deposit(ServerPlayerEntity owner) {
        var api=bind();
        try {
            return api!=null && Boolean.TRUE.equals(api.deposit().invoke(null,owner,ADDON,PURPOSE,owner.getUuid()));
        } catch(ReflectiveOperationException | RuntimeException | LinkageError unavailable) { return false; }
    }
    static int balance(ServerPlayerEntity owner) {
        var api=bind();
        try {
            return api==null?-1:(Integer)api.balance().invoke(null,owner,ADDON,PURPOSE,owner.getUuid());
        } catch(ReflectiveOperationException | RuntimeException | LinkageError unavailable) { return -1; }
    }
    @Override public boolean retriesIdenticalPost() { return true; }
    @Override public Employment.Receipt post(Employment.Wage wage,String currency) { return call(api.post(),wage,currency); }
    @Override public Employment.Receipt receipt(Employment.Wage wage,String currency) { return call(api.receipt(),wage,currency); }
    private Employment.Receipt call(Method method,Employment.Wage wage,String currency) {
        if(!server.isOnThread() || !owner.equals(wage.employer())) return Employment.Receipt.SERVER_UNAVAILABLE;
        var id=UUID.nameUUIDFromBytes(("societybots:payroll:paper:"+wage.reference()).getBytes(StandardCharsets.UTF_8));
        try {
            var result=method.invoke(null,server,ADDON,owner,PURPOSE,owner,id,wage.bot(),currency,wage.amount());
            return result instanceof Enum<?> status?switch(status.name()) {
                case "PAID" -> Employment.Receipt.PAID;
                case "INSUFFICIENT" -> Employment.Receipt.INSUFFICIENT;
                case "NOT_FOUND" -> Employment.Receipt.NOT_FOUND;
                case "UNAVAILABLE" -> Employment.Receipt.SERVER_UNAVAILABLE;
                default -> Employment.Receipt.UNKNOWN;
            }:Employment.Receipt.UNKNOWN;
        } catch(ReflectiveOperationException | RuntimeException | LinkageError error) { return Employment.Receipt.SERVER_UNAVAILABLE; }
    }
    private static API bind() {
        if(!FabricLoader.getInstance().isModLoaded("bankmod")) return null;
        try {
            var api=Class.forName("dev.jdguo.bank.instruments.ModuleCash");
            Class<?>[] transfer={MinecraftServer.class,String.class,UUID.class,String.class,UUID.class,UUID.class,
                    UUID.class,String.class,BigDecimal.class};
            Class<?>[] read={ServerPlayerEntity.class,String.class,String.class,UUID.class};
            return new API(api.getMethod("deposit",read),api.getMethod("balance",read),api.getMethod("post",transfer),
                    api.getMethod("receipt",transfer));
        } catch(ReflectiveOperationException | RuntimeException | LinkageError unavailable) { return null; }
    }
}
