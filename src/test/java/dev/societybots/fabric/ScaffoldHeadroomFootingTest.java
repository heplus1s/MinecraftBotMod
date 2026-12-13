package dev.societybots.fabric;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** Live QA t504u/t506u: open-headroom footing places coarse dirt; no code mount / occupancy trial hacks. */
public class ScaffoldHeadroomFootingTest {
  @Test
  void pillarPathUsesCoarseDirtWithoutMountHacks() throws Exception {
    Path src = Path.of("src/main/java/dev/societybots/fabric/BlueprintProjects.java");
    String text = Files.readString(src, StandardCharsets.UTF_8);
    int tick = text.indexOf("private static void scaffoldTick");
    int ready = text.indexOf("private static boolean ready", tick);
    assertTrue(tick >= 0 && ready > tick);
    String region = text.substring(tick, ready);
    assertTrue(region.contains("boolean headroomOpen="), region);
    assertTrue(region.contains("COARSE_DIRT"), region);
    assertTrue(region.contains("scaffoldFeetRequiresConstructionAllows"), region);
    assertFalse(region.contains("refreshPositionAndAngles"), region);
    assertFalse(region.contains("softOrAirFeet"), region);
  }
}
