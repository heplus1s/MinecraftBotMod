package dev.societybots.fabric;

import dev.societybots.survival.*;
import java.util.*;
import net.minecraft.server.MinecraftServer;
import org.slf4j.LoggerFactory;

/** Server-scoped resources, shared by all autonomous residents. */
final class SurvivalRuntime {
    private static final Map<MinecraftServer,SurvivalRuntime> SERVERS=new WeakHashMap<>();
    final TickBudget budget=new TickBudget();
    final PathGateway paths=new PathGateway();
    private long lastProbe=-1;
    private SurvivalRuntime() {}
    static SurvivalRuntime of(MinecraftServer server) {
        if(!server.isOnThread()) throw new IllegalStateException("survival server thread required");
        var runtime=SERVERS.computeIfAbsent(server,s->new SurvivalRuntime());
        runtime.budget.begin(server.getTicks());return runtime;
    }
    static void probe(MinecraftServer server) {
        var r=of(server);long now=server.getTicks();
        if(now%20==0 && now!=r.lastProbe) {
            r.lastProbe=now;
            // Drain node work before consuming the corresponding worker-load peak.
            int nodeExpansions=r.budget.drainPeakNodes();
            LoggerFactory.getLogger("societybots-survival").info(
                "SB_SURVIVAL mspt={} pathQueueDepth={} nodeExpansions={} blockScans={} motorActions={}",
                server.getTickTime(),r.paths.drainPeakQueueDepth(),nodeExpansions,r.budget.drainPeakScans(),r.budget.drainPeakActions());
        }
    }
    static void close(MinecraftServer server) { var r=SERVERS.remove(server);if(r!=null) r.paths.close(); }
}
