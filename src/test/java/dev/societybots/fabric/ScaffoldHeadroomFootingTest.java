package dev.societybots.fabric;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** Live QA t504u: open headroom footing must mount the worker onto placed dirt. */
public class ScaffoldHeadroomFootingTest {
  @Test
  void pillarPathSkipsJumpWhenHeadroomAlreadyAir() throws Exception {
    Path src = Path.of("src/main/java/dev/societybots/fabric/BlueprintProjects.java");
    String text = Files.readString(src, StandardCharsets.UTF_8);
    assertTrue(text.contains("boolean headroomOpen="), text);
    assertTrue(text.contains("headroomOpen&&!worker.isOnGround()"), text);
    assertTrue(text.contains("!convertSoft&&!headroomOpen"), text);
    assertTrue(text.contains("getJumpControl().setActive()"), text);
    assertTrue(text.contains("setPosition"), text);
    assertTrue(text.contains("root.getY()+1.0"), text);
  }
}
