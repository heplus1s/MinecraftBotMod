package dev.societybots.fabric;

import java.util.List;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.transfer.v1.item.InventoryStorage;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.CropBlock;
import net.minecraft.block.entity.LootableContainerBlockEntity;
import net.minecraft.block.enums.ChestType;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameRules;

/** Server-thread, loaded-only physical work primitives. Caller owns authorization, range, and carried cargo. */
public final class LightWork {
    public enum Crop { MATURE_WHEAT, EMPTY_FARMLAND, OTHER, UNAVAILABLE }

    private LightWork() {}

    /** Chat work never treats permission to traverse as permission to harvest a claim or a village. */
    public static boolean safeNatural(ServerWorld world,java.util.UUID worker,java.util.UUID owner,BlockPos p) {
        if(owner==null || !WorkWalk.loaded(world,p) || !LandAuthority.mayActAutonomously(world,worker,p)
                || !LandAuthority.mayPlacePublicRemains(world,owner,p) || BlueprintProjects.reserved(world,p)) return false;
        var chunk=world.getChunkManager().getWorldChunk(p.getX()>>4,p.getZ()>>4);
        return chunk!=null && !VillageSettlements.villagesIn(world,chunk)
                && VillageSettlements.constructionClear(world,worker,p)
                && VillageSettlements.noForeignConstructionInBand(world,worker,p)
                && !ResidentHomeBases.get(world.getServer()).occupied(worker,world.getRegistryKey().getValue().toString(),p);
    }

    public static boolean naturalTarget(ServerWorld world,java.util.UUID worker,java.util.UUID owner,BlockPos p,boolean chop) {
        if(!safeNatural(world,worker,owner,p)) return false;
        var state=world.getBlockState(p);
        if(state.hasBlockEntity() || !state.getFluidState().isEmpty()) return false;
        if(!chop) return state.isOf(Blocks.SWEET_BERRY_BUSH) && state.get(net.minecraft.block.SweetBerryBushBlock.AGE)==3;
        if(!state.isIn(net.minecraft.registry.tag.BlockTags.LOGS)) return false;
        // Require a short rooted, leafy tree. Never leave inaccessible upper logs floating.
        BlockPos root=p;
        for(int i=0;i<6;i++) {
            if(!WorkWalk.loaded(world,root.down())) return false;
            if(!world.getBlockState(root.down()).isIn(net.minecraft.registry.tag.BlockTags.LOGS)) break;
            root=root.down();
        }
        if(!world.getBlockState(root.down()).isIn(net.minecraft.registry.tag.BlockTags.DIRT)) return false;
        if(p.getY()-root.getY()>4) return false;
        if(!WorkWalk.loaded(world,p.up()) || world.getBlockState(p.up()).isIn(net.minecraft.registry.tag.BlockTags.LOGS)) return false;
        for(BlockPos leaf:BlockPos.iterate(p.add(-2,0,-2),new BlockPos(p.getX()+2,root.getY()+7,p.getZ()+2))) {
            if(!WorkWalk.loaded(world,leaf)) continue;
            var leaves=world.getBlockState(leaf);
            if(leaves.getBlock() instanceof net.minecraft.block.LeavesBlock
                    && !leaves.get(net.minecraft.block.LeavesBlock.PERSISTENT)) return true;
        }
        return false;
    }

    public static BlockPos naturalApproach(ServerWorld world,BlockPos p,boolean chop) {
        if(!chop) return p;
        BlockPos root=p;
        for(int i=0;i<6 && WorkWalk.loaded(world,root.down())
                && world.getBlockState(root.down()).isIn(net.minecraft.registry.tag.BlockTags.LOGS);i++) root=root.down();
        return root;
    }

    public static List<ItemStack> harvestNatural(ServerWorld world,java.util.UUID worker,java.util.UUID owner,
                                                BlockPos p,boolean chop,Predicate<List<ItemStack>> canCarry) {
        if(!world.getServer().isOnThread() || !naturalTarget(world,worker,owner,p,chop)
                || !world.getGameRules().getBoolean(GameRules.DO_TILE_DROPS)) return List.of();
        var before=world.getBlockState(p);
        var loot=Block.getDroppedStacks(before,world,p,null).stream().filter(s->!s.isEmpty()).map(ItemStack::copy).toList();
        if(loot.isEmpty() || !canCarry.test(loot) || !naturalTarget(world,worker,owner,p,chop)
                || world.getBlockState(p)!=before) return List.of();
        return world.breakBlock(p,false)?loot:List.of();
    }

    /** Explicit farm/haul points may touch only owned containers/plots outside native villages. */
    public static boolean ownerWorksite(ServerWorld world,java.util.UUID owner,BlockPos p) {
        if(!WorkWalk.loaded(world,p) || !LandAuthority.ownsTitle(world,owner,p)
                || !LandAuthority.mayDoExplicitWork(world,owner,p) || BlueprintProjects.reserved(world,p)) return false;
        var chunk=world.getChunkManager().getWorldChunk(p.getX()>>4,p.getZ()>>4);
        return chunk!=null && !VillageSettlements.villagesIn(world,chunk);
    }

    private static boolean allowed(ServerWorld world, BlockPos pos, Predicate<BlockPos> permit) {
        if (world == null || pos == null || permit == null || !world.getServer().isOnThread()
                || !WorkWalk.loaded(world, pos)) return false;
        try { return permit.test(pos); }
        catch (RuntimeException unavailable) { return false; }
    }

    private static boolean plot(ServerWorld world, BlockPos p, Predicate<BlockPos> permit) {
        return allowed(world,p,permit) && allowed(world,p.down(),permit);
    }

    /** Accept farmland itself or its crop cell; keep the recorded source unchanged. */
    public static BlockPos cropCell(ServerWorld world, BlockPos recorded, Predicate<BlockPos> permit) {
        return allowed(world, recorded, permit) && world.getBlockState(recorded).isOf(Blocks.FARMLAND)
            ? recorded.up() : recorded;
    }

    public static Crop crop(ServerWorld world, BlockPos p, Predicate<BlockPos> permit) {
        if (!plot(world,p,permit)) return Crop.UNAVAILABLE;
        if (!world.getBlockState(p.down()).isOf(Blocks.FARMLAND)) return Crop.OTHER;
        var crop = world.getBlockState(p);
        if (crop.isAir()) return Crop.EMPTY_FARMLAND;
        return crop.isOf(Blocks.WHEAT) && ((CropBlock) Blocks.WHEAT).isMature(crop) ? Crop.MATURE_WHEAT : Crop.OTHER;
    }

    /** On success returns vanilla loot once; overflow must remain with the carrier, never disappear. */
    public static List<ItemStack> harvestWheat(ServerWorld world,BlockPos p,Predicate<BlockPos> permit,
                                               Predicate<List<ItemStack>> canCarry) {
        if (canCarry == null || crop(world,p,permit) != Crop.MATURE_WHEAT
                || !world.getGameRules().getBoolean(GameRules.DO_TILE_DROPS)) return List.of();
        var before = world.getBlockState(p);
        var loot = Block.getDroppedStacks(before,world,p,null).stream().filter(s->!s.isEmpty()).map(ItemStack::copy).toList();
        if (loot.isEmpty()) return List.of();
        try { if (!canCarry.test(loot.stream().map(ItemStack::copy).toList())) return List.of(); }
        catch (RuntimeException unavailable) { return List.of(); }
        if (!plot(world,p,permit) || !world.getBlockState(p.down()).isOf(Blocks.FARMLAND)
                || world.getBlockState(p)!=before) return List.of();
        return world.setBlockState(p,Blocks.AIR.getDefaultState(),Block.NOTIFY_ALL)
                && world.getBlockState(p).isAir() ? loot : List.of();
    }

    public static boolean sowWheat(ServerWorld world,BlockPos p,Predicate<BlockPos> permit,ItemStack seed) {
        if (seed == null || seed.isEmpty() || !seed.isOf(Items.WHEAT_SEEDS) || crop(world,p,permit)!=Crop.EMPTY_FARMLAND)
            return false;
        var plant=Blocks.WHEAT.getDefaultState();
        if (!plant.canPlaceAt(world,p) || !world.setBlockState(p,plant,Block.NOTIFY_ALL)
                || !world.getBlockState(p).isOf(Blocks.WHEAT)) return false;
        seed.decrement(1);
        return true;
    }

    static LootableContainerBlockEntity physicalContainer(ServerWorld world,BlockPos p,ServerPlayerEntity actor) {
        var state=world.getBlockState(p);
        if (!(world.getBlockEntity(p) instanceof LootableContainerBlockEntity c)
                || actor!=null && !c.canPlayerUse(actor)) return null;
        if (state.getBlock() instanceof ChestBlock chest) {
            if (state.get(ChestBlock.CHEST_TYPE)!=ChestType.SINGLE
                    || ChestBlock.getInventory(chest,state,world,p,false)==null) return null;
        } else if (!state.isOf(Blocks.BARREL)) return null;
        var nbt=c.createNbt();
        return nbt.contains("LootTable") || !nbt.getString("Lock").isEmpty()?null:c;
    }

    private static LootableContainerBlockEntity permittedContainer(ServerWorld world,BlockPos p,Predicate<BlockPos> permit) {
        if (!allowed(world,p,permit)) return null;
        // Vanilla single-chest obstruction checks read the block directly above.
        if (world.getBlockState(p).getBlock() instanceof ChestBlock && !allowed(world,p.up(),permit)) return null;
        return physicalContainer(world,p,null);
    }

    public static boolean containerAvailable(ServerWorld world,BlockPos p,Predicate<BlockPos> permit) {
        return permittedContainer(world,p,permit)!=null;
    }

    public static int count(ServerWorld world,BlockPos p,Predicate<BlockPos> permit,Predicate<ItemStack> match) {
        var c=permittedContainer(world,p,permit);if(c==null||match==null)return 0;
        int count=0;for(int i=0;i<c.size();i++)if(match.test(c.getStack(i).copy()))count+=c.getStack(i).getCount();return count;
    }

    public static ItemStack take(ServerWorld world,BlockPos p,Predicate<BlockPos> permit,Predicate<ItemStack> match,int max) {
        if (match==null || max<1 || max>64) return ItemStack.EMPTY;
        var c=permittedContainer(world,p,permit);
        if (c==null) return ItemStack.EMPTY;
        var selected=ItemVariant.blank();
        for(int i=0;i<c.size();i++) {
            var stack=c.getStack(i);
            if (stack.isEmpty()) continue;
            try { if (!match.test(stack.copy())) continue; }
            catch (RuntimeException unavailable) { return ItemStack.EMPTY; }
            selected=ItemVariant.of(stack);
            break;
        }
        if (selected.isBlank() || permittedContainer(world,p,permit)!=c) return ItemStack.EMPTY;
        try(var tx=Transaction.openOuter()) {
            long n=InventoryStorage.of(c,null).extract(selected,Math.min(max,selected.getItem().getMaxCount()),tx);
            if(n<=0) return ItemStack.EMPTY;
            var taken=selected.toStack(Math.toIntExact(n));
            tx.commit();
            return taken;
        }
    }

    /** Multiply loaded/allowed and physical state checks before touching any inventory. On partial insertion keeps balance. */
    public static int put(ServerWorld world,BlockPos p,Predicate<BlockPos> permit,ItemStack carried) {
        if (carried==null || carried.isEmpty() || carried.getCount()>carried.getMaxCount()) return 0;
        var c=permittedContainer(world,p,permit);
        if (c==null) return 0;
        try(var tx=Transaction.openOuter()) {
            long n=InventoryStorage.of(c,null).insert(ItemVariant.of(carried),carried.getCount(),tx);
            if(n<=0) return 0;
            tx.commit();
            int amount=Math.toIntExact(n);
            carried.decrement(amount);
            return amount;
        }
    }
}
