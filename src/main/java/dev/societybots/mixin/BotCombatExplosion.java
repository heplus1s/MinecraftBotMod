package dev.societybots.mixin;

import dev.societybots.fabric.CombatBoundary;
import net.minecraft.entity.Entity;
import net.minecraft.entity.projectile.ProjectileEntity;
import net.minecraft.world.explosion.Explosion;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin({Explosion.class})
abstract class BotCombatExplosion {
   @Inject(
      method = {"collectBlocksAndDamageEntities", "method_8348"},
      at = {@At("HEAD")},
      cancellable = true,
      remap = false,
      require = 1
   )
   private void societybots$neutralizeBlast(CallbackInfo var1) {
      Explosion var2 = (Explosion)(Object)this;
      if (societybots$attributed(var2)) {
         var2.getAffectedBlocks().clear();
         var1.cancel();
      }
   }

   @Inject(
      method = {"affectWorld", "method_8350"},
      at = {@At("HEAD")},
      cancellable = true,
      remap = false,
      require = 1
   )
   private void societybots$neutralizeTerrain(boolean var1, CallbackInfo var2) {
      Explosion var3 = (Explosion)(Object)this;
      if (societybots$attributed(var3)) {
         var3.getAffectedBlocks().clear();
         var2.cancel();
      }
   }

   private static boolean societybots$attributed(Explosion var0) {
      if (!CombatBoundary.autonomous(var0.getCausingEntity()) && !CombatBoundary.autonomous(var0.getDamageSource().getAttacker())) {
         Entity var2;
         if (!((var2 = var0.getEntity()) instanceof ProjectileEntity)) {
            return false;
         }

         ProjectileEntity var1 = (ProjectileEntity)var2;
         if (!CombatBoundary.autonomous(var1.getOwner())) {
            return false;
         }
      }

      return true;
   }
}
