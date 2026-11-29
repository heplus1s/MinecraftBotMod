package dev.societybots.fabric;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.UUID;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtIo;

public final class OfflineBotSaveChecks {
    public static void main(String[] args) throws Exception {
        Path test = Files.createTempDirectory("societybots-offline-save-proof");
        try {
            var id = UUID.randomUUID();
            var playerdata = test.resolve("playerdata");
            check(!OfflineBotSaveEvidence.verifiedFiles(playerdata, id), "unavailable directory");
            Files.createDirectory(playerdata);
            var current = playerdata.resolve(id + ".dat");
            var backup = playerdata.resolve(id + ".dat_old");
            check(OfflineBotSaveEvidence.verifiedFiles(playerdata, id), "both files definitely absent");
            write(current, id, null);
            check(!OfflineBotSaveEvidence.verifiedFiles(playerdata, id), "untagged vanilla save");
            write(current, id, id);
            check(OfflineBotSaveEvidence.verifiedFiles(playerdata, id), "attested native fake save");
            write(backup, id, null);
            check(!OfflineBotSaveEvidence.verifiedFiles(playerdata, id), "untagged old save cannot be ignored");
            write(backup, id, UUID.randomUUID());
            check(!OfflineBotSaveEvidence.verifiedFiles(playerdata, id), "wrong marker UUID");
            write(backup, UUID.randomUUID(), id);
            check(!OfflineBotSaveEvidence.verifiedFiles(playerdata, id), "wrong player UUID");
            write(backup, id, id);
            check(OfflineBotSaveEvidence.verifiedFiles(playerdata, id), "both native fake saves attested");
            Files.writeString(backup, "not compressed NBT");
            check(!OfflineBotSaveEvidence.verifiedFiles(playerdata, id), "corrupted save fails closed");
            Files.delete(backup);
            Files.createDirectory(backup);
            check(!OfflineBotSaveEvidence.verifiedFiles(playerdata, id), "non-regular save fails closed");
            Files.delete(backup);
            Files.createSymbolicLink(backup, current);
            check(!OfflineBotSaveEvidence.verifiedFiles(playerdata, id), "linked save fails closed");
            Path linkedDirectory = test.resolve("linked-playerdata");
            Files.createSymbolicLink(linkedDirectory, playerdata);
            check(!OfflineBotSaveEvidence.verifiedFiles(linkedDirectory, id), "linked directory fails closed");
            System.out.println("OFFLINE_BOT_SAVE_EVIDENCE_PASS");
        } finally {
            try (var paths = Files.walk(test)) {
                for (Path p : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
            }
        }
    }

    private static void write(Path save, UUID owner, UUID marker) throws Exception {
        NbtCompound root = new NbtCompound();
        root.putUuid("UUID", owner);
        if (marker != null) root.putUuid(OfflineBotSaveEvidence.MARKER, marker);
        NbtIo.writeCompressed(root, save.toFile());
    }

    private static void check(boolean result, String expected) {
        if (!result) throw new AssertionError(expected);
    }
}
