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
  var act=cls.methods.stream().filter(m->m.name.equals("act")).findFirst().orElseThrow();
  assertTrue(Arrays.stream(act.instructions.toArray()).anyMatch(i->i instanceof MethodInsnNode c&&c.owner.equals("dev/societybots/fabric/ContractCompanions")&&c.name.equals("allows")));
 }
}
