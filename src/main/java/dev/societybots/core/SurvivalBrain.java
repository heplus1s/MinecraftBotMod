package dev.societybots.core;

import com.google.gson.Gson;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CancellationException;
import java.util.regex.Pattern;
import dev.societybots.core.SurvivalSkills.Skill;
import dev.societybots.core.SurvivalSkills.Status;

/** Server-thread decision lifecycle. Model text proposes a skill; it grants no execution authority. */
public final class SurvivalBrain {
    public static final int IDLE_TICKS = 300;
    public static final int DECISION_INTERVAL = 40;
    public static final int MODEL_INTERVAL = 100;
    public static final int FAILURE_BACKOFF = 600;
    private static final Gson JSON = new Gson();
    private static final Pattern UNSAFE_REASON = Pattern.compile(
            "(?is).*(?:https?[:/]|www\\.|/|\\b(?:rcon|SurvivalWalk|motor|pathfinding|dig|place|command)\\b|挖掘坐标|放置坐标).*");

    public record Snapshot(String currentSkill, SurvivalSkills.Result lastResult, int timber, int resources,
                           int food, int hunger, boolean starterToolsMissing, boolean rememberedShop,
                           int sellableStock, boolean home, String careerStage, List<String> recentBlocks) {
        public Snapshot { recentBlocks = List.copyOf(recentBlocks); }
        public String json() { return JSON.toJson(this); }
    }
    public record Choice(Skill skill, String reason) {}
    public record Reply(String content, String failure) {}
    public record Decision(Choice choice, String source, String failure) {}
    public record Ticket(long sequence, long generation) {}

    private int idleSince, nextDecision, nextModel, failures;
    private long generation, sequence;
    private Ticket pending;
    private SurvivalSkills.Result consumed;
    private Decision lastDecision;

    public SurvivalBrain(int now) { idleSince = now; }

    public boolean ready(int now, boolean running, boolean preempted, SurvivalSkills.Result result) {
        if (preempted) interrupt(now);
        if (running || preempted) { idleSince = now; return false; }
        return pending == null && now >= nextDecision
                && (result != null && result.terminal() && !result.equals(consumed) || now - idleSince >= IDLE_TICKS);
    }

    /** Keep the physical request occupied until completion, even when its authority generation is stale. */
    public void interrupt(int now) { generation++; idleSince = now; }
    public boolean modelReady(int now) { return now >= nextModel; }
    public boolean inFlight() { return pending != null; }

    private void consume(int now, SurvivalSkills.Result result) {
        consumed = result;
        idleSince = now;
        nextDecision = now + DECISION_INTERVAL;
    }
    public Ticket begin(int now, SurvivalSkills.Result result) {
        if (pending != null) throw new IllegalStateException("survival request already pending");
        consume(now, result);
        nextModel = now + MODEL_INTERVAL;
        return pending = new Ticket(++sequence, generation);
    }

    /** Called only by the server tick; getNow is guarded and never waits for inference. */
    public Optional<Decision> poll(Ticket ticket, int now, CompletableFuture<Reply> future, Snapshot state) {
        if (!future.isDone()) return Optional.empty();
        Reply reply;
        try { reply = future.getNow(null); }
        catch (CompletionException | CancellationException failure) { reply = new Reply("", "request_failed"); }
        return complete(ticket, now, reply == null ? new Reply("", "empty_reply") : reply, state);
    }

    public Optional<Decision> complete(Ticket ticket, int now, Reply reply, Snapshot state) {
        if (!ticket.equals(pending)) return Optional.empty();
        pending = null;
        if (ticket.generation() != generation) return Optional.empty();
        var choice = parse(reply.content());
        if (reply.failure().isEmpty() && choice.isPresent()) {
            failures = 0;
            return Optional.of(lastDecision = new Decision(choice.orElseThrow(), "model", ""));
        }
        failures = Math.min(3, failures + 1);
        nextModel = now + FAILURE_BACKOFF * failures;
        return Optional.of(rules(now, state, reply.failure().isEmpty() ? "invalid_json_or_skill" : reply.failure()));
    }

    public Decision rules(int now, Snapshot state, String failure) {
        consume(now, state.lastResult());
        return lastDecision = new Decision(fallback(state), "rules", failure);
    }

    public String diagnostic() {
        return " brain_source=" + (lastDecision == null ? "none" : lastDecision.source())
                + " brain_in_flight=" + inFlight() + " brain_next_model_tick=" + nextModel
                + " brain_choice=" + (lastDecision == null ? "none" : lastDecision.choice().skill().id())
                + " brain_reason=" + (lastDecision == null ? "none" : label(lastDecision.choice().reason()))
                + " brain_fallback=" + (lastDecision == null || lastDecision.failure().isEmpty() ? "none" : label(lastDecision.failure()));
    }

    private static String label(String text) { return text.replaceAll("[\\s\\p{Cc}§]", "_"); }

    public static Choice fallback(Snapshot s) {
        var last = s.lastResult();
        if (s.hunger() < 18) return new Choice(Skill.FORAGE_AND_EAT, "hunger");
        if (last != null && (last.status() == Status.MISSING || last.status() == Status.BLOCKED)
                && last.skill() != Skill.EXPLORE_WILDERNESS && !last.reason().equals("starter_tools"))
            return new Choice(Skill.EXPLORE_WILDERNESS, "recent_dependency_or_block");
        if (s.starterToolsMissing()) return new Choice(Skill.CRAFT_AND_SMELT, "starter_tools");
        if (s.sellableStock() >= 4 && s.rememberedShop()) return new Choice(Skill.SELL_AT_SHOP, "stock_and_remembered_shop");
        if (s.timber() < 16) return new Choice(Skill.CHOP_TREE, "low_timber");
        if (last != null && last.skill() == Skill.MINE_RESOURCE && last.status() == Status.SUCCESS && s.resources() >= 16)
            return new Choice(Skill.ADVANCE_CAREER, s.home() ? "paid_career_progress" : "home_progress");
        return new Choice(Skill.MINE_RESOURCE, "resource_reserve");
    }

    /** Exact JSON object, two string fields, no duplicate/extra keys, prose, coercion or unknown ids. */
    public static Optional<Choice> parse(String body) {
        if (body == null || body.length() > 1024) return Optional.empty();
        try (var reader = new JsonReader(new StringReader(body))) {
            reader.setLenient(false);
            var fields = new HashSet<String>();
            String id = null, reason = null;
            reader.beginObject();
            while (reader.hasNext()) {
                String key = reader.nextName();
                if (!fields.add(key) || reader.peek() != JsonToken.STRING) return Optional.empty();
                switch (key) {
                    case "next_skill" -> id = reader.nextString();
                    case "reason" -> reason = reader.nextString();
                    default -> { return Optional.empty(); }
                }
            }
            reader.endObject();
            if (reader.peek() != JsonToken.END_DOCUMENT || reason == null || reason.isBlank()
                    || reason.length() > 160 || reason.chars().anyMatch(Character::isISOControl)
                    || UNSAFE_REASON.matcher(reason).matches()) return Optional.empty();
            String explanation = reason;
            return SurvivalSkills.find(id).map(skill -> new Choice(skill, explanation));
        } catch (IOException | IllegalStateException | IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }
}
