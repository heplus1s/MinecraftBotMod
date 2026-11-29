package dev.societybots.mixin;

import dev.societybots.fabric.CombatBoundary;
import net.minecraft.block.BlockState;
import net.minecraft.block.FarmlandBlock;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin({FarmlandBlock.class})
abstract class BotCombatFarmland {
   @Inject(
      method = {"onLandedUpon", "method_9554"},
      at = {@At("HEAD")},
      cancellable = true,
      remap = false,
      require = 1
   )
   private void societybots$keepFarmSoil(World var1, BlockState var2, BlockPos var3, Entity var4, float var5, CallbackInfo var6) {
      if (CombatBoundary.trampleProtected(var4)) {
         var4.handleFallDamage(var5, 1.0F, var1.getDamageSources().fall());
         var6.cancel();
      }
   }
}
