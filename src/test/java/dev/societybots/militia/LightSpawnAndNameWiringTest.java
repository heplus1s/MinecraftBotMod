package dev.societybots.militia;

import java.util.*;
import net.minecraft.server.command.*;
import net.minecraft.text.Text;
import net.minecraft.util.math.*;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.junit.jupiter.api.Assertions.*;

/** Offline permissions and bytecode contracts. Live companion-mod checkout remains Case 3. */
class LightSpawnAndNameWiringTest {
    private ClassNode type(String name) throws Exception {
        var cls=new ClassNode();
        try(var in=getClass().getResourceAsStream("/dev/societybots/"+name+".class")) {
            assertNotNull(in,name); new ClassReader(in).accept(cls,0);
        }
        return cls;
    }
    private List<AbstractInsnNode> code(String name,String method) throws Exception {
        return type(name).methods.stream().filter(m->m.name.equals(method) || m.name.startsWith("lambda$"+method+"$"))
                .flatMap(m->Arrays.stream(m.instructions.toArray())).toList();
    }
    private List<String> calls(String name,String method) throws Exception {
        var calls=new ArrayList<String>();
        for(var ins:code(name,method)) {
            if(ins instanceof MethodInsnNode call) calls.add(call.name);
            if(ins instanceof InvokeDynamicInsnNode dynamic) for(Object arg:dynamic.bsmArgs)
                if(arg instanceof Handle handle) calls.add(handle.getName());
        }
        return calls;
    }
    private void requires(String name,String method,String... calls) throws Exception {
        var actual=calls(name,method); for(String call:calls) assertTrue(actual.contains(call),name+":"+method+" -> "+call);
    }
    @Test void spawnCommandRetainedAndOnlyOpSourcesPassItsPermissionGate() {
        var root=LightAdminSpawn.command().build(); assertEquals("botmod-light",root.getName());
        assertNotNull(root.getChild("spawn").getCommand());
        assertNotNull(root.getChild("spawn").getChild("free").getChild("count").getCommand());
        assertNotNull(root.getChild("spawn").getChild("at").getChild("position").getCommand());
        for(int level:new int[]{0,1,2,3,4}) {
            var source=new ServerCommandSource(CommandOutput.DUMMY,Vec3d.ZERO,Vec2f.ZERO,null,level,
                    "console",Text.literal("console"),null,null);
            assertTrue(root.canUse(source));
            assertEquals(level>=2,root.getChild("spawn").canUse(source));
            assertTrue(root.getChild("buy").canUse(source));
        }
    }
    @Test void everyAdminRequestIsNeutralAndCannotSpecifyOwnerOrOwnedRole() throws Exception {
        for(int count:new int[]{1,10}) assertTrue(LightAdminSpawn.neutralRequest(0,count,""));
        for(int kind:new int[]{-1,1,2,3}) assertFalse(LightAdminSpawn.neutralRequest(kind,1,""));
        assertFalse(LightAdminSpawn.neutralRequest(0,1,"Admin")); assertFalse(LightAdminSpawn.neutralRequest(0,1,null));
        assertFalse(LightAdminSpawn.neutralRequest(0,0,"")); assertFalse(LightAdminSpawn.neutralRequest(0,11,""));
        requires("militia/LightAdminSpawn","request","isOnThread","authorized","neutralRequest","becomeCivilian","spawnEntity","clear","mayPlacePublicRemains");
        requires("militia/LightAdminSpawn","authorized","hasPermissionLevel","human");
        assertTrue(calls("militia/LightAdminSpawn","request").indexOf("authorized")<calls("militia/LightAdminSpawn","request").indexOf("becomeCivilian"));
        assertFalse(type("militia/LightUnitEntity").methods.stream().anyMatch(m->Set.of("assignOwner","assignOwnedRole").contains(m.name)));
        assertFalse(type("militia/LightUnitEconomy").methods.stream().anyMatch(m->m.name.equals("register")));
    }
    @Test void managerUiAndPacketEntryRetainAdminNeutralSpawnGateway() throws Exception {
        requires("client/StaffClient$ManagerScreen","initLight","submitLight");
        requires("client/StaffClient$ManagerScreen","submitLight","writeByte","writeString","sendManage");
        requires("fabric/StaffNetwork","install","human","canConfigure","consume","request");
        requires("fabric/ResidentActors","canConfigure","hasPermissionLevel");
        requires("militia/LightUnitPopulation","install","command","register");
        assertFalse(type("militia/LightUnitPopulation").methods.stream().anyMatch(m->Set.of("tick","spawnNear").contains(m.name)));
        for(var method:type("militia/LightUnitPopulation").methods) for(var ins:method.instructions)
            if(ins instanceof MethodInsnNode call) assertFalse(call.name.equals("becomeCivilian") || call.name.equals("spawnEntity"));
    }
    @Test void personalUiHasNoSpawnAndOldPacketActionsAreClosedForEveryone() throws Exception {
        for(int action:new int[]{-1,0,1,16,255}) assertFalse(WorkerNetwork.personalActionAllowed(action));
        for(int action=2;action<=15;action++) assertTrue(WorkerNetwork.personalActionAllowed(action));
        requires("militia/WorkerNetwork","install","personalActionAllowed");
        for(var method:type("militia/WorkerNetwork").methods) for(var ins:method.instructions)
            if(ins instanceof MethodInsnNode call) assertFalse(call.owner.endsWith("/LightAdminSpawn"));
        for(var method:type("client/WorkerClient$WorkersScreen").methods) for(var ins:method.instructions) {
            if(ins instanceof LdcInsnNode c && c.cst instanceof String text) assertFalse(text.contains("生成"),text);
        }
    }
    @Test void bothBuyerTypesKeepRealBankReceiptBridgeAndLedgerCommit() throws Exception {
        requires("militia/LightUnitEconomy","commit","authorizeLight","stage","replace","settle");
        requires("militia/LightUnitEconomy","beginBotPurchase","mayRecruit","stage","replace","settle");
        requires("militia/LightUnitEconomy","settle","call","paidDelivery","replace","refreshLoaded");
        var fields=code("militia/LightUnitEconomy","settle").stream().filter(i->i instanceof FieldInsnNode).map(i->(FieldInsnNode)i).toList();
        for(String api:List.of("SaleApi","PersonalApi")) for(String method:List.of("POST","RECEIPT"))
            assertTrue(fields.stream().anyMatch(f->f.owner.endsWith("$"+api) && f.name.equals(method)),api+":"+method);
        assertFalse(calls("militia/LightUnitEconomy","settle").contains("hasPermissionLevel"));
        // Authority code 4 is the old no-price captive path; all permitted neutral/captive purchases now use code 3.
        assertFalse(code("militia/LightUnitEconomy","saleAuthority").stream().anyMatch(i->i.getOpcode()==Opcodes.ICONST_4));
        for(String api:List.of("SaleApi","PersonalApi"))
            requires("militia/LightUnitEconomy$"+api,"find","isModLoaded","forName","getMethod");
    }
    @Test void namedChatRoutesThroughOwnerAuthorizationSelectionAndOneExistingModelRequest() throws Exception {
        requires("militia/LightTaskChat","handle","addressedBody","personalName","taskAuthorized","selectForChat","requestLightTask","assignOwnerTask");
        assertEquals(1,calls("militia/LightTaskChat","handle").stream().filter(c->c.equals("requestLightTask")).count());
        requires("militia/WorkerNetwork","selectForChat","human","squaredDistanceTo","taskAuthorized","put");
    }
    @Test void entityNamesListsPersonalPanelChatAndRelicsUseSameIdentity() throws Exception {
        requires("militia/LightUnitEntity","refreshContract","updateDisplayName");
        requires("militia/LightUnitEntity","updateDisplayName","display","personalName","setCustomName","setCustomNameVisible");
        requires("militia/LightEmployeeControl","listed","display");
        requires("militia/LightEmployeeControl","managedListed","display");
        requires("militia/WorkerNetwork","send","displayName","canSend");
        requires("militia/LightUnitEntity","leaveRemains","relic","personalName","setCustomName");
    }
    @Test void entityNbtAndGlobalNamesPersistWithNoRequiredClientProtocolOrChunkLoad() throws Exception {
        requires("militia/LightUnitEntity","writeCustomDataToNbt","personalName","putString");
        requires("militia/LightUnitEntity","readCustomDataFromNbt","remember","updateDisplayName");
        requires("militia/LightUnitNames","get","getOverworld","getPersistentStateManager","getOrCreate");
        requires("militia/LightUnitNames","remember","markDirty","legacy");
        requires("militia/LightUnitEconomy","registerCivilian","create","permits","add");
        for(String name:List.of("militia/LightUnitNames","militia/LightAdminSpawn")) for(var method:type(name).methods)
            for(var ins:method.instructions) if(ins instanceof MethodInsnNode call)
                assertFalse(Set.of("getChunk","setChunkForced","addTicket").contains(call.name),call.name);
    }
}
