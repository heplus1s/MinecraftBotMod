package dev.societybots.mixin;

import dev.societybots.fabric.LiveWars;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin({LivingEntity.class})
abstract class WarContact {
   @Inject(
      method = {"damage", "method_5643"},
      at = {@At("RETURN")},
      remap = false,
      require = 1
   )
   private void societybots$creditActualContact(DamageSource var1, float var2, CallbackInfoReturnable<Boolean> var3) {
      LivingEntity var4 = (LivingEntity)(Object)this;
      World var6;
      if (var3.getReturnValueZ() && var2 > 0.0F && (var6 = var4.getWorld()) instanceof ServerWorld) {
         ServerWorld var5 = (ServerWorld)var6;
         LiveWars.recordDamage(var5, var4, var1.getAttacker());
      }
   }
}
