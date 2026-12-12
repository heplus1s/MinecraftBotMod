package dev.societybots.fabric;

import dev.jdguo.land.api.LandApi;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import net.fabricmc.loader.impl.transformer.PackageAccessFixer;
import net.minecraft.Bootstrap;
import net.minecraft.SharedConstants;
import net.minecraft.block.BedBlock;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.enums.BedPart;
import net.minecraft.fluid.FluidState;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.BlockView;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;

class LordResidenceTest {
    // Yarn splits vanilla packages. Apply Fabric's normal access fix in an isolated loader so
    // real bed states, collision shapes and NBT work without starting a server or changing other tests.
    @TestFactory
    @SuppressWarnings("unchecked")
    List<DynamicTest> residenceChecks() throws Exception {
        var loader = new ClassLoader(getClass().getClassLoader()) {
            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (!name.startsWith("net.minecraft.") && !name.startsWith("dev.societybots.")
                        && !name.startsWith("dev.jdguo.land.api.")) {
                    return super.loadClass(name, resolve);
                }
                Class<?> known = findLoadedClass(name);
                if (known != null) return known;
                try (var in = getResourceAsStream(name.replace('.', '/') + ".class")) {
                    if (in == null) throw new ClassNotFoundException(name);
                    byte[] bytes = in.readAllBytes();
                    if (name.startsWith("net.minecraft.")) {
                        var writer = new ClassWriter(0);
                        new ClassReader(bytes).accept(new PackageAccessFixer(Opcodes.ASM9, writer), 0);
                        bytes = writer.toByteArray();
                    }
                    return defineClass(name, bytes, 0, bytes.length);
                } catch (IOException e) {
                    throw new ClassNotFoundException(name, e);
                }
            }
        };
        var out = System.out;
        var err = System.err;
        try {
            return (List<DynamicTest>) loader.loadClass(Shelter.class.getName()).getMethod("cases").invoke(null);
        } finally {
            System.setOut(out);
            System.setErr(err);
        }
    }

    public static class Shelter implements BlockView {
        public static List<DynamicTest> cases() {
            SharedConstants.createGameVersion();
            Bootstrap.initialize();
            return List.of(
                dynamicTest("owned claim without purchase qualifies and survives reload", () -> new Shelter().completed()),
                dynamicTest("UUID title retains owner work permission even without a name", () -> new Shelter().uuidTitle()),
                dynamicTest("exact live name verifies a covered bed despite UUID drift", () -> new Shelter().nameTitle()),
                dynamicTest("foreign and case-different names fail at the focus", () -> new Shelter().foreignName()),
                dynamicTest("unclaimed and unreadable titles cannot qualify by name", () -> new Shelter().missingTitle()),
                dynamicTest("claim without ownerName accessor remains UUID-only", () -> new Shelter().legacyClaim()),
                dynamicTest("name match on one chunk cannot qualify a foreign bed half", () -> new Shelter().splitClaim()),
                dynamicTest("name match still requires a bed and a valid epoch", () -> new Shelter().nameWithoutBed()),
                dynamicTest("a bedless name-matched claim permits the hosted plains house", () -> new Shelter().houseSite()),
                dynamicTest("unowned focus cannot register", () -> new Shelter().unowned()),
                dynamicTest("foreign half across chunk boundary fails", () -> new Shelter().crossBorder()),
                dynamicTest("no bed or incomplete bed fails", () -> new Shelter().noBed()),
                dynamicTest("open sky or transparent cover fails", () -> new Shelter().noRoof()),
                dynamicTest("lost title, missing witness or changed roof revokes qualification", () -> new Shelter().recheck()),
                dynamicTest("failed update preserves the previous home", () -> new Shelter().update())
            );
        }

        final UUID owner = new UUID(0, 503);
        final UUID oldId = new UUID(0, 502);
        static final String DIMENSION = "minecraft:overworld";
        final BlockPos foot = new BlockPos(200, 64, 120);
        final Map<BlockPos, BlockState> blocks = new HashMap<>();
        final VillageSettlements state = VillageSettlements.read(new NbtCompound());
        final VillageSettlements.ResidenceSite site = new VillageSettlements.ResidenceSite(this,
            p -> p.getZ() >= 112, (id, p) -> owner.equals(id) && (p.getX() >> 4) == 12 && (p.getZ() >> 4) == 7);

        Shelter() {
            LandApi.reset();
            build(foot);
        }

        VillageSettlements.ResidenceSite claimSite(String humanName, BooleanSupplier ownerWork) {
            return new VillageSettlements.ResidenceSite(this, site.loaded(), (id, pos) ->
                LandAuthority.claimAt(null, DIMENSION, pos).allowsResidence(id, ownerWork, () -> humanName));
        }

        void uuidTitle() {
            LandApi.claim(DIMENSION, 12, 7, owner);
            var allowed = claimSite(null, () -> true);
            assertTrue(state.verifyResidence(allowed, owner, foot, 0).success());
            assertTrue(state.lordResidence(allowed, owner));
            LandApi.claim(DIMENSION, 12, 7, owner, "River");
            assertFalse(state.lordResidence(claimSite("River", () -> false), owner));
        }

        void nameTitle() {
            LandApi.claim(DIMENSION, 12, 7, oldId, "River");
            var live = claimSite("River", () -> fail("UUID-only work check on a name match"));
            var result = state.verifyResidence(live, owner, foot.south(), 0);
            assertTrue(result.success(), result.message());
            var saved = state.writeNbt(new NbtCompound());
            assertEquals(owner, saved.getList("homes", 10).getCompound(0).getUuid("resident"));
            var loaded = VillageSettlements.read(saved);
            assertTrue(loaded.lordResidence(live, owner));
            assertFalse(loaded.lordResidence(claimSite(null, () -> true), owner));
            assertTrue(LandAuthority.hasForeignTitle(true, oldId, owner));
            LandApi.claim(DIMENSION, 12, 7, oldId, "Brook");
            assertFalse(loaded.lordResidence(live, owner));
        }

        void foreignName() {
            var live = claimSite("River", () -> true);
            for (String name : List.of("Brook", "river", "River ", "")) {
                LandApi.claim(DIMENSION, 12, 7, oldId, name);
                var result = state.verifyResidence(live, owner, foot, 0);
                assertFalse(result.success());
                assertTrue(result.message().contains("领地"), result.message());
            }
            assertFalse(state.isDirty());
        }

        void missingTitle() {
            var live = claimSite("River", () -> true);
            assertFalse(state.verifyResidence(live, owner, foot, 0).success());
            LandApi.claim(DIMENSION, 12, 7, null, "River");
            assertFalse(state.verifyResidence(live, owner, foot, 0).success());
            LandApi.claim(DIMENSION, 12, 7, oldId);
            assertFalse(state.verifyResidence(live, owner, foot, 0).success());
            assertFalse(state.isDirty());
        }

        void legacyClaim() {
            record LegacyClaim(UUID owner) {}
            var title = new LandAuthority.Title(true, oldId, new LegacyClaim(oldId));
            assertTrue(title.allowsResidence(oldId, () -> true, () -> fail("UUID match needs no name")));
            assertFalse(title.allowsResidence(owner, () -> true, () -> "River"));
        }

        void splitClaim() {
            LandApi.claim(DIMENSION, 12, 7, oldId, "River");
            LandApi.claim(DIMENSION, 13, 7, new UUID(0, 504), "Brook");
            blocks.clear();
            build(foot.east(7));
            var result = state.verifyResidence(claimSite("River", () -> false), owner, foot.east(7), 0);
            assertFalse(result.success());
            assertTrue(result.message().contains("整张床"), result.message());
            assertFalse(state.isDirty());
        }

        void nameWithoutBed() {
            LandApi.claim(DIMENSION, 12, 7, oldId, "River");
            var live = claimSite("River", () -> false);
            assertFalse(state.verifyResidence(live, owner, foot, -1).success());
            blocks.clear();
            var result = state.verifyResidence(live, owner, foot, 0);
            assertFalse(result.success());
            assertTrue(result.message().contains("完整的床"), result.message());
            assertFalse(state.isDirty());
        }

        void houseSite() throws Exception {
            var world = new LandAuthorityTest.World();
            var origin = LandAuthorityTest.ORIGIN;
            LandApi.claim(DIMENSION, 12, 7, LandAuthorityTest.STORED, "Testhost");
            blocks.clear();
            var result = state.verifyResidence(claimSite("Testhost", () -> false), world.getUuid(), origin, 0);
            assertTrue(result.message().contains("完整的床"), result.message());

            String id = "plains_house";
            try (var input = getClass().getResourceAsStream("/data/minecraft/structures/village/plains/houses/plains_small_house_1.nbt")) {
                var house = BlueprintCatalog.read(id, "平原民居", input);
                var catalog = Map.of(id, house);
                var modules = List.of(new BlueprintCatalog.Module(id, 0, 0, 0, 0, "original"));
                var cells = BlueprintProjects.compile(catalog, modules, origin, world::allowed);
                assertFalse(cells.isEmpty());
                LandApi.claim(DIMENSION, 12, 7, LandAuthorityTest.STORED, "Other");
                var denied = assertThrows(IllegalArgumentException.class,
                        () -> BlueprintProjects.compile(catalog, modules, origin, world::allowed));
                assertEquals("地块未加载或超出雇主领地：200, 90, 120", denied.getMessage());
            }
        }

        void build(BlockPos base) {
            var bed = Blocks.WHITE_BED.getDefaultState().with(BedBlock.FACING, Direction.EAST);
            blocks.put(base, bed.with(BedBlock.PART, BedPart.FOOT));
            blocks.put(base.east(), bed.with(BedBlock.PART, BedPart.HEAD));
            blocks.put(base.up(3), Blocks.OAK_PLANKS.getDefaultState());
            blocks.put(base.east().up(3), Blocks.OAK_PLANKS.getDefaultState());
        }

        void completed() {
            blocks.put(foot.north(), Blocks.CHEST.getDefaultState());
            var result = state.verifyResidence(site, owner, foot.south(), 7);
            assertTrue(result.success(), result.message());
            assertTrue(state.isDirty());
            assertTrue(state.lordResidence(site, owner));
            var saved = state.writeNbt(new NbtCompound());
            var home = saved.getList("homes", 10).getCompound(0);
            assertEquals(owner, home.getUuid("permit"));
            assertEquals(owner, home.getUuid("resident"));
            assertEquals(foot.asLong(), home.getLong("origin"));
            assertEquals(1, home.getInt("tier"));
            assertEquals(7, home.getLong("territoryEpoch"));
            assertEquals(4, home.getList("cells", 10).size());
            assertEquals(4, home.getInt("next"));
            assertEquals(4, saved.getList("witnesses", 10).size());
            var loaded = VillageSettlements.read(saved);
            assertTrue(loaded.lordResidence(site, owner));
            blocks.put(foot, blocks.get(foot).with(BedBlock.OCCUPIED, true));
            assertTrue(loaded.lordResidence(site, owner));
            blocks.remove(foot.east());
            assertFalse(loaded.lordResidence(site, owner));
        }

        void rejects(BlockPos focus, String reason) {
            var result = state.verifyResidence(site, owner, focus, 7);
            assertFalse(result.success());
            assertTrue(result.message().contains(reason), result.message());
            assertFalse(state.isDirty());
            var saved = state.writeNbt(new NbtCompound());
            assertTrue(saved.getList("homes", 10).isEmpty());
            assertTrue(saved.getList("witnesses", 10).isEmpty());
            assertFalse(state.lordResidence(site, owner));
        }

        void unowned() {
            rejects(foot.east(8), "领地");
            rejects(foot.north(9), "未加载");
        }

        void crossBorder() {
            blocks.clear();
            build(foot.east(7));
            rejects(foot.east(7), "整张床");
        }

        void noBed() {
            blocks.remove(foot);
            rejects(foot, "完整的床");
            blocks.remove(foot.east());
            rejects(foot, "完整的床");
        }

        void noRoof() {
            blocks.remove(foot.up(3));
            rejects(foot, "屋顶");
            blocks.put(foot.up(3), Blocks.GLASS.getDefaultState());
            rejects(foot, "屋顶");
            blocks.put(foot.up(7), Blocks.STONE.getDefaultState());
            rejects(foot, "屋顶");
        }

        void recheck() {
            assertTrue(state.verifyResidence(site, owner, foot.east(), 7).success());
            var saved = state.writeNbt(new NbtCompound());
            var home = saved.getList("homes", 10).getCompound(0);
            home.putString("template", "existing_blueprint");
            home.putInt("tier", 2);
            assertTrue(VillageSettlements.read(saved).lordResidence(site, owner));
            home.putLong("origin", foot.east(8).asLong());
            assertFalse(VillageSettlements.read(saved).lordResidence(site, owner));
            home.putLong("origin", foot.asLong());
            saved.getList("witnesses", 10).remove(0);
            assertFalse(VillageSettlements.read(saved).lordResidence(site, owner));
            var transferred = new VillageSettlements.ResidenceSite(this, site.loaded(),
                (id, p) -> site.owned().test(id, p) && !p.equals(foot.east().up(3)));
            assertFalse(state.lordResidence(transferred, owner));
            blocks.remove(foot.up(3));
            assertFalse(state.lordResidence(site, owner));
        }

        void update() {
            assertTrue(state.verifyResidence(site, owner, foot, 7).success());
            var saved = state.writeNbt(new NbtCompound());
            assertFalse(state.verifyResidence(site, owner, foot.east(8), 8).success());
            assertEquals(saved, state.writeNbt(new NbtCompound()));
            blocks.put(foot.up(3), Blocks.STONE.getDefaultState());
            assertTrue(state.verifyResidence(site, owner, foot, 8).success());
            assertTrue(state.lordResidence(site, owner));
            assertEquals(1, state.writeNbt(new NbtCompound()).getList("homes", 10).size());
        }

        @Override public int getHeight() { return 384; }
        @Override public int getBottomY() { return -64; }
        @Override public BlockEntity getBlockEntity(BlockPos pos) { return null; }
        @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
        @Override public BlockState getBlockState(BlockPos pos) {
            assertTrue(site.loaded().test(pos), "unloaded block read");
            return blocks.getOrDefault(pos, Blocks.AIR.getDefaultState());
        }
    }
}
