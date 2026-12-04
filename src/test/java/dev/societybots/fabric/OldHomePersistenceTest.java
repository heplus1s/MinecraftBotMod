package dev.societybots.fabric;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.util.math.BlockPos;
class OldHomePersistenceTest {
 @Test void retainsBlockedAndUnsoldOffers() {
  var state=new OldHomeSales();
  for(var reason:new String[]{"NOT_SINGLE_CHUNK","CURRENT_HOME_SHARES_CHUNK","CONTIGUOUS_HOMESTEAD","UNSOLD_PROBABILITY","LISTED","UPGRADE_PENDING"}) {
   var id=UUID.randomUUID(); state.offers.put(id,new OldHomeSales.Offer(id,UUID.randomUUID(),new BlockPos(0,64,0),new BlockPos(15,69,15),0,reason));
  }
  assertEquals(state.offers,OldHomeSales.read(state.writeNbt(new NbtCompound())).offers);
 }
}
