package dev.societybots.fabric;
import java.nio.file.*;import java.util.*;import org.junit.jupiter.api.Test;import org.objectweb.asm.*;import org.objectweb.asm.tree.*;import static org.junit.jupiter.api.Assertions.*;
/** Acceptance gates, intentionally enabled. Policy-only implementations cannot satisfy live acceptance. */
class Stage3AcceptanceTest {
 @Test void controlledTntHasPhysicalSurvivalPortAfterSecondConfirmation()throws Exception{
  var implementations=new ArrayList<String>();try(var paths=Files.walk(Path.of("build/classes/java/main/dev/societybots"))){for(var file:paths.filter(p->p.toString().endsWith(".class")).toList()){var node=new ClassNode();new ClassReader(Files.readAllBytes(file)).accept(node,ClassReader.SKIP_CODE);if(node.interfaces.contains("dev/societybots/core/ControlledBlast$Port"))implementations.add(node.name);}}
  assertFalse(implementations.isEmpty(),"3.3 gap: no physical survival-legal placement/remote ignition/retreat/clearance Port. TNT command remains closed; four policy locks alone are insufficient.");
 }
 @Test void lordProductionScheduleDispatchesMinersLumberAndFarmWorkers()throws Exception{
  var calls=Stage3WiringTest.calls("fabric/LordBusiness","install");assertTrue(calls.stream().anyMatch(c->c.owner.equals("dev/societybots/core/LordEconomy")&&c.name.equals("schedule")),"3.4 gap: production rotation policy exists, but lord-owned workforce dispatch and surplus collection are not connected.");
 }
 @Test void acceptedFealtyCreatesAndLeaveRevokesAnActualBankMandate()throws Exception{
  var methods=Stage3WiringTest.type("fabric/LordBusiness").methods;var calls=methods.stream().flatMap(m->Arrays.stream(m.instructions.toArray())).filter(i->i instanceof MethodInsnNode).map(i->(MethodInsnNode)i).toList();
  assertTrue(calls.stream().anyMatch(c->c.name.equals("activate"))&&calls.stream().anyMatch(c->c.name.equals("leave")),"3.4 gap: current BankMod has no periodic net-inflow tribute API. Persisted BotMod fealty intents are not Bank mandates; authenticated() is unchanged.");
 }
}
