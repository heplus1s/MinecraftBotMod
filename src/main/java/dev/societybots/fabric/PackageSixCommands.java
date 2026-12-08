package dev.societybots.fabric;
import static net.minecraft.server.command.CommandManager.*;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import net.minecraft.command.argument.BlockPosArgumentType;
import net.minecraft.command.argument.EntityArgumentType;
import net.minecraft.text.Text;
import java.util.UUID;
final class PackageSixCommands {
 static void install() {
  BlueprintProjects.installHosting();
  net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback.EVENT.register((dispatcher,registry,environment)->register(dispatcher));
 }
 static void register(com.mojang.brigadier.CommandDispatcher<net.minecraft.server.command.ServerCommandSource> dispatcher) {
   var homes=literal("oldhome")
    .then(literal("primary").then(argument("template",StringArgumentType.string())
     .then(argument("origin",BlockPosArgumentType.blockPos()).executes(c->{
      boolean ok=VillageSettlements.registerCompletedHome(c.getSource().getPlayerOrThrow(),StringArgumentType.getString(c,"template"),BlockPosArgumentType.getLoadedBlockPos(c,"origin"));
      c.getSource().sendFeedback(()->Text.literal(ok?"已登记完工主宅。":"主宅须为已完工、归你所有的住宅蓝图，且没有未完工住宅。"),false); return ok?1:0;
     }))))
    .then(literal("evaluate").executes(c->{
      int count=OldHomeSales.evaluate(c.getSource().getPlayerOrThrow());
      c.getSource().sendFeedback(()->Text.literal("旧房评估完成，已挂牌 "+count+" 处。"),false); return count;
     }).then(argument("template",StringArgumentType.string())
      .then(argument("origin",BlockPosArgumentType.blockPos()).executes(c->{
       String result=OldHomeSales.evaluate(c.getSource().getPlayerOrThrow(),StringArgumentType.getString(c,"template"),BlockPosArgumentType.getLoadedBlockPos(c,"origin"));
       c.getSource().sendFeedback(()->Text.literal("旧房评估："+result),false); return result.endsWith("LISTED")?1:0;
      }))))
    .then(literal("status").executes(c->{ var player=c.getSource().getPlayerOrThrow(); var state=OldHomeSales.get(player.getServerWorld()); for(var o:state.offers.values()) if(o.owner().equals(player.getUuid())) c.getSource().sendFeedback(()->Text.literal(o.id()+" "+o.status()+state.settlementStatus(o.id())+" probability=0.25"),false); return 1; }))
    .then(literal("offer").then(argument("id",StringArgumentType.word()).executes(c->{ var player=c.getSource().getPlayerOrThrow(); String result=OldHomeSales.list(player,UUID.fromString(StringArgumentType.getString(c,"id"))); c.getSource().sendFeedback(()->Text.literal(result),false); return 1; })))
    .then(literal("accept").then(argument("id",StringArgumentType.word()).executes(c->{ String result=OldHomeSales.accept(c.getSource().getPlayerOrThrow(),UUID.fromString(StringArgumentType.getString(c,"id"))); c.getSource().sendFeedback(()->Text.literal(result),false); return 1; })));
   var project=literal("project")
    .then(literal("cancel").then(argument("id",StringArgumentType.word()).executes(c->BlueprintProjects.cancel(c.getSource().getPlayerOrThrow(),StringArgumentType.getString(c,"id"))?1:0)))
    .then(literal("catalog").executes(c->{ for(var t:BlueprintCatalog.load().values()) c.getSource().sendFeedback(()->Text.literal(t.id()+" "+t.label()),false); return 1; }))
    .then(literal("start").then(argument("foreman",EntityArgumentType.player())
     .then(argument("template",StringArgumentType.string())
     .then(argument("origin",BlockPosArgumentType.blockPos())
     .then(argument("warehouse",BlockPosArgumentType.blockPos())
     .then(argument("staging",BlockPosArgumentType.blockPos())
     .then(argument("amount",LongArgumentType.longArg(1))
     .then(argument("currency",StringArgumentType.word()).executes(c->{
      var owner=c.getSource().getPlayerOrThrow(); var foreman=EntityArgumentType.getPlayer(c,"foreman");
      try { var contract=BlueprintProjects.hostingContract(owner,foreman); BlueprintProjects.direct(owner,foreman,contract,StringArgumentType.getString(c,"template"),BlockPosArgumentType.getLoadedBlockPos(c,"origin"),BlockPosArgumentType.getLoadedBlockPos(c,"warehouse"),BlockPosArgumentType.getLoadedBlockPos(c,"staging"),java.math.BigInteger.valueOf(LongArgumentType.getLong(c,"amount")),StringArgumentType.getString(c,"currency")); return 1; }
      catch(IllegalArgumentException refused) { c.getSource().sendError(Text.literal("未开工："+refused.getMessage())); return 0; }
     })))))))));
   var managed=literal("managed")
    .then(literal("status").executes(c->{
     for(var row:ManagedEmployees.lightStatus(c.getSource().getPlayerOrThrow())) c.getSource().sendFeedback(()->Text.literal(row),false);
     return 1;
    }))
    .then(literal("on").then(argument("unit",EntityArgumentType.entity())
     .then(argument("site",StringArgumentType.string()).executes(c->managed(c,false,true)))))
    .then(literal("off").then(argument("unit",EntityArgumentType.entity()).executes(c->managed(c,false,false))))
    .then(literal("leader")
     .then(literal("on").then(argument("unit",EntityArgumentType.player())
      .then(argument("site",StringArgumentType.string()).executes(c->managed(c,true,true)))))
     .then(literal("off").then(argument("unit",EntityArgumentType.player()).executes(c->managed(c,true,false)))));
   var why = literal("autonomy-why").requires(ResidentActors::canConfigure)
    .then(argument("bot", StringArgumentType.string()).executes(c -> autonomyWhy(c.getSource(), StringArgumentType.getString(c, "bot"))));
   dispatcher.register(literal("botmod").then(homes).then(project).then(managed).then(why));
 }
 static int autonomyWhy(net.minecraft.server.command.ServerCommandSource source, String name) {
  var bot = source.getServer().getPlayerManager().getPlayer(name);
  if (bot == null || !SocietyBotsMod.isRegisteredOrdinary(bot)) {
   source.sendError(Text.literal("找不到在线正式 Bot：" + name)); return 0;
  }
  String decision = bot.getName().getString() + " " + IndependentAutonomy.diagnostic(bot);
  String movement = HiredStandby.diagnostic(bot) + " " + WorkObservation.movementInfo(bot);
  source.sendFeedback(() -> Text.literal(decision), false);
  source.sendFeedback(() -> Text.literal(movement), false);
  return 1;
 }
 private static int managed(com.mojang.brigadier.context.CommandContext<net.minecraft.server.command.ServerCommandSource> c,boolean leader,boolean on) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
  var owner=c.getSource().getPlayerOrThrow(); var id=EntityArgumentType.getEntity(c,"unit").getUuid();
  boolean ok=(leader || dev.societybots.militia.LightEmployeeControl.managedUnit(owner,id)!=null)
   && ManagedEmployees.configure(owner,id,on,on?StringArgumentType.getString(c,"site"):"");
  if(ok) c.getSource().sendFeedback(()->Text.literal(on?"托管已开启。":"托管已关闭。"),false);
  else c.getSource().sendError(Text.literal("未更改：请确认直属单位、现任管家或军官及已登记工位。"));
  return ok?1:0;
 }
}
