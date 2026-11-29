package dev.societybots.mixin;

import dev.societybots.militia.LightUnitEntity;
import java.util.Optional;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin({EntityType.class})
abstract class LightWorkerEntityLoad {
   @Inject(
      method = {"getEntityFromNbt", "method_5892"},
      at = {@At("HEAD")},
      cancellable = true,
      remap = false,
      require = 1
   )
   private static void societybots$restoreWorker(NbtCompound var0, World var1, CallbackInfoReturnable<Optional<Entity>> var2) {
      if (var1 instanceof ServerWorld var3) {
         LightUnitEntity var4 = LightUnitEntity.restore(var3, var0);
         if (var4 != null) {
            var2.setReturnValue(Optional.of(var4));
         }
      }
   }
}
