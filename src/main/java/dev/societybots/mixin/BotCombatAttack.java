package dev.societybots.mixin;

import dev.societybots.fabric.CombatBoundary;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.network.ServerPlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin({PlayerEntity.class})
abstract class BotCombatAttack {
   @Inject(
      method = {"attack", "method_7324"},
      at = {@At("HEAD")},
      cancellable = true,
      remap = false,
      require = 1
   )
   private void societybots$singleGuardedStrike(Entity var1, CallbackInfo var2) {
      if ((Object)this instanceof ServerPlayerEntity var3 && CombatBoundary.autonomous(var3)) {
         CombatBoundary.formalStrike(var3, var1);
         var2.cancel();
      }
   }
}
