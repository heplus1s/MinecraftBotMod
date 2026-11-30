package dev.societybots.client;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

/** Read-only, optional client view of the registered Bot selected by an administrator. */
final class StaffDetailsScreen extends Screen {
    private static final Identifier REQUEST = new Identifier("societybots", "staff_details_request_v1");
    private static final Identifier VIEW = new Identifier("societybots", "staff_details_view_v1");
    private static final List<String> FIELDS = List.of("合同身份", "雇主 / 归属", "爵位", "当前行动", "央行账户余额", "家园 / 私产");
    private final Screen parent;
    private final String name;
    private UUID pending;
    private long since;
    private List<String> values = List.of();
    private String notice = "";

    private StaffDetailsScreen(Screen parent, String name) {
        super(Text.literal("Bot 详情 · " + name));
        this.parent = parent;
        this.name = name;
    }

    static boolean available() { return ClientPlayNetworking.canSend(REQUEST); }

    static void install() {
        ClientPlayNetworking.registerGlobalReceiver(VIEW, (client, handler, packet, sender) -> {
            if (packet.readableBytes() < 22 || packet.readableBytes() > 1768) return;
            try {
                UUID id = packet.readUuid();
                List<String> fields = new ArrayList<>(FIELDS.size());
                for (String ignored : FIELDS) fields.add(packet.readString(96));
                if (packet.isReadable()) return;
                client.execute(() -> {
                    if (client.currentScreen instanceof StaffDetailsScreen screen && id.equals(screen.pending)) {
                        screen.values = List.copyOf(fields);
                        screen.pending = null;
                        screen.notice = "";
                        screen.clearAndInit();
                    }
                });
            } catch (RuntimeException ignored) {
                // A stale server or mismatched packet should not close the screen.
            }
        });
    }

    static void open(net.minecraft.client.MinecraftClient client, Screen parent, String name) {
        if (available() && client != null) {
            var screen = new StaffDetailsScreen(parent, name);
            client.setScreen(screen);
            screen.request();
        }
    }

    private UiMetrics.Frame frame() { return UiMetrics.frame(this.width, this.height, 410); }

    @Override protected void init() {
        var f = frame();
        addDrawableChild(BotScreenUi.button(this.textRenderer, "刷新", "重新读取这个 Bot 的当前状况。",
                f.left() + 8, f.footer(), 63, 19, this.pending == null && available(), this::request));
        addDrawableChild(BotScreenUi.button(this.textRenderer, "返回", "", f.right() - 70, f.footer(),
                62, 19, true, this::close));
    }

    private void request() {
        if (this.pending != null || !available()) return;
        this.pending = UUID.randomUUID();
        this.since = System.nanoTime();
        this.notice = "正在读取服务器…";
        var data = PacketByteBufs.create();
        data.writeUuid(this.pending);
        data.writeString(this.name, 16);
        ClientPlayNetworking.send(REQUEST, data);
        clearAndInit();
    }

    @Override public void tick() {
        if (this.pending != null && System.nanoTime() - this.since > 8_000_000_000L) {
            this.pending = null;
            this.notice = "未收到回复；可刷新或确认管理员权限。";
            this.values = List.of();
            clearAndInit();
        }
    }

    @Override public void render(DrawContext context, int x, int y, float delta) {
        renderBackground(context);
        var f = frame();
        BotScreenUi.panel(context, f.left(), 5, f.right(), this.height - 6);
        BotScreenUi.title(context, this.textRenderer, this.title, f, 14);
        int left = f.left() + 8, wide = f.width() - 16;
        BotScreenUi.label(context, this.textRenderer, "管理员只读 · 不改变账户、领地或当前任务", left, 32, wide, BotScreenUi.MUTED);
        String hovered = null;
        for (int row = 0; row < this.values.size(); row++) {
            int top = 48 + 23 * row;
            boolean over = x >= left && x < left + wide && y >= top && y < top + 20;
            BotScreenUi.card(context, left, top, wide, 20, over);
            BotScreenUi.label(context, this.textRenderer, FIELDS.get(row), left + 5, top + 6, 86, BotScreenUi.MUTED);
            String value = this.values.get(row);
            int usable = wide - 99;
            BotScreenUi.label(context, this.textRenderer, value, left + 93, top + 6, usable, BotScreenUi.TEXT);
            if (over && this.textRenderer.getWidth(UiMetrics.readable(value)) > usable) hovered = value;
        }
        if (!this.notice.isBlank())
            BotScreenUi.label(context, this.textRenderer, this.notice, left, f.footer() - 16, wide, BotScreenUi.ACCENT);
        super.render(context, x, y, delta);
        if (hovered != null) context.drawTooltip(this.textRenderer, Text.literal(UiMetrics.readable(hovered)), x, y);
    }

    @Override public void close() { if (this.client != null) this.client.setScreen(this.parent); }

    @Override public boolean shouldPause() { return false; }
}
