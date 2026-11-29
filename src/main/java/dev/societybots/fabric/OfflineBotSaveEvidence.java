package dev.societybots.fabric;

import dev.societybots.core.Roster;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtTagSizeTracker;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.WorldSavePath;

/** Save provenance for the offline prior-owner guard in LandMod's conquest path, not player authentication. */
public final class OfflineBotSaveEvidence {
    static final String MARKER = "societybots:formal_fake_save_v1";
    private static final long MAX_COMPRESSED = 16 * 1024 * 1024;
    private static final long MAX_NBT = 32 * 1024 * 1024;

    private OfflineBotSaveEvidence() {}

    static boolean nativeNonShadowFake(ServerPlayerEntity player) {
        if (!ResidentActors.fake(player)) return false;
        try {
            return !player.getClass().getField("isAShadow").getBoolean(player);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) {
            return false;
        }
    }

    /** Called after normal NBT serialization, only on WorldSaveHandler's save path. */
    public static void mark(PlayerEntity player, NbtCompound root) {
        // Do not allow third-party/inherited NBT data to carry the provenance tag through a human save.
        root.remove(MARKER);
        if (!(player instanceof ServerPlayerEntity bot) || !nativeNonShadowFake(bot)) return;
        MinecraftServer server = bot.getServer();
        if (server == null || !server.isOnThread() || server.getPlayerManager().getPlayer(bot.getUuid()) != bot
                || server.getPlayerManager().isOperator(bot.getGameProfile()) || bot.hasPermissionLevel(1)) return;
        if (!registeredBot(server, bot)) return;
        root.putUuid(MARKER, bot.getUuid());
    }

    private static boolean registeredBot(MinecraftServer server, ServerPlayerEntity bot) {
        try {
            if (BotLifecycle.enrolled(bot)) {
                return BotLifecycle.entries(server).stream().anyMatch(entry -> registeredAs(entry, bot));
            }
            // Server-stop callback can discard the in-memory roster before vanilla's last save.
            // Re-read the existing authoritative registry; never mutate or backfill it.
            Path roster = server.getSavePath(WorldSavePath.ROOT).resolve("societybots-roster.tsv");
            return Roster.read(roster).bots().stream().anyMatch(entry -> registeredAs(entry, bot));
        } catch (IOException | RuntimeException ex) {
            return false;
        }
    }

    private static boolean registeredAs(Roster.Bot entry, ServerPlayerEntity bot) {
        return entry.id().equals(bot.getUuid()) && entry.name().equalsIgnoreCase(bot.getGameProfile().getName());
    }

    static boolean hasVerifiedFakeSaves(MinecraftServer server, UUID contestant) {
        if (server == null || contestant == null || !server.isOnThread()) return false;
        try {
            return LiveDiplomacy.strictlyBotLord(server, contestant)
                 && verifiedFiles(server.getSavePath(WorldSavePath.PLAYERDATA), contestant);
        } catch (IOException | RuntimeException | LinkageError ex) {
            return false;
        }
    }

    static boolean verifiedFiles(Path playerData, UUID id) {
        try {
            BasicFileAttributes directory = Files.readAttributes(playerData, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            return directory.isDirectory()
                && verifyOne(playerData.resolve(id + ".dat"), id)
                && verifyOne(playerData.resolve(id + ".dat_old"), id);
        } catch (IOException | RuntimeException ex) {
            return false;
        }
    }

    private static boolean verifyOne(Path path, UUID id) throws IOException {
        BasicFileAttributes attributes;
        try {
            attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
        } catch (NoSuchFileException absent) {
            return true;
        }
        if (!attributes.isRegularFile() || attributes.size() <= 0 || attributes.size() > MAX_COMPRESSED) return false;
        try (var bytes = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS);
             var input = new DataInputStream(new GZIPInputStream(bytes))) {
            NbtCompound root = NbtIo.read(input, new NbtTagSizeTracker(MAX_NBT));
            return root.containsUuid("UUID") && id.equals(root.getUuid("UUID"))
                && root.containsUuid(MARKER) && id.equals(root.getUuid(MARKER));
        }
    }
}
