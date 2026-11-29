package dev.societybots.mixin;

import dev.societybots.fabric.CombatBoundary;
import net.minecraft.entity.projectile.thrown.PotionEntity;
import net.minecraft.util.hit.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin({PotionEntity.class})
abstract class BotCombatPotion {
   @Inject(
      method = {"onCollision", "method_7488"},
      at = {@At("HEAD")},
      cancellable = true,
      remap = false,
      require = 1
   )
   private void societybots$noUncontrolledSplash(HitResult var1, CallbackInfo var2) {
      PotionEntity var3 = (PotionEntity)(Object)this;
      if (!var3.getWorld().isClient() && CombatBoundary.blockedProjectile(var3)) {
         var3.discard();
         var2.cancel();
      }
   }
}
