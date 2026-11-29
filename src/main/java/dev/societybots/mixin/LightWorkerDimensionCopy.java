package dev.societybots.mixin;

import dev.societybots.militia.LightUnitEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin({Entity.class})
abstract class LightWorkerDimensionCopy {
   @Redirect(
      method = {"moveToWorld"},
      at = @At(
         value = "INVOKE",
         target = "Lnet/minecraft/entity/EntityType;create(Lnet/minecraft/world/World;)Lnet/minecraft/entity/Entity;"
      ),
      remap = false,
      require = 0
   )
   @Group(
      name = "societybots$light_worker_dimension",
      min = 1,
      max = 1
   )
   private Entity societybots$copyWorkerNamed(EntityType<?> var1, World var2) {
      return this.societybots$dimensionEntity(var1, var2);
   }

   @Redirect(
      method = {"method_5731"},
      at = @At(
         value = "INVOKE",
         target = "Lnet/minecraft/class_1299;method_5883(Lnet/minecraft/class_1937;)Lnet/minecraft/class_1297;"
      ),
      remap = false,
      require = 0
   )
   @Group(
      name = "societybots$light_worker_dimension",
      min = 1,
      max = 1
   )
   private Entity societybots$copyWorkerIntermediary(EntityType<?> var1, World var2) {
      return this.societybots$dimensionEntity(var1, var2);
   }

   private Entity societybots$dimensionEntity(EntityType<?> var1, World var2) {
      return (Entity)((Object)this instanceof LightUnitEntity && var2 instanceof ServerWorld var3 ? new LightUnitEntity(var3) : var1.create(var2));
   }
}
