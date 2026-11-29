package dev.societybots.fabric;

import dev.societybots.core.ArcadePreference;
import dev.societybots.core.ResidentTraits;
import java.util.OptionalLong;
import java.util.UUID;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;

/** Intent only. The game provider owns pricing, rules, the wallet, and the save. */
public final class ResidentArcade {
    private ResidentArcade() {}
    static long settledRounds(MinecraftServer server,UUID actor) {
        return verifiedSettledRounds(server,actor).orElse(0L);
    }
    /** No result means no supported or authoritative round count; never infer one from visits. */
    public static OptionalLong verifiedSettledRounds(MinecraftServer server,UUID actor) {
        if (server==null || actor==null || !server.isOnThread()
                || !FabricLoader.getInstance().isModLoaded("arcadehall")) return OptionalLong.empty();
        try {
            var api=Class.forName("dev.jdguo.arcade.ArcadeMod");
            var read=api.getMethod("botArcadeSettledRounds",MinecraftServer.class,UUID.class);
            if (read.getReturnType()!=long.class) return OptionalLong.empty();
            Object result=read.invoke(null,server,actor);
            return result instanceof Long count && count>=0?OptionalLong.of(count):OptionalLong.empty();
        } catch(ReflectiveOperationException | RuntimeException | LinkageError unavailable) { return OptionalLong.empty(); }
    }
    static void atTable(ServerPlayerEntity bot, WorldCounters.ArcadeStop stop,long now) {
        if("0".equals(System.getenv("SOCIETYBOTS_ARCADE_PLAY")) || !WorldCounters.atArcadeTable(bot,stop)) return;
        try {
            var api=Class.forName("dev.jdguo.arcade.ArcadeMod");
            var quote=api.getMethod("botArcadeQuote",ServerPlayerEntity.class,UUID.class);
            var play=api.getMethod("botArcadeRound",ServerPlayerEntity.class,UUID.class,long.class);
            if(!(quote.invoke(null,bot,stop.marker()) instanceof long[] wallet) || wallet.length!=2
                    || wallet[0]<0 || wallet[1]<0 || wallet[1]>Integer.MAX_VALUE) return;
            if(!ArcadePreference.consider(ResidentTraits.forId(bot.getUuid()),
                    new ArcadePreference.Conditions(true,true,true,true,false,(int)wallet[1],4,1,1,now,0),
                    bot.getRandom().nextInt(100),settledRounds(bot.getServer(),bot.getUuid()))) return;
            play.invoke(null,bot,stop.marker(),wallet[0]); // One attempt; never retry a possible commit.
        } catch(ReflectiveOperationException | RuntimeException | LinkageError unavailable) { /* incompatible provider: visit only */ }
    }
}
