package dev.societybots.fabric;

import dev.societybots.core.CavalryMount;
import dev.societybots.core.BotOccupation;
import dev.societybots.core.Employment;
import dev.societybots.core.Payroll;
import dev.societybots.core.PayrollJournal;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.block.Blocks;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.passive.HorseEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

final class CavalryStable {
    private static final String TAG="societybots_cavalry_mount";
    private CavalryStable() {}
    static void install() {
        ServerTickEvents.END_SERVER_TICK.register(CavalryStable::issuePending);
        UseEntityCallback.EVENT.register((actor,world,hand,entity,hit)->
                entity instanceof HorseEntity horse && horse.getCommandTags().contains(TAG)
                && !actor.getUuid().equals(horse.getOwnerUuid())?ActionResult.FAIL:ActionResult.PASS);
        ServerLivingEntityEvents.AFTER_DEATH.register((entity,source)->{
            if(!(entity instanceof HorseEntity horse) || !horse.getCommandTags().contains(TAG)
                    || !(horse.getWorld() instanceof ServerWorld world) || horse.getOwnerUuid()==null) return;
            var file=path(world.getServer(),horse.getOwnerUuid());
            try {
                var old=read(file,horse.getOwnerUuid());
                if(old!=null) {
                    var claim=observe(old,horse);
                    var lost=claim.lost(horse.getUuid(),true);
                    if(lost!=old) write(file,lost);
                }
            } catch(IOException invalid) { /* A failed death write cannot authorize another starter horse. */ }
        });
    }
    static int claim(ServerCommandSource source,String name) {
        var owner=source.getPlayer();
        if(owner==null || ResidentActors.fake(owner) || !owner.isAlive())
            return error(source,"需要骑兵的雇主在游戏内领马。");
        var server=source.getServer();
        var bot=server.getPlayerManager().getPlayer(name);
        if(bot==null || !BotLifecycle.enrolled(bot) || !ResidentActors.ordinary(bot,true))
            return error(source,"需要在线的骑兵 Bot。");
        var world=source.getWorld();
        if(bot.getServerWorld()!=world || bot.squaredDistanceTo(owner)>64)
            return error(source,"请带骑兵到同一处马厩附近。");
        var id=bot.getUuid();
        try {
            var payroll=PayrollJournal.read(server.getSavePath(WorldSavePath.ROOT).resolve("societybots-payroll.tsv"));
            var signed=payroll.entries().stream().filter(x->id.equals(x.agreement().bot())
                    && owner.getUuid().equals(x.agreement().employer())).findFirst().orElse(null);
            var result=issue(bot,signed);
            if(result!=Issue.ISSUED) return error(source,switch(result) {
                case ALREADY_RECORDED -> "此 Bot 的首配战马已登记；不会重复发放。";
                case NOT_CAVALRY -> "没有有效骑兵合同，不发马。";
                case NO_SPACE -> "附近没有已加载、安全且可使用的马厩空位。";
                default -> "配发结果未确认，保留登记待查，不会重复发马。";
            });
            source.sendFeedback(()->Text.literal("已配发 "+name+" 的驯服战马及马鞍。"),false);
            return 1;
        } catch(IOException | IllegalArgumentException invalid) {
            return error(source,"合同或配发记录不可用，未重试领马。");
        }
    }
    private enum Issue { ALREADY_RECORDED, NOT_CAVALRY, NO_SPACE, NEEDS_REVIEW, ISSUED }

    /** A signed cavalry contract grants starter equipment, including after either side reconnects. */
    private static void issuePending(MinecraftServer server) {
        if(server.getTicks()%100!=0) return;
        var players=server.getPlayerManager();
        var awaiting=new HashMap<UUID,ServerPlayerEntity>();
        for(var actor:players.getPlayerList()) {
            if(ResidentActors.ordinary(actor,BotLifecycle.enrolled(actor))
                    && Files.notExists(path(server,actor.getUuid()))) awaiting.put(actor.getUuid(),actor);
        }
        if(awaiting.isEmpty()) return;
        try {
            var payroll=PayrollJournal.read(server.getSavePath(WorldSavePath.ROOT).resolve("societybots-payroll.tsv"));
            int issued=0;
            for(var signed:payroll.entries()) {
                if(signed.agreement().scheme()!=Employment.Scheme.WAGED || signed.signedJob()!=BotOccupation.Profession.CAVALRY) continue;
                var bot=awaiting.get(signed.agreement().bot());
                if(bot==null) continue;
                var owner=players.getPlayer(signed.agreement().employer());
                if(owner==null || ResidentActors.fake(owner) || !owner.isAlive()
                        || owner.getServerWorld()!=bot.getServerWorld() || bot.squaredDistanceTo(owner)>64) continue;
                try {
                    if(issue(bot,signed)==Issue.ISSUED) {
                        owner.sendMessage(Text.literal("已为骑兵 "+bot.getName().getString()+" 配发驯服战马和马鞍。"),false);
                        if(++issued>=2) break;
                    }
                } catch(IOException ignored) { /* A durable reservation, if present, blocks repeated issuance. */ }
            }
        } catch(IOException | IllegalArgumentException invalid) { /* Do not issue against invalid payroll data. */ }
    }
    private static Issue issue(ServerPlayerEntity bot,Payroll.State signed) throws IOException {
        var world=bot.getServerWorld();
        var server=world.getServer();
        var id=bot.getUuid();
        var file=path(server,id);
        var saved=read(file,id);
        if(saved!=null) {
            for(var level:server.getWorlds()){
                if(level.getEntity(saved.horse()) instanceof HorseEntity horse && horse.getCommandTags().contains(TAG)) {
                    var verified=observe(saved,horse);
                    if(verified!=saved) write(file,verified);
                }
            }
            return Issue.ALREADY_RECORDED;
        }
        var candidate=CavalryMount.claim(signed,true,null).orElse(null);
        if(candidate==null) return Issue.NOT_CAVALRY;
        var horse=EntityType.HORSE.create(world);
        if(horse==null) return Issue.NO_SPACE;
        var origin=bot.getBlockPos();
        boolean found=false;
        for(var dir:Direction.Type.HORIZONTAL) {
            var pos=origin.offset(dir,2);
            if(!safe(world,pos) || !LandAuthority.mayWork(bot,pos)) continue;
            horse.refreshPositionAndAngles(pos.getX()+0.5,pos.getY(),pos.getZ()+0.5,0,0);
            if(world.isSpaceEmpty(horse) && world.getOtherEntities(null,horse.getBoundingBox()).isEmpty()) {
                found=true; break;
            }
        }
        if(!found) return Issue.NO_SPACE;
        write(file,candidate); // Durable intent comes before entity insertion. Never auto-retry ambiguous creation.
        horse.setUuid(candidate.horse());
        horse.setOwnerUuid(id);
        horse.setTame(true);
        horse.saddle(null);
        horse.addCommandTag(TAG);
        if(!world.spawnEntity(horse)) return Issue.NEEDS_REVIEW;
        var issued=observe(candidate,horse);
        if(issued.phase()!=CavalryMount.Phase.ISSUED)
            return Issue.NEEDS_REVIEW;
        write(file,issued);
        return Issue.ISSUED;
    }

    static int mount(ServerCommandSource source,String name,boolean dismount) {
        var owner=source.getPlayer();
        if(owner==null || ResidentActors.fake(owner) || !owner.isAlive()) return 0;
        var server=source.getServer();
        var bot=server.getPlayerManager().getPlayer(name);
        if(bot==null || !ResidentActors.ordinary(bot,BotLifecycle.enrolled(bot))
                || bot.getServerWorld()!=owner.getServerWorld() || bot.squaredDistanceTo(owner)>64)
            return error(source,"需要附近的在线骑兵。");
        var id=bot.getUuid();
        try {
            var state=PayrollJournal.read(server.getSavePath(WorldSavePath.ROOT).resolve("societybots-payroll.tsv"))
                    .entries().stream().filter(row->row.agreement().bot().equals(id)
                            && owner.getUuid().equals(row.agreement().employer())
                            && row.agreement().scheme()==Employment.Scheme.WAGED
                            && row.signedJob()==BotOccupation.Profession.CAVALRY).findFirst();
            if(state.isEmpty()) return error(source,"只允许现任雇主管理骑乘。");
            var saved=read(path(server,id),id);
            if(saved==null || !(bot.getServerWorld().getEntity(saved.horse()) instanceof HorseEntity horse)
                    || !horse.getCommandTags().contains(TAG)
                    || !saved.ready(horse.getUuid(),horse.isAlive(),horse.isSaddled(),horse.getOwnerUuid()))
                return error(source,"未找到附近已登记、存活且装鞍的战马。");
            if(dismount) {
                if(bot.getVehicle()!=horse) return error(source,"Bot 当前没有骑这匹马。");
                bot.stopRiding();
                return 1;
            }
            if(bot.getVehicle()==horse) return 1;
            if(bot.hasVehicle() || horse.hasPassengers() || bot.squaredDistanceTo(horse)>9 || !bot.startRiding(horse))
                return error(source,"战马已被占用、距离过远，或当前不能上马。");
            return 1;
        } catch(IOException invalid) { return error(source,"战马或合同记录不可用。"); }
    }
    /** Bind an already acquired physical horse. Only a verified death opens replacement; the mod does not mint it. */
    static int replace(ServerCommandSource source,String name) {
        var owner=source.getPlayer();
        if(!LiveHiring.human(owner)) return 0;
        var eye=owner.getEyePos();
        var end=owner.raycast(5,1,false).getPos();
        var horse=owner.getServerWorld().getEntitiesByClass(HorseEntity.class,owner.getBoundingBox().expand(5),
                candidate->candidate.getBoundingBox().raycast(eye,end).isPresent()).stream()
                .min(Comparator.comparingDouble(candidate->candidate.getBoundingBox().raycast(eye,end).orElseThrow().squaredDistanceTo(eye)))
                .orElse(null);
        if(horse==null || !horse.isAlive()
                || horse.isBaby() || !horse.isTame() || !horse.isSaddled() || horse.hasPassengers()
                || horse.getWorld()!=owner.getWorld() || horse.squaredDistanceTo(owner)>25)
            return error(source,"带来已取得、驯服并装鞍的成年马，须在五格内。");
        var server=source.getServer();
        var bot=server.getPlayerManager().getPlayer(name);
        if(!SocietyBotsMod.isRegisteredOrdinary(bot) || bot.getWorld()!=owner.getWorld() || bot.squaredDistanceTo(horse)>64
                || !LandAuthority.mayWork(bot,horse.getBlockPos())) return error(source,"骑兵需在同一处可使用的马厩内。");
        var id=bot.getUuid();
        try {
            var active=LiveHiring.read(server).entries().stream().anyMatch(row->row.agreement().bot().equals(id)
                    && owner.getUuid().equals(row.agreement().employer())
                    && row.agreement().scheme()==Employment.Scheme.WAGED && row.signedJob()==BotOccupation.Profession.CAVALRY);
            if(!active) return error(source,"只有当前骑兵雇主能登记替补。");
            var file=path(server,id);
            var old=read(file,id);
            if(old==null || (old.phase()!=CavalryMount.Phase.LOST && (old.phase()!=CavalryMount.Phase.RESERVED
                    || !old.horse().equals(horse.getUuid()))))
                return error(source,"未核实原战马阵亡，不能换发。");
            var originalOwner=horse.getOwnerUuid();
            if(old.phase()==CavalryMount.Phase.LOST) {
                if(!owner.getUuid().equals(originalOwner) || horse.getCommandTags().contains(TAG)
                        || old.horse().equals(horse.getUuid())) return error(source,"替补必须是你已取得的另一匹未登记马。");
                old=new CavalryMount(id,horse.getUuid(),CavalryMount.Phase.RESERVED);
                write(file,old);
            } else if(!owner.getUuid().equals(originalOwner) && !id.equals(originalOwner))
                return error(source,"不能重新登记他人的马。");
            horse.setOwnerUuid(id);
            horse.addCommandTag(TAG);
            var issued=observe(old,horse);
            if(issued.phase()!=CavalryMount.Phase.ISSUED) return error(source,"替补登记未确认，未创建新马。");
            write(file,issued);
            source.sendFeedback(()->Text.literal("已将你带来的马登记给 "+name+"；没有发放免费新马。"),false);
            return 1;
        } catch(IOException | IllegalArgumentException invalid) { return error(source,"登记不可用；保留当前记录避免重复绑定。"); }
    }
    /** Only used after a signed cavalry Bot accepts a real unit order. No replacement is minted. */
    static HorseEntity mountForDuty(ServerPlayerEntity bot) {
        if(!SocietyBotsMod.isRegisteredOrdinary(bot)) return null;
        var saved=horseForDuty(bot);
        if(saved==null) return null;
        if(bot.getVehicle()==saved) return saved;
        return !bot.hasVehicle() && !saved.hasPassengers() && bot.squaredDistanceTo(saved)<=9 && bot.startRiding(saved)?saved:null;
    }
    /** Finds existing physical equipment; no spawn, payment, export or change of ownership. */
    static HorseEntity mountOfficer(ServerPlayerEntity officer,UUID household) {
        var horse=officerHorse(officer,household);
        return horse!=null && (officer.getVehicle()==horse || officer.startRiding(horse))?horse:null;
    }
    static HorseEntity officerHorse(ServerPlayerEntity officer,UUID household) {
        if(!SocietyBotsMod.isRegisteredOrdinary(officer)) return null;
        if(officer.getVehicle() instanceof HorseEntity horse)
            return officerMountValid(officer,household,horse)?horse:null;
        if(officer.hasVehicle()) return null;
        var world=officer.getServerWorld();
        return world.getEntitiesByClass(HorseEntity.class,officer.getBoundingBox().expand(3),
                        horse->officer.squaredDistanceTo(horse)<=9 && !horse.hasPassengers() && officer.canSee(horse)
                                && officerMountValid(officer,household,horse))
                .stream().min(Comparator.comparing((HorseEntity horse)->!officer.getUuid().equals(horse.getOwnerUuid()))
                        .thenComparingDouble(officer::squaredDistanceTo))
                .orElse(null);
    }
    static boolean officerMountValid(ServerPlayerEntity officer,UUID household,HorseEntity horse) {
        return horse!=null && horse.getWorld()==officer.getWorld() && horse.isAlive() && !horse.isBaby()
                && horse.isTame() && horse.isSaddled()
                && CavalryMount.officerMayUse(officer.getUuid(),household,horse.getOwnerUuid(),horse.getCommandTags().contains(TAG))
                && (officer.getVehicle()==horse || LandAuthority.mayWork(officer,horse.getBlockPos()));
    }
    private static HorseEntity horseForDuty(ServerPlayerEntity bot) {
        var server=bot.getServer();
        try {
            var state=PayrollJournal.read(server.getSavePath(WorldSavePath.ROOT).resolve("societybots-payroll.tsv"))
                    .entries().stream().anyMatch(row->row.agreement().bot().equals(bot.getUuid())
                            && row.agreement().scheme()==Employment.Scheme.WAGED && row.signedJob()==BotOccupation.Profession.CAVALRY);
            var saved=state?read(path(server,bot.getUuid()),bot.getUuid()):null;
            if(saved!=null && bot.getServerWorld().getEntity(saved.horse()) instanceof HorseEntity horse
                    && horse.getCommandTags().contains(TAG)
                    && saved.ready(horse.getUuid(),horse.isAlive(),horse.isSaddled(),horse.getOwnerUuid())) return horse;
        } catch(IOException invalid) { /* do not substitute another horse */ }
        return null;
    }
    private static CavalryMount observe(CavalryMount saved,HorseEntity horse) {
        return saved.observed(horse.getUuid(),!horse.isBaby(),horse.isTame(),horse.isSaddled(),horse.getOwnerUuid());
    }
    private static boolean safe(ServerWorld world,BlockPos pos) {
        if(!world.getChunkManager().isChunkLoaded(pos.getX()>>4,pos.getZ()>>4)
                || !world.getWorldBorder().contains(pos) || world.isOutOfHeightLimit(pos.down())
                || world.isOutOfHeightLimit(pos.up()) || !world.getBlockState(pos).isAir()
                || !world.getBlockState(pos.up()).isAir()) return false;
        var floor=world.getBlockState(pos.down());
        return !floor.isOf(Blocks.MAGMA_BLOCK) && !floor.isOf(Blocks.CACTUS)
                && floor.isSideSolidFullSquare(world,pos.down(),Direction.UP);
    }
    private static Path path(MinecraftServer server,UUID rider) {
        return server.getSavePath(WorldSavePath.ROOT).resolve("societybots-cavalry").resolve(rider+".tsv");
    }
    private static CavalryMount read(Path file,UUID rider) throws IOException {
        if(Files.notExists(file)) return null;
        if(Files.size(file)>256) throw new IOException("invalid mount state size");
        var parts=Files.readString(file).strip().split("\t",-1);
        if(parts.length!=2) throw new IOException("invalid mount state");
        try { return new CavalryMount(rider,UUID.fromString(parts[0]),CavalryMount.Phase.valueOf(parts[1])); }
        catch(IllegalArgumentException invalid) { throw new IOException("invalid mount state",invalid); }
    }
    private static void write(Path file,CavalryMount c) throws IOException {
        Files.createDirectories(file.getParent());
        var temp=Files.createTempFile(file.getParent(),"cavalry-",".tmp");
        try {
            Files.writeString(temp,c.horse()+"\t"+c.phase()+"\n");
            try(var channel=FileChannel.open(temp,StandardOpenOption.WRITE)) { channel.force(true); }
            Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(temp); }
    }
    private static int error(ServerCommandSource source,String message) {
        source.sendError(Text.literal(message));
        return 0;
    }
}
