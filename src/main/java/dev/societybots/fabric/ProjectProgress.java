package dev.societybots.fabric;
import dev.societybots.core.LayeredWorkQueue;
import java.util.*;
import net.minecraft.nbt.*;
/** Validated per-shard progress; old flat saves migrate on their next successful write. */
final class ProjectProgress {
 static void write(NbtCompound row,LayeredWorkQueue queue){
  var shards=new NbtList();var completed=queue.completed();for(var shard:queue.shards()){
   var r=new NbtCompound();r.putInt("id",shard.id());r.putInt("from",shard.from());r.putInt("to",shard.to());r.putInt("layer",shard.layer());r.putInt("predecessorEnd",shard.predecessorEnd());r.putLongArray("done",completed.get(shard.from(),shard.to()).toLongArray());shards.add(r);
  }row.put("shards",shards);
 }
 static BitSet read(NbtCompound row,LayeredWorkQueue expected){
  if(!row.contains("shards",9))return BitSet.valueOf(row.getLongArray("finished"));
  var shards=row.getList("shards",10);if(shards.size()!=expected.shards().size())throw new IllegalArgumentException("shard count");var result=new BitSet();
  for(int i=0;i<shards.size();i++){
   var r=shards.getCompound(i);var s=expected.shards().get(i);if(r.getInt("id")!=s.id()||r.getInt("from")!=s.from()||r.getInt("to")!=s.to()||r.getInt("layer")!=s.layer()||r.getInt("predecessorEnd")!=s.predecessorEnd())throw new IllegalArgumentException("shard DAG changed");
   var bits=BitSet.valueOf(r.getLongArray("done"));if(bits.length()>s.to()-s.from())throw new IllegalArgumentException("shard progress out of bounds");
   for(int bit=bits.nextSetBit(0);bit>=0;bit=bits.nextSetBit(bit+1))result.set(s.from()+bit);
  }return result;
 }
}
