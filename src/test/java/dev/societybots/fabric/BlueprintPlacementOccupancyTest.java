package dev.societybots.fabric;

import java.util.List;
import net.minecraft.util.math.Box;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BlueprintPlacementOccupancyTest {
    private final Box target = new Box(1479, 90, 1472, 1480, 91, 1473);

    private record Occupant(Box bounds) {}

    private boolean occupied(List<Occupant> occupants, Occupant placer) {
        return BlueprintProjects.occupiedByOther(
            occupants.stream().filter(entity -> entity.bounds().intersects(target)).toList(), placer);
    }

    @Test void overlappingPlacerDoesNotBlockItsOwnCell() {
        for (Box bounds : List.of(
            new Box(1479.2, 90, 1472.2, 1479.8, 91.8, 1472.8),
            new Box(1478.45, 90, 1472.2, 1479.05, 91.8, 1472.8))) {
            var placer = new Occupant(bounds);
            assertTrue(bounds.intersects(target));
            assertFalse(occupied(List.of(placer), placer));
            assertTrue(occupied(List.of(placer), null), "callers without a placer retain occupancy checks");
        }
    }

    @Test void adjacentPlacerLeavesAnEmptyCellUsable() {
        var placer = new Occupant(new Box(1478.4, 90, 1472.2, 1479, 91.8, 1472.8));
        assertFalse(placer.bounds().intersects(target));
        assertFalse(occupied(List.of(placer), placer));
        assertFalse(occupied(List.of(), null));
    }

    @Test void anotherOccupantStillBlocksEvenWithIdenticalBounds() {
        var placer = new Occupant(new Box(1479.2, 90, 1472.2, 1479.8, 91.8, 1472.8));
        var other = new Occupant(placer.bounds());
        assertEquals(placer, other);
        assertNotSame(placer, other);
        assertTrue(occupied(List.of(placer, other), placer));
        assertTrue(occupied(List.of(other), placer));
    }
}
