package dev.societybots.fabric;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import net.minecraft.block.Blocks;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.server.MinecraftServer;
import java.nio.channels.FileChannel;
import net.minecraft.util.WorldSavePath;

/** Private named areas and depots. A marker never grants land permission. */
final class WorkSites {
    enum Kind { AREA, DEPOT, OUTPOST, HOSTILE_SITE }
    record Pin(Kind kind,String dimension,BlockPos position,int radius) {
        Pin {
            if(!dimension.matches("[a-z0-9_.-]+:[a-z0-9_./-]+") || Math.abs((long)position.getX())>=30_000_000
                    || Math.abs((long)position.getZ())>=30_000_000 || Math.abs((long)position.getY())>2048
                    || (kind==Kind.DEPOT?radius!=0:radius<1 || radius>16)) throw new IllegalArgumentException("pin");
            position=position.toImmutable();
        }
        boolean in(ServerWorld world) { return world.getRegistryKey().getValue().toString().equals(dimension); }
        boolean covers(BlockPos point) {
            return Math.abs(point.getX()-position.getX())<=radius && Math.abs(point.getZ()-position.getZ())<=radius
                    && Math.abs(point.getY()-position.getY())<=Math.min(radius,4);
        }
    }
    private WorkSites() {}
    static LiteralArgumentBuilder<ServerCommandSource> command() {
        var root=CommandManager.literal("worksite");
        for(var kind:Kind.values()) {
            if(kind==Kind.DEPOT) root.then(CommandManager.literal("depot")
                    .then(CommandManager.argument("name",StringArgumentType.greedyString())
                    .executes(ctx->set(ctx.getSource(),kind,0,StringArgumentType.getString(ctx,"name")))));
            else root.then(CommandManager.literal(kind.name().toLowerCase(Locale.ROOT))
                    .then(CommandManager.argument("radius",IntegerArgumentType.integer(1,16))
                    .then(CommandManager.argument("name",StringArgumentType.greedyString())
                    .executes(ctx->set(ctx.getSource(),kind,IntegerArgumentType.getInteger(ctx,"radius"),
                            StringArgumentType.getString(ctx,"name"))))));
        }
        return root;
    }
    static boolean validLabel(String label) { return label!=null && label.matches("[\\p{L}\\p{N}_-]{1,24}"); }
    private static String key(UUID owner,Kind kind,String label) { return owner+":"+kind+":"+label; }
    static Pin get(ServerPlayerEntity player,Kind kind,String name) throws IOException {
        if(!validLabel(name)) return null;
        return decode(read(player).getProperty(key(player.getUuid(),kind,name)));
    }
    static Map<String,Pin> all(ServerPlayerEntity player,Kind kind) throws IOException {
        var p=read(player);
        String prefix=player.getUuid()+":"+kind+":";
        var out=new TreeMap<String,Pin>();
        for(var key:p.stringPropertyNames())
            if(key.startsWith(prefix)) out.put(key.substring(prefix.length()),decode(p.getProperty(key)));
        return out;
    }
    private static Pin decode(String encoded) {
        if(encoded==null) return null;
        var fields=encoded.split(" ",-1);
        if(fields.length!=6) throw new IllegalArgumentException("pin row");
        return new Pin(Kind.valueOf(fields[0]),fields[1],new BlockPos(Integer.parseInt(fields[2]),Integer.parseInt(fields[3]),
                Integer.parseInt(fields[4])),Integer.parseInt(fields[5]));
    }
    private static int set(ServerCommandSource source,Kind kind,int radius,String raw) {
        return register(source.getPlayer(),kind,radius,raw);
    }
    static int register(ServerPlayerEntity owner,Kind kind,int radius,String raw) {
        if(kind==null || raw==null || (kind==Kind.DEPOT?radius!=0:radius<1 || radius>16)) return 0;
        String label=raw.strip();
        if(owner==null || !owner.isAlive() || ResidentActors.fake(owner)) return 0;
        if(!validLabel(label)) { say(owner,"名称限制为 1–24 个汉字、字母、数字、下划线或连字符。"); return 0; }
        var world=owner.getServerWorld();
        var pos=owner.getBlockPos();
        if(kind==Kind.DEPOT) {
            if(!(owner.raycast(5,1,false) instanceof BlockHitResult hit) || hit.getType()!=HitResult.Type.BLOCK) {
                say(owner,"请看向要登记的单箱或木桶。"); return 0;
            }
            pos=hit.getBlockPos();
            if(!WorkWalk.loaded(world,pos) || !world.canPlayerModifyAt(owner,pos)) return 0;
            var state=world.getBlockState(pos);
            if(!state.isOf(Blocks.BARREL) && !(state.getBlock() instanceof net.minecraft.block.ChestBlock
                    && state.get(net.minecraft.block.ChestBlock.CHEST_TYPE)==net.minecraft.block.enums.ChestType.SINGLE)) {
                say(owner,"目的地只能是单箱或木桶。"); return 0;
            }
        }
        var file=path(owner);
        Path temp=null;
        try {
            var p=read(owner);
            String id=key(owner.getUuid(),kind,label);
            if(!p.containsKey(id) && (p.size()>=512 || all(owner,kind).size()>=32)) {
                say(owner,"该类型的标记已满。"); return 0;
            }
            var pin=new Pin(kind,world.getRegistryKey().getValue().toString(),pos,radius);
            int minX=(pos.getX()-radius)>>4, maxX=(pos.getX()+radius)>>4;
            int minZ=(pos.getZ()-radius)>>4, maxZ=(pos.getZ()+radius)>>4;
            for (int x=minX;x<=maxX;x++) for(int z=minZ;z<=maxZ;z++) {
                if (TerritoryTransferCleanup.fenced(world, owner.getUuid(),
                      new BlockPos(x<<4, pos.getY(), z<<4))) {
                    say(owner,"领地正在交接，暂不能登记该工区。"); return 0;
                }
            }
            p.setProperty(id,kind+" "+pin.dimension()+" "+pos.getX()+" "+pos.getY()+" "+pos.getZ()+" "+radius);
            temp=Files.createTempFile(file.getParent(),"worksites-",".tmp");
            try(var writer=Files.newBufferedWriter(temp)) { p.store(writer,"Private Bot worksite pins"); }
            Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            say(owner,"已登记 "+label+"："+pos.getX()+" "+pos.getY()+" "+pos.getZ()+"。");
            return 1;
        } catch(IOException | IllegalArgumentException invalid) {
            say(owner,"无法登记：标记文件不可用。"); return 0;
        } finally { if(temp!=null) try { Files.deleteIfExists(temp); } catch(IOException ignored) {} }
    }
    static boolean touches(Pin pin, ChunkPos parcel) {
        return WorkFootprint.overlaps(pin.position().getX(), pin.position().getZ(), pin.radius(), parcel.x, parcel.z);
    }
    static void invalidateTerritory(ServerWorld world, UUID formerOwner, ChunkPos parcel) throws IOException {
        Path file=path(world.getServer());
        var props=read(file);
        String prefix=formerOwner+":";
        boolean changed=false;
        for (String key : props.stringPropertyNames()) {
            if (!key.startsWith(prefix)) continue;
            Pin pin=decode(props.getProperty(key));
            if (pin.in(world) && touches(pin,parcel)) {
                props.remove(key);
                changed=true;
            }
        }
        if (!changed) return;
        Path temp=Files.createTempFile(file.getParent(),"worksites-war-",".tmp");
        try {
            try (var writer=Files.newBufferedWriter(temp)) { props.store(writer,"Private Bot worksite pins"); }
            try (var channel=FileChannel.open(temp,StandardOpenOption.WRITE)) { channel.force(true); }
            Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        } finally { Files.deleteIfExists(temp); }
    }
    private static Path path(ServerPlayerEntity owner) { return path(owner.getServer()); }
    private static Path path(MinecraftServer server) {
        return server.getSavePath(WorldSavePath.ROOT).resolve("societybots-worksites.properties");
    }
    private static Properties read(ServerPlayerEntity owner) throws IOException { return read(path(owner)); }
    private static Properties read(Path file) throws IOException {
        var props=new Properties();
        if(Files.notExists(file)) return props;
        if(Files.size(file)>262_144) throw new IOException("pin file too large");
        try(var in=Files.newBufferedReader(file)) { props.load(in); }
        return props;
    }
    private static void say(ServerPlayerEntity p,String text) { p.sendMessage(Text.literal("【工区】"+text),false); }
}
