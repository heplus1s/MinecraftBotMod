package dev.societybots.core;

import java.math.BigDecimal;
import java.util.*;
import java.util.function.ToIntFunction;

/** Pack convention: south gate at low Z; north stairs at high Z (see external README). */
public final class FortificationPlan {
    private FortificationPlan() {}
    public record Rect(int minX,int minZ,int maxX,int maxZ) {
        public Rect { if(minX>maxX||minZ>maxZ) throw new IllegalArgumentException("rectangle"); }
        public boolean contains(int x,int z) { return x>=minX&&x<=maxX&&z>=minZ&&z<=maxZ; }
        public Rect expand(int n) { return new Rect(Math.subtractExact(minX,n),Math.subtractExact(minZ,n),Math.addExact(maxX,n),Math.addExact(maxZ,n)); }
        public Rect union(Rect r) { return new Rect(Math.min(minX,r.minX),Math.min(minZ,r.minZ),Math.max(maxX,r.maxX),Math.max(maxZ,r.maxZ)); }
        public boolean intersects(Rect r) { return minX<=r.maxX&&maxX>=r.minX&&minZ<=r.maxZ&&maxZ>=r.minZ; }
    }
    public record Point(int x,int z) {}
    public record Voxel(int x,int y,int z) {}
    public record Placement(String part,int x,int y,int z,int rotation) {}
    public record Layout(Rect bounds,int nx,int nz,List<Placement> modules,List<Point> polyline) {}
    public record Preference(Integer tier,BigDecimal budget) {
        public Preference { if(tier!=null&&(tier<0||tier>4)||budget!=null&&budget.signum()<0) throw new IllegalArgumentException("preference"); }
    }
    public static Preference preference(String words) {
        String text=Objects.requireNonNull(words).toLowerCase(Locale.ROOT);Integer selected=null;
        String[][] materials={{"packed earth","rammed earth","夯土","土墙","土牆"},{"sandstone","砂岩","沙岩"},{"cobblestone","圆石","圓石"},{"stone brick","石砖","石磚"},{"deepslate","深板岩"}};
        for(int t=0;t<5;t++) {
            boolean match=text.matches("(?s).*\\bt"+t+"\\b.*");for(String word:materials[t])match|=text.contains(word);
            if(match) {if(selected!=null&&selected!=t)throw new IllegalArgumentException("conflicting material preferences");selected=t;}
        }
        var matcher=java.util.regex.Pattern.compile("(?:budget|预算|預算)\\s*[:=：]?\\s*([0-9]+(?:\\.[0-9]{1,2})?)").matcher(text);
        BigDecimal budget=matcher.find()?new BigDecimal(matcher.group(1)):null;
        if(matcher.find())throw new IllegalArgumentException("multiple budgets");
        return new Preference(selected,budget);
    }

    public static int tier(BigDecimal wealth,Preference preference) {
        if(preference.tier()!=null) return preference.tier();
        var money=preference.budget()!=null?preference.budget():Objects.requireNonNull(wealth);
        if(money.signum()<0) throw new IllegalArgumentException("wealth");
        long[] thresholds={0,500,2000,10000,50000};int t=0;
        for(int i=1;i<5;i++) if(money.compareTo(BigDecimal.valueOf(thresholds[i]))>=0) t=i;
        return t;
    }
    public static boolean fullCity(BigDecimal wealth,boolean king) { return king||wealth.compareTo(BigDecimal.valueOf(10000))>=0; }
    public static Rect envelope(Collection<Rect> buildings,int clearance) {
        if(buildings.isEmpty()||clearance<1) throw new IllegalArgumentException("buildings");
        return buildings.stream().reduce(Rect::union).orElseThrow().expand(clearance);
    }
    /** Expand the envelope around obstacles touching its perimeter; every edge remains orthogonal.
     * This conservative detour keeps every existing/planned building inside a simple closed ring. */
    public static Rect avoid(Rect ring,Collection<Rect> obstacles,int clearance) {
        boolean changed;
        do {
            changed=false;
            for(var o:obstacles) {
                var r=o.expand(clearance);
                boolean inside=ring.contains(r.minX,r.minZ)&&ring.contains(r.maxX,r.maxZ);
                if(ring.intersects(r)&&!inside) { ring=ring.union(r);changed=true; }
            }
        } while(changed);
        return ring;
    }
    public static Layout ring(Rect requested,int step,int corner,int thickness,int stairsDepth,ToIntFunction<Rect> ground) {
        if(step<1||corner<thickness||thickness<1||stairsDepth<1) throw new IllegalArgumentException("pack geometry");
        int nx=Math.max(1,(int)Math.ceil((requested.maxX-requested.minX+1-2.0*corner)/step));
        int nz=Math.max(1,(int)Math.ceil((requested.maxZ-requested.minZ+1-2.0*corner)/step));
        int x=requested.minX,z=requested.minZ, east=Math.addExact(x,2*corner+nx*step-1), north=Math.addExact(z,2*corner+nz*step-1);
        var bounds=new Rect(x,z,east,north);var modules=new ArrayList<Placement>();
        add(modules,"tower_corner",x,z,0,corner,corner,ground);
        add(modules,"tower_corner",east-corner+1,z,90,corner,corner,ground);
        add(modules,"tower_corner",east-corner+1,north-corner+1,180,corner,corner,ground);
        add(modules,"tower_corner",x,north-corner+1,270,corner,corner,ground);
        for(int i=0;i<nx;i++) {
            add(modules,i==nx/2?"gatehouse":"wall_straight",x+corner+i*step,z,0,step,thickness,ground);
            add(modules,"wall_straight",x+corner+i*step,north-thickness+1,180,step,thickness,ground);
        }
        for(int i=0;i<nz;i++) {
            add(modules,"wall_straight",x,z+corner+i*step,270,thickness,step,ground);
            add(modules,"wall_straight",east-thickness+1,z+corner+i*step,90,thickness,step,ground);
        }
        var wall=modules.stream().filter(p->p.part.equals("wall_straight")&&p.rotation==180).skip(nx/2).findFirst().orElseThrow();
        var stairs=new Placement("wall_stairs",wall.x+Math.max(0,step/2-1),wall.y,north-thickness-stairsDepth+1,0);
        if(!stairsAllowed(bounds,stairs,new Rect(stairs.x,stairs.z,stairs.x+2,stairs.z+stairsDepth-1),thickness)) throw new IllegalArgumentException("stairs conflict with gate exit");
        modules.add(stairs);
        return new Layout(bounds,nx,nz,List.copyOf(modules),List.of(new Point(x,z),new Point(east,z),new Point(east,north),new Point(x,north),new Point(x,z)));
    }
    private static void add(List<Placement> out,String part,int x,int z,int rotation,int width,int depth,ToIntFunction<Rect> ground) {
        out.add(new Placement(part,x,ground.applyAsInt(new Rect(x,z,x+width-1,z+depth-1)),z,rotation));
    }
    public static boolean stairsAllowed(Rect ring,Placement stairs,Rect footprint,int thickness) {
        // Entire low-Z inner exit strip is protected, including adjacent walkways, for every gate width.
        return stairs.part.equals("wall_stairs") && stairs.rotation==0 && footprint.minZ>ring.minZ+thickness+2
            && footprint.maxZ==ring.maxZ-thickness && footprint.minX>=ring.minX && footprint.maxX<=ring.maxX;
    }
    /** Foundation reaches every surveyed ground column instead of requiring a level site. */
    public static List<Voxel> skirt(Rect footprint,int baseY,ToIntFunction<Point> ground) {
        var out=new ArrayList<Voxel>();
        for(int x=footprint.minX;x<=footprint.maxX;x++) for(int z=footprint.minZ;z<=footprint.maxZ;z++) {
            int floor=ground.applyAsInt(new Point(x,z));
            if(floor>baseY) throw new IllegalArgumentException("base below terrain");
            for(int y=floor;y<baseY;y++) out.add(new Voxel(x,y,z));
        }
        return out;
    }
    /** Connect any touching low/high module pair, including towers and gate roofs. */
    public static List<Voxel> transition(Rect low,int lowY,Rect high,int highY) {
        if(highY<=lowY)return List.of();int delta=highY-lowY;Point start,direction;int run;
        int z0=Math.max(low.minZ,high.minZ),z1=Math.min(low.maxZ,high.maxZ);
        int x0=Math.max(low.minX,high.minX),x1=Math.min(low.maxX,high.maxX);
        if(z0<=z1&&low.maxX+1==high.minX){start=new Point(high.minX-delta,(z0+z1)/2);direction=new Point(1,0);run=low.maxX-low.minX+1;}
        else if(z0<=z1&&high.maxX+1==low.minX){start=new Point(high.maxX+delta,(z0+z1)/2);direction=new Point(-1,0);run=low.maxX-low.minX+1;}
        else if(x0<=x1&&low.maxZ+1==high.minZ){start=new Point((x0+x1)/2,high.minZ-delta);direction=new Point(0,1);run=low.maxZ-low.minZ+1;}
        else if(x0<=x1&&high.maxZ+1==low.minZ){start=new Point((x0+x1)/2,high.maxZ+delta);direction=new Point(0,-1);run=low.maxZ-low.minZ+1;}
        else return List.of();
        return parapet(start,lowY,direction,highY,run);
    }

    /** One rise per block, built along a wall's parapet, never through the ground gate exit. */
    public static List<Voxel> parapet(Point start,int fromY,Point direction,int toY,int run) {
        if(Math.abs(direction.x)+Math.abs(direction.z)!=1 || Math.abs(toY-fromY)>run) throw new IllegalArgumentException("slope needs longer wall run");
        var out=new ArrayList<Voxel>();int delta=Integer.signum(toY-fromY);
        for(int i=0;i<Math.abs(toY-fromY);i++) out.add(new Voxel(start.x+i*direction.x,fromY+delta*(i+1),start.z+i*direction.z));
        return out;
    }
}
