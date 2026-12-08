package dev.societybots.fabric;

import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.BlockView;
import net.minecraft.util.shape.VoxelShape;

/** Shared read-only geometry for formal bots and light units; callers apply their land permits. */
public final class WalkTerrain {
    private WalkTerrain() {}

    public static boolean loaded(ServerWorld world, BlockPos pos) {
        return pos != null && !world.isOutOfHeightLimit(pos) && world.getWorldBorder().contains(pos)
            && world.getChunkManager().isChunkLoaded(pos.getX() >> 4, pos.getZ() >> 4);
    }

    public static boolean hazardous(BlockState state) {
        return !state.getFluidState().isEmpty() || state.isOf(Blocks.FIRE) || state.isOf(Blocks.SOUL_FIRE)
            || state.isOf(Blocks.CACTUS) || state.isOf(Blocks.SWEET_BERRY_BUSH) || state.isOf(Blocks.WITHER_ROSE)
            || state.isOf(Blocks.POWDER_SNOW) || state.isOf(Blocks.FARMLAND) || state.isOf(Blocks.MAGMA_BLOCK)
            || state.isOf(Blocks.ICE) || state.isOf(Blocks.PACKED_ICE) || state.isOf(Blocks.BLUE_ICE)
            || state.isOf(Blocks.CAMPFIRE) || state.isOf(Blocks.SOUL_CAMPFIRE);
    }

    public static boolean passable(BlockState state, BlockView world, BlockPos pos) {
        if (hazardous(state)) return false;
        return passableShape(state.isOf(Blocks.SNOW), state.getCollisionShape(world, pos));
    }

    static boolean passableShape(boolean snow, VoxelShape shape) {
        return shape.isEmpty() || snow && shape.getMax(Direction.Axis.Y) <= 0.125;
    }

    public static boolean clear(ServerWorld world, BlockPos pos) {
        return loaded(world, pos) && passable(world.getBlockState(pos), world, pos);
    }

    public static boolean support(BlockState state, BlockView world, BlockPos pos) {
        if (hazardous(state)) return false;
        return supportShape(state.getCollisionShape(world, pos));
    }

    static boolean supportShape(VoxelShape shape) {
        // Includes slabs and stairs, excludes fences, walls and empty plants.
        return !shape.isEmpty() && shape.getMax(Direction.Axis.Y) >= 0.5
            && shape.getMax(Direction.Axis.Y) <= 1.0
            && shape.getBoundingBoxes().stream().anyMatch(box -> box.minX <= 0.2 && box.maxX >= 0.8
                && box.minZ <= 0.2 && box.maxZ >= 0.8);
    }

    public static boolean standable(ServerWorld world, BlockPos feet) {
        return loaded(world, feet) && loaded(world, feet.up()) && loaded(world, feet.down())
            && clear(world, feet) && clear(world, feet.up())
            && support(world.getBlockState(feet.down()), world, feet.down());
    }

    public static double floorY(ServerWorld world, BlockPos feet) {
        var snow = world.getBlockState(feet).getCollisionShape(world, feet);
        return !snow.isEmpty() ? feet.getY() + snow.getMax(Direction.Axis.Y)
            : feet.getY() - 1 + world.getBlockState(feet.down()).getCollisionShape(world, feet.down()).getMax(Direction.Axis.Y);
    }

    static boolean stepHeight(double fromY, double toY) {
        return Math.abs(toY - fromY) <= 1.001;
    }

    public static boolean stepClear(ServerWorld world, BlockPos from, BlockPos to) {
        if (!loaded(world, from) || !loaded(world, from.down()) || !loaded(world, to) || !loaded(world, to.down())) return false;
        int dy = to.getY() - from.getY();
        return Math.abs(dy) <= 1 && stepHeight(floorY(world, from), floorY(world, to))
            && (dy == 0 || clear(world, (dy > 0 ? from : to).up(2)));
    }
}
