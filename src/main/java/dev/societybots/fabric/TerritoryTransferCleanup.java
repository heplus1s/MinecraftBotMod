package dev.societybots.fabric;

import dev.societybots.core.TerritoryTransferJournal;
import dev.societybots.core.TerritoryTransferJournal.Change;
import dev.societybots.core.TerritoryTransferJournal.Parcel;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** A cross-mod write-ahead fence. Only Land's durable transfer receipt can unlock a completed operation. */
public final class TerritoryTransferCleanup {
    private static final Logger LOG = LoggerFactory.getLogger("SocietyBotsTerritoryFence");
    private static final Map<MinecraftServer, TerritoryTransferJournal> JOURNALS = new WeakHashMap<>();
    private TerritoryTransferCleanup() {}

    private static TerritoryTransferJournal state(MinecraftServer server) throws IOException {
        if (server == null || !server.isOnThread()) throw new IOException("off server thread");
        TerritoryTransferJournal journal = JOURNALS.get(server);
        if (journal == null) {
            journal = TerritoryTransferJournal.read(server.getSavePath(WorldSavePath.ROOT).resolve("societybots-territory-fences.tsv"));
            JOURNALS.put(server, journal);
        }
        return journal;
    }

    public static boolean fenced(ServerWorld world, UUID owner, BlockPos pos) {
        if (world == null || owner == null || pos == null) return true;
        try {
            return state(world.getServer()).fenced(
                new Parcel(world.getRegistryKey().getValue().toString(), pos.getX() >> 4, pos.getZ() >> 4), owner);
        } catch (IOException | RuntimeException ex) { return true; }
    }

    public static long bindingEpoch(ServerWorld world) {
        try { return state(world == null ? null : world.getServer()).epoch(); }
        catch (IOException | RuntimeException ex) { return -1; }
    }

    public static boolean invalidatedBinding(ServerWorld world, UUID owner, BlockPos pos, long bindingEpoch) {
        if (world == null || owner == null || pos == null) return true;
        try {
            return state(world.getServer()).invalidated(new Parcel(world.getRegistryKey().getValue().toString(),
                    pos.getX() >> 4, pos.getZ() >> 4), owner, bindingEpoch);
        } catch (IOException | RuntimeException ex) { return true; }
    }

    public static boolean revokedBinding(ServerWorld world, UUID owner, BlockPos pos, long bindingEpoch) {
        if (world == null || owner == null || pos == null) return false;
        try {
            return state(world.getServer()).revoked(new Parcel(world.getRegistryKey().getValue().toString(),
                    pos.getX() >> 4, pos.getZ() >> 4), owner, bindingEpoch);
        } catch (IOException | RuntimeException ex) { return false; }
    }

    static boolean complete(MinecraftServer server, Change intent) throws IOException {
        return state(server).completed(intent) && WarLandBridge.confirmed(server, intent);
    }

    static boolean before(MinecraftServer server, String dimension, int x, int z, UUID prior, UUID winner, UUID operation) {
        try {
            if (!LiveDiplomacy.strictlyBotLord(server, prior)) return false;
            return state(server).stage(new Change(new Parcel(dimension, x, z), prior, winner, operation));
        } catch (IOException | RuntimeException ex) {
            LOG.warn("Unable to fence territorial work before owner change", ex);
            return false;
        }
    }

    static boolean after(MinecraftServer server, String dimension, int x, int z, UUID prior, UUID winner, UUID operation) {
        try {
            TerritoryTransferJournal journal = state(server);
            Change intent = new Change(new Parcel(dimension, x, z), prior, winner, operation);
            if (!journal.matches(intent)) return false;
            if (!WarLandBridge.confirmed(server, intent)) return false;
            for (ServerWorld world : server.getWorlds()) {
                if (!world.getRegistryKey().getValue().toString().equals(dimension)) continue;
                TerritorialWorkInvalidation.invalidate(world, prior, new ChunkPos(x, z));
                LiveWars.invalidateProgress(server, intent.parcel());
                return journal.finish(intent);
            }
        } catch (IOException | RuntimeException ex) {
            LOG.warn("Territorial work remains fenced pending cleanup", ex);
        }
        return false;
    }

    static void abortRejected(MinecraftServer server, Change intent) throws IOException {
        TerritoryTransferJournal journal = state(server);
        if (journal.matches(intent) && intent.oldOwner().equals(WarLandBridge.confirmedOwner(server, intent.parcel()))) {
            journal.abort(intent);
        }
    }

    static void retry(MinecraftServer server) throws IOException {
        for (Change row : state(server).pending()) {
            Parcel parcel = row.parcel();
            after(server, parcel.dimension(), parcel.chunkX(), parcel.chunkZ(), row.oldOwner(), row.winner(), row.operation());
        }
    }
}
