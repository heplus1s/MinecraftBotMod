package dev.societybots.fabric;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class LargeBlueprintTest {
 @Test void parsesManyModulesAtOffsetsBeyondFormerLimits() {
  var entries=new ArrayList<String>();for(int i=0;i<96;i++) entries.add("{\"templateId\":\"wall\",\"dx\":"+(i*9)+",\"dy\":48,\"dz\":-96,\"rotation\":0}");
  assertEquals(96,BlueprintProjects.parse("{\"modules\":["+String.join(",",entries)+"]}",Set.of("wall")).size());
 }
 @Test void retainsStrictParserWhileLiftingGeometryCaps() {
  for(String bad:List.of("{\"modules\":[]}","{\"modules\":[{\"templateId\":\"bad\",\"dx\":0,\"dy\":0,\"dz\":0,\"rotation\":0}]}"))
   assertThrows(IllegalArgumentException.class,()->BlueprintProjects.parse(bad,Set.of("wall")));
 }
 @Test void projectQueueRetainsLargeLayeredProgress() {
  var cells=new ArrayList<BlueprintCatalog.Cell>();for(int i=0;i<15000;i++) cells.add(new BlueprintCatalog.Cell(new net.minecraft.util.math.BlockPos(i%500,64+i/500,0),null));
  var p=new BlueprintProjects.Project(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),"f",net.minecraft.util.math.BlockPos.ORIGIN,new net.minecraft.util.math.BlockPos(1,1,1),cells);
  for(int i=0;i<500;i++)p.complete(i);assertEquals(14500,p.remaining);assertTrue(p.queue.ready(500));assertFalse(p.queue.ready(1000));assertEquals(60,p.queue.shards().size());
 }
}
