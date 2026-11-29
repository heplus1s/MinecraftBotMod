package dev.societybots.mixin;

import dev.societybots.fabric.CombatBoundary;
import net.minecraft.entity.projectile.FireworkRocketEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin({FireworkRocketEntity.class})
abstract class BotCombatFirework {
   @Inject(
      method = {"explodeAndRemove", "method_16830"},
      at = {@At("HEAD")},
      cancellable = true,
      remap = false,
      require = 1
   )
   private void societybots$noBotFireworkBlast(CallbackInfo var1) {
      FireworkRocketEntity var2 = (FireworkRocketEntity)(Object)this;
      if (!var2.getWorld().isClient() && CombatBoundary.blockedProjectile(var2)) {
         var2.discard();
         var1.cancel();
      }
   }
}
