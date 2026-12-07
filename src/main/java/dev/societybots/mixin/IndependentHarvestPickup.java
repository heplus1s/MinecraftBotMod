package dev.societybots.mixin;

import dev.societybots.fabric.IndependentAutonomy;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Observe server pickup/merge results without changing vanilla inventory or entity behavior. */
@Mixin(ItemEntity.class)
abstract class IndependentHarvestPickup {
    @Group(name = "societybots$harvest_pickup", min = 1, max = 1)
    @Redirect(method = "onPlayerCollision", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/entity/player/PlayerEntity;sendPickup(Lnet/minecraft/entity/Entity;I)V"),
        remap = false, require = 0)
    private void societybots$pickupNamed(PlayerEntity player, Entity item, int before) {
        societybots$pickup(player, (ItemEntity) item, before);
    }

    @Group(name = "societybots$harvest_pickup", min = 1, max = 1)
    @Redirect(method = "method_5694", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/class_1657;method_6103(Lnet/minecraft/class_1297;I)V"),
        remap = false, require = 0)
    private void societybots$pickupIntermediary(PlayerEntity player, Entity item, int before) {
        societybots$pickup(player, (ItemEntity) item, before);
    }

    private static void societybots$pickup(PlayerEntity player, ItemEntity item, int before) {
        // insertStack has already reduced the stack; vanilla may restore it after sendPickup.
        int remaining = item.getStack().getCount();
        player.sendPickup(item, before);
        if (player instanceof ServerPlayerEntity serverPlayer) {
            IndependentAutonomy.pickedUp(serverPlayer, item, before, remaining);
        }
    }

    @Inject(method = {"merge(Lnet/minecraft/entity/ItemEntity;Lnet/minecraft/item/ItemStack;Lnet/minecraft/entity/ItemEntity;Lnet/minecraft/item/ItemStack;)V",
        "method_18006(Lnet/minecraft/class_1542;Lnet/minecraft/class_1799;Lnet/minecraft/class_1542;Lnet/minecraft/class_1799;)V"},
        at = @At("RETURN"), remap = false, require = 1)
    private static void societybots$merged(ItemEntity target, ItemStack oldTarget, ItemEntity source,
                                           ItemStack remainder, CallbackInfo ci) {
        // Vanilla copies the target stack and decrements the source, leaving oldTarget unchanged.
        IndependentAutonomy.mergedDrops(target, source,
                target.getStack().getCount() - oldTarget.getCount(), remainder.getCount());
    }
}
