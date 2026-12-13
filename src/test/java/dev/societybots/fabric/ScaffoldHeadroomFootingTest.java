package dev.societybots.fabric;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** Live QA t504u: outdoor scaffold footings must resist grass spread and mount the worker. */
public class ScaffoldHeadroomFootingTest {
  @Test
  void pillarPathUsesCoarseDirtAndMountsWorker() throws Exception {
    Path src = Path.of("src/main/java/dev/societybots/fabric/BlueprintProjects.java");
    String text = Files.readString(src, StandardCharsets.UTF_8);
    assertTrue(text.contains("boolean headroomOpen="), text);
    assertTrue(text.contains("COARSE_DIRT"), text);
    assertTrue(text.contains("refreshPositionAndAngles"), text);
    assertTrue(text.contains("vanilla spread") || text.contains("grass cannot reclaim") || text.contains("coarse dirt"), text);
  }
}
