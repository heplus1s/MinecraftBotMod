package dev.societybots.fabric;

import dev.societybots.survival.*;
import java.util.*;
import net.minecraft.block.Blocks;
import net.minecraft.item.Items;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.*;

/** Ephemeral scaffold ownership is exact block placement evidence, never a structure blueprint. */
final class SurvivalScaffolds {
    private static final Map<ServerPlayerEntity,ArrayDeque<BlockPos>> DEBTS=new WeakHashMap<>();
    static ArrayDeque<BlockPos> debt(ServerPlayerEntity bot) { return DEBTS.computeIfAbsent(bot,b->new ArrayDeque<>()); }
    static int materialCount(ServerPlayerEntity bot) {
        int count=0;for(int i=0;i<36;i++) if(bot.getInventory().getStack(i).isOf(Items.DIRT) && !bot.getInventory().getStack(i).hasNbt()) count+=bot.getInventory().getStack(i).getCount();return Math.min(16,count);
    }
    static boolean pillar(ServerPlayerEntity bot,BlockPos p,CarpetMotion motion,TickBudget budget) {
        var world=bot.getServerWorld();
        if(!IndependentAutonomy.mayHarvest(bot,p) || !LandAuthority.mayPlacePublicRemains(world,bot.getUuid(),p)
                || !world.canPlayerModifyAt(bot,p) || !world.getBlockState(p).isAir()
                || !world.getBlockState(p.down()).isFullCube(world,p.down()) || !world.getFluidState(p).isEmpty()) return false;
        int slot=-1;
        for(int i=0;i<36;i++) if(bot.getInventory().getStack(i).isOf(Items.DIRT) && !bot.getInventory().getStack(i).hasNbt()) { slot=i;break; }
        if(slot<0) return false;
        motion.jump(true);
        if(bot.getY()<p.getY()+1.01) return true;
        if(!budget.action(bot.getUuid())) return true;
        LiveWork.equip(bot,slot);
        var hit=new BlockHitResult(Vec3d.ofCenter(p.down()).add(0,0.5,0),Direction.UP,p.down(),false);
        var result=bot.interactionManager.interactBlock(bot,world,bot.getMainHandStack(),Hand.MAIN_HAND,hit);
        if(result.isAccepted() && world.getBlockState(p).isOf(Blocks.DIRT)) { debt(bot).addLast(p.toImmutable());motion.jump(false);return true; }
        return false;
    }
    static ScaffoldUp.Context context(ServerPlayerEntity bot) {
        return new ScaffoldUp.Context() {
            public int height() { return bot.getBlockY(); }
            public boolean hasDebt() { return !debt(bot).isEmpty(); }
            public boolean pillar() { return CarpetMotion.open(bot).map(m->SurvivalScaffolds.pillar(bot,bot.getBlockPos(),m,SurvivalRuntime.of(bot.getServer()).budget)).orElse(false); }
            public boolean tearLast() {
                var p=debt(bot).peekLast();if(p==null) return true;
                var w=bot.getServerWorld();
                if(!SurvivalWalk.loaded(w,p)) return false;
                if(!w.getBlockState(p).isOf(Blocks.DIRT)) { debt(bot).removeLast();return true; }
                // Never cut the actor's own support, or an occupied block, on cleanup.
                if(bot.getBoundingBox().expand(0,0.1,0).intersects(new Box(p)) || p.equals(bot.getBlockPos().down())
                        || !w.getOtherEntities(bot,new Box(p).stretch(0,1,0)).isEmpty()
                        || !IndependentAutonomy.mayHarvest(bot,p) || !SurvivalWalk.reachable(bot,p)
                        || !w.canPlayerModifyAt(bot,p) || !SurvivalRuntime.of(bot.getServer()).budget.action(bot.getUuid())) return false;
                if(bot.interactionManager.tryBreakBlock(p)) { debt(bot).removeLast();return true; }return false;
            }
        };
    }
}
