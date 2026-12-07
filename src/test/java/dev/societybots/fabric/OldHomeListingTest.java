package dev.societybots.fabric;

import java.util.*;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OldHomeListingTest {
    final UUID owner=UUID.randomUUID();
    UUID remember(OldHomeSales state) {
        return state.remember(owner,0,List.of(new BlueprintCatalog.Cell(new BlockPos(0,64,0),null),
            new BlueprintCatalog.Cell(new BlockPos(15,68,15),null)));
    }
    @Test void completedNewMainAndRememberedIndependentOldChunkCanBeListedManuallyAfterRestart() {
        var state=new OldHomeSales(); var id=remember(state);
        assertEquals(id,remember(state)); assertEquals(1,state.offers.size());
        assertEquals(0,state.evaluate(owner,false,o->"OK",true,()->true));
        assertEquals("UPGRADE_PENDING",state.offers.get(id).status());
        state=OldHomeSales.read(state.writeNbt(new NbtCompound()));
        assertEquals(1,state.evaluate(owner,true,o->OldHomeSales.footprintEligibility(o,true,false),true,()->false));
        assertEquals("LISTED",state.offers.get(id).status());
    }
    @Test void manualReevaluationBypassesOnlyProbabilityAndOnlyForOwner() {
        var state=new OldHomeSales(); var id=remember(state);
        assertEquals(0,state.evaluate(owner,true,o->"OK",false,()->false));
        assertEquals("UNSOLD_PROBABILITY",state.offers.get(id).status());
        assertEquals(0,state.evaluate(UUID.randomUUID(),true,o->"OK",true,()->true));
        assertEquals("UNSOLD_PROBABILITY",state.offers.get(id).status());
        assertEquals(0,state.evaluate(owner,true,o->"CONTIGUOUS_HOMESTEAD",true,()->true));
        assertEquals("CONTIGUOUS_HOMESTEAD",state.offers.get(id).status());
        assertEquals(1,state.evaluate(owner,true,o->"OK",true,()->false));
    }
    @Test void hardBlocksAndSettledPaymentCannotBeRelisted() {
        var state=new OldHomeSales(); var id=remember(state); var offer=state.offers.get(id);
        assertEquals("NEW_HOME_REQUIRED",OldHomeSales.footprintEligibility(offer,false,false));
        assertEquals("CURRENT_HOME_SHARES_CHUNK",OldHomeSales.footprintEligibility(offer,true,true));
        assertEquals("NOT_LOW_LEVEL",OldHomeSales.footprintEligibility(new OldHomeSales.Offer(id,owner,offer.min(),offer.max(),2,"UPGRADE_PENDING"),true,false));
        assertEquals("NOT_SINGLE_CHUNK",OldHomeSales.footprintEligibility(new OldHomeSales.Offer(id,owner,offer.min(),new BlockPos(16,68,15),0,"UPGRADE_PENDING"),true,false));
        state.payments.put(id,new OldHomeSettlement.Payment(UUID.randomUUID(),java.math.BigInteger.valueOf(32),OldHomeSettlement.Phase.REFUNDED));
        assertEquals(0,state.evaluate(owner,true,o->{ fail("cannot reuse settled payment reference"); return "OK"; },true,()->true));
    }
    @Test void rememberingSameFootprintNeverCreatesAnotherPaymentIdentityOrLowersTier() {
        var state=new OldHomeSales(); var id=remember(state); var original=state.offers.get(id);
        var cells=List.of(new BlueprintCatalog.Cell(original.min(),null),new BlueprintCatalog.Cell(original.max(),null));
        assertEquals(id,state.remember(owner,2,cells));
        assertEquals(id,state.remember(owner,0,cells));
        assertEquals(2,state.offers.get(id).tier()); assertEquals(1,state.offers.size());
        assertEquals(0,state.evaluate(owner,true,o->OldHomeSales.footprintEligibility(o,true,false),true,()->true));
        assertEquals("NOT_LOW_LEVEL",state.offers.get(id).status());
    }
}
