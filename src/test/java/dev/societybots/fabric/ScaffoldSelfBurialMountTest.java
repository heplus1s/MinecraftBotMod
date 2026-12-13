package dev.societybots.fabric;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import org.junit.jupiter.api.Test;

class ScaffoldSelfBurialMountTest {
    @Test void openHeadroomPlacementLiftsFeetOntoNewFooting() throws Exception {
        var source = Files.readString(Path.of("src/main/java/dev/societybots/fabric/BlueprintProjects.java"))
            .replaceAll("\\s+", "");
        int start = source.indexOf("publicbooleanpillar(){", source.indexOf("privatestaticvoidscaffoldTick("));
        int end = source.indexOf("publicbooleantearLast(){", start);
        assertTrue(start >= 0 && end > start);
        var pillar = source.substring(start, end);
        assertTrue(pillar.contains("booleanheadroomOpen=world.getBlockState(root.up()).isAir()"
            + "&&world.getBlockState(root.up(2)).isAir();"));
        assertTrue(pillar.contains("if(!convertSoft&&!headroomOpen){worker.getJumpControl().setActive();"));
        assertTrue(pillar.contains("if(!convertSoft&&headroomOpen&&!worker.isOnGround())returnfalse;"));

        String mount = "scaffoldMountOntoFooting(worker,root);";
        assertTrue(pillar.contains("if(world.setBlockState(root,Blocks.COARSE_DIRT.getDefaultState(),3)){" + mount),
            "Both air placement and soft conversion must lift the worker immediately on success");
        assertEquals(pillar.indexOf(mount), pillar.lastIndexOf(mount), "No mount before placement");
        int helper = source.indexOf("voidscaffoldMountOntoFooting(");
        assertTrue(helper >= 0);
        var lift = source.substring(helper, source.indexOf("}", helper));
        assertTrue(lift.contains("if(worker.getY()<root.getY()+1.0){"
            + "worker.setPosition(Vec3d.ofBottomCenter(root.up()));worker.setOnGround(true);"));

        // GaoYuan's feet were inside the new coarse dirt at Y=82 in t508u.
        var feet = new Vec3d(205.0121372524905, 82.0, 125.33914004593115);
        var root = BlockPos.ofFloored(feet);
        var top = Vec3d.ofBottomCenter(root.up());
        assertTrue(new Box(root).contains(feet));
        assertEquals(83.0, top.y);
        assertFalse(new Box(root).contains(top));
        var debt = new ArrayDeque<BlockPos>();
        debt.addLast(root);
        assertTrue(BlueprintProjects.ownsScaffoldFooting(root.up(), BlockPos.ofFloored(top), debt));
    }
}
