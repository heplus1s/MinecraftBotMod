package dev.societybots.survival;
import java.util.*;
public final class CraftTask extends TaskNode<ResourceTask.Context> {
    public record Recipe(Map<String,Integer> inputs,int output,boolean table) {}
    private static final Map<String,Recipe> RECIPES=Map.of(
        "planks",new Recipe(Map.of("log",1),4,false),"stick",new Recipe(Map.of("planks",2),4,false),
        "crafting_table",new Recipe(Map.of("planks",4),1,false),
        "wooden_axe",new Recipe(Map.of("planks",3,"stick",2),1,true),
        "wooden_pickaxe",new Recipe(Map.of("planks",3,"stick",2),1,true),
        "stone_pickaxe",new Recipe(Map.of("cobblestone",3,"stick",2),1,true));
    public static Recipe recipe(String item) { return RECIPES.get(item); }
    private final String item;private final int count;
    public CraftTask(String item,int count) { this.item=item;this.count=count; }
    @Override protected boolean isDone(ResourceTask.Context c) { return c.count(item)>=count; }
    @Override protected boolean sameTask(TaskNode<ResourceTask.Context> other) { return other instanceof CraftTask r && r.item.equals(item) && r.count==count; }
    @Override protected TaskNode<ResourceTask.Context> onTick(ResourceTask.Context c) {
        Recipe r=recipe(item);if(r==null) return null;
        for(String input:new TreeSet<>(r.inputs.keySet())) if(c.count(input)<r.inputs.get(input)) return new ResourceTask(input,r.inputs.get(input));
        if(r.table && !c.hasTable()) { if(c.count("crafting_table")==0) return new ResourceTask("crafting_table",1);c.placeTable();return null; }
        c.craft(item);return null;
    }
}
