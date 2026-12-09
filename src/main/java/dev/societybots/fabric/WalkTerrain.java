package dev.societybots.fabric;

import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Box;
import net.minecraft.world.BlockView;
import net.minecraft.util.shape.VoxelShape;
import java.util.function.Predicate;
import java.util.function.Function;
import java.util.function.ToDoubleFunction;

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
        return standingFailure(world, feet) == null;
    }

    public record Failure(BlockPos cell, String gate) {
        public Failure { cell = cell.toImmutable(); }
    }

    public static Failure standingFailure(ServerWorld world, BlockPos feet) {
        return standingFailure(feet, pos -> loaded(world, pos), pos -> clear(world, pos),
            pos -> support(world.getBlockState(pos), world, pos));
    }

    static Failure standingFailure(BlockPos feet, Predicate<BlockPos> loaded, Predicate<BlockPos> clear, Predicate<BlockPos> support) {
        for (BlockPos cell : new BlockPos[]{feet, feet.up(), feet.down()})
            if (!loaded.test(cell)) return new Failure(cell, "unloaded");
        if (!clear.test(feet)) return new Failure(feet, "collision_not_clear");
        if (!clear.test(feet.up())) return new Failure(feet.up(), "headroom");
        return support.test(feet.down())
            ? null : new Failure(feet.down(), "no_support");
    }

    /** Only a surface actually touching the feet can anchor an overhanging actor. */
    static boolean touchesFeet(Box body, double feetY, BlockPos support, VoxelShape shape) {
        return shape.getBoundingBoxes().stream().anyMatch(box ->
            Math.abs(support.getY() + box.maxY - feetY) <= 0.126
            && body.maxX > support.getX() + box.minX + 1.0e-7
            && body.minX < support.getX() + box.maxX - 1.0e-7
            && body.maxZ > support.getZ() + box.minZ + 1.0e-7
            && body.minZ < support.getZ() + box.maxZ - 1.0e-7);
    }

    /** Bounded, read-only selection. Never treats a denied floored cell as permission to escape. */
    static BlockPos standingCell(BlockPos floored, Box body, boolean onGround,
                                 Predicate<BlockPos> allowed, Predicate<BlockPos> standable,
                                 Predicate<BlockPos> touching) {
        if (!allowed.test(floored) || standable.test(floored) || !onGround) return floored;
        BlockPos best = floored;
        double distance = Double.POSITIVE_INFINITY;
        for (BlockPos cell : BlockPos.iterate(floored.add(-1, 0, -1), floored.add(1, 0, 1))) {
            if (!body.intersects(new Box(cell)) || !allowed.test(cell) || !standable.test(cell) || !touching.test(cell)) continue;
            // A corner alignment can pass through either side cell. Both must retain permission.
            boolean corridor = true;
            for (BlockPos crossed : BlockPos.iterate(floored, cell)) if (!allowed.test(crossed)) { corridor = false; break; }
            if (!corridor) continue;
            double candidate = Math.pow(cell.getX() + 0.5 - body.getCenter().x, 2)
                + Math.pow(cell.getZ() + 0.5 - body.getCenter().z, 2);
            if (candidate < distance) { best = cell.toImmutable(); distance = candidate; }
        }
        return best;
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
        return stepFailure(world, from, to) == null;
    }

    public static Failure stepFailure(ServerWorld world, BlockPos from, BlockPos to) {
        return stepFailure(from, to, pos -> standingFailure(world, pos), pos -> floorY(world, pos), pos -> clear(world, pos));
    }

    static Failure stepFailure(BlockPos from, BlockPos to, Function<BlockPos, Failure> standing,
                               ToDoubleFunction<BlockPos> floor, Predicate<BlockPos> clear) {
        Failure failure = standing.apply(from);
        if (failure != null) return failure;
        failure = standing.apply(to);
        if (failure != null) return failure;
        int dy = to.getY() - from.getY();
        if (Math.abs(dy) > 1 || !stepHeight(floor.applyAsDouble(from), floor.applyAsDouble(to))) return new Failure(to, "step_height");
        BlockPos head = (dy > 0 ? from : to).up(2);
        return dy != 0 && !clear.test(head) ? new Failure(head, "headroom") : null;
    }
}
