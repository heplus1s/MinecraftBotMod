package dev.societybots.fabric;

import dev.societybots.militia.LightUnitEntity;
import java.util.UUID;
import net.minecraft.block.AbstractRailBlock;
import net.minecraft.block.AbstractRedstoneGateBlock;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.HopperBlock;
import net.minecraft.block.LeverBlock;
import net.minecraft.block.ObserverBlock;
import net.minecraft.block.PistonBlock;
import net.minecraft.block.PressurePlateBlock;
import net.minecraft.block.RedstoneTorchBlock;
import net.minecraft.block.RedstoneWireBlock;
import net.minecraft.block.SculkSensorBlock;
import net.minecraft.block.TripwireBlock;
import net.minecraft.block.TripwireHookBlock;
import net.minecraft.block.WeightedPressurePlateBlock;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.damage.DamageTypes;
import net.minecraft.entity.mob.Angerable;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.FishingBobberEntity;
import net.minecraft.entity.projectile.ProjectileEntity;
import net.minecraft.item.AxeItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.SwordItem;
import net.minecraft.registry.Registries;
import net.minecraft.registry.tag.DamageTypeTags;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.network.ServerPlayerInteractionManager;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.WorldChunk;

public final class CombatBoundary {
   private CombatBoundary() {
   }

   public static boolean autonomous(Entity var0) {
      return var0 instanceof LightUnitEntity || var0 instanceof ServerPlayerEntity var1 && SocietyBotsMod.isRegisteredOrdinary(var1);
   }

   public static boolean trampleProtected(Entity var0) {
      return autonomous(var0) || var0.getPassengerList().stream().anyMatch(CombatBoundary::autonomous);
   }

   public static boolean militaryActive(ServerPlayerEntity var0) {
      return SocietyBotsMod.isRegisteredOrdinary(var0)
         && (MilitaryWork.controlsMotion(var0.getServer(), var0.getUuid()) || QuickWarOrders.hasOrder(var0.getServer(), var0.getUuid()));
   }

   public static boolean militaryManager(ServerPlayerInteractionManager var0) {
      return MilitaryWork.ownsActiveInteractions(var0) || WarSkirmishes.ownsInteractions(var0) || QuickWarOrders.ownsInteractions(var0);
   }

   public static boolean hostileMob(Entity var0) {
      EntityType var1 = var0.getType();
      return var0 instanceof HostileEntity
         && !var0.hasCustomName()
         && !(var0 instanceof Angerable)
         && var1 != EntityType.SPIDER
         && var1 != EntityType.CAVE_SPIDER
         && var1 != EntityType.PIGLIN
         && var1 != EntityType.ZOMBIFIED_PIGLIN
         && var1 != EntityType.ENDERMAN
         && var1 != EntityType.CREEPER;
   }

   public static boolean target(Entity var0, Entity var1, boolean var2) {
      World var4;
      if ((var4 = var0.getWorld()) instanceof ServerWorld) {
         ServerWorld var3 = (ServerWorld)var4;
         if (var1 != var0 && var1.getWorld() == var3 && var1.isAlive()) {
            if (!(var1 instanceof PlayerEntity var5)) {
               if (var1 instanceof LightUnitEntity) {
                  if (!var2 && LiveDiplomacy.mayEngageSubject(var3.getServer(), var0.getUuid(), var1.getUuid())) {
                     return true;
                  }

                  return false;
               }

               if (!var2 && hostileMob(var1)) {
                  return true;
               }

               return false;
            }

            if (var5.isSpectator() || var5.isCreative() || !var2 && !LiveDiplomacy.mayEngageSubject(var3.getServer(), var0.getUuid(), var1.getUuid())) {
               return false;
            }

            return true;
         }
      }

      return false;
   }

   /**
    * Check when each ranged effect is about to land, not just when choosing a target.
    * The target lookup includes current diplomacy (and denies unknown subjects).
    */
   public static boolean rangedTarget(Entity actor, Entity victim) {
      return autonomous(actor)
         && victim instanceof LivingEntity
         && allowsRangedVictim(actor.isTeammate(victim), target(actor, victim, false));
   }

   static boolean allowsRangedVictim(boolean vanillaTeammates, boolean recognizedEnemy) {
      return !vanillaTeammates && recognizedEnemy;
   }

   /** A vanilla projectile's provenance is its owner, never the victim or its nominal target. */
   public static boolean mayApplyIndirectEffect(Entity direct, Entity attacker, Entity victim) {
      if (direct instanceof ProjectileEntity projectile) {
         Entity owner = projectile.getOwner();
         if (autonomous(owner) && !rangedTarget(owner, victim)) {
            return false;
         }
      }
      if (autonomous(attacker) && !rangedTarget(attacker, victim)) {
         return false;
      }
      return !autonomous(direct) || rangedTarget(direct, victim);
   }

   public static boolean mayApplyIndirectDamage(DamageSource source, Entity victim) {
      Entity direct = source.getSource();
      if (!(direct instanceof ProjectileEntity)
         && !source.isIn(DamageTypeTags.IS_PROJECTILE)
         && !source.isOf(DamageTypes.FIREWORKS)
         && !source.isOf(DamageTypes.INDIRECT_MAGIC)) {
         return true;
      }
      return mayApplyIndirectEffect(direct, source.getAttacker(), victim);
   }

   public static boolean meleeWeapon(ItemStack var0) {
      return (var0.getItem() instanceof SwordItem || var0.getItem() instanceof AxeItem)
         && Registries.ITEM.getId(var0.getItem()).getNamespace().equals("minecraft")
         && (!var0.isDamageable() || var0.getDamage() < var0.getMaxDamage() - 1);
   }

   public static void formalStrike(ServerPlayerEntity var0, Entity var1) {
      ItemStack var2 = var0.getMainHandStack();
      if (var1 instanceof LivingEntity var3
         && militaryActive(var0)
         && !QuickWarOrders.hasOrder(var0.getServer(), var0.getUuid())
         && target(var0, var1, false)
         && CombatArms.ready(var0, var2)
         && MilitaryWork.permitsStrike(var0, var1)
         && !(var0.getAttackCooldownProgress(0.0F) < 0.92F)
         && var0.canSee(var3)
         && !(var0.squaredDistanceTo(var1) > CombatArms.reach(var0, 8.0))) {
         if (CombatArms.ranged(var2)) {
            if (CombatArms.fire(var0, var3, var1x -> MilitaryWork.permitsStrike(var0, var1x))) {
               var0.resetLastAttackedTicks();
            }
         } else {
            var0.resetLastAttackedTicks();
            CombatArms.meleeHit(var0, var3, (float)var0.getAttributeValue(EntityAttributes.GENERIC_ATTACK_DAMAGE));
         }
      }
   }

   public static boolean blockedProjectile(ProjectileEntity var0) {
      return !(var0 instanceof FishingBobberEntity) && autonomous(var0.getOwner());
   }

   public static boolean corridor(ServerWorld var0, UUID var1, BlockPos var2, BlockPos var3) {
      if (var2 != null && var3 != null && var2.isWithinDistance(var3, 28.0)) {
         int var4 = var3.getX() - var2.getX();
         int var5 = var3.getY() - var2.getY();
         int var6 = var3.getZ() - var2.getZ();
         int var7 = Math.max(Math.abs(var4), Math.max(Math.abs(var5), Math.abs(var6))) * 2;
         if (var7 == 0) {
            return safe(var0, var1, var2);
         } else {
            BlockPos var8 = null;

            for (int var9 = 0; var9 <= var7; var9++) {
               double var10 = (double)var9 / var7;
               BlockPos var12 = var2.add((int)Math.floor(var4 * var10 + 0.5), (int)Math.floor(var5 * var10 + 0.5), (int)Math.floor(var6 * var10 + 0.5));
               if (!var12.equals(var8) && !safe(var0, var1, var12)) {
                  return false;
               }

               var8 = var12;
            }

            return true;
         }
      } else {
         return false;
      }
   }

   public static boolean safe(ServerWorld var0, UUID var1, BlockPos var2) {
      if (var2 != null && LandAuthority.mayEnterCombat(var0, var1, var2)) {
         for (int var3 = -2; var3 <= 2; var3++) {
            for (int var4 = -2; var4 <= 2; var4++) {
               BlockPos var5 = var2.add(var3, 0, var4);
               int var6 = var5.getX() >> 4;
               int var7 = var5.getZ() >> 4;
               if (!var0.getWorldBorder().contains(var5)
                  || (var6 != var2.getX() >> 4 || var7 != var2.getZ() >> 4) && !LandAuthority.mayEnterCombat(var0, var1, var5)) {
                  return false;
               }

               WorldChunk var8 = var0.getChunkManager().getWorldChunk(var6, var7);
               if (var8 == null) {
                  return false;
               }

               for (int var9 = -1; var9 <= 2; var9++) {
                  BlockPos var10 = var5.up(var9);
                  if (var0.isOutOfHeightLimit(var10) || sensitive(var8.getBlockState(var10))) {
                     return false;
                  }
               }
            }
         }

         return true;
      } else {
         return false;
      }
   }

   private static boolean sensitive(BlockState var0) {
      Block var1 = var0.getBlock();
      Identifier var2 = Registries.BLOCK.getId(var1);
      String var3 = var2.getPath();
      return !var2.getNamespace().equals("minecraft")
         || var1 instanceof AbstractRailBlock
         || var1 instanceof AbstractRedstoneGateBlock
         || var1 instanceof RedstoneWireBlock
         || var1 instanceof RedstoneTorchBlock
         || var1 instanceof PistonBlock
         || var1 instanceof HopperBlock
         || var1 instanceof ObserverBlock
         || var1 instanceof LeverBlock
         || var1 instanceof PressurePlateBlock
         || var1 instanceof WeightedPressurePlateBlock
         || var1 instanceof TripwireBlock
         || var1 instanceof TripwireHookBlock
         || var1 instanceof SculkSensorBlock
         || var3.contains("redstone")
         || var3.contains("piston")
         || var1 == Blocks.DISPENSER
         || var1 == Blocks.DROPPER
         || var1 == Blocks.TNT
         || var1 == Blocks.FIRE
         || var1 == Blocks.SOUL_FIRE
         || var0.getFluidState().isIn(FluidTags.LAVA);
   }
}
