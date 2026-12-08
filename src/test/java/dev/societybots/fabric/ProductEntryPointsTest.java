package dev.societybots.fabric;

import java.util.*;
import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.server.command.ServerCommandSource;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.*;
import static org.junit.jupiter.api.Assertions.*;

/** Offline checks for vanilla command registration and the handoff into live work. */
class ProductEntryPointsTest {
    ClassNode code(String type) throws Exception {
        var cls=new ClassNode();
        try(var input=getClass().getResourceAsStream("/dev/societybots/fabric/"+type+".class")) { new ClassReader(input).accept(cls,0); }
        return cls;
    }
    List<MethodInsnNode> calls(ClassNode cls,String method) {
        return cls.methods.stream().filter(m->m.name.equals(method)).flatMap(m->Arrays.stream(m.instructions.toArray()))
            .filter(i->i instanceof MethodInsnNode).map(i->(MethodInsnNode)i).toList();
    }
    @Test void vanillaPlayersCanReachManagedAndOldHomeCommands() {
        var dispatcher=new CommandDispatcher<ServerCommandSource>(); PackageSixCommands.register(dispatcher);
        var botmod=dispatcher.getRoot().getChild("botmod"); assertNotNull(botmod); assertTrue(botmod.canUse(null));
        var managed=botmod.getChild("managed"); assertNotNull(managed); assertTrue(managed.canUse(null));
        for(var name:List.of("on","off","leader","status")) assertNotNull(managed.getChild(name),name);
        assertNotNull(managed.getChild("on").getChild("unit").getChild("site").getCommand());
        assertNotNull(managed.getChild("off").getChild("unit").getCommand());
        var oldhome=botmod.getChild("oldhome");
        for(var name:List.of("status","offer","accept","primary","evaluate")) assertNotNull(oldhome.getChild(name),name);
        assertNotNull(oldhome.getChild("evaluate").getCommand());
        assertNotNull(oldhome.getChild("evaluate").getChild("template").getChild("origin").getCommand());
    }
    @Test void commandAndUiUseSameAuthorizingConfigurationAndSavePath() throws Exception {
        assertTrue(calls(code("PackageSixCommands"),"managed").stream().anyMatch(c->c.owner.endsWith("/ManagedEmployees") && c.name.equals("configure")));
        assertTrue(calls(code("EmployeeNetwork"),"apply").stream().anyMatch(c->c.owner.endsWith("/ManagedEmployees") && c.name.equals("configure")));
        assertTrue(calls(code("ManagedEmployees"),"configure").stream().anyMatch(c->c.name.equals("save")));
        assertTrue(calls(code("ManagedEmployees"),"configureLight").stream().anyMatch(c->c.name.equals("save")));
        assertTrue(calls(code("ManagedEmployees"),"configure").stream().anyMatch(c->c.name.equals("managedUnit")));
    }
    @Test void namedBotFeetDispatchesIntoIronToolsAndStairs() throws Exception {
        var intake=code("ChatOrderIntake");
        var feet=calls(intake,"botFeet");
        assertEquals(1,feet.stream().filter(c->c.name.equals("getBlockPos")).count());
        var method=intake.methods.stream().filter(m->m.name.equals("botFeet")).findFirst().orElseThrow();
        assertEquals("(Lnet/minecraft/server/network/ServerPlayerEntity;)Lnet/minecraft/util/math/BlockPos;",method.desc);
        assertTrue(calls(intake,"dispatch").stream().anyMatch(c->c.name.equals("botFeet")));
        assertTrue(calls(intake,"defaultStart").stream().anyMatch(c->c.name.equals("botFeet")));
        assertTrue(calls(intake,"describe").stream().anyMatch(c->c.name.equals("dispatch")));
        assertTrue(calls(intake,"dispatch").stream().anyMatch(c->c.owner.endsWith("/WorkAssignments") && c.name.equals("start")));
        var work=code("WorkAssignments");
        for(var name:List.of("confirmed","canCraftPickaxe")) assertTrue(calls(work,"start").stream().anyMatch(c->c.name.equals(name)),name);
        assertTrue(calls(work,"menu").stream().anyMatch(c->c.name.equals("stairMenu")));
        for(var name:List.of("canCraftPickaxe","equip","safeCut")) assertTrue(calls(work,"stairMenu").stream().anyMatch(c->c.name.equals(name)),name);
        assertTrue(calls(work,"act").stream().anyMatch(c->c.name.equals("craftPickaxe")));
    }
    @Test void autonomyWhyIsRegisteredAndOnlyAdminsCanUseIt() {
        var dispatcher = new CommandDispatcher<ServerCommandSource>(); PackageSixCommands.register(dispatcher);
        var why = dispatcher.getRoot().getChild("botmod").getChild("autonomy-why");
        assertNotNull(why);
        assertNotNull(why.getChild("bot").getCommand());
        for (int level : new int[]{0, 1, 2, 4}) {
            var source = new ServerCommandSource(net.minecraft.server.command.CommandOutput.DUMMY,
                net.minecraft.util.math.Vec3d.ZERO, net.minecraft.util.math.Vec2f.ZERO, null,
                level, "console", net.minecraft.text.Text.literal("console"), null, null);
            assertEquals(level >= 2, why.canUse(source));
        }
    }
    @Test void autonomyWhyReadsExistingSnapshotsWithoutDispatchingActions() throws Exception {
        var read = calls(code("PackageSixCommands"), "autonomyWhy");
        assertTrue(read.stream().anyMatch(c -> c.owner.endsWith("/IndependentAutonomy") && c.name.equals("diagnostic")));
        assertTrue(read.stream().anyMatch(c -> c.owner.endsWith("/HiredStandby") && c.name.equals("diagnostic")));
        assertTrue(read.stream().anyMatch(c -> c.owner.endsWith("/WorkObservation") && c.name.equals("movementInfo")));
        for (String type : List.of("IndependentAutonomy", "HiredStandby", "WorkObservation")) {
            var methods = calls(code(type), type.equals("WorkObservation") ? "movementInfo" : "diagnostic");
            assertFalse(methods.stream().anyMatch(c -> List.of("computeIfAbsent", "put", "stop", "tick", "plan", "setBlockState", "save").contains(c.name)), type);
        }
    }
}
