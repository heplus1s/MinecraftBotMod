package dev.societybots.fabric;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.*;
import com.mojang.brigadier.context.CommandContext;
import dev.societybots.core.*;
import dev.societybots.core.ExcavationPlan.*;
import java.util.*;
import net.minecraft.command.argument.BlockPosArgumentType;
import net.minecraft.server.command.*;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.*;
import net.minecraft.text.Text;

final class EngineeringCommands {
 private EngineeringCommands() {}
 static LiteralArgumentBuilder<ServerCommandSource> command(){
  return CommandManager.literal("engineering")
   .then(CommandManager.literal("revise").then(CommandManager.argument("project",StringArgumentType.word()).then(CommandManager.argument("layout",StringArgumentType.greedyString()).executes(c->run(c,()->{
    var owner=human(c);BlueprintProjects.revise(owner,StringArgumentType.getString(c,"project"),BlueprintProjects.parse(StringArgumentType.getString(c,"layout"),BlueprintCatalog.load().keySet()));return "Project revision saved; completed work retained.";
   })))))
   .then(CommandManager.literal("cancel").then(CommandManager.argument("project",StringArgumentType.word()).executes(c->run(c,()->{
    var owner=human(c);String id=StringArgumentType.getString(c,"project");if(!RegionalWorks.cancel(owner,id)&&!BlueprintProjects.cancel(owner,id))throw new IllegalArgumentException("no unique owned project");return "Project cancelled; physical cargo retained.";
   }))))
   .then(region("excavate",false,false)).then(region("flatten",false,true)).then(region("clear",true,false))
   .then(CommandManager.literal("tribute").then(CommandManager.literal("activate").then(CommandManager.argument("cap",StringArgumentType.word()).executes(c->run(c,()->LordBusiness.approveTribute(human(c),new java.math.BigDecimal(StringArgumentType.getString(c,"cap"))))))))
   .then(CommandManager.literal("business").then(CommandManager.argument("lord",StringArgumentType.word()).executes(c->run(c,()->{
    var owner=human(c);var lord=player(c,StringArgumentType.getString(c,"lord"));if(!owner.hasPermissionLevel(2)&&!owner.getUuid().equals(lord.getUuid()))throw new IllegalArgumentException("own statistics or OP required");return LordBusiness.report(owner.getServer(),lord.getUuid());
   }))))
   .then(CommandManager.literal("fortify").then(CommandManager.argument("foreman",StringArgumentType.word()).then(pos("warehouse").then(pos("staging").then(pos("min").then(pos("max").then(CommandManager.argument("preference",StringArgumentType.greedyString()).executes(c->run(c,()->{
    var owner=human(c);var foreman=player(c,StringArgumentType.getString(c,"foreman"));
    var min=BlockPosArgumentType.getLoadedBlockPos(c,"min");var max=BlockPosArgumentType.getLoadedBlockPos(c,"max");
    var rect=new FortificationPlan.Rect(Math.min(min.getX(),max.getX()),Math.min(min.getZ(),max.getZ()),Math.max(min.getX(),max.getX()),Math.max(min.getZ(),max.getZ()));
    var wealth=VillageSettlements.titleSavings(owner.getServer(),owner.getUuid());if(wealth==null)throw new IllegalArgumentException("BankMod wealth unavailable");
    var draft=FortificationProjects.plan(owner.getServerWorld(),owner.getUuid(),List.of(rect),List.of(),wealth,LiveNobility.rank(owner.getServer(),owner.getUuid())==NobilityLedger.Rank.KING,FortificationPlan.preference(StringArgumentType.getString(c,"preference")),p->LandAuthority.mayDoExplicitWork(owner.getServerWorld(),owner.getUuid(),p));
    var id=BlueprintProjects.engineering(owner,foreman,BlockPosArgumentType.getLoadedBlockPos(c,"warehouse"),BlockPosArgumentType.getLoadedBlockPos(c,"staging"),draft.cells());
    return "Fortification project="+id+" tier=T"+draft.tier()+" ring="+draft.layout().nx()+"x"+draft.layout().nz()+" cells="+draft.cells().size()+" estimatedMaterialCost="+draft.cost();
   })))))))))
   .then(CommandManager.literal("blast")
    .executes(c->run(c,()->ControlledBlasts.status(human(c))))
    .then(CommandManager.literal("cancel").executes(c->run(c,()->ControlledBlasts.cancel(human(c)))))
    .then(CommandManager.literal("confirm").then(CommandManager.argument("code",StringArgumentType.word()).executes(c->run(c,()->ControlledBlasts.confirm(human(c),StringArgumentType.getString(c,"code"))))))
    .then(CommandManager.literal("quote").then(pos("min").then(pos("max").then(pos("lever").then(CommandManager.argument("points",StringArgumentType.greedyString()).executes(c->run(c,()->ControlledBlasts.quote(human(c),BlockPosArgumentType.getLoadedBlockPos(c,"min"),BlockPosArgumentType.getLoadedBlockPos(c,"max"),BlockPosArgumentType.getLoadedBlockPos(c,"lever"),StringArgumentType.getString(c,"points"))))))))));
 }
 private static RequiredArgumentBuilder<ServerCommandSource,net.minecraft.command.argument.PosArgument> pos(String name){return CommandManager.argument(name,BlockPosArgumentType.blockPos());}
 private static LiteralArgumentBuilder<ServerCommandSource> region(String name,boolean designated,boolean flatten){
  var end=pos("dump");
  if(designated)end.then(CommandManager.argument("whitelist",StringArgumentType.greedyString()).executes(c->start(c,true,false)));
  else end.executes(c->start(c,false,flatten));
  return CommandManager.literal(name).then(CommandManager.argument("workers",StringArgumentType.word()).then(pos("min").then(pos("max").then(pos("supply").then(end)))));
 }
 private static int start(CommandContext<ServerCommandSource> c,boolean clear,boolean flatten){return run(c,()->{
  var owner=human(c);var a=BlockPosArgumentType.getLoadedBlockPos(c,"min");var b=BlockPosArgumentType.getLoadedBlockPos(c,"max");
  int bottom=Math.min(a.getY(),b.getY())+(flatten?1:0),top=Math.max(a.getY(),b.getY());
  var bounds=new Bounds(new Point(Math.min(a.getX(),b.getX()),bottom,Math.min(a.getZ(),b.getZ())),new Point(Math.max(a.getX(),b.getX()),top,Math.max(a.getZ(),b.getZ())));
  var workers=new ArrayList<UUID>();for(String token:StringArgumentType.getString(c,"workers").split(",")){try{workers.add(UUID.fromString(token));}catch(IllegalArgumentException name){workers.add(player(c,token).getUuid());}}
  var whitelist=new HashSet<String>();if(clear)for(String id:StringArgumentType.getString(c,"whitelist").split(",")){
   var key=new net.minecraft.util.Identifier(id);if(!net.minecraft.registry.Registries.BLOCK.containsId(key))throw new IllegalArgumentException("unknown clear block: "+id);whitelist.add(key.toString());
  }
  if(clear&&whitelist.isEmpty())throw new IllegalArgumentException("clear requires block whitelist");
  var id=RegionalWorks.start(owner,workers,bounds,whitelist,BlockPosArgumentType.getLoadedBlockPos(c,"supply"),BlockPosArgumentType.getLoadedBlockPos(c,"dump"));return "Regional project="+id+" cells="+bounds.volume()+" top-down; fluid sealing survey precedes digging.";
 });}
 private static ServerPlayerEntity human(CommandContext<ServerCommandSource> c)throws Exception{var owner=c.getSource().getPlayerOrThrow();if(!LiveHiring.human(owner))throw new IllegalArgumentException("live human order required");return owner;}
 private static ServerPlayerEntity player(CommandContext<ServerCommandSource> c,String name){var p=c.getSource().getServer().getPlayerManager().getPlayer(name);if(p==null)throw new IllegalArgumentException("player/Bot offline: "+name);return p;}
 @FunctionalInterface private interface Action{String run()throws Exception;}
 private static int run(CommandContext<ServerCommandSource> c,Action action){try{String result=action.run();c.getSource().sendFeedback(()->Text.literal(result),false);return 1;}catch(Exception refused){c.getSource().sendError(Text.literal("Engineering paused: "+refused.getMessage()));return 0;}}
}
