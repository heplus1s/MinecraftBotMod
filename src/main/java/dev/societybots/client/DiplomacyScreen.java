package dev.societybots.client;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

final class DiplomacyScreen extends Screen {
   private static final Identifier VIEW = new Identifier("societybots", "diplomacy_view_v1");
   private static final Identifier ACTION = new Identifier("societybots", "diplomacy_action_v1");
   private static final UUID EMPTY = new UUID(0L, 0L);
   private static final List<String> OPS = List.of("结盟", "解盟", "宣战", "停战", "邀请效忠", "申请效忠", "解除效忠");
   private final Screen parent;
   private DiplomacyScreen.View view;
   private TitleScreen.View titles;
   private UUID selected;
   private boolean inbox;
   private boolean waiting;
   private int page;
   private long sent;

   private DiplomacyScreen(Screen var1) {
      super(Text.literal("外交"));
      this.parent = var1;
   }

   static boolean available() {
      return ClientPlayNetworking.canSend(ACTION);
   }

   static void open(Screen var0) {
      MinecraftClient var1 = MinecraftClient.getInstance();
      if (available()) {
         DiplomacyScreen var2 = new DiplomacyScreen(var0);
         var1.setScreen(var2);
         var2.send(0, EMPTY);
         TitleScreen.request();
      }
   }

   static void install() {
      TitleScreen.install();
      ClientPlayNetworking.registerGlobalReceiver(VIEW, (var0, var1, var2, var3) -> {
         try {
            UUID var4 = var2.readUuid();
            String var5 = var2.readString(384);
            String var6 = var2.readString(192);
            int var7 = var2.readVarInt();
            if (var7 < 0 || var7 > 256) {
               return;
            }

            ArrayList var8 = new ArrayList(var7);

            for (int var9 = 0; var9 < var7; var9++) {
               var8.add(new DiplomacyScreen.Target(var2.readUuid(), var2.readString(32), var2.readString(24), var2.readUnsignedByte()));
            }

            int var13 = var2.readVarInt();
            if (var13 < 0 || var13 > 64) {
               return;
            }

            ArrayList var10 = new ArrayList(var13);

            for (int var11 = 0; var11 < var13; var11++) {
               var10.add(new DiplomacyScreen.Proposal(var2.readUuid(), var2.readString(32), var2.readString(24)));
            }

            if (var2.isReadable()) {
               return;
            }

            DiplomacyScreen.View var14 = new DiplomacyScreen.View(var4, var5, var6, List.copyOf(var8), List.copyOf(var10));
            var0.execute(() -> {
               if (var0.currentScreen instanceof DiplomacyScreen var2x) {
                  var2x.view = var14;
                  var2x.waiting = false;
                  var2x.clearAndInit();
               }
            });
         } catch (RuntimeException var12) {
         }
      });
   }

   void titles(TitleScreen.View var1) {
      this.titles = var1;
      if (this.client != null && this.client.currentScreen == this) {
         this.clearAndInit();
      }
   }

   private void send(int var1, UUID var2) {
      if (available() && !this.waiting && (var1 == 0 || this.view != null)) {
         PacketByteBuf var3 = PacketByteBufs.create();
         var3.writeUuid(var1 == 0 ? EMPTY : this.view.token());
         var3.writeByte(var1);
         var3.writeUuid(var2);
         ClientPlayNetworking.send(ACTION, var3);
         this.waiting = true;
         this.sent = System.nanoTime();
         this.clearAndInit();
      }
   }

   private int rows() {
      return Math.max(1, Math.min(8, (this.height - 126) / 21));
   }

   private int wide() {
      return Math.min(424, this.width - 12);
   }

   private int left() {
      return (this.width - this.wide()) / 2;
   }

   private void button(String var1, int var2, int var3, int var4, boolean var5, Runnable var6) {
      if (var4 >= 12) {
         ButtonWidget var7 = BotScreenUi.button(this.textRenderer, var1, "", var2, var3, var4, 18, var5, var6);
         this.addDrawableChild(var7);
      }
   }

   @Override
   protected void init() {
      int var1 = this.left();
      int var2 = this.wide();
      int cell = var2 / 5;
      this.button("外交主体", var1, 42, cell - 3, this.inbox && !this.waiting, () -> this.tab(false));
      this.button("待处理" + (this.view == null ? "" : " " + this.view.proposals().size()), var1 + cell, 42, cell - 3, !this.inbox && !this.waiting, () -> this.tab(true));
      if (TitleScreen.available()) this.button("爵位", var1 + 2 * cell, 42, cell - 3, !this.waiting, () -> TitleScreen.open(this, this.titles));
      this.button("刷新", var1 + 3 * cell, 42, cell - 3, !this.waiting, () -> {
         this.send(0, EMPTY);
         TitleScreen.request();
      });
      this.button("返回", var1 + 4 * cell, 42, cell - 3, true, this::close);
      if (this.view != null) {
         int var4 = this.inbox ? this.view.proposals().size() : this.view.targets().size();
         this.page = Math.min(this.page, Math.max(0, (var4 - 1) / this.rows()));
         int var5 = this.page * this.rows();
         int var6 = Math.min(var5 + this.rows(), var4);

         for (int var7 = var5; var7 < var6; var7++) {
            int var8 = 66 + (var7 - var5) * 21;
            if (this.inbox) {
               DiplomacyScreen.Proposal var9 = this.view.proposals().get(var7);
               this.button("同意", var1 + var2 - 110, var8, 52, !this.waiting, () -> this.send(8, var9.id()));
               this.button("拒绝", var1 + var2 - 55, var8, 52, !this.waiting, () -> this.send(9, var9.id()));
            } else {
               DiplomacyScreen.Target var16 = this.view.targets().get(var7);
               TitleScreen.Subject var10 = this.titles == null ? null : this.titles.subjects().get(var16.id());
               String var11 = var10 == null ? "" : TitleScreen.badge(var10.title());
               String var12 = var10 != null && !var10.primeMinister().isEmpty() ? "  ·  首相：" + var10.primeMinister() : "";
               String var13 = var11 + var16.name() + "  ·  " + var16.relation() + var12;
               this.button(var13, var1, var8, var2, !this.waiting && !var16.id().equals(this.selected), () -> {
                  this.selected = var16.id();
                  this.clearAndInit();
               });
            }
         }

         int var14 = Math.max(91, this.height - 58);
         this.button("上一页", var1, var14, 54, this.page > 0 && !this.waiting, () -> {
            this.page--;
            this.clearAndInit();
         });
         this.button("下一页", var1 + 58, var14, 54, var6 < var4 && !this.waiting, () -> {
            this.page++;
            this.clearAndInit();
         });
         if (!this.inbox && this.selected != null) {
            DiplomacyScreen.Target var15 = this.view.targets().stream().filter(var1x -> var1x.id().equals(this.selected)).findFirst().orElse(null);
            if (var15 != null) {
               int var17 = 0;

               for (int var18 = 0; var18 < OPS.size(); var18++) {
                  if ((var15.actions() & 1 << var18) != 0) {
                     int var19 = var18 + 1;
                     int var20 = var2 / 7;
                     this.button(OPS.get(var18), var1 + var17++ * var20, var14 + 21, var20 - 2, !this.waiting, () -> this.send(var19, var15.id()));
                  }
               }
            }
         }
      }
   }

   private void tab(boolean var1) {
      this.inbox = var1;
      this.page = 0;
      this.selected = null;
      this.clearAndInit();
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
      if (this.view != null) {
         String var5 = this.titles == null ? "" : TitleScreen.badge(this.titles.selfTitle());
         String var6 = this.titles != null && !this.titles.primeMinister().isEmpty() ? "  ·  首相：" + this.titles.primeMinister() : "";
         context.drawTextWithShadow(this.textRenderer, BotScreenUi.clipped(this.textRenderer, UiMetrics.readable(var5 + this.view.summary() + var6), this.wide()), this.left(), 22, 16769199);
         if (!this.view.notice().isEmpty()) {
            context.drawTextWithShadow(
               this.textRenderer, BotScreenUi.clipped(this.textRenderer, UiMetrics.readable(this.view.notice()), this.wide()), this.left(), this.height - 14, 15785671
            );
         }

         if (this.inbox) {
            int var7 = this.page * this.rows();

            for (int var8 = var7; var8 < Math.min(var7 + this.rows(), this.view.proposals().size()); var8++) {
               DiplomacyScreen.Proposal var9 = this.view.proposals().get(var8);
               context.drawTextWithShadow(
                  this.textRenderer,
                  BotScreenUi.clipped(this.textRenderer, UiMetrics.readable(var9.from() + " · " + var9.description()), this.wide() - 118),
                  this.left() + 2,
                  70 + (var8 - var7) * 21,
                  16777215
               );
            }
         }
      } else {
         context.drawTextWithShadow(this.textRenderer, this.waiting ? "正在读取外交记录…" : "未收到外交列表，请刷新。", this.left(), 66, 16777215);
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

   private record Proposal(UUID id, String from, String description) {
   }

   private record Target(UUID id, String name, String relation, int actions) {
   }

   private record View(UUID token, String summary, String notice, List<DiplomacyScreen.Target> targets, List<DiplomacyScreen.Proposal> proposals) {
   }
}
