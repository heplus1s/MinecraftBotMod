package dev.societybots.fabric;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import dev.societybots.core.BotOccupation;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.util.math.BlockPos;
class ManagedPersistenceTest {
 @Test void roundTripAffiliations() {
  var state = new ManagedEmployees.State();
  for (var profession : new BotOccupation.Profession[]{BotOccupation.Profession.HOUSEHOLD_STEWARD, BotOccupation.Profession.OFFICER}) {
   var kind = profession == BotOccupation.Profession.OFFICER ? WorkSites.Kind.HOSTILE_SITE : WorkSites.Kind.DEPOT;
   state.modes.put(UUID.randomUUID(), new ManagedEmployees.Mode(UUID.randomUUID(), UUID.randomUUID(), profession, "pinned site", new WorkSites.Pin(kind, "minecraft:overworld", new BlockPos(12,64,-8), kind == WorkSites.Kind.DEPOT ? 0 : 4)));
  }
  assertEquals(state.modes, ManagedEmployees.State.read(state.writeNbt(new NbtCompound())).modes);
 }
}
