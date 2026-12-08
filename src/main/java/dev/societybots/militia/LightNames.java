package dev.societybots.militia;

import java.util.*;

/** Stable natural two-character names; identifiers never appear in player-facing names. */
public final class LightNames {
    private static final String SURNAMES = "林周陈沈陆苏顾许梁唐李王张刘赵孙吴郑冯蒋韩杨朱秦何吕施孔曹严华金魏陶姜谢邹柏水窦章云潘葛范彭郎鲁韦马苗方俞任袁柳史唐罗宋夏叶杜程徐高温石田丁胡孟白江黎钟邵汪姚廖";
    private static final String GIVEN = "川禾木青岩明远安石枫宁山海云松竹平秋原泉舟林河清阳辰风雨星言冬春南北";
    private static final List<String> LIBRARY;
    static {
        var names = new LinkedHashSet<String>();
        SURNAMES.codePoints().forEach(s -> GIVEN.codePoints().filter(g -> g != s)
                .forEach(g -> names.add(new String(Character.toChars(s)) + new String(Character.toChars(g)))));
        LIBRARY = List.copyOf(names);
    }
    private LightNames() {}
    public static List<String> library() { return LIBRARY; }
    public static boolean valid(String name) { return name != null && LIBRARY.contains(name); }
    public static String legacy(UUID id) { return LIBRARY.get(Math.floorMod(id.hashCode(), LIBRARY.size())); }
    public static String unused(UUID id, Collection<String> occupied) {
        var used = new HashSet<>(occupied);
        int start = Math.floorMod(id.hashCode(), LIBRARY.size());
        for (int i = 0; i < LIBRARY.size(); i++) {
            String name = LIBRARY.get((start + i) % LIBRARY.size());
            if (!used.contains(name)) return name;
        }
        return legacy(id);
    }
    public static String display(String name, LightUnitRecord.Status status, LightUnitLedger.Kind kind) {
        String prefix = switch (status) {
            case FREE_CIVILIAN -> "自由民";
            case OWNED -> kind == LightUnitLedger.Kind.SOLDIER ? "领地卫兵" : "轻量工人";
            case DESERTER -> "逃兵";
            case BANDIT -> "流寇";
            case CAPTURED -> "俘虏";
            case DEAD -> "亡者";
        };
        return prefix + "·" + name;
    }
    public static String relic(String name) { return name + "的遗物"; }
    public record ChatCandidate(UUID id, String name, boolean authorized) {}
    public record ChatSelection(boolean addressed, UUID unit) {}

    /** A spoken name wins over the panel selection; an ambiguous/unowned name never falls back. */
    public static ChatSelection selectForChat(String text, List<ChatCandidate> nearby, UUID selected) {
        var named = nearby.stream().filter(unit -> addressedBody(text, unit.name()).isPresent()).toList();
        if (named.isEmpty()) return new ChatSelection(false, selected);
        var owned = named.stream().filter(ChatCandidate::authorized).toList();
        return new ChatSelection(true, owned.size() == 1 ? owned.get(0).id() : null);
    }

    /** Match a leading personal name, optionally with its displayed identity prefix. */
    public static Optional<String> addressedBody(String text, String name) {
        String body = text.strip().replaceFirst("^@", "");
        body = body.replaceFirst("^(?:自由民|轻量工人|领地工人|领地卫兵|工人)·", "");
        if (!body.startsWith(name)) return Optional.empty();
        return Optional.of(body.substring(name.length()).replaceFirst("^[\\s,，:：!！、。]+", ""));
    }
}
