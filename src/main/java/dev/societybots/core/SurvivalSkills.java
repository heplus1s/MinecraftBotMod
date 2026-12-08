package dev.societybots.core;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/** Stable, model-independent contract for the formal resident's bounded survival actions. */
public final class SurvivalSkills {
    private SurvivalSkills() {}
    public enum Skill {
        CHOP_TREE("chop_tree"), MINE_RESOURCE("mine_resource"), CRAFT_AND_SMELT("craft_and_smelt"),
        FORAGE_AND_EAT("forage_and_eat"), EXPLORE_WILDERNESS("explore_wilderness"),
        SELL_AT_SHOP("sell_at_shop"), ADVANCE_CAREER("advance_career");
        private final String id;
        Skill(String id) { this.id = id; }
        public String id() { return id; }
    }
    public enum Status { RUNNING, SUCCESS, BLOCKED, MISSING }
    /** MISSING identifies a dependency; BLOCKED identifies authority, safety, or a failed action. */
    public record Result(Skill skill, Status status, String reason, int tick) {
        public Result {
            java.util.Objects.requireNonNull(skill);
            java.util.Objects.requireNonNull(status);
            java.util.Objects.requireNonNull(reason);
        }
        public boolean terminal() { return status != Status.RUNNING; }
        public String id() { return skill.id(); }
    }
    public static List<String> ids() { return Arrays.stream(Skill.values()).map(Skill::id).toList(); }
    public static Optional<Skill> find(String id) {
        return Arrays.stream(Skill.values()).filter(skill -> skill.id().equals(id)).findFirst();
    }
}
