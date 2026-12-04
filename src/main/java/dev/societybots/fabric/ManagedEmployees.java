package dev.societybots.fabric;

import dev.societybots.core.*;
import java.util.*;
import net.fabricmc.fabric.api.event.lifecycle.v1.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

/** Explicit owner-enabled runtime mode; never borrows WorkerControl's unowned mining policy. */
final class ManagedEmployees {
    private record Mode(UUID owner, UUID contract, BotOccupation.Profession profession, String site, WorkSites.Pin pin) {}
    private static final Map<MinecraftServer, Map<UUID, Mode>> MODES = new WeakHashMap<>();
    private static final Map<MinecraftServer, Map<UUID, Long>> NEXT = new WeakHashMap<>();
    static void install() {
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> { MODES.remove(s); NEXT.remove(s); });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTicks() % 100 != 0) return;
            var modes = MODES.get(server); if (modes == null) return;
            for (var entry : List.copyOf(modes.entrySet())) {
                var owner = server.getPlayerManager().getPlayer(entry.getValue().owner());
                var actor = server.getPlayerManager().getPlayer(entry.getKey());
                if (!LiveHiring.human(owner) || SocietyBotsMod.ordinaryStamp(actor) == null) continue;
                var mode = entry.getValue(); var role = leader(owner, entry.getKey());
                var signed = StaffEconomy.read(owner).signed().get(entry.getKey());
                if (role == null || role.profession() != mode.profession() || signed == null || !signed.contract().equals(mode.contract())) {
                    modes.remove(entry.getKey()); continue;
                }
                if (!AdvancedPriorities.eligible(actor) || !ManagedMode.available(AdvancedPriorities.level(actor))
                        || owner.getServerWorld() != actor.getServerWorld()) continue;
                long now = server.getOverworld().getTime(); var next = NEXT.computeIfAbsent(server, s -> new HashMap<>());
                if (now < next.getOrDefault(entry.getKey(), 0L)) continue;
                next.put(entry.getKey(), now + 2400);
                try {
                    if (!mode.pin().equals(WorkSites.get(owner, kind(role.profession()), mode.site()))
                            || !mode.pin().in(actor.getServerWorld()) || !WorkWalk.loaded(actor.getServerWorld(), mode.pin().position())) continue;
                    if (role.profession() == BotOccupation.Profession.HOUSEHOLD_STEWARD) review(owner, actor, mode, role);
                    else MilitaryWork.managedMuster(owner, actor, mode.site(), mode.pin());
                } catch (java.io.IOException | IllegalArgumentException unavailable) {
                    log(actor, "BLOCKED_SITE", 0);
                }
            }
        });
    }
    private static WorkSites.Kind kind(BotOccupation.Profession p) {
        return p == BotOccupation.Profession.HOUSEHOLD_STEWARD ? WorkSites.Kind.DEPOT : WorkSites.Kind.HOSTILE_SITE;
    }
    static BotOccupation leader(ServerPlayerEntity owner, UUID id) {
        var snapshot = StaffEconomy.read(owner);
        if (!snapshot.ready()) return null;
        for (var rows : List.of(snapshot.tables().household(), snapshot.tables().military())) {
            for (var row : rows) {
                if (row.member() == null || !row.member().id().equals(id) || row.seat() == StaffTables.Seat.MEMBER) continue;
                var job = row.seat() == StaffTables.Seat.STEWARD ? BotOccupation.Profession.HOUSEHOLD_STEWARD : BotOccupation.Profession.OFFICER;
                return row.member().role().assign(owner.getUuid(), job, BotOccupation.Branch.AUTO).orElse(null);
            }
        }
        return null;
    }
    static boolean configure(ServerPlayerEntity owner, UUID id, boolean on, String site) {
        if (!on) { var modes = MODES.get(owner.getServer()); if (modes != null) {
            var m = modes.get(id); if (m != null && m.owner().equals(owner.getUuid())) modes.remove(id);
        } return true; }
        var role = leader(owner, id); if (role == null) return false;
        var signed = StaffEconomy.read(owner).signed().get(id); if (signed == null) return false;
        try {
            var pin = WorkSites.get(owner, kind(role.profession()), site);
            if (pin == null || !pin.in(owner.getServerWorld()) || !WorkWalk.loaded(owner.getServerWorld(), pin.position())) return false;
            MODES.computeIfAbsent(owner.getServer(), s -> new HashMap<>()).put(id, new Mode(owner.getUuid(), signed.contract(), role.profession(), site, pin));
            NEXT.computeIfAbsent(owner.getServer(), s -> new HashMap<>()).remove(id);
            owner.sendMessage(Text.literal("托管已开启：管家复核家务、文书盘点；军官召集部属驻守。已有工单与自救优先。"), false);
            return true;
        } catch (java.io.IOException unavailable) { return false; }
    }
    static boolean configuredSite(ServerPlayerEntity owner, UUID id, String site, WorkSites.Pin pin) {
        var modes = MODES.get(owner.getServer()); var mode = modes == null ? null : modes.get(id);
        return mode != null && mode.owner().equals(owner.getUuid()) && mode.site().equals(site) && mode.pin().equals(pin);
    }
    static boolean enabled(ServerPlayerEntity owner, UUID id) {
        var modes = MODES.get(owner.getServer()); var mode = modes == null ? null : modes.get(id);
        if (mode == null || !mode.owner().equals(owner.getUuid()) || !LiveHiring.human(owner)) return false;
        var signed = StaffEconomy.read(owner).signed().get(id); var role = leader(owner, id);
        return signed != null && signed.contract().equals(mode.contract()) && role != null && role.profession() == mode.profession();
    }
    static boolean mayDirect(ServerPlayerEntity owner, ServerPlayerEntity actor, ServerPlayerEntity target,
                             BotOccupation actorRole, BotOccupation targetRole, BotOccupation.Delegation delegation) {
        return enabled(owner, actor.getUuid()) && EmployeeNetwork.canControl(owner, actor.getUuid())
                && EmployeeNetwork.canControl(owner, target.getUuid()) && actor != target
                && ManagedMode.mayAssign(actorRole, targetRole, owner.getUuid(), owner.getUuid(),
                    AdvancedPriorities.level(actor), AdvancedPriorities.level(target), delegation);
    }
    private static void review(ServerPlayerEntity owner, ServerPlayerEntity actor, Mode mode, BotOccupation role) {
        ProfessionTrace.step(actor, role.profession(), "HOUSEHOLD_REVIEW");
        var snapshot = StaffEconomy.read(owner); int assigned = 0;
        var unit = new Provisioning.Unit(owner.getUuid(), owner.getUuid(), false);
        for (var signed : snapshot.signed().values()) {
            if (signed.role().profession() != BotOccupation.Profession.CLERK) continue; // Existing read-only STOCK task needs no invented supplies or financial rights.
            var target = owner.getServer().getPlayerManager().getPlayer(signed.member().id());
            if (target == null || !mayDirect(owner, actor, target, role, signed.role(), BotOccupation.Delegation.HOUSEHOLD_TASK)) continue;
            var household = new HouseholdSteward(new HouseholdSteward.Directory() {
                public Optional<Provisioning.Member> active(UUID id) {
                    if (id.equals(actor.getUuid())) return Optional.of(new Provisioning.Member(id, unit.id(), role));
                    var current = StaffEconomy.read(owner).signed().get(id);
                    return current == null ? Optional.empty() : Optional.of(new Provisioning.Member(id, unit.id(), current.role()));
                }
                public HouseholdSteward.Eligibility evaluate(HouseholdSteward.Order order) {
                    boolean permitted = mayDirect(owner, actor, target, role, signed.role(), BotOccupation.Delegation.HOUSEHOLD_TASK)
                            && mode.pin().in(target.getServerWorld()) && WorkWalk.loaded(target.getServerWorld(), mode.pin().position())
                            && LandAuthority.mayDoExplicitWork(target.getServerWorld(), owner.getUuid(), mode.pin().position())
                            && target.getServerWorld().canPlayerModifyAt(owner, mode.pin().position())
                            && target.getServerWorld().getBlockEntity(mode.pin().position()) instanceof net.minecraft.inventory.Inventory;
                    boolean due = signed.member().due() != null && signed.member().due() <= owner.getServer().getOverworld().getTime();
                    return new HouseholdSteward.Eligibility(permitted, signed.role().profession() == BotOccupation.Profession.CLERK,
                            new WorkRelations.Conditions(due ? WorkRelations.Pay.LATE : WorkRelations.Pay.CURRENT, true, false, false));
                }
            }, ignored -> Optional.empty());
            var order = new HouseholdSteward.Order(UUID.randomUUID(), unit, actor.getUuid(), target.getUuid(),
                    HouseholdSteward.TaskKind.STOCK, "managed:" + actor.getUuid(), HouseholdSteward.Stage.OFFERED);
            if (household.offer(actor.getUuid(), order).isPresent()
                    && household.respond(target.getUuid(), order.id(), true).filter(o -> o.stage() == HouseholdSteward.Stage.ACCEPTED).isPresent()
                    && household.mayProceed(target.getUuid(), order.id())
                    && ProfessionActions.startRoutine(owner, target.getGameProfile().getName(), mode.site(), 1, "", "")) assigned++;
        }
        log(actor, "HOUSEHOLD_REVIEW", assigned);
        owner.sendMessage(Text.literal("家庭托管复核：已安排 " + assigned + " 名文书盘点；其余保留现有差事。"), false);
    }
    static void log(ServerPlayerEntity actor, String step, int assigned) {
        org.slf4j.LoggerFactory.getLogger("societybots.observation").info(
                "SB_MANAGED_MODE actor={} step={} assigned={}", actor.getUuid(), step, assigned);
    }
}
