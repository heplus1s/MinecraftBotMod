package dev.societybots.fabric;

import com.mojang.authlib.GameProfile;
import dev.jdguo.land.api.LandApi;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.SimpleRemapper;
import org.objectweb.asm.tree.ClassNode;

import static org.junit.jupiter.api.Assertions.*;

public class LandAuthorityTest {
    private static final UUID LIVE = UUID.fromString("83b6e1e3-b644-3d95-9e48-40218efcdc7f");
    static final UUID STORED = UUID.fromString("19e1e8c1-0c1a-3b0a-9a2a-6d2c5f3b7e11");
    static final BlockPos ORIGIN = new BlockPos(200, 90, 120);
    private static final BlockPos WAREHOUSE = new BlockPos(210, 90, 131);
    private static final BlockPos STAGING = new BlockPos(207, 90, 131);
    private static final String DIM = "minecraft:overworld";

    // Exercise the compiled permission code against in-memory server queries, without a running server.
    public interface Mods {
        static Mods getInstance() { return name -> name.equals("landmod"); }
        boolean isModLoaded(String name);
    }

    public static final class World {
        private final Class<?> authority = authority();
        private final Method work = authority.getMethod("mayDoExplicitWork", World.class, UUID.class, BlockPos.class);

        World() throws ReflectiveOperationException {}

        boolean allowed(BlockPos pos) {
            try { return (boolean) work.invoke(null, this, LIVE, pos); }
            catch (ReflectiveOperationException ex) { throw new AssertionError(ex); }
        }

        boolean online = true, alive = true, fake, sameWorld = true, loaded = true, active = true, sealed;
        boolean ownerChange = true, onThread = true;
        UUID fenced;
        public World getServer() { return this; }
        public boolean isOnThread() { return onThread; }
        public World getPlayerManager() { return this; }
        public World getPlayer(UUID id) { return online && LIVE.equals(id) ? this : null; }
        public UUID getUuid() { return LIVE; }
        public boolean isAlive() { return alive; }
        public static boolean fake(World player) { return player.fake; }
        public World getServerWorld() { return sameWorld ? this : null; }
        public GameProfile getGameProfile() { return new GameProfile(LIVE, "Testhost"); }
        public World getRegistryKey() { return this; }
        public Identifier getValue() { return new Identifier(DIM); }
        public World getWorld(World key) { return active ? this : null; }
        public boolean isOutOfHeightLimit(BlockPos pos) { return !isInBuildLimit(pos); }
        public boolean isInBuildLimit(BlockPos pos) { return pos.getY() >= -64 && pos.getY() < 320; }
        public World getWorldBorder() { return this; }
        public boolean contains(BlockPos pos) { return Math.abs(pos.getX()) < 30000000; }
        public World getChunkManager() { return this; }
        public boolean isChunkLoaded(int x, int z) { return loaded; }
        public static boolean fenced(World world, UUID id, BlockPos pos) { return id.equals(world.fenced); }
        public static boolean workSealed(World world, BlockPos pos) { return world.sealed; }
        public static boolean containerAvailable(World world, BlockPos pos, Predicate<BlockPos> permit) {
            return (WAREHOUSE.equals(pos) || STAGING.equals(pos)) && permit.test(pos);
        }
        public static LandApi.Claim claimAt(World server, String dimension, int x, int z) {
            return LandApi.claimAt(null, dimension, x, z);
        }
        public static boolean allowsOwnerChange(World world, UUID id, BlockPos pos) {
            var claim = claimAt(world, DIM, pos.getX() >> 4, pos.getZ() >> 4);
            return world.ownerChange && (claim == null || id.equals(claim.owner()));
        }
    }

    private static Class<?> authority() throws ClassNotFoundException {
        String world = Type.getInternalName(World.class);
        var types = new HashMap<String, String>();
        for (String name : new String[]{"net/minecraft/server/world/ServerWorld", "net/minecraft/server/MinecraftServer",
                "net/minecraft/server/PlayerManager", "net/minecraft/server/network/ServerPlayerEntity",
                "net/minecraft/server/world/ServerChunkManager", "net/minecraft/world/border/WorldBorder",
                "net/minecraft/registry/RegistryKey", "dev/societybots/fabric/LiveWars",
                "dev/societybots/fabric/TerritoryTransferCleanup", "dev/societybots/fabric/ResidentActors",
                "dev/societybots/fabric/LightWork"}) {
            types.put(name, world);
        }
        types.put("net/fabricmc/loader/api/FabricLoader", Type.getInternalName(Mods.class));
        var remap = new SimpleRemapper(types) {
            @Override public Object mapValue(Object value) {
                return "dev.jdguo.land.api.LandApi".equals(value) ? World.class.getName() : super.mapValue(value);
            }
        };
        var loader = new ClassLoader(LandAuthorityTest.class.getClassLoader()) {
            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                String land = LandAuthority.class.getName();
                if (!name.equals(land) && !name.startsWith(land + "$") && !name.equals(LiveHiring.class.getName())
                        && !name.equals(BlueprintProjects.class.getName()))
                    return super.loadClass(name, resolve);
                Class<?> known = findLoadedClass(name);
                if (known != null) return known;
                try (var in = getResourceAsStream(name.replace('.', '/') + ".class")) {
                    var node = new ClassNode();
                    new ClassReader(in).accept(node, 0);
                    if (name.equals(LiveHiring.class.getName())) node.methods.removeIf(m -> !m.name.equals("human"));
                    if (name.equals(BlueprintProjects.class.getName()))
                        node.methods.removeIf(m -> !m.name.equals("boxes") && !m.name.startsWith("lambda$boxes$"));
                    var writer = new ClassWriter(0);
                    node.accept(new ClassRemapper(writer, remap));
                    byte[] bytes = writer.toByteArray();
                    return defineClass(name, bytes, 0, bytes.length);
                } catch (IOException ex) {
                    throw new ClassNotFoundException(name, ex);
                }
            }
        };
        return loader.loadClass(LandAuthority.class.getName());
    }

    private final World world = new World();

    LandAuthorityTest() throws ReflectiveOperationException {
        LandApi.reset();
        LandApi.claim(DIM, 12, 7, STORED, "Testhost");
    }

    private boolean boxes() throws Exception {
        var projects = world.authority.getClassLoader().loadClass(BlueprintProjects.class.getName());
        var boxes = projects.getDeclaredMethod("boxes", World.class, UUID.class, BlockPos.class, BlockPos.class);
        boxes.setAccessible(true);
        return (boolean) boxes.invoke(null, world, LIVE, WAREHOUSE, STAGING);
    }

    private UUID permitOwner(BlockPos max) throws Exception {
        var owner = world.authority.getDeclaredMethod("constructionPermitOwner", World.class, UUID.class, BlockPos.class, BlockPos.class);
        owner.setAccessible(true);
        return (UUID) owner.invoke(null, world, LIVE, ORIGIN, max);
    }

    @Test void uuidMatchStillRequiresOwnerWorkAndUnclaimedPolicyIsUnchanged() {
        LandApi.claim(DIM, 12, 7, LIVE);
        assertTrue(world.allowed(ORIGIN));
        LandApi.claim(DIM, 12, 7, LIVE, "Testhost");
        world.ownerChange = false;
        assertFalse(world.allowed(ORIGIN));
        LandApi.reset();
        assertFalse(world.allowed(ORIGIN));
        world.ownerChange = true;
        assertTrue(world.allowed(ORIGIN));
    }

    @Test void exactOnlineNameResolvesOnlyExplicitWorkAndChecksEachBox() throws Exception {
        assertTrue(world.allowed(ORIGIN));
        for (String method : new String[]{"ownsTitle", "mayEnterCombat", "mayActAutonomously"}) {
            assertEquals(false, world.authority.getMethod(method, World.class, UUID.class, BlockPos.class)
                    .invoke(null, world, LIVE, ORIGIN), method);
        }
        LandApi.claim(DIM, 13, 8, STORED, "Testhost");
        LandApi.claim(DIM, 12, 8, STORED, "Testhost");
        assertTrue(boxes());
        LandApi.claim(DIM, 12, 8, STORED, "Other");
        assertFalse(boxes());
        LandApi.claim(DIM, 12, 8, STORED, "Testhost");
        LandApi.claim(DIM, 13, 8, STORED, "Other");
        assertFalse(boxes());
    }

    @Test void landPermitRequiresOneVerifiedOwnerAcrossAllChunksIncludingInterior() throws Exception {
        var max = ORIGIN.east(24);
        LandApi.claim(DIM, 14, 7, STORED, "Testhost");
        assertNull(permitOwner(max), "unclaimed gap");
        LandApi.claim(DIM, 13, 7, STORED, "Other");
        assertNull(permitOwner(max), "foreign name in gap");
        LandApi.claim(DIM, 13, 7, LIVE, "Testhost");
        assertNull(permitOwner(max), "mixed recorded owners");
        LandApi.claim(DIM, 13, 7, STORED, "Testhost");
        assertEquals(STORED, permitOwner(max));
        world.fake = true;
        assertNull(permitOwner(max));
        world.fake = false;
        LandApi.claim(DIM, 12, 7, LIVE);
        assertEquals(LIVE, permitOwner(ORIGIN));
    }

    @Test void otherCaseWhitespaceMissingNameAndInvalidClaimFailClosed() {
        for (String name : new String[]{"Other", "testhost", "Testhost ", "", null}) {
            LandApi.claim(DIM, 12, 7, STORED, name);
            assertFalse(world.allowed(ORIGIN), name);
        }
        LandApi.claim(DIM, 12, 7, null, "Testhost");
        assertFalse(world.allowed(ORIGIN));
    }

    @Test void fakeDeadOfflineAndOtherDimensionFailEvenWithMatchingUuidOrName() {
        for (UUID owner : new UUID[]{STORED, LIVE}) {
            LandApi.claim(DIM, 12, 7, owner, "Testhost");
            world.fake = true;
            assertFalse(world.allowed(ORIGIN));
            world.fake = false;
            world.alive = false;
            assertFalse(world.allowed(ORIGIN));
            world.alive = true;
            world.online = false;
            assertFalse(world.allowed(ORIGIN));
            world.online = true;
            world.sameWorld = false;
            assertFalse(world.allowed(ORIGIN));
            world.sameWorld = true;
        }
    }

    @Test void matchingNameCannotOverrideWorldWorkOrTransferRestrictions() {
        assertFalse(world.allowed(ORIGIN.withY(320)));
        assertFalse(world.allowed(new BlockPos(30000000, 90, 120)));
        world.fenced = LIVE;
        assertFalse(world.allowed(ORIGIN));
        world.fenced = STORED;
        assertFalse(world.allowed(ORIGIN));
        world.fenced = null;
        world.sealed = true;
        assertFalse(world.allowed(ORIGIN));
        world.sealed = false;
        world.active = false;
        assertFalse(world.allowed(ORIGIN));
        world.active = true;
        world.loaded = false;
        assertFalse(world.allowed(ORIGIN));
        world.loaded = true;
        world.onThread = false;
        assertFalse(world.allowed(ORIGIN));
        world.onThread = true;
        world.ownerChange = false;
        assertFalse(world.allowed(ORIGIN));
    }

    @Test void liveHumanNameClearsForeignTitleForBlueprintAirTravelDespiteUuidDrift() throws Exception {
        var foreign = authority().getDeclaredMethod("hasForeignTitle", World.class, UUID.class, BlockPos.class);
        foreign.setAccessible(true);
        LandApi.claim(DIM, 12, 7, STORED, "Testhost");
        assertFalse((boolean) foreign.invoke(null, world, LIVE, ORIGIN), "matching live name is not foreign");
        assertTrue(LandAuthority.hasForeignTitle(true, STORED, LIVE), "pure UUID overload still foreign");
        LandApi.claim(DIM, 12, 7, STORED, "Other");
        assertTrue((boolean) foreign.invoke(null, world, LIVE, ORIGIN), "other name stays foreign");
        LandApi.claim(DIM, 12, 7, LIVE, "Testhost");
        assertFalse((boolean) foreign.invoke(null, world, LIVE, ORIGIN), "matching UUID is never foreign");
        LandApi.claim(DIM, 12, 7, STORED, "Testhost");
        world.fenced = LIVE;
        assertTrue((boolean) foreign.invoke(null, world, LIVE, ORIGIN), "fenced employer stays foreign");
        world.fenced = null;
        world.sealed = true;
        assertTrue((boolean) foreign.invoke(null, world, LIVE, ORIGIN), "sealed parcel stays foreign");
        world.sealed = false;
    }

    @Test void hostedStartUsesExplicitAuthorityForTheWholeTemplateAndBothContainers() throws Exception {
        Stage3WiringTest.requires("fabric/BlueprintProjects", "direct", "compile", "mayDoExplicitWork", "add");
        Stage3WiringTest.requires("fabric/BlueprintProjects", "add", "boxes");
        Stage3WiringTest.requires("fabric/BlueprintProjects", "boxes", "mayDoExplicitWork", "containerAvailable");
        Stage3WiringTest.requires("fabric/BlueprintProjects", "hostedTick", "constructionPermitOwner", "grant", "frozen");
    }
}
