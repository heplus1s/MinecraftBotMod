package dev.societybots.survival;
import java.util.List;
public record CellPos(int x, int y, int z) {
    public CellPos add(int dx,int dy,int dz) { return new CellPos(x+dx,y+dy,z+dz); }
    public List<CellPos> neighbors() { return List.of(add(1,0,0),add(-1,0,0),add(0,1,0),add(0,-1,0),add(0,0,1),add(0,0,-1)); }
    public double distanceSquared(CellPos p) { return (double)(x-p.x)*(x-p.x)+(double)(y-p.y)*(y-p.y)+(double)(z-p.z)*(z-p.z); }
}
