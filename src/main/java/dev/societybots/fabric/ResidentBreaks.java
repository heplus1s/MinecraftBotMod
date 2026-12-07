package dev.societybots.fabric;

import dev.societybots.core.*;
import java.io.IOException;
import java.util.*;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.WorldSavePath;

/** Interruptible leisure for unassigned residents; arrival may prompt at most one round. */
final class ResidentBreaks {
    private record Break(ServerPlayerEntity bot,ResidentAuthority.Stamp stamp,Employment.Scheme scheme,
                         WorldCounters.ArcadeStop destination,WorkWalk walk,long until) {}
    private static final Map<MinecraftServer,Map<UUID,Break>> ACTIVE=new WeakHashMap<>();
    private static final Map<MinecraftServer,Map<UUID,Long>> NEXT=new WeakHashMap<>();
    private ResidentBreaks() {}
    static void install() {
        ServerLifecycleEvents.SERVER_STOPPING.register(server->{
            var map=ACTIVE.remove(server);
            if(map!=null) map.values().forEach(ResidentBreaks::stop);
            NEXT.remove(server);
        });
        ServerTickEvents.END_SERVER_TICK.register(server->{
            var entries=ACTIVE.computeIfAbsent(server,key->new HashMap<>());
            var now=server.getOverworld().getTime();
            var iter=entries.entrySet().iterator();
            while(iter.hasNext()) {
                var cell=iter.next(); var live=cell.getValue();
                if(now>=live.until() || !live.stamp().equals(SocietyBotsMod.ordinaryStamp(live.bot()))
                        || live.bot().isOnFire() || live.bot().hasVehicle() || ResidentSurvival.mustSuspend(live.bot())
                        || !ResidentLeisure.withinLeisureHours(live.scheme(),live.bot().getServerWorld().getTimeOfDay())
                        || busy(server,cell.getKey())
                        || AdvancedPriorities.level(live.bot()) != AdvancedArbitration.Level.FREE_AUTONOMY) { stop(live); iter.remove(); }
                else if(live.walk()!=null) {
                    var outcome=live.walk().tick();
                    if(outcome!=WorkWalk.Result.MOVING) {
                        live.walk().stop();
                        if(outcome==WorkWalk.Result.REACHED) ResidentArcade.atTable(live.bot(),live.destination(),now);
                        cell.setValue(new Break(live.bot(),live.stamp(),live.scheme(),null,null,Math.min(live.until(),now+240)));
                    }
                }
            }
            if(server.getTicks()%600!=27) return;
            var stamps=NEXT.computeIfAbsent(server,key->new HashMap<>());
            try {
                var journal=PayrollJournal.read(server.getSavePath(WorldSavePath.ROOT).resolve("societybots-payroll.tsv"));
                for(var row:journal.entries()) {
                    var e=row.agreement();
                    if(e.scheme()==Employment.Scheme.INDEPENDENT
                            || WorkProgress.standby(e,HiredStandby.assigned(server,e.bot()))
                            || entries.containsKey(e.bot()) || busy(server,e.bot())
                            || now<stamps.getOrDefault(e.bot(),0L)) continue;
                    var bot=server.getPlayerManager().getPlayer(e.bot());
                    var stamp=SocietyBotsMod.ordinaryStamp(bot);
                    if(stamp==null || AdvancedPriorities.level(bot) != AdvancedArbitration.Level.FREE_AUTONOMY || !bot.isOnGround() || bot.isOnFire() || bot.hasVehicle() || ResidentSurvival.mustSuspend(bot)) continue;
                    if(!ResidentLeisure.withinLeisureHours(e.scheme(),bot.getServerWorld().getTimeOfDay())) continue;
                    int roll=bot.getRandom().nextInt(100);
                    var traits=ResidentTraits.forId(e.bot());
                    var base=new ResidentLeisure.Conditions(true,false,false,true,bot.getServerWorld().getTimeOfDay(),now,0);
                    var may=ResidentLeisure.choose(e.scheme(),traits,base,roll);
                    boolean wantsVisit=may==ResidentLeisure.Activity.IDLE_VISIT || may==ResidentLeisure.Activity.OFF_SHIFT_VISIT;
                    var stop=wantsVisit?WorldCounters.nearbyArcadeStand(bot).orElse(null):null;
                    var walk=stop==null?null:WorkWalk.toPoint(bot,stop.stand()).orElse(null);
                    if(may==ResidentLeisure.Activity.NONE) continue;
                    entries.put(e.bot(),new Break(bot,stamp,e.scheme(),stop,walk,now+(walk==null?240:520)));
                    stamps.put(e.bot(),now+2400);
                }
            } catch(IOException | IllegalArgumentException invalid) { /* unreadable employment is not a leisure grant */ }
        });
    }
    static void interrupt(MinecraftServer server,UUID id) {
        var map=ACTIVE.get(server);
        if(map!=null) { var last=map.remove(id); if(last!=null) stop(last); }
    }
    private static void stop(Break rest) { if(rest.walk()!=null) rest.walk().stop(); }
    private static boolean busy(MinecraftServer server,UUID id) {
        return WorkAssignments.controlsMotion(server,id) || ConstructionWork.controlsMotion(server,id) || MilitaryWork.busy(server,id) || LiveWork.busy(server,id);
    }
}
