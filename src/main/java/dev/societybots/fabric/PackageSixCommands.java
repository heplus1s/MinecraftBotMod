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
  net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback.EVENT.register((dispatcher,registry,environment)-> {
   var homes=literal("oldhome")
    .then(literal("status").executes(c->{ var player=c.getSource().getPlayerOrThrow(); for(var o:OldHomeSales.get(player.getServerWorld()).offers.values()) if(o.owner().equals(player.getUuid())) c.getSource().sendFeedback(()->Text.literal(o.id()+" "+o.status()+" probability=0.25"),false); return 1; }))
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
      var contract=ConstructionWork.foremanContract(owner,foreman);
      if(contract==null) { c.getSource().sendError(Text.literal("无有效工头合同")); return 0; }
      try { BlueprintProjects.direct(owner,foreman,contract,StringArgumentType.getString(c,"template"),BlockPosArgumentType.getLoadedBlockPos(c,"origin"),BlockPosArgumentType.getLoadedBlockPos(c,"warehouse"),BlockPosArgumentType.getLoadedBlockPos(c,"staging"),java.math.BigInteger.valueOf(LongArgumentType.getLong(c,"amount")),StringArgumentType.getString(c,"currency")); return 1; }
      catch(IllegalArgumentException refused) { c.getSource().sendError(Text.literal("未开工："+refused.getMessage())); return 0; }
     })))))))));
   dispatcher.register(literal("botmod").then(homes).then(project));
  });
 }
}
