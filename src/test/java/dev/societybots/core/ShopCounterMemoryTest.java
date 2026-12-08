package dev.societybots.core;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ShopCounterMemoryTest {
    private ShopCounterMemory.Site site(UUID id, String dim, int x, int y, int z) {
        return new ShopCounterMemory.Site(id, dim, x, y, z);
    }
    @Test void counterObservationIncludes48BlockBoundaryAndRejectsBeyondItInThreeDimensions() {
        assertTrue(ShopCounterMemory.withinRange(48,0,0));
        assertTrue(ShopCounterMemory.withinRange(0,-48,0));
        assertTrue(ShopCounterMemory.withinRange(0,0,-48));
        assertFalse(ShopCounterMemory.withinRange(48,.01,0));
        assertFalse(ShopCounterMemory.withinRange(34,0,34));
        assertFalse(ShopCounterMemory.withinRange(Double.NaN,0,0));
        var memory = new ShopCounterMemory();
        var boundary=site(UUID.randomUUID(),"overworld",48,64,0);
        memory.observe(boundary,.5,64,.5);
        memory.observe(site(UUID.randomUUID(),"overworld",49,64,0),.5,64,.5);
        assertEquals(java.util.List.of(boundary),memory.recalled("overworld",.5,64,.5));
    }
    @Test void recalledCounterSurvivesWalkingAwayAndIsDimensionScopedAndRemovable() {
        var memory=new ShopCounterMemory();
        var counter=site(UUID.randomUUID(),"overworld",30,70,0);
        memory.observe(counter,.5,64,.5);
        assertEquals(1,memory.recalled("overworld",100,90,100).size());
        assertTrue(memory.recalled("nether",0,64,0).isEmpty());
        memory.forget(counter.marker());
        assertTrue(memory.recalled("overworld",0,64,0).isEmpty());
    }
    @Test void counterHeightProvidesApproachesForBothUphillAndDownhillVisitors() {
        var uphill=ShopCounterMemory.approaches(30,70,0);
        assertTrue(uphill.contains(new ShopCounterMemory.Stand(31,70,0))); // visitor at Y64
        assertTrue(uphill.contains(new ShopCounterMemory.Stand(30,69,1))); // adjacent stair/slab floor
        var downhill=ShopCounterMemory.approaches(30,58,0);
        assertTrue(downhill.contains(new ShopCounterMemory.Stand(29,58,0))); // visitor at Y64
        assertEquals(84,uphill.size());
        assertEquals(84,uphill.stream().distinct().count());
    }
    @Test void rememberedUphillCounterConnectsThroughLoadedOneBlockSteps() {
        var target=ShopCounterMemory.approaches(31,70,0).stream()
                .filter(s -> s.x()==30 && s.y()==70 && s.z()==0).findFirst().orElseThrow();
        for (int denied : new int[]{-1,15}) {
            var from=new Routes.Pos(0,64,0);
            var goal=new Routes.Pos(target.x(),target.y(),target.z());
            assertTrue(WalkPlanning.inRange(from,goal));
            var view=new Routes.View() {
                public boolean loaded(Routes.Pos p) { return p.x()!=denied; }
                public boolean permitted(Routes.Node n) { var p=n.pos(); return p.x()>=0 && p.x()<=30 && p.z()==0 && p.y()==64+p.x()/5; }
                public java.util.List<Routes.Arc> observedEdges(Routes.Node n) {
                    int x=n.pos().x()+1;
                    return x<=30 ? java.util.List.of(new Routes.Arc(new Routes.Node(new Routes.Pos(x,64+x/5,0),Routes.Mode.WALK),2))
                            : java.util.List.of();
                }
            };
            var route=new Routes(view,new Routes.Node(from,Routes.Mode.WALK),goal,128);
            Routes.State state;
            do { state=route.step(8); } while (state==Routes.State.SEARCHING);
            assertEquals(denied<0 ? Routes.State.FOUND : Routes.State.NO_KNOWN_ROUTE,state);
            if (state==Routes.State.FOUND) assertEquals(goal,route.path().get(route.path().size()-1).pos());
        }
    }

    @Test void memoryIsBoundedUpdatesSameMarkerAndReturnsNearestFirst() {
        var memory=new ShopCounterMemory();
        for (int x=0;x<20;x++) memory.observe(site(new UUID(0,x),"overworld",x,64,0),.5,64,.5);
        assertEquals(16,memory.recalled("overworld",.5,64,.5).size());
        assertEquals(4,memory.recalled("overworld",.5,64,.5).get(0).x());
        memory.observe(site(new UUID(0,4),"overworld",1,65,0),.5,64,.5);
        assertEquals(16,memory.recalled("overworld",.5,64,.5).size());
        assertEquals(1,memory.recalled("overworld",.5,64,.5).get(0).x());
    }
}
