package dev.societybots.fabric;

import dev.societybots.core.SpawnOffsets;
import java.util.List;
import net.minecraft.block.Blocks;
import net.minecraft.entity.LivingEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;

/** New spawns use real standable, loaded, unoccupied cells; never acquire chunk tickets. */
public final class SpawnPlacement {
    private SpawnPlacement() {}

    public static List<BlockPos> near(BlockPos anchor) {
        return SpawnOffsets.near().stream().map(o -> anchor.add(o.x(), o.y(), o.z())).toList();
    }

    public static boolean clear(ServerWorld world, BlockPos feet) {
        if (!world.getWorldBorder().contains(feet) || world.isOutOfHeightLimit(feet.up())
                || world.isOutOfHeightLimit(feet.down())
                || !world.getChunkManager().isChunkLoaded(feet.getX() >> 4, feet.getZ() >> 4)) return false;
        var floor=world.getBlockState(feet.down());
        if (!world.getBlockState(feet).isAir() || !world.getBlockState(feet.up()).isAir()
                || !world.getFluidState(feet.down()).isEmpty()
                || !world.getFluidState(feet).isEmpty() || !world.getFluidState(feet.up()).isEmpty()
                || floor.isOf(Blocks.MAGMA_BLOCK) || floor.isOf(Blocks.CACTUS)
                || floor.isOf(Blocks.CAMPFIRE) || floor.isOf(Blocks.SOUL_CAMPFIRE) || floor.isOf(Blocks.POWDER_SNOW)
                || !floor.isSideSolidFullSquare(world,feet.down(),Direction.UP)) return false;
        double x=feet.getX()+0.5, y=feet.getY(), z=feet.getZ()+0.5;
        var body=new Box(x-0.31,y,z-0.31,x+0.31,y+1.96,z+0.31);
        return world.isSpaceEmpty(body)
                && world.getOtherEntities(null,body,e -> e instanceof LivingEntity && e.isAlive() && !e.isSpectator()).isEmpty();
    }
}
