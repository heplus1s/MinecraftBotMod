package dev.societybots.core;

import java.util.regex.Pattern;

/** Geometry from loaded observations only. Missing or conflicting evidence never becomes guessed coordinates. */
public record LocalSiteHint(int east,int south,Feature feature) {
    public enum Feature { DIRECTION, HILL, OTHER_BANK, VILLAGE }
    public record Surface(int y, boolean water, boolean walkable) {}
    public record Spot(int x,int y,int z) {}
    @FunctionalInterface public interface Terrain { Surface surface(int x,int z); }
    private static final Pattern DIRECTION=Pattern.compile("(东北|东南|西北|西南|东|南|西|北)(?=边|面|方|侧|头|的|$)");

    public static LocalSiteHint read(String raw) {
        if(raw==null) return null;
        var match=DIRECTION.matcher(raw);
        String d=match.find()?match.group(1):"";
        int x=d.contains("东")?1:d.contains("西")?-1:0;
        int z=d.contains("南")?1:d.contains("北")?-1:0;
        Feature feature=raw.contains("村")?Feature.VILLAGE:raw.contains("对岸") || raw.contains("河那边")?
                Feature.OTHER_BANK:raw.contains("土坡")||raw.contains("山坡")?Feature.HILL:Feature.DIRECTION;
        return d.isEmpty() && feature==Feature.DIRECTION?null:new LocalSiteHint(x,z,feature);
    }
    public boolean inDirection(int dx,int dz) {
        if(east==0 && south==0) return true;
        double dot=(east*dx+south*dz)/Math.hypot(east,south);
        return dot>0 && dot>=0.70710678*Math.hypot(dx,dz);
    }
    public Spot terrain(Spot origin,Terrain map) {
        if(feature==Feature.VILLAGE) return null;
        if(feature==Feature.DIRECTION) {
            var surface=map.surface(origin.x+east*12,origin.z+south*12);
            return surface!=null && surface.walkable && !surface.water && Math.abs(surface.y-origin.y)<=5
                    ?new Spot(origin.x+east*12,surface.y,origin.z+south*12):null;
        }
        Spot candidate=null;
        for(int dx=-1;dx<=1;dx++) for(int dz=-1;dz<=1;dz++) {
            if(dx==0 && dz==0 || !inDirection(dx,dz)) continue;
            int water=0;
            for(int step=2;step<=32;step+=2) {
                int x=origin.x+dx*step,z=origin.z+dz*step;
                var surface=map.surface(x,z);
                if(surface==null) break;
                if(surface.water) { water++; continue; }
                boolean match=surface.walkable && (feature==Feature.OTHER_BANK?water>=2:
                        surface.y>=origin.y+3 && surface.y<=origin.y+10);
                water=0;
                if(!match) continue;
                var spot=new Spot(x,surface.y,z);
                if(candidate!=null && (long)(x-candidate.x)*(x-candidate.x)+(long)(z-candidate.z)*(z-candidate.z)>64)
                    return null;
                if(candidate==null || Math.hypot(x-origin.x,z-origin.z)<Math.hypot(candidate.x-origin.x,candidate.z-origin.z))
                    candidate=spot;
                break;
            }
        }
        return candidate;
    }
}
