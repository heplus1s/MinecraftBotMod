package dev.societybots;

import dev.societybots.core.BotOccupation.Profession;
import dev.societybots.core.ChatWorkOrder;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.junit.jupiter.api.Assertions.*;

/** Inspect the compiled live adapters without constructing a world or starting a server. */
public final class InstructionRouteAssertions {
    private InstructionRouteAssertions() {}
    public static ClassNode type(String name) throws Exception {
        var node=new ClassNode();
        try(var in=InstructionRouteAssertions.class.getResourceAsStream("/dev/societybots/"+name+".class")) {
            assertNotNull(in,name); new ClassReader(in).accept(node,0);
        }
        return node;
    }
    public static List<AbstractInsnNode> code(String type,String method) throws Exception {
        return type(type).methods.stream().filter(m->m.name.equals(method) || m.name.startsWith("lambda$"+method+"$"))
                .flatMap(m->Arrays.stream(m.instructions.toArray())).toList();
    }
    public static void calls(String type,String method,String owner,String name) throws Exception {
        assertTrue(code(type,method).stream().anyMatch(i->i instanceof MethodInsnNode call
                && call.owner.equals(owner.startsWith("net/")?owner:"dev/societybots/"+owner) && call.name.equals(name)),type+"."+method+" -> "+owner+"."+name);
    }
    public static void field(String type,String method,String owner,String name) throws Exception {
        assertTrue(code(type,method).stream().anyMatch(i->i instanceof FieldInsnNode f
                && f.owner.equals(owner.startsWith("net/")?owner:"dev/societybots/"+owner) && f.name.equals(name)),name);
    }
    /** Read the live recipe registrations, including their owning profession, without bootstrapping Items. */
    public static Profession recipeProfession(String variant) throws Exception {
        Profession current=null, matched=null;
        for(var i:code("fabric/CraftProfessions","<clinit>")) {
            if(i instanceof FieldInsnNode f && f.owner.equals("dev/societybots/core/BotOccupation$Profession"))
                current=Profession.valueOf(f.name);
            if(i instanceof LdcInsnNode constant && variant.equals(constant.cst)) {
                assertNotNull(current); assertNull(matched,"recipe must have one profession"); matched=current;
            }
        }
        assertNotNull(matched,"variant must be registered in the live recipe catalog");
        calls("fabric/ProfessionActions","actionFor","fabric/ProfessionActions","recipeAction");
        calls("fabric/ProfessionActions","recipeAction","fabric/CraftProfessions","supports");
        calls("fabric/CraftProfessions","supports","fabric/CraftProfessions","matches");
        return matched;
    }
    /** Follow the actual javac enum-switch edge for this profession, rather than checking call presence alone. */
    public static void professionExecutor(Profession profession,String expected) throws Exception {
        var instructions=code("fabric/ProfessionActions","choose");
        var map=instructions.stream().filter(i->i instanceof FieldInsnNode f && f.name.startsWith("$SwitchMap$"))
                .map(i->(FieldInsnNode)i).findFirst().orElseThrow();
        var field=Class.forName(map.owner.replace('/','.')).getDeclaredField(map.name); field.setAccessible(true);
        int key=((int[])field.get(null))[profession.ordinal()];
        var dispatch=instructions.stream().filter(i->i instanceof TableSwitchInsnNode).map(i->(TableSwitchInsnNode)i).findFirst().orElseThrow();
        var label=key>=dispatch.min && key<=dispatch.max?dispatch.labels.get(key-dispatch.min):dispatch.dflt;
        MethodInsnNode target=null;
        for(var i=label.getNext();i!=null;i=i.getNext()) {
            if(i instanceof MethodInsnNode call && call.name.equals("choose")) { target=call; break; }
            assertNotEquals(Opcodes.ARETURN,i.getOpcode(),"no executor on switch edge for "+profession);
        }
        assertNotNull(target); assertEquals("dev/societybots/fabric/"+expected,target.owner,profession.toString());
        calls("fabric/ProfessionActions","handle","core/ProfessionOrderText","read");
        calls("fabric/ProfessionActions","handle","fabric/ProfessionActions","actionFor");
        calls("fabric/ProfessionActions","handle","fabric/ProfessionActions","plan");
    }
    /** Execute only the two kind comparisons at intake's military/gathering fork. */
    public static void intakeExecutor(ChatWorkOrder.Kind kind,String expected) throws Exception {
        var method=type("fabric/ChatOrderIntake").methods.stream().filter(m->m.name.equals("dispatch")).findFirst().orElseThrow();
        var stack=new ArrayDeque<Object>();
        boolean fork=false, selected=false;
        for(var i=method.instructions.getFirst();i!=null;i=i.getNext()) {
            if(i instanceof MethodInsnNode call && call.owner.endsWith("ChatWorkOrder$Draft") && call.name.equals("kind")) {
                fork=true; stack.push(kind);
            } else if(fork && i instanceof FieldInsnNode f && f.owner.endsWith("ChatWorkOrder$Kind")) {
                stack.push(ChatWorkOrder.Kind.valueOf(f.name));
            } else if(fork && i instanceof JumpInsnNode jump && (i.getOpcode()==Opcodes.IF_ACMPEQ || i.getOpcode()==Opcodes.IF_ACMPNE)) {
                boolean equal=stack.pop()==stack.pop();
                if(equal==(i.getOpcode()==Opcodes.IF_ACMPEQ)) i=jump.label;
            } else if(fork && i instanceof MethodInsnNode call) {
                assertEquals(expected.equals("MilitaryWork")?"siteKind":"location",call.name,"wrong intake branch for "+kind);
                selected=true; break;
            }
        }
        assertTrue(selected);
        calls("fabric/ChatOrderIntake","dispatch","fabric/"+expected,"start");
    }
}
