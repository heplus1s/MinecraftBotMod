package dev.societybots.militia;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import dev.societybots.fabric.OfferNames;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.server.command.*;
import net.minecraft.text.Text;
import net.minecraft.util.math.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.junit.jupiter.api.Assertions.*;

class LightVanillaBuyTest {
    @TempDir Path temp;
    final UUID buyer = UUID.randomUUID();
    final String exact = "支付 10 央行券购买，并授权家庭账户每 30 游戏日支付该工人 1 央行券，最多 120 期。";
    final LightBuyoutOffers offers = new LightBuyoutOffers();

    LightUnitLedger.Unit civilian() {
        return new LightUnitLedger.Unit(UUID.randomUUID(), null, UUID.randomUUID(), LightUnitLedger.Kind.WORKER,
            0, false, 0, 0, false, null, LightUnitRecord.OWNED.change(LightUnitRecord.Status.FREE_CIVILIAN, null, 0));
    }
    ServerCommandSource source(int level) {
        return new ServerCommandSource(CommandOutput.DUMMY, Vec3d.ZERO, Vec2f.ZERO, null, level,
            "test", Text.literal("test"), null, null);
    }
    @ParameterizedTest @ValueSource(strings = {"夏辰", "自由民·夏辰", "\"自由民·夏辰\"", "  夏辰  "})
    void actualVanillaCommandGreedilyParsesChineseAndUsesPriorUnambiguousLookup(String name) {
        var dispatcher = new CommandDispatcher<ServerCommandSource>();
        dispatcher.register(LightAdminSpawn.command());
        String input = "botmod-light buy " + name;
        var parsed = dispatcher.parse(input, source(0));
        assertTrue(parsed.getExceptions().isEmpty(), parsed.getExceptions().toString());
        assertFalse(parsed.getReader().canRead());
        var context = parsed.getContext().build(input); assertNotNull(context.getCommand());
        assertEquals("自由民·夏辰", OfferNames.find(List.of("自由民·夏辰"), s -> s, StringArgumentType.getString(context, "name")).value());
        var argument = (ArgumentCommandNode<ServerCommandSource, ?>) dispatcher.getRoot().getChild("botmod-light").getChild("buy").getChild("name");
        assertEquals(StringArgumentType.StringType.GREEDY_PHRASE, ((StringArgumentType)argument.getType()).getType());
    }
    @Test void nonOpCanParseBuyAndConfirmButCannotParseSpawn() {
        var dispatcher = new CommandDispatcher<ServerCommandSource>(); dispatcher.register(LightAdminSpawn.command());
        for (int level : new int[]{0, 1, 2, 4}) {
            for (String input : List.of("botmod-light buy 自由民·夏辰", "botmod-light buy confirm a09f12bc")) {
                var parsed = dispatcher.parse(input, source(level));
                assertTrue(parsed.getExceptions().isEmpty()); assertFalse(parsed.getReader().canRead());
                assertNotNull(parsed.getContext().build(input).getCommand());
                if (input.contains("confirm")) assertEquals("a09f12bc", StringArgumentType.getString(parsed.getContext().build(input), "code"));
            }
            var parsed = dispatcher.parse("botmod-light spawn", source(level));
            assertEquals(level < 2, parsed.getReader().canRead());
        }
    }
    @Test void ambiguousBareAndDuplicateFullNamesNeverPickAnEntity() {
        for (var names : List.of(List.of("自由民·夏辰", "工人·夏辰"), List.of("自由民·夏辰", "自由民·夏辰"))) {
            assertTrue(OfferNames.find(names, s -> s, "夏辰").ambiguous());
            assertNull(OfferNames.find(names, s -> s, "夏辰").value());
        }
    }
    @Test void previewThenConfirmDebitsMockBankAndRunsSharedDurablePaidSettlementOnce() throws Exception {
        var ledger = LightUnitLedger.read(temp.resolve("paid.tsv")); var original = civilian(); assertTrue(ledger.add(original));
        int[] notes = {20}; var refreshes = new AtomicInteger();
        var preview = offers.preview(buyer, original, 10, exact, 100);
        assertNotNull(preview); assertEquals(20, notes[0]); assertNull(ledger.get(original.id()).owner());
        String result = offers.confirm(buyer, preview.code(), ledger.get(original.id()), exact, 101, bound -> {
            var staged = bound.unit().stage(new LightUnitLedger.Sale(buyer, UUID.randomUUID(), UUID.randomUUID(), 101, false));
            assertTrue(ledger.replace(bound.unit(), staged));
            assertNull(assertDoesNotThrow(() -> LightUnitLedger.read(temp.resolve("paid.tsv"))).get(original.id()).owner());
            notes[0] -= 10; // Mock companion bank posts a real debit in its fixture before returning PAID.
            assertTrue(LightUnitEconomy.settle(ledger, staged, "PAID", 101, unit -> refreshes.incrementAndGet()));
            return "PAID";
        });
        assertEquals("PAID", result); assertEquals(10, notes[0]); assertEquals(1, refreshes.get());
        var saved = LightUnitLedger.read(temp.resolve("paid.tsv")).get(original.id());
        assertEquals(buyer, saved.owner()); assertEquals(LightUnitRecord.Status.OWNED, saved.campaign().status());
        assertNull(saved.sale()); assertEquals(720101, saved.nextPeriod());
        assertEquals(LightBuyoutOffers.EXPIRED, offers.confirm(buyer, preview.code(), original, exact, 102, bound -> { fail("replay"); return ""; }));
    }
    @ParameterizedTest @ValueSource(strings = {"NOT_FOUND", "UNAVAILABLE", "DENIED", "INSUFFICIENT", "PAID "})
    void anyUnpaidReceiptKeepsNeutralOwnerAndDoesNotRefresh(String receipt) throws Exception {
        var ledger = LightUnitLedger.read(temp.resolve(receipt.strip() + ".tsv")); var original = civilian(); assertTrue(ledger.add(original));
        var staged = original.stage(new LightUnitLedger.Sale(buyer, UUID.randomUUID(), UUID.randomUUID(), 10, false));
        assertTrue(ledger.replace(original, staged));
        LightUnitEconomy.settle(ledger, staged, receipt, 10, unit -> fail("unpaid delivery"));
        assertNull(ledger.get(original.id()).owner());
        assertNull(LightUnitLedger.read(temp.resolve(receipt.strip() + ".tsv")).get(original.id()).owner());
    }
    @Test void exactTokenBindsBuyerUnitSnapshotOperationTermsAndTickLifetime() {
        var original = civilian();
        for (int scenario = 0; scenario < 8; scenario++) {
            var offer = offers.preview(buyer, original, 13, exact, 100);
            assertNotNull(offer);
            UUID actor = scenario == 0 ? UUID.randomUUID() : buyer;
            String code = scenario == 1 ? "bad-code" : offer.code();
            var current = scenario == 2 ? civilian() : scenario == 3
                ? original.status(original.campaign().change(LightUnitRecord.Status.BANDIT, null, 0), null) : original;
            String terms = scenario == 4 ? exact + "changed" : exact;
            long tick = scenario == 5 ? 1300 : scenario == 6 ? 99 : 101;
            if (scenario == 7) { offers.preview(buyer, original, 14, exact, 100); }
            assertEquals(LightBuyoutOffers.EXPIRED, offers.confirm(actor, code, current, terms, tick, bound -> { fail("invalid confirmation"); return ""; }));
        }
    }
    @Test void freeAssignAndUnstagedPaidReceiptCannotCreateOwnership() throws Exception {
        var unit = civilian();
        assertNull(offers.preview(buyer, unit, 0, exact, 100));
        assertNull(offers.preview(buyer, unit, 8, exact, 100));
        assertNull(offers.preview(buyer, unit, 10, null, 100));
        assertThrows(IllegalArgumentException.class, () -> unit.status(LightUnitRecord.OWNED, buyer));
        var ledger = LightUnitLedger.read(temp.resolve("unstaged.tsv")); assertTrue(ledger.add(unit));
        assertFalse(LightUnitEconomy.settle(ledger, unit, "PAID", 100, delivered -> fail("no staged sale")));
        assertNull(ledger.get(unit.id()).owner());
    }
    ClassNode type(String path) throws Exception {
        var cls = new ClassNode();
        try (var in = getClass().getResourceAsStream("/dev/societybots/" + path + ".class")) { new ClassReader(in).accept(cls, 0); }
        return cls;
    }
    @Test void commandUsesSharedTermsAndCommitAndNoPermissionOrClientPacketPaymentBypass() throws Exception {
        var calls = new ArrayList<String>();
        for (var method : type("militia/LightBuyCommands").methods) for (var ins : method.instructions) if (ins instanceof MethodInsnNode call) calls.add(call.owner + "." + call.name);
        for (String name : List.of("terms", "commit", "human")) assertTrue(calls.contains("dev/societybots/militia/LightUnitEconomy." + name));
        assertTrue(calls.contains("dev/societybots/fabric/OfferNames.find"));
        for (String name : List.of("hasPermissionLevel", "send", "assignOwner", "paidDelivery", "getChunk", "addTicket"))
            assertFalse(calls.stream().anyMatch(call -> call.endsWith("." + name)));
        var commit = type("militia/LightUnitEconomy").methods.stream().filter(m -> m.name.equals("commit")).findFirst().orElseThrow();
        var nodes = Arrays.asList(commit.instructions.toArray());
        int stage = -1, authorize = -1;
        for (int i = 0; i < nodes.size(); i++) if (nodes.get(i) instanceof MethodInsnNode call) {
            if (call.name.equals("authorizeLight")) authorize = i;
            if (call.name.equals("stage")) { stage = i; break; }
        }
        assertTrue(authorize >= 0 && stage > authorize);
        assertTrue(nodes.stream().anyMatch(i -> i instanceof LdcInsnNode c && c.cst.equals("买方家庭账户未授权，未扣款。")));
    }
    @Test void workersV3GuiStillPreviewsTermsAndCommitsThroughAction15() throws Exception {
        var network = type("militia/WorkerNetwork");
        assertTrue(network.fields.stream().anyMatch(f -> f.name.equals("ACTION")));
        var calls = network.methods.stream().flatMap(m -> Arrays.stream(m.instructions.toArray())).filter(i -> i instanceof MethodInsnNode).map(i -> (MethodInsnNode)i).toList();
        assertTrue(calls.stream().anyMatch(c -> c.owner.endsWith("/LightUnitEconomy") && c.name.equals("terms")));
        assertTrue(calls.stream().anyMatch(c -> c.owner.endsWith("/LightUnitEconomy") && c.name.equals("commit")));
        for (int op : new int[]{10, 13, 14, 15}) assertTrue(WorkerNetwork.personalActionAllowed(op));
    }
}
