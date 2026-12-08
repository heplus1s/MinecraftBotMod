package dev.societybots.militia;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Properties;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class LightUnitPopulation {
   private static final Logger LOG = LoggerFactory.getLogger("SocietyBotsLightPopulation");
   private static LightUnitPopulation.Limits limits = new LightUnitPopulation.Limits(24, 128, 4);

   private LightUnitPopulation() {
   }

   static void install() {
      ServerLifecycleEvents.SERVER_STARTING.register(var0 -> loadLimits());
      // Creation is exclusively through the two OP-checked LightAdminSpawn entrances.
      CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) -> dispatcher.register(LightAdminSpawn.command()));
   }

   private static void loadLimits() {
      Path var0 = FabricLoader.getInstance().getConfigDir().resolve("societybots-light-units.properties");
      Properties var1 = new Properties();

      try {
         if (Files.notExists(var0)) {
            Files.writeString(var0, "freeCivilianCap=24\nlivingUnitCap=128\nlocalUnitCap=4\n", StandardOpenOption.CREATE_NEW);
         }

         try (BufferedReader var4 = Files.newBufferedReader(var0)) {
            var1.load(var4);
         }

         limits = new LightUnitPopulation.Limits(
            number(var1, "freeCivilianCap", 24, 4096), number(var1, "livingUnitCap", 128, 4096), number(var1, "localUnitCap", 4, 64)
         );
      } catch (RuntimeException | IOException var13) {
         limits = new LightUnitPopulation.Limits(0, 128, 4);
         LOG.warn("轻量单位生成已停用，无法读取人口上限", (Throwable)var13);
      }
   }

   private static int number(Properties var0, String var1, int var2, int var3) {
      return Math.max(0, Math.min(var3, Integer.parseInt(var0.getProperty(var1, Integer.toString(var2)).strip())));
   }

   static boolean permits(LightUnitLedger var0, boolean var1) {
      var var2 = var0.entries();
      return var2.size() < limits.total
         && (!var1 || var2.stream().filter(var0x -> var0x.campaign().status() == LightUnitRecord.Status.FREE_CIVILIAN).count() < limits.free);
   }

   static boolean safeGround(ServerWorld var0, BlockPos var1) {
      return dev.societybots.fabric.WalkTerrain.standable(var0, var1);
   }

   private record Limits(int free, int total, int local) {
   }
}
