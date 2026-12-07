package dev.societybots.fabric;

import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;

import static org.junit.jupiter.api.Assertions.*;

/** Check the actual 1.20.1 bytecode contracts used by the hooks; does not launch a server. */
class IndependentHarvestPickupHookTest {
    private static final String ITEM = "net/minecraft/entity/ItemEntity";
    private static final String STACK = "net/minecraft/item/ItemStack";
    private static final String HOOK = "dev/societybots/mixin/IndependentHarvestPickup";

    @Test void pickupHookMatchesThePostInsertionPreRestoreCallAndRetainsVanillaSend() throws IOException {
        var vanilla = method(clazz(ITEM), "onPlayerCollision");
        var calls = calls(vanilla);
        int insert = index(calls, "insertStack");
        int send = index(calls, "sendPickup");
        int restore = index(calls, "setCount");
        assertTrue(insert < send && send < restore);
        assertEquals(1, calls.stream().filter(c -> c.name.equals("sendPickup")).count());

        var hook = clazz(HOOK);
        var redirect = attributes(annotation(method(hook, "societybots$pickupNamed"), "/Redirect;"));
        assertEquals(List.of("onPlayerCollision"), redirect.get("method"));
        var at = attributes((AnnotationNode) redirect.get("at"));
        var target = calls.get(send);
        assertEquals("INVOKE", at.get("value"));
        assertEquals("L" + target.owner + ";" + target.name + target.desc, at.get("target"));

        var callback = method(hook, "societybots$pickup");
        var observed = calls(callback);
        assertTrue(index(observed, "getCount") < index(observed, "sendPickup"));
        assertTrue(index(observed, "sendPickup") < index(observed, "pickedUp"));
        assertEquals(1, observed.stream().filter(c -> c.name.equals("sendPickup")).count());
        assertTrue(Arrays.stream(callback.instructions.toArray()).anyMatch(i -> i instanceof TypeInsnNode t
                && t.desc.equals("net/minecraft/server/network/ServerPlayerEntity")));
        var group = attributes(annotation(method(hook, "societybots$pickupNamed"), "/Group;"));
        assertEquals(1, group.get("min"));
        assertEquals(1, group.get("max"));
        assertEquals(group, attributes(annotation(method(hook, "societybots$pickupIntermediary"), "/Group;")));
    }

    @Test void mergeHookMatchesVanillasCopiedTargetAndDecrementedSource() throws IOException {
        var hook = clazz(HOOK);
        var inject = attributes(annotation(method(hook, "societybots$merged"), "/Inject;"));
        String signature = ((List<?>) inject.get("method")).get(0).toString();
        var merge = clazz(ITEM).methods.stream().filter(m -> (m.name + m.desc).equals(signature)).findFirst().orElseThrow();
        assertTrue(calls(merge).stream().anyMatch(c -> c.owner.equals(ITEM) && c.name.equals("merge")));
        var stackMerge = clazz(ITEM).methods.stream().filter(m -> m.name.equals("merge")
                && m.desc.equals("(L" + STACK + ";L" + STACK + ";I)L" + STACK + ";")).findFirst().orElseThrow();
        var calls = calls(stackMerge);
        assertTrue(index(calls, "copyWithCount") < index(calls, "decrement"));
        assertFalse(calls.stream().anyMatch(c -> c.name.equals("setCount") || c.name.equals("increment")));
        var at = (AnnotationNode) ((List<?>) inject.get("at")).get(0);
        assertEquals("RETURN", attributes(at).get("value"));
        assertTrue(calls(method(hook, "societybots$merged")).stream().anyMatch(c -> c.name.equals("mergedDrops")));
    }

    @Test void registeredHookIsTheOnlyCreditPathAndPlanningKeepsTheSessionLedger() throws IOException {
        try (var input = getClass().getResourceAsStream("/societybots.mixins.json")) {
            assertNotNull(input);
            assertTrue(new String(input.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).contains("\"IndependentHarvestPickup\""));
        }
        var autonomy = clazz("dev/societybots/fabric/IndependentAutonomy");
        assertTrue(calls(method(autonomy, "pickedUp")).stream().anyMatch(c -> c.owner.endsWith("/HarvestPickupLedger") && c.name.equals("pickup")));
        assertFalse(calls(method(autonomy, "collect")).stream().anyMatch(c -> List.of("harvestCredit", "merge", "count").contains(c.name)));
        assertFalse(calls(method(autonomy, "plan")).stream().anyMatch(c -> c.owner.endsWith("/HarvestPickupLedger")));
    }

    private static ClassNode clazz(String name) throws IOException {
        try (var input = IndependentHarvestPickupHookTest.class.getResourceAsStream("/" + name + ".class")) {
            assertNotNull(input, name);
            var node = new ClassNode();
            new ClassReader(input).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            return node;
        }
    }

    private static MethodNode method(ClassNode node, String name) {
        return node.methods.stream().filter(m -> m.name.equals(name)).findFirst().orElseThrow();
    }

    private static List<MethodInsnNode> calls(MethodNode method) {
        return Arrays.stream(method.instructions.toArray()).filter(i -> i instanceof MethodInsnNode)
                .map(i -> (MethodInsnNode) i).toList();
    }

    private static int index(List<MethodInsnNode> calls, String name) {
        for (int i = 0; i < calls.size(); i++) if (calls.get(i).name.equals(name)) return i;
        throw new AssertionError("Missing call: " + name);
    }

    private static AnnotationNode annotation(MethodNode method, String suffix) {
        return java.util.stream.Stream.of(method.visibleAnnotations, method.invisibleAnnotations)
                .filter(java.util.Objects::nonNull).flatMap(List::stream)
                .filter(a -> a.desc.endsWith(suffix)).findFirst().orElseThrow();
    }

    private static Map<String, Object> attributes(AnnotationNode node) {
        var attrs = new HashMap<String, Object>();
        for (int i = 0; i < node.values.size(); i += 2) attrs.put((String) node.values.get(i), node.values.get(i + 1));
        return attrs;
    }
}
