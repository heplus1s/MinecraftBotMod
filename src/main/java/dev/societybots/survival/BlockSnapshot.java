package dev.societybots.survival;
import java.util.*;
import java.util.function.BiPredicate;
/** Immutable small-window data only. No World, Entity, BlockState, or callback into Minecraft. */
public final class BlockSnapshot {
    public record Surface(double minX,double maxX,double top,double minZ,double maxZ) {
        boolean supports(double x,double y,double z) { return x>=minX && x<=maxX && z>=minZ && z<=maxZ && Math.abs(top-y)<0.02; }
    }
    public record Cell(boolean passable,double clearTicks,List<Surface> surfaces,boolean placeable) {
        public Cell { surfaces=List.copyOf(surfaces); }
        public static final Cell AIR=new Cell(true,0,List.of(),true);
        public static final Cell SOLID=new Cell(false,Double.POSITIVE_INFINITY,List.of(new Surface(0,1,1,0,1)),false);
        public static final Cell DENIED=new Cell(false,Double.POSITIVE_INFINITY,List.of(),false);
        public static Cell soft(double ticks) { return new Cell(false,ticks,List.of(),false); }
        public double clearance() { return passable?0:clearTicks; }
    }
    private final Map<CellPos,Cell> cells;
    private final int minStandY,maxStandY;
    public BlockSnapshot(Map<CellPos,Cell> cells) { this(cells,Integer.MIN_VALUE,Integer.MAX_VALUE); }
    public BlockSnapshot(Map<CellPos,Cell> cells,int minStandY,int maxStandY) {
        this.cells=Map.copyOf(cells);this.minStandY=minStandY;this.maxStandY=maxStandY;
    }
    public Cell cell(CellPos p) { return cells.getOrDefault(p,Cell.DENIED); }
    public boolean contains(CellPos p) { return cells.containsKey(p); }
    public boolean stand(CellPos p) { return p.y()>=minStandY && p.y()<=maxStandY && footing(p.x()+0.5,p.y(),p.z()+0.5); }
    public boolean footing(double x,double y,double z) {
        return supportedCorners(x,z,(cx,cz)->{
            int bx=(int)Math.floor(cx),by=(int)Math.floor(y-0.001),bz=(int)Math.floor(cz);
            return cell(new CellPos(bx,by,bz)).surfaces.stream().anyMatch(s->s.supports(cx-bx,y-by,cz-bz));
        })>=3;
    }
    public static int supportedCorners(double x,double z,BiPredicate<Double,Double> support) {
        int count=0;
        for(double dx:new double[]{-0.3,0.3}) for(double dz:new double[]{-0.3,0.3}) if(support.test(x+dx,z+dz)) count++;
        return count;
    }
}
