package dev.societybots.client;

import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.tooltip.Tooltip;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

/** Paints only optional client Screens; does not participate in login or protocol negotiation. */
final class BotScreenUi {
    static final int TEXT = 0xFFF2F6;
    static final int MUTED = 0xA9B8D4;
    static final int ACCENT = 0x8FE3CF;

    private BotScreenUi() {}

    static void panel(DrawContext context, int left, int top, int right, int bottom) {
        if (right <= left + 2 || bottom <= top + 2) return;
        context.fill(left, top, right, bottom, 0xFF41546A);
        context.fill(left + 1, top + 1, right - 1, bottom - 1, 0xEB111B2C);
        context.fill(left + 1, top + 1, right - 1, Math.min(top + 24, bottom - 1), 0xE9223048);
        context.fill(left + 1, top + 1, Math.min(left + 4, right - 1), Math.min(top + 24, bottom - 1), 0xFF71C9B7);
    }

    static void card(DrawContext context, int x, int y, int width, int height, boolean selected) {
        if (width < 3 || height < 3) return;
        context.fill(x, y, x + width, y + height, selected ? 0xFF5AABAA : 0xFF32435A);
        context.fill(x + 1, y + 1, x + width - 1, y + height - 1, selected ? 0xED254453 : 0xE918263A);
    }

    static void label(DrawContext context, TextRenderer font, String text, int x, int y, int limit, int color) {
        if (limit > 0) context.drawTextWithShadow(font, clipped(font, UiMetrics.readable(text), limit), x, y, color);
    }

    static void title(DrawContext context, TextRenderer font, Text title, UiMetrics.Frame frame, int y) {
        label(context, font, title.getString(), frame.left() + 9, y, frame.width() - 18, TEXT);
    }

    static String clipped(TextRenderer font, String label, int max) {
        if (max <= 0) return "";
        if (font.getWidth(label) <= max) return label;
        String end = "…";
        return font.getWidth(end) <= max ? font.trimToWidth(label, max - font.getWidth(end)) + end : "";
    }

    static ButtonWidget button(TextRenderer font, String label, String tooltip, int x, int y, int width, int height, boolean active, Runnable action) {
        String full = UiMetrics.readable(label);
        String shown = clipped(font, full, Math.max(0, width - 8));
        if (!shown.equals(full)) tooltip = tooltip == null || tooltip.isBlank() ? full : full + " · " + tooltip;
        var builder = ButtonWidget.builder(Text.literal(shown), ignored -> action.run()).dimensions(x, y, width, height);
        if (tooltip != null && !tooltip.isBlank()) builder.tooltip(Tooltip.of(Text.literal(UiMetrics.readable(tooltip))));
        ButtonWidget button = builder.build();
        button.active = active;
        return button;
    }
}
