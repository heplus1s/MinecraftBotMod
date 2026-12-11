package dev.societybots.fabric;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;
import static org.junit.jupiter.api.Assertions.*;

/** Offline boundaries for the physical adapters. These checks complement the core state-machine tests. */
class Stage3ClosureTest {
 @Test void blastCommandRequiresQuoteConfirmAndInstallsItsTickDriver() throws Exception {
  Stage3WiringTest.requires("fabric/EngineeringCommands","command","quote","confirm","cancel","status");
  Stage3WiringTest.requires("fabric/ControlledBlasts","quote","echo","<init>");
  Stage3WiringTest.requires("fabric/ControlledBlasts","confirm","confirm");
  Stage3WiringTest.requires("fabric/ControlledBlasts","install","tick","getTickTime","abandonedClearance");
 }
 @Test void tntPlacementAndIgnitionUsePlayerInteractionsAndNeverForceAnExplosion() throws Exception {
  Stage3WiringTest.requires("fabric/ControlledBlastPort","place","inset","isReceivingRedstonePower","visible","interactBlock");
  var calls=Stage3WiringTest.calls("fabric/ControlledBlastPort","detonate");
  assertTrue(index(calls,"retreated")<index(calls,"interactBlock"));
  for(var method:Stage3WiringTest.type("fabric/ControlledBlastPort").methods)for(var ins:method.instructions) {
   if(ins instanceof MethodInsnNode call)assertFalse(Set.of("createExplosion","spawnEntity","primeTnt","setBlockState","discard","teleport").contains(call.name),call.name);
   if(ins instanceof TypeInsnNode type&&type.getOpcode()==Opcodes.NEW)assertNotEquals("net/minecraft/entity/TntEntity",type.desc);
  }
  Stage3WiringTest.requires("fabric/ControlledBlastPort","clear","isChunkLoaded","getEntitiesByClass","tryBreakBlock","onPlayerCollision");
 }
 @Test void productionKeepsOwnerToolsLootThrottleAndPhysicalSaleBoundaries() throws Exception {
  Stage3WiringTest.requires("fabric/LordProduction","dispatch","mayLead","productionAvailable","containerAvailable");
  Stage3WiringTest.requires("fabric/LordProduction","lightTick","ownedBy","engineeringReady","engineeringApproach","getDroppedStacks","throttle","breakBlock","damage","sowWheat","put","pickup");
  Stage3WiringTest.requires("fabric/LordBusiness","pickup","surplus","committedMaterial","take","insertStack","put");
  Stage3WiringTest.requires("fabric/LordBusiness","sellSurplus","nearby","saleQuantity","sell","sold");
 }
 @Test void tributeAuthorizesOnlyTheHumanVassalAndRevokesThroughExistingBankApi() throws Exception {
  Stage3WiringTest.requires("fabric/LordBusiness","syncFealty","activate","leave");
  Stage3WiringTest.requires("fabric/LiveDiplomacy","action","transact","fealtyChanged");
  Stage3WiringTest.requires("fabric/TributeMandate","create","human","vassal","getUuid","authorize");
  Stage3WiringTest.requires("fabric/TributeMandate","revoke","human","revokeDismissedContract");
  for(var method:Stage3WiringTest.type("fabric/TributeMandate").methods)for(var ins:method.instructions)
   if(ins instanceof MethodInsnNode call)assertFalse(Set.of("authenticated","transfer","setBalance","creditUnbacked").contains(call.name),call.name);
  Stage3WiringTest.requires("fabric/TributeMandate","activate","centralBalance","capture");
  Stage3WiringTest.requires("fabric/TributeMandate","netInflow","centralBalance","capture","netInflow");
  Stage3WiringTest.requires("core/TributeSnapshots","netInflow","subtract","max");
  assertTrue(strings("fabric/TributeMandate","centralBalance").contains("centralBalance"));
  assertTrue(strings("fabric/TributeMandate","pay").contains("postPayment"));
  assertTrue(strings("fabric/TributeMandate","receipt").contains("paymentReceipt"));
  Stage3WiringTest.requires("fabric/TributeMandate","payment","from","to","mandate","operation","amount","invoke","mapReceipt");
  Stage3WiringTest.requires("fabric/LordBusiness","install","settleTributes");
  Stage3WiringTest.requires("fabric/LordBusiness","settleTributes","due","settle","markDirty");
  Stage3WiringTest.requires("fabric/LordBusiness","syncFealty","expires");
 }
 private static List<String> strings(String type,String method)throws Exception{
  return Stage3WiringTest.type(type).methods.stream().filter(m->m.name.equals(method))
   .flatMap(m->Arrays.stream(m.instructions.toArray())).filter(i->i instanceof LdcInsnNode)
   .map(i->((LdcInsnNode)i).cst).filter(String.class::isInstance).map(String.class::cast).toList();
 }
 @Test void lightSafetyRetainsCorridorOwnerDropsPauseAndAuthorizedBlueprintOrdering() throws Exception {
  Stage3WiringTest.requires("militia/LightUnitEntity","blueprintAvailable","belongs","assigned");
  Stage3WiringTest.requires("militia/LightUnitEntity","blueprintCorridor","loadedCorridor","segmentGoal","movementPermitted");
  Stage3WiringTest.requires("militia/LightUnitEntity","safeNavigationPath","movementPermitted","stepClear");
  var calls=Stage3WiringTest.calls("militia/LightUnitEntity","blueprintStep");
  assertTrue(index(calls,"blueprintCorridor")<index(calls,"scaffoldStep"));
  assertTrue(index(calls,"order")<index(calls,"act"));
  assertTrue(calls.stream().anyMatch(c->c.name.equals("pause")));
  Stage3WiringTest.requires("militia/LightUnitEntity","blueprintStep","setEquipmentDropChance","routeBlocked");
  Stage3WiringTest.requires("fabric/BlueprintProjects","scaffoldTick","ownedBy","scope","permit");
  Stage3WiringTest.requires("fabric/BlueprintProjects$1","pillar","invalidatedBinding","test","loaded","throttle","decrement");
  Stage3WiringTest.requires("fabric/BlueprintProjects$1","tearLast","invalidatedBinding","test","loaded","throttle");
 }
 private static int index(List<MethodInsnNode> calls,String name) {
  for(int i=0;i<calls.size();i++)if(calls.get(i).name.equals(name))return i;
  fail("missing "+name);return -1;
 }
}
