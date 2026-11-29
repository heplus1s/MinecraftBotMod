package dev.societybots.fabric;

import com.mojang.authlib.GameProfile;
import dev.societybots.core.Roster;
import dev.societybots.core.SpawnPreset;
import dev.societybots.core.ResidentSkills;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.block.Blocks;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import org.slf4j.LoggerFactory;

/** Only the human configuration plane can create residents. Their gameplay code gets no command source. */
final class BotLifecycle {
    private static final String NAME_CONFLICT="Bot 名称无效、已占用或保留给管理员。";
    private static final String PROFILE_CONFLICT="名称对应真实账号、保留身份或与原登记不符，未生成 Bot。";
    private static final org.slf4j.Logger LOG = LoggerFactory.getLogger("SocietyBots");
    private static final Map<MinecraftServer,Roster> ROSTERS = new WeakHashMap<>();
    private static final Map<MinecraftServer,ArrayDeque<Roster.Bot>> STARTUP = new WeakHashMap<>();
    private static final Map<MinecraftServer,Map<UUID,Long>> RESPAWN = new WeakHashMap<>();
    private record Pending(long deadline, Consumer<String> failure) {}
    private static final Map<MinecraftServer,Pending> PENDING = new WeakHashMap<>();
    private BotLifecycle() {}
    static void install() {
        ServerLivingEntityEvents.AFTER_DEATH.register((entity,source)->{
            if(!(entity instanceof ServerPlayerEntity bot) || !ResidentActors.fake(bot)
                    || bot.getServer()==null || !enrolled(bot)) return;
            var server=bot.getServer();
            RESPAWN.computeIfAbsent(server,x->new LinkedHashMap<>())
                    .put(bot.getUuid(),server.getOverworld().getTime()+60L);
        });
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            try {
                var roster = Roster.read(server.getSavePath(WorldSavePath.ROOT).resolve("societybots-roster.tsv"));
                ROSTERS.put(server, roster);
                if (autoStart() && !roster.bots().isEmpty()) STARTUP.put(server, new ArrayDeque<>(roster.bots()));
            } catch (IOException ex) {
                LOG.error("Bot roster or configuration could not be loaded; automatic spawning disabled",ex);
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            var checking = PENDING.get(server);
            if (checking != null && System.nanoTime() - checking.deadline() >= 0) {
                PENDING.remove(server);
                checking.failure().accept("资料查询超时，未生成 Bot。");
            }
            if (server.getTicks()%40 != 0 || PENDING.containsKey(server)) return;
            if (respawnDue(server)) return;
            var pending = STARTUP.get(server);
            if (pending == null) return;
            var bot = pending.pollFirst();
            if (pending.isEmpty()) STARTUP.remove(server);
            if (bot != null) requestSpawn(server.getCommandSource(),bot.name(),bot.home(),bot.id(),p->{},
                    reason->LOG.warn("Bot {} was not started: {}",bot.name(),reason));
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            STARTUP.remove(server); ROSTERS.remove(server); PENDING.remove(server); RESPAWN.remove(server);
        });
    }
    private static boolean respawnDue(MinecraftServer server) {
        var due=RESPAWN.get(server);
        if(due==null) return false;
        long now=server.getOverworld().getTime();
        var it=due.entrySet().iterator();
        while(it.hasNext()) {
            var entry=it.next();
            if(now<entry.getValue()) continue;
            var id=entry.getKey();
            if(server.getPlayerManager().getPlayer(id)!=null) {
                // Carpet disconnects dead fakes after its death handler. Never displace an online identity.
                if(now-entry.getValue()>200L) it.remove();
                continue;
            }
            it.remove();
            var bot=entries(server).stream().filter(row->row.id().equals(id)).findFirst().orElse(null);
            if(bot==null) continue;
            requestSpawn(server.getCommandSource(),bot.name(),bot.home(),bot.id(),p->{},
                    reason->LOG.warn("Bot {} was not respawned: {}",bot.name(),reason));
            return true;
        }
        return false;
    }
    private static Path defaultHomePath(MinecraftServer server) {
        return server.getSavePath(WorldSavePath.ROOT).resolve("societybots-world-spawn.tsv");
    }
    private static Optional<Roster.Home> defaultHome(MinecraftServer server) throws IOException {
        var path=defaultHomePath(server);
        if(Files.notExists(path)) return Optional.empty();
        if(Files.size(path)>1024) throw new IOException("invalid Bot spawn configuration size");
        var parts=Files.readString(path).strip().split("\t",-1);
        if(parts.length!=4) throw new IOException("invalid Bot spawn configuration");
        try { return Optional.of(new Roster.Home(parts[0],Integer.parseInt(parts[1]),Integer.parseInt(parts[2]),Integer.parseInt(parts[3]))); }
        catch(IllegalArgumentException invalid) { throw new IOException("invalid Bot spawn point",invalid); }
    }
    static int setDefaultHome(ServerCommandSource source) {
        if(!ResidentActors.canConfigure(source) || source.getPlayer()==null)
            return error(source,"请管理员在游戏里站到 Bot 出生点再设置。");
        var at=BlockPos.ofFloored(source.getPosition());
        if(!safe(source.getWorld(),at)) return error(source,"出生点需要已加载、安全地面和两格净空。");
        var chosen=home(source.getWorld(),at);
        var path=defaultHomePath(source.getServer());
        Path stage=null;
        try {
            stage=Files.createTempFile(path.getParent(),"societybots-spawn-",".tmp");
            Files.writeString(stage,chosen.dimension()+"\t"+chosen.x()+"\t"+chosen.y()+"\t"+chosen.z()+"\n");
            Files.move(stage,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } catch(IOException error) { return error(source,"未保存 Bot 出生点。"); }
        finally { if(stage!=null) try { Files.deleteIfExists(stage); } catch(IOException ignored) { } }
        source.sendFeedback(()->Text.literal("已保存本世界的 Bot 默认出生点，仅用于随后新建的 Bot；玩家出生点未改变。"),false);
        return 1;
    }
    private static boolean autoStart() throws IOException {
        var file = FabricLoader.getInstance().getConfigDir().resolve("societybots.properties");
        if (Files.notExists(file)) {
            Files.createDirectories(file.toAbsolutePath().getParent());
            try { Files.writeString(file, "autoStartBots=false\n", StandardOpenOption.CREATE_NEW); }
            catch (FileAlreadyExistsException ignored) { /* read the existing configuration */ }
        }
        if (Files.size(file) > 4096) throw new IOException("oversized configuration");
        var props = new Properties();
        try (var reader = Files.newBufferedReader(file)) { props.load(reader); }
        catch (IllegalArgumentException ex) { throw new IOException("invalid configuration",ex); }
        return "true".equalsIgnoreCase(props.getProperty("autoStartBots","false").strip());
    }
    static boolean enrolled(ServerPlayerEntity p) {
        var roster = ROSTERS.get(p.getServer());
        return roster != null && roster.has(p.getUuid());
    }
    static List<Roster.Bot> entries(MinecraftServer server) {
        var roster = ROSTERS.get(server);
        return roster==null?List.of():roster.bots();
    }
    private static boolean record(ServerCommandSource source, ServerPlayerEntity actor, Roster.Home home) {
        return record(source,actor,home,SpawnPreset.STANDARD);
    }
    private static boolean record(ServerCommandSource source, ServerPlayerEntity actor, Roster.Home home,SpawnPreset preset) {
        var roster = ROSTERS.get(source.getServer());
        if (roster == null) return false;
        try {
            roster.put(new Roster.Bot(actor.getUuid(),actor.getGameProfile().getName(),home,ResidentSkills.Origin.STANDARD,
                    SpawnPreset.resolveBirth(actor.getUuid(),preset)));
            return true;
        } catch (IOException | IllegalArgumentException ex) {
            LOG.warn("Cannot save bot registration: {}",ex.toString());
            source.sendError(Text.literal("无法保存 Bot 登记；请检查存档、名称和数量上限。"));
            return false;
        }
    }
    static int adopt(ServerCommandSource source, String name) {
        var actor = source.getServer().getPlayerManager().getPlayer(name);
        if (!ResidentActors.ordinary(actor,true)) return error(source,"需要在线的普通生存 Carpet 假人。");
        if (enrolled(actor)) return 1;
        var pos = actor.getBlockPos();
        if (!safe(actor.getServerWorld(),pos)) return error(source,"请先把假人移到有坚固地面和两格净空的安全处。");
        if (!record(source,actor,home(actor.getServerWorld(),pos))) return 0;
        source.sendFeedback(()->Text.literal("已登记并保存："+actor.getGameProfile().getName()),false);
        return 1;
    }
    static int create(ServerCommandSource source, String name) {
        return create(source,name,SpawnPreset.STANDARD,()->{});
    }
    @SuppressWarnings("resource")
    static int create(ServerCommandSource source,String name,SpawnPreset preset,Runnable finished) {
        var server = source.getServer();
        var roster = ROSTERS.get(server);
        if (roster == null || roster.bots().size()>=Roster.MAX) return error(source,"登记表不可用或已达上限。");
        if (name != null && (!Roster.validName(name) || roster.find(name).isPresent() || occupied(server,name)))
            return error(source,"Bot 名称无效或已占用。");
        final Roster.Home home;
        try { home=defaultHome(server).orElseGet(()->home(source.getWorld(),BlockPos.ofFloored(source.getPosition()))); }
        catch(IOException error) { return error(source,"Bot 默认出生点配置无效，未在其他位置生成。"); }
        return name==null ? createAutomatic(source,roster,home,preset,finished,new HashSet<>(),4)
                : createWithName(source,roster,name,home,preset,finished,null,0);
    }
    private static int createAutomatic(ServerCommandSource source,Roster roster,Roster.Home home,SpawnPreset preset,
                                       Runnable finished,Set<String> tried,int attemptsLeft) {
        var server=source.getServer();
        var name=roster.newName(n->tried.contains(n) || occupied(server,n) || reserved(server,n)).orElse(null);
        if(name==null) {
            finished.run();
            return error(source,"暂时找不到空闲的 Bot 名称，未生成。");
        }
        tried.add(name);
        return createWithName(source,roster,name,home,preset,finished,tried,attemptsLeft-1);
    }
    private static int createWithName(ServerCommandSource source,Roster roster,String name,Roster.Home home,
                                      SpawnPreset preset,Runnable finished,Set<String> tried,int attemptsLeft) {
        return requestSpawn(source,name,home,null,actor->{
            if (record(source,actor,home,preset))
                source.sendFeedback(()->Text.literal("已生成并保存："+actor.getGameProfile().getName()+" · 职业："
                        +SpawnPreset.professionLabel(new Roster.Bot(actor.getUuid(),actor.getGameProfile().getName(),
                                home,ResidentSkills.Origin.STANDARD,SpawnPreset.resolveBirth(actor.getUuid(),preset)).profession())),false);
            finished.run();
        },reason->{
            if(tried!=null && attemptsLeft>0 && (reason.equals(NAME_CONFLICT) || reason.equals(PROFILE_CONFLICT))) {
                createAutomatic(source,roster,home,preset,finished,tried,attemptsLeft);
            } else {
                error(source,reason);
                finished.run();
            }
        });
    }
    static int load(ServerCommandSource source, String name) {
        return load(source,name,()->{});
    }
    static int load(ServerCommandSource source,String name,Runnable finished) {
        var server = source.getServer();
        var roster = ROSTERS.get(server);
        var b = roster==null?null:roster.find(name).orElse(null);
        if (b==null) return error(source,"未找到已登记的 Bot。");
        var online = server.getPlayerManager().getPlayer(b.id());
        if (ResidentActors.ordinary(online,true)) return 1;
        return requestSpawn(source,b.name(),b.home(),b.id(),
                actor->{source.sendFeedback(()->Text.literal("已上线："+b.name()),false);finished.run();},
                reason->{error(source,reason);finished.run();});
    }
    static int setHome(ServerCommandSource source, String name) {
        var roster=ROSTERS.get(source.getServer());
        var bot=roster==null?null:roster.find(name).orElse(null);
        var pos=BlockPos.ofFloored(source.getPosition());
        if (bot==null || !safe(source.getWorld(),pos)) return error(source,"Bot 不存在或当前位置不适合作为出生点。");
        try {
            roster.put(new Roster.Bot(bot.id(),bot.name(),home(source.getWorld(),pos),bot.skillOrigin(),bot.preset()));
        } catch (IOException ex) { return error(source,"无法更新存档中的出生点。"); }
        source.sendFeedback(()->Text.literal("已更新出生点："+bot.name()),false);
        return 1;
    }
    private static boolean safe(ServerWorld world,BlockPos pos) {
        if (!world.getChunkManager().isChunkLoaded(pos.getX() >> 4, pos.getZ() >> 4) || !world.getWorldBorder().contains(pos)
                || world.isOutOfHeightLimit(pos.down()) || world.isOutOfHeightLimit(pos.up())
                || !world.getBlockState(pos).isAir() || !world.getBlockState(pos.up()).isAir()) return false;
        var floor=world.getBlockState(pos.down());
        return !floor.isOf(Blocks.MAGMA_BLOCK) && !floor.isOf(Blocks.CACTUS)
                && floor.isSideSolidFullSquare(world,pos.down(),Direction.UP);
    }
    private static int error(ServerCommandSource source,String message) {
        source.sendError(Text.literal(message)); return 0;
    }
    private static Roster.Home home(ServerWorld world, BlockPos pos) {
        return new Roster.Home(world.getRegistryKey().getValue().toString(),pos.getX(),pos.getY(),pos.getZ());
    }
    private static boolean occupied(MinecraftServer s,String name) {
        return s.getPlayerManager().getPlayerList().stream().anyMatch(p->name.equalsIgnoreCase(p.getGameProfile().getName()));
    }
    private static UUID offlineId(String name) {
        return UUID.nameUUIDFromBytes(("OfflinePlayer:"+name).getBytes(StandardCharsets.UTF_8));
    }
    private static boolean reserved(MinecraftServer s,String name) {
        var manager=s.getPlayerManager();
        return Arrays.stream(manager.getOpNames()).anyMatch(name::equalsIgnoreCase)
            || s.isHost(new GameProfile(offlineId(name),name));
    }
    private static String recheck(ServerCommandSource source,String name,Roster.Home home,UUID expected) {
        var server=source.getServer();
        var human=source.getPlayer();
        if (!server.isOnThread() || !ResidentActors.canConfigure(source)
                || (human!=null && (server.getPlayerManager().getPlayer(human.getUuid())!=human || !ResidentActors.canConfigure(human.getCommandSource()))))
            return "请求者已离开或权限已变更，未生成。";
        if (!Roster.validName(name) || occupied(server,name) || reserved(server,name))
            return NAME_CONFLICT;
        var roster=ROSTERS.get(server);
        if (roster==null || (expected==null && roster.bots().size()>=Roster.MAX))
            return "登记表不可用或名额已满。";
        if(expected==null && roster.find(name).isPresent()) return NAME_CONFLICT;
        if (expected!=null) {
            var saved=roster.find(name).orElse(null);
            if (saved==null || !saved.id().equals(expected) || !saved.home().equals(home))
                return "登记或出生点已经变更，请重新执行加载。";
            if (!offlineId(name).equals(expected) && !offlineId(name.toLowerCase(Locale.ROOT)).equals(expected))
                return "此登记不是可自动生成的离线假人身份。";
        }
        var pos=new BlockPos(home.x(),home.y(),home.z());
        for (var w:server.getWorlds()) if (w.getRegistryKey().getValue().toString().equals(home.dimension()) && safe(w,pos))
            return null;
        return "出生点不安全或区块未加载，未生成 Bot。";
    }
    private static boolean allowsNativeOffline(MinecraftServer server) {
        // Use normal Carpet command authorization, only under an existing offline server policy.
        if(server.isOnlineMode()) return false;
        try { return Class.forName("carpet.CarpetSettings").getField("allowSpawningOfflinePlayers").getBoolean(null); }
        catch(ReflectiveOperationException | LinkageError | RuntimeException unsupported) { return false; }
    }
    private static int requestSpawn(ServerCommandSource source,String name,Roster.Home home,UUID expected,
                                    Consumer<ServerPlayerEntity> done,Consumer<String> fail) {
        var server=source.getServer();
        if (PENDING.containsKey(server)) {
            fail.accept("已有 Bot 正在检查资料，等结果出来再试。");
            return 0;
        }
        var problem=recheck(source,name,home,expected);
        if (problem!=null) { fail.accept(problem); return 0; }
        var cache=server.getUserCache();
        if (cache==null) { fail.accept("玩家资料缓存不可用，未生成 Bot。"); return 0; }
        var normalized=name.toLowerCase(Locale.ROOT);
        var ticket=new Pending(System.nanoTime()+TimeUnit.SECONDS.toNanos(65),fail);
        PENDING.put(server,ticket);
        try {
            // Resolve cached profiles asynchronously before using Carpet on the game thread.
            cache.findByNameAsync(normalized, result->server.execute(()->{
                if (PENDING.get(server)!=ticket) return;
                PENDING.remove(server);
                if (System.nanoTime()-ticket.deadline()>=0) {
                    fail.accept("资料查询超时，未生成 Bot。"); return;
                }
                var invalid=recheck(source,name,home,expected);
                if (invalid!=null) { fail.accept(invalid); return; }
                var known=result.orElse(null);
                UUID id=null;
                if(known==null) {
                    if(!allowsNativeOffline(server)) {
                        fail.accept("未取得对应的离线玩家资料，且当前服务器未允许 Carpet 离线生成。"); return;
                    }
                    // The adapter does not fabricate or add a profile to the authentication cache.
                } else {
                    id=known.getId();
                    if (id==null || !known.getName().equalsIgnoreCase(name)
                            || (!offlineId(name).equals(id) && !offlineId(normalized).equals(id))
                            || (expected!=null && !expected.equals(id))
                            || server.getPlayerManager().isOperator(known) || server.isHost(known)) {
                        fail.accept(PROFILE_CONFLICT); return;
                    }
                }
                var command="player "+name+" spawn at "+(home.x()+0.5)+" "+home.y()+" "+(home.z()+0.5)
                        +" facing 0 0 in "+home.dimension()+" in survival";
                if (server.getCommandManager().executeWithPrefix(source,command)<=0) {
                    fail.accept("Carpet 未完成生成，请查看同一时间的 Carpet 提示。"); return;
                }
                var actor=server.getPlayerManager().getPlayer(name);
                if (!ResidentActors.ordinary(actor,true)
                        || !(offlineId(name).equals(actor.getUuid()) || offlineId(normalized).equals(actor.getUuid()))
                        || id!=null && !id.equals(actor.getUuid())
                        || expected!=null && !expected.equals(actor.getUuid())) {
                    fail.accept("生成后的身份校验未通过，未登记为 Bot。"); return;
                }
                done.accept(actor);
            }));
        } catch(RuntimeException ex) {
            PENDING.remove(server);
            LOG.warn("Could not arrange asynchronous Bot lookup",ex);
            fail.accept("无法启动资料查询，未生成 Bot。");
            return 0;
        }
        source.sendFeedback(()->Text.literal("正在检查 Bot 资料："+name+"，无需重复发送命令。"),false);
        return 1;
    }
}
