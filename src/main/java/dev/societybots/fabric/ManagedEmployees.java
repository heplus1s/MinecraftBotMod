package dev.societybots.fabric;

import dev.societybots.core.*;
import dev.societybots.militia.LightEmployeeControl;
import dev.societybots.militia.LightUnitLedger;
import java.util.*;
import net.fabricmc.fabric.api.event.lifecycle.v1.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

/** Explicit owner-enabled persistent mode; never borrows WorkerControl's unowned mining policy. */
final class ManagedEmployees {
    record Mode(UUID owner, UUID contract, BotOccupation.Profession profession, String site, WorkSites.Pin pin) {}
    record LightAffiliation(UUID owner, UUID contract, UUID leader) {}
    static final class State extends net.minecraft.world.PersistentState {
        final Map<UUID, Mode> modes = new HashMap<>();
        final Map<UUID, LightAffiliation> lights = new HashMap<>();
        static State read(net.minecraft.nbt.NbtCompound nbt) {
            State state = new State(); var rows = nbt.getList("affiliations", 10);
            for (int i = 0; i < rows.size(); i++) try {
                var row = rows.getCompound(i);
                var profession = BotOccupation.Profession.valueOf(row.getString("profession"));
                if (profession != BotOccupation.Profession.HOUSEHOLD_STEWARD && profession != BotOccupation.Profession.OFFICER) continue;
                var pin = new WorkSites.Pin(kind(profession), row.getString("dimension"),
                    net.minecraft.util.math.BlockPos.fromLong(row.getLong("position")), row.getInt("radius"));
                state.modes.put(row.getUuid("actor"), new Mode(row.getUuid("owner"), row.getUuid("contract"), profession, row.getString("site"), pin));
            } catch (RuntimeException invalid) {
                org.slf4j.LoggerFactory.getLogger("SocietyBots").warn("SB_MANAGED_MODE invalid saved affiliation", invalid);
            }
            var lights = nbt.getList("lightAffiliations", 10);
            for (int i = 0; i < lights.size(); i++) try {
                var row = lights.getCompound(i);
                state.lights.put(row.getUuid("unit"), new LightAffiliation(row.getUuid("owner"), row.getUuid("contract"), row.getUuid("leader")));
            } catch (RuntimeException invalid) {
                org.slf4j.LoggerFactory.getLogger("SocietyBots").warn("SB_MANAGED_MODE invalid saved light affiliation", invalid);
            }
            return state;
        }
        public net.minecraft.nbt.NbtCompound writeNbt(net.minecraft.nbt.NbtCompound nbt) {
            var rows = new net.minecraft.nbt.NbtList();
            modes.forEach((actor, mode) -> {
                var row = new net.minecraft.nbt.NbtCompound();
                row.putUuid("actor", actor); row.putUuid("owner", mode.owner()); row.putUuid("contract", mode.contract());
                row.putString("profession", mode.profession().name()); row.putString("site", mode.site());
                row.putString("dimension", mode.pin().dimension()); row.putLong("position", mode.pin().position().asLong());
                row.putInt("radius", mode.pin().radius()); rows.add(row);
            });
            nbt.put("affiliations", rows);
            var lights = new net.minecraft.nbt.NbtList();
            this.lights.forEach((unit, affiliation) -> {
                var row = new net.minecraft.nbt.NbtCompound(); row.putUuid("unit", unit);
                row.putUuid("owner", affiliation.owner()); row.putUuid("contract", affiliation.contract());
                row.putUuid("leader", affiliation.leader()); lights.add(row);
            });
            nbt.put("lightAffiliations", lights); return nbt;
        }
        boolean configureLight(UUID owner, LightUnitLedger.Unit unit, UUID leader, Mode mode, boolean on) {
            if (!LightEmployeeControl.direct(unit, owner)) return false;
            if (on) {
                var profession = unit.kind() == LightUnitLedger.Kind.WORKER
                    ? BotOccupation.Profession.HOUSEHOLD_STEWARD : BotOccupation.Profession.OFFICER;
                if (leader == null || mode == null || !mode.owner().equals(owner) || mode.profession() != profession) return false;
                modes.put(leader, mode);
                lights.put(unit.id(), new LightAffiliation(owner, unit.contract(), leader));
            } else lights.remove(unit.id());
            markDirty(); return true;
        }
    }
    private static State state(MinecraftServer server) {
        return server.getOverworld().getPersistentStateManager().getOrCreate(State::read, State::new, "societybots_managed_employees");
    }
    private static Map<UUID, Mode> modes(MinecraftServer server) { return state(server).modes; }
    private static final Map<MinecraftServer, Map<UUID, Long>> NEXT = new WeakHashMap<>();
    static void install() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> state(s));
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> { NEXT.remove(s); });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTicks() % 100 != 0) return;
            var modes = modes(server); if (modes == null) return;
            for (var entry : List.copyOf(modes.entrySet())) {
                var owner = server.getPlayerManager().getPlayer(entry.getValue().owner());
                var actor = server.getPlayerManager().getPlayer(entry.getKey());
                if (!LiveHiring.human(owner) || SocietyBotsMod.ordinaryStamp(actor) == null) continue;
                var mode = entry.getValue(); var role = leader(owner, entry.getKey());
                var signed = StaffEconomy.read(owner).signed().get(entry.getKey());
                if (role == null || role.profession() != mode.profession() || signed == null || !signed.contract().equals(mode.contract())) {
                    modes.remove(entry.getKey()); state(server).markDirty(); continue;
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
        if (!LiveHiring.human(owner) || !owner.getServer().isOnThread()) return false;
        var light = LightEmployeeControl.managedUnit(owner, id);
        if (light != null) return configureLight(owner, light, on, site);
        if (!EmployeeNetwork.canControl(owner, id)) return false;
        if (!on) { var modes = modes(owner.getServer()); if (modes != null) {
            var m = modes.get(id); if (m != null && m.owner().equals(owner.getUuid())) {
                modes.remove(id); var state=state(owner.getServer());
                state.lights.entrySet().removeIf(e -> e.getValue().leader().equals(id) && e.getValue().owner().equals(owner.getUuid()));
                state.markDirty();
            }
            owner.getServer().getOverworld().getPersistentStateManager().save();
        } return true; }
        var role = leader(owner, id); if (role == null) return false;
        var signed = StaffEconomy.read(owner).signed().get(id); if (signed == null) return false;
        try {
            var pin = WorkSites.get(owner, kind(role.profession()), site);
            if (pin == null || !pin.in(owner.getServerWorld()) || !WorkWalk.loaded(owner.getServerWorld(), pin.position())) return false;
            modes(owner.getServer()).put(id, new Mode(owner.getUuid(), signed.contract(), role.profession(), site, pin));
            state(owner.getServer()).markDirty();
            owner.getServer().getOverworld().getPersistentStateManager().save();
            NEXT.computeIfAbsent(owner.getServer(), s -> new HashMap<>()).remove(id);
            owner.sendMessage(Text.literal("托管已开启：管家复核家务、文书盘点；军官召集部属驻守。已有工单与自救优先。"), false);
            return true;
        } catch (java.io.IOException unavailable) { return false; }
    }
    private static boolean configureLight(ServerPlayerEntity owner, LightUnitLedger.Unit unit, boolean on, String site) {
        if (!on) {
            if (!state(owner.getServer()).configureLight(owner.getUuid(), unit, null, null, false)) return false;
        } else {
            var snapshot=StaffEconomy.read(owner);
            var profession=unit.kind()==LightUnitLedger.Kind.WORKER?BotOccupation.Profession.HOUSEHOLD_STEWARD:BotOccupation.Profession.OFFICER;
            var rows=profession==BotOccupation.Profession.OFFICER?snapshot.tables().military():snapshot.tables().household();
            var leader=rows.stream().filter(r -> r.seat()!=StaffTables.Seat.MEMBER && r.member()!=null)
                .map(r -> r.member().id()).findFirst().orElse(null);
            if (leader==null || !EmployeeNetwork.canControl(owner,leader)) return false;
            var role=leader(owner,leader); var signed=snapshot.signed().get(leader);
            if (role==null || role.profession()!=profession || signed==null) return false;
            try {
                var pin=WorkSites.get(owner,kind(profession),site);
                if (pin==null || !pin.in(owner.getServerWorld()) || !WorkWalk.loaded(owner.getServerWorld(),pin.position())) return false;
                if (!state(owner.getServer()).configureLight(owner.getUuid(),unit,leader,
                    new Mode(owner.getUuid(),signed.contract(),profession,site,pin),true)) return false;
                NEXT.computeIfAbsent(owner.getServer(),s -> new HashMap<>()).remove(leader);
            } catch (java.io.IOException unavailable) { return false; }
        }
        owner.getServer().getOverworld().getPersistentStateManager().save();
        return true;
    }
    static boolean directsLight(ServerPlayerEntity owner, UUID leader, UUID unit) {
        var affiliation=state(owner.getServer()).lights.get(unit);
        var current=LightEmployeeControl.managedUnit(owner,unit);
        var mode=modes(owner.getServer()).get(leader);
        return affiliation!=null && affiliation.owner().equals(owner.getUuid()) && affiliation.leader().equals(leader)
            && current!=null && current.contract().equals(affiliation.contract()) && mode!=null && enabled(owner,leader)
            && mode.profession()==(current.kind()==LightUnitLedger.Kind.WORKER?BotOccupation.Profession.HOUSEHOLD_STEWARD:BotOccupation.Profession.OFFICER);
    }
    static List<String> lightStatus(ServerPlayerEntity owner) {
        return LightEmployeeControl.managedListed(owner).stream().map(row -> {
            var affiliation=state(owner.getServer()).lights.get(row.id());
            return row.id()+" "+row.name()+(affiliation!=null && directsLight(owner,affiliation.leader(),row.id())
                ?" · 托管开启 · "+affiliation.leader():" · 托管关闭");
        }).toList();
    }
    static boolean configuredSite(ServerPlayerEntity owner, UUID id, String site, WorkSites.Pin pin) {
        var modes = modes(owner.getServer()); var mode = modes == null ? null : modes.get(id);
        return mode != null && mode.owner().equals(owner.getUuid()) && mode.site().equals(site) && mode.pin().equals(pin);
    }
    static boolean enabled(ServerPlayerEntity owner, UUID id) {
        var modes = modes(owner.getServer()); var mode = modes == null ? null : modes.get(id);
        if (mode == null) {
            var affiliation=state(owner.getServer()).lights.get(id);
            return affiliation!=null && !id.equals(affiliation.leader()) && directsLight(owner,affiliation.leader(),id);
        }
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
