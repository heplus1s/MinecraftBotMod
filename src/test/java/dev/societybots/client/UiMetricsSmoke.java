package dev.societybots.client;

/** Standalone client-layout smoke check; run with the two Java sources only. */
public final class UiMetricsSmoke {
    public static void main(String[] args) {
        for (int[] window : new int[][] {{1280,720},{1920,1080},{1366,768},{2560,1440},{320,240}}) {
            for (int requested = 1; requested <= 4; requested++) {
                int actual = 1;
                while (actual < requested && window[0] / (actual + 1) >= 320 && window[1] / (actual + 1) >= 240) ++actual;
                int w = (window[0] + actual - 1) / actual, h = (window[1] + actual - 1) / actual;
                var frame = UiMetrics.frame(w, h, 420);
                check(frame.left() >= 0 && frame.right() <= w && frame.footer() + 19 < h, "manager frame");
                int visible = UiMetrics.visibleRows(72, frame.footer() - 20, 23, 19, 8);
                check(visible > 0 && 72 + (visible - 1) * 23 + 19 <= frame.footer() - 20, "manager content");
                check(159 + 19 < frame.footer() - 16, "light form and receipt");
                int available = Math.min(402, w - 12) - 10;
                int cols = UiMetrics.tabColumns(available, 9, 52);
                int shift = 21 * (8 / cols);
                check(shift <= 21 && 29 + shift + 19 < 56 + shift, "tab grid");
                int rows = UiMetrics.visibleRows(95 + shift, h - 30, 19, 17, 12);
                check(rows >= 2 && 95 + shift + (rows - 1) * 19 + 17 <= h - 30, "staff list content");
            }
        }
        check(UiMetrics.lastPage(49, 8) == 6 && UiMetrics.lastPage(0, 0) == 0, "paging");
        check(UiMetrics.readable("FREE_CIVILIAN · WAGED · IDLE · ALLIED").equals("自由民 · 受雇 · 空闲 · 同盟"), "status labels");
        check(UiMetrics.readable("首相: 44aaefeb-d1f2-43d1-abb9-66d77df26dd0").equals("首相: 未命名对象"), "UUID labels");
        System.out.println("UiMetricsSmoke passed: GUI scales 1..4, bounds, paging and Chinese labels");
    }

    private static void check(boolean value, String label) {
        if (!value) throw new AssertionError(label);
    }
}
