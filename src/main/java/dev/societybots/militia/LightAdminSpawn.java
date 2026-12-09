package dev.societybots.militia;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import dev.societybots.fabric.LandAuthority;
import dev.societybots.fabric.SpawnPlacement;
import net.minecraft.command.argument.BlockPosArgumentType;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;

/** OP-only neutral spawn gateway shared by ManagerScreen and commands. */
public final class LightAdminSpawn {
    public static final int MAX_BATCH=10;
    private LightAdminSpawn() {}

    static com.mojang.brigadier.builder.LiteralArgumentBuilder<ServerCommandSource> command() {
        var spawn=CommandManager.literal("spawn").requires(LightAdminSpawn::authorized).executes(ctx->request(ctx.getSource(),0,1,"",null));
        coords(spawn,1);
        var free=CommandManager.literal("free").executes(ctx->request(ctx.getSource(),0,1,"",null));
        coords(free,1);
        var amount=CommandManager.argument("count",IntegerArgumentType.integer(1,MAX_BATCH))
                .executes(ctx->request(ctx.getSource(),0,IntegerArgumentType.getInteger(ctx,"count"),"",null));
        coords(amount,0);
        free.then(amount); spawn.then(free);
        return CommandManager.literal("botmod-light").then(spawn).then(LightBuyCommands.command());
    }

    private static void coords(ArgumentBuilder<ServerCommandSource,?> parent,int count) {
        parent.then(CommandManager.literal("at").then(CommandManager.argument("position",BlockPosArgumentType.blockPos())
                .executes(ctx->request(ctx.getSource(),0,count==0?IntegerArgumentType.getInteger(ctx,"count"):count,
                    "",BlockPosArgumentType.getBlockPos(ctx,"position")))));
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
        if (!neutralRequest(kind,count,ownerName))
            return error(source,"轻量单位类型、数量或归属无效。");
        var actor=source.getPlayer();
        if(explicit==null && actor==null) return error(source,"控制台需要坐标：/botmod-light spawn at <x> <y> <z>。");
        var world=explicit==null?actor.getServerWorld():source.getWorld();
        var anchor=explicit==null?actor.getBlockPos():explicit;
        if (explicit!=null && !SpawnPlacement.clear(world,explicit))
            return error(source,"指定坐标不安全、已占用或未加载，未生成自由民。");
        var spawnIdentity=java.util.UUID.randomUUID();
        if (!LandAuthority.mayPlacePublicRemains(world,spawnIdentity,anchor))
            return error(source,"此处不允许生成中立自由民。");
        int placed=0;
        var names=new java.util.ArrayList<String>();
        for(var pos:SpawnPlacement.near(anchor)) {
            if (placed>=count) break;
            if (!SpawnPlacement.clear(world,pos)) continue;
            if(!LandAuthority.mayPlacePublicRemains(world,spawnIdentity,pos)) continue;
            var unit=new LightUnitEntity(world);
            unit.refreshPositionAndAngles(pos.getX()+0.5,pos.getY(),pos.getZ()+0.5,0F,0F);
            if(!world.isSpaceEmpty(unit) || !world.getOtherEntities(unit,unit.getBoundingBox()).isEmpty()) {
                if(pos.equals(explicit)) return error(source,"指定坐标被实体占用，未生成轻量 Bot。");
                continue;
            }
            boolean registered=unit.becomeCivilian();
            if(!registered) break;
            if(!world.spawnEntity(unit)) {
                unit.cancelNew();
                break;
            }
            placed++;
            names.add(unit.displayName());
        }
        if(placed==0) return error(source,"当前 3 格内没有可用安全落点，或轻量单位已达人口上限。");
        String result="已生成 "+placed+"/"+count+" 名中立自由民："+String.join("、",names)+
                "。须支付 10 央行券买断后才归属买方。"+
                (placed<count?"剩余数量没有合适的落点或名额。":"");
        source.sendFeedback(()->Text.literal(result),false);
        return placed;
    }

    static boolean neutralRequest(int kind,int count,String ownerName) {
        return kind==0 && count>=1 && count<=MAX_BATCH && ownerName!=null && ownerName.isEmpty();
    }

    private static int error(ServerCommandSource source,String message) {
        source.sendError(Text.literal(message));
        return 0;
    }
}
