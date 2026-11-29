package dev.societybots.mixin;

import dev.societybots.fabric.CombatBoundary;
import net.minecraft.entity.projectile.ProjectileEntity;
import net.minecraft.util.hit.HitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin({ProjectileEntity.class})
abstract class BotCombatProjectile {
   @Inject(
      method = {"onCollision", "method_7488"},
      at = {@At("HEAD")},
      cancellable = true,
      remap = false,
      require = 1
   )
   private void societybots$noBotProjectileHit(HitResult var1, CallbackInfo var2) {
      ProjectileEntity var3 = (ProjectileEntity)(Object)this;
      if (!var3.getWorld().isClient() && CombatBoundary.blockedProjectile(var3)) {
         var3.discard();
         var2.cancel();
      }
   }
}
