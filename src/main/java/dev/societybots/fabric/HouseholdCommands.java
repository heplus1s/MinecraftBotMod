package dev.societybots.fabric;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.math.BigDecimal;
import java.util.UUID;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

final class HouseholdCommands {
   private HouseholdCommands() {}

   static LiteralArgumentBuilder<ServerCommandSource> command() {
      // As with engineering, resolve the human at execution time for execute-as redirects.
      return CommandManager.literal("household")
            .then(CommandManager.literal("open").executes(c -> run(c.getSource(), "open", 0)))
            .then(CommandManager.literal("balance").executes(c -> run(c.getSource(), "balance", 0)))
            .then(CommandManager.literal("fund")
                  .then(CommandManager.argument("amount", IntegerArgumentType.integer(1, 1_000_000_000))
                        .executes(c -> run(c.getSource(), "fund", IntegerArgumentType.getInteger(c, "amount")))));
   }

   private static int run(ServerCommandSource source, String action, int amount) {
      if (!(source.getEntity() instanceof ServerPlayerEntity player) || !LiveHiring.human(player)) {
         return reply(source, "家庭账户命令需要在线、存活的真人玩家（live human order required）。", false);
      }
      var owner = source.getServer().getPlayerManager().getPlayer(player.getUuid());
      try {
         if (action.equals("balance")) {
            String family = StaffNetwork.balance(owner, StaffNetwork.bankType());
            BigDecimal personal = VillageSettlements.titleSavings(source.getServer(), owner.getUuid());
            return reply(source, "银行家庭账户（央行券）：" + (family.isEmpty() ? "不可用（账户未开立或银行未就绪）" : family)
                  + "；个人账户（央行券）：" + (personal == null ? "不可用" : personal.toPlainString()) + "。", !family.isEmpty());
         }
         Object result = action.equals("open") ? StaffNetwork.openFamilyResult(owner)
               : StaffNetwork.fundFamilyResult(owner, UUID.randomUUID(), amount);
         boolean success = successful(result);
         String message = success ? (action.equals("open") ? "银行家庭账户已开立；没有扣款。" : "央行券已从个人账户划入家庭银行账户。")
               : (action.equals("open") ? "家庭账户未能开立：" : "家庭账户划款未确认成功：") + reason(result) + "。";
         if (!success && action.equals("fund")) message += "请核对余额，不要重发同一笔。";
         return reply(source, message, success);
      } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
         Throwable cause = unavailable.getCause() == null ? unavailable : unavailable.getCause();
         String reason = cause instanceof IllegalStateException ? cause.getMessage() : "银行接口调用失败（" + cause.getClass().getSimpleName() + "）";
         return reply(source, (action.equals("fund") ? "划款结果未确认：" : "家庭账户操作失败：") + reason
               + (action.equals("fund") ? "；请核对余额，不要重发同一笔。" : "。"), false);
      }
   }

   static boolean successful(Object result) throws ReflectiveOperationException {
      return result != null && Boolean.TRUE.equals(result.getClass().getMethod("success").invoke(result));
   }

   static String reason(Object result) throws ReflectiveOperationException {
      if (result == null) return "银行未返回结果";
      Object code = result.getClass().getMethod("code").invoke(result);
      return code == null || code.toString().isBlank() ? "银行未提供原因" : "银行返回 " + code;
   }

   private static int reply(ServerCommandSource source, String message, boolean success) {
      source.sendFeedback(() -> Text.literal(message), false);
      return success ? 1 : 0;
   }
}
