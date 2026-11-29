package dev.societybots.fabric;

import dev.societybots.core.FarmingPolicy;
import java.util.*;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.CropBlock;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.item.HoeItem;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

/** Player-backed crop tasks for an explicitly registered field. No crop or item is simulated. */
final class FarmProfession {
    private enum Crop {
        WHEAT(Blocks.WHEAT, Items.WHEAT_SEEDS, "小麦"),
        CARROT(Blocks.CARROTS, Items.CARROT, "胡萝卜"),
        POTATO(Blocks.POTATOES, Items.POTATO, "马铃薯"),
        BEETROOT(Blocks.BEETROOTS, Items.BEETROOT_SEEDS, "甜菜根");

        final Block block;
        final Item seed;
        final String label;
        Crop(Block block, Item seed, String label) {
            this.block = block;
            this.seed = seed;
            this.label = label;
        }
        boolean mature(BlockState state) { return state.isOf(block) && ((CropBlock) block).isMature(state); }
        boolean isDrop(Item item) {
            return item == seed || switch (this) {
                case WHEAT -> item == Items.WHEAT;
                case POTATO -> item == Items.POISONOUS_POTATO;
                case BEETROOT -> item == Items.BEETROOT;
                case CARROT -> false;
            };
        }
    }

    private enum Step { TILL, PLANT, HARVEST }
    private record Candidate(BlockPos target, Crop crop, Step step, double score) {}
    private record Drop(Item item, int count) {}
    private record Harvest(WorkSites.Pin area, List<Crop> variants, long expires, Map<UUID, Drop> items) {}
    // Single server thread. Values contain IDs only, not references back to the weak-key Bot.
    private static final Map<ServerPlayerEntity, Harvest> DROPS = new WeakHashMap<>();

    private FarmProfession() {}

    static boolean supports(String variant) { return FarmingPolicy.parse(variant).isPresent(); }
    static void retire(ServerPlayerEntity bot) { if (bot != null) DROPS.remove(bot); }

    static Optional<ProfessionActions.Action> choose(ServerPlayerEntity bot, WorkSites.Pin area, String variant) {
        if (bot == null || area == null || area.kind() != WorkSites.Kind.AREA || !area.in(bot.getServerWorld()))
            return Optional.empty();
        var operation=FarmingPolicy.parse(variant).orElse(null);
        if(operation==null) return Optional.empty();
        var mode=operation.mode();
        var crops=operation.crops().stream().map(crop->Crop.valueOf(crop.name())).toList();
        boolean mayPlant=mode==FarmingPolicy.Mode.FULL || mode==FarmingPolicy.Mode.SOW;
        boolean mayHarvest=mode==FarmingPolicy.Mode.FULL || mode==FarmingPolicy.Mode.HARVEST;

        var drops = DROPS.get(bot);
        if (mayHarvest && drops != null && drops.area().equals(area) && drops.variants().equals(crops)
                && drops.expires() > bot.getServerWorld().getTime()) {
            var pickup = pickupAction(bot, drops);
            if (pickup.isPresent()) return pickup;
        }

        Crop availableSeed = null;
        for (var crop : crops) {
            if (slot(bot, crop.seed) >= 0) { availableSeed = crop; break; }
        }
        boolean mayTill=(mode==FarmingPolicy.Mode.TILL || mode==FarmingPolicy.Mode.FULL && availableSeed!=null)
                && hoeSlot(bot)>=0;
        var world = bot.getServerWorld();
        var anchor = area.position();
        int r = area.radius(), h = Math.min(r, 4);
        Candidate best = null, tillage = null;
        for (var soil : BlockPos.iterate(anchor.add(-r, -h, -r), anchor.add(r, h - 1, r))) {
            var cropPos = soil.up();
            if (!WorkWalk.loaded(world, soil) || !WorkWalk.loaded(world, cropPos)) continue;
            var ground=world.getBlockState(soil);
            if(!ground.isOf(Blocks.FARMLAND)) {
                if(mayTill && tillable(ground) && world.getBlockState(cropPos).isAir()) {
                    double score=score(bot,soil);
                    if((tillage==null || score<tillage.score()) && permitted(bot,area,soil,cropPos)
                            && !occupied(bot,cropPos))
                        tillage=new Candidate(soil.toImmutable(),null,Step.TILL,score);
                }
                continue;
            }
            var state = world.getBlockState(cropPos);
            Crop found = null;
            boolean harvest = !state.isAir();
            if (harvest) {
                if(!mayHarvest) continue;
                for (var crop : crops) {
                    if (crop.mature(state)) { found = crop; break; }
                }
            } else {
                if(!mayPlant) continue;
                found = availableSeed;
            }
            if (found == null) continue;
            BlockPos aim = harvest ? cropPos : soil;
            double score = score(bot,aim);
            // Fill accessible empty tillage first so a harvest–replant loop does not leave bare farmland.
            if (harvest) score += 1;
            if ((best == null || score < best.score()) && mayFarm(bot, area, soil, cropPos))
                best = new Candidate(aim.toImmutable(), found, harvest?Step.HARVEST:Step.PLANT, score);
        }
        // Never keep expanding land while there is already a live crop or sowing action to service.
        var winner=best==null?tillage:best;
        if(winner==null) return Optional.empty();
        var action=switch(winner.step()) {
            case TILL -> new ProfessionActions.Action("用自带锄头开垦空置泥土",
                    winner.target(),true,()->till(bot,area,winner.target(),mode,crops));
            case PLANT -> new ProfessionActions.Action("使用背包里的种子播种"+winner.crop().label,
                    winner.target(),true,()->plant(bot,area,winner.target(),winner.crop()));
            case HARVEST -> new ProfessionActions.Action("收割成熟"+winner.crop().label,
                    winner.target(),true,()->harvest(bot,area,crops,winner.target(),winner.crop()));
        };
        return Optional.of(action);
    }

    private static double score(ServerPlayerEntity bot,BlockPos aim) {
        double d=bot.getEyePos().squaredDistanceTo(Vec3d.ofCenter(aim));
        return d<=16 && !WorkWalk.reachable(bot,aim)?d+16:d;
    }

    private static boolean mayFarm(ServerPlayerEntity bot, WorkSites.Pin area, BlockPos soil, BlockPos cropPos) {
        return permitted(bot,area,soil,cropPos) && bot.getServerWorld().getBlockState(soil).isOf(Blocks.FARMLAND);
    }
    private static boolean permitted(ServerPlayerEntity bot,WorkSites.Pin area,BlockPos soil,BlockPos cropPos) {
        var world = bot.getServerWorld();
        return area.in(world) && area.covers(soil) && area.covers(cropPos)
                && WorkWalk.loaded(world, soil) && WorkWalk.loaded(world, cropPos)
                && world.canPlayerModifyAt(bot, soil) && world.canPlayerModifyAt(bot, cropPos)
                && LandAuthority.mayWork(bot, soil) && LandAuthority.mayWork(bot, cropPos);
    }

    private static boolean tillable(BlockState state) {
        return state.isOf(Blocks.DIRT) || state.isOf(Blocks.GRASS_BLOCK) || state.isOf(Blocks.DIRT_PATH);
    }
    private static boolean occupied(ServerPlayerEntity bot,BlockPos top) {
        return !bot.getServerWorld().getEntitiesByClass(LivingEntity.class,new Box(top),LivingEntity::isAlive).isEmpty();
    }
    private static int hoeSlot(ServerPlayerEntity bot) {
        for(int i=0;i<36;i++) if(bot.getInventory().getStack(i).getItem() instanceof HoeItem) return i;
        return -1;
    }
    private static boolean till(ServerPlayerEntity bot,WorkSites.Pin area,BlockPos soil,
                                FarmingPolicy.Mode mode,List<Crop> eligibleCrops) {
        var world=bot.getServerWorld();
        var top=soil.up();
        int hoe=hoeSlot(bot);
        if(hoe<0 || (mode==FarmingPolicy.Mode.FULL && eligibleCrops.stream().noneMatch(crop->slot(bot,crop.seed)>=0))
                || !permitted(bot,area,soil,top) || !tillable(world.getBlockState(soil))
                || !world.getBlockState(top).isAir() || occupied(bot,top) || !WorkWalk.reachable(bot,soil)) return false;
        // Grass and dirt are full cubes; the vanilla dirt path is 15/16 tall.
        double topY=world.getBlockState(soil).isOf(Blocks.DIRT_PATH)?.936:.999;
        var hit=world.raycast(new RaycastContext(bot.getEyePos(),new Vec3d(soil.getX()+.5,soil.getY()+topY,soil.getZ()+.5),
                RaycastContext.ShapeType.OUTLINE,RaycastContext.FluidHandling.NONE,bot));
        if(hit.getType()!=HitResult.Type.BLOCK || !hit.getBlockPos().equals(soil) || hit.getSide()!=Direction.UP) return false;
        LiveWork.equip(bot,hoe);
        var hand=bot.getMainHandStack();
        if(!(hand.getItem() instanceof HoeItem)) return false;
        var result=bot.interactionManager.interactBlock(bot,world,hand,Hand.MAIN_HAND,hit);
        if(!result.isAccepted() || !world.getBlockState(soil).isOf(Blocks.FARMLAND)) return false;
        bot.swingHand(Hand.MAIN_HAND,true);
        return true;
    }

    private static boolean harvest(ServerPlayerEntity bot, WorkSites.Pin area, List<Crop> variants, BlockPos cropPos, Crop crop) {
        var world = bot.getServerWorld();
        if (!mayFarm(bot, area, cropPos.down(), cropPos) || !WorkWalk.reachable(bot, cropPos)
                || !crop.mature(world.getBlockState(cropPos))) return false;
        int empty = bot.getInventory().getEmptySlot();
        if (empty >= 0) LiveWork.equip(bot, empty); // bare hands preserve any tool and still use vanilla loot
        var spot = new Box(cropPos).expand(0.35, 0.5, 0.35);
        var before = new HashSet<UUID>();
        for (var item : world.getEntitiesByClass(ItemEntity.class, spot, e -> !e.isRemoved()))
            before.add(item.getUuid());
        if (!bot.interactionManager.tryBreakBlock(cropPos) || !world.getBlockState(cropPos).isAir()) return false;
        var items = new LinkedHashMap<UUID, Drop>();
        var previous = DROPS.get(bot);
        if (previous != null && previous.area().equals(area) && previous.variants().equals(variants)
                && previous.expires() > world.getTime()) {
            for (var entry : previous.items().entrySet())
                if (tracked(bot, area, entry.getKey(), entry.getValue()) != null) items.put(entry.getKey(), entry.getValue());
        }
        for (var item : world.getEntitiesByClass(ItemEntity.class, spot,
                e -> !e.isRemoved() && !before.contains(e.getUuid()) && crop.isDrop(e.getStack().getItem()))) {
            if (items.size() >= 32) break;
            items.put(item.getUuid(), new Drop(item.getStack().getItem(), item.getStack().getCount()));
        }
        if (!items.isEmpty()) DROPS.put(bot, new Harvest(area, variants, world.getTime() + 200,
                Collections.unmodifiableMap(items)));
        bot.swingHand(Hand.MAIN_HAND, true);
        return true;
    }

    private static ItemEntity tracked(ServerPlayerEntity bot, WorkSites.Pin area, UUID id, Drop drop) {
        var world = bot.getServerWorld();
        if (!(world.getEntity(id) instanceof ItemEntity item) || item.isRemoved()
                || !item.getStack().isOf(drop.item())
                || !FarmingPolicy.remainsTracked(drop.count(), item.getStack().getCount())
                || !area.in(world) || !area.covers(item.getBlockPos())
                || !WorkWalk.loaded(world, item.getBlockPos()) || !LandAuthority.mayWork(bot, item.getBlockPos())) return null;
        return item;
    }

    private static final double PICKUP_RADIUS_SQUARED = 2.25;
    private static Optional<ProfessionActions.Action> pickupAction(ServerPlayerEntity bot, Harvest harvest) {
        for (var entry : harvest.items().entrySet()) {
            var item = tracked(bot, harvest.area(), entry.getKey(), entry.getValue());
            if (item == null || item.cannotPickup() || !hasRoom(bot, item)) continue;
            var target = pickupStand(bot, item);
            if (target == null) continue;
            var id = entry.getKey();
            var drop = entry.getValue();
            return Optional.of(new ProfessionActions.Action("拾取刚才实际收割的掉落物", target, false, () -> {
                if (DROPS.get(bot) != harvest || bot.getServerWorld().getTime() >= harvest.expires()) return false;
                var current = tracked(bot, harvest.area(), id, drop);
                if (current == null || current.cannotPickup() || bot.squaredDistanceTo(current) > PICKUP_RADIUS_SQUARED
                        || !bot.getBoundingBox().expand(1.0, 0.5, 1.0).intersects(current.getBoundingBox())
                        || !pickupSight(bot, bot.getEyePos(), current))
                    return false;
                int before = current.getStack().getCount();
                current.onPlayerCollision(bot);
                return current.isRemoved() || current.getStack().getCount() < before;
            }));
        }
        return Optional.empty();
    }

    private static boolean hasRoom(ServerPlayerEntity bot, ItemEntity item) {
        var inventory = bot.getInventory();
        if (inventory.getEmptySlot() >= 0) return true;
        var offered = item.getStack();
        for (int i = 0; i < 36; i++) {
            var stack = inventory.getStack(i);
            if (stack.isOf(offered.getItem()) && stack.getCount() < stack.getMaxCount()
                    && Objects.equals(stack.getNbt(), offered.getNbt())) return true;
        }
        return false;
    }

    private static BlockPos pickupStand(ServerPlayerEntity bot, ItemEntity item) {
        if (bot.squaredDistanceTo(item) <= PICKUP_RADIUS_SQUARED
                && bot.getBoundingBox().expand(1.0, 0.5, 1.0).intersects(item.getBoundingBox())
                && pickupSight(bot, bot.getEyePos(), item)) return bot.getBlockPos();
        var world = bot.getServerWorld();
        var origin = item.getBlockPos();
        BlockPos closest = null;
        double distance = Double.MAX_VALUE;
        for (var p : BlockPos.iterate(origin.add(-1, 0, -1), origin.add(1, 0, 1))) {
            if (p.getY() != bot.getBlockY() || !WorkWalk.loaded(world, p) || !WorkWalk.loaded(world, p.up())
                    || !WorkWalk.loaded(world, p.down()) || !world.getBlockState(p).isAir()
                    || !world.getBlockState(p.up()).isAir() || !world.getBlockState(p.down()).isFullCube(world, p.down())
                    || !LandAuthority.mayWork(bot, p)
                    || item.getPos().squaredDistanceTo(Vec3d.ofBottomCenter(p)) > PICKUP_RADIUS_SQUARED
                    || !pickupSight(bot, Vec3d.ofBottomCenter(p).add(0, bot.getStandingEyeHeight(), 0), item)) continue;
            double cost = bot.squaredDistanceTo(Vec3d.ofBottomCenter(p));
            if (cost < distance) { distance = cost; closest = p.toImmutable(); }
        }
        return closest;
    }

    private static boolean pickupSight(ServerPlayerEntity bot, Vec3d eye, ItemEntity item) {
        return bot.getServerWorld().raycast(new RaycastContext(eye, item.getBoundingBox().getCenter(),
                RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, bot)).getType() == HitResult.Type.MISS;
    }

    private static boolean plant(ServerPlayerEntity bot, WorkSites.Pin area, BlockPos soil, Crop crop) {
        var world = bot.getServerWorld();
        var cropPos = soil.up();
        int seed = slot(bot, crop.seed);
        if (seed < 0 || !mayFarm(bot, area, soil, cropPos) || !WorkWalk.reachable(bot, soil)
                || !world.getBlockState(cropPos).isAir() || !crop.block.getDefaultState().canPlaceAt(world, cropPos))
            return false;
        // Farmland is 15/16 of a block high; aim just inside the top, not at the side.
        var point = new Vec3d(soil.getX() + .5, soil.getY() + .936, soil.getZ() + .5);
        var hit = world.raycast(new RaycastContext(bot.getEyePos(), point, RaycastContext.ShapeType.OUTLINE,
                RaycastContext.FluidHandling.NONE, bot));
        if (hit.getType() != HitResult.Type.BLOCK || !hit.getBlockPos().equals(soil) || hit.getSide() != Direction.UP)
            return false;
        LiveWork.equip(bot, seed);
        var hand = bot.getMainHandStack();
        if (!hand.isOf(crop.seed)) return false;
        int previousCount = hand.getCount();
        var result = bot.interactionManager.interactBlock(bot, world, hand, Hand.MAIN_HAND, hit);
        if (!result.isAccepted() || !world.getBlockState(cropPos).isOf(crop.block)
                || bot.getMainHandStack().getCount() != previousCount - 1) return false;
        bot.swingHand(Hand.MAIN_HAND, true);
        return true;
    }

    private static int slot(ServerPlayerEntity bot, Item item) {
        for (int slot = 0; slot < 36; slot++)
            if (bot.getInventory().getStack(slot).isOf(item)) return slot;
        return -1;
    }
}
