package dev.societybots.mixin;

import dev.societybots.fabric.OfflineBotSaveEvidence;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.world.WorldSaveHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Group;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Attest only a native formal fake's actual WorldSaveHandler persistence. */
@Mixin(WorldSaveHandler.class)
abstract class FormalFakeSavedData {
    @Group(name = "societybots$formal_fake_nbt", min = 1, max = 1)
    @Redirect(method = "savePlayerData", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/entity/player/PlayerEntity;writeNbt(Lnet/minecraft/nbt/NbtCompound;)Lnet/minecraft/nbt/NbtCompound;"),
        remap = false, require = 0)
    private NbtCompound societybots$markNamed(PlayerEntity player, NbtCompound input) {
        NbtCompound saved = player.writeNbt(input);
        OfflineBotSaveEvidence.mark(player, saved);
        return saved;
    }

    @Group(name = "societybots$formal_fake_nbt", min = 1, max = 1)
    @Redirect(method = "method_262", at = @At(value = "INVOKE",
        target = "Lnet/minecraft/class_1657;method_5647(Lnet/minecraft/class_2487;)Lnet/minecraft/class_2487;"),
        remap = false, require = 0)
    private NbtCompound societybots$markIntermediary(PlayerEntity player, NbtCompound input) {
        NbtCompound saved = player.writeNbt(input);
        OfflineBotSaveEvidence.mark(player, saved);
        return saved;
    }
}
