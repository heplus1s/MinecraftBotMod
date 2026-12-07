package dev.societybots.fabric;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import java.math.BigInteger;
import net.minecraft.nbt.*;
class HostedProjectPersistenceTest {
 @Test void resumesSameContractEscrowAndPermitIdentity() {
  UUID project=UUID.randomUUID(),owner=UUID.randomUUID(),foreman=UUID.randomUUID(),employment=UUID.randomUUID(),worker=UUID.randomUUID();
  var receipt=new HostedProjectRecord(project,owner,foreman,employment,"botmod:project:"+project,BigInteger.valueOf(37),"note",false,168000L);
  var nbt=new NbtCompound();nbt.putUuid("id",project);nbt.putUuid("owner",owner);nbt.putUuid("foreman",foreman);nbt.putUuid("contract",employment);receipt.write(nbt);
  var restored=HostedProjectRecord.read(nbt.copy());assertEquals(receipt,restored);assertEquals(168000L,restored.expiresAtTick());assertEquals(receipt.permit(worker),restored.permit(worker));
  nbt.putBoolean("cancelled",true);assertTrue(HostedProjectRecord.read(nbt).cancelled());
  nbt.putString("escrow","different-contract");assertThrows(IllegalArgumentException.class,()->HostedProjectRecord.read(nbt));
 }
}
