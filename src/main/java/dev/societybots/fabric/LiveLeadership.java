package dev.societybots.fabric;

import dev.societybots.core.LeadershipJournal;
import dev.societybots.core.StaffTables;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.WorldSavePath;

final class LiveLeadership {
    private LiveLeadership() {}
    static LeadershipJournal read(MinecraftServer server) throws IOException {
        return LeadershipJournal.read(server.getSavePath(WorldSavePath.ROOT).resolve("societybots-leadership.tsv"));
    }
    static void confirmed(MinecraftServer server,UUID actor,StaffTables.Seat seat,String reference) {
        try {
            var proof=UUID.nameUUIDFromBytes(("societybots:practice:"+seat+":"+reference).getBytes(StandardCharsets.UTF_8));
            read(server).credit(actor,seat,actor,seat,proof,true);
        } catch(IOException | IllegalArgumentException unavailable) { /* task remains done; never invent practice */ }
    }
}
