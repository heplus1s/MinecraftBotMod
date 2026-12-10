package dev.societybots.survival;
public final class ResourceTask extends TaskNode<ResourceTask.Context> {
    public interface Context {
        int count(String item); boolean gather(String item); boolean craft(String item);
        boolean hasTable(); boolean placeTable();
    }
    private final String item;private final int count;
    public ResourceTask(String item,int count) { this.item=item;this.count=count; }
    @Override protected boolean isDone(Context c) { return c.count(item)>=count; }
    @Override protected boolean sameTask(TaskNode<Context> other) { return other instanceof ResourceTask r && r.item.equals(item) && r.count==count; }
    @Override protected TaskNode<Context> onTick(Context c) {
        if(CraftTask.recipe(item)!=null) return new CraftTask(item,count);
        String tool=item.equals("cobblestone")?"wooden_pickaxe":item.equals("ore")?"stone_pickaxe":item.equals("log")?"wooden_axe":null;
        // Logs are the bootstrap resource: hand collection is legal until an axe can be made.
        if(tool!=null && !item.equals("log") && c.count(tool)==0) return new ResourceTask(tool,1);
        c.gather(item);return null;
    }
}
