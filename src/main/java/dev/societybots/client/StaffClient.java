package dev.societybots.client;

import dev.societybots.core.BotOccupation;
import dev.societybots.core.EmployeeBatch;
import dev.societybots.core.PayrollWindow;
import dev.societybots.core.Roster;
import dev.societybots.core.SpawnPreset;
import dev.societybots.core.StaffCurrencies;
import dev.societybots.core.StaffUiFlow;
import dev.societybots.core.WagePricing;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.ConfirmScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

public final class StaffClient implements ClientModInitializer {
   private static final Identifier VIEW = new Identifier("societybots", "staff_view_v6");
   private static final Identifier CATALOG_VIEW = new Identifier("societybots", "staff_view_v7");
   private static final Identifier FEE_VIEW = new Identifier("societybots", "staff_view_v9");
   private static final Identifier QUOTED_FEE_VIEW = new Identifier("societybots", "staff_view_v10");
   private static final Identifier FEE_DRAFT = new Identifier("societybots", "staff_fee_draft_v1");
   private static final Identifier EXPANDED_VIEW = new Identifier("societybots", "staff_view_v8");
   private static final Identifier STAFF_OPEN = new Identifier("societybots", "staff_request_v1");
   private static final Identifier JOB_VIEW = new Identifier("societybots", "profession_view_v1");
   private static final Identifier JOB_ACTION = new Identifier("societybots", "profession_action_v1");
   private static final Identifier EMPLOYEE_ACTION = new Identifier("societybots", "employee_batch_v1");
   private static final Identifier EMPLOYEE_VIEW = new Identifier("societybots", "employee_roster_v1");
   private static final Identifier MANAGE = new Identifier("societybots", "staff_manage_v1");
   private static final Identifier SPAWN_LIGHT = new Identifier("societybots", "staff_manage_spawn_light_v1");
   private static final Identifier OPEN = new Identifier("societybots", "staff_open_family");
   private static final Identifier FUND = new Identifier("societybots", "staff_fund_family");
   private static final Identifier APPOINT = new Identifier("societybots", "staff_appoint_v3");
   private static final Identifier FUND_CASH = new Identifier("societybots", "staff_fund_cash");
   private static final Identifier PAY_DUE = new Identifier("societybots", "staff_pay_due");
   private static final Identifier PAY_SCHEDULE = new Identifier("societybots", "staff_pay_schedule");
   private static final Identifier TERMS = new Identifier("societybots", "staff_terms_v3");
   private static final Pattern TERMS_CODE = Pattern.compile("/botmod (?:dismiss|buyout|hiring) confirm ([a-f0-9]{8})(?![a-f0-9])");

   @Override
   public void onInitializeClient() {
      WorkerClient.install();
      ClientPlayNetworking.registerGlobalReceiver(EMPLOYEE_VIEW, (client, handler, buf, responder) -> {
         try {
            UUID token = buf.readUuid(); String notice = buf.readString(192); int count = buf.readVarInt();
            if (count < 0 || count > EmployeeBatch.MAX) return;
            var rows = new ArrayList<EmployeeRow>(); var ids = new HashSet<UUID>();
            for (int i=0;i<count;i++) {
               UUID id = buf.readUuid(); if (!ids.add(id)) return;
               rows.add(new EmployeeRow(id, buf.readString(64), buf.readString(192)));
            }
            if (buf.isReadable()) return;
            client.execute(() -> {
               if (client.currentScreen instanceof ManagerScreen manager) manager.receiveEmployees(token, rows, notice);
            });
         } catch (RuntimeException malformed) { }
      });
      StaffDetailsScreen.install();
      installView(VIEW, false, false, false, false);
      installView(CATALOG_VIEW, true, false, false, false);
      installView(EXPANDED_VIEW, true, true, false, false);
      installView(FEE_VIEW, true, true, true, false);
      installView(QUOTED_FEE_VIEW, true, true, true, true);
      installJobView();
      DiplomacyScreen.install();
      KeyBinding var1 = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.societybots.staff", 75, "key.categories.societybots"));
      ClientTickEvents.END_CLIENT_TICK.register(var1x -> {
         if (var1.wasPressed() && var1x.player != null && var1x.currentScreen == null) {
            if (ClientPlayNetworking.canSend(STAFF_OPEN)) {
               requestStaff();
            } else {
               var1x.player.sendMessage(Text.literal("当前服务器未开启 Bot 管理界面。"), true);
            }
         }
      });
   }

   private static void requestStaff() {
      if (ClientPlayNetworking.canSend(STAFF_OPEN)) {
         ClientPlayNetworking.send(STAFF_OPEN, PacketByteBufs.create());
      }
   }

   private static void installView(Identifier var0, boolean var1, boolean var2, boolean var3, boolean var4) {
      ClientPlayNetworking.registerGlobalReceiver(
         var0,
         (var4x, var5, var6, var7) -> {
            try {
               UUID var8 = var6.readUuid();
               long var9 = var6.readLong();
               int var11 = var6.readVarInt();
               if (var9 < 1L || var11 < 1 || var11 > 30) {
                  return;
               }

               boolean var12 = var6.readBoolean();
               String var13 = var6.readString(64);
               int var14 = var6.readInt();
               if (var14 < -1 || var14 > 500000) {
                  return;
               }

               boolean var15 = var6.readBoolean();
               String var16 = var6.readString(48);
               byte var17 = var6.readByte();
               int var18 = var6.readVarInt();
               int var19 = var6.readVarInt();
               int var20 = var6.readVarInt();
               if (!PayrollWindow.valid(var17) || var18 < 0 || var19 < 0 || var20 < 0 || var18 > 4096 || var19 > 4096 || var20 > 4096) {
                  return;
               }

               List var21 = readRows(var6, var3, var4);
               List var22 = readRows(var6, var3, var4);
               ArrayList var23 = new ArrayList();
               HashMap var24 = new HashMap();
               boolean var25 = false;
               ArrayList var26 = new ArrayList();
               if (var1) {
                  int var27 = var6.readVarInt();
                  if (var27 < 0 || var27 > 96) {
                     return;
                  }

                  HashSet var28 = new HashSet();

                  for (int var29 = 0; var29 < var27; var29++) {
                     StaffCurrencies.Choice var30 = new StaffCurrencies.Choice(var6.readString(48), var6.readString(64));
                     if (!var28.add(var30.id())) {
                        return;
                     }

                     var23.add(var30);
                     if (var4) {
                        String var31 = var6.readString(32);
                        if (!var31.isEmpty()) {
                           var24.put(var30.id(), new WagePricing.Quote(var30.id(), new BigDecimal(var31), var6.readUnsignedByte()));
                        }
                     }
                  }

                  var25 = var6.readBoolean();
                  if (var25) {
                     int var34 = var6.readVarInt();
                     if (var34 < 0 || var34 > 8) {
                        return;
                     }

                     for (int var35 = 0; var35 < var34; var35++) {
                        String var36 = var6.readString(16);
                        if (!Roster.validName(var36)) {
                           return;
                        }

                        var26.add(new StaffClient.ManagerRow(var36, SpawnPreset.checked(var6.readUnsignedByte()), var6.readBoolean()));
                     }
                  }
               }

               if (var6.isReadable()) {
                  return;
               }

               StaffClient.View var33 = new StaffClient.View(
                  var8,
                  var2,
                  var3,
                  var9,
                  var11,
                  var12,
                  var13,
                  var14,
                  var15,
                  var16,
                  var17,
                  var18,
                  var19,
                  var20,
                  var21,
                  var22,
                  List.copyOf(var23),
                  Map.copyOf(var24),
                  var25,
                  List.copyOf(var26)
               );
               var4x.execute(
                  () -> {
                     int var2xx = 0;
                     if (var4x.currentScreen instanceof StaffClient.JobsScreen var3xx) {
                        var3xx.receiveStaff(var33);
                     } else {
                        if (var4x.currentScreen instanceof StaffClient.StaffScreen var4xx) {
                           var2xx = var4xx.page;
                        } else if (var4x.currentScreen instanceof StaffClient.FeeScreen var5x) {
                           StaffClient.StaffScreen var6x = new StaffClient.StaffScreen(var33, var5x.parent.page);
                           Optional var7x = Stream.concat(var33.household().stream(), var33.military().stream())
                              .flatMap(Optional::stream)
                              .filter(var1xxx -> var1xxx.id().equals(var5x.row.id()))
                              .findFirst();
                           if (var33.fees() && var7x.isPresent()) {
                              var4x.setScreen(
                                 new StaffClient.FeeScreen(var6x, (StaffClient.Row)var7x.get(), var5x.currency, var5x.submitted ? "" : var5x.value)
                              );
                              return;
                           }

                           var2xx = var5x.parent.page;
                        } else if (var4x.currentScreen instanceof StaffClient.CurrencyScreen var9x) {
                           var2xx = var9x.parent.page;
                        } else if (var4x.currentScreen instanceof StaffClient.ManagerScreen var10) {
                           var10.receiveStaff(var33);
                           return;
                        }

                        var4x.setScreen(new StaffClient.StaffScreen(var33, var2xx));
                     }
                  }
               );
            } catch (RuntimeException var32) {
            }
         }
      );
   }

   private static List<Optional<StaffClient.Row>> readRows(PacketByteBuf var0, boolean var1, boolean var2) {
      int var3 = var0.readVarInt();
      if (var3 >= 1 && var3 <= 4097) {
         ArrayList var4 = new ArrayList(var3);

         for (int var5 = 0; var5 < var3; var5++) {
            if (!var0.readBoolean()) {
               var4.add(Optional.empty());
            } else {
               UUID var6 = var0.readUuid();
               String var7 = var0.readString(16);
               String var8 = var0.readString(16);
               String var9 = var0.readString(80);
               String var10 = var0.readString(48);
               long var11 = var0.readLong();
               String var13 = var0.readString(24);
               String var14 = var1 ? var0.readString(80) : "";
               short var15 = var1 ? var0.readUnsignedByte() : 0;
               if (var15 > 3) {
                  throw new IllegalArgumentException("invalid wage status");
               }

               int var16 = var2 ? var0.readUnsignedShort() : 0;
               var4.add(Optional.of(new StaffClient.Row(var6, var7, var8, var9, var10, var11, var13, var14, var15, var16)));
            }
         }

         return List.copyOf(var4);
      } else {
         throw new IllegalArgumentException("invalid staff row count");
      }
   }

   private static String termsCode(String var0) {
      Matcher var1 = TERMS_CODE.matcher(var0);
      return var1.find() ? var1.group(1) : null;
   }

   private static List<String> jobStrings(PacketByteBuf var0, int var1, int var2) {
      int var3 = var0.readVarInt();
      if (var3 >= 0 && var3 <= var1) {
         ArrayList var4 = new ArrayList(var3);

         for (int var5 = 0; var5 < var3; var5++) {
            var4.add(var0.readString(var2));
         }

         return List.copyOf(var4);
      } else {
         throw new IllegalArgumentException("job UI list");
      }
   }

   private static void installJobView() {
      ClientPlayNetworking.registerGlobalReceiver(JOB_VIEW, (var0, var1, var2, var3) -> {
         try {
            UUID var4 = var2.readUuid();
            String var5 = var2.readString(768);
            short var6 = var2.readUnsignedByte();
            int var7 = var2.readVarInt();
            if (!Set.of(0, 5, 7, 9).contains(Integer.valueOf(var6)) || var7 < 0 || var7 > 128) {
               return;
            }

            ArrayList var8 = new ArrayList(var7);

            for (int var9 = 0; var9 < var7; var9++) {
               String var10 = var2.readString(16);
               String var11 = var2.readString(48);
               boolean var12 = var2.readBoolean();
               if (!Roster.validName(var10)) {
                  return;
               }

               var8.add(new StaffClient.JobRow(var10, var11, var12, jobStrings(var2, 32, 64), jobStrings(var2, 32, 24), jobStrings(var2, 32, 24)));
            }

            List var16 = jobStrings(var2, 64, 256);
            Set var17 = Set.copyOf(jobStrings(var2, 64, 8));
            List<String> var18 = jobStrings(var2, 128, 16);
            List var19 = jobStrings(var2, 32, 48);
            List<String> var13 = jobStrings(var2, 128, 16);
            if (var2.isReadable() || var18.stream().anyMatch(var0x -> !Roster.validName(var0x)) || var13.stream().anyMatch(var0x -> !Roster.validName(var0x))) {
               return;
            }

            StaffClient.JobView var14 = new StaffClient.JobView(var4, var5, var6, List.copyOf(var8), var16, var17, var18, var19, var13);
            var0.execute(() -> {
               if (var0.currentScreen instanceof StaffClient.JobsScreen var2x) {
                  var2x.receive(var14);
               }
            });
         } catch (RuntimeException var15) {
         }
      });
   }

   private static final class CurrencyScreen extends Screen {
      private final StaffClient.StaffScreen parent;
      private int page;
      private boolean submitted;

      private CurrencyScreen(StaffClient.StaffScreen var1) {
         super(Text.literal("选择银行计价币种"));
         this.parent = var1;
      }

      @Override
      protected void init() {
         int var1 = Math.min(325, this.width - 20);
         int var2 = (this.width - var1) / 2;
         int var3 = Math.max(1, Math.min(10, (this.height - 102) / 22));
         int var4 = this.page * var3;
         List var5 = this.parent.view.currencies();
         if (var4 >= var5.size()) {
            this.page = 0;
            var4 = 0;
         }

         for (int var6 = var4; var6 < Math.min(var4 + var3, var5.size()); var6++) {
            StaffCurrencies.Choice var7 = (StaffCurrencies.Choice)var5.get(var6);
            boolean var8 = var7.id().equals(this.parent.view.currency());
            String var9 = (var8 ? "当前 · " : "") + var7.name();
            ButtonWidget var10 = ButtonWidget.builder(Text.literal(this.textRenderer.trimToWidth(var9, Math.max(0, var1 - 10))), var2x -> {
               if (!this.submitted) {
                  this.submitted = true;
                  this.parent.submitTerms(null, var7.id());
                  this.clearAndInit();
               }
            }).dimensions(var2, 60 + (var6 - var4) * 22, var1, 20).build();
            var10.active = !var8 && !this.submitted;
            this.addDrawableChild(var10);
         }

         ButtonWidget var11 = ButtonWidget.builder(Text.literal("上一页"), var1x -> {
            this.page--;
            this.clearAndInit();
         }).dimensions(var2, this.height - 29, 58, 20).build();
         var11.active = this.page > 0 && !this.submitted;
         this.addDrawableChild(var11);
         ButtonWidget var12 = ButtonWidget.builder(Text.literal("下一页"), var1x -> {
            this.page++;
            this.clearAndInit();
         }).dimensions(var2 + 63, this.height - 29, 58, 20).build();
         var12.active = var4 + var3 < var5.size() && !this.submitted;
         this.addDrawableChild(var12);
         this.addDrawableChild(ButtonWidget.builder(Text.literal("返回"), var1x -> this.close()).dimensions(var2 + var1 - 57, this.height - 29, 57, 20).build());
      }

      @Override
      public void close() {
         if (this.client != null) {
            this.client.setScreen(this.parent);
         }
      }

      @Override
      public void render(DrawContext context, int mouseX, int mouseY, float delta) {
         this.renderBackground(context);
         context.drawCenteredTextWithShadow(this.textRenderer, this.title, this.width / 2, 12, 16777215);
         context.drawCenteredTextWithShadow(this.textRenderer, Text.literal("用于界面计价，不更改已签合同"), this.width / 2, 30, 10211060);
         context.drawCenteredTextWithShadow(
            this.textRenderer, Text.literal(this.submitted ? "等待服务器确认…" : "当前：" + this.parent.currencyName()), this.width / 2, 44, 14148074
         );
         super.render(context, mouseX, mouseY, delta);
      }

      @Override
      public boolean shouldPause() {
         return false;
      }
   }

   private static final class FeeScreen extends Screen {
      private final StaffClient.StaffScreen parent;
      private final StaffClient.Row row;
      private final List<StaffCurrencies.Choice> currencies;
      private String currency;
      private String value;
      private boolean submitted;
      private boolean pickingCurrency;
      private int currencyPage;

      FeeScreen(StaffClient.StaffScreen var1, StaffClient.Row var2, String var3, String var4) {
         super(Text.literal("BotMod · " + var2.name() + " 的费用"));
         this.parent = var1;
         this.row = var2;
         this.currencies = var1.view.currencies();
         String[] var5 = parts(var2.draft());
         String var6 = var3 == null ? (var5.length == 2 ? var5[0] : var1.view.currency()) : var3;
         this.currency = this.currencies
            .stream()
            .map(StaffCurrencies.Choice::id)
            .filter(var6::equals)
            .findFirst()
            .orElse(this.currencies.isEmpty() ? "" : this.currencies.get(0).id());
         this.value = !var4.isEmpty() ? var4 : (var5.length == 2 && this.currency.equals(var5[0]) ? var5[1] : "");
      }

      private static String[] parts(String var0) {
         return var0.isEmpty() ? new String[0] : var0.split(" ", 2);
      }

      private static boolean valid(String var0) {
         return var0.matches("[0-9]{1,12}([.][0-9]{1,4})?") && new BigDecimal(var0).signum() > 0;
      }

      private int panel() {
         return Math.min(this.width - 12, 390);
      }

      private int x() {
         return (this.width - this.panel()) / 2;
      }

      private String label(String var1) {
         return var1.isEmpty()
            ? "不可用"
            : this.currencies
               .stream()
               .filter(var1x -> var1x.id().equals(var1))
               .map(StaffCurrencies.Choice::name)
               .findFirst()
               .orElse(var1.equals("note") ? "央行券" : (var1.startsWith("personal:") ? "个人币种" : var1));
      }

      private String signed() {
         String[] var1 = parts(this.row.actual());
         return var1.length == 2 ? var1[0] + " " + this.label(var1[1]) : "—";
      }

      private String draft() {
         String[] var1 = parts(this.row.draft());
         return var1.length == 2 ? var1[1] + " " + this.label(var1[0]) : "未保存";
      }

      private String recommended() {
         if (this.currency.isEmpty()) {
            return "";
         } else if (this.row.baseCents() == 0) {
            return this.currency.equals(this.parent.view.currency()) ? this.row.recommendation() : "";
         } else {
            WagePricing.Quote var1 = this.parent.view.quotes().get(this.currency);
            if (var1 == null) {
               return "";
            } else {
               String var2 = WagePricing.convertSuggestion(BigDecimal.valueOf(this.row.baseCents(), 2), var1).stripTrailingZeros().toPlainString();
               return valid(var2) ? var2 : "";
            }
         }
      }

      private void chooseCurrency(String var1) {
         if (!this.currency.equals(var1)) {
            this.currency = var1;
            String[] var2 = parts(this.row.draft());
            this.value = var2.length == 2 && this.currency.equals(var2[0]) ? var2[1] : "";
         }

         this.pickingCurrency = false;
         this.clearAndInit();
      }

      private void currencyList(int var1, int var2) {
         int var3 = Math.max(1, Math.min(8, (this.height - 83) / 21));
         int var4 = Math.min(this.currencyPage * var3, Math.max(0, (this.currencies.size() - 1) / var3 * var3));
         int var5 = Math.min(this.currencies.size(), var4 + var3);

         for (int var6 = var4; var6 < var5; var6++) {
            StaffCurrencies.Choice var7 = this.currencies.get(var6);
            this.button(
               (var7.id().equals(this.currency) ? "当前 · " : "") + var7.name(), var1, 51 + (var6 - var4) * 21, var2, true, () -> this.chooseCurrency(var7.id())
            );
         }

         this.button("上一页", var1, this.height - 24, 56, var4 > 0, () -> {
            this.currencyPage--;
            this.clearAndInit();
         });
         this.button("下一页", var1 + 61, this.height - 24, 56, var5 < this.currencies.size(), () -> {
            this.currencyPage++;
            this.clearAndInit();
         });
         this.button("返回", var1 + var2 - 57, this.height - 24, 57, true, this::close);
      }

      private ButtonWidget button(String var1, int var2, int var3, int var4, boolean var5, Runnable var6) {
         ButtonWidget var7 = BotScreenUi.button(this.textRenderer, var1, "", var2, var3, var4, 19, var5, var6);
         this.addDrawableChild(var7);
         return var7;
      }

      @Override
      protected void init() {
         int var1 = this.x() + 8;
         int var2 = this.panel() - 16;
         if (this.pickingCurrency) {
            this.currencyList(var1, var2);
         } else {
            int var3 = Math.min(107, Math.max(86, this.height - 96));
            int var4 = this.height - 24;
            this.button("选择银行币种：" + this.label(this.currency), var1, var3, var2, !this.submitted && !this.currencies.isEmpty(), () -> {
               this.pickingCurrency = true;
               this.currencyPage = 0;
               this.clearAndInit();
            });
            TextFieldWidget var5 = new TextFieldWidget(this.textRenderer, var1, var3 + 22, Math.min(120, var2 / 2), 19, Text.literal("草案金额"));
            var5.setMaxLength(17);
            var5.setPlaceholder(Text.literal("仅输入金额"));
            var5.setTextPredicate(var0 -> var0.matches("[0-9]{0,12}([.][0-9]{0,4})?"));
            var5.setText(this.value);
            var5.setEditable(!this.submitted && !this.currencies.isEmpty());
            this.addDrawableChild(var5);
            int var6 = Math.min(120, var2 / 2);
            ButtonWidget var7 = this.button(
               "保存费用草案",
               var1 + var6 + 5,
               var3 + 22,
               Math.min(109, var2 - var6 - 5),
               !this.submitted && !this.currency.isEmpty() && valid(this.value),
               this::saveDraft
            );
            var5.setChangedListener(var2x -> {
               this.value = var2x;
               var7.active = !this.submitted && !this.currency.isEmpty() && valid(var2x);
            });
            String var9 = this.recommended();
            this.button("用推荐金额", var1, var3 + 44, 91, !this.submitted && valid(var9), () -> {
               this.value = var9;
               this.clearAndInit();
            });
            boolean var10 = this.parent.isHead(this.row);
            if (this.row.status().equals("WAGED") && ClientPlayNetworking.canSend(StaffClient.APPOINT) && var2 >= 255) {
               this.button(this.parent.assignmentAction(var10), var1 + 96, var3 + 44, 84, !this.submitted, () -> this.parent.appoint(this.row, var10, this));
            }

            this.button("返回", var1 + var2 - 57, var4, 57, true, this::close);
         }
      }

      private void saveDraft() {
         if (this.client != null && !this.submitted && !this.currency.isEmpty() && valid(this.value) && ClientPlayNetworking.canSend(StaffClient.FEE_DRAFT)) {
            PacketByteBuf var1 = PacketByteBufs.create();
            var1.writeUuid(this.parent.view.session());
            var1.writeUuid(this.row.id());
            var1.writeString(this.currency, 48);
            var1.writeString(this.value, 17);
            this.submitted = true;
            ClientPlayNetworking.send(StaffClient.FEE_DRAFT, var1);
            this.clearAndInit();
         }
      }

      @Override
      public void render(DrawContext context, int mouseX, int mouseY, float delta) {
         this.renderBackground(context);
         BotScreenUi.panel(context, this.x(), 26, this.x() + this.panel(), this.height - 27);
         context.drawCenteredTextWithShadow(this.textRenderer, this.title, this.width / 2, 9, 16777215);
         if (this.pickingCurrency) {
            this.line(context, "只从银行支持的计价币种中选择。", 33, 10211060);
            super.render(context, mouseX, mouseY, delta);
         } else {
            this.line(context, "已签每期：" + this.signed(), 32, 16777215);

            this.line(context, "当前可发：" + switch (this.row.payable()) {
               case 1 -> this.signed();
               case 2 -> this.signed() + " · 对账中，请勿重复发放";
               case 3 -> "未到发放窗口";
               default -> "暂不可查";
            }, 45, 10211060);
            this.line(context, "已保存草案：" + this.draft(), 58, 16777215);
            String var5 = this.recommended();
            this.line(context, "推荐每期：" + (var5.isEmpty() ? "暂无报价" : var5 + " " + this.label(this.currency)), 71, 13227231);
            String var6 = this.submitted ? "已提交，请查看保存结果。" : (this.currencies.isEmpty() ? "银行报价不可用；现有合同仍有效。" : "草案只供以后参考，不改变合同或扣款。");
            if (this.height >= 203) {
               this.line(context, var6, 84, 15782040);
            }

            super.render(context, mouseX, mouseY, delta);
         }
      }

      private void line(DrawContext var1, String var2, int var3, int var4) {
         var1.drawTextWithShadow(this.textRenderer, BotScreenUi.clipped(this.textRenderer, UiMetrics.readable(var2), this.panel() - 16), this.x() + 8, var3, var4);
      }

      @Override
      public void close() {
         if (this.pickingCurrency) {
            this.pickingCurrency = false;
            this.clearAndInit();
         } else if (this.client != null) {
            this.client.setScreen(this.parent);
         }
      }

      @Override
      public boolean shouldPause() {
         return false;
      }
   }

   private record JobRow(String bot, String profession, boolean needsDepot, List<String> variants, List<String> sites, List<String> depots) {
   }

   private record JobView(
      UUID token,
      String message,
      int preview,
      List<StaffClient.JobRow> jobs,
      List<String> history,
      Set<String> activeCodes,
      List<String> hires,
      List<String> professions,
      List<String> purchases
   ) {
   }

   private static final class JobsScreen extends Screen {
      private static final List<String> TABS = List.of("进度", "地点管理", "招募", "买断", "解雇");
      private static final List<String> KINDS = List.of("工区", "仓库", "前哨站", "敌对据点");
      private StaffClient.StaffScreen parent;
      private StaffClient.JobView view;
      private int page;
      private int marketIndex;
      private int marketStart;
      private int historyIndex;
      private int siteKind;
      private int radius = 8;
      private String name = "";
      private TextFieldWidget siteName;
      private long sentAt;

      private JobsScreen(StaffClient.StaffScreen var1) {
         super(Text.literal("BotMod · 用工与任务"));
         this.parent = var1;
      }

      private int panel() {
         return Math.min(this.width - 12, 420);
      }

      private int left() {
         return (this.width - this.panel()) / 2;
      }

      private boolean awaiting() {
         return this.sentAt != 0L && System.nanoTime() - this.sentAt < 2500000000L;
      }

      void receiveStaff(StaffClient.View var1) {
         String var2 = current(this.market(), this.marketIndex);
         this.parent = new StaffClient.StaffScreen(var1, this.parent.page);
         if (var2 != null) {
            this.marketIndex = Math.max(0, this.market().indexOf(var2));
         }

         this.clearAndInit();
      }

      void receive(StaffClient.JobView var1) {
         String var2 = current(this.market(), this.marketIndex);
         this.view = var1;
         this.sentAt = 0L;
         if (var2 != null) {
            int var3 = this.market().indexOf(var2);
            this.marketIndex = Math.max(0, var3);
         }

         if (this.marketIndex < this.marketStart || this.marketIndex >= this.marketStart + this.marketRows()) {
            this.marketStart = this.marketIndex;
         }

         if (this.view.preview() != 0 && StaffClient.termsCode(this.view.message()) != null) {
            this.page = switch (this.view.preview()) {
               case 5 -> 4;
               default -> 3;
               case 7 -> 2;
            };
         }

         this.clearAndInit();
      }

      void send(int var1, Consumer<PacketByteBuf> var2) {
         if (!this.awaiting() && ClientPlayNetworking.canSend(StaffClient.JOB_ACTION) && (this.view != null || var1 == 0)) {
            PacketByteBuf var3 = PacketByteBufs.create();
            var3.writeUuid(var1 == 0 ? this.parent.view.session() : this.view.token());
            var3.writeByte(var1);
            if (var2 != null) {
               var2.accept(var3);
            }

            this.sentAt = System.nanoTime();
            ClientPlayNetworking.send(StaffClient.JOB_ACTION, var3);
            this.clearAndInit();
         }
      }

      private static <T> T current(List<T> var0, int var1) {
         return (T)(var0.isEmpty() ? null : var0.get(Math.floorMod(var1, var0.size())));
      }

      private List<String> market() {
         if (this.view == null) {
            return List.of();
         } else {
            return switch (this.page) {
               case 2 -> this.view.hires();
               case 3 -> this.view.purchases();
               case 4 -> Stream.concat(this.parent.view.household().stream(), this.parent.view.military().stream())
                  .flatMap(Optional::stream)
                  .filter(var0 -> var0.status().equals("WAGED"))
                  .map(StaffClient.Row::name)
                  .distinct()
                  .sorted()
                  .toList();
               default -> List.of();
            };
         }
      }

      private ButtonWidget button(String var1, int var2, int var3, int var4, boolean var5, Runnable var6) {
         ButtonWidget var7 = BotScreenUi.button(this.textRenderer, var1, "", var2, var3, var4, 18, var5, var6);
         this.addDrawableChild(var7);
         return var7;
      }

      private void cycle(String var1, List<String> var2, int var3, int var4, IntConsumer var5) {
         int var6 = this.left() + 8;
         int var7 = this.panel() - 16;
         String var8 = current(var2, var3);
         this.button("<", var6, var4, 24, var2.size() > 1 && !this.awaiting(), () -> var5.accept(var3 - 1));
         this.button(
            var1 + (var8 == null ? "—" : var8) + (var2.size() > 1 ? " " + (Math.floorMod(var3, var2.size()) + 1) + "/" + var2.size() : ""),
            var6 + 27,
            var4,
            var7 - 54,
            var2.size() > 1 && !this.awaiting(),
            () -> var5.accept(var3 + 1)
         );
         this.button(">", var6 + var7 - 24, var4, 24, var2.size() > 1 && !this.awaiting(), () -> var5.accept(var3 + 1));
      }

      private void clearMarketPreview() {
         if (this.view.preview() != 0) {
            this.view = new StaffClient.JobView(
               this.view.token(),
               "",
               0,
               this.view.jobs(),
               this.view.history(),
               this.view.activeCodes(),
               this.view.hires(),
               this.view.professions(),
               this.view.purchases()
            );
         }
      }

      @Override
      protected void init() {
         int var1 = this.left();
         int var2 = this.panel();
         int var3 = var2 / TABS.size();

         for (int var4 = 0; var4 < TABS.size(); var4++) {
            int var5 = var4;
            this.button(TABS.get(var4), var1 + var4 * var3, 24, var3 - 2, var4 != this.page && !this.awaiting(), () -> {
               this.page = var5;
               this.marketIndex = 0;
               this.marketStart = 0;
               if (this.view != null) {
                  this.clearMarketPreview();
               }

               this.clearAndInit();
            });
         }

         this.button("返回", var1 + var2 - 58, this.height - 23, 58, true, this::close);
         this.button("刷新", var1, this.height - 23, 58, !this.awaiting(), () -> this.send(0, null));
         if (this.view != null) {
            switch (this.page) {
               case 0:
                  this.initOrders();
                  break;
               case 1:
                  this.initSite();
                  break;
               default:
                  this.initMarket();
            }
         }
      }

      private void initOrders() {
         this.cycle("最近任务：", this.view.history().stream().map(StaffClient.JobsScreen::plainStatus).toList(), this.historyIndex, 81, var1x -> {
            this.historyIndex = var1x;
            this.clearAndInit();
         });
         String var1 = current(this.view.history(), this.historyIndex);
         String var2 = var1 == null ? null : StaffUiFlow.taskId(var1);
         this.button("停止任务", this.left() + 63, this.height - 23, 70, var2 != null && this.view.activeCodes().contains(var2) && !this.awaiting(), () -> {
            if (var2 != null) {
               this.send(3, var1xx -> var1xx.writeString(var2, 8));
            }
         });
      }

      private static String plainStatus(String var0) {
         return StaffUiFlow.activity(var0);
      }

      private String readableTerms() {
         return this.view == null ? "" : StaffUiFlow.terms(this.view.message());
      }

      private void initSite() {
         this.cycle("类型：", KINDS, this.siteKind, 49, var1 -> {
            this.siteKind = Math.floorMod(var1, KINDS.size());
            this.clearAndInit();
         });
         this.siteName = new TextFieldWidget(this.textRenderer, this.left() + 9, 76, this.panel() - 18, 19, Text.literal("地点名称"));
         this.siteName.setMaxLength(24);
         this.siteName.setText(this.name);
         this.siteName.setChangedListener(var1 -> this.name = var1);
         this.addDrawableChild(this.siteName);
         this.button("−", this.left() + 8, 101, 26, this.siteKind != 1 && this.radius > 1, () -> {
            this.radius--;
            this.clearAndInit();
         });
         this.button(this.siteKind == 1 ? "无需半径" : "半径：" + this.radius + " 格", this.left() + 37, 101, 98, false, () -> {});
         this.button("+", this.left() + 138, 101, 26, this.siteKind != 1 && this.radius < 16, () -> {
            this.radius++;
            this.clearAndInit();
         });
         this.button("登记此处", this.left() + this.panel() - 87, 101, 79, !this.awaiting(), () -> {
            String var1 = this.name.strip();
            if (var1.matches("[\\p{L}\\p{N}_-]{1,24}")) {
               this.send(4, var2 -> {
                  var2.writeString(var1, 24);
                  var2.writeVarInt(this.siteKind == 1 ? 0 : this.radius);
                  var2.writeByte(this.siteKind);
               });
            }
         });
      }

      private boolean reviewing() {
         return this.view != null && this.view.preview() != 0 && StaffClient.termsCode(this.view.message()) != null;
      }

      private int marketRows() {
         return StaffUiFlow.marketRows(this.height, this.market().size(), this.reviewing());
      }

      private int actionY() {
         return 51 + this.marketRows() * 21;
      }

      private void initMarket() {
         List<String> var1 = this.market();
         int var2 = this.marketRows();
         int var3 = this.left() + 8;
         int var4 = this.panel() - 16;
         this.marketStart = Math.min(Math.max(0, this.marketStart), Math.max(0, var1.size() - var2));
         String var5 = current(var1, this.marketIndex);
         if (this.reviewing()) {
            this.marketStart = this.marketIndex;
         }

         for (int var6 = this.marketStart; var6 < Math.min(this.marketStart + var2, var1.size()); var6++) {
            int var7 = var6;
            String var8 = (String)var1.get(var6);
            String var9 = (var6 == this.marketIndex ? "› " : "") + var8 + (this.page == 4 ? "" : " · " + this.marketProfession(var8));
            this.button(var9, var3, 49 + (var6 - this.marketStart) * 21, var4, !this.awaiting() && var6 != this.marketIndex, () -> {
               this.marketIndex = var7;
               this.clearMarketPreview();
               this.clearAndInit();
            });
         }

         if (var1.size() > var2 && !this.reviewing()) {
            this.button("前一页", this.left() + 63, this.height - 23, 60, !this.awaiting() && this.marketStart > 0, () -> {
               this.marketStart = Math.max(0, this.marketStart - var2);
               this.marketIndex = this.marketStart;
               this.clearMarketPreview();
               this.clearAndInit();
            });
            this.button("后一页", this.left() + 127, this.height - 23, 60, !this.awaiting() && this.marketStart + var2 < var1.size(), () -> {
               this.marketStart = Math.min(var1.size() - var2, this.marketStart + var2);
               this.marketIndex = this.marketStart;
               this.clearMarketPreview();
               this.clearAndInit();
            });
         }

         int var10 = this.page == 2 ? 7 : (this.page == 3 ? 9 : 5);
         int var11 = this.actionY();
         String var12 = this.view.preview() == var10 ? StaffClient.termsCode(this.view.message()) : null;
         this.button("查看条款", var3, var11, 81, !this.awaiting() && var5 != null, () -> this.send(var10, var1xx -> var1xx.writeString(var5, 16)));
         this.button(
            "确认" + TABS.get(this.page),
            var3 + 87,
            var11,
            85,
            var12 != null && !this.awaiting(),
            () -> this.send(var10 + 1, var1xx -> var1xx.writeString(var12, 8))
         );
         if (this.reviewing()) {
            this.button("返回列表", var3 + 178, var11, 69, !this.awaiting(), () -> {
               this.clearMarketPreview();
               this.clearAndInit();
            });
         }
      }

      private String marketProfession(String var1) {
         if (var1 != null && this.view != null) {
            String var2 = var1 + ":";
            return this.view.professions().stream().filter(var1x -> var1x.startsWith(var2)).map(var1x -> {
               try {
                  return SpawnPreset.professionLabel(BotOccupation.Profession.valueOf(var1x.substring(var2.length()).toUpperCase(Locale.ROOT)));
               } catch (IllegalArgumentException var2x) {
                  return "未显示";
               }
            }).findFirst().orElse("未显示");
         } else {
            return "未显示";
         }
      }

      private void writeLines(DrawContext var1, String var2, int var3, int var4, int var5) {
         for (OrderedText var6 : this.textRenderer.wrapLines(Text.literal(UiMetrics.readable(var2)), Math.max(1, this.panel() - 16))) {
            if (var3 + 10 > var4) {
               return;
            }

            var1.drawTextWithShadow(this.textRenderer, var6, this.left() + 8, var3, var5);
            var3 += 11;
         }
      }

      @Override
      public void render(DrawContext context, int mouseX, int mouseY, float delta) {
         this.renderBackground(context);
         BotScreenUi.panel(context, this.left(), 43, this.left() + this.panel(), this.height - 27);
         context.drawCenteredTextWithShadow(this.textRenderer, this.title, this.width / 2, 8, 16777215);
         int var5 = this.height - 27;
         if (this.view == null) {
            this.writeLines(context, this.awaiting() ? "正在读取服务器……" : "未收到数据；请点击刷新。", 58, var5, 13227231);
         } else if (this.page == 0) {
            this.writeLines(context, "直接在聊天里告诉 Bot 想让它做什么。地点可以说「我南边的土坡」或「河对岸」。", 53, 81, 10211060);
            String var6 = current(this.view.history(), this.historyIndex);
            this.writeLines(context, var6 == null ? "还没有任务。" : plainStatus(var6), 106, var5, 16777215);
         } else if (this.page == 1) {
            this.writeLines(context, "登记前站到现场；仓库需准星对着单箱或木桶。", 124, 151, 10211060);
            this.writeLines(context, this.view.message(), 147, var5, 16777215);
         } else {
            String var8 = this.market().isEmpty() ? (this.page == 4 ? "暂无可选的受雇人员。" : "暂无自愿挂牌。") : "先看条款，再确认。";
            if (this.page == 2 && "管家".equals(this.marketProfession(current(this.market(), this.marketIndex)))) {
               var8 = "签约后还需在「家庭人员」任命管家，才能处理已授权的到期发薪。";
            }

            String var7 = this.readableTerms();
            if (!this.parent.view.bank() && (this.page == 2 || this.page == 3) && var7.isBlank()) {
               var8 = "银行接口暂不可用，不能完成招募或买断。";
            }

            this.writeLines(context, var7.isBlank() ? var8 : var7, this.actionY() + 22, var5, 16777215);
         }

         super.render(context, mouseX, mouseY, delta);
      }

      @Override
      public void tick() {
         if (this.sentAt != 0L && !this.awaiting()) {
            this.sentAt = 0L;
            this.clearAndInit();
         }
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
   }

   private record ManagerRow(String name, SpawnPreset preset, boolean online) {
   }

   private record EmployeeRow(UUID id, String name, String status) {}
   private enum ManagerTab { FORMAL, LIGHT, ROSTER, EMPLOYEES }

   private static final class ManagerScreen extends Screen {
      private final Set<UUID> selectedEmployees = new HashSet<>();
      private List<EmployeeRow> employees = List.of();
      private UUID employeeToken;
      private String workSite = "", workDestination = "", workVariant = "";
      private static final List<String> LIGHT_KINDS = List.of("自由民", "工人", "卫兵");
      private StaffClient.StaffScreen parent;
      private ManagerTab tab;
      private int listPage;
      private int lightKind;
      private int lightCount = 1;
      private String owner = "";
      private String notice = "";
      private long submittedAt;

      ManagerScreen(StaffClient.StaffScreen parent, ManagerTab tab, int page) {
         super(Text.literal("BotMod · 员工与居民管理"));
         this.parent = parent;
         this.tab = tab;
         this.listPage = page;
         if (tab == ManagerTab.EMPLOYEES) requestEmployees();
      }

      void receiveStaff(StaffClient.View view) {
         this.parent = new StaffClient.StaffScreen(view, this.parent.page);
         if (this.submittedAt != 0L) this.notice = "请求已结束；请查看游戏消息中的生成结果。";
         this.submittedAt = 0L;
         if (this.tab == ManagerTab.LIGHT && !this.lightSupported()) this.tab = ManagerTab.FORMAL;
         this.clearAndInit();
      }

      void receiveEmployees(UUID token, List<EmployeeRow> rows, String message) {
         this.employeeToken = token; this.employees = List.copyOf(rows);
         this.selectedEmployees.retainAll(rows.stream().map(EmployeeRow::id).toList());
         this.notice = message; this.submittedAt = 0L; this.clearAndInit();
      }
      private static void requestEmployees() {
         if (!ClientPlayNetworking.canSend(EMPLOYEE_ACTION)) return;
         var buf = PacketByteBufs.create(); buf.writeUuid(new UUID(0,0)); buf.writeByte(0);
         ClientPlayNetworking.send(EMPLOYEE_ACTION, buf);
      }
      private List<ManagerTab> tabs() {
         var tabs = new ArrayList<ManagerTab>();
         if (this.parent.view.admin()) {
            tabs.add(ManagerTab.FORMAL); if (this.lightSupported()) tabs.add(ManagerTab.LIGHT); tabs.add(ManagerTab.ROSTER);
         }
         if (ClientPlayNetworking.canSend(EMPLOYEE_ACTION)) tabs.add(ManagerTab.EMPLOYEES);
         return tabs;
      }
      private boolean waiting() { return this.submittedAt != 0L; }

      private boolean lightSupported() {
         return ClientPlayNetworking.canSend(SPAWN_LIGHT);
      }

      private UiMetrics.Frame frame() { return UiMetrics.frame(this.width, this.height, 420); }

      private ButtonWidget addAction(String label, String tip, int x, int y, int w, boolean active, Runnable action) {
         ButtonWidget button = BotScreenUi.button(this.textRenderer, label, tip, x, y, w, 19, active, action);
         this.addDrawableChild(button);
         return button;
      }

      private void openTab(ManagerTab next) {
         this.tab = next;
         if (next == ManagerTab.EMPLOYEES) requestEmployees();
         this.listPage = 0;
         this.notice = "";
         this.clearAndInit();
      }

      private int perPage() {
         var f = this.frame();
         if (this.tab == ManagerTab.EMPLOYEES) return UiMetrics.visibleRows(100, f.footer() - 85, 23, 19, 8);
         return UiMetrics.visibleRows(72, f.footer() - 20, 23, 19, 8)
                * (this.tab == ManagerTab.FORMAL ? this.columns() : 1);
      }

      private int columns() { return this.frame().width() >= 325 ? 3 : 2; }
      private List<SpawnPreset> presets() { return SpawnPreset.managerChoices(this.parent.view.expanded()); }
      private int entries() { return this.tab == ManagerTab.EMPLOYEES ? this.employees.size() : this.tab == ManagerTab.FORMAL ? this.presets().size() : this.parent.view.roster().size(); }
      private int maxPage() { return UiMetrics.lastPage(this.entries(), this.perPage()); }

      private void page(int step) {
         if (this.waiting()) return;
         int next = Math.max(0, Math.min(this.maxPage(), this.listPage + step));
         if (next != this.listPage) {
            this.listPage = next;
            this.clearAndInit();
         }
      }

      @Override
      protected void init() {
         var f = this.frame();
         int sx = f.left() + 7, content = f.width() - 14;
         var tabs = this.tabs(); int col = content / Math.max(1, tabs.size());
         for (int i=0;i<tabs.size();i++) {
            var next = tabs.get(i);
            String label = switch(next) { case FORMAL -> "生成正式"; case LIGHT -> "生成轻量"; case ROSTER -> "登记 / 上线"; case EMPLOYEES -> "员工批量"; };
            this.addAction(label, "切换管理列表。", sx+i*col, 36, col-3,
                  this.tab != next && !this.waiting(), () -> this.openTab(next));
         }
         if (this.tab == ManagerTab.EMPLOYEES) { this.initEmployees(f, sx, content); return; }
         if (this.tab == ManagerTab.LIGHT) {
            this.initLight(f, sx, content);
         } else {
            this.listPage = Math.min(this.listPage, this.maxPage());
            int per = this.perPage(), start = this.listPage * per;
            for (int index = start; index < Math.min(start + per, this.entries()); index++) {
               int slot = index - start;
               if (this.tab == ManagerTab.FORMAL) {
                  SpawnPreset preset = this.presets().get(index);
                  int n = this.columns(), cell = content / n;
                  this.addAction(presetLabel(preset, true), "按此职业在当前位置附近生成正式 Bot。",
                        sx + slot % n * cell, 72 + slot / n * 23, cell - 4,
                        !this.waiting() && this.parent.view.roster().size() < Roster.MAX, () -> this.submit(preset, null));
               } else {
                  StaffClient.ManagerRow row = this.parent.view.roster().get(index);
                  int y = 72 + slot * 23;
                  int detailWidth = StaffDetailsScreen.available() ? 62 : 0;
                  this.addAction(row.name() + "  ·  " + presetLabel(row.preset(), false) + "  ·  " + (row.online() ? "已在线" : "未上线"),
                        row.online() ? "该居民已在线。" : "尝试按原来的安全位置上线。",
                        sx, y, content - detailWidth, !row.online() && !this.waiting(), () -> this.submit(null, row.name()));
                  if (detailWidth != 0) {
                     this.addAction("详情", "查看身份、归属、工作、央行余额和已登记领地。",
                           sx + content - detailWidth + 4, y, detailWidth - 4, !this.waiting(),
                           () -> StaffDetailsScreen.open(this.client, this, row.name()));
                  }
               }
            }
            this.addAction("上一页", "也可以用滚轮翻页。", sx, f.footer(), 54, this.listPage > 0 && !this.waiting(), () -> this.page(-1));
            this.addAction("下一页", "也可以用滚轮翻页。", sx + 58, f.footer(), 54,
                  this.listPage < this.maxPage() && !this.waiting(), () -> this.page(1));
         }
         this.addAction("返回", "返回人员管理。", f.right() - 66, f.footer(), 58, true, this::close);
      }

      private void initEmployees(UiMetrics.Frame f, int x, int w) {
         String[] hints = {"工区 / 取货箱 / 托管地点", "目的箱", "正式派工类型"};
         String[] values = {this.workSite, this.workDestination, this.workVariant};
         for (int i=0;i<3;i++) {
            final int field = i; int cw = w/3;
            var input = new TextFieldWidget(this.textRenderer, x+i*cw, 72, cw-3, 19, Text.literal(hints[i]));
            input.setMaxLength(64); input.setText(values[i]); input.setPlaceholder(Text.literal(hints[i]));
            input.setEditable(!this.waiting()); input.setChangedListener(value -> {
               if (field==0) this.workSite=value; else if(field==1) this.workDestination=value; else this.workVariant=value;
            }); this.addDrawableChild(input);
         }
         this.listPage = Math.min(this.listPage, this.maxPage()); int per=this.perPage(), start=this.listPage*per;
         for (int i=start;i<Math.min(start+per,this.entries());i++) {
            var row = this.employees.get(i);
            this.addAction((this.selectedEmployees.contains(row.id()) ? "[√] " : "[ ] ") + row.name() + " · " + row.status(),
                  row.id()+" · "+row.status(), x, 100+(i-start)*23, w, !this.waiting(), () -> {
                     if (!this.selectedEmployees.remove(row.id())) this.selectedEmployees.add(row.id()); this.clearAndInit();
                  });
         }
         String[] labels={"待命", "停工", "派工·种地", "派工·搬运", "派工·正式", "召回营地", "开启托管", "关闭托管"};
         EmployeeBatch.Command[] commands={EmployeeBatch.Command.STANDBY,EmployeeBatch.Command.STOP,EmployeeBatch.Command.FARM,
               EmployeeBatch.Command.HAUL,EmployeeBatch.Command.SPECIALTY,EmployeeBatch.Command.RECALL,
               EmployeeBatch.Command.MANAGED_ON,EmployeeBatch.Command.MANAGED_OFF};
         for(int i=0;i<labels.length;i++) {
            final var command=commands[i]; int cw=w/4;
            this.addAction(labels[i], "对勾选员工执行；不兼容、无权限或不可用的单位会跳过或报告未完成。托管：管家填仓库名，军官填敌对据点名。",
                  x+(i%4)*cw, f.footer()-64+(i/4)*23,cw-3,
                  !this.waiting() && this.employeeToken!=null && !this.selectedEmployees.isEmpty(), () -> this.batch(command));
         }
         this.addAction("上一页", "翻页保留勾选。", x, f.footer(), 48, this.listPage>0 && !this.waiting(), () -> this.page(-1));
         this.addAction("下一页", "翻页保留勾选。", x+51, f.footer(), 48, this.listPage<this.maxPage() && !this.waiting(), () -> this.page(1));
         this.addAction("本页全选", "勾选当前页。", x+102, f.footer(), 62, !this.waiting(), () -> {
            this.employees.stream().skip(start).limit(per).forEach(r -> this.selectedEmployees.add(r.id())); this.clearAndInit();
         });
         this.addAction("刷新", "重新获取服务器员工名单。", x+167, f.footer(), 44, !this.waiting(), ManagerScreen::requestEmployees);
         this.addAction("返回", "返回人员管理。", f.right()-66, f.footer(), 58, true, this::close);
      }
      private void batch(EmployeeBatch.Command command) {
         if(this.waiting() || this.employeeToken==null || this.selectedEmployees.isEmpty()) return;
         var buf=PacketByteBufs.create(); buf.writeUuid(this.employeeToken); buf.writeByte(command.ordinal()+1);
         buf.writeVarInt(this.selectedEmployees.size()); this.selectedEmployees.forEach(buf::writeUuid);
         buf.writeString(this.workSite,64); buf.writeString(this.workDestination,64); buf.writeString(this.workVariant,64);
         this.submittedAt=System.nanoTime(); this.notice="批量指令已发送，等待执行计数…";
         ClientPlayNetworking.send(EMPLOYEE_ACTION,buf); this.clearAndInit();
      }

      private void initLight(UiMetrics.Frame f, int x, int w) {
         int column = w / LIGHT_KINDS.size();
         for (int i = 0; i < LIGHT_KINDS.size(); i++) {
            final int kind = i;
            this.addAction(LIGHT_KINDS.get(i), i == 0 ? "生成无归属的自由民。" : "生成有归属的轻量单位。",
                  x + i * column, 73, column - 4, i != this.lightKind && !this.waiting(), () -> {
                     this.lightKind = kind;
                     if (kind == 0) this.owner = "";
                     this.clearAndInit();
                  });
         }
         this.addAction("−", "减少数量。", x, 101, 25, this.lightCount > 1 && !this.waiting(), () -> this.changeCount(-1));
         this.addAction("数量：" + this.lightCount + " / 8", "每次最多生成八名。", x + 29, 101, 91, false, () -> {});
         this.addAction("+", "增加数量。", x + 124, 101, 25, this.lightCount < 8 && !this.waiting(), () -> this.changeCount(1));
         TextFieldWidget ownerField = new TextFieldWidget(this.textRenderer, x, 130, w, 19, Text.literal("归属玩家"));
         ownerField.setMaxLength(16);
         ownerField.setTextPredicate(value -> value.matches("[A-Za-z0-9_]{0,16}"));
         ownerField.setText(this.owner);
         ownerField.setPlaceholder(Text.literal(this.lightKind == 0 ? "自由民不指定归属" : "归属玩家名（留空为自己）"));
         ownerField.setEditable(this.lightKind != 0 && !this.waiting());
         ownerField.setChangedListener(value -> this.owner = value);
         this.addDrawableChild(ownerField);
         this.addAction("在当前位置生成轻量 Bot · " + this.lightCount + " 名" + LIGHT_KINDS.get(this.lightKind),
               "服务端会重新检查管理员权限和这个维度的安全落点。", x, 159, w,
               !this.waiting() && this.lightSupported(), this::submitLight);
      }

      private void changeCount(int step) {
         this.lightCount = Math.max(1, Math.min(8, this.lightCount + step));
         this.clearAndInit();
      }

      private static String presetLabel(SpawnPreset preset, boolean creating) {
         return switch (preset) {
            case STANDARD -> creating ? "随机职业" : "普通居民";
            case STEWARD -> "管家";
            case CRAFT_GROUP -> "工匠";
            default -> SpawnPreset.professionLabel(BotOccupation.Profession.valueOf(preset.name()));
         };
      }

      private void submit(SpawnPreset preset, String name) {
         if (this.waiting() || !ClientPlayNetworking.canSend(MANAGE)) return;
         PacketByteBuf buf = PacketByteBufs.create();
         buf.writeUuid(this.parent.view.session());
         buf.writeByte(name == null ? 0 : 1);
         if (name == null) buf.writeByte(preset.ordinal()); else buf.writeString(name, 16);
         this.sendManage(MANAGE, buf);
      }

      private void submitLight() {
         if (this.waiting() || !this.lightSupported()) return;
         PacketByteBuf buf = PacketByteBufs.create();
         buf.writeUuid(this.parent.view.session());
         buf.writeByte(this.lightKind);
         buf.writeByte(this.lightCount);
         buf.writeString(this.lightKind == 0 ? "" : this.owner, 16);
         this.sendManage(SPAWN_LIGHT, buf);
      }

      private void sendManage(Identifier channel, PacketByteBuf buf) {
         this.submittedAt = System.nanoTime();
         this.notice = "请求已发送，正在等待服务器检查安全落点…";
         ClientPlayNetworking.send(channel, buf);
         this.clearAndInit();
      }

      @Override
      public void tick() {
         if (this.waiting() && System.nanoTime() - this.submittedAt >= 30_000_000_000L) {
            this.submittedAt = 0;
            this.notice = "未收到服务器回执。先查看聊天或刷新列表，避免重复生成。";
            StaffClient.requestStaff();
            this.clearAndInit();
         }
      }

      @Override
      public boolean mouseScrolled(double x, double y, double amount) {
         var f = this.frame();
         if (amount != 0 && this.tab != ManagerTab.LIGHT && f.inList(x, y, 72)) {
            this.page(amount > 0 ? -1 : 1);
            return true;
         }
         return super.mouseScrolled(x, y, amount);
      }

      @Override
      public void render(DrawContext context, int mouseX, int mouseY, float delta) {
         this.renderBackground(context);
         var f = this.frame();
         BotScreenUi.panel(context, f.left(), 6, f.right(), this.height - 6);
         BotScreenUi.title(context, this.textRenderer, this.title, f, 14);
         int tabs = Math.max(1, this.tabs().size());
          int slot = Math.max(0, this.tabs().indexOf(this.tab));
         int cell = (f.width() - 14) / tabs;
         int marker = f.left() + 7 + slot * cell;
         context.fill(marker, 55, marker + cell - 3, 57, 0xFF71C9B7);
         String location = switch (this.tab) {
            case FORMAL -> "当前位置附近生成 · 正式居民 " + this.parent.view.roster().size() + " / " + Roster.MAX;
            case LIGHT -> "当前位置附近生成 · 选择类型、数量与归属";
            case ROSTER -> "已登记者按保存位置恢复上线";
             case EMPLOYEES -> "已选 " + this.selectedEmployees.size() + " 名 · 正式 / 轻量员工统一下令";
         };
         BotScreenUi.label(context, this.textRenderer, location, f.left() + 8, 59, f.width() - 16, BotScreenUi.MUTED);
         if (this.tab != ManagerTab.LIGHT && this.entries() == 0) {
            BotScreenUi.label(context, this.textRenderer, this.tab == ManagerTab.EMPLOYEES ? "暂无直属员工。" : "暂无已登记的正式居民。", f.left() + 8, this.tab == ManagerTab.EMPLOYEES ? 104 : 80, f.width() - 16, BotScreenUi.MUTED);
         }
         if (this.tab != ManagerTab.LIGHT) {
            BotScreenUi.label(context, this.textRenderer, (this.listPage + 1) + " / " + (this.maxPage() + 1),
                  f.left() + (this.tab == ManagerTab.EMPLOYEES ? 8 : 126), f.footer() + (this.tab == ManagerTab.EMPLOYEES ? -79 : 5), f.width() - 200, BotScreenUi.MUTED);
         }
         if (!this.notice.isBlank()) {
            BotScreenUi.label(context, this.textRenderer, this.notice, f.left() + 8, f.footer() - 16, f.width() - 16,
                  this.waiting() ? BotScreenUi.ACCENT : BotScreenUi.TEXT);
         }
         super.render(context, mouseX, mouseY, delta);
      }

      @Override
      public void close() { if (this.client != null) this.client.setScreen(this.parent); }

      @Override
      public boolean shouldPause() { return false; }
   }


   private record Row(
      UUID id, String name, String status, String actual, String recommendation, long remaining, String practice, String draft, int payable, int baseCents
   ) {
   }

   private static final class StaffScreen extends Screen {
      private static final List<String> PAGES = List.of("家庭人员", "军队", "招募", "买断", "发薪", "家庭账户");
      private final StaffClient.View view;
      private int page;
      private int offset;
      private int bodyShift;
      private StaffClient.Row editing;
      private long openedAt;
      private int payOffset;
      private String fundingValue = "";

      private StaffScreen(StaffClient.View var1, int var2) {
         super(Text.literal("BotMod · 人员管理"));
         this.view = var1;
         this.page = var2;
         this.payOffset = var1.payOffset();
      }

      private int left() {
         return Math.max(6, (this.width - 402) / 2);
      }

      private int panel() {
         return Math.min(402, this.width - 12);
      }

      @Override
      protected void init() {
         if (this.openedAt == 0L && this.client != null && this.client.world != null) {
            this.openedAt = this.client.world.getTime();
         }

         boolean var1 = ClientPlayNetworking.canSend(StaffClient.JOB_ACTION);
         boolean var2 = WorkerClient.available();
         boolean var3 = DiplomacyScreen.available();
         int total = PAGES.size() + (var1 ? 1 : 0) + (var2 ? 1 : 0) + (var3 ? 1 : 0);
         int cols = UiMetrics.tabColumns(this.panel() - 10, total, 52);
         int cell = (this.panel() - 10) / cols;
         this.bodyShift = 21 * ((total - 1) / cols);
         for (int index = 0; index < PAGES.size(); index++) {
            final int selected = index;
            this.nav(index, cols, cell, PAGES.get(index), index != this.page, () -> {
               this.page = selected;
               this.offset = 0;
               this.editing = null;
               this.clearAndInit();
            });
         }
         int extra = PAGES.size();
         if (var1) this.nav(extra++, cols, cell, "任务进度", true, () -> this.openJobs(0));
         if (var2) this.nav(extra++, cols, cell, "轻量单位", true, () -> WorkerClient.open(this));
         if (var3) this.nav(extra, cols, cell, "外交／爵位", true, () -> DiplomacyScreen.open(this));

         if (ClientPlayNetworking.canSend(EMPLOYEE_ACTION) || this.view.admin() && ClientPlayNetworking.canSend(StaffClient.MANAGE)) {
            this.addDrawableChild(ButtonWidget.builder(Text.literal("Bot 管理"), var1x -> {
               if (this.client != null) {
                  this.client.setScreen(new StaffClient.ManagerScreen(this, ClientPlayNetworking.canSend(EMPLOYEE_ACTION) ? ManagerTab.EMPLOYEES : ManagerTab.FORMAL, 0));
               }
            }).dimensions(this.left() + this.panel() - 61, 7, 59, 18).build());
         }

         if (ClientPlayNetworking.canSend(StaffClient.STAFF_OPEN)) {
            int var8 = this.left() + this.panel() - (this.view.admin() || ClientPlayNetworking.canSend(EMPLOYEE_ACTION) ? 117 : 57);
            this.addDrawableChild(ButtonWidget.builder(Text.literal("刷新"), var0 -> StaffClient.requestStaff()).dimensions(var8, 7, 52, 18).build());
         }

         if (this.page < 2) {
            this.initStaff();
         }

         if (this.page == 2 || this.page == 3) {
            ButtonWidget var9 = ButtonWidget.builder(Text.literal(this.page == 2 ? "打开招募列表" : "打开买断列表"), var1x -> this.openJobs(this.page))
               .dimensions(this.left() + 12, this.body(116), 110, 20)
               .build();
            var9.active = var1;
            this.addDrawableChild(var9);
         }

         if (this.page == 4 && this.view.ready() && this.view.bank() && ClientPlayNetworking.canSend(StaffClient.PAY_DUE)) {
            this.addDrawableChild(ButtonWidget.builder(Text.literal("发放／补发"), var1x -> {
               PacketByteBuf var2x = PacketByteBufs.create();
               var2x.writeUuid(this.view.session());
               ClientPlayNetworking.send(StaffClient.PAY_DUE, var2x);
            }).dimensions(this.left() + 12, this.body(107), 94, 20).build());
         }

         if (this.page == 4 && this.view.ready() && this.view.bank() && ClientPlayNetworking.canSend(StaffClient.PAY_SCHEDULE)) {
            this.addDrawableChild(ButtonWidget.builder(Text.literal(this.payOffset == 99 ? "开启自动" : "关闭自动"), var1x -> {
               this.payOffset = this.payOffset == 99 ? 0 : 99;
               this.clearAndInit();
            }).dimensions(this.left() + 12, this.body(132), 70, 20).build());
            if (this.payOffset != 99) {
               this.addDrawableChild(ButtonWidget.builder(Text.literal("−1 日"), var1x -> {
                  this.payOffset = Math.max(-5, this.payOffset - 1);
                  this.clearAndInit();
               }).dimensions(this.left() + 88, this.body(132), 47, 20).build());
               this.addDrawableChild(ButtonWidget.builder(Text.literal("+1 日"), var1x -> {
                  this.payOffset = Math.min(5, this.payOffset + 1);
                  this.clearAndInit();
               }).dimensions(this.left() + 140, this.body(132), 47, 20).build());
            }

            ButtonWidget var10 = ButtonWidget.builder(Text.literal("保存设定"), var1x -> {
               PacketByteBuf var2x = PacketByteBufs.create();
               var2x.writeUuid(this.view.session());
               var2x.writeByte(this.payOffset);
               ClientPlayNetworking.send(StaffClient.PAY_SCHEDULE, var2x);
            }).dimensions(this.left() + 193, this.body(132), 75, 20).build();
            var10.active = this.payOffset != this.view.payOffset();
            this.addDrawableChild(var10);
         }

         if (this.page == 5 && this.view.physicalCash() >= 0 && ClientPlayNetworking.canSend(StaffClient.FUND_CASH)) {
            this.addDrawableChild(ButtonWidget.builder(Text.literal("入库手持一张纸币"), var1x -> {
               PacketByteBuf var2x = PacketByteBufs.create();
               var2x.writeUuid(this.view.session());
               ClientPlayNetworking.send(StaffClient.FUND_CASH, var2x);
            }).dimensions(this.left() + 12, this.body(136), 125, 20).build());
         }

         if (this.page == 5 && this.view.bank() && this.view.balance().isEmpty() && ClientPlayNetworking.canSend(StaffClient.OPEN)) {
            this.addDrawableChild(
               ButtonWidget.builder(Text.literal("开立银行家庭账户"), var1x -> this.confirmOpening()).dimensions(this.left() + 12, this.body(107), 124, 20).build()
            );
         }

         if (this.page == 5 && this.view.bank() && !this.view.balance().isEmpty() && ClientPlayNetworking.canSend(StaffClient.FUND)) {
            TextFieldWidget var11 = new TextFieldWidget(this.textRenderer, this.left() + 12, this.body(107), 96, 20, Text.literal("拨款金额"));
            var11.setMaxLength(10);
            var11.setTextPredicate(var0 -> var0.matches("[0-9]{0,10}"));
            var11.setPlaceholder(Text.literal("整数央行券"));
            var11.setText(this.fundingValue);
            ButtonWidget var12 = ButtonWidget.builder(Text.literal("预览拨款"), var1x -> this.confirmFunding(Integer.parseInt(this.fundingValue)))
               .dimensions(this.left() + 114, this.body(107), 86, 20)
               .build();
            var12.active = validFunding(this.fundingValue);
            var11.setChangedListener(var2x -> {
               this.fundingValue = var2x;
               var12.active = validFunding(var2x);
            });
            this.addDrawableChild(var11);
            this.addDrawableChild(var12);
         }
      }

      private void nav(int index, int cols, int cell, String label, boolean active, Runnable action) {
         this.addDrawableChild(BotScreenUi.button(this.textRenderer, label, label, this.left() + 5 + index % cols * cell,
            29 + index / cols * 21, cell - 3, 19, active, action));
      }

      private int body(int y) { return y + this.bodyShift; }

      private void openJobs(int var1) {
         if (this.client != null && ClientPlayNetworking.canSend(StaffClient.JOB_ACTION)) {
            StaffClient.JobsScreen var2 = new StaffClient.JobsScreen(this);
            var2.page = var1;
            this.client.setScreen(var2);
            var2.send(0, null);
         }
      }

      private List<Optional<StaffClient.Row>> rows() {
         return this.page == 0 ? this.view.household() : this.view.military();
      }

      private int visibleWorkers() {
         return Math.max(1, UiMetrics.visibleRows(this.body(95), this.height - 30, 19, 17, 12) - 1);
      }

      private void initStaff() {
         this.offset = Math.min(this.offset, Math.max(0, this.rows().size() - 1 - this.visibleWorkers()));
         int var1 = this.left() + 8;
         if (this.view.ready() && ClientPlayNetworking.canSend(StaffClient.TERMS)) {
            int var2 = Math.min(126, this.panel() / 3);
            if (this.editing == null) {
               boolean var3 = !this.view.currencies().isEmpty();
               String var4 = var3 ? "列表显示币种：" + this.currencyName() : "银行币种列表不可用";
               int var5 = Math.min(210, this.panel() - 16);
               ButtonWidget var6 = ButtonWidget.builder(Text.literal(this.trimLabel(var4, var5 - 10)), var1x -> {
                  if (this.client != null) {
                     this.client.setScreen(new StaffClient.CurrencyScreen(this));
                  }
               }).dimensions(var1, this.body(56), var5, 19).build();
               var6.active = var3;
               this.addDrawableChild(var6);
            } else {
               TextFieldWidget var9 = new TextFieldWidget(this.textRenderer, var1, this.body(56), var2, 19, Text.literal("工资金额"));
               var9.setMaxLength(17);
               var9.setTextPredicate(var0 -> var0.matches("[0-9]{0,12}(\\.[0-9]{0,4})?"));
               var9.setPlaceholder(Text.literal("工资金额"));
               String var12 = this.editing.recommendation();
               if (var12.matches("[0-9]{1,12}(\\.[0-9]{1,4})?")) {
                  var9.setText(var12);
               }

               this.addDrawableChild(var9);
               this.addDrawableChild(ButtonWidget.builder(Text.literal("保存工资草案"), var2x -> {
                  String var3x = var9.getText();
                  if (this.editing != null && var3x.matches("[0-9]{1,12}(\\.[0-9]{1,4})?")) {
                     this.submitTerms(this.editing.id(), var3x);
                  }
               }).dimensions(var1 + var2 + 5, this.body(56), 88, 19).build());
               this.addDrawableChild(ButtonWidget.builder(Text.literal("取消"), var1x -> {
                  this.editing = null;
                  this.clearAndInit();
               }).dimensions(var1 + var2 + 97, this.body(56), 43, 19).build());
            }
         }

         for (int var7 = 0; var7 <= this.visibleWorkers(); var7++) {
            int var10 = var7 == 0 ? 0 : this.offset + var7;
            if (var10 >= this.rows().size()) {
               break;
            }

            StaffClient.Row var13 = this.rows().get(var10).orElse(null);
            if (var13 != null && this.view.ready() && (ClientPlayNetworking.canSend(StaffClient.TERMS) || this.canFees())) {
               boolean var14 = var7 == 0;
               this.addDrawableChild(
                  ButtonWidget.builder(Text.literal(this.canFees() ? "费用" : "编辑"), var3x -> this.rowActions(var13, var14))
                     .dimensions(this.left() + this.panel() - 48, this.body(95) + var7 * 19, 39, 17)
                     .build()
               );
            }
         }

         if (ClientPlayNetworking.canSend(StaffClient.JOB_ACTION)
            && this.rows().stream().flatMap(Optional::stream).anyMatch(var0 -> var0.status().equals("WAGED"))) {
            this.addDrawableChild(
               ButtonWidget.builder(Text.literal("解雇…"), var1x -> this.openJobs(4))
                  .dimensions(this.left() + this.panel() - 64, this.height - 25, 56, 17)
                  .build()
            );
         }

         if (this.rows().size() > 1 + this.visibleWorkers()) {
            ButtonWidget var8 = ButtonWidget.builder(Text.literal("上一页"), var1x -> {
               this.offset = Math.max(0, this.offset - this.visibleWorkers());
               this.clearAndInit();
            }).dimensions(var1, this.height - 25, 56, 17).build();
            var8.active = this.offset > 0;
            this.addDrawableChild(var8);
            ButtonWidget var11 = ButtonWidget.builder(Text.literal("下一页"), var1x -> {
               this.offset = this.offset + this.visibleWorkers();
               this.clearAndInit();
            }).dimensions(var1 + 61, this.height - 25, 56, 17).build();
            var11.active = this.offset + this.visibleWorkers() < this.rows().size() - 1;
            this.addDrawableChild(var11);
         }
      }

      private boolean canFees() {
         return this.view.fees() && ClientPlayNetworking.canSend(StaffClient.FEE_DRAFT);
      }

      private void rowActions(StaffClient.Row var1, boolean var2) {
         if (this.client != null) {
            if (this.canFees()) {
               this.client.setScreen(new StaffClient.FeeScreen(this, var1, null, ""));
            } else if (var1.status().equals("WAGED") && ClientPlayNetworking.canSend(StaffClient.APPOINT)) {
               String var3 = this.assignmentAction(var2);
               this.client.setScreen(new ConfirmScreen(var3x -> {
                  this.client.setScreen(this);
                  if (var3x) {
                     this.editing = var1;
                     this.clearAndInit();
                  } else {
                     this.appoint(var1, var2, this);
                  }
               }, Text.literal(var1.name()), Text.literal("选择编辑项目"), Text.literal("工资"), Text.literal(var3)));
            } else {
               this.editing = var1;
               this.clearAndInit();
            }
         }
      }

      private String assignmentAction(boolean var1) {
         return var1 ? "卸任" : (this.page == 1 ? "任命军官" : "任命管家");
      }

      private void appoint(StaffClient.Row var1, boolean var2, Screen var3) {
         boolean var4 = this.page == 1;
         this.client.setScreen(new ConfirmScreen(var5 -> {
            if (!var5) {
               this.client.setScreen(var3);
            } else {
               this.client.setScreen(this);
               PacketByteBuf var6 = PacketByteBufs.create();
               var6.writeUuid(this.view.session());
               var6.writeUuid(var1.id());
               var6.writeBoolean(var4);
               var6.writeBoolean(var2);
               ClientPlayNetworking.send(StaffClient.APPOINT, var6);
            }
         }, Text.literal("确认" + this.assignmentAction(var2) + "？"), Text.literal(var1.name() + " · 不改变合同和技能")));
      }

      private boolean isHead(StaffClient.Row var1) {
         return !this.rows().isEmpty() && this.rows().get(0).filter(var1x -> var1x.id().equals(var1.id())).isPresent();
      }

      private void submitTerms(UUID var1, String var2) {
         if (ClientPlayNetworking.canSend(StaffClient.TERMS)) {
            PacketByteBuf var3 = PacketByteBufs.create();
            var3.writeUuid(this.view.session());
            var3.writeBoolean(var1 == null);
            if (var1 != null) {
               var3.writeUuid(var1);
            }

            var3.writeString(var2, 48);
            ClientPlayNetworking.send(StaffClient.TERMS, var3);
         }
      }

      private String trimLabel(String var1, int var2) {
         return this.textRenderer.trimToWidth(var1, Math.max(0, var2));
      }

      private String currencyName() {
         return this.view
            .currencies()
            .stream()
            .filter(var1 -> var1.id().equals(this.view.currency()))
            .findFirst()
            .map(StaffCurrencies.Choice::name)
            .orElse("note".equals(this.view.currency()) ? "央行券" : this.view.currency());
      }

      private String countdown(long var1) {
         if (var1 == Long.MIN_VALUE) {
            return "未排期";
         } else {
            long var3 = this.client != null && this.client.world != null ? this.client.world.getTime() : this.openedAt;
            long var5 = var1 - Math.max(0L, var3 - this.openedAt);
            if (var5 < -120000L) {
               return "欠薪";
            } else if (var5 <= 0L) {
               return "宽限期";
            } else {
               return var5 >= 24000L ? var5 / 24000L + " 游戏日" : Math.max(1L, (var5 + 1199L) / 1200L) + " 分钟";
            }
         }
      }

      private void drawStaff(DrawContext var1, int var2) {
         if (!this.view.ready()) {
            var1.drawTextWithShadow(this.textRenderer, "人员账本不可用", var2, this.body(81), 16742263);
         } else {
            int var3 = this.panel() - 65;
            StaffClient.Row var4 = this.rows().isEmpty() ? null : this.rows().get(0).orElse(null);
            String var5 = var4 != null && !var4.practice().isBlank() ? (this.page == 0 ? "管家：" : "军官：") + var4.practice() : "人员 / 身份";
            var1.drawTextWithShadow(this.textRenderer, this.textRenderer.trimToWidth(var5, Math.max(0, var3 / 3 - 3)), var2, this.body(81), 10211060);
            var1.drawTextWithShadow(this.textRenderer, "合同工资", var2 + var3 / 3, this.body(81), 10211060);
            var1.drawTextWithShadow(
               this.textRenderer, this.textRenderer.trimToWidth("推荐 · " + this.currencyName(), Math.max(0, var3 * 3 / 10 - 3)), var2 + var3 / 2, this.body(81), 10211060
            );
            var1.drawTextWithShadow(this.textRenderer, "下次发薪", var2 + var3 * 4 / 5, this.body(81), 10211060);

            for (int var6 = 0; var6 <= this.visibleWorkers(); var6++) {
               int var7 = var6 == 0 ? 0 : this.offset + var6;
               if (var7 >= this.rows().size()) {
                  break;
               }

               StaffClient.Row var8 = this.rows().get(var7).orElse(null);
               int var9 = this.body(99) + var6 * 19;
               BotScreenUi.card(var1, var2 - 4, var9 - 4, this.panel() - 16, 17, var6 == 0);
               String var10 = var6 == 0 ? (this.page == 0 ? "管家 " : "军官 ") : "";
               if (var8 == null) {
                  var1.drawTextWithShadow(this.textRenderer, var10 + "— 空缺", var2, var9, 13227231);
               } else {
                  String var11 = var10 + var8.name() + (var6 == 0 ? "" : " · " + UiMetrics.readable(var8.status()));
                  this.column(var1, var11, var2, var9, var3 / 3 - 3);
                  this.column(var1, var8.actual().isEmpty() ? "—" : var8.actual(), var2 + var3 / 3, var9, var3 / 6 - 3);
                  this.column(var1, var8.recommendation().isEmpty() ? "暂无报价" : var8.recommendation(), var2 + var3 / 2, var9, var3 * 3 / 10 - 3);
                  this.column(var1, this.countdown(var8.remaining()), var2 + var3 * 4 / 5, var9, var3 / 5 - 2);
               }
            }
         }
      }

      private void column(DrawContext var1, String var2, int var3, int var4, int var5) {
         BotScreenUi.label(var1, this.textRenderer, var2, var3, var4, var5, BotScreenUi.TEXT);
      }

      private static boolean validFunding(String var0) {
         if (var0 != null && !var0.isEmpty()) {
            long var1 = Long.parseLong(var0);
            return var1 >= 1L && var1 <= 1000000000L;
         } else {
            return false;
         }
      }

      private void confirmFunding(int var1) {
         if (this.client != null && ClientPlayNetworking.canSend(StaffClient.FUND)) {
            this.client.setScreen(new ConfirmScreen(var2 -> {
               this.client.setScreen(this);
               if (var2) {
                  PacketByteBuf var3 = PacketByteBufs.create();
                  var3.writeUuid(this.view.session());
                  var3.writeInt(var1);
                  ClientPlayNetworking.send(StaffClient.FUND, var3);
               }
            }, Text.literal("确认拨款？"), Text.literal("从你的个人银行储蓄划出 " + var1 + " 央行券，转入家庭银行账户。")));
         }
      }

      private void confirmOpening() {
         if (this.client != null && ClientPlayNetworking.canSend(StaffClient.OPEN)) {
            this.client.setScreen(new ConfirmScreen(var1 -> {
               this.client.setScreen(this);
               if (var1) {
                  PacketByteBuf var2 = PacketByteBufs.create();
                  var2.writeUuid(this.view.session());
                  ClientPlayNetworking.send(StaffClient.OPEN, var2);
               }
            }, Text.literal("开立银行家庭账户？"), Text.literal("只建立账户，不扣款。")));
         }
      }

      @Override
      public void render(DrawContext context, int mouseX, int mouseY, float delta) {
         this.renderBackground(context);
         BotScreenUi.panel(context, this.left(), 4, this.left() + this.panel(), this.height - 6);
         BotScreenUi.label(context, this.textRenderer, this.title.getString(), this.left() + 10, 12, this.panel() - 135, BotScreenUi.TEXT);
         int var5 = this.left() + 12;
         int var6 = this.body(62);
         switch (this.page) {
            case 0:
            case 1:
               this.drawStaff(context, var5);
               break;
            case 2:
               context.drawTextWithShadow(this.textRenderer, "雇佣 · 按周期支付，不转移归属", var5, var6, 10211060);
               context.drawTextWithShadow(this.textRenderer, "职业／合同月薪／发薪周期／Bot 确认", var5, var6 + 18, 13227231);
               context.drawTextWithShadow(this.textRenderer, "当前计价：" + this.currencyName(), var5, var6 + 34, 16777215);
               context.drawTextWithShadow(this.textRenderer, "列表里可选人并查看实际工资和付款上限。", var5, var6 + 75, 15782040);
               break;
            case 3:
               context.drawTextWithShadow(this.textRenderer, "买断 · 一次性成交，另有月津贴", var5, var6, 10211060);
               context.drawTextWithShadow(this.textRenderer, "Bot 自愿挂牌／成交币种与总价／锁定赎身价", var5, var6 + 18, 13227231);
               context.drawTextWithShadow(this.textRenderer, "由双方确认；仅在到账后改归属。", var5, var6 + 75, 15782040);
               break;
            case 4:
               context.drawTextWithShadow(this.textRenderer, "服务器运行月：第 " + this.view.month() + " 月 · 第 " + this.view.day() + " 天", var5, var6, 10211060);
               context.drawTextWithShadow(
                  this.textRenderer, "可提前 " + this.view.early() + " · 正常应发 " + this.view.due() + " · 欠薪 " + this.view.overdue(), var5, var6 + 18, 13227231
               );
               String var8 = this.payOffset == 99
                  ? "关闭"
                  : (this.payOffset == 0 ? "到期日" : (this.payOffset < 0 ? "提前 " : "延后 ") + Math.abs(this.payOffset) + " 游戏日");
               context.drawTextWithShadow(this.textRenderer, "自动发薪：" + var8 + (this.payOffset != this.view.payOffset() ? "（未保存）" : ""), var5, this.body(158), 10211060);
               context.drawTextWithShadow(this.textRenderer, "前后各 5 游戏日为正常发薪期，逾期仍可补发。", var5, this.body(174), 13227231);
               break;
            case 5:
               String var7 = !this.view.bank() ? "银行接口不可用" : (this.view.balance().isEmpty() ? "尚无可显示余额" : "央行券 " + this.view.balance());
               context.drawTextWithShadow(this.textRenderer, "银行家庭账户： " + var7, var5, var6, 10211060);
               context.drawTextWithShadow(
                  this.textRenderer, "家庭现金库：" + (this.view.physicalCash() < 0 ? "不可用" : this.view.physicalCash() + " 央行券"), var5, var6 + 20, 13227231
               );
         }

         super.render(context, mouseX, mouseY, delta);
      }

      @Override
      public boolean mouseScrolled(double x, double y, double amount) {
         if (this.page < 2 && amount != 0 && y >= this.body(95) && y < this.height - 26
               && x >= this.left() && x < this.left() + this.panel()) {
            int limit = Math.max(0, this.rows().size() - 1 - this.visibleWorkers());
            int next = Math.max(0, Math.min(limit, this.offset + (amount > 0 ? -1 : 1)));
            if (next != this.offset) {
               this.offset = next;
               this.clearAndInit();
            }
            return true;
         }
         return super.mouseScrolled(x, y, amount);
      }

      @Override
      public boolean shouldPause() {
         return false;
      }
   }

   private record View(
      UUID session,
      boolean expanded,
      boolean fees,
      long month,
      int day,
      boolean bank,
      String balance,
      int physicalCash,
      boolean ready,
      String currency,
      int payOffset,
      int early,
      int due,
      int overdue,
      List<Optional<StaffClient.Row>> household,
      List<Optional<StaffClient.Row>> military,
      List<StaffCurrencies.Choice> currencies,
      Map<String, WagePricing.Quote> quotes,
      boolean admin,
      List<StaffClient.ManagerRow> roster
   ) {
   }
}
