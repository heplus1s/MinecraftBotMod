package dev.societybots.fabric;

import dev.societybots.core.HomeBasePolicy;
import dev.societybots.core.HomeBasePolicy.Stage;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.block.BedBlock;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.FarmlandBlock;
import net.minecraft.block.enums.BedPart;
import net.minecraft.item.BlockItem;
import net.minecraft.item.BucketItem;
import net.minecraft.item.HoeItem;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.Heightmap;

/** Loaded wilderness only. Each call performs at most one real recipe, placement or till/seed action. */
final class ResidentCamp {
    record Step(BlockPos walkTo, boolean progressed, String reason) {
        static Step waitFor(String reason) { return new Step(null, false, reason); }
    }
    private ResidentCamp() {}
    private static String dimension(ServerWorld world) { return world.getRegistryKey().getValue().toString(); }

    static BlockPos safeHome(ServerPlayerEntity bot) {
        var base = ResidentHomeBases.get(bot.getServer()).base(bot.getUuid());
        return base != null && base.dimension().equals(dimension(bot.getServerWorld()))
                && ChatOrderIntake.safeStart(bot, base.pos()) ? base.pos() : null;
    }

    static String stage(ServerPlayerEntity bot) {
        var base = ResidentHomeBases.get(bot.getServer()).base(bot.getUuid());
        return base == null ? "home_site_search" : base.temporary() ? "temporary_base" : "camp_" + base.stage();
    }

    /** Retain distant/unloaded records. Only a fully loaded footprint can invalidate an established camp. */
    static void observe(ServerPlayerEntity bot) {
        var state = ResidentHomeBases.get(bot.getServer());
        var base = state.base(bot.getUuid());
        var world = bot.getServerWorld();
        if (base != null && !base.temporary()
                && (!base.dimension().equals(dimension(world)) || !areaLoaded(world, base.pos()))) return;
        if (base != null && base.stage().ordinal() >= Stage.C.ordinal() && paidResidenceApproved(bot)) return;
        if (base != null && !base.temporary() && legalArea(bot, base.pos(), false)) return;
        var candidates = new ArrayList<BlockPos>();
        candidates.add(bot.getBlockPos().toImmutable());
        // Nine nearby chunks, sampled without requesting/generating any chunk or heightmap.
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            int x = (bot.getBlockX() >> 4) + dx, z = (bot.getBlockZ() >> 4) + dz;
            var chunk = world.getChunkManager().getWorldChunk(x, z);
            if (chunk != null) candidates.add(new BlockPos(x * 16 + 8,
                    chunk.sampleHeightmap(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, 8, 8) + 1, z * 16 + 8));
        }
        var selected = HomeBasePolicy.select(candidates, 10,
                p -> p.isWithinDistance(bot.getBlockPos(),32) && legalArea(bot, p, true));
        if (selected.isPresent()) {
            state.put(bot.getUuid(), new ResidentHomeBases.Base(dimension(world), selected.get().asLong(), Stage.A, false));
        } else if (ChatOrderIntake.safeStart(bot, bot.getBlockPos())) {
            // Temporary means a safe return point, never permission to build here.
            state.put(bot.getUuid(), new ResidentHomeBases.Base(dimension(world), bot.getBlockPos().asLong(), Stage.A, true));
        }
    }

    private static boolean areaLoaded(ServerWorld world, BlockPos center) {
        for (BlockPos p : BlockPos.iterate(center.add(-8, -2, -8), center.add(8, 4, 8)))
            if (!WalkTerrain.loaded(world, p)) return false;
        return true;
    }

    private static boolean legalArea(ServerPlayerEntity bot, BlockPos center, boolean selecting) {
        var world = bot.getServerWorld();
        if (!areaLoaded(world, center)) return false;
        boolean clear = true, unclaimed = true, village = false, reserved = false;
        Set<Long> chunks = new HashSet<>();
        for (BlockPos p : BlockPos.iterate(center.add(-5, -1, -3), center.add(3, 3, 6))) {
            long key = net.minecraft.util.math.ChunkPos.toLong(p.getX() >> 4, p.getZ() >> 4);
            if (chunks.add(key)) {
                var chunk = world.getChunkManager().getWorldChunk(p.getX() >> 4, p.getZ() >> 4);
                if (chunk == null) return false;
                village |= VillageSettlements.villagesIn(world, chunk);
                clear &= VillageSettlements.noForeignConstructionInBand(world, bot.getUuid(), p);
            }
            unclaimed &= LandAuthority.mayPlacePublicRemains(world, bot.getUuid(), p)
                    && LandAuthority.mayTraverse(bot, p) && world.canPlayerModifyAt(bot, p);
            reserved |= BlueprintProjects.reserved(world, p);
        }
        clear &= VillageSettlements.constructionClear(world, bot.getUuid(), center);
        // Personal space is distinct even before either resident buys a title.
        clear &= !ResidentHomeBases.get(bot.getServer()).occupied(bot.getUuid(),dimension(world),center);
        boolean safe = WalkTerrain.standable(world, center);
        if (selecting) {
            for (BlockPos p : BlockPos.iterate(center.add(-4, 0, -2), center.add(2, 0, 5))) {
                var floor = world.getBlockState(p.down());
                safe &= WalkTerrain.standable(world, p) && emptyOrWildPlant(world.getBlockState(p))
                        && emptyOrWildPlant(world.getBlockState(p.up())) && world.getBlockState(p.up(2)).isAir()
                        && (floor.isIn(BlockTags.DIRT) || floor.isOf(Blocks.STONE)
                            || floor.isOf(Blocks.SAND) || floor.isOf(Blocks.GRAVEL));
            }
        }
        return new HomeBasePolicy.Candidate(true, unclaimed, village, !clear, safe, reserved).legal();
    }

    static boolean readyForPaidHome(ServerPlayerEntity bot) {
        var base = ResidentHomeBases.get(bot.getServer()).base(bot.getUuid());
        return base != null && !base.temporary() && base.dimension().equals(dimension(bot.getServerWorld()))
                && (base.stage() == Stage.C || base.stage() == Stage.SETTLED)
                && (paidResidenceApproved(bot)
                    || legalArea(bot,base.pos(),false) && stations(bot,base.pos()) && farmAndShelter(bot,base.pos()));
    }

    private static boolean paidResidenceApproved(ServerPlayerEntity bot) {
        var world = bot.getServerWorld();
        var pending = VillageLandPurchases.pendingResidenceCenter(world,bot.getUuid());
        return pending != null && VillageLandPurchases.residenceApproved(world,bot.getUuid(),pending);
    }

    static Step advance(ServerPlayerEntity bot) {
        if (!IndependentAutonomy.homeWorkAllowed(bot)) return Step.waitFor("higher_priority_order_or_self_care");
        var state = ResidentHomeBases.get(bot.getServer());
        var base = state.base(bot.getUuid());
        if (base == null || base.temporary() || !base.dimension().equals(dimension(bot.getServerWorld())))
            return Step.waitFor("legal_wilderness_site");
        if (base.stage() == Stage.C && VillageSettlements.settledHome(bot.getServerWorld(),bot.getUuid()) != null) {
            state.put(bot.getUuid(),base.stage(Stage.SETTLED));
            return new Step(null,true,"paid_home_settled");
        }
        if (!legalArea(bot, base.pos(), false)) return Step.waitFor("base_unloaded_or_protected");
        if (base.stage() == Stage.SETTLED) return Step.waitFor("paid_home_settled");
        BlockPos p = base.pos();
        boolean stations = stations(bot, p);
        if (!stations) return stationStep(bot, p);
        if (base.stage() == Stage.A) {
            state.put(bot.getUuid(), base.stage(HomeBasePolicy.advance(base.stage(), true, false, false)));
            return new Step(null, true, "stage_B");
        }
        var shelter = shelter(p);
        for (var cell : shelter.entrySet()) {
            if (ownPlanks(bot, cell.getKey())) continue;
            return placeOrCraft(bot, cell.getKey(), Items.OAK_PLANKS, cell.getValue());
        }
        if (slot(bot,Items.WATER_BUCKET) >= 0 && !waterNearby(bot.getServerWorld(),p.add(0,-1,4)))
            return waterStep(bot,p);
        for (int x = -1; x <= 1; x++) {
            BlockPos crop = p.add(x, 0, 4);
            if (!bot.getServerWorld().getBlockState(crop).isOf(Blocks.WHEAT)
                    || !VillageSettlements.witnessedConstruction(bot.getServerWorld(), bot.getUuid(), crop))
                return farmStep(bot, crop);
        }
        if (base.stage() == Stage.B) {
            state.put(bot.getUuid(), base.stage(HomeBasePolicy.advance(base.stage(), true, true, false)));
            return new Step(null, true, "stage_C_paid_land_required");
        }
        boolean settled = VillageSettlements.settledHome(bot.getServerWorld(), bot.getUuid()) != null;
        if (settled) state.put(bot.getUuid(), base.stage(HomeBasePolicy.advance(base.stage(), true, true, true)));
        return Step.waitFor(settled ? "paid_home_settled" : "paid_land_and_home");
    }

    private static boolean own(ServerPlayerEntity bot, BlockPos p, BlockState expected) {
        var world = bot.getServerWorld();
        return WalkTerrain.loaded(world, p) && world.getBlockState(p).getBlock() == expected.getBlock()
                && VillageSettlements.witnessedConstruction(world, bot.getUuid(), p);
    }
    private static boolean ownPlanks(ServerPlayerEntity bot, BlockPos p) {
        var world = bot.getServerWorld();
        return WalkTerrain.loaded(world,p) && world.getBlockState(p).isIn(BlockTags.PLANKS)
                && VillageSettlements.witnessedConstruction(world,bot.getUuid(),p);
    }
    private static boolean farmAndShelter(ServerPlayerEntity bot, BlockPos p) {
        if (!shelter(p).keySet().stream().allMatch(cell -> ownPlanks(bot,cell))) return false;
        for (int x = -1; x <= 1; x++) {
            var crop = p.add(x,0,4);
            if (!own(bot,crop,Blocks.WHEAT.getDefaultState())
                    || !own(bot,crop.down(),Blocks.FARMLAND.getDefaultState())) return false;
        }
        return true;
    }
    private static boolean stations(ServerPlayerEntity bot, BlockPos p) {
        return own(bot, p.add(-2, 0, 0), Blocks.CRAFTING_TABLE.getDefaultState())
                && own(bot, p.add(-2, 0, 1), Blocks.FURNACE.getDefaultState())
                && own(bot, p.add(-2, 0, 2), Blocks.CHEST.getDefaultState())
                && own(bot, p.add(1, 0, 1), Blocks.WHITE_BED.getDefaultState())
                && own(bot, p.add(2, 0, 1), Blocks.WHITE_BED.getDefaultState());
    }
    private static Step stationStep(ServerPlayerEntity bot, BlockPos p) {
        Item[] items = { Items.CRAFTING_TABLE, Items.FURNACE, Items.CHEST, Items.WHITE_BED };
        BlockPos[] cells = { p.add(-2,0,0), p.add(-2,0,1), p.add(-2,0,2), p.add(1,0,1) };
        for (int i = 0; i < items.length; i++) {
            BlockState block = ((BlockItem)items[i]).getBlock().getDefaultState();
            if (own(bot, cells[i], block) && (items[i] != Items.WHITE_BED || own(bot, cells[i].east(), block))) continue;
            return placeOrCraft(bot, cells[i], items[i], block);
        }
        return Step.waitFor("station_witness");
    }

    private static Map<BlockPos, BlockState> shelter(BlockPos p) {
        var cells = new LinkedHashMap<BlockPos, BlockState>();
        var planks = Blocks.OAK_PLANKS.getDefaultState();
        for (int x = -1; x <= 2; x++) for (int y = 0; y <= 1; y++) cells.put(p.add(x,y,-2), planks);
        for (int y = 0; y <= 1; y++) cells.put(p.add(2,y,0), planks);
        for (int x = -1; x <= 2; x++) for (int z = -2; z <= 1; z++) cells.put(p.add(x,2,z), planks);
        return cells;
    }

    private static Step approach(ServerPlayerEntity bot, BlockPos target) {
        if (target.isWithinDistance(bot.getEyePos(), 3.5)
                && !bot.getBoundingBox().intersects(new Box(target))) return null;
        // Ground-level approaches let WorkWalk handle real slopes; no teleport or vertical shortcut.
        var base = ResidentHomeBases.get(bot.getServer()).base(bot.getUuid());
        for (Direction d : Direction.Type.HORIZONTAL) {
            var stand = new BlockPos(target.getX(), base.pos().getY(), target.getZ()).offset(d, 2);
            if (ChatOrderIntake.safeStart(bot, stand)) return new Step(stand, false, "walk_to_camp_work");
        }
        return Step.waitFor("loaded_camp_approach");
    }
    private static boolean permitted(ServerPlayerEntity bot, BlockPos p) {
        var world = bot.getServerWorld();
        return WalkTerrain.loaded(world,p) && world.canPlayerModifyAt(bot,p)
                && LandAuthority.mayPlacePublicRemains(world,bot.getUuid(),p) && LandAuthority.mayTraverse(bot,p)
                && !BlueprintProjects.reserved(world,p) && VillageSettlements.constructionClear(world,bot.getUuid(),p);
    }

    private static Step placeOrCraft(ServerPlayerEntity bot, BlockPos p, Item item, BlockState block) {
        var motion = approach(bot, p);
        if (motion != null) return motion;
        var clearing = clearPlant(bot,p);
        if (clearing != null) return clearing;
        int slot = slot(bot,item);
        if (slot < 0 && item == Items.OAK_PLANKS) {
            for (int i = 0; i < 36; i++) {
                var candidate = bot.getInventory().getStack(i);
                if (!candidate.isEmpty() && !candidate.hasNbt() && candidate.getItem() instanceof BlockItem plank
                        && plank.getBlock().getDefaultState().isIn(BlockTags.PLANKS)) {
                    slot = i; item = candidate.getItem(); block = plank.getBlock().getDefaultState(); break;
                }
            }
        }
        if (slot < 0) return craftStep(bot,item);
        var cells = new LinkedHashMap<BlockPos, BlockState>();
        if (item == Items.WHITE_BED) {
            if (!bot.getServerWorld().getDimension().bedWorks()) return Step.waitFor("bed_dimension");
            var headApproach = approach(bot,p.east());
            if (headApproach != null) return headApproach;
            var headClearing = clearPlant(bot,p.east());
            if (headClearing != null) return headClearing;
            cells.put(p, block.with(BedBlock.FACING, Direction.EAST).with(BedBlock.PART, BedPart.FOOT));
            cells.put(p.east(), block.with(BedBlock.FACING, Direction.EAST).with(BedBlock.PART, BedPart.HEAD));
        } else cells.put(p, block);
        var stack = bot.getInventory().getStack(slot);
        boolean placed = HomeBasePolicy.place(stack.getCount(), stack.hasNbt(), () -> placeCells(bot,cells), stack::decrement);
        if (placed) bot.getInventory().markDirty();
        return new Step(null,placed,placed ? "camp_block_placed" : "camp_placement_blocked");
    }

    /** Atomic two-cell beds: validate both cells first and roll back a partial world write. */
    private static boolean placeCells(ServerPlayerEntity bot, Map<BlockPos, BlockState> cells) {
        var world = bot.getServerWorld();
        for (var cell : cells.entrySet()) {
            var p = cell.getKey();
            if (!permitted(bot,p) || !WalkTerrain.loaded(world,p.down()) || !world.getBlockState(p).isAir()
                    || !world.getOtherEntities(null,new Box(p),e -> e.isCollidable() && !e.isSpectator()).isEmpty()
                    || !p.isWithinDistance(bot.getEyePos(),3.5)) return false;
            // Roof planks may attach to a previous cell; beds and stations need full dry support.
            if (!cell.getValue().isIn(BlockTags.PLANKS)
                    && !WalkTerrain.support(world.getBlockState(p.down()),world,p.down())) return false;
        }
        var written = new ArrayList<BlockPos>();
        for (var cell : cells.entrySet()) {
            if (!world.setBlockState(cell.getKey(),cell.getValue(),2)) {
                written.forEach(p -> world.setBlockState(p,Blocks.AIR.getDefaultState(),2));
                return false;
            }
            written.add(cell.getKey());
        }
        cells.forEach((p,block) -> VillageSettlements.rememberConstruction(world,bot.getUuid(),p,block));
        cells.forEach((p,block) -> world.updateNeighbors(p,block.getBlock()));
        return true;
    }

    private static Step farmStep(ServerPlayerEntity bot, BlockPos crop) {
        var motion = approach(bot,crop);
        if (motion != null) return motion;
        var clearing = clearPlant(bot,crop);
        if (clearing != null) return clearing;
        var world = bot.getServerWorld();
        var soil = crop.down();
        if (!permitted(bot,crop) || !permitted(bot,soil) || !world.getBlockState(crop).isAir())
            return Step.waitFor("farm_protected_or_occupied");
        int seed = slot(bot,Items.WHEAT_SEEDS);
        if (seed < 0 || world.getLightLevel(crop) < 8) return Step.waitFor("camp_seeds_or_daylight");
        // Vanilla crops can grow on dry farmland. Hydrate from existing loaded water/rain only;
        // no invented water source, bucket or soil is introduced by the camp routine.
        boolean wet = world.hasRain(crop);
        for (BlockPos water : BlockPos.iterate(soil.add(-4,0,-4),soil.add(4,1,4))) {
            if (!WalkTerrain.loaded(world,water)) return Step.waitFor("farm_water_survey_unloaded");
            wet |= world.getFluidState(water).isIn(FluidTags.WATER);
        }
        if (!world.getBlockState(soil).isOf(Blocks.FARMLAND)) {
            int hoe = -1;
            for (int i = 0; i < 36; i++) if (bot.getInventory().getStack(i).getItem() instanceof HoeItem) { hoe = i; break; }
            if (hoe < 0) return craftStep(bot,Items.WOODEN_HOE);
            var old = world.getBlockState(soil);
            if (!old.isOf(Blocks.GRASS_BLOCK) && !old.isOf(Blocks.DIRT) && !old.isOf(Blocks.DIRT_PATH))
                return Step.waitFor("farm_tillable_soil");
            if (!world.setBlockState(soil,Blocks.FARMLAND.getDefaultState().with(FarmlandBlock.MOISTURE,wet ? 7 : 0)))
                return Step.waitFor("farm_till_failed");
            bot.getInventory().getStack(hoe).damage(1,bot,p -> p.sendToolBreakStatus(Hand.MAIN_HAND));
            bot.getInventory().markDirty();
            VillageSettlements.rememberConstruction(world,bot.getUuid(),soil,world.getBlockState(soil));
            return new Step(null,true,"camp_farmland_tilled");
        }
        var stack = bot.getInventory().getStack(seed);
        boolean planted = HomeBasePolicy.place(stack.getCount(),stack.hasNbt(),
                () -> world.setBlockState(crop,Blocks.WHEAT.getDefaultState()),stack::decrement);
        if (planted) {
            VillageSettlements.rememberConstruction(world,bot.getUuid(),crop,world.getBlockState(crop));
            bot.getInventory().markDirty();
        }
        return new Step(null,planted,"camp_seed_planted");
    }

    private static boolean waterNearby(ServerWorld world, BlockPos soil) {
        for (BlockPos water : BlockPos.iterate(soil.add(-4,0,-4),soil.add(4,1,4)))
            if (WalkTerrain.loaded(world,water) && world.getFluidState(water).isIn(FluidTags.WATER)) return true;
        return false;
    }

    private static boolean emptyOrWildPlant(BlockState block) {
        return block.isAir() || block.isOf(Blocks.GRASS) || block.isOf(Blocks.FERN)
                || block.isOf(Blocks.TALL_GRASS) || block.isOf(Blocks.LARGE_FERN);
    }
    private static Step clearPlant(ServerPlayerEntity bot, BlockPos p) {
        var world = bot.getServerWorld();
        var block = world.getBlockState(p);
        if (block.isAir() || !emptyOrWildPlant(block)) return null;
        if (!permitted(bot,p) || !WorkWalk.reachable(bot,p)) return Step.waitFor("wild_plant_protected_or_unreachable");
        if (block.isOf(Blocks.TALL_GRASS) || block.isOf(Blocks.LARGE_FERN)) {
            if (!permitted(bot,p.up()) || !permitted(bot,p.down())) return Step.waitFor("wild_plant_partner_protected");
        }
        boolean cleared = bot.interactionManager.tryBreakBlock(p);
        return new Step(null,cleared,"camp_wild_plant_clearance");
    }

    /** A supplied real bucket may irrigate a closed, above-ground basin made of real blocks. */
    private static Step waterStep(ServerPlayerEntity bot, BlockPos base) {
        var world = bot.getServerWorld();
        if (world.getDimension().ultrawarm()) return Step.waitFor("water_evaporates_in_dimension");
        var source = base.add(-3,0,4);
        for (Direction side : Direction.Type.HORIZONTAL) {
            var wall = source.offset(side);
            if (!ownPlanks(bot,wall)) return placeOrCraft(bot,wall,Items.OAK_PLANKS,Blocks.OAK_PLANKS.getDefaultState());
        }
        var motion = approach(bot,source);
        if (motion != null) return motion;
        var clearing = clearPlant(bot,source);
        if (clearing != null) return clearing;
        int slot = slot(bot,Items.WATER_BUCKET);
        if (slot < 0 || !permitted(bot,source) || !world.getBlockState(source).isAir()
                || !world.getBlockState(source.down()).isSolidBlock(world,source.down())
                || !world.getOtherEntities(null,new Box(source)).isEmpty()) return Step.waitFor("contained_water_site");
        var hit = new BlockHitResult(Vec3d.ofCenter(source.down()).add(0,0.5,0),Direction.UP,source.down(),false);
        if (!((BucketItem)Items.WATER_BUCKET).placeFluid(bot,world,source,hit)) return Step.waitFor("water_placement_failed");
        bot.getInventory().setStack(slot,new ItemStack(Items.BUCKET));
        bot.getInventory().markDirty();
        VillageSettlements.rememberConstruction(world,bot.getUuid(),source,world.getBlockState(source));
        return new Step(null,true,"camp_real_bucket_irrigation");
    }

    private static int slot(ServerPlayerEntity bot, Item item) {
        for (int i = 0; i < 36; i++) {
            var stack = bot.getInventory().getStack(i);
            if (stack.isOf(item) && !stack.isEmpty() && !stack.hasNbt()) return i;
        }
        return -1;
    }
    private static int count(ServerPlayerEntity bot, Item item) {
        int count = 0;
        for (int i = 0; i < 36; i++) {
            var stack = bot.getInventory().getStack(i);
            if (stack.isOf(item) && !stack.hasNbt()) count += stack.getCount();
        }
        return count;
    }
    private static Step craftStep(ServerPlayerEntity bot, Item item) {
        var base = ResidentHomeBases.get(bot.getServer()).base(bot.getUuid());
        var bench = base.pos().add(-2,0,0);
        if (item != Items.CRAFTING_TABLE && item != Items.OAK_PLANKS && !WorkWalk.reachable(bot,bench))
            return ChatOrderIntake.safeStart(bot,base.pos())
                    ? new Step(base.pos(),false,"return_to_camp_bench") : Step.waitFor("safe_bench_approach");
        return new Step(null,craft(bot,item),"camp_material:" + Registries.ITEM.getId(item));
    }
    private static boolean craft(ServerPlayerEntity bot, Item output) {
        Item planks = null;
        for (int i = 0; i < 36; i++) {
            var stack = bot.getInventory().getStack(i);
            if (!stack.hasNbt() && stack.getItem() instanceof BlockItem block && block.getBlock().getDefaultState().isIn(BlockTags.PLANKS)) {
                if (planks == null || count(bot,stack.getItem()) > count(bot,planks)) planks = stack.getItem();
            }
        }
        if (planks != null) {
            Map<Integer,Item> layout = new LinkedHashMap<>();
            String recipe = Registries.ITEM.getId(output).getPath();
            if (output == Items.CRAFTING_TABLE) layout.putAll(Map.of(0,planks,1,planks,2,planks,3,planks));
            if (output == Items.CHEST) for (int i : new int[]{0,1,2,3,5,6,7,8}) layout.put(i,planks);
            if (output == Items.WHITE_BED) layout.putAll(Map.of(0,Items.WHITE_WOOL,1,Items.WHITE_WOOL,2,Items.WHITE_WOOL,3,planks,4,planks,5,planks));
            if (output == Items.WOODEN_HOE) layout.putAll(Map.of(0,planks,1,planks,4,Items.STICK,7,Items.STICK));
            if (!layout.isEmpty() && IndependentAutonomy.craft(bot,new Identifier("minecraft",recipe),output,
                    output == Items.CRAFTING_TABLE ? 2 : 3,layout)) return true;
            if (output == Items.WOODEN_HOE && count(bot,Items.STICK) < 2
                    && IndependentAutonomy.craft(bot,new Identifier("minecraft:stick"),Items.STICK,2,Map.of(0,planks,2,planks))) return true;
        }
        if (output == Items.FURNACE && CraftProfessions.stage0Craft(bot,output)) return true;
        // Convert real logs, one vanilla recipe at a time, including the shelter's oak planks.
        for (int i = 0; i < 36; i++) {
            var stack = bot.getInventory().getStack(i);
            if (stack.hasNbt() || !(stack.getItem() instanceof BlockItem block) || !block.getBlock().getDefaultState().isIn(BlockTags.LOGS)) continue;
            var log = Registries.ITEM.getId(stack.getItem());
            String species = log.getPath().replaceFirst("^stripped_", "").replaceFirst("_(log|wood|stem|hyphae)$", "");
            var recipe = new Identifier("minecraft",species + "_planks");
            if (log.getNamespace().equals("minecraft") && Registries.ITEM.containsId(recipe)
                    && IndependentAutonomy.craft(bot,recipe,Registries.ITEM.get(recipe),2,Map.of(0,stack.getItem()))) return true;
        }
        return false;
    }
}
