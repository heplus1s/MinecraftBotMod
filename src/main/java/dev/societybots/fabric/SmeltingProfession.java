package dev.societybots.fabric;

import java.util.Optional;
import net.minecraft.block.entity.AbstractFurnaceBlockEntity;
import net.minecraft.block.entity.FurnaceBlockEntity;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.recipe.RecipeType;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;

/** One order's vanilla furnace input/output, using only the Bot's physical supplies. */
final class SmeltingProfession {
    private SmeltingProfession() {}
    static final class State {
        BlockPos position;
        FurnaceBlockEntity furnace;
        boolean pending;
        long loadedAt;
    }
    static int inventoryQuantity(ServerPlayerEntity bot) {
        int count=0;
        for(int i=0;i<36;i++) {
            var stack=bot.getInventory().getStack(i);
            if(stack.isOf(Items.RAW_IRON) && !stack.hasNbt()) count+=stack.getCount();
        }
        return count;
    }
    static boolean allowed(ServerPlayerEntity bot,WorkSites.Pin area,BlockPos pos) {
        var world=bot.getServerWorld();
        return area.in(world) && area.covers(pos) && WorkWalk.loaded(world,pos)
                && world.canPlayerModifyAt(bot,pos) && LandAuthority.mayWork(bot,pos);
    }
    static Optional<ProfessionActions.Action> choose(ServerPlayerEntity bot,WorkSites.Pin area,State state) {
        var world=bot.getServerWorld();
        if(state.position==null) {
            for(var p:BlockPos.iterate(area.position().add(-area.radius(),-4,-area.radius()),
                    area.position().add(area.radius(),4,area.radius()))) {
                if(!allowed(bot,area,p) || !(world.getBlockEntity(p) instanceof FurnaceBlockEntity furnace)
                        || !furnace.isEmpty() || inUse(world,furnace)) continue;
                state.position=p.toImmutable(); state.furnace=furnace; break;
            }
        }
        var pos=state.position;
        if(pos==null || !allowed(bot,area,pos) || world.getBlockEntity(pos)!=state.furnace) return Optional.empty();
        var furnace=state.furnace;
        var output=furnace.getStack(2);
        if(state.pending && output.isOf(Items.IRON_INGOT) && !output.hasNbt()) {
            return Optional.of(new ProfessionActions.Action("取回本次烧炼的一枚铁锭",pos,true,()->{
                if(!ready(bot,area,state) || !state.pending || !furnace.getStack(2).isOf(Items.IRON_INGOT)) return false;
                var collected=new ItemStack(Items.IRON_INGOT);
                bot.getInventory().insertStack(collected);
                if(!collected.isEmpty()) return false;
                furnace.removeStack(2,1); furnace.markDirty(); bot.getInventory().markDirty();
                state.pending=false; return true;
            }));
        }
        if(state.pending) {
            if(world.getTime()-state.loadedAt>1200) return Optional.empty();
            return Optional.of(new ProfessionActions.Action("等待原版熔炉完成粗铁烧炼",pos,true,
                    ()->ready(bot,area,state) && state.pending,true));
        }
        if(!furnace.getStack(0).isEmpty() || !output.isEmpty()) return Optional.empty();
        int raw=-1, fuel=-1;
        for(int i=0;i<36;i++) {
            var stack=bot.getInventory().getStack(i);
            if(stack.hasNbt()) continue;
            if(stack.isOf(Items.RAW_IRON)) raw=i;
            if(AbstractFurnaceBlockEntity.canUseAsFuel(stack)) fuel=i;
        }
        if(raw<0 || furnace.getStack(1).isEmpty() && fuel<0 && !burning(furnace)) return Optional.empty();
        var recipe=world.getRecipeManager().getFirstMatch(RecipeType.SMELTING,
                new SimpleInventory(new ItemStack(Items.RAW_IRON)),world).orElse(null);
        if(recipe==null || !recipe.getOutput(world.getRegistryManager()).isOf(Items.IRON_INGOT)) return Optional.empty();
        int inputSlot=raw, fuelSlot=fuel;
        return Optional.of(new ProfessionActions.Action("把自己的粗铁和燃料放进熔炉",pos,true,()->{
            if(!ready(bot,area,state) || state.pending || !furnace.getStack(0).isEmpty() || !furnace.getStack(2).isEmpty()) return false;
            var input=bot.getInventory().getStack(inputSlot);
            if(!input.isOf(Items.RAW_IRON) || input.hasNbt()) return false;
            if(furnace.getStack(1).isEmpty()) {
                if(fuelSlot<0) {
                    if(!burning(furnace)) return false;
                } else {
                    var fuelStack=bot.getInventory().getStack(fuelSlot);
                    if(fuelStack.hasNbt() || !AbstractFurnaceBlockEntity.canUseAsFuel(fuelStack)) return false;
                    furnace.setStack(1,fuelStack.split(1));
                }
            } else if(!AbstractFurnaceBlockEntity.canUseAsFuel(furnace.getStack(1)) && !burning(furnace)) return false;
            furnace.setStack(0,input.split(1)); state.pending=true; state.loadedAt=world.getTime();
            furnace.markDirty(); bot.getInventory().markDirty(); return true;
        },true));
    }
    private static boolean ready(ServerPlayerEntity bot,WorkSites.Pin area,State state) {
        return allowed(bot,area,state.position) && WorkWalk.reachable(bot,state.position)
                && bot.getServerWorld().getBlockEntity(state.position)==state.furnace;
    }
    private static boolean burning(FurnaceBlockEntity furnace) {
        return furnace.getCachedState().get(net.minecraft.state.property.Properties.LIT);
    }
    private static boolean inUse(net.minecraft.server.world.ServerWorld world,FurnaceBlockEntity furnace) {
        return ProfessionActions.smelterInUse(world,furnace);
    }
}
