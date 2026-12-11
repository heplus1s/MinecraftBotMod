package dev.societybots.core;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.Optional;
import java.util.regex.Pattern;

/** Fast chat selects an inert intent; all displayed words are owned by the server. */
public final class QuickChat {
    private QuickChat() {}
    public enum Intent { SILENT, GREET, ACKNOWLEDGE, WAIT }
    private static final Pattern REPLY = Pattern.compile(
            "[ \\t\\r\\n]*\\{[ \\t\\r\\n]*\"intent\"[ \\t\\r\\n]*:[ \\t\\r\\n]*\"(SILENT|GREET|ACKNOWLEDGE|WAIT)\"[ \\t\\r\\n]*}[ \\t\\r\\n]*");
    public static JsonObject schema() {
        return JsonParser.parseString("{\"type\":\"object\",\"properties\":{\"intent\":{\"type\":\"string\","
                + "\"enum\":[\"SILENT\",\"GREET\",\"ACKNOWLEDGE\",\"WAIT\"]}},\"required\":[\"intent\"],\"additionalProperties\":false}").getAsJsonObject();
    }
    public static Optional<String> line(String raw) {
        if (raw == null || raw.length() > 256) return Optional.empty();
        var match = REPLY.matcher(raw);
        if (!match.matches()) return Optional.empty();
        return switch (Intent.valueOf(match.group(1))) {
            case SILENT -> Optional.empty();
            case GREET -> Optional.of("你好啊。");
            case ACKNOWLEDGE -> Optional.of("嗯，听到了。");
            case WAIT -> Optional.of(ChatLine.FALLBACK);
        };
    }
}
