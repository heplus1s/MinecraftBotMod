package dev.societybots.core;
import com.google.gson.*;import java.nio.file.*;import java.io.*;import java.util.*;import org.junit.jupiter.api.Test;import org.junit.jupiter.api.io.TempDir;import static org.junit.jupiter.api.Assertions.*;
class FortificationManifestTest {
 @TempDir Path root;
 JsonObject fixture()throws Exception {var doc=new JsonObject();var pieces=new JsonArray();
  for(int t=0;t<5;t++)for(String part:List.of("wall_straight","tower_corner","gatehouse","wall_stairs")){
   String id="ft"+t+"_"+part;Path file=root.resolve("buildings/t0_basic/"+id+".nbt");Files.createDirectories(file.getParent());Files.write(file,new byte[]{10,0,0,0});
   var o=new JsonObject();o.addProperty("tier",t);o.addProperty("part",part);o.addProperty("style","style"+t);o.addProperty("relative_path",root.relativize(file).toString());var size=new JsonObject();size.addProperty("x",9);size.addProperty("y",8);size.addProperty("z",3);o.add("size",size);o.addProperty("grid_step",9);o.addProperty("wall_thickness",3);o.addProperty("walk_y",6);o.addProperty("cost_score",100);pieces.add(o);
  }doc.add("pieces",pieces);save(doc);return doc;
 }
 void save(JsonObject json)throws IOException{Files.writeString(root.resolve("fortification-manifest.json"),json.toString());}
 @Test void resolvesAllTiersFromExternalDirectoryApi()throws Exception{fixture();var m=FortificationManifest.read(root);assertEquals(20,m.pieces().size());for(int t=0;t<5;t++){var p=m.piece(t,"wall_straight");assertTrue(p.path().startsWith(root.toRealPath()));assertEquals("ft"+t+"_wall_straight",p.id());}}
 @Test void missingPieceOrMissingFileFailsClosed()throws Exception{var j=fixture();j.getAsJsonArray("pieces").remove(0);save(j);assertThrows(IOException.class,()->FortificationManifest.read(root));fixture();Files.delete(root.resolve("buildings/t0_basic/ft0_wall_straight.nbt"));assertThrows(IOException.class,()->FortificationManifest.read(root));}
 @Test void traversalAndExternalSymlinksAreRejected()throws Exception{var j=fixture();j.getAsJsonArray("pieces").get(0).getAsJsonObject().addProperty("relative_path","../escape.nbt");save(j);assertThrows(IOException.class,()->FortificationManifest.read(root));fixture();var file=root.resolve("buildings/t0_basic/ft0_wall_straight.nbt");Files.delete(file);Files.createSymbolicLink(file,root.resolve("fortification-manifest.json"));assertThrows(IOException.class,()->FortificationManifest.read(root));}
 @Test void checkedReferencePackIsExternalAndMetadataCompleteWhenPresent()throws Exception{Path reference=Path.of("external/bot2-fortification-pack");if(!Files.isDirectory(reference))return;Path installed=root.resolve("installed");Files.createDirectories(installed);Files.copy(reference.resolve("fortification-manifest.json"),installed.resolve("fortification-manifest.json"));
  try(var files=Files.walk(reference.resolve("blueprints"))){for(var f:files.filter(Files::isRegularFile).filter(p->p.toString().endsWith(".nbt")).toList()){var target=installed.resolve(reference.resolve("blueprints").relativize(f));Files.createDirectories(target.getParent());Files.copy(f,target);}}
  var m=FortificationManifest.read(installed);assertEquals(20,m.pieces().size());for(int t=0;t<5;t++)assertNotNull(m.piece(t,"wall_stairs"));
 }
 @Test void verbalMaterialsAndBudgetOverrideAutoSelection(){var preference=FortificationPlan.preference("用砂岩，预算 10000");assertEquals(1,preference.tier());assertEquals(new java.math.BigDecimal("10000"),preference.budget());assertEquals(4,FortificationPlan.preference("T4 deepslate budget=500000").tier());assertThrows(IllegalArgumentException.class,()->FortificationPlan.preference("砂岩 石砖"));}
}
