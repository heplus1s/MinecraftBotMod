package dev.societybots.fabric;

import dev.societybots.core.LocalSiteHint;
import net.minecraft.entity.passive.VillagerEntity;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.world.Heightmap;

/** Read existing loaded terrain, never teleport, generate chunks, or change ownership. */
final class SpokenWorkLocation {
    private SpokenWorkLocation() {}
    static BlockPos resolve(ServerPlayerEntity owner,String text,BlockPos origin) {
        var hint=LocalSiteHint.read(text);
        if(hint==null) return null;
        var world=owner.getServerWorld();
        if(hint.feature()==LocalSiteHint.Feature.VILLAGE) {
            var villagers=world.getEntitiesByClass(VillagerEntity.class,new Box(origin).expand(32,10,32),
                    v->v.isAlive() && v.getBlockPos().getSquaredDistance(origin)<=1024
                            && hint.inDirection(v.getBlockX()-origin.getX(),v.getBlockZ()-origin.getZ()));
            if(villagers.size()<2) return null;
            var first=villagers.get(0).getBlockPos();
            if(villagers.stream().anyMatch(v->v.getBlockPos().getSquaredDistance(first)>144)) return null;
            return villagers.stream().map(VillagerEntity::getBlockPos)
                    .filter(p->WorkWalk.loaded(world,p) && world.canPlayerModifyAt(owner,p))
                    .min(java.util.Comparator.comparingDouble(p->p.getSquaredDistance(origin))).orElse(null);
        }
        var spot=hint.terrain(new LocalSiteHint.Spot(origin.getX(),origin.getY(),origin.getZ()),(x,z)->{
            if(!WorkWalk.loaded(world,new BlockPos(x,origin.getY(),z))) return null;
            int y=world.getTopY(Heightmap.Type.MOTION_BLOCKING_NO_LEAVES,x,z);
            var p=new BlockPos(x,y,z);
            boolean water=world.getFluidState(p.down()).isIn(FluidTags.WATER) || world.getFluidState(p).isIn(FluidTags.WATER);
            return new LocalSiteHint.Surface(y,water,!water && world.getBlockState(p).isAir()
                    && world.getBlockState(p.up()).isAir() && world.getBlockState(p.down()).isSolidBlock(world,p.down())
                    && world.canPlayerModifyAt(owner,p));
        });
        return spot==null?null:new BlockPos(spot.x(),spot.y(),spot.z());
    }
}
