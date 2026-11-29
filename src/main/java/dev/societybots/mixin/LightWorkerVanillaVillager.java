package dev.societybots.mixin;

import dev.societybots.militia.LightUnitEntity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.LightningEntity;
import net.minecraft.entity.passive.PassiveEntity;
import net.minecraft.entity.passive.VillagerEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Protect our vanilla-typed workers without changing ordinary villagers or worker-specific actions. */
@Mixin(VillagerEntity.class)
abstract class LightWorkerVanillaVillager {
    @Inject(method = {"onStruckByLightning", "method_5800"}, at = @At("HEAD"),
            cancellable = true, remap = false, require = 1)
    private void societybots$noWitchConversion(ServerWorld world, LightningEntity bolt, CallbackInfo info) {
        if ((Object) this instanceof LightUnitEntity worker) {
            // Applies only if the vanilla parent is reached. The worker's normal override already does this.
            worker.damage(worker.getDamageSources().lightningBolt(), 5.0F);
            info.cancel();
        }
    }

    @Inject(method = {"loot", "method_5949"}, at = @At("HEAD"),
            cancellable = true, remap = false, require = 1)
    private void societybots$noVanillaGrainPickup(ItemEntity item, CallbackInfo info) {
        if ((Object) this instanceof LightUnitEntity) info.cancel();
    }

    @Inject(method = {"canGather", "method_20820"}, at = @At("HEAD"),
            cancellable = true, remap = false, require = 1)
    private void societybots$noVanillaGathering(ItemStack item, CallbackInfoReturnable<Boolean> info) {
        if ((Object) this instanceof LightUnitEntity) info.setReturnValue(false);
    }

    @Inject(method = {"wantsToStartBreeding", "method_7234"}, at = @At("HEAD"),
            cancellable = true, remap = false, require = 1)
    private void societybots$noVanillaBreeding(CallbackInfoReturnable<Boolean> info) {
        if ((Object) this instanceof LightUnitEntity) info.setReturnValue(false);
    }

    @Inject(method = {"eatForBreeding", "method_20697"}, at = @At("HEAD"),
            cancellable = true, remap = false, require = 1)
    private void societybots$noVanillaBreedingFood(CallbackInfo info) {
        if ((Object) this instanceof LightUnitEntity) info.cancel();
    }

    @Inject(method = {
            "createChild(Lnet/minecraft/server/world/ServerWorld;Lnet/minecraft/entity/passive/PassiveEntity;)Lnet/minecraft/entity/passive/VillagerEntity;",
            "method_7225(Lnet/minecraft/class_3218;Lnet/minecraft/class_1296;)Lnet/minecraft/class_1646;"
    }, at = @At("HEAD"),
            cancellable = true, remap = false, require = 1)
    private void societybots$noCrossBreeding(ServerWorld world, PassiveEntity mate,
                                            CallbackInfoReturnable<VillagerEntity> info) {
        if ((Object) this instanceof LightUnitEntity || mate instanceof LightUnitEntity)
            info.setReturnValue(null);
    }

    @Inject(method = {"interactMob", "method_5992"}, at = @At("HEAD"),
            cancellable = true, remap = false, require = 1)
    private void societybots$noVanillaInteractionScreen(PlayerEntity player, Hand hand,
                                                       CallbackInfoReturnable<ActionResult> info) {
        if ((Object) this instanceof LightUnitEntity) info.setReturnValue(ActionResult.PASS);
    }

    @Inject(method = {"beginTradeWith", "method_19191"}, at = @At("HEAD"),
            cancellable = true, remap = false, require = 1)
    private void societybots$noVanillaTradingScreen(PlayerEntity player, CallbackInfo info) {
        if ((Object) this instanceof LightUnitEntity) info.cancel();
    }

    @Inject(method = {"setCustomer", "method_8259"}, at = @At("HEAD"),
            cancellable = true, remap = false, require = 1)
    private void societybots$noVanillaCustomer(PlayerEntity customer, CallbackInfo info) {
        if (customer != null && (Object) this instanceof LightUnitEntity) info.cancel();
    }

    @Inject(method = {"sendOffersToCustomer", "method_49695"}, at = @At("HEAD"),
            cancellable = true, remap = false, require = 1)
    private void societybots$noVanillaOffers(CallbackInfo info) {
        if ((Object) this instanceof LightUnitEntity) info.cancel();
    }
}
