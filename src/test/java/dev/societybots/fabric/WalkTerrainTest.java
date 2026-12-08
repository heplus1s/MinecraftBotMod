package dev.societybots.fabric;

import java.util.*;
import net.minecraft.util.shape.VoxelShapes;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.*;
import static org.junit.jupiter.api.Assertions.*;

/** Geometry and adapter checks without bootstrapping a Minecraft world or registry. */
class WalkTerrainTest {
    @Test void generatedPathsCarryVanillaWalkableNodeMetadata() throws Exception {
        var instructions = code("militia/LightUnitEntity").methods.stream().filter(m -> m.name.equals("walkPath"))
            .findFirst().orElseThrow().instructions.toArray();
        assertTrue(Arrays.stream(instructions).anyMatch(i -> i instanceof FieldInsnNode field
            && field.owner.endsWith("/PathNodeType") && field.name.equals("WALKABLE")));
        assertTrue(Arrays.stream(instructions).anyMatch(i -> i instanceof FieldInsnNode field
            && field.owner.endsWith("/PathNode") && field.name.equals("type") && field.getOpcode() == org.objectweb.asm.Opcodes.PUTFIELD));
    }
    @Test void realSurfaceHeightBoundsSlabToBlockTransitions() {
        assertTrue(WalkTerrain.stepHeight(64, 65));
        assertTrue(WalkTerrain.stepHeight(65, 64));
        assertTrue(WalkTerrain.stepHeight(64.5, 65));
        assertFalse(WalkTerrain.stepHeight(63.5, 65));
        assertFalse(WalkTerrain.stepHeight(65, 63.5));
        assertFalse(WalkTerrain.stepHeight(Double.NEGATIVE_INFINITY, 64));
    }
    private ClassNode code(String path) throws Exception {
        var cls = new ClassNode();
        try (var input = getClass().getResourceAsStream("/dev/societybots/" + path + ".class")) {
            new ClassReader(input).accept(cls, 0);
        }
        return cls;
    }
    private List<MethodInsnNode> calls(ClassNode cls, String method) {
        return cls.methods.stream().filter(m -> m.name.equals(method)).flatMap(m -> Arrays.stream(m.instructions.toArray()))
            .filter(i -> i instanceof MethodInsnNode).map(i -> (MethodInsnNode)i).toList();
    }
    @Test void collisionFreeVegetationAndThinSnowPassButSolidGeometryDoesNot() {
        assertTrue(WalkTerrain.passableShape(false, VoxelShapes.empty()));
        assertFalse(WalkTerrain.passableShape(false, VoxelShapes.fullCube()));
        assertTrue(WalkTerrain.passableShape(true, VoxelShapes.empty())); // one snow layer
        assertTrue(WalkTerrain.passableShape(true, VoxelShapes.cuboid(0, 0, 0, 1, 0.125, 1)));
        assertFalse(WalkTerrain.passableShape(true, VoxelShapes.cuboid(0, 0, 0, 1, 0.25, 1)));
        assertFalse(WalkTerrain.passableShape(false, VoxelShapes.cuboid(0, 0, 0, 1, 0.125, 1)));
    }
    @Test void stairsAndSlabsSupportWalkingButEmptyAndFenceShapesDoNot() {
        var slab = VoxelShapes.cuboid(0, 0, 0, 1, 0.5, 1);
        var stair = VoxelShapes.union(slab, VoxelShapes.cuboid(0, 0.5, 0.5, 1, 1, 1));
        assertTrue(WalkTerrain.supportShape(VoxelShapes.fullCube()));
        assertTrue(WalkTerrain.supportShape(slab));
        assertTrue(WalkTerrain.supportShape(stair));
        assertFalse(WalkTerrain.supportShape(VoxelShapes.empty()));
        assertFalse(WalkTerrain.supportShape(VoxelShapes.cuboid(0.25, 0, 0.25, 0.75, 1.5, 0.75)));
    }
    @Test void bothActorsUseSameGeometryAndAllHazardsRemainExplicitlyRejected() throws Exception {
        var terrain = code("fabric/WalkTerrain");
        var hazards = terrain.methods.stream().filter(m -> m.name.equals("hazardous")).findFirst().orElseThrow();
        var fields = Arrays.stream(hazards.instructions.toArray()).filter(i -> i instanceof FieldInsnNode)
            .map(i -> ((FieldInsnNode)i).name).toList();
        assertTrue(fields.containsAll(List.of("FIRE", "SOUL_FIRE", "CACTUS", "SWEET_BERRY_BUSH", "POWDER_SNOW",
            "FARMLAND", "MAGMA_BLOCK", "ICE", "PACKED_ICE", "BLUE_ICE", "CAMPFIRE", "SOUL_CAMPFIRE")));
        assertTrue(calls(terrain, "hazardous").stream().anyMatch(c -> c.name.equals("getFluidState")));
        for (String method : List.of("passable", "support")) {
            assertTrue(calls(terrain, method).stream().anyMatch(c -> c.name.equals("hazardous")));
            assertTrue(calls(terrain, method).stream().anyMatch(c -> c.name.equals("getCollisionShape")));
            assertFalse(calls(terrain, method).stream().anyMatch(c -> c.name.equals("isAir")));
        }
        for (String[] actor : new String[][]{{"fabric/WorkWalk", "standable"}, {"militia/LightUnitPopulation", "safeGround"}})
            assertTrue(calls(code(actor[0]), actor[1]).stream().anyMatch(c -> c.owner.endsWith("/WalkTerrain") && c.name.equals("standable")));
        assertTrue(calls(code("fabric/WorkWalk"), "standable").stream().anyMatch(c -> c.name.equals("mayTraverse")));
        assertTrue(calls(code("militia/LightUnitEntity"), "walkPath").stream().anyMatch(c -> c.owner.endsWith("/Routes") && c.name.equals("step")));
    }
    @Test void loadedChecksPrecedeEveryTerrainRead() throws Exception {
        var terrain = code("fabric/WalkTerrain");
        for (String name : List.of("standable", "clear")) {
            var instructions = terrain.methods.stream().filter(m -> m.name.equals(name)).findFirst().orElseThrow().instructions.toArray();
            int loaded = 0;
            for (var insn : instructions) if (insn instanceof MethodInsnNode call) {
                if (call.name.equals("loaded")) loaded++;
                if (call.name.equals("getBlockState")) assertTrue(loaded >= (name.equals("standable") ? 3 : 1));
            }
        }
    }
}
