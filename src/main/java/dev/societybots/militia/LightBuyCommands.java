package dev.societybots.militia;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.societybots.fabric.OfferNames;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.text.Text;

/** Vanilla-client paid purchase entrance; settlement is shared with workers_action_v3. */
final class LightBuyCommands {
    private static final Map<MinecraftServer, LightBuyoutOffers> OFFERS = new WeakHashMap<>();
    private LightBuyCommands() {}

    static LiteralArgumentBuilder<ServerCommandSource> command() {
        return CommandManager.literal("buy")
            .then(CommandManager.argument("name", StringArgumentType.greedyString())
                .executes(ctx -> preview(ctx.getSource(), StringArgumentType.getString(ctx, "name"))))
            .then(CommandManager.literal("confirm")
                .then(CommandManager.argument("code", StringArgumentType.word())
                    .executes(ctx -> confirm(ctx.getSource(), StringArgumentType.getString(ctx, "code")))));
    }

    private static int preview(ServerCommandSource source, String name) {
        var buyer = source.getPlayer();
        if (!LightUnitEconomy.human(buyer)) return say(source, "请由在线真人买方执行，家庭账户实际付款后才能取得归属。");
        var offers = OFFERS.computeIfAbsent(buyer.getServer(), server -> new LightBuyoutOffers());
        offers.clear(buyer.getUuid());
        var nearby = buyer.getServerWorld().getEntitiesByClass(LightUnitEntity.class, buyer.getBoundingBox().expand(24),
            unit -> unit.isAlive() && unit.squaredDistanceTo(buyer) <= 576);
        var match = OfferNames.find(nearby, LightUnitEntity::displayName, name);
        if (match.ambiguous()) return say(source, OfferNames.AMBIGUOUS);
        var unit = match.value();
        if (unit == null) return say(source, "24 格内找不到该轻量单位，请靠近后使用完整人名。");
        for (int op : new int[]{10, 13, 14}) {
            String terms = LightUnitEconomy.terms(buyer, unit, op);
            if (terms == null) continue;
            var offer = offers.preview(buyer.getUuid(), LightUnitEconomy.unit(buyer.getServer(), unit.unitId()), op, terms,
                buyer.getServer().getOverworld().getTime());
            if (offer == null) break;
            return say(source, unit.displayName() + "：" + terms + " 本次仅预览；确认码有效 60 秒（1200 游戏刻）。确认请输入 /botmod-light buy confirm " + offer.code());
        }
        return say(source, "当前无法买断：单位未挂牌、状态或买方资格不符，或银行接口不可用；未扣款、未转移归属。");
    }

    private static int confirm(ServerCommandSource source, String code) {
        var buyer = source.getPlayer();
        if (!LightUnitEconomy.human(buyer)) return say(source, "请由在线真人买方确认；未扣款、未转移归属。");
        var offers = OFFERS.computeIfAbsent(buyer.getServer(), server -> new LightBuyoutOffers());
        var offer = offers.get(buyer.getUuid());
        var entity = offer == null ? null : buyer.getServerWorld().getEntity(offer.unit().id());
        var unit = entity instanceof LightUnitEntity light ? light : null;
        var current = unit == null ? null : LightUnitEconomy.unit(buyer.getServer(), unit.unitId());
        String terms = unit == null || offer == null ? null : LightUnitEconomy.terms(buyer, unit, offer.op());
        String result = offers.confirm(buyer.getUuid(), code, current, terms, buyer.getServer().getOverworld().getTime(),
            bound -> LightUnitEconomy.commit(buyer, unit, bound.op(), bound.exact()));
        return say(source, result);
    }

    private static int say(ServerCommandSource source, String message) {
        source.sendFeedback(() -> Text.literal(message), false);
        return 1;
    }
}
