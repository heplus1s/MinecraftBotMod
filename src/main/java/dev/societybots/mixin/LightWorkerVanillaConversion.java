package dev.societybots.mixin;

import dev.societybots.militia.LightUnitEntity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.mob.MobEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** A killing zombie must not discard the worker before its ordinary onDeath settlement. */
@Mixin(MobEntity.class)
abstract class LightWorkerVanillaConversion {
    @Inject(method = {"convertTo", "method_29243"}, at = @At("HEAD"),
            cancellable = true, remap = false, require = 1)
    private void societybots$denyWorkerConversion(EntityType<?> type, boolean keepEquipment,
                                                   CallbackInfoReturnable<MobEntity> info) {
        if ((Object) this instanceof LightUnitEntity) info.setReturnValue(null);
    }
}
