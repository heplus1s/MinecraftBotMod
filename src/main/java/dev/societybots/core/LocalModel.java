package dev.societybots.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/** Loopback-only, opt-in dual model configuration and proposal protocols. */
public record LocalModel(boolean chat, boolean plan, boolean publicContext,
                         Settings fastModel, Settings plannerModel, int port) {
    public enum Brain { FAST, PLANNER }
    public record Settings(String tag, int timeoutMs, int numCtx, boolean think) {
        public Settings {
            if (tag == null || tag.length() > 96 || !TAG.matcher(tag).matches() || CLOUD.matcher(tag).find())
                throw new IllegalArgumentException("expected a local Ollama model tag");
            if (timeoutMs < 1 || timeoutMs > 120000 || numCtx < 1 || numCtx > 131072)
                throw new IllegalArgumentException("invalid local model timeout or context");
        }
        public Duration timeout() { return Duration.ofMillis(timeoutMs); }
    }
    private static final Pattern TAG = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_.-]*(?::[A-Za-z0-9][A-Za-z0-9_.-]*)?");
    private static final Pattern CLOUD = Pattern.compile("(?i)(?:^|[-_.:])cloud(?:$|[-_.:])");
    private static final Pattern PROPOSAL = Pattern.compile(
            "[ \\t\\r\\n]*\\{[ \\t\\r\\n]*\"goal\"[ \\t\\r\\n]*:[ \\t\\r\\n]*\"(MINE|UNLOAD|STOP)\"[ \\t\\r\\n]*\\}[ \\t\\r\\n]*");

    public LocalModel {
        if (fastModel == null || plannerModel == null || fastModel.think())
            throw new IllegalArgumentException("fast model must disable thinking");
        if (port < 1 || port > 65535) throw new IllegalArgumentException("expected a loopback port between 1 and 65535");
        publicContext = chat && publicContext;
    }
    /** Legacy constructor and accessor keep single-tag integrations on fast. */
    public LocalModel(boolean chat, boolean plan, boolean publicContext, String tag, int port) {
        this(chat, plan, publicContext, new Settings(tag, 6000, 8192, false), defaultPlanner(), port);
    }
    public String tag() { return fastModel.tag(); }
    public Settings settings(Brain brain) { return switch (brain) { case FAST -> fastModel; case PLANNER -> plannerModel; }; }
    private static Settings defaultPlanner() { return new Settings("qwen3.8:27b", 45000, 16384, true); }
    public static LocalModel from(Map<String,String> env) {
        if (!"1".equals(env.get("SOCIETYBOTS_OLLAMA"))) return disabled();
        var fast = new Settings(env.getOrDefault("SOCIETYBOTS_OLLAMA_FAST_MODEL",
                env.getOrDefault("SOCIETYBOTS_OLLAMA_MODEL", "qwen3:30b-a3b")),
                number(env, "FAST_TIMEOUT_MS", 6000), number(env, "FAST_NUM_CTX", 8192), false);
        String think = env.getOrDefault("SOCIETYBOTS_OLLAMA_PLANNER_THINK", "1");
        if (!think.equals("0") && !think.equals("1")) throw new IllegalArgumentException("invalid planner think flag");
        var planner = new Settings(env.getOrDefault("SOCIETYBOTS_OLLAMA_PLANNER_MODEL", "qwen3.8:27b"),
                number(env, "PLANNER_TIMEOUT_MS", 45000), number(env, "PLANNER_NUM_CTX", 16384), think.equals("1"));
        return new LocalModel("1".equals(env.getOrDefault("SOCIETYBOTS_OLLAMA_CHAT", "1")),
                "1".equals(env.getOrDefault("SOCIETYBOTS_OLLAMA_PLAN", "1")),
                "1".equals(env.get("SOCIETYBOTS_OLLAMA_PUBLIC_CONTEXT")), fast, planner, number(env, "PORT", 11434));
    }
    private static int number(Map<String,String> env, String key, int fallback) {
        String raw = env.getOrDefault("SOCIETYBOTS_OLLAMA_" + key, Integer.toString(fallback));
        if (!raw.matches("[0-9]{1,6}")) throw new IllegalArgumentException("invalid local model " + key);
        return Integer.parseInt(raw);
    }
    public static LocalModel disabled() { return new LocalModel(false, false, false, "qwen3:30b-a3b", 11434); }

    public JsonObject request(Brain brain, int tokens) {
        var settings = settings(brain);
        var options = new JsonObject();
        options.addProperty("num_ctx", settings.numCtx());
        options.addProperty("num_predict", tokens);
        var body = new JsonObject();
        body.addProperty("model", settings.tag());
        body.addProperty("stream", false);
        // Ollama's chat API uses a top-level think flag, separate from sampling options.
        body.addProperty("think", settings.think());
        body.add("options", options);
        body.add("messages", new JsonArray());
        return body;
    }
    public static JsonObject goalSchema() {
        return JsonParser.parseString("{\"type\":\"object\",\"properties\":{\"goal\":{\"type\":\"string\","
                + "\"enum\":[\"MINE\",\"UNLOAD\",\"STOP\"]}},\"required\":[\"goal\"],\"additionalProperties\":false}").getAsJsonObject();
    }
    public static Optional<PlanGate.Goal> proposal(String body) {
        if (body == null || body.length() > 1024) return Optional.empty();
        var match = PROPOSAL.matcher(body);
        return match.matches() ? Optional.of(PlanGate.Goal.valueOf(match.group(1))) : Optional.empty();
    }
}
