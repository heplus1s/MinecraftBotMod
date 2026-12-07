package dev.societybots.fabric;
import java.math.*;
import java.util.*;
import java.lang.reflect.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
/** Only approved escrow and construction APIs. Missing companions fail closed. */
final class ContractCompanions {
 static Class<?> bank() throws ClassNotFoundException { return Class.forName("dev.jdguo.bank.api.ContractEscrow"); }
 static Class<?> land() throws ClassNotFoundException { return Class.forName("dev.jdguo.land.api.LandApi"); }
 static String escrow(String id) {
  try { var status=bank().getMethod("status",String.class).invoke(null,id); return String.valueOf(status.getClass().getMethod("state").invoke(status)); }
  catch(ReflectiveOperationException|LinkageError e) { return "UNKNOWN"; }
 }
 static boolean frozen(String id,UUID payer,UUID payee,String currency,BigInteger amount) {
  try {
   var status=bank().getMethod("status",String.class).invoke(null,id); var type=status.getClass();
   return "FROZEN".equals(String.valueOf(type.getMethod("state").invoke(status)))
    && payer.equals(type.getMethod("payer").invoke(status)) && payee.equals(type.getMethod("payee").invoke(status))
    && currency.equals(type.getMethod("currency").invoke(status)) && amount.equals(type.getMethod("locked").invoke(status));
  } catch(ReflectiveOperationException|LinkageError e) { return false; }
 }
 static void freeze(UUID payer,UUID payee,String currency,BigInteger amount,String id) {
  try { bank().getMethod("freeze",UUID.class,UUID.class,String.class,BigInteger.class,String.class,String.class).invoke(null,payer,payee,currency,amount,id,id+":freeze"); }
  catch(ReflectiveOperationException|LinkageError e) { log(id,"FREEZE_UNAVAILABLE_OR_UNCERTAIN"); }
 }
 static void finish(String id,boolean complete,BigDecimal ratio) {
  try { if(complete) bank().getMethod("release",String.class,String.class).invoke(null,id,id+":release");
   else bank().getMethod("settle",String.class,String.class,BigDecimal.class).invoke(null,id,id+":settle",ratio);
  } catch(ReflectiveOperationException|LinkageError e) { log(id,"SETTLEMENT_UNAVAILABLE_OR_UNCERTAIN"); }
 }
 static boolean grant(ServerWorld world,String id,UUID owner,UUID worker,BlockPos min,BlockPos max) {
  return grant(world.getServer(),world.getRegistryKey().getValue().toString(),world.getTime()+24000,id,owner,worker,min,max);
 }
 static boolean grant(MinecraftServer server,String dimension,long expiresAtTick,String id,UUID owner,UUID worker,BlockPos min,BlockPos max) {
  try { return Boolean.TRUE.equals(land().getMethod("grantConstructionPermit",MinecraftServer.class,String.class,UUID.class,UUID.class,String.class,BlockPos.class,BlockPos.class,long.class,String.class)
   .invoke(null,server,id,owner,worker,dimension,min,max,expiresAtTick,id)); }
  catch(ReflectiveOperationException|LinkageError e) { return false; }
 }
 static boolean revoke(MinecraftServer server,String id,String reason) {
  try { return Boolean.TRUE.equals(land().getMethod("revokeConstructionPermit",MinecraftServer.class,String.class,String.class).invoke(null,server,id,reason)); }
  catch(ReflectiveOperationException|LinkageError e) { return false; }
 }
 static boolean allows(ServerWorld world,UUID worker,BlockPos pos) {
  try { return Boolean.TRUE.equals(land().getMethod("allowsConstructionPlacement",ServerWorld.class,UUID.class,BlockPos.class).invoke(null,world,worker,pos)); }
  catch(ReflectiveOperationException|LinkageError e) { return false; }
 }
 static void tick(MinecraftServer server) {
  try { land().getMethod("tickConstructionPermits",MinecraftServer.class).invoke(null,server); }
  catch(ReflectiveOperationException|LinkageError e) { /* optional companion absent: hosted work stays blocked */ }
 }
 static void installPeace() {
  try {
   Method register=Arrays.stream(land().getMethods()).filter(m->m.getName().equals("registerPeaceAuthority")&&m.getParameterCount()==1).findFirst().orElseThrow();
   Class<?> type=register.getParameterTypes()[0];
   Object authority=Proxy.newProxyInstance(type.getClassLoader(),new Class<?>[]{type},(proxy,method,args)-> {
    if(method.getDeclaringClass()==Object.class) return switch(method.getName()) {case "equals" -> proxy==args[0];case "hashCode" -> System.identityHashCode(proxy);default -> "BotMod peace evidence";};
    String result="UNKNOWN";
    if(method.getName().equals("state")&&args!=null) {
     MinecraftServer server=null; String dimension=null; List<Integer> chunks=new ArrayList<>(); List<UUID> parties=new ArrayList<>();
     for(Object arg:args) { if(arg instanceof MinecraftServer s) server=s; else if(arg instanceof String s) dimension=s; else if(arg instanceof Integer i) chunks.add(i); else if(arg instanceof UUID id) parties.add(id); }
     if(server!=null&&dimension!=null&&chunks.size()==2) {
      UUID owner=WarLandBridge.recordedOwner(server,dimension,chunks.get(0),chunks.get(1));
      if(owner!=null) { parties.add(owner); result=LiveWars.peacefulTransferState(server,dimension,chunks.get(0),chunks.get(1),parties); }
     }
    }
    @SuppressWarnings({"rawtypes","unchecked"}) Object value=Enum.valueOf((Class)method.getReturnType(),result); return value;
   });
   if(!Boolean.TRUE.equals(register.invoke(null,authority))) log("peace","AUTHORITY_REFUSED");
  } catch(ReflectiveOperationException|RuntimeException|LinkageError e) { log("peace","AUTHORITY_UNAVAILABLE"); }
 }
 static void install() {
  installPeace();
  try {
   Method register=Arrays.stream(land().getMethods()).filter(m->m.getName().equals("registerConstructionContractAuthority")&&m.getParameterCount()==1).findFirst().orElseThrow();
   Class<?> type=register.getParameterTypes()[0];
   Object authority=Proxy.newProxyInstance(type.getClassLoader(),new Class<?>[]{type},(proxy,method,args)-> {
    if(method.getDeclaringClass()==Object.class) return switch(method.getName()) { case "equals" -> proxy==args[0]; case "hashCode" -> System.identityHashCode(proxy); default -> "BotMod hosted contracts"; };
    if(!method.getName().equals("active")||args==null||args.length!=2||!(args[0] instanceof MinecraftServer server)) return false;
    try { String id=String.valueOf(args[1].getClass().getMethod("contractId").invoke(args[1])); return BlueprintProjects.activePermit(server,id); }
    catch(ReflectiveOperationException|RuntimeException e) { return false; }
   });
   if(!Boolean.TRUE.equals(register.invoke(null,authority))) log("registration","AUTHORITY_REFUSED");
  } catch(ReflectiveOperationException|RuntimeException|LinkageError e) { log("registration","AUTHORITY_UNAVAILABLE"); }
 }
 static void log(String id,String state) { org.slf4j.LoggerFactory.getLogger("SocietyBots").info("SB_HOSTED_PROJECT contract={} status={}",id,state); }
}
