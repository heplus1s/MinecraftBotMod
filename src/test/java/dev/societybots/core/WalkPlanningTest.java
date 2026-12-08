package dev.societybots.core;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static dev.societybots.core.Routes.*;

class WalkPlanningTest {
    private boolean traverse(int unloadedX, int deniedX) {
        Pos current = new Pos(0, 64, 0), goal = new Pos(64, 64, 0);
        for (int legs = 0; legs < 16 && !current.equals(goal); legs++) {
            Pos projected = WalkPlanning.segment(current, goal);
            Pos destination = new Pos(projected.x(), 64 + projected.x() / 8 % 2, 0);
            final Pos start = current;
            View world = new View() {
                public boolean loaded(Pos p) { return p.x() != unloadedX; }
                public boolean permitted(Node n) {
                    Pos p = n.pos();
                    return p.x() >= 0 && p.x() <= 64 && p.z() == 0 && p.y() == 64 + p.x() / 8 % 2
                        && Math.abs(p.x() - start.x()) <= 12 && p.x() != deniedX;
                }
                public List<Arc> observedEdges(Node n) {
                    var edges = new ArrayList<Arc>();
                    for (int dx : new int[]{-1, 1}) {
                        int x = n.pos().x() + dx;
                        edges.add(new Arc(new Node(new Pos(x, 64 + x / 8 % 2, 0), Mode.WALK), 2));
                    }
                    return edges;
                }
            };
            var route = new Routes(world, new Node(start, Mode.WALK), destination, 1024);
            State state;
            do { state = route.step(32); } while (state == State.SEARCHING);
            if (state != State.FOUND) return false;
            current = route.path().get(route.path().size() - 1).pos();
        }
        return current.equals(goal);
    }
    @Test void fullSixtyFourBlockWalkUsesLoadedPermittedSegmentsAcrossSteps() {
        assertTrue(traverse(-100, -100));
        assertFalse(traverse(32, -100));
        assertFalse(traverse(-100, 40));
    }
    @Test void sixtyFourBlocksAreCoveredByBoundedSegmentsIncludingNegativeCoordinates() {
        for (int sign : new int[]{-1, 1}) {
            Pos from = new Pos(0, 64, 0), goal = new Pos(sign * 64, 64, 0);
            assertTrue(WalkPlanning.inRange(from, goal));
            int legs = 0;
            while (!from.equals(goal)) {
                Pos next = WalkPlanning.segment(from, goal);
                assertTrue(WalkPlanning.distance(from, next) <= 8.7);
                assertTrue(WalkPlanning.distance(next, goal) < WalkPlanning.distance(from, goal));
                from = next;
                assertTrue(++legs <= 9);
            }
            assertEquals(8, legs);
        }
        assertFalse(WalkPlanning.inRange(new Pos(0, 0, 0), new Pos(65, 0, 0)));
        assertFalse(WalkPlanning.inRange(new Pos(Integer.MIN_VALUE, 0, 0), new Pos(Integer.MAX_VALUE, 0, 0)));
    }
    private State leg(boolean loaded, boolean permitted) {
        // A staircase that rises and falls by one block, with a guarded middle cell.
        var cells = List.of(new Pos(0,64,0), new Pos(1,65,0), new Pos(2,65,0), new Pos(3,64,0));
        View world = new View() {
            public boolean loaded(Pos p) { return loaded || !p.equals(cells.get(2)); }
            public boolean permitted(Node n) { return permitted || !n.pos().equals(cells.get(2)); }
            public List<Arc> observedEdges(Node n) {
                int i = cells.indexOf(n.pos());
                return i + 1 < cells.size() ? List.of(new Arc(new Node(cells.get(i+1), Mode.WALK), 2)) : List.of();
            }
        };
        var route = new Routes(world, new Node(cells.get(0), Mode.WALK), cells.get(3), 32);
        State state;
        do { state = route.step(4); } while (state == State.SEARCHING);
        return state;
    }
    @Test void stepUpDownWorksAndUnloadedOrDeniedCellsBreakTheRoute() {
        assertEquals(State.FOUND, leg(true, true));
        assertEquals(State.NO_KNOWN_ROUTE, leg(false, true));
        assertEquals(State.NO_KNOWN_ROUTE, leg(true, false));
    }
    @Test void waypointToleranceAcceptsNaturalStepHeightButStillBoundsInteraction() {
        assertTrue(WorkProgress.near(0.8, 64.5, 0.5, 0.5, 65, 0.5));
        assertFalse(WorkProgress.near(1.5, 64, 0.5, 0.5, 64, 0.5));
        assertFalse(WorkProgress.near(0.5, 63, 0.5, 0.5, 64, 0.5));
    }
}
