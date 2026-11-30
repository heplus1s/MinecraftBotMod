package dev.societybots.client;

import java.util.Map;
import java.util.regex.Pattern;

/** GUI-space layout and labels, independent of the game renderer and packet format. */
final class UiMetrics {
    private static final Pattern UUID = Pattern.compile("(?i)(?<![a-f0-9])[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}(?![a-f0-9])");
    private static final Pattern ENUM = Pattern.compile("(?<![A-Za-z0-9_])[A-Z][A-Z0-9_]+(?![A-Za-z0-9_])");
    private static final Map<String, String> LABELS = Map.ofEntries(
            Map.entry("FREE", "独立"), Map.entry("INDEPENDENT", "独立"),
            Map.entry("FREE_CIVILIAN", "自由民"), Map.entry("WAGED", "受雇"),
            Map.entry("BUYOUT", "买断"), Map.entry("IDLE", "空闲"), Map.entry("ACTIVE", "进行中"),
            Map.entry("OWNED", "已有归属"), Map.entry("DESERTER", "逃亡者"), Map.entry("BANDIT", "强盗"),
            Map.entry("CAPTURED", "已被俘"), Map.entry("DEAD", "已死亡"),
            Map.entry("WORKER", "工人"), Map.entry("GUARD", "卫兵"),
            Map.entry("LORD", "领主"), Map.entry("KING", "国王"), Map.entry("CHANCELLOR", "首相"),
            Map.entry("ALLY", "盟友"), Map.entry("ALLIED", "同盟"), Map.entry("NEUTRAL", "中立"),
            Map.entry("ENEMY", "敌对"), Map.entry("HOSTILE", "敌对"), Map.entry("OCCUPIED", "被军事占领"),
            Map.entry("SOLDIER", "卫兵"), Map.entry("CHARGING", "进攻中"), Map.entry("RETREATING", "撤退中"),
            Map.entry("HOME", "归家"), Map.entry("GATHER", "采集"), Map.entry("MINE", "采矿"),
            Map.entry("CHOP", "伐木"), Map.entry("DELIVERY", "运送物资"), Map.entry("SETTLED", "已结清"),
            Map.entry("FARMING", "耕作"), Map.entry("HAULING", "运输"), Map.entry("FISHING", "垂钓"),
            Map.entry("BUILDING", "建设中"), Map.entry("WAITING", "等待"), Map.entry("DONE", "已完成"),
            Map.entry("PENDING", "待处理"), Map.entry("BLOCKED", "受阻"), Map.entry("PAUSED", "已暂停"),
            Map.entry("FAILED", "未完成"), Map.entry("CANCELLED", "已取消"), Map.entry("RUNNING", "进行中"),
            Map.entry("WAITING_FOOD", "等待补给"), Map.entry("WORKING", "工作中"),
            Map.entry("FARM", "种植"), Map.entry("HAUL", "搬运"), Map.entry("REST", "休息"),
            Map.entry("ATTACK", "进攻"), Map.entry("DEFEND", "防守"));

    private UiMetrics() {}

    record Frame(int left, int width, int footer) {
        int right() { return left + width; }
        boolean inList(double x, double y, int top) {
            return x >= left && x < right() && y >= top && y < footer;
        }
    }

    static Frame frame(int width, int height, int maximum) {
        int panel = Math.max(1, Math.min(Math.max(1, maximum), width - 12));
        return new Frame(Math.max(0, (width - panel) / 2), panel, Math.max(0, height - 28));
    }

    static int visibleRows(int top, int exclusiveBottom, int stride, int height, int cap) {
        return Math.min(Math.max(0, cap), Math.max(0, 1 + Math.floorDiv(exclusiveBottom - top - height, Math.max(1, stride))));
    }

    static int lastPage(int entries, int perPage) {
        return entries > 0 ? (entries - 1) / Math.max(1, perPage) : 0;
    }

    static int tabColumns(int available, int count, int desiredWidth) {
        return Math.max(1, Math.min(count, available / Math.max(1, desiredWidth)));
    }

    static String readable(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String withoutIds = UUID.matcher(raw).replaceAll("未命名对象");
        return ENUM.matcher(withoutIds).replaceAll(match -> LABELS.getOrDefault(match.group(), match.group()));
    }
}
