package dev.societybots.militia;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import dev.societybots.fabric.LandAuthority;
import dev.societybots.fabric.LiveWars;
import dev.societybots.fabric.SpawnPlacement;
import net.minecraft.command.argument.BlockPosArgumentType;
import net.minecraft.command.argument.EntityArgumentType;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;

/** Admin-only gateway shared by the old worker panel, the staff panel and commands. */
public final class LightAdminSpawn {
    public static final int MAX_BATCH=10;
    private LightAdminSpawn() {}

    static com.mojang.brigadier.builder.LiteralArgumentBuilder<ServerCommandSource> command() {
        var spawn=CommandManager.literal("spawn").executes(ctx->request(ctx.getSource(),0,1,"",null));
        coords(spawn,0,1,null);
        for(int kind=0;kind<3;kind++) {
            final int role=kind;
            var type=CommandManager.literal(switch(role){case 0->"free";case 1->"worker";default->"guard";})
                    .executes(ctx->request(ctx.getSource(),role,1,"",null));
            coords(type,role,1,null);
            var amount=CommandManager.argument("count",IntegerArgumentType.integer(1,MAX_BATCH))
                    .executes(ctx->request(ctx.getSource(),role,IntegerArgumentType.getInteger(ctx,"count"),"",null));
            coords(amount,role,0,null);
            if(role!=0) {
                owner(type,role,1);
                owner(amount,role,0);
            }
            type.then(amount);
            spawn.then(type);
        }
        var guard=CommandManager.literal("guard").executes(ctx->request(ctx.getSource(),2,1,"",null));
        var legacy=CommandManager.argument("owner", EntityArgumentType.player())
                .executes(ctx->request(ctx.getSource(),2,1,EntityArgumentType.getPlayer(ctx,"owner").getGameProfile().getName(),null));
        coords(legacy,2,1,"owner");
        guard.then(legacy);
        coords(guard,2,1,null);
        return CommandManager.literal("botmod-light").requires(LightAdminSpawn::authorized).then(spawn).then(guard);
    }

    private static void owner(ArgumentBuilder<ServerCommandSource,?> parent,int kind,int count) {
        var target=CommandManager.argument("owner",EntityArgumentType.player()).executes(ctx->request(ctx.getSource(),kind,
                count==0?IntegerArgumentType.getInteger(ctx,"count"):count,EntityArgumentType.getPlayer(ctx,"owner").getGameProfile().getName(),null));
        coords(target,kind,count,"owner");
        parent.then(CommandManager.literal("owner").then(target));
    }

    private static void coords(ArgumentBuilder<ServerCommandSource,?> parent,int kind,int count,String owner) {
        parent.then(CommandManager.literal("at").then(CommandManager.argument("position",BlockPosArgumentType.blockPos())
                .executes(ctx->request(ctx.getSource(),kind,count==0?IntegerArgumentType.getInteger(ctx,"count"):count,
                    owner==null?"":EntityArgumentType.getPlayer(ctx,owner).getGameProfile().getName(),
                    BlockPosArgumentType.getBlockPos(ctx,"position")))));
    }

    private static boolean human(ServerPlayerEntity player) {
        return player!=null && player.getServer()!=null && player.isAlive() && !player.isSpectator()
                && player.getServer().getPlayerManager().getPlayer(player.getUuid())==player
                && !player.getClass().getName().equals("carpet.patches.EntityPlayerMPFake");
    }

    private static boolean authorized(ServerCommandSource source) {
        return source.hasPermissionLevel(2) && (source.getPlayer()==null || human(source.getPlayer()));
    }

    public static int request(ServerCommandSource source,int kind,int count,String ownerName,BlockPos explicit) {
        var server=source.getServer();
        if (!server.isOnThread() || !authorized(source)) return error(source,"仅管理员可以生成轻量 Bot。");
        if (kind<0 || kind>2 || count<1 || count>MAX_BATCH || ownerName==null || kind==0 && !ownerName.isEmpty())
            return error(source,"轻量单位类型、数量或归属无效。");
        var actor=source.getPlayer();
        if(explicit==null && actor==null) return error(source,"控制台需要坐标：/botmod-light spawn at <x> <y> <z>。");
        var world=explicit==null?actor.getServerWorld():source.getWorld();
        var anchor=explicit==null?actor.getBlockPos():explicit;
        var owner=kind==0?null:ownerName.isEmpty()?actor:server.getPlayerManager().getPlayer(ownerName);
        if(kind!=0 && (!human(owner) || owner.getServerWorld()!=world || !owner.getBlockPos().isWithinDistance(anchor,8.0)))
            return error(source,"工人或卫兵需要同维度 8 格以内的在线玩家作为归属；控制台须明确指定归属。");
        if (explicit!=null && (!SpawnPlacement.clear(world,explicit)
                || owner!=null && (!LandAuthority.mayActAutonomously(world,owner.getUuid(),explicit)
                    || LiveWars.recruitmentSealed(owner,explicit))))
            return error(source,"指定坐标不安全、已占用、未加载或无地块权限，未生成轻量 Bot。");
        int placed=0;
        for(var pos:SpawnPlacement.near(anchor)) {
            if (placed>=count) break;
            if (!SpawnPlacement.clear(world,pos)) continue;
            if(owner!=null && (!LandAuthority.mayActAutonomously(world,owner.getUuid(),pos)
                    || LiveWars.recruitmentSealed(owner,pos))) continue;
            var unit=new LightUnitEntity(world);
            unit.refreshPositionAndAngles(pos.getX()+0.5,pos.getY(),pos.getZ()+0.5,0F,0F);
            if(!world.isSpaceEmpty(unit) || !world.getOtherEntities(unit,unit.getBoundingBox()).isEmpty()) {
                if(pos.equals(explicit)) return error(source,"指定坐标被实体占用，未生成轻量 Bot。");
                continue;
            }
            boolean registered=kind==0?unit.becomeCivilian():unit.assignOwnedRole(owner.getUuid(),pos,
                    kind==2?LightUnitLedger.Kind.SOLDIER:LightUnitLedger.Kind.WORKER);
            if(!registered) break;
            if(!world.spawnEntity(unit)) {
                unit.cancelNew();
                break;
            }
            placed++;
        }
        if(placed==0) return error(source,"当前 3 格内没有可用安全落点，或轻量单位已达人口上限。");
        String label=switch(kind){case 0->"自由民";case 1->"工人";default->"未装备卫兵";};
        String result="已生成 "+placed+"/"+count+" 名"+label+(owner==null?"":"，归属："+owner.getGameProfile().getName())+
                (placed<count?"。剩余数量没有合适的落点或名额。":"。");
        source.sendFeedback(()->Text.literal(result),false);
        return placed;
    }

    private static int error(ServerCommandSource source,String message) {
        source.sendError(Text.literal(message));
        return 0;
    }
}
