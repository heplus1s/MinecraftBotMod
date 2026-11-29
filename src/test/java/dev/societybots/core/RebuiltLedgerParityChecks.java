package dev.societybots.core;

import dev.societybots.militia.LightUnitLedger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

/** Exercise the original and rebuilt file-format/atomic-write paths on separate synthetic ledgers. */
public final class RebuiltLedgerParityChecks {
    private static UUID id(String input) {
        return UUID.nameUUIDFromBytes(input.getBytes(StandardCharsets.UTF_8));
    }

    private static void check(boolean condition, String detail) {
        if (!condition) throw new AssertionError(detail);
    }

    public static void main(String[] args) throws Exception {
        Path root = Files.createDirectories(Path.of(args[0]));
        UUID owner = id("parity-owner"), rival = id("parity-rival"), war = id("parity-war"),
            unitId = id("parity-unit"), event = id("parity-event");
        Path warFile = root.resolve("war.tsv");
        var warLedger = WarLedger.read(warFile);
        check(warLedger.ensure(war, owner, rival, 100), "new war");
        check(warLedger.incident(war, event, owner, WarLedger.Incident.CAPTURE, 12, 200, false), "award unique war event");
        check(!warLedger.incident(war, event, owner, WarLedger.Incident.DEATH, 10, 201, false), "deduplicate victim-chain event");
        check(WarLedger.read(warFile).get(war).orElseThrow().scoreFor(owner) == 12, "war score persisted");

        Path nobilityFile = root.resolve("nobility.tsv");
        var nobility = NobilityLedger.read(nobilityFile);
        check(nobility.grant(owner), "grant lord rank");
        check(NobilityLedger.read(nobilityFile).rank(owner) == NobilityLedger.Rank.LORD, "lord rank persisted");

        Path deathFile = root.resolve("light-units.tsv");
        var units = LightUnitLedger.read(deathFile);
        var worker = new LightUnitLedger.Unit(unitId, owner, id("parity-contract"), LightUnitLedger.Kind.WORKER, 0, false, 0, 0, false, null);
        check(units.add(worker), "complete worker creation");
        var death = new LightUnitLedger.Death(unitId, 345L, "minecraft:overworld", 1, 66, 4, false);
        check(units.markDead(worker, death), "store worker death");
        check(!units.markDead(worker, death), "duplicate death rejected");
        units = LightUnitLedger.read(deathFile);
        check(units.get(unitId) == null && units.pendingDeaths(4).contains(unitId), "unsettled death recovered");
        check(units.finishBank(death), "record death bank settlement");
        units = LightUnitLedger.read(deathFile);
        check(units.death(unitId).bankSettled() && units.pendingDeaths(4).isEmpty(), "bank receipt persisted");
        check(!units.add(worker), "dead resident cannot be re-added");
    }
}
