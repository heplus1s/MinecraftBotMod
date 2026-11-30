package dev.societybots.client;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

final class TitleScreen extends Screen {
   private static final Identifier VIEW = new Identifier("societybots", "title_view_v1");
   private static final Identifier ACTION = new Identifier("societybots", "title_action_v1");
   private static final UUID EMPTY = new UUID(0L, 0L);
   private static final List<String> OPS = List.of("申请领主", "授予领主", "申请王位", "批准王位", "提议转让王位", "提议交换王位", "同意", "拒绝", "任命首相", "解除首相", "转呈", "议和移交王位");
   private final DiplomacyScreen parent;
   private TitleScreen.View view;
   private TitleScreen.Tab tab = TitleScreen.Tab.SUBJECTS;
   private UUID selected;
   private int page;
   private int criteriaOffset;
   private boolean waiting;
   private long sent;

   private TitleScreen(DiplomacyScreen var1, TitleScreen.View var2) {
      super(Text.literal("外交 · 爵位"));
      this.parent = var1;
      this.view = var2;
   }

   static boolean available() {
      return ClientPlayNetworking.canSend(ACTION);
   }

   static void request() {
      if (available()) {
         sendPacket(0, EMPTY, EMPTY);
      }
   }

   private static void sendPacket(int var0, UUID var1, UUID var2) {
      PacketByteBuf var3 = PacketByteBufs.create();
      var3.writeUuid(var2);
      var3.writeByte(var0);
      var3.writeUuid(var1);
      ClientPlayNetworking.send(ACTION, var3);
   }

   static void open(DiplomacyScreen var0, TitleScreen.View var1) {
      if (available()) {
         TitleScreen var2 = new TitleScreen(var0, var1);
         MinecraftClient.getInstance().setScreen(var2);
         if (var1 == null) {
            var2.send(0, EMPTY);
         }
      }
   }

   static void install() {
      ClientPlayNetworking.registerGlobalReceiver(
         VIEW,
         (var0, var1, var2, var3) -> {
            try {
               UUID var4 = var2.readUuid();
               String var5 = var2.readString(16);
               String var6 = var2.readString(32);
               String var7 = var2.readString(512);
               String var8 = var2.readString(192);
               int var9 = var2.readUnsignedShort();
               int var10 = var2.readVarInt();
               if (var10 < 0 || var10 > 256 || (var9 & -4096) != 0) {
                  return;
               }

               LinkedHashMap var11 = new LinkedHashMap();

               for (int var12 = 0; var12 < var10; var12++) {
                  UUID var13 = var2.readUuid();
                  TitleScreen.Subject var14 = new TitleScreen.Subject(
                     var13, var2.readString(32), var2.readString(16), var2.readString(32), var2.readUnsignedShort()
                  );
                  if ((var14.actions() & -4096) != 0 || var11.putIfAbsent(var13, var14) != null) {
                     return;
                  }
               }

               int var18 = var2.readVarInt();
               if (var18 < 0 || var18 > 64) {
                  return;
               }

               LinkedHashMap var19 = new LinkedHashMap();

               for (int var20 = 0; var20 < var18; var20++) {
                  UUID var15 = var2.readUuid();
                  TitleScreen.Application var16 = new TitleScreen.Application(var15, var2.readString(32), var2.readString(160), var2.readUnsignedShort());
                  if ((var16.actions() & -4096) != 0 || var19.putIfAbsent(var15, var16) != null) {
                     return;
                  }
               }

               if (var2.isReadable()) {
                  return;
               }

               TitleScreen.View var21 = new TitleScreen.View(
                  var4, var5, var6, var7, var8, var9, Collections.unmodifiableMap(var11), Collections.unmodifiableMap(var19)
               );
               var0.execute(() -> {
                  if (var0.getNetworkHandler() == var1) {
                     if (var0.currentScreen instanceof TitleScreen var3x) {
                        var3x.view = var21;
                        var3x.waiting = false;
                        var3x.parent.titles(var21);
                        var3x.clearAndInit();
                     } else if (var0.currentScreen instanceof DiplomacyScreen var4x) {
                        var4x.titles(var21);
                     }
                  }
               });
            } catch (RuntimeException var17) {
            }
         }
      );
   }

   private void send(int var1, UUID var2) {
      if (!this.waiting && available() && (var1 == 0 || this.view != null && !EMPTY.equals(var2))) {
         sendPacket(var1, var2, var1 == 0 ? EMPTY : this.view.token());
         this.waiting = true;
         this.sent = System.nanoTime();
         this.clearAndInit();
      }
   }

   static String badge(String var0) {
      if (var0.isBlank()) {
         return "";
      } else {
         return var0.startsWith("[") ? var0 : "[" + var0 + "]";
      }
   }

   private int wide() {
      return Math.min(424, this.width - 12);
   }

   private int left() {
      return (this.width - this.wide()) / 2;
   }

   private int rows() {
      return Math.max(1, Math.min(7, (this.height - 168) / 21));
   }

   private List<UUID> entries() {
      if (this.view == null) {
         return List.of();
      } else {
         Set var1 = this.tab == TitleScreen.Tab.SUBJECTS ? this.view.subjects().keySet() : this.view.applications().keySet();
         return List.copyOf(var1);
      }
   }

   private void button(String var1, int var2, int var3, int var4, boolean var5, Runnable var6) {
      if (var4 >= 20) {
         ButtonWidget var7 = BotScreenUi.button(this.textRenderer, var1, "", var2, var3, var4, 18, var5, var6);
         this.addDrawableChild(var7);
      }
   }

   private void switchTab(TitleScreen.Tab var1) {
      this.tab = var1;
      this.page = 0;
      this.selected = null;
      this.criteriaOffset = 0;
      this.clearAndInit();
   }

   @Override
   public boolean mouseScrolled(double mouseX, double mouseY, double amount) {
      if (this.tab == TitleScreen.Tab.CRITERIA && this.view != null && amount != 0.0) {
         int var7 = Math.max(0, this.textRenderer.wrapLines(Text.literal(this.view.criteriaHint()), this.wide()).size() - this.criteriaRows());
         this.criteriaOffset = Math.max(0, Math.min(var7, this.criteriaOffset + (amount > 0.0 ? -1 : 1)));
         return true;
      } else {
         return super.mouseScrolled(mouseX, mouseY, amount);
      }
   }

   private int criteriaRows() {
      return Math.max(1, (this.height - 153) / 12 + 1);
   }

   private String subjectLabel(TitleScreen.Subject var1) {
      return badge(var1.title()) + var1.name() + (var1.primeMinister().isBlank() ? "" : "  ·  首相：" + var1.primeMinister());
   }

   @Override
   protected void init() {
      int var1 = this.left();
      int var2 = this.wide();
      int var3 = var2 / 5;
      this.button("主体", var1, 42, var3 - 3, this.tab != TitleScreen.Tab.SUBJECTS && !this.waiting, () -> this.switchTab(TitleScreen.Tab.SUBJECTS));
      this.button(
         "提案" + (this.view == null ? "" : " " + this.view.applications().size()),
         var1 + var3,
         42,
         var3 - 3,
         this.tab != TitleScreen.Tab.APPLICATIONS && !this.waiting,
         () -> this.switchTab(TitleScreen.Tab.APPLICATIONS)
      );
      this.button("资格", var1 + var3 * 2, 42, var3 - 3, this.tab != TitleScreen.Tab.CRITERIA && !this.waiting, () -> this.switchTab(TitleScreen.Tab.CRITERIA));
      this.button("刷新", var1 + var3 * 3, 42, var3 - 3, !this.waiting, () -> this.send(0, EMPTY));
      this.button("返回", var1 + var3 * 4, 42, var3 - 3, true, this::close);
      if (this.view != null) {
         int var5 = Math.max(89, this.height - 78);
         if (this.tab == TitleScreen.Tab.CRITERIA) {
            if (this.client != null && this.client.player != null) {
               this.actionButtons(this.view.selfActions(), this.client.player.getUuid(), var5 + 21);
            }
         } else {
            List var6 = this.entries();
            this.page = Math.min(this.page, Math.max(0, (var6.size() - 1) / this.rows()));
            int var7 = this.page * this.rows();
            int var8 = Math.min(var7 + this.rows(), var6.size());

            for (int var9 = var7; var9 < var8; var9++) {
               UUID var10 = (UUID)var6.get(var9);
               String var11 = this.tab == TitleScreen.Tab.SUBJECTS
                  ? this.subjectLabel(this.view.subjects().get(var10))
                  : this.view.applications().get(var10).from() + "  ·  " + this.view.applications().get(var10).description();
               this.button(
                  this.textRenderer.trimToWidth(var11, var2 - 14), var1, 66 + (var9 - var7) * 21, var2, !this.waiting && !var10.equals(this.selected), () -> {
                     this.selected = var10;
                     this.clearAndInit();
                  }
               );
            }

            this.button("上一页", var1, var5, 54, this.page > 0 && !this.waiting, () -> {
               this.page--;
               this.clearAndInit();
            });
            this.button("下一页", var1 + 58, var5, 54, var8 < var6.size() && !this.waiting, () -> {
               this.page++;
               this.clearAndInit();
            });
            TitleScreen.Subject var12 = this.view.subjects().get(this.selected);
            TitleScreen.Application var13 = this.view.applications().get(this.selected);
            if (this.tab == TitleScreen.Tab.SUBJECTS && var12 != null) {
               this.actionButtons(var12.actions(), var12.id(), var5 + 21);
            }

            if (this.tab == TitleScreen.Tab.APPLICATIONS && var13 != null) {
               this.actionButtons(var13.actions(), var13.id(), var5 + 21);
            }
         }
      }
   }

   private void actionButtons(int var1, UUID var2, int var3) {
      int var4 = 0;
      int var5 = this.wide() / 4;
      int var6 = this.left();

      for (int var7 = 0; var7 < OPS.size(); var7++) {
         if ((var1 & 1 << var7) != 0) {
            int var8 = var7 + 1;
            this.button(
               this.textRenderer.trimToWidth(OPS.get(var7), var5 - 9),
               var6 + var4 % 4 * var5,
               var3 + var4 / 4 * 20,
               var5 - 3,
               !this.waiting,
               () -> this.send(var8, var2)
            );
            var4++;
         }
      }
   }

   @Override
   public void tick() {
      if (this.waiting && System.nanoTime() - this.sent >= 3000000000L) {
         this.waiting = false;
         this.clearAndInit();
      }
   }

   @Override
   public void render(DrawContext context, int mouseX, int mouseY, float delta) {
      this.renderBackground(context);
      BotScreenUi.panel(context, this.left() - 4, 4, this.left() + this.wide() + 4, this.height - 5);
      context.drawCenteredTextWithShadow(this.textRenderer, this.title, this.width / 2, 9, 16777215);
      if (this.view == null) {
         context.drawTextWithShadow(this.textRenderer, this.waiting ? "正在读取爵位记录…" : "未收到爵位记录，请刷新。", this.left(), 68, 16777215);
      } else {
         String var5 = this.view.primeMinister().isBlank() ? "" : " · 首相：" + this.view.primeMinister();
         context.drawTextWithShadow(
            this.textRenderer, this.textRenderer.trimToWidth("你的身份：" + badge(this.view.selfTitle()) + var5, this.wide()), this.left(), 23, 16769199
         );
         if (!this.view.notice().isBlank()) {
            context.drawTextWithShadow(
               this.textRenderer, BotScreenUi.clipped(this.textRenderer, UiMetrics.readable(this.view.notice()), this.wide()), this.left(), this.height - 14, 15785671
            );
         }

         if (this.tab == TitleScreen.Tab.CRITERIA) {
            byte var6 = 69;
            List var7 = this.textRenderer.wrapLines(Text.literal(this.view.criteriaHint()), this.wide());
            int var8 = this.criteriaRows();
            this.criteriaOffset = Math.max(0, Math.min(Math.max(0, var7.size() - var8), this.criteriaOffset));

            for (int var9 = this.criteriaOffset; var9 < Math.min(var7.size(), this.criteriaOffset + var8); var9++) {
               context.drawTextWithShadow(this.textRenderer, (OrderedText)var7.get(var9), this.left(), var6, 16777215);
               var6 += 12;
            }

            if (var7.size() > var8) {
               context.drawTextWithShadow(this.textRenderer, Text.literal("滚轮查看更多"), this.left(), Math.max(80, this.height - 80), 13940628);
            }
         } else if (!this.view.applications().isEmpty() && this.tab == TitleScreen.Tab.APPLICATIONS && this.view.applications().containsKey(this.selected)) {
            TitleScreen.Application var10 = this.view.applications().get(this.selected);
            int var11 = Math.max(80, this.height - 108);

            for (OrderedText var12 : this.textRenderer.wrapLines(Text.literal(var10.description()), this.wide())) {
               if (var11 > this.height - 88) {
                  break;
               }

               context.drawTextWithShadow(this.textRenderer, var12, this.left(), var11, 14538944);
               var11 += 11;
            }
         }
      }

      super.render(context, mouseX, mouseY, delta);
   }

   @Override
   public void close() {
      if (this.client != null) {
         this.client.setScreen(this.parent);
      }
   }

   @Override
   public boolean shouldPause() {
      return false;
   }

   record Application(UUID id, String from, String description, int actions) {
   }

   record Subject(UUID id, String name, String title, String primeMinister, int actions) {
   }

   private static enum Tab {
      SUBJECTS,
      APPLICATIONS,
      CRITERIA;
   }

   record View(
      UUID token,
      String selfTitle,
      String primeMinister,
      String criteriaHint,
      String notice,
      int selfActions,
      Map<UUID, TitleScreen.Subject> subjects,
      Map<UUID, TitleScreen.Application> applications
   ) {
   }
}
