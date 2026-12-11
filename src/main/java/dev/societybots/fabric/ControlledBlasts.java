package dev.societybots.fabric;

import dev.societybots.core.ControlledBlast;
import dev.societybots.core.ExcavationPlan.*;
import java.util.*;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;

/** Volatile confirmations: a restart never resumes an armed order. Physical TNT/items remain in the world. */
final class ControlledBlasts {
 private record Job(ControlledBlast blast,ControlledBlastPort port) {}
 private static final Map<MinecraftServer,Map<UUID,Job>> JOBS=new WeakHashMap<>();
 private ControlledBlasts() {}
 private static ControlledBlast.Authority authority(ServerPlayerEntity p) {
  return new ControlledBlast.Authority(p==null?null:p.getUuid(),LiveHiring.human(p),
   p!=null&&(p.hasPermissionLevel(2)||LiveNobility.mayLead(p.getServer(),p.getUuid())));
 }
 static void install() {
  ServerLifecycleEvents.SERVER_STOPPED.register(JOBS::remove);
  ServerTickEvents.END_SERVER_TICK.register(server->{
   var jobs=JOBS.get(server);if(jobs==null)return;
   var it=jobs.entrySet().iterator();while(it.hasNext()) {var entry=it.next();
    var job=entry.getValue();var p=server.getPlayerManager().getPlayer(entry.getKey());
    job.blast.tick(authority(p),server.getOverworld().getTime(),server.getTickTime(),job.port);
    if(job.blast.phase()==ControlledBlast.Phase.REVOKED&&job.port.abandonedClearance(job.blast.quote().points()))it.remove();
   }
  });
 }
 static String quote(ServerPlayerEntity owner,BlockPos min,BlockPos max,BlockPos lever,String coordinates) {
  if(owner.isCreative()||owner.isSpectator())throw new IllegalArgumentException("survival mode required");
  var jobs=JOBS.computeIfAbsent(owner.getServer(),s->new HashMap<>());var prior=jobs.get(owner.getUuid());
  if(prior!=null&&prior.blast.phase()!=ControlledBlast.Phase.DONE&&prior.blast.phase()!=ControlledBlast.Phase.QUOTED)
   throw new IllegalArgumentException("existing blast="+prior.blast.phase()+"; finish clearance before another order");
  var points=new ArrayList<Point>();
  for(String token:coordinates.split(";")) {
   var xyz=token.trim().split("[ ,]+");if(xyz.length!=3)throw new IllegalArgumentException("use x,y,z;x,y,z (1–4 distinct points)");
   points.add(new Point(Integer.parseInt(xyz[0]),Integer.parseInt(xyz[1]),Integer.parseInt(xyz[2])));
  }
  if(points.isEmpty()||points.size()>4||new HashSet<>(points).size()!=points.size())throw new IllegalArgumentException("1–4 distinct TNT points required");
  for(var point:points)if(ControlledBlastPort.block(point).isWithinDistance(net.minecraft.util.math.Vec3d.ofCenter(lever),ControlledBlastPort.RETREAT+1))
   throw new IllegalArgumentException("lever must be over 17 blocks from every TNT point");
  var bounds=new Bounds(new Point(Math.min(min.getX(),max.getX()),Math.min(min.getY(),max.getY()),Math.min(min.getZ(),max.getZ())),
   new Point(Math.max(min.getX(),max.getX()),Math.max(min.getY(),max.getY()),Math.max(min.getZ(),max.getZ())));
  var port=new ControlledBlastPort(owner,lever);
  var blast=new ControlledBlast(authority(owner),owner.getServerWorld().getRegistryKey().getValue().toString(),bounds,points,points.size(),owner.getServer().getOverworld().getTime()+12000,port::land);
  jobs.put(owner.getUuid(),new Job(blast,port));
  return blast.echo()+"; second confirmation: /botmod engineering blast confirm "+blast.quote().code()+". Approach each support, then retreat to the prepared lever; return for physical debris after all fuses finish.";
 }
 static String confirm(ServerPlayerEntity owner,String code) {
  var job=JOBS.getOrDefault(owner.getServer(),Map.of()).get(owner.getUuid());
  if(job==null||!job.blast.confirm(authority(owner),owner.getServerWorld().getRegistryKey().getValue().toString(),code,owner.getServer().getOverworld().getTime(),job.port::land))
   throw new IllegalArgumentException("confirmation refused");
  return "Blast CONFIRMED; survival stock, inset land, reach, retreat and clearance are rechecked on every phase.";
 }
 static String status(ServerPlayerEntity owner) {
  var job=JOBS.getOrDefault(owner.getServer(),Map.of()).get(owner.getUuid());
  return job==null?"No blast order.":"Blast="+job.blast.phase()+" completed="+job.blast.completed();
 }
 static String cancel(ServerPlayerEntity owner) {
  var job=JOBS.getOrDefault(owner.getServer(),Map.of()).get(owner.getUuid());
  if(job==null)return "No blast order.";
  job.blast.revoke();return "Blast revoked. Approach surviving TNT and drops after all fuses finish for survival clearance.";
 }
}
