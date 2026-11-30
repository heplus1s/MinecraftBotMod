package dev.societybots.client;

import dev.societybots.militia.WorkerNetwork;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.text.Text;

final class WorkerClient {
   private static Screen pendingParent;
   private static final String[] ECONOMY = new String[]{"查看工资授权", "查看出售条款", "查看购买条款", "撤下出售挂牌", "查看遣散条款", "查看招安报价", "查看俘虏收编"};

   private WorkerClient() {
   }

   static void install() {
      ClientPlayNetworking.registerGlobalReceiver(
         WorkerNetwork.VIEW,
         (var0, var1, var2, var3) -> {
            WorkerClient.View var4;
            try {
               var4 = new WorkerClient.View(
                  var2.readUuid(),
                  var2.readBoolean(),
                  var2.readBoolean(),
                  var2.readBoolean(),
                  var2.readBoolean(),
                  var2.readBoolean(),
                  var2.readBoolean(),
                  var2.readUnsignedByte(),
                  var2.readUnsignedByte(),
                  var2.readString(512),
                  var2.readString(512)
               );
               if (var2.isReadable() || var4.preview() != 0 && (var4.preview() < 8 || var4.preview() > 14)) {
                  return;
               }
            } catch (RuntimeException var5) {
               return;
            }

            var0.execute(() -> {
               if (var0.getNetworkHandler() == var1) {
                  if (var0.currentScreen instanceof WorkerClient.WorkersScreen var3x) {
                     var0.setScreen(new WorkerClient.WorkersScreen(var4, var3x.parent, var3x.economy));
                  } else if (var4.fromUnit() && var0.currentScreen == null) {
                     pendingParent = null;
                     var0.setScreen(new WorkerClient.WorkersScreen(var4, null, !var4.owned()));
                  } else if (!var4.fromUnit() && pendingParent != null && var0.currentScreen == pendingParent) {
                     Screen var4x = pendingParent;
                     pendingParent = null;
                     var0.setScreen(new WorkerClient.WorkersScreen(var4, var4x, var4.selected() && !var4.owned()));
                  }
               }
            });
         }
      );
   }

   static boolean available() {
      return ClientPlayNetworking.canSend(WorkerNetwork.PANEL);
   }

   static void open(Screen var0) {
      if (available()) {
         pendingParent = var0;
         ClientPlayNetworking.send(WorkerNetwork.PANEL, PacketByteBufs.create());
      }
   }

   private record View(
      UUID token,
      boolean fromUnit,
      boolean op,
      boolean selected,
      boolean owned,
      boolean source,
      boolean target,
      int actions,
      int preview,
      String terms,
      String notice
   ) {
   }

   private static final class WorkersScreen extends Screen {
      private final WorkerClient.View view;
      private final Screen parent;
      private boolean economy;
      private boolean waiting;

      WorkersScreen(WorkerClient.View var1, Screen var2, boolean var3) {
         super(Text.literal("BotMod · 轻量单位"));
         this.view = var1;
         this.parent = var2;
         this.economy = var3;
      }

      @Override
      protected void init() {
         int var1 = Math.min(340, this.width - 16);
         int var2 = (this.width - var1) / 2;
         int var3 = (var1 - 6) / 2;
         this.button("工作与食物", () -> this.switchPage(false), var2, 34, var3, this.economy);
         this.button("工资与买卖", () -> this.switchPage(true), var2 + var3 + 6, 34, var3, !this.economy);
         byte var4 = 77;
         if (this.economy) {
            for (int var5 = 0; var5 < WorkerClient.ECONOMY.length; var5++) {
               int var6 = var5;
               this.button(
                  WorkerClient.ECONOMY[var5],
                  () -> this.action(8 + var6),
                  var2 + var5 % 2 * (var3 + 6),
                  var4 + var5 / 2 * 24,
                  var3,
                  (this.view.actions() & 1 << var5) != 0
               );
            }

            if (this.view.preview() != 0) {
               String var7 = switch (this.view.preview()) {
                  case 8 -> "授权工资";
                  case 9 -> "确认挂牌";
                  case 10 -> "确认购买";
                  case 11 -> "确认撤下";
                  case 12 -> "确认遣散";
                  case 13 -> "确认招安";
                  default -> "确认收编";
               };
               this.button(var7 + "…", () -> this.confirm(var7), var2, var4 + 96, var1, true);
            }
         } else {
            if (this.view.op()) {
               this.actionButton("生成 1 名", 0, var2, var4, var3, true);
               this.actionButton("批量生成 10 名", 1, var2 + var3 + 6, var4, var3, true);
            }

            this.actionButton(this.view.source() ? "重设开工点" : "设开工点", 2, var2, var4 + 24, var3, this.view.owned());
            this.actionButton(this.view.target() ? "重设交存点" : "设交存点", 3, var2 + var3 + 6, var4 + 24, var3, this.view.owned());
            this.actionButton("设粮桶", 4, var2, var4 + 48, var3, this.view.owned());
            this.actionButton("停工", 7, var2 + var3 + 6, var4 + 48, var3, this.view.owned());
            this.actionButton("开始种田", 5, var2, var4 + 72, var3, this.view.owned() && this.view.source() && this.view.target());
            this.actionButton("开始搬运", 6, var2 + var3 + 6, var4 + 72, var3, this.view.owned() && this.view.source() && this.view.target());
         }

         this.addDrawableChild(
            ButtonWidget.builder(Text.literal("返回"), var1x -> this.close())
               .dimensions(var2, Math.max(this.economy && this.view.preview() != 0 ? 198 : 176, this.height - 28), var1, 20)
               .build()
         );
      }

      private void switchPage(boolean var1) {
         this.economy = var1;
         this.clearAndInit();
      }

      private void actionButton(String var1, int var2, int var3, int var4, int var5, boolean var6) {
         this.button(var1, () -> this.action(var2), var3, var4, var5, var6);
      }

      private void button(String var1, Runnable var2, int var3, int var4, int var5, boolean var6) {
         ButtonWidget var7 = BotScreenUi.button(this.textRenderer, var1, "", var3, var4, var5, 20, var6 && !this.waiting, var2);
         this.addDrawableChild(var7);
      }

      private void action(int var1) {
         if (!this.waiting && ClientPlayNetworking.canSend(WorkerNetwork.ACTION)) {
            PacketByteBuf var2 = PacketByteBufs.create();
            var2.writeUuid(this.view.token());
            var2.writeByte(var1);
            this.waiting = true;
            this.clearAndInit();
            ClientPlayNetworking.send(WorkerNetwork.ACTION, var2);
         }
      }

      private void confirm(String var1) {
         if (this.client != null && this.view.preview() != 0 && !this.view.terms().isBlank() && !this.waiting) {
            this.client.setScreen(new ConfirmScreen(var1x -> {
               this.client.setScreen(this);
               if (var1x) {
                  this.action(15);
               }
            }, Text.literal(var1 + "？"), Text.literal(this.view.terms())));
         }
      }

      @Override
      public void render(DrawContext context, int mouseX, int mouseY, float delta) {
         this.renderBackground(context);
         var frame = UiMetrics.frame(this.width, this.height, 394);
         BotScreenUi.panel(context, frame.left(), 5, frame.right(), this.height - 6);
         context.drawCenteredTextWithShadow(this.textRenderer, this.title, this.width / 2, 13, 16777215);
         String var5 = this.view.notice().isBlank()
            ? (
               this.waiting
                  ? "等待服务器确认…"
                  : (
                     !this.view.selected()
                        ? "右键附近的轻量单位，然后选择操作。"
                        : (this.view.owned() ? (this.economy ? "查看条款后，再确认授权或挂牌。" : "手持面包右键投喂，或瞄准自家粮桶设置补给。") : "可购买挂牌单位、招安或收编。")
                  )
            )
            : this.view.notice();
         String var6 = BotScreenUi.clipped(this.textRenderer, UiMetrics.readable(var5), Math.max(20, frame.width() - 15));
         context.drawCenteredTextWithShadow(this.textRenderer, Text.literal(var6), this.width / 2, 60, 14540253);
         if (this.economy && this.view.preview() != 0) {
            List<String> var7 = Arrays.asList(UiMetrics.readable(this.view.terms()).split("\\R", 3));
            short var8 = 200;

            for (String var9 : var7) {
               if (var8 + 8 < this.height - 28) {
                  context.drawCenteredTextWithShadow(
                     this.textRenderer, Text.literal(this.textRenderer.trimToWidth(var9, this.width - 16)), this.width / 2, var8, 15913097
                  );
                  var8 += 10;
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
   }
}
