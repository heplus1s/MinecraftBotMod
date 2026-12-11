package dev.societybots.fabric;

import dev.societybots.InstructionRouteAssertions;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

import static org.junit.jupiter.api.Assertions.*;

/** Offline execution of blueprintStep's compiled dispatch; world queries use geometry fixtures. */
class BlueprintYieldStandTest {
    private static final String PROJECTS = "dev/societybots/fabric/BlueprintProjects";
    private static final Stack EMPTY = new Stack("", 0);
    private static final BlockPos MUD = new BlockPos(1472, 90, 1471);
    private static final BlockPos DIRT_TARGET = new BlockPos(1476, 90, 1471);
    private static final BlockPos STAND_ASIDE = new BlockPos(1472, 90, 1469);
    private static final UUID PROJECT = UUID.randomUUID();

    private record Stack(String item, int count) {}
    private record Route(boolean order, int yieldQueries) {}

    @Test void dirtCargoCrossingIncompleteNonTargetMudReachesOrder() throws Exception {
        assertNotEquals(MUD, DIRT_TARGET);
        for (Box bounds : List.of(
            new Box(1472.2, 90, 1471.2, 1472.8, 91.8, 1471.8),
            new Box(1471.45, 90, 1471.2, 1472.05, 91.8, 1471.8))) {
            assertTrue(bounds.intersects(new Box(MUD)));
            assertFalse(bounds.intersects(new Box(DIRT_TARGET)));
            assertEquals(new Route(true, 0), route(PROJECT, new Stack("dirt", 16), bounds),
                "cargo must reach order even when yieldStand could move it off a foreign mud cell");
        }
    }

    @Test void matchingCargoAlsoReachesOrderWhenOverlappingItsPlaceTarget() throws Exception {
        assertEquals(new Route(true, 0), route(PROJECT, new Stack("packed_mud", 8), new Box(MUD)));
    }

    @Test void emptyHandsKeepYieldingWithOrWithoutAStaleCargoMarker() throws Exception {
        assertEquals(new Route(false, 1), route(null, EMPTY, new Box(MUD)));
        assertEquals(new Route(false, 1), route(PROJECT, EMPTY, new Box(MUD)));
    }

    @Test void unrelatedHeldStackKeepsYieldingAndClearFootprintStillReachesOrder() throws Exception {
        assertEquals(new Route(false, 1), route(null, new Stack("dirt", 16), new Box(MUD)));
        assertEquals(new Route(true, 1), route(null, EMPTY, new Box(STAND_ASIDE)));
    }

    // Execute the actual method prefix through its first dispatch, avoiding entity/server bootstrap.
    // The yieldStand stub offers a stand-aside whenever the bbox overlaps the incomplete mud cell.
    private Route route(UUID cargo, Stack hand, Box bounds) throws Exception {
        var method = InstructionRouteAssertions.type("militia/LightUnitEntity").methods.stream()
            .filter(m -> m.name.equals("blueprintStep")).findFirst().orElseThrow();
        Object worker = new Object(), world = new Object(), owner = new Object();
        Object[] locals = {worker, world, owner, null, null};
        var stack = new ArrayList<Object>();
        int yieldQueries = 0;
        for (var instruction = method.instructions.getFirst(); instruction != null; instruction = instruction.getNext()) {
            int opcode = instruction.getOpcode();
            if (opcode < 0) continue;
            if (instruction instanceof VarInsnNode variable) {
                if (opcode == Opcodes.ALOAD) stack.add(locals[variable.var]);
                else if (opcode == Opcodes.ASTORE) locals[variable.var] = pop(stack);
                else fail("unexpected local opcode: " + opcode);
            } else if (instruction instanceof FieldInsnNode field) {
                if (opcode == Opcodes.GETFIELD && field.name.equals("blueprintCargo")) {
                    assertSame(worker, pop(stack));
                    stack.add(cargo);
                } else if (opcode == Opcodes.GETSTATIC && field.name.equals("EMPTY")) {
                    stack.add(EMPTY);
                } else if (opcode == Opcodes.GETSTATIC && field.name.equals("WORKING")) {
                    stack.add(field.name);
                } else if (opcode == Opcodes.PUTFIELD && field.name.equals("state")) {
                    assertEquals("WORKING", pop(stack));
                    assertSame(worker, pop(stack));
                    return new Route(false, yieldQueries);
                } else fail("unexpected field: " + field.name);
            } else if (instruction instanceof MethodInsnNode call) {
                if (call.name.equals("getMainHandStack")) {
                    assertSame(worker, pop(stack));
                    stack.add(hand);
                } else if (call.name.equals("isEmpty")) {
                    stack.add(((Stack) pop(stack)).count() == 0 ? 1 : 0);
                } else if (call.owner.equals(PROJECTS) && call.name.equals("yieldStand")) {
                    assertSame(owner, pop(stack));
                    assertSame(worker, pop(stack));
                    assertSame(world, pop(stack));
                    yieldQueries++;
                    stack.add(bounds.intersects(new Box(MUD)) ? STAND_ASIDE : null);
                } else if (call.owner.equals(PROJECTS) && call.name.equals("order")) {
                    assertSame(cargo == null ? EMPTY : hand, pop(stack), "order receives the held cargo");
                    assertSame(cargo, pop(stack));
                    assertSame(owner, pop(stack));
                    assertSame(worker, pop(stack));
                    assertSame(world, pop(stack));
                    return new Route(true, yieldQueries);
                } else fail("unexpected call before dispatch: " + call.owner + "." + call.name);
            } else if (instruction instanceof JumpInsnNode jump) {
                boolean take = switch (opcode) {
                    case Opcodes.GOTO -> true;
                    case Opcodes.IFNULL -> pop(stack) == null;
                    case Opcodes.IFNONNULL -> pop(stack) != null;
                    case Opcodes.IFEQ -> (Integer) pop(stack) == 0;
                    case Opcodes.IFNE -> (Integer) pop(stack) != 0;
                    default -> throw new AssertionError("unexpected branch: " + opcode);
                };
                if (take) instruction = jump.label;
            } else if (opcode == Opcodes.ACONST_NULL) stack.add(null);
            else fail("unexpected opcode before dispatch: " + opcode);
        }
        throw new AssertionError("blueprintStep never dispatched");
    }

    private static Object pop(ArrayList<Object> stack) {
        return stack.remove(stack.size() - 1);
    }
}
