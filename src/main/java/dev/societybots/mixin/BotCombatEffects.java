package dev.societybots.mixin;

import dev.societybots.fabric.CombatBoundary;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.effect.StatusEffect;
import net.minecraft.entity.effect.StatusEffectCategory;
import net.minecraft.entity.effect.StatusEffectInstance;
import net.minecraft.entity.projectile.PersistentProjectileEntity;
import net.minecraft.entity.projectile.ProjectileEntity;
import net.minecraft.util.hit.EntityHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Last-chance gate before damage or status effects. CombatArms separately checks each
 * ray/AOE victim, including the fire side effect before it can escape the damage gate.
 */
@Mixin(LivingEntity.class)
abstract class BotCombatEffects {
    @Inject(method = {"damage", "method_5643"}, at = @At("HEAD"),
            cancellable = true, remap = false, require = 1)
    private void societybots$guardIndirectDamage(DamageSource source, float amount,
                                                   CallbackInfoReturnable<Boolean> result) {
        LivingEntity victim = (LivingEntity)(Object)this;
        if (!victim.getWorld().isClient() && !CombatBoundary.mayApplyIndirectDamage(source, victim)) {
            result.setReturnValue(false);
        }
    }

    @Inject(method = {
            "addStatusEffect(Lnet/minecraft/entity/effect/StatusEffectInstance;Lnet/minecraft/entity/Entity;)Z",
            "method_37222(Lnet/minecraft/class_1293;Lnet/minecraft/class_1297;)Z"},
            at = @At("HEAD"), cancellable = true, remap = false, require = 1)
    private void societybots$guardStatusAddition(StatusEffectInstance effect, Entity source,
                                                   CallbackInfoReturnable<Boolean> result) {
        if (societybots$blockedStatus((LivingEntity)(Object)this, effect, source)) {
            result.setReturnValue(false);
        }
    }

    @Inject(method = {"setStatusEffect", "method_26082"}, at = @At("HEAD"),
            cancellable = true, remap = false, require = 1)
    private void societybots$guardStatusReplacement(StatusEffectInstance effect, Entity source, CallbackInfo ci) {
        if (societybots$blockedStatus((LivingEntity)(Object)this, effect, source)) {
            ci.cancel();
        }
    }

    private static boolean societybots$blockedStatus(LivingEntity victim, StatusEffectInstance effect, Entity source) {
        if (victim.getWorld().isClient()) {
            return false;
        }
        return (source instanceof ProjectileEntity || effect.getEffectType().getCategory() == StatusEffectCategory.HARMFUL)
                && !CombatBoundary.mayApplyIndirectEffect(source, source, victim);
    }
}

/** Instant splash effects can modify health directly (e.g. heal undead), bypassing addStatusEffect. */
@Mixin(StatusEffect.class)
abstract class BotCombatInstantEffects {
    @Inject(method = {"applyInstantEffect", "method_5564"}, at = @At("HEAD"),
            cancellable = true, remap = false, require = 1)
    private void societybots$beforeInstantEffect(Entity direct, Entity attacker, LivingEntity victim,
                                                 int amplifier, double proximity, CallbackInfo ci) {
        if (!victim.getWorld().isClient()
                && (direct instanceof ProjectileEntity || ((StatusEffect)(Object)this).getCategory() == StatusEffectCategory.HARMFUL)
                && !CombatBoundary.mayApplyIndirectEffect(direct, attacker, victim)) {
            ci.cancel();
        }
    }
}

/** Native arrows are not the mod's authorized rays; keep them from igniting/knocking back before damage. */
@Mixin(PersistentProjectileEntity.class)
abstract class BotCombatArrowContact {
    @Inject(method = {"onEntityHit", "method_7454"}, at = @At("HEAD"),
            cancellable = true, remap = false, require = 1)
    private void societybots$beforeNativeArrowContact(EntityHitResult hit, CallbackInfo ci) {
        PersistentProjectileEntity arrow = (PersistentProjectileEntity)(Object)this;
        if (!arrow.getWorld().isClient() && CombatBoundary.blockedProjectile(arrow)) {
            arrow.discard();
            ci.cancel();
        }
    }
}
