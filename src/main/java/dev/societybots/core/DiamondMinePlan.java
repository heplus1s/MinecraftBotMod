package dev.societybots.core;

/** Bounded descending switchback corridor: one horizontal block per one-block descent. */
public record DiamondMinePlan(Tool minimumTool, Method method, int quota) {
    public enum Tool { IRON_PICKAXE_OR_BETTER }
    public enum Method { STAIR_STEP }
    public record Step(int x,int y,int z) {}
    public static DiamondMinePlan confirmed(ChatWorkOrder.Draft draft) {
        if(draft.kind()!=ChatWorkOrder.Kind.MINE_DIAMONDS || draft.missing().isPresent())
            throw new IllegalArgumentException("incomplete diamond order");
        return new DiamondMinePlan(Tool.IRON_PICKAXE_OR_BETTER,Method.STAIR_STEP,draft.quota());
    }
    /** Six-block legs keep the whole corridor within the existing work area's horizontal radius. */
    public static Step step(int index) {
        if(index<0 || index>192) throw new IllegalArgumentException("stair bound");
        int leg=(index%24)/6, n=index%6;
        return switch(leg) {
            case 0 -> new Step(n,-index,0);
            case 1 -> new Step(6,-index,n);
            case 2 -> new Step(6-n,-index,6);
            default -> new Step(0,-index,6-n);
        };
    }
    public static boolean adjacentDescent(Step from,Step to) {
        return to.y()==from.y()-1 && Math.abs(to.x()-from.x())+Math.abs(to.z()-from.z())==1;
    }
}
