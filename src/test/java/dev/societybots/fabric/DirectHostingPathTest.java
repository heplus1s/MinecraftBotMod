package dev.societybots.fabric;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import java.util.*;
class DirectHostingPathTest {
 @Test void directSelectionCompilesAndAddsWithoutRequestingModel() throws Exception {
  var cls=new ClassNode(); try(var input=getClass().getResourceAsStream("/dev/societybots/fabric/BlueprintProjects.class")) { new ClassReader(input).accept(cls,0); }
  var direct=cls.methods.stream().filter(m->m.name.equals("direct")).findFirst().orElseThrow();
  Set<String> calls=new HashSet<>(); for(var instruction:direct.instructions) if(instruction instanceof MethodInsnNode call) {
   calls.add(call.owner+"."+call.name);
   assertFalse(call.name.equals("requestBlueprint"));
   assertFalse(call.name.equals("requestAction"));
  }
  assertTrue(calls.contains("dev/societybots/fabric/BlueprintProjects.compile"));
  assertTrue(calls.contains("dev/societybots/fabric/BlueprintProjects.add"));
  assertTrue(calls.contains("dev/societybots/fabric/BlueprintProjects.hostedTick"));
  assertFalse(calls.contains("dev/societybots/fabric/ConstructionWork.foremanContract"));
  var act=cls.methods.stream().filter(m->m.name.equals("act")).findFirst().orElseThrow();
  assertTrue(Arrays.stream(act.instructions.toArray()).anyMatch(i->i instanceof MethodInsnNode c&&c.owner.equals("dev/societybots/fabric/ContractCompanions")&&c.name.equals("allows")));
 }
 @Test void hostingCreationResumeAndCancellationUseOrderInsteadOfHire() throws Exception {
  var cls=new ClassNode(); try(var input=getClass().getResourceAsStream("/dev/societybots/fabric/BlueprintProjects.class")) { new ClassReader(input).accept(cls,0); }
  for(String name:List.of("hostingContract","direct","liveHostedContract","hostedTick")) {
   var method=cls.methods.stream().filter(m->m.name.equals(name)).findFirst().orElseThrow();
   assertFalse(Arrays.stream(method.instructions.toArray()).anyMatch(i->i instanceof MethodInsnNode c&&c.name.equals("foremanContract")),name);
  }
  var tick=cls.methods.stream().filter(m->m.name.equals("hostedTick")).findFirst().orElseThrow();
  for(String name:List.of("freeze","frozen","revoke","finish"))
   assertTrue(Arrays.stream(tick.instructions.toArray()).anyMatch(i->i instanceof MethodInsnNode c&&c.owner.equals("dev/societybots/fabric/ContractCompanions")&&c.name.equals(name)),name);
  assertTrue(Arrays.stream(tick.instructions.toArray()).anyMatch(i->i instanceof MethodInsnNode c&&c.owner.equals("dev/societybots/fabric/HostedPermits")&&c.name.equals("tick")));
  assertTrue(cls.methods.stream().filter(m->m.name.startsWith("lambda$hostedTick$"))
   .flatMap(m->Arrays.stream(m.instructions.toArray())).anyMatch(i->i instanceof MethodInsnNode c&&c.name.equals("grant")));
  var scope=cls.methods.stream().filter(m->m.name.equals("scope")).findFirst().orElseThrow();
  assertTrue(Arrays.stream(scope.instructions.toArray()).anyMatch(i->i instanceof MethodInsnNode c&&c.name.equals("liveHostedContract")));
  var create=cls.methods.stream().filter(m->m.name.equals("hostingContract")).findFirst().orElseThrow();
  for(String name:List.of("isRegisteredOrdinary","independent","mayLead","explicitBusy"))
   assertTrue(Arrays.stream(create.instructions.toArray()).anyMatch(i->i instanceof MethodInsnNode c&&c.name.equals(name)),name);
  var commands=new ClassNode();try(var input=getClass().getResourceAsStream("/dev/societybots/fabric/PackageSixCommands.class")) { new ClassReader(input).accept(commands,0); }
  var commandCalls=commands.methods.stream().flatMap(m->Arrays.stream(m.instructions.toArray())).filter(i->i instanceof MethodInsnNode).map(i->(MethodInsnNode)i).toList();
  assertFalse(commandCalls.stream().anyMatch(c->c.name.equals("foremanContract")));
  assertTrue(commandCalls.stream().anyMatch(c->c.name.equals("hostingContract")));
 }
}
