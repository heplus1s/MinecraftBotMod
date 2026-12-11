package dev.societybots.fabric;
import dev.societybots.core.LayeredWorkQueue;import java.util.*;import net.minecraft.nbt.*;import org.junit.jupiter.api.Test;import static org.junit.jupiter.api.Assertions.*;
class ProjectProgressTest {
 @Test void savesAndResumesMoreThanTwelveThousandCellsPerShard() {
  var q=new LayeredWorkQueue(30000,i->i/10000,false,new BitSet());for(int i=0;i<12345;i++)q.complete(i);
  var n=new NbtCompound();ProjectProgress.write(n,q);assertEquals(120,n.getList("shards",10).size());var restored=ProjectProgress.read(n.copy(),new LayeredWorkQueue(30000,i->i/10000,false,new BitSet()));assertEquals(q.completed(),restored);
  var resumed=new LayeredWorkQueue(30000,i->i/10000,false,restored);assertEquals(12345,resumed.first());assertFalse(resumed.ready(20000));
 }
 @Test void oldFlatProgressMigrates(){var n=new NbtCompound();n.putLongArray("finished",new long[]{5});var q=new LayeredWorkQueue(3,i->i,false,new BitSet());assertEquals(BitSet.valueOf(new long[]{5}),ProjectProgress.read(n,q));}
 @Test void changedDependenciesAndOutOfRangeBitsFailClosed(){var q=new LayeredWorkQueue(300,i->64,false,new BitSet());var n=new NbtCompound();ProjectProgress.write(n,q);
  n.getList("shards",10).getCompound(0).putInt("predecessorEnd",10);assertThrows(IllegalArgumentException.class,()->ProjectProgress.read(n,q));
  ProjectProgress.write(n,q);n.getList("shards",10).getCompound(1).putLongArray("done",new long[]{Long.MIN_VALUE});assertThrows(IllegalArgumentException.class,()->ProjectProgress.read(n,q));
 }
 @Test void missingShardFailsClosed(){var q=new LayeredWorkQueue(300,i->64,false,new BitSet());var n=new NbtCompound();ProjectProgress.write(n,q);n.getList("shards",10).remove(0);assertThrows(IllegalArgumentException.class,()->ProjectProgress.read(n,q));}
}
