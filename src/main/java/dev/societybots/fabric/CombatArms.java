package dev.societybots.fabric;

import dev.societybots.militia.LightUnitEntity;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.damage.DamageTypes;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.CrossbowItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtList;
import net.minecraft.particle.ParticleTypes;
import net.minecraft.potion.PotionUtil;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult.Type;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.World;
import net.minecraft.world.RaycastContext.FluidHandling;
import net.minecraft.world.RaycastContext.ShapeType;

public final class CombatArms {
   private static final int RANGE = 22;

   private CombatArms() {
   }

   public static boolean weapon(ItemStack var0) {
      return CombatBoundary.meleeWeapon(var0) || ranged(var0);
   }

   public static boolean ranged(ItemStack var0) {
      return (var0.isOf(Items.BOW) || var0.isOf(Items.CROSSBOW) || splash(var0)) && (!var0.isDamageable() || var0.getDamage() < var0.getMaxDamage() - 1);
   }

   public static boolean supply(ItemStack var0) {
      return var0.isOf(Items.ARROW) || firework(var0) || splash(var0);
   }

   private static boolean firework(ItemStack var0) {
      NbtCompound var1 = var0.getSubNbt("Fireworks");
      return var0.isOf(Items.FIREWORK_ROCKET) && var1 != null && !var1.getList("Explosions", 10).isEmpty();
   }

   private static boolean splash(ItemStack var0) {
      if (!var0.isOf(Items.SPLASH_POTION)) {
         return false;
      } else {
         var var1 = PotionUtil.getPotionEffects(var0);
         return !var1.isEmpty()
            && var1.stream()
               .allMatch(
                  var0x -> var0x.getEffectType() == StatusEffects.INSTANT_DAMAGE
                     || var0x.getEffectType() == StatusEffects.POISON
                     || var0x.getEffectType() == StatusEffects.WEAKNESS
               );
      }
   }

   private static boolean ammo(ItemStack var0, ItemStack var1) {
      return var1.isOf(Items.ARROW) || var0.isOf(Items.CROSSBOW) && firework(var1);
   }

   public static boolean ready(LivingEntity var0, ItemStack var1) {
      return CombatBoundary.meleeWeapon(var1) || ranged(var1) && round(var0, var1) != null;
   }

   public static double reach(LivingEntity var0, double var1) {
      return ranged(var0.getMainHandStack()) && ready(var0, var0.getMainHandStack()) ? (splash(var0.getMainHandStack()) ? 144 : 484) : var1;
   }

   public static int interval(ItemStack var0) {
      if (var0.isOf(Items.CROSSBOW)) {
         return 25 - 5 * Math.min(3, EnchantmentHelper.getLevel(Enchantments.QUICK_CHARGE, var0));
      } else {
         return var0.isOf(Items.BOW) ? 22 : 24;
      }
   }

   private static CombatArms.Round round(LivingEntity var0, ItemStack var1) {
      if (splash(var1)) {
         return new CombatArms.Round(var1.copyWithCount(1), () -> var1.decrement(1));
      } else if (var1.isOf(Items.CROSSBOW) && CrossbowItem.isCharged(var1)) {
         NbtCompound var6 = var1.getNbt();
         NbtList var8 = var6 == null ? null : var6.getList("ChargedProjectiles", 10);
         ItemStack var10 = var8 != null && !var8.isEmpty() ? ItemStack.fromNbt(var8.getCompound(0)) : ItemStack.EMPTY;
         return !ammo(var1, var10) ? null : new CombatArms.Round(var10.copyWithCount(1), () -> {
            CrossbowItem.setCharged(var1, false);
            if (var1.getNbt() != null) {
               var1.getNbt().remove("ChargedProjectiles");
            }
         });
      } else {
         if (var0 instanceof ServerPlayerEntity var2) {
            ItemStack var3 = var2.getOffHandStack();
            if (ammo(var1, var3)) {
               return new CombatArms.Round(var3.copyWithCount(1), () -> var3.decrement(1));
            }

            for (int var4 = 0; var4 < 36; var4++) {
               ItemStack var5 = var2.getInventory().getStack(var4);
               if (ammo(var1, var5)) {
                  return new CombatArms.Round(var5.copyWithCount(1), () -> var5.decrement(1));
               }
            }
         } else if (var0 instanceof LightUnitEntity var7) {
            ItemStack var9 = var7.combatAmmo(var1x -> ammo(var1, var1x));
            if (!var9.isEmpty()) {
               return new CombatArms.Round(var9.copyWithCount(1), () -> var9.decrement(1));
            }
         }

         return null;
      }
   }

   public static boolean fire(LivingEntity var0, LivingEntity var1, Predicate<LivingEntity> var2) {
      World var4;
      if ((var4 = var0.getWorld()) instanceof ServerWorld) {
         ServerWorld var3 = (ServerWorld)var4;
         if (CombatBoundary.autonomous(var0)
            && QuickWarOrders.fireAllowed(var3.getServer(), var0.getUuid())
            && var2.test(var1)
            && CombatBoundary.rangedTarget(var0, var1)
            && var0.canSee(var1)) {
            ItemStack var5 = var0.getMainHandStack();
            if (ranged(var5) && !(var0.squaredDistanceTo(var1) > reach(var0, 0.0))) {
               CombatArms.Round var6 = round(var0, var5);
               if (var6 != null && clear(var3, var0, var0.getEyePos(), var1.getBoundingBox().getCenter())) {
                  boolean var7 = var5.isOf(Items.CROSSBOW);
                  int var8 = var7 ? Math.min(1, EnchantmentHelper.getLevel(Enchantments.MULTISHOT, var5)) : 0;
                  int var9 = var7 ? Math.min(4, EnchantmentHelper.getLevel(Enchantments.PIERCING, var5)) : 0;
                  boolean var10 = var5.isOf(Items.BOW) && EnchantmentHelper.getLevel(Enchantments.FLAME, var5) > 0;
                  int var11 = var5.isOf(Items.BOW) ? Math.min(5, EnchantmentHelper.getLevel(Enchantments.POWER, var5)) : 0;
                  boolean var12 = splash(var6.stack);
                  boolean var13 = firework(var6.stack);
                  Vec3d var14 = var0.getEyePos();
                  Vec3d var15 = var1.getBoundingBox().getCenter().subtract(var14).normalize();
                  var6.spend.run();
                  var0.swingHand(Hand.MAIN_HAND);
                  if (var5.isDamageable()) {
                     var5.damage((var13 ? 3 : 1) * (1 + 2 * var8), var0, var0x -> var0x.sendEquipmentBreakStatus(EquipmentSlot.MAINHAND));
                  }

                  HashSet var16 = new HashSet();

                  for (int var17 = -var8; var17 <= var8; var17++) {
                     Vec3d var18 = var15.rotateY((float)(var17 * Math.PI / 18.0));
                     trace(
                        var3,
                        var0,
                        var14,
                        var14.add(var18.multiply(var12 ? 12 : 22)),
                        var6.stack,
                        var2,
                        var13,
                        var12,
                        var9,
                        var10,
                        var7 ? 8.0F : 6.0F + (var11 == 0 ? 0.0F : var11 * 0.5F + 0.5F),
                        var16
                     );
                  }

                  if (var12 && var5.isEmpty()) {
                     refill(var0, var6.stack);
                  }

                  return true;
               }

               return false;
            }

            return false;
         }
      }

      return false;
   }

   private static void refill(LivingEntity var0, ItemStack var1) {
      Predicate<ItemStack> var2 = var1x -> splash(var1x) && ItemStack.canCombine(var1x, var1);
      if (var0 instanceof LightUnitEntity var3) {
         ItemStack var4 = var3.combatAmmo(var2);
         if (!var4.isEmpty()) {
            var3.equipStack(EquipmentSlot.MAINHAND, var4.split(1));
         }
      } else if (var0 instanceof ServerPlayerEntity var7) {
         for (int var5 = 0; var5 < 36; var5++) {
            if (var5 != var7.getInventory().selectedSlot) {
               ItemStack var6 = var7.getInventory().getStack(var5);
               if (var2.test(var6)) {
                  var7.getInventory().setStack(var7.getInventory().selectedSlot, var6.split(1));
                  var7.getInventory().markDirty();
                  break;
               }
            }
         }
      }
   }

   private static void trace(
      ServerWorld var0,
      LivingEntity var1,
      Vec3d var2,
      Vec3d var3,
      ItemStack var4,
      Predicate<LivingEntity> var5,
      boolean var6,
      boolean var7,
      int var8,
      boolean var9,
      float var10,
      Set<UUID> var11
   ) {
      Vec3d var12 = var2;
      BlockPos var13 = null;
      int var14 = (int)Math.ceil(var3.distanceTo(var2) * 2.0);

      for (int var15 = 1; var15 <= var14; var15++) {
         Vec3d var16 = var2.lerp(var3, (double)var15 / var14);
         BlockPos var17 = BlockPos.ofFloored(var16);
         if (!var17.equals(var13)) {
            if (!CombatBoundary.safe(var0, var1.getUuid(), var17)) {
               break;
            }

            var13 = var17;
         }

         BlockHitResult var18 = var0.raycast(new RaycastContext(var12, var16, ShapeType.COLLIDER, FluidHandling.NONE, var1));
         if (var18.getType() != Type.MISS) {
            if (var6 || var7) {
               splashHit(var0, var1, var12, var4, var5, var6, var11);
            }
            break;
         }

         Box var19 = new Box(var12, var16).expand(0.22);
         Vec3d var20 = var12;
         var var21 = var0.getOtherEntities(var1, var19, var1x -> var1x.isAlive() && !var1x.isSpectator() && !var11.contains(var1x.getUuid()))
            .stream()
            .flatMap(
               var2x -> var2x.getBoundingBox()
                  .expand(0.12)
                  .raycast(var20, var16)
                  .or(() -> var2x.getBoundingBox().expand(0.12).contains(var20) ? Optional.of(var20) : Optional.empty())
                  .stream()
                  .map(var2xx -> new CombatArms.Contact(var2x, var2xx.squaredDistanceTo(var20)))
            )
            .sorted(Comparator.comparingDouble(CombatArms.Contact::distance))
            .toList();
         if (var15 % 4 == 0) {
            var0.spawnParticles(
               var6 ? ParticleTypes.FIREWORK : (var7 ? ParticleTypes.WITCH : ParticleTypes.CRIT), var16.x, var16.y, var16.z, 1, 0.0, 0.0, 0.0, 0.0
            );
         }

         for (CombatArms.Contact var22 : var21) {
            Entity var24 = var22.entity;
            if (var24 instanceof LivingEntity var25 && var5.test(var25) && CombatBoundary.rangedTarget(var1, var24)) {
               if (!var6 && !var7) {
                  if (var11.add(var24.getUuid())
                     && CombatBoundary.rangedTarget(var1, var25)
                     && var25.damage(projectile(var0, var1, false), var10)
                     && var9
                     && CombatBoundary.rangedTarget(var1, var25)) {
                     var25.setOnFireFor(5);
                  }

                  if (var8-- <= 0) {
                     return;
                  }
                  continue;
               }

               splashHit(
                  var0, var1, var20.lerp(var16, Math.min(1.0, Math.sqrt(var22.distance) / Math.max(0.001, var20.distanceTo(var16)))), var4, var5, var6, var11
               );
               return;
            }

            return;
         }

         var12 = var16;
         if (var15 == var14 && (var6 || var7)) {
            splashHit(var0, var1, var16, var4, var5, var6, var11);
         }
      }
   }

   private static boolean clear(ServerWorld var0, LivingEntity var1, Vec3d var2, Vec3d var3) {
      return CombatBoundary.corridor(var0, var1.getUuid(), BlockPos.ofFloored(var2), BlockPos.ofFloored(var3))
         && var0.raycast(new RaycastContext(var2, var3, ShapeType.COLLIDER, FluidHandling.NONE, var1)).getType() == Type.MISS;
   }

   private static void splashHit(ServerWorld var0, LivingEntity var1, Vec3d var2, ItemStack var3, Predicate<LivingEntity> var4, boolean var5, Set<UUID> var6) {
      double var7 = var5 ? 3.25 : 4.0;
      var0.spawnParticles(var5 ? ParticleTypes.FIREWORK : ParticleTypes.WITCH, var2.x, var2.y, var2.z, 15, 0.35, 0.35, 0.35, 0.01);

      for (LivingEntity var9 : var0.getEntitiesByClass(
         LivingEntity.class, new Box(var2, var2).expand(var7), var2x -> var4.test(var2x) && CombatBoundary.rangedTarget(var1, var2x)
      )) {
         Vec3d var11 = var9.getBoundingBox().getCenter();
         double var12 = 1.0 - var11.distanceTo(var2) / var7;
         if (var12 > 0.0 && clear(var0, var1, var2, var11)
            && CombatBoundary.rangedTarget(var1, var9) && var6.add(var9.getUuid())) {
            if (var5) {
               var9.damage(projectile(var0, var1, true), (5 + 2 * Math.min(7, var3.getSubNbt("Fireworks").getList("Explosions", 10).size())) * (float)var12);
            } else {
               for (StatusEffectInstance var14 : PotionUtil.getPotionEffects(var3)) {
                  if (!CombatBoundary.rangedTarget(var1, var9)) {
                     break;
                  }
                  int var16 = Math.min(1, var14.getAmplifier());
                  if (var14.getEffectType() == StatusEffects.INSTANT_DAMAGE) {
                     var14.getEffectType().applyInstantEffect(var1, var1, var9, var16, var12);
                  } else {
                     int var17 = (int)(Math.min(4800, var14.getDuration()) * var12);
                     if (var17 > 20) {
                        var9.addStatusEffect(new StatusEffectInstance(var14.getEffectType(), var17, var16), var1);
                     }
                  }
               }
            }
         }
      }
   }

   private static DamageSource projectile(ServerWorld var0, LivingEntity var1, boolean var2) {
      return new DamageSource(var0.getRegistryManager().get(RegistryKeys.DAMAGE_TYPE).entryOf(var2 ? DamageTypes.FIREWORKS : DamageTypes.ARROW), var1);
   }

   private static DamageSource source(LivingEntity var0) {
      return var0 instanceof PlayerEntity var1 ? var0.getDamageSources().playerAttack(var1) : var0.getDamageSources().mobAttack(var0);
   }

   public static boolean meleeHit(LivingEntity var0, LivingEntity var1, float var2) {
      ItemStack var3 = var0.getMainHandStack();
      if (CombatBoundary.meleeWeapon(var3) && var1.damage(source(var0), var2)) {
         int var4 = Math.min(2, EnchantmentHelper.getLevel(Enchantments.FIRE_ASPECT, var3));
         if (var4 > 0) {
            var1.setOnFireFor(4 * var4);
         }

         var3.damage(1, var0, var0x -> var0x.sendEquipmentBreakStatus(EquipmentSlot.MAINHAND));
         return true;
      } else {
         return false;
      }
   }

   private record Contact(Entity entity, double distance) {
   }

   private record Round(ItemStack stack, Runnable spend) {
   }
}
