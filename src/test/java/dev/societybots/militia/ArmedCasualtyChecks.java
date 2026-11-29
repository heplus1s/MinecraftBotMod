package dev.societybots.militia;

import dev.societybots.core.WarLedger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

public final class ArmedCasualtyChecks {
    private static final UUID OWNER = id("owner"), ENEMY = id("enemy"), UNIT = id("unit"), CONTRACT = id("contract");

    private static UUID id(String value) {
        return UUID.nameUUIDFromBytes(value.getBytes(StandardCharsets.UTF_8));
    }

    private static LightUnitLedger.Unit soldier(UUID owner, LightUnitRecord state) {
        return new LightUnitLedger.Unit(UNIT, owner, CONTRACT, LightUnitLedger.Kind.SOLDIER,
            0, false, 0, 0, false, null, state);
    }

    public static void main(String[] args) throws Exception {
        var production = new LightUnitLedger.Unit(UNIT, OWNER, CONTRACT, LightUnitLedger.Kind.WORKER,
            0, false, 0, 0, false, null, LightUnitRecord.OWNED);
        check(LightUnitEconomy.armedCasualty(production, UNIT, false) == null, "production worker scores zero");
        check(LightUnitEconomy.armedCasualty(production, UNIT, true) == null, "even armed-looking production worker scores zero");
        var guard = soldier(OWNER, LightUnitRecord.OWNED);
        check(LightUnitEconomy.armedCasualty(guard, UNIT, false) == null, "unarmed soldier scores zero");
        check(LightUnitEconomy.armedCasualty(guard, id("different"), true) == null, "different identity scores zero");
        var captive = soldier(null, LightUnitRecord.OWNED.change(LightUnitRecord.Status.CAPTURED, ENEMY, 2400));
        check(LightUnitEconomy.armedCasualty(captive, UNIT, true) == null, "post-capture state cannot mint proof");
        var proof = LightUnitEconomy.armedCasualty(guard, UNIT, true);
        check(proof != null && proof.owner().equals(OWNER) && proof.unit().equals(UNIT), "pre-event proof retains exact guard ID and owner");

        // Capture and death intentionally share the same victim-scoped incident key.
        Path path = Files.createTempDirectory("armed-casualty-check").resolve("war.tsv");
        try {
            var wars = WarLedger.read(path);
            UUID war = id("war"), event = id("casualty:" + proof.unit());
            check(wars.ensure(war, OWNER, ENEMY, 1), "start test war");
            check(wars.incident(war, event, ENEMY, WarLedger.Incident.CAPTURE, 12, 2, false), "capture admitted once");
            check(!wars.incident(war, event, ENEMY, WarLedger.Incident.DEATH, 10, 3, false), "subsequent death cannot double-score victim");
            check(WarLedger.read(path).get(war).orElseThrow().scoreFor(ENEMY) == 12, "exclusive score persisted");
        } finally {
            Files.deleteIfExists(path);
            Files.deleteIfExists(path.getParent());
        }
        System.out.println("ARMED_CASUALTY_PROOF_AND_DEDUPE_PASS");
    }

    private static void check(boolean predicate, String message) {
        if (!predicate) throw new AssertionError(message);
    }
}
