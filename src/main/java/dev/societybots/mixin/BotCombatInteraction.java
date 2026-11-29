package dev.societybots.mixin;

import dev.societybots.fabric.CombatBoundary;
import dev.societybots.fabric.LiveWars;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.PlayerActionC2SPacket.Action;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.network.ServerPlayerInteractionManager;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin({ServerPlayerInteractionManager.class})
abstract class BotCombatInteraction {
   @Inject(
      method = {"interactBlock", "method_14262"},
      at = {@At("HEAD")},
      cancellable = true,
      remap = false,
      require = 1
   )
   private void societybots$blockInteraction(
      ServerPlayerEntity var1, World var2, ItemStack var3, Hand var4, BlockHitResult var5, CallbackInfoReturnable<ActionResult> var6
   ) {
      if (denied(var1, var3)) {
         var6.setReturnValue(ActionResult.FAIL);
      }
   }

   @Inject(
      method = {"interactItem", "method_14256"},
      at = {@At("HEAD")},
      cancellable = true,
      remap = false,
      require = 1
   )
   private void societybots$blockWeaponUse(ServerPlayerEntity var1, World var2, ItemStack var3, Hand var4, CallbackInfoReturnable<ActionResult> var5) {
      if (denied(var1, var3)) {
         var5.setReturnValue(ActionResult.FAIL);
      }
   }

   private static boolean denied(ServerPlayerEntity var0, ItemStack var1) {
      return CombatBoundary.militaryActive(var0)
         || CombatBoundary.autonomous(var0)
            && (
               var1.isOf(Items.FLINT_AND_STEEL)
                  || var1.isOf(Items.LAVA_BUCKET)
                  || var1.isOf(Items.TRIDENT)
                  || var1.isOf(Items.FIRE_CHARGE)
                  || var1.isOf(Items.TNT_MINECART)
                  || var1.isOf(Items.TNT)
            );
   }

   @Inject(
      method = {"processBlockBreakingAction", "method_14263"},
      at = {@At("HEAD")},
      cancellable = true,
      remap = false,
      require = 1
   )
   private void societybots$blockBreaking(BlockPos var1, Action var2, Direction var3, int var4, int var5, CallbackInfo var6) {
      if (CombatBoundary.militaryManager((ServerPlayerInteractionManager)(Object)this)) {
         var6.cancel();
      }
   }

   @Inject(
      method = {"tryBreakBlock", "method_14266"},
      at = {@At("HEAD")},
      cancellable = true,
      remap = false,
      require = 1
   )
   private void societybots$blockDeferredBreak(BlockPos var1, CallbackInfoReturnable<Boolean> var2) {
      ServerPlayerInteractionManager var3 = (ServerPlayerInteractionManager)(Object)this;
      if (CombatBoundary.militaryManager(var3) && !LiveWars.directedBreakAuthorized(var3, var1)) {
         var2.setReturnValue(false);
      }
   }
}
