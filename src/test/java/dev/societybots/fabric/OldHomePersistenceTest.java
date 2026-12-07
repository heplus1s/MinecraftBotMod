package dev.societybots.fabric;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.util.math.BlockPos;
class OldHomePersistenceTest {
 @Test void retainsBlockedAndUnsoldOffers() {
  var state=new OldHomeSales();
  for(var reason:new String[]{"NOT_SINGLE_CHUNK","NOT_LOW_LEVEL","CURRENT_HOME_SHARES_CHUNK","CONTIGUOUS_HOMESTEAD","UNSOLD_PROBABILITY","LISTED","UPGRADE_PENDING","LAND_FAILED_REFUNDED","REFUND_PENDING","SETTLEMENT_INVALID"}) {
   var id=UUID.randomUUID(); state.offers.put(id,new OldHomeSales.Offer(id,UUID.randomUUID(),new BlockPos(0,64,0),new BlockPos(15,69,15),0,reason));
  }
  assertEquals(state.offers,OldHomeSales.read(state.writeNbt(new NbtCompound())).offers);
 }
 @Test void retainsBuyerPriceAndPendingRefundWithoutChangingOffer() {
  var state=new OldHomeSales();var id=UUID.randomUUID();
  var offer=new OldHomeSales.Offer(id,UUID.randomUUID(),new BlockPos(0,64,0),new BlockPos(15,69,15),1,"LISTED");
  state.offers.put(id,offer);
  for(var phase:OldHomeSettlement.Phase.values()) {
   state.payments.put(id,new OldHomeSettlement.Payment(UUID.randomUUID(),java.math.BigInteger.valueOf(47),phase));
   var restored=OldHomeSales.read(state.writeNbt(new NbtCompound()));
   assertEquals(state.payments,restored.payments);assertEquals(offer,restored.offers.get(id));
  }
 }
}
