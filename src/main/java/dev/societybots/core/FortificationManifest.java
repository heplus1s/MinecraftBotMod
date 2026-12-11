package dev.societybots.core;

import com.google.gson.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** Metadata only: no bundled structures. All sources must resolve inside the external server directory. */
public final class FortificationManifest {
    public record Piece(int tier,String part,String id,String style,Path path,int x,int y,int z,int step,int thickness,int walkY,long cost) {}
    private final List<Piece> pieces;
    private final Map<String,Long> unitCosts;
    private FortificationManifest(List<Piece> pieces,Map<String,Long> unitCosts) { this.pieces=List.copyOf(pieces);this.unitCosts=Map.copyOf(unitCosts); }
    public long unitCost(String block) { var cost=unitCosts.get(block);if(cost==null||cost<0)throw new IllegalArgumentException("missing/invalid manifest unit cost: "+block);return cost; }
    public List<Piece> pieces() { return pieces; }
    public Piece piece(int tier,String part) {
        return pieces.stream().filter(p->p.tier==tier&&p.part.equals(part)).min(Comparator.comparingLong(Piece::cost)).orElseThrow(()->new IllegalArgumentException("missing tier part: "+tier+"/"+part));
    }
    public static FortificationManifest read(Path externalRoot) throws IOException {
        var root=externalRoot.toRealPath();var file=root.resolve("fortification-manifest.json");
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)||Files.size(file)>2*1024*1024) throw new IOException("external manifest unavailable");
        try(var reader=Files.newBufferedReader(file)) {
            var json=JsonParser.parseReader(reader).getAsJsonObject();var result=new ArrayList<Piece>();
            for(var element:json.getAsJsonArray("pieces")) {
                var o=element.getAsJsonObject();var s=o.getAsJsonObject("size");
                var source=root.resolve(o.get("relative_path").getAsString()).normalize();
                if(!source.startsWith(root)||!Files.isRegularFile(source,LinkOption.NOFOLLOW_LINKS)||!source.toRealPath().startsWith(root)) throw new IOException("unsafe/missing external blueprint: "+source);
                int tier=o.get("tier").getAsInt();if(tier<0||tier>4) throw new IOException("tier");
                if(!source.toString().endsWith(".nbt")||s.get("x").getAsInt()<1||s.get("y").getAsInt()<1||s.get("z").getAsInt()<1
                  ||o.get("grid_step").getAsInt()<1||o.get("wall_thickness").getAsInt()<1||o.get("walk_y").getAsInt()<0||o.get("cost_score").getAsLong()<0)throw new IOException("invalid piece geometry/cost");
                String id=source.getFileName().toString().replaceFirst("\\.nbt$","");
                result.add(new Piece(tier,o.get("part").getAsString(),id,o.get("style").getAsString(),source,s.get("x").getAsInt(),s.get("y").getAsInt(),s.get("z").getAsInt(),o.get("grid_step").getAsInt(),o.get("wall_thickness").getAsInt(),o.get("walk_y").getAsInt(),o.get("cost_score").getAsLong()));
            }
            var costs=new HashMap<String,Long>();if(json.has("unit_costs"))json.getAsJsonObject("unit_costs").entrySet().forEach(e->{long value=e.getValue().getAsLong();if(value<0)throw new IllegalArgumentException("negative unit cost");costs.put(e.getKey(),value);});
            var manifest=new FortificationManifest(result,costs);
            for(int t=0;t<5;t++) for(String part:List.of("wall_straight","tower_corner","gatehouse","wall_stairs")) manifest.piece(t,part);
            return manifest;
        } catch(RuntimeException e) { throw new IOException("invalid fortification manifest",e); }
    }
}
