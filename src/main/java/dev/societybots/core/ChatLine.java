package dev.societybots.core;

import java.util.Optional;

/** The chat adapter accepts only the final, short role line. */
public final class ChatLine {
    private ChatLine() {}
    public static final String FALLBACK = "我在这儿，等会儿再聊。";
    public static Optional<String> clean(String raw) {
        if (raw == null || raw.length() > 120) return Optional.empty();
        var line=raw.strip();
        if (line.isEmpty() || line.matches("(?s).*[\\p{Cc}\\p{Cf}<>§`].*")
                || line.matches("(?is).*(首先|用户说|当前点名|近期公开聊天|作为.*居民|我需要|提示词|推理过程|\\b(system|assistant|prompt|thinking)\\b).*"))
            return Optional.empty();
        return Optional.of(line);
    }
    public static Optional<String> cleanIdle(String raw) {
        return clean(raw).filter(line->!line.matches(
                "(?is).*(正在探索|探索新|挖到|挖出|采到了|采完|采了|矿镐|(?:正在|刚刚|已经|完成了|刚)(?:去|在|了|过)?(?:采矿|挖矿|探险|运输|送货|建造|施工|交易|转账|审批)).*"));
    }
}
