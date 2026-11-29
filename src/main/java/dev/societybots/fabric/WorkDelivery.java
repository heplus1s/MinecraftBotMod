package dev.societybots.fabric;

import java.util.Objects;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.transfer.v1.item.InventoryStorage;
import net.fabricmc.fabric.api.transfer.v1.item.ItemVariant;
import net.fabricmc.fabric.api.transfer.v1.item.PlayerInventoryStorage;
import net.fabricmc.fabric.api.transfer.v1.storage.StorageUtil;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;

/** The worker must physically reach its assigned depot. Fabric owns the inventory transaction. */
final class WorkDelivery {
    private WorkDelivery() {}

    /** Caller supplies the resource and maximum quantity from the server-owned work order. */
    static int deposit(ServerPlayerEntity bot,BlockPos depot,Predicate<ItemVariant> resource,int max) {
        Objects.requireNonNull(resource);
        if(depot==null || max<1 || max>256 || !SocietyBotsMod.isRegisteredOrdinary(bot)) return 0;
        var world=bot.getServerWorld();
        if(!WorkWalk.reachable(bot,depot) || !world.canPlayerModifyAt(bot,depot) || !LandAuthority.mayWork(bot,depot)) return 0;

        var container=LightWork.physicalContainer(world,depot,bot);
        if(container==null) return 0;
        var source=PlayerInventoryStorage.of(bot);
        var target=InventoryStorage.of(container,null);
        try(var tx=Transaction.openOuter()) {
            long moved=StorageUtil.move(source,target,resource,max,tx);
            if(moved<=0) return 0;
            tx.commit();
            return Math.toIntExact(moved);
        }
    }
}
