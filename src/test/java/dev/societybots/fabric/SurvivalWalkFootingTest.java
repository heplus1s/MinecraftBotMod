package dev.societybots.fabric;

import dev.societybots.survival.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import net.minecraft.util.math.*;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.*;
import static org.junit.jupiter.api.Assertions.*;

/** Actual live contact geometry and dispatch, using offline collision boxes rather than a server. */
class SurvivalWalkFootingTest {
    private final BlockPos floor=new BlockPos(-40,70,-229);
    private final Box cube=new Box(0,0,0,1,1,1);

    private Function<BlockPos,List<Box>> surfaces(Map<BlockPos,List<Box>> cells) {
        return p->cells.getOrDefault(p,List.of());
    }
    private Box body(double x,double y,double z) { return new Box(x-.3,y,z-.3,x+.3,y+1.8,z+.3); }

    @Test void verifiedCase1StandKeepsContactAcrossIntegerHeightRounding() {
        var surfaces=surfaces(Map.of(floor,List.of(cube)));
        for(double y:new double[]{71,71.0005,71.005,71.019,70.995}) {
            assertTrue(SurvivalWalk.liveFooting(-39.5,y,-228.5,surfaces),"landing contact at y="+y);
            assertTrue(SurvivalWalk.currentFooting(body(-39.5,y,-228.5),p->true,surfaces),"current contact at y="+y);
        }
    }

    @Test void groundedEdgeAndCornerContactAreDistinctFromSafeLanding() {
        var surfaces=surfaces(Map.of(floor,List.of(cube)));
        for(double z:new double[]{-228.5,-228.01}) {
            assertTrue(SurvivalWalk.currentFooting(body(-39.01,71,z),p->true,surfaces));
            assertFalse(SurvivalWalk.liveFooting(-39.01,71,z,surfaces),"overhang must not become an admissible landing or crossing");
        }
    }

    @Test void fractionalSlabAndStairTopsUseActualCollisionSurfaces() {
        var slab=new Box(0,0,0,1,.5,1);
        var surfaces=surfaces(Map.of(floor,List.of(slab)));
        assertTrue(SurvivalWalk.liveFooting(-39.5,70.505,-228.5,surfaces));
        assertTrue(SurvivalWalk.currentFooting(body(-39.5,70.505,-228.5),p->true,surfaces));
        var stairs=surfaces(Map.of(floor,List.of(slab,new Box(0,.5,.5,1,1,1))));
        assertTrue(SurvivalWalk.currentFooting(body(-39.5,71,-228.5),p->true,stairs));
        assertFalse(SurvivalWalk.liveFooting(-39.5,71,-228.5,stairs));
    }

    @Test void missingFloorVerticalGapAndSideContactCannotSupportFeet() {
        var surfaces=surfaces(Map.of(floor,List.of(cube)));
        assertFalse(SurvivalWalk.currentFooting(body(-39.5,71,-228.5),p->true,p->List.of()));
        for(double y:new double[]{71.021,70.979,72}) {
            assertFalse(SurvivalWalk.liveFooting(-39.5,y,-228.5,surfaces));
            assertFalse(SurvivalWalk.currentFooting(body(-39.5,y,-228.5),p->true,surfaces));
        }
        assertFalse(SurvivalWalk.currentFooting(body(-38.7,71,-228.5),p->true,surfaces),"touching a side is not overlapping a supporting top");
    }

    @Test void contactCannotBypassDeniedSupportOrOccupiedBodyColumns() {
        var surfaces=surfaces(Map.of(floor,List.of(cube)));
        var edge=body(-39.01,71,-228.5);
        assertFalse(SurvivalWalk.currentFooting(edge,p->!p.equals(floor),surfaces));
        assertFalse(SurvivalWalk.currentFooting(edge,p->!p.equals(new BlockPos(-39,71,-229)),surfaces));
        assertFalse(SurvivalWalk.currentFooting(edge,p->!p.equals(new BlockPos(-39,72,-229)),surfaces));
    }

    @Test void case1AsyncRouteCanExecuteLiveContactChecksWithSmallHeightOffsets() throws Exception {
        var origin=new CellPos(-40,71,-229);var goal=origin.add(0,0,-3);
        var cells=new HashMap<CellPos,BlockSnapshot.Cell>();var boxes=new HashMap<BlockPos,List<Box>>();
        for(int x=-1;x<=1;x++) for(int z=-4;z<=1;z++) for(int y=-1;y<=1;y++) {
            var p=origin.add(x,y,z);
            cells.put(p,y<0?BlockSnapshot.Cell.SOLID:BlockSnapshot.Cell.AIR);
            if(y<0) boxes.put(SurvivalWalk.block(p),List.of(cube));
        }
        var budget=new TickBudget();budget.begin(1);
        try(var gateway=new PathGateway()) {
            var plan=gateway.submit(new BlockSnapshot(cells),new PathGateway.Request(origin,goal,512,0),budget).get(5,TimeUnit.SECONDS);
            assertEquals(PathGateway.Status.FOUND,plan.status());assertEquals(3,plan.steps().size());assertTrue(plan.expansions()>0);
            for(var edge:plan.steps()) {
                assertTrue(SurvivalWalk.currentFooting(body(edge.from().x()+.5,71.005,edge.from().z()+.5),p->true,surfaces(boxes)));
                assertTrue(SurvivalWalk.liveFooting(edge.to().x()+.5,edge.to().y(),edge.to().z()+.5,surfaces(boxes)));
                assertTrue(SurvivalWalk.liveFooting((edge.from().x()+edge.to().x()+1)/2d,71.005,
                    (edge.from().z()+edge.to().z()+1)/2d,surfaces(boxes)));
            }
        }
    }

    private ClassNode code() throws Exception {
        var c=new ClassNode();
        try(var in=getClass().getResourceAsStream("/dev/societybots/fabric/SurvivalWalk.class")) {
            assertNotNull(in);new ClassReader(in).accept(c,0);
        }
        return c;
    }
    private MethodNode method(ClassNode c,String name) { return c.methods.stream().filter(m->m.name.equals(name)).findFirst().orElseThrow(); }
    private List<String> calls(MethodNode m) {
        return Arrays.stream(m.instructions.toArray()).filter(i->i instanceof MethodInsnNode).map(i->((MethodInsnNode)i).name).toList();
    }

    @Test void transientContactWaitKeepsReadyPlanAndDoesNotConsumeReplanAttemptsOrRenewClocks() throws Exception {
        var c=code();var wait=method(c,"waitForFooting");
        assertEquals(List.of("stop"),calls(wait));
        assertTrue(Arrays.stream(wait.instructions.toArray()).anyMatch(i->i instanceof FieldInsnNode f && f.name.equals("MOVING")));
        assertFalse(Arrays.stream(wait.instructions.toArray()).anyMatch(i->i.getOpcode()==org.objectweb.asm.Opcodes.PUTFIELD),"wait must retain the ready plan, retry budget and deadlines");
        var tick=calls(method(c,"tick"));
        assertTrue(tick.indexOf("arrived")<tick.indexOf("stalled"));
        assertTrue(tick.indexOf("stalled")<tick.indexOf("waitForFooting"));
        assertTrue(tick.indexOf("currentFooting")<tick.indexOf("waitForFooting"));
        assertTrue(calls(method(c,"arrived")).contains("reachable"),"a live reachable interaction must finish before any footing wait");
        var watch=new ProgressWatch();watch.resume(0,-39.5,71,-228.5);
        for(int tickNo=1;tickNo<120;tickNo++) assertFalse(watch.stalled(tickNo,-39.5,71,-228.5,false,0));
        assertTrue(watch.stalled(120,-39.5,71,-228.5,false,0),"persistent loss of contact remains bounded");
    }

    @Test void liveSupportStillFiltersAuthorityFluidAndUnstableOrHotBlocks() throws Exception {
        var support=method(code(),"supportSurfaces");
        assertTrue(calls(support).containsAll(List.of("allowed","getFluidState","getCollisionShape","getBoundingBoxes")));
        assertTrue(Arrays.stream(support.instructions.toArray()).anyMatch(i->i instanceof TypeInsnNode t && t.desc.endsWith("/FallingBlock")));
        assertTrue(Arrays.stream(support.instructions.toArray()).anyMatch(i->i instanceof FieldInsnNode f && f.name.equals("MAGMA_BLOCK")));
    }
}
