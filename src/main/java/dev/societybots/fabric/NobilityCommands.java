package dev.societybots.fabric;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import dev.societybots.core.DiplomacyLedger;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Function;
import net.minecraft.command.argument.BlockPosArgumentType;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.text.ClickEvent.Action;

final class NobilityCommands {
   private static final int PAGE = 12;

   private NobilityCommands() {
   }

   static LiteralArgumentBuilder<ServerCommandSource> command() {
      String var0 = "/botmod title";
      return CommandManager.literal("title")
         .executes(var0x -> info(var0x.getSource()))
         .then(CommandManager.literal("info").executes(var0x -> info(var0x.getSource())))
         .then(CommandManager.literal("residence")
            .then(CommandManager.literal("verify")
               .executes(context -> verifyResidence(context, false))
               .then(CommandManager.argument("focus", BlockPosArgumentType.blockPos())
                  .executes(context -> verifyResidence(context, true)))))
         .then(
            CommandManager.literal("list")
               .executes(var0x -> list(var0x.getSource(), 1, false))
               .then(
                  CommandManager.argument("page", IntegerArgumentType.integer(1, 1000))
                     .executes(var0x -> list(var0x.getSource(), IntegerArgumentType.getInteger(var0x, "page"), false))
               )
         )
         .then(
            CommandManager.literal("inbox")
               .executes(var0x -> list(var0x.getSource(), 1, true))
               .then(
                  CommandManager.argument("page", IntegerArgumentType.integer(1, 1000))
                     .executes(var0x -> list(var0x.getSource(), IntegerArgumentType.getInteger(var0x, "page"), true))
               )
         )
         .then(person("apply", 1))
         .then(person("grant", 2))
         .then(self("crown", 3))
         .then(proposal("approve", 4).requires(var0x -> var0x.hasPermissionLevel(2)))
         .then(person("transfer", 5))
         .then(person("swap", 6))
         .then(proposal("accept", 7))
         .then(proposal("reject", 8))
         .then(person("appoint", 9))
         .then(
            self("dismiss", 10)
               .then(
                  CommandManager.argument("target", StringArgumentType.word())
                     .executes(var0x -> person(var0x.getSource(), 10, StringArgumentType.getString(var0x, "target")))
               )
         )
         .then(proposal("forward", 11))
         .then(person("peace", 12))
         .then(
            CommandManager.literal("pact")
               .then(CommandManager.literal("inbox").executes(context -> pactInbox(context.getSource())))
               .then(
                  CommandManager.argument("action", StringArgumentType.word())
                     .then(
                        CommandManager.argument("target", StringArgumentType.word())
                           .executes(context -> pact(
                              context.getSource(),
                              StringArgumentType.getString(context, "action"),
                              StringArgumentType.getString(context, "target")
                           ))
                     )
               )
         )
         .then(
            CommandManager.literal("audience")
               .then(
                  CommandManager.argument("ruler", StringArgumentType.word())
                     .then(
                        CommandManager.argument("action", StringArgumentType.word())
                           .then(
                              CommandManager.argument("subject", StringArgumentType.word())
                                 .executes(
                                    var0x -> audience(
                                       var0x.getSource(),
                                       StringArgumentType.getString(var0x, "ruler"),
                                       StringArgumentType.getString(var0x, "action"),
                                       StringArgumentType.getString(var0x, "subject")
                                    )
                                 )
                           )
                     )
               )
         )
         .then(CommandManager.literal("help").executes(var1 -> {
            if (human(var1.getSource()) == null) {
               return 0;
            }
            feedback(var1.getSource(), Text.literal(var0 + " info/list/inbox 查看；apply/grant/transfer/swap/appoint/peace 后加玩家名或 UUID。"));
            feedback(var1.getSource(), Text.literal(var0 + " residence verify [x y z] 核验本人领地内有屋顶的床，默认从脚下查找。"));
            feedback(var1.getSource(), Text.literal(var0 + " crown/dismiss 操作本人；accept/reject/forward/approve 后加提案 UUID。"));
            pactHelp(var1.getSource());
            return 1;
         }));
   }

   private static int verifyResidence(CommandContext<ServerCommandSource> context, boolean hasFocus) {
      var source = context.getSource();
      var player = human(source);
      if (player == null) return 0;
      var focus = hasFocus ? BlockPosArgumentType.getBlockPos(context, "focus") : player.getBlockPos();
      var result = VillageSettlements.verifyResidence(player, focus);
      feedback(source, Text.literal(result.message()));
      return result.success() ? 1 : 0;
   }

   private static void pactHelp(ServerCommandSource source) {
      feedback(source, Text.literal("/botmod title pact <ally|break|war|truce|invite|pledge|leave|accept|reject> <目标>。"));
      feedback(source, Text.literal("/botmod title pact inbox 查看外交提案。accept/reject 只填提案 UUID，其他动作填在线玩家名或玩家 UUID。"));
   }

   private static int pactInbox(ServerCommandSource source) {
      ServerPlayerEntity player = human(source);
      if (player == null) return 0;
      List<LiveDiplomacy.Inbox> proposals;
      try {
         proposals = LiveDiplomacy.inbox(player);
      } catch (IOException | RuntimeException unavailable) {
         feedback(source, Text.literal("外交账本不可用，无法查看提案。"));
         return 0;
      }
      if (proposals.isEmpty()) {
         feedback(source, Text.literal("暂无待处理的外交提案。"));
      }
      for (var proposal : proposals) {
         feedback(source, pactProposal(proposal));
      }
      return 1;
   }

   static Text pactProposal(LiveDiplomacy.Inbox proposal) {
      return Text.literal(proposal.name() + " · " + proposal.description() + "  " + proposal.id())
         .append(suggest("同意", "pact accept", proposal.id()))
         .append(suggest("拒绝", "pact reject", proposal.id()));
   }

   static DiplomacyLedger.Action pactAction(String word) {
      return switch (word.toLowerCase(Locale.ROOT)) {
         case "ally" -> DiplomacyLedger.Action.ALLY;
         case "break" -> DiplomacyLedger.Action.BREAK;
         case "war" -> DiplomacyLedger.Action.WAR;
         case "truce" -> DiplomacyLedger.Action.TRUCE;
         case "invite" -> DiplomacyLedger.Action.INVITE;
         case "pledge" -> DiplomacyLedger.Action.PLEDGE;
         case "leave" -> DiplomacyLedger.Action.LEAVE;
         case "accept" -> DiplomacyLedger.Action.ACCEPT;
         case "reject" -> DiplomacyLedger.Action.REJECT;
         default -> null;
      };
   }

   private static int pact(ServerCommandSource source, String actionWord, String targetWord) {
      ServerPlayerEntity player = human(source);
      if (player == null) {
         return 0;
      }
      DiplomacyLedger.Action action = pactAction(actionWord);
      if (action == null) {
         pactHelp(source);
         return 0;
      }
      UUID target = pactTarget(source, action, targetWord, name -> {
         ServerPlayerEntity online = player.getServer().getPlayerManager().getPlayer(name);
         return online == null ? null : online.getUuid();
      });
      if (target == null) return 0;
      feedback(source, Text.literal(LiveDiplomacy.action(player, action.ordinal() + 1, target)));
      return 1;
   }

   static UUID pactTarget(ServerCommandSource source, DiplomacyLedger.Action action, String targetWord,
                          Function<String, UUID> onlinePlayerId) {
      UUID target = parseUuid(targetWord);
      if (target != null) return target;
      if (action == DiplomacyLedger.Action.ACCEPT || action == DiplomacyLedger.Action.REJECT) {
         feedback(source, Text.literal("无效的提案 UUID，请用 /botmod title pact inbox 查看。"));
         return null;
      }
      target = onlinePlayerId.apply(targetWord);
      if (target == null) {
         feedback(source, Text.literal("找不到在线玩家，请用在线玩家名或 UUID。"));
      }
      return target;
   }

   private static LiteralArgumentBuilder<ServerCommandSource> self(String var0, int var1) {
      return CommandManager.literal(var0).executes(var1x -> {
         ServerCommandSource var2 = var1x.getSource();
         ServerPlayerEntity var3 = human(var2);
         if (var3 == null) {
            return 0;
         }
         return act(var2, var1, var3.getUuid());
      });
   }

   private static LiteralArgumentBuilder<ServerCommandSource> person(String var0, int var1) {
      return CommandManager.literal(var0)
         .then(
            CommandManager.argument("target", StringArgumentType.word())
               .executes(var1x -> person(var1x.getSource(), var1, StringArgumentType.getString(var1x, "target")))
         );
   }

   private static LiteralArgumentBuilder<ServerCommandSource> proposal(String var0, int var1) {
      return CommandManager.literal(var0).then(CommandManager.argument("proposal", StringArgumentType.word()).executes(var1x -> {
         ServerCommandSource var2 = var1x.getSource();
         if (human(var2) == null) {
            return 0;
         }
         UUID var3 = parseUuid(StringArgumentType.getString(var1x, "proposal"));
         if (var3 == null) {
            feedback(var2, Text.literal("请输入提案的 UUID，可用 /botmod title inbox 查看。"));
            return 0;
         } else {
            return act(var2, var1, var3);
         }
      }));
   }

   private static UUID parseUuid(String var0) {
      try {
         UUID var1 = UUID.fromString(var0);
         return var1.toString().equalsIgnoreCase(var0) ? var1 : null;
      } catch (IllegalArgumentException var2) {
         return null;
      }
   }

   private static UUID resolve(ServerPlayerEntity var0, String var1) {
      UUID var2 = parseUuid(var1);
      if (var2 != null) {
         return var2;
      } else if (var0.getGameProfile().getName().equalsIgnoreCase(var1)) {
         return var0.getUuid();
      } else {
         List var3 = LiveNobility.view(var0).subjects().stream().filter(var1x -> var1x.name().equalsIgnoreCase(var1)).toList();
         return var3.size() == 1 ? ((LiveNobility.Subject)var3.get(0)).id() : null;
      }
   }

   private static int audience(ServerCommandSource var0, String var1, String var2, String var3) {
      ServerPlayerEntity var4 = human(var0);
      if (var4 == null) {
         return 0;
      }
      byte var10000;
      label40: {
         String var6;
         switch ((var6 = var2.toLowerCase(Locale.ROOT)).hashCode()) {
            case -793145663:
               if (var6.equals("appoint")) {
                  var10000 = 9;
                  break label40;
               }
               break;
            case 3543443:
               if (var6.equals("swap")) {
                  var10000 = 6;
                  break label40;
               }
               break;
            case 98615580:
               if (var6.equals("grant")) {
                  var10000 = 2;
                  break label40;
               }
               break;
            case 1280882667:
               if (var6.equals("transfer")) {
                  var10000 = 5;
                  break label40;
               }
               break;
            case 1671672458:
               if (var6.equals("dismiss")) {
                  var10000 = 10;
                  break label40;
               }
         }

         var10000 = 0;
      }

      byte var5 = var10000;
      if (var5 == 0) {
         feedback(var0, Text.literal("朝见动作：grant / transfer / swap / appoint / dismiss。"));
         return 0;
      } else {
         UUID var7 = resolve(var4, var1);
         UUID var8 = resolve(var4, var3);
         if (var7 != null && var8 != null) {
            feedback(var0, Text.literal(LiveNobility.audience(var4, var7, var8, var5)));
            return 1;
         } else {
            feedback(var0, Text.literal("无法唯一确定主体，请用名字或 UUID。"));
            return 0;
         }
      }
   }

   private static int person(ServerCommandSource var0, int var1, String var2) {
      ServerPlayerEntity var4 = human(var0);
      if (var4 == null) {
         return 0;
      }
      UUID var3 = parseUuid(var2);
      if (var3 == null) {
         List var5 = LiveNobility.view(var4).subjects().stream().filter(var1x -> var1x.name().equalsIgnoreCase(var2)).toList();
         if (var5.size() != 1) {
            feedback(var0, Text.literal(var5.isEmpty() ? "找不到该主体，用 /botmod title list 查找。" : "主体同名，请从列表复制 UUID。"));
            return 0;
         }

         var3 = ((LiveNobility.Subject)var5.get(0)).id();
      }

      return act(var0, var1, var3);
   }

   private static int info(ServerCommandSource var0) {
      ServerPlayerEntity player = human(var0);
      if (player == null) {
         return 0;
      }
      LiveNobility.View var1 = LiveNobility.view(player);
      String var2 = var1.primeMinisterName().isBlank() ? "" : "  ·  首相：" + var1.primeMinisterName();
      feedback(var0, Text.literal(badge(var1.selfTitle()) + var2));
      if (!var1.criteriaHint().isBlank()) {
         feedback(var0, Text.literal(var1.criteriaHint()));
      }

      feedback(var0, Text.literal("主体与提案：/botmod title list、/botmod title inbox。可用 /botmod title audience <国王> <动作> <对象> 提议，不代国王决定。"));
      return 1;
   }

   private static int list(ServerCommandSource var0, int var1, boolean var2) {
      ServerPlayerEntity player = human(var0);
      if (player == null) {
         return 0;
      }
      LiveNobility.View var3 = LiveNobility.view(player);
      int var4 = var2 ? var3.applications().size() : var3.subjects().size();
      int var5 = Math.max(1, (var4 + 12 - 1) / 12);
      if (var1 > var5) {
         feedback(var0, Text.literal("没有这一页，共 " + var5 + " 页。"));
         return 0;
      } else {
         feedback(var0, Text.literal((var2 ? "爵位提案" : "爵位主体") + "  " + var1 + "/" + var5));
         if (var4 == 0) {
            feedback(var0, Text.literal("暂无记录。"));
            return 1;
         } else {
            for (int var6 = (var1 - 1) * 12; var6 < Math.min(var1 * 12, var4); var6++) {
               if (var2) {
                  LiveNobility.Application var7 = var3.applications().get(var6);
                  MutableText var8 = Text.literal(var7.from() + " · " + var7.description() + "  " + var7.id());
                  appendAction(var8, var7.id(), var7.actions(), 4, "批准", "approve");
                  appendAction(var8, var7.id(), var7.actions(), 7, "同意", "accept");
                  appendAction(var8, var7.id(), var7.actions(), 8, "拒绝", "reject");
                  appendAction(var8, var7.id(), var7.actions(), 11, "转呈", "forward");
                  feedback(var0, var8);
               } else {
                  LiveNobility.Subject var10 = var3.subjects().get(var6);
                  String var11 = var10.primeMinister().isBlank() ? "" : "  ·  首相：" + var10.primeMinister();
                  MutableText var9 = Text.literal(badge(var10.title()) + var10.name() + var11 + "  " + var10.id());
                  appendAction(var9, var10.id(), var10.actions(), 1, "申请领主", "apply");
                  appendAction(var9, var10.id(), var10.actions(), 2, "授予领主", "grant");
                  feedback(var0, var9);
               }
            }

            return 1;
         }
      }
   }

   private static void appendAction(MutableText var0, UUID var1, int var2, int var3, String var4, String var5) {
      if ((var2 & 1 << var3 - 1) != 0) {
         var0.append(suggest(var4, var5, var1));
      }
   }

   private static Text suggest(String label, String command, UUID id) {
      return Text.literal("  [" + label + "]")
         .styled(style -> style.withClickEvent(new ClickEvent(Action.SUGGEST_COMMAND, "/botmod title " + command + " " + id)));
   }

   private static int act(ServerCommandSource var0, int var1, UUID var2) {
      ServerPlayerEntity var3 = human(var0);
      if (var3 == null) {
         return 0;
      }
      feedback(var0, Text.literal(LiveNobility.action(var3, var1, var2)));
      StaffNetwork.refreshTitles(var3);
      return 1;
   }

   private static ServerPlayerEntity human(ServerCommandSource source) {
      if (source.getEntity() instanceof ServerPlayerEntity player && LiveHiring.human(player)) {
         return player;
      }
      feedback(source, Text.literal("爵位命令需要在线、存活的真人玩家（live human order required）。"));
      return null;
   }

   private static String badge(String var0) {
      return !var0.isBlank() && !var0.startsWith("[") ? "[" + var0 + "]" : var0;
   }

   private static void feedback(ServerCommandSource var0, Text var1) {
      var0.sendFeedback(() -> var1, false);
   }
}
