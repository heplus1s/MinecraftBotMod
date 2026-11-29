package dev.societybots.core;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** Whitelist for crop task variants; blank selects any of the implemented crops. */
public final class FarmingPolicy {
    public enum Crop { WHEAT, CARROT, POTATO, BEETROOT }
    public enum Mode { FULL, TILL, SOW, HARVEST }
    public record Intent(Mode mode,List<Crop> crops) {
        public Intent { crops=List.copyOf(crops); }
    }
    private static final List<Crop> ALL = List.of(Crop.values());

    private FarmingPolicy() {}

    public static List<Crop> crops(String variant) {
        return switch (variant == null ? "" : variant.strip().toLowerCase(Locale.ROOT)) {
            case "", "auto", "自动" -> ALL;
            case "wheat", "小麦" -> List.of(Crop.WHEAT);
            case "carrot", "carrots", "胡萝卜" -> List.of(Crop.CARROT);
            case "potato", "potatoes", "土豆", "马铃薯" -> List.of(Crop.POTATO);
            case "beetroot", "beetroots", "甜菜", "甜菜根" -> List.of(Crop.BEETROOT);
            default -> List.of();
        };
    }

    /** Existing crop names retain their full-cycle behavior; an explicit operation does only that operation. */
    public static Optional<Intent> parse(String variant) {
        String value=variant==null?"":variant.strip().toLowerCase(Locale.ROOT).replace('：',':');
        if(List.of("开垦","耕地","翻地","till").contains(value)) return Optional.of(new Intent(Mode.TILL,List.of()));
        var parts=value.split(":",2);
        Mode mode=Mode.FULL;
        String crop=parts[0];
        if(parts.length==2) {
            mode=switch(parts[0]) {
                case "播种","sow","plant" -> Mode.SOW;
                case "收割","harvest" -> Mode.HARVEST;
                default -> null;
            };
            if(mode==null) return Optional.empty();
            crop=parts[1];
        } else if(List.of("播种","sow","plant").contains(value)) {
            mode=Mode.SOW; crop="";
        } else if(List.of("收割","harvest").contains(value)) {
            mode=Mode.HARVEST; crop="";
        }
        var choices=crops(crop);
        return choices.isEmpty()?Optional.empty():Optional.of(new Intent(mode,choices));
    }

    /** A merge with untracked loot may increase this entity's stack; never collect it on old authorization. */
    public static boolean remainsTracked(int observedCount, int currentCount) {
        return observedCount > 0 && currentCount > 0 && currentCount <= observedCount;
    }
}
