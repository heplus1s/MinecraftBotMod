package dev.societybots.fabric;

import dev.societybots.core.FortificationManifest;
import dev.societybots.core.FortificationPlan;
import dev.societybots.core.FortificationPlan.*;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.*;
import java.util.function.Predicate;
import net.minecraft.block.*;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.registry.Registries;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.*;
import net.minecraft.world.Heightmap;

/** External pack -> terrain adapted cells -> the same persistent, survival-funded project queue. */
final class FortificationProjects {
    record Draft(int tier,boolean fullCity,Layout layout,List<BlueprintCatalog.Cell> cells,long cost) {}
    static Draft plan(ServerWorld world,UUID lord,Collection<Rect> planned,Collection<Rect> obstacles,
                      BigDecimal wealth,boolean king,Preference preference,Predicate<BlockPos> allowed) throws IOException {
        var manifest=FortificationManifest.read(BlueprintCatalog.externalDirectory());
        int tier=FortificationPlan.tier(wealth,preference);
        var wall=manifest.piece(tier,"wall_straight");var tower=manifest.piece(tier,"tower_corner");var stairs=manifest.piece(tier,"wall_stairs");
        var buildings=new ArrayList<>(VillageSettlements.buildingBounds(world,lord));
        buildings.addAll(BlueprintProjects.buildingBounds(world,lord));buildings.addAll(planned);
        var bounds=FortificationPlan.avoid(FortificationPlan.envelope(buildings,tower.x()+stairs.z()+4),obstacles,wall.thickness()+1);
        for(int attempt=0;attempt<8;attempt++) {
            var probe=FortificationPlan.ring(bounds,wall.step(),tower.x(),wall.thickness(),stairs.z(),r->world.getBottomY());
            var detected=obstacles(world,probe.bounds(),tower.x(),allowed);
            var expanded=FortificationPlan.avoid(probe.bounds(),detected,wall.thickness()+1);
            if(expanded.equals(probe.bounds())){bounds=expanded;break;}
            if(attempt==7)throw new IllegalArgumentException("obstacle perimeter needs a wider explicit plan");bounds=expanded;
        }
        // Terrain follows each module; no global flattening or world edits during planning.
        var layout=FortificationPlan.ring(bounds,wall.step(),tower.x(),wall.thickness(),stairs.z(),r->maxGround(world,r,allowed));
        var cells=new LinkedHashMap<BlockPos,BlueprintCatalog.Cell>();long cost=0;
        var surfaces=new HashMap<Placement,Integer>();
        var footprints=new HashMap<Placement,Rect>();
        for(var placement:layout.modules()) {
            var piece=manifest.piece(tier,placement.part());var template=BlueprintCatalog.external(piece);
            int width=placement.rotation()%180==0?piece.x():piece.z(),depth=placement.rotation()%180==0?piece.z():piece.x();
            footprints.put(placement,new Rect(placement.x(),placement.z(),placement.x()+width-1,placement.z()+depth-1));
            var module=new BlueprintCatalog.Module(piece.id(),placement.x(),placement.y(),placement.z(),placement.rotation(),"original");
            var rotated=BlueprintCatalog.rotate(template,module,BlockPos.ORIGIN);
            var footprint=new HashMap<Long,BlockPos>();
            for(var cell:rotated) {
                if(!allowed.test(cell.pos())) throw new IllegalArgumentException("fortification outside authorized loaded land");
                put(cells,cell,false);
                // Fill only columns which have a structural bottom, preserving door openings.
                if(cell.pos().getY()==placement.y() && cell.state().isFullCube(world,cell.pos())) footprint.put(ChunkPos.toLong(cell.pos().getX(),cell.pos().getZ()),cell.pos());
            }
            var foundation=foundation(tier);
            for(var base:footprint.values()) for(int y=ground(world,base.getX(),base.getZ(),allowed);y<placement.y();y++) {
                var p=new BlockPos(base.getX(),y,base.getZ());if(!allowed.test(p)) throw new IllegalArgumentException("foundation denied");
                put(cells,new BlueprintCatalog.Cell(p,foundation),false);
            }
            surfaces.put(placement,placement.y()+piece.walkY());
        }
        // Connect all touching structural modules, including each tower and the gate roof.
        for(var low:layout.modules()) for(var high:layout.modules()) {
            if(low.part().equals("wall_stairs")||high.part().equals("wall_stairs")||surfaces.get(low)>=surfaces.get(high))continue;
            var transition=FortificationPlan.transition(footprints.get(low),surfaces.get(low),footprints.get(high),surfaces.get(high));
            if(transition.isEmpty())continue;
            Direction facing;
            var last=transition.get(transition.size()-1);var first=transition.get(0);
            if(last.x()!=first.x())facing=last.x()>first.x()?Direction.EAST:Direction.WEST;
            else if(last.z()!=first.z())facing=last.z()>first.z()?Direction.SOUTH:Direction.NORTH;
            else if(footprints.get(low).maxX()+1==footprints.get(high).minX())facing=Direction.EAST;
            else if(footprints.get(high).maxX()+1==footprints.get(low).minX())facing=Direction.WEST;
            else facing=footprints.get(low).maxZ()+1==footprints.get(high).minZ()?Direction.SOUTH:Direction.NORTH;
            for(var v:transition) {
                var p=new BlockPos(v.x(),v.y(),v.z());
                if(p.getZ()>=layout.bounds().minZ()+wall.thickness()&&p.getZ()<=layout.bounds().minZ()+wall.thickness()+2)throw new IllegalArgumentException("parapet would obstruct gate exit");
                if(!allowed.test(p)||!allowed.test(p.up())||!allowed.test(p.up(2)))throw new IllegalArgumentException("parapet denied");
                for(int y=low.y();y<p.getY();y++)put(cells,new BlueprintCatalog.Cell(new BlockPos(p.getX(),y,p.getZ()),foundation(tier)),true);
                put(cells,new BlueprintCatalog.Cell(p,stair(tier).with(StairsBlock.FACING,facing)),true);cells.remove(p.up());cells.remove(p.up(2));
            }
        }
        cost=0;for(var cell:cells.values())cost=Math.addExact(cost,manifest.unitCost(Registries.BLOCK.getId(cell.state().getBlock()).toString()));
        if(preference.budget()!=null&&BigDecimal.valueOf(cost).compareTo(preference.budget())>0) throw new IllegalArgumentException("selected ring exceeds explicit budget: "+cost);
        var ordered=cells.values().stream().sorted(Comparator.comparingInt((BlueprintCatalog.Cell c)->c.pos().getY()).thenComparing(BlueprintCatalog.Cell::pos)).toList();
        return new Draft(tier,FortificationPlan.fullCity(wealth,king),layout,ordered,cost);
    }
    private static List<Rect> obstacles(ServerWorld w,Rect bounds,int band,Predicate<BlockPos> allowed) {
        var obstacles=new ArrayList<Rect>();
        for(int x=bounds.minX();x<=bounds.maxX();x++)for(int z=bounds.minZ();z<=bounds.maxZ();z++) {
            if(x>=bounds.minX()+band&&x<=bounds.maxX()-band&&z>=bounds.minZ()+band&&z<=bounds.maxZ()-band)continue;
            int y=ground(w,x,z,allowed);var p=new BlockPos(x,y-1,z);var block=w.getBlockState(p);
            if(block.isIn(BlockTags.LOGS)||block.hasBlockEntity()||!block.getFluidState().isEmpty())obstacles.add(new Rect(x-2,z-2,x+2,z+2));
        }
        return obstacles;
    }

    private static void put(Map<BlockPos,BlueprintCatalog.Cell> cells,BlueprintCatalog.Cell cell,boolean replace) {
        var old=replace?cells.put(cell.pos(),cell):cells.putIfAbsent(cell.pos(),cell);
        if(!replace&&old!=null&&!old.state().equals(cell.state())) throw new IllegalArgumentException("terrain/module overlap");
    }
    private static int ground(ServerWorld w,int x,int z,Predicate<BlockPos> allowed) {
        var p=new BlockPos(x,w.getBottomY()+1,z);
        if(!WorkWalk.loaded(w,p)) throw new IllegalArgumentException("terrain chunk unloaded");
        int y=w.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES,x,z);
        if(!allowed.test(new BlockPos(x,y,z))||y<=w.getBottomY()||y>=w.getTopY()-16) throw new IllegalArgumentException("terrain survey denied");
        return y;
    }
    private static int maxGround(ServerWorld w,Rect rect,Predicate<BlockPos> allowed) {
        int max=w.getBottomY();for(int x=rect.minX();x<=rect.maxX();x++)for(int z=rect.minZ();z<=rect.maxZ();z++)max=Math.max(max,ground(w,x,z,allowed));return max;
    }
    private static BlockState foundation(int tier) { return (switch(tier){case 0->Blocks.PACKED_MUD;case 1->Blocks.SANDSTONE;case 2->Blocks.COBBLESTONE;case 3->Blocks.STONE_BRICKS;default->Blocks.POLISHED_DEEPSLATE;}).getDefaultState(); }
    private static BlockState stair(int tier) { return (switch(tier){case 0->Blocks.OAK_STAIRS;case 1->Blocks.SANDSTONE_STAIRS;case 2->Blocks.COBBLESTONE_STAIRS;case 3->Blocks.STONE_BRICK_STAIRS;default->Blocks.DEEPSLATE_BRICK_STAIRS;}).getDefaultState(); }
}
