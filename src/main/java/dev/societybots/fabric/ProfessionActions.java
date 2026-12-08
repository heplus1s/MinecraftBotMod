package dev.societybots.fabric;

import dev.societybots.core.BotOccupation;
import dev.societybots.core.Employment;
import dev.societybots.core.ProfessionOrderText;
import dev.societybots.core.ResidentAuthority;
import dev.societybots.core.StaffTables;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

final class ProfessionActions {
   private static final Pattern COORDS = Pattern.compile("^(?:坐标\\s*[:：]?\\s*)?(-?\\d{1,8})[ ,，]+(-?\\d{1,4})[ ,，]+(-?\\d{1,8})[。！!]?$");
   private static final Map<MinecraftServer, ProfessionActions.State> STATES = new WeakHashMap<>();
   private static final Pattern CONTROL = Pattern.compile("^(确认工单|取消工单)\\s+([a-f0-9]{8})[。！!]?$");
   private static final Pattern UNCLEAR = Pattern.compile(
      "^[@＠][A-Za-z0-9_]{1,16}[，,：:\\s]+(?:请|帮我)?(?=.*(?:种地|种田|耕作|开垦|播种|收割|钓鱼|剪羊毛|喂养|繁殖|盘点|加工|做账|搬运)).{1,150}$"
   );

   private ProfessionActions() {
   }

   private static ProfessionActions.State state(MinecraftServer var0) {
      return STATES.computeIfAbsent(var0, var0x -> new ProfessionActions.State());
   }

   static void install() {
      ServerLifecycleEvents.SERVER_STOPPING.register(var0 -> {
         ProfessionActions.State var1 = STATES.remove(var0);
         if (var1 != null) {
            var1.jobs.values().forEach(ProfessionActions.Job::halt);
         }
      });
      ServerTickEvents.END_SERVER_TICK
         .register(
            var0 -> {
               ProfessionActions.State var1 = STATES.get(var0);
               if (var1 != null) {
                  long var2 = var0.getOverworld().getTime();
                  if (var0.getTicks() % 100 == 0) {
                     var1.drafts
                        .values()
                        .removeIf(
                           var3 -> var3.expires() <= var2
                              || !LiveHiring.human(var3.owner())
                              || var0.getPlayerManager().getPlayer(var3.owner().getUuid()) != var3.owner()
                        );
                  }

                  Iterator var4 = var1.jobs.values().iterator();

                  while (var4.hasNext()) {
                     ProfessionActions.Job var5 = (ProfessionActions.Job)var4.next();
                     if (!tick(var5)) {
                        var5.halt();
                        var4.remove();
                     }
                  }
               }
            }
         );
   }

   static boolean busy(MinecraftServer var0, UUID var1) {
      ProfessionActions.State var2 = STATES.get(var0);
      return var2 != null && var2.jobs.containsKey(var1);
   }

   static boolean controlsMotion(MinecraftServer var0, UUID var1) {
      ProfessionActions.State var2 = STATES.get(var0);
      ProfessionActions.Job var3 = var2 == null ? null : var2.jobs.get(var1);
      return var3 != null && !var3.resting;
   }

   static boolean pendingOrder(MinecraftServer server, UUID bot) {
      var state = STATES.get(server);
      if (state == null) return false;
      long now = server.getOverworld().getTime();
      if (state.drafts.values().stream().anyMatch(d -> d.bot().getUuid().equals(bot) && d.expires() > now
            && server.getPlayerManager().getPlayer(d.owner().getUuid()) == d.owner()
            && member(d.owner(), bot) != null)) return true;
      var actor = server.getPlayerManager().getPlayer(bot);
      return actor != null && state.coordinates.values().stream().anyMatch(d -> d.bot().equals(actor.getName().getString())
            && d.expires() > now && server.getPlayerManager().getPlayer(d.owner().getUuid()) == d.owner()
            && member(d.owner(), bot) != null);
   }

   private static boolean general(BotOccupation.Profession var0) {
      return switch (var0) {
         case ARMORER, BUTCHER, CARTOGRAPHER, CLERIC, FARMER, FISHERMAN, FLETCHER, LEATHERWORKER, LIBRARIAN, MASON, SHEPHERD, TOOLSMITH, WEAPONSMITH, TRANSPORTER, CLERK, HOUSEHOLD_STEWARD -> true;
         default -> false;
      };
   }

   private static boolean byDepot(BotOccupation.Profession var0) {
      return var0 == BotOccupation.Profession.HOUSEHOLD_STEWARD || var0 == BotOccupation.Profession.CLERK || var0 == BotOccupation.Profession.TRANSPORTER;
   }

   private static List<String> variants(BotOccupation.Profession var0) {
      return switch (var0) {
         case FARMER -> List.of("小麦", "胡萝卜", "马铃薯", "甜菜根");
         case FISHERMAN -> List.of("fish");
         case SHEPHERD -> List.of("shear");
         case TRANSPORTER, CLERK, HOUSEHOLD_STEWARD -> List.of();
         default -> List.copyOf(CraftProfessions.variants(var0));
      };
   }

   private static boolean supports(BotOccupation.Profession var0, String var1) {
      return switch (var0) {
         case FARMER -> FarmProfession.supports(var1);
         case FISHERMAN -> Set.of("", "fish", "钓鱼").contains(var1);
         case SHEPHERD -> ProfessionOrderText.supportsHusbandry(var1);
         case TRANSPORTER -> Identifier.tryParse(var1) != null && !var1.isBlank();
         case CLERK, HOUSEHOLD_STEWARD -> var1.isEmpty();
         default -> CraftProfessions.supports(var0, var1);
      };
   }

   private static StaffEconomy.SignedWorker member(ServerPlayerEntity var0, UUID var1) {
      return StaffEconomy.read(var0).civilianWork(var1);
   }

   static List<ProfessionActions.UiJob> uiJobs(ServerPlayerEntity var0) {
      if (!LiveHiring.human(var0)) {
         return List.of();
      } else {
         try {
            StaffEconomy.Snapshot var1 = StaffEconomy.read(var0);
            if (!var1.ready()) {
               return List.of();
            } else {
               List<String> var2 = List.copyOf(WorkSites.all(var0, WorkSites.Kind.AREA).keySet());
               List<String> var3 = List.copyOf(WorkSites.all(var0, WorkSites.Kind.DEPOT).keySet());
               List<String> var4 = List.copyOf(WorkSites.all(var0, WorkSites.Kind.HOSTILE_SITE).keySet());
               LinkedHashMap<UUID, StaffTables.Entry> var5 = new LinkedHashMap<>();
               Stream.concat(var1.tables().household().stream(), var1.tables().military().stream())
                  .filter(var0x -> var0x.member() != null)
                  .forEach(
                     var2x -> {
                        StaffTables.Entry var3x = var2x.member();
                        StaffEconomy.SignedWorker var4x = var1.civilian(var3x.id());
                        StaffTables.Entry var5x = var2x.seat() == StaffTables.Seat.STEWARD
                              && var4x != null
                              && var4x.role().profession() != BotOccupation.Profession.NONE
                           ? var4x.member()
                           : var3x;
                        var5.putIfAbsent(var5x.id(), var5x);
                     }
                  );
               return var5.values()
                  .stream()
                  .filter(
                     var0x -> general(var0x.role().profession())
                        || Set.of(
                              BotOccupation.Profession.MINER,
                              BotOccupation.Profession.BUILDER,
                              BotOccupation.Profession.OFFICER,
                              BotOccupation.Profession.SOLDIER,
                              BotOccupation.Profession.CAVALRY,
                              BotOccupation.Profession.HOUSEHOLD_STEWARD
                           )
                           .contains(var0x.role().profession())
                  )
                  .filter(var1x -> SocietyBotsMod.isRegisteredOrdinary(var0.getServer().getPlayerManager().getPlayer(var1x.id())))
                  .map(
                     var3x -> {
                        BotOccupation.Profession var4x = var3x.role().profession();
                        return new ProfessionActions.UiJob(
                           var3x.name(),
                           var4x.name().toLowerCase(Locale.ROOT),
                           var4x == BotOccupation.Profession.TRANSPORTER || var4x == BotOccupation.Profession.MINER,
                           variants(var4x),
                           var4x == BotOccupation.Profession.OFFICER ? var4 : (byDepot(var4x) ? var3 : var2),
                           var3
                        );
                     }
                  )
                  .limit(64L)
                  .toList();
            }
         } catch (IllegalArgumentException | IOException var6) {
            return List.of();
         }
      }
   }

   static Set<String> uiActiveCodes(ServerPlayerEntity var0) {
      ProfessionActions.State var1 = STATES.get(var0.getServer());
      ArrayList<String> var2 = new ArrayList<>();
      var2.addAll(WorkAssignments.summaries(var0));
      var2.addAll(ConstructionWork.summaries(var0));
      var2.addAll(MilitaryWork.summaries(var0));
      if (var1 != null) {
         var1.jobs.values().stream().filter(var1x -> var1x.order.owner() == var0).map(ProfessionActions::summary).forEach(var2::add);
      }

      LinkedHashSet var4 = new LinkedHashSet();

      for (String var5 : var2) {
         if (var5.matches("^\\[[a-f0-9]{8}\\].*")) {
            var4.add(var5.substring(1, 9));
         }
      }

      return Set.copyOf(var4);
   }

   static List<String> summaries(ServerPlayerEntity var0) {
      ProfessionActions.State var1 = STATES.get(var0.getServer());
      ArrayList<String> var2 = new ArrayList<>();
      var2.addAll(WorkAssignments.summaries(var0));
      var2.addAll(ConstructionWork.summaries(var0));
      var2.addAll(MilitaryWork.summaries(var0));
      if (var1 == null) {
         return var2.stream().limit(32L).toList();
      } else {
         var1.jobs.values().stream().filter(var1x -> var1x.order.owner() == var0).map(ProfessionActions::summary).forEach(var2::add);
         var2.addAll(var1.recent.getOrDefault(var0.getUuid(), new ArrayDeque<>()));
         return var2.stream().limit(32L).toList();
      }
   }

   private static String summary(ProfessionActions.Job var0) {
      return "["
         + var0.order.code()
         + "] "
         + var0.order.bot().getName().getString()
         + (var0.routine ? " · 日常" : "")
         + " · "
         + var0.order.site()
         + " · "
         + var0.done()
         + "/"
         + var0.order.quantity()
         + " · "
         + var0.last;
   }

   static Optional<String> uiPendingCode(ServerPlayerEntity var0) {
      ProfessionActions.State var1 = STATES.get(var0.getServer());
      ProfessionActions.Draft var2 = var1 == null ? null : var1.drafts.get(var0.getUuid());
      return var2 == null ? Optional.empty() : Optional.of(var2.code());
   }

   static boolean handle(ServerPlayerEntity var0, String var1) {
      if (LiveHiring.human(var0) && var1 != null && var1.length() <= 256) {
         String var2 = var1.strip();
         Matcher var3 = COORDS.matcher(var2);
         if (var3.matches()) {
            ProfessionActions.State var4 = STATES.get(var0.getServer());
            ProfessionActions.AwaitingLocation var5 = var4 == null ? null : var4.coordinates.remove(var0.getUuid());
            if (var5 != null && var5.owner() == var0 && var5.expires() > var0.getServer().getOverworld().getTime()) {
               BlockPos var16 = new BlockPos(Integer.parseInt(var3.group(1)), Integer.parseInt(var3.group(2)), Integer.parseInt(var3.group(3)));
               say(var0, planAt(var0, var5.bot(), var5.action(), "临时工区", var5.count(), var5.variant(), "", false, true, var16));
               return true;
            }
         }

         Matcher var12 = CONTROL.matcher(var2);
         if (var12.matches()) {
            ProfessionActions.State var14 = STATES.get(var0.getServer());
            if (var14 == null) {
               return false;
            } else {
               ProfessionActions.Draft var15 = var14.drafts.get(var0.getUuid());
               String var17 = var12.group(2);
               if ((var15 == null || !var15.code().equals(var17))
                  && var14.jobs.values().stream().noneMatch(var2x -> var2x.order.owner() == var0 && var17.equals(var2x.order.code()))) {
                  return false;
               } else {
                  say(var0, var12.group(1).equals("确认工单") ? confirm(var0, var17) : cancel(var0, var17));
                  return true;
               }
            }
         } else {
            Optional var13 = ProfessionOrderText.read(var2);
            if (var13.isPresent()) {
               ProfessionOrderText.Request var6 = (ProfessionOrderText.Request)var13.orElseThrow();
               String var7 = var6.verb();
               if (var7.equals("派工")) {
                  say(var0, dispatchLightWorkers(var0, var6));
                  return true;
               }
               if (var7.equals("卖货")) {
                  var seller=var0.getServer().getPlayerManager().getPlayer(var6.bot());
                  say(var0, IndependentAutonomy.requestSale(var0,seller).reason());
                  return true;
               }
               if (var6.allInventory()) {
                  var bot=var0.getServer().getPlayerManager().getPlayer(var6.bot());
                  if (bot==null || member(var0,bot.getUuid())==null || !ProfessionOrderText.SMELT_IRON.equals(var6.variant())) {
                     say(var0,"需要在线且有你签约的普通雇员。未派工。"); return true;
                  }
                  int quantity=SmeltingProfession.inventoryQuantity(bot);
                  if(quantity==0) { say(var0,"背包里没有可烧炼的粗铁。未派工。"); return true; }
                  var start=ResidentCamp.safeHome(bot);
                  say(var0,planAt(var0,var6.bot(),BotOccupation.Profession.TOOLSMITH,"临时工区",quantity,
                        var6.variant(),"",false,true,start==null?bot.getBlockPos():start));
                  return true;
               }
               if (var7.equals("搬运")) {
                  if (var6.quantity() == 0 || var6.variant().isEmpty()) {
                     say(var0, "要搬哪种物品、多少件？请登记取货箱，再说物品、件数和目的箱「" + var6.destination() + "」。暂未派工。");
                     return true;
                  }
                  say(
                     var0,
                     plan(var0, var6.bot(), BotOccupation.Profession.TRANSPORTER, var6.site(), var6.quantity(), var6.variant(), var6.destination(), false, true)
                  );
                  return true;
               } else if (!var7.equals("盘点") && !var7.equals("做账") && var6.quantity() == 0) {
                  say(var0, "这次做几次？请把地点和次数一起说，例如「@" + var6.bot() + " 去 " + var6.site() + " " + var7 + " 2 次」。暂未派工。");
                  return true;
               } else {
                  ServerPlayerEntity var8 = var0.getServer().getPlayerManager().getPlayer(var6.bot());
                  StaffEconomy.SignedWorker var9 = var8 == null ? null : member(var0, var8.getUuid());
                  if (var9 == null) {
                     say(var0, "需要在线且有你签约的普通雇员。未派工。");
                     return true;
                  } else {
                     BotOccupation.Profession var10 = actionFor(var7, var6.variant(), var9.role().profession());
                     if (var10 == null) {
                        String var18 = !var7.equals("加工") && !var7.equals("工匠") ? "「工作」使用 Bot 的签约专长；请说清楚要种地、钓鱼、剪羊毛、搬运还是做其他工单。" : "请写明支持的制作配方，比如铁镐、石砖、书或箭。";
                        say(var0, var18 + " 未派工。");
                        return true;
                     } else if (var7.equals("开垦") && !var6.variant().isEmpty()) {
                        say(var0, "单独开垦不用指定作物；想开垦并播种，请用「种地」并注明作物。未派工。");
                        return true;
                     } else {
                        String var11 = var10 == BotOccupation.Profession.FARMER
                           ? ProfessionOrderText.farmVariant(var7, var6.variant())
                           : ProfessionOrderText.animalVariant(var7, var6.variant());
                        say(
                           var0,
                           plan(
                              var0,
                              var6.bot(),
                              genericVerb(var7) ? null : var10,
                              var6.site(),
                              var6.quantity() == 0 ? 1 : var6.quantity(),
                              var11,
                              "",
                              false,
                              true
                           )
                        );
                        return true;
                     }
                  }
               }
            } else if (UNCLEAR.matcher(var2).matches()) {
               say(var0, "请点名并说清已登记的地点、任务和次数；搬运还要说物品、数量与目的箱。未派工。");
               return true;
            } else {
               return false;
            }
         }
      } else {
         return false;
      }
   }

   private static String dispatchLightWorkers(ServerPlayerEntity owner,ProfessionOrderText.Request request) {
      var steward=owner.getServer().getPlayerManager().getPlayer(request.bot());
      var role=steward==null?null:ManagedEmployees.leader(owner,steward.getUuid());
      if(role==null || role.profession()!=BotOccupation.Profession.HOUSEHOLD_STEWARD
            || SocietyBotsMod.ordinaryStamp(steward)==null || steward.getServerWorld()!=owner.getServerWorld()
            || member(owner,steward.getUuid())==null) return "需要你当前任命且在线的家庭管家。未派工。";
      var task=ProfessionOrderText.stewardTask(request);
      if(task.isEmpty()) return "请指定已登记的农田。未派工。";
      try {
         var site=WorkSites.get(owner,WorkSites.Kind.AREA,request.destination());
         if(!validPin(owner.getServerWorld(),site)) return "请先登记农田工区，并确保区块已加载。未派工。";
         net.minecraft.util.math.BlockPos farm=null;
         for(var p:BlockPos.iterate(site.position().add(-site.radius(),-4,-site.radius()),site.position().add(site.radius(),4,site.radius()))) {
            if(site.covers(p) && WorkWalk.loaded(owner.getServerWorld(),p)
                  && owner.getServerWorld().getBlockState(p).isOf(net.minecraft.block.Blocks.FARMLAND)
                  && LightWork.ownerWorksite(owner.getServerWorld(),owner.getUuid(),p)) { farm=p.toImmutable(); break; }
         }
         if(farm==null) return "登记工区内没有可用的自有农田。未派工。";
         IndependentAutonomy.playerOrder(steward);
         int assigned=dev.societybots.militia.LightStewardDispatch.dispatch(owner,task.orElseThrow(),farm);
         return "已由管家安排 "+assigned+" 名直属空闲轻量工人去「"+request.destination()+"」种田。";
      } catch(IOException|IllegalArgumentException unavailable) { return "无法读取农田工区。未派工。"; }
   }

   static boolean smelterInUse(ServerWorld world,net.minecraft.block.entity.FurnaceBlockEntity furnace) {
      var state=STATES.get(world.getServer());
      return state!=null && state.jobs.values().stream().anyMatch(job->job.order.world()==world && job.smelting.furnace==furnace);
   }

   static void modelOrder(ServerPlayerEntity var0, String var1, String var2, String var3, int var4, String var5, BlockPos var6) {
      ServerPlayerEntity var7 = var0.getServer().getPlayerManager().getPlayer(var1);
      StaffEconomy.SignedWorker var8 = var7 == null ? null : member(var0, var7.getUuid());
      if (var8 == null) {
         say(var0, "这位 Bot 不在你的签约名单里，未派工。");
      } else {
         BotOccupation.Profession var9 = actionFor(var2, var5, var8.role().profession());
         if (var9 == null) {
            say(var0, "请说清要制作的物品或要做的工作。未派工。");
         } else {
            String var10 = var9 == BotOccupation.Profession.FARMER
               ? ProfessionOrderText.farmVariant(var2, var5)
               : ProfessionOrderText.animalVariant(var2, var5);
            boolean var11 = var3.isBlank() || Set.of("这里", "这儿", "附近", "这附近", "我这里", "我附近").contains(var3);
            say(var0, planAt(var0, var1, var9, var11 ? "临时工区" : var3, var4, var10, "", false, true, var11 ? var6 : null));
         }
      }
   }

   private static boolean genericVerb(String var0) {
      return var0.equals("工作") || var0.equals("做工");
   }

   static BotOccupation.Profession actionFor(String var0, String var1, BotOccupation.Profession var2) {
      if ("烧炼".equals(var0) && ProfessionOrderText.SMELT_IRON.equals(var1)) return BotOccupation.Profession.TOOLSMITH;
      if (var0 == null) {
         return null;
      } else {
         switch (var0.hashCode()) {
            case 661707:
               if (!var0.equals("做工")) {
                  return null;
               }
               break;
            case 673804:
               if (var0.equals("做账")) {
                  return BotOccupation.Profession.CLERK;
               }

               return null;
            case 679749:
               if (var0.equals("加工")) {
                  return recipeAction(var1);
               }

               return null;
            case 699449:
               if (var0.equals("喂养")) {
                  return BotOccupation.Profession.SHEPHERD;
               }

               return null;
            case 765463:
               if (!var0.equals("工作")) {
                  return null;
               }
               break;
            case 766427:
               if (var0.equals("工匠")) {
                  return recipeAction(var1);
               }

               return null;
            case 776358:
               if (var0.equals("开垦")) {
                  return BotOccupation.Profession.FARMER;
               }

               return null;
            case 824316:
               if (var0.equals("收割")) {
                  return BotOccupation.Profession.FARMER;
               }

               return null;
            case 830144:
               if (var0.equals("播种")) {
                  return BotOccupation.Profession.FARMER;
               }

               return null;
            case 831780:
               if (var0.equals("搬运")) {
                  return BotOccupation.Profession.TRANSPORTER;
               }

               return null;
            case 972001:
               if (var0.equals("盘点")) {
                  return BotOccupation.Profession.CLERK;
               }

               return null;
            case 988931:
               if (var0.equals("种地")) {
                  return BotOccupation.Profession.FARMER;
               }

               return null;
            case 996611:
               if (var0.equals("种田")) {
                  return BotOccupation.Profession.FARMER;
               }

               return null;
            case 1029493:
               if (var0.equals("繁殖")) {
                  return BotOccupation.Profession.SHEPHERD;
               }

               return null;
            case 1036775:
               if (var0.equals("耕作")) {
                  return BotOccupation.Profession.FARMER;
               }

               return null;
            case 1219145:
               if (var0.equals("钓鱼")) {
                  return BotOccupation.Profession.FISHERMAN;
               }

               return null;
            case 21314939:
               if (var0.equals("剪羊毛")) {
                  return BotOccupation.Profession.SHEPHERD;
               }

               return null;
            default:
               return null;
         }

         return var2 != null && general(var2) && var2 != BotOccupation.Profession.TRANSPORTER ? var2 : null;
      }
   }

   private static BotOccupation.Profession recipeAction(String var0) {
      if (var0 != null && !var0.isBlank()) {
         BotOccupation.Profession var1 = null;

         BotOccupation.Profession[] var5;
         for (BotOccupation.Profession var2 : var5 = BotOccupation.Profession.values()) {
            if (CraftProfessions.supports(var2, var0)) {
               if (var1 != null) {
                  return null;
               }

               var1 = var2;
            }
         }

         return var1;
      } else {
         return null;
      }
   }

   static String preview(ServerPlayerEntity var0, String var1, String var2, int var3, String var4, String var5) {
      return preview(var0, var1, null, var2, var3, var4, var5);
   }

   static String preview(ServerPlayerEntity var0, String var1, BotOccupation.Profession var2, String var3, int var4, String var5, String var6) {
      return plan(var0, var1, var2, var3, var4, var5, var6, false, false);
   }

   static boolean startRoutine(ServerPlayerEntity var0, String var1, String var2, int var3, String var4, String var5) {
      return startRoutine(var0, var1, null, var2, var3, var4, var5);
   }

   static boolean startRoutine(ServerPlayerEntity var0, String var1, BotOccupation.Profession var2, String var3, int var4, String var5, String var6) {
      return "routine_started".equals(plan(var0, var1, var2, var3, var4, var5, var6 == null ? "" : var6, true, false));
   }

   static boolean stopRoutine(ServerPlayerEntity var0, String var1) {
      ServerPlayerEntity var2 = var0.getServer().getPlayerManager().getPlayer(var1);
      return var2 != null && yieldRoutine(var0, var2.getUuid());
   }

   static boolean yieldRoutine(ServerPlayerEntity var0, UUID var1) {
      ProfessionActions.State var2 = STATES.get(var0.getServer());
      ProfessionActions.Job var3 = var2 == null ? null : var2.jobs.get(var1);
      if (var3 != null && var3.routine && var3.order.owner() == var0) {
         var3.halt();
         record(var3, "日常工作让出执行权");
         var2.jobs.remove(var1, var3);
         return true;
      } else {
         return false;
      }
   }

   private static String plan(
      ServerPlayerEntity var0, String var1, BotOccupation.Profession var2, String var3, int var4, String var5, String var6, boolean var7, boolean var8
   ) {
      return planAt(var0, var1, var2, var3, var4, var5, var6, var7, var8, null);
   }

   static int quantityLimit(String variant) {
      return ProfessionOrderText.SMELT_IRON.equals(variant)?36*64:64;
   }

   private static String planAt(
      ServerPlayerEntity var0,
      String var1,
      BotOccupation.Profession var2,
      String var3,
      int var4,
      String var5,
      String var6,
      boolean var7,
      boolean var8,
      BlockPos var9
   ) {
      boolean var10 = var8 && (var3.isEmpty() || Set.of("这里", "这儿", "附近", "这附近", "我这里", "我附近").contains(var3));
      if (var10) {
         var3 = "临时工区";
         var9 = var0.getBlockPos();
      }

      boolean var11 = var9 != null;
      if (LiveHiring.human(var0) && WorkSites.validLabel(var3) && var4 >= 1
            && var4 <= quantityLimit(var5) && var5 != null && var5.length() <= 64 && var6 != null) {
         MinecraftServer var12 = var0.getServer();
         ServerPlayerEntity var13 = var12.getPlayerManager().getPlayer(var1);
         ResidentAuthority.Stamp var14 = SocietyBotsMod.ordinaryStamp(var13);
         if (var14 != null && var13.getServerWorld() == var0.getServerWorld()) {
            StaffEconomy.SignedWorker var15 = member(var0, var13.getUuid());
            if (var15 == null) {
               return "该 Bot 不在你签约的普通雇员中。";
            } else {
               BotOccupation.Profession var16 = var15.role().profession();
               BotOccupation.Profession var17 = var2 == null ? var16 : var2;
               if (var17 == BotOccupation.Profession.HOUSEHOLD_STEWARD && (var16 != var17 || var4 != 1))
                  return "管家复核需要当前管家岗位，每次一次。";
               if (!general(var17)) {
                  return "请指定已支持的普通动作；军队、管家与其他专用工单使用原有入口。";
               } else if (var2 == null || !CraftProfessions.supports(var17, "") || !var5.isBlank() && recipeAction(var5) == var17) {
                  if (!supports(var17, var5)) {
                     return "这个动作不支持该类型或物品。" + String.join("、", variants(var17));
                  } else if (var17 != BotOccupation.Profession.TRANSPORTER || WorkSites.validLabel(var6) && !var3.equals(var6)) {
                     if (var17 != BotOccupation.Profession.TRANSPORTER && !var6.isEmpty()) {
                        return "该任务不接受额外目的箱。";
                     } else {
                        try {
                           ServerWorld var18 = var13.getServerWorld();
                           WorkSites.Pin var19;
                           if (var11) {
                              if (byDepot(var17)) {
                                 return "这个任务涉及箱子，需要说清使用哪个箱子。未派工。";
                              }

                              if (var9.getSquaredDistance(var0.getBlockPos()) > 4096.0 || var9.getY() < var18.getBottomY() || var9.getY() >= var18.getTopY()) {
                                 return "坐标不在同一维度的附近可工作范围，未派工。";
                              }

                              var19 = new WorkSites.Pin(WorkSites.Kind.AREA, var18.getRegistryKey().getValue().toString(), var9, 8);
                           } else {
                              var19 = WorkSites.get(var0, byDepot(var17) ? WorkSites.Kind.DEPOT : WorkSites.Kind.AREA, var3);
                           }

                           if (var8 && !var11 && !byDepot(var17) && !validPin(var18, var19)) {
                              BlockPos var26 = SpokenWorkLocation.resolve(var0, var3, var0.getBlockPos());
                              if (var26 != null) {
                                 return planAt(var0, var1, var17, var3, var4, var5, var6, false, true, var26);
                              } else {
                                 Map<UUID, ProfessionActions.AwaitingLocation> var27 = state(var12).coordinates;
                                 var27.values().removeIf(var1x -> var1x.expires() <= var12.getOverworld().getTime());
                                 if (var27.size() >= 64 && !var27.containsKey(var0.getUuid())) {
                                    return "待确认位置过多，请稍后再试。";
                                 } else {
                                    var27.put(
                                       var0.getUuid(),
                                       new ProfessionActions.AwaitingLocation(var0, var1, var17, var4, var5, var12.getOverworld().getTime() + 2400L)
                                    );
                                    IndependentAutonomy.playerOrder(var13);
                                    return "不确定「" + var3 + "」在哪里。直接回复 x y z 坐标，我就开始，不用再确认。";
                                 }
                              }
                           } else {
                              WorkSites.Pin var20 = var6.isEmpty() ? null : WorkSites.get(var0, WorkSites.Kind.DEPOT, var6);
                              if (!validPin(var18, var19) || !var6.isEmpty() && !validPin(var18, var20)) {
                                 return "请从管理界面登记对应地点，并确保地点与 Bot 同维度且区块已加载。";
                              } else if (var20 != null && var19.position().equals(var20.position())) {
                                 return "取货和目的实际是同一个箱子。";
                              } else {
                                 ProfessionActions.State var21 = state(var12);
                                 if (!var7 && var21.drafts.size() >= 64 && !var21.drafts.containsKey(var0.getUuid())) {
                                    return "草案过多，请稍后再发。";
                                 } else {
                                    String var22 = UUID.randomUUID().toString().substring(0, 8);
                                    int var23 = var17 == BotOccupation.Profession.CLERK ? 1 : var4;
                                    ProfessionActions.Draft var24 = new ProfessionActions.Draft(
                                       var22,
                                       var0,
                                       var13,
                                       var14,
                                       var18,
                                       var15.contract(),
                                       var16,
                                       var17,
                                       var3,
                                       var19,
                                       var11,
                                       var6,
                                       var20,
                                       var5,
                                       var23,
                                       var12.getOverworld().getTime() + 2400L
                                    );
                                    if (var7) {
                                       return !var21.drafts.containsKey(var0.getUuid()) && !AdvancedPriorities.survival(var13)
                                          ? activate(var21, var24, true)
                                          : "暂不启动日常";
                                    } else if (var8) {
                                       var21.coordinates.remove(var0.getUuid());
                                       return activate(var21, var24, false);
                                    } else {
                                       var21.drafts.put(var0.getUuid(), var24);
                                       IndependentAutonomy.playerOrder(var13);
                                       return "草案 "
                                          + var22
                                          + "："
                                          + var1
                                          + " 在 "
                                          + var3
                                          + " "
                                          + taskLabel(var17, var5, var23, var6)
                                          + "。请在聊天回复「确认工单 "
                                          + var22
                                          + "」或「取消工单 "
                                          + var22
                                          + "」。";
                                    }
                                 }
                              }
                           }
                        } catch (IllegalArgumentException | IOException var25) {
                           return "无法读取登记地点，未派工。";
                        }
                     }
                  } else {
                     return "搬运必须指定不同的取货箱和目的箱。";
                  }
               } else {
                  return "请为加工动作指定这个工种支持的具体配方。" + String.join("、", variants(var17));
               }
            }
         } else {
            return "需要在线且在同维度的 Bot。";
         }
      } else {
         return "工单参数不完整；次数应为 1–64。";
      }
   }

   private static String taskLabel(BotOccupation.Profession var0, String var1, int var2, String var3) {
      return switch (var0) {
         case FARMER -> var1.equals("till") || var1.equals("开垦")
            ? "开垦最多 " + var2 + " 格"
            : (
               var1.startsWith("sow:") || var1.startsWith("播种:")
                  ? "播种最多 " + var2 + " 格" + cropSuffix(var1)
                  : (
                     !var1.startsWith("harvest:") && !var1.startsWith("收割:")
                        ? "执行最多 " + var2 + " 个农活步骤（开垦、播种或收割" + (var1.isEmpty() ? "" : "；" + var1) + "）"
                        : "收割最多 " + var2 + " 格" + cropSuffix(var1)
                  )
            );
         case FISHERMAN -> "钓鱼 " + var2 + " 次";
         case SHEPHERD -> {
            if (!var1.startsWith("feed:") && !var1.startsWith("breed:")) {
               yield "剪羊毛 " + var2 + " 次";
            } else {
               String var4 = var1.substring(var1.indexOf(58) + 1);
               String var5 = var4.isEmpty() ? "绵羊" : var4;
               yield var1.startsWith("feed:") ? "给幼年" + var5 + "喂食，最多 " + var2 + " 次" : "给最多 " + var2 + " 对" + var5 + "喂食，让它们自然繁殖";
            }
         }
         case TRANSPORTER -> "取 " + var2 + " 件 " + var1 + "，送到 " + var3;
         case CLERK -> "到场盘点，不改库存";
         case HOUSEHOLD_STEWARD -> "盘点仓库后复核家庭人员并向户主报告";
         default -> "加工 " + var2 + " 批" + (var1.isEmpty() ? "" : " " + var1);
      };
   }

   private static String cropSuffix(String var0) {
      String var1 = var0.substring(var0.indexOf(":") + 1);
      return var1.isBlank() ? "" : "（" + var1 + "）";
   }

   static String confirm(ServerPlayerEntity var0, String var1) {
      ProfessionActions.State var2 = STATES.get(var0.getServer());
      ProfessionActions.Draft var3 = var2 == null ? null : var2.drafts.get(var0.getUuid());
      return var3 != null && var3.owner() == var0 && var3.code().equals(var1) && var3.expires() > var0.getServer().getOverworld().getTime()
         ? activate(var2, var3, false)
         : "没有匹配或未过期的草案。";
   }

   private static String activate(ProfessionActions.State var0, ProfessionActions.Draft var1, boolean var2) {
      ServerPlayerEntity var3 = var1.owner();
      ProfessionActions.Job var4 = new ProfessionActions.Job(var1);
      var4.routine = var2;
      var4.deadline = var1.world().getTime() + (ProfessionOrderText.SMELT_IRON.equals(var1.variant())?96000L+240L*var1.quantity():96000L);
      if (!authorized(var4)) {
         return "人员、工区或授权已变化，不执行。";
      } else {
         ProfessionActions.Job var5 = var0.jobs.get(var1.bot().getUuid());
         if ((var5 == null || !var2 && var5.routine && var5.order.owner() == var3)
            && !WorkAssignments.busy(var3.getServer(), var1.bot().getUuid())
            && !LiveWork.busy(var3.getServer(), var1.bot().getUuid())
            && !ConstructionWork.busy(var3.getServer(), var1.bot().getUuid())
            && !MilitaryWork.busy(var3.getServer(), var1.bot().getUuid())
            && !LiveRedemption.locked(var3.getServer(), var1.bot().getUuid())
            && !LiveBuyout.locked(var3.getServer(), var1.bot().getUuid())) {
            if (var0.jobs.size() >= 64 && var5 == null) {
               return "当前任务已满，未派工。";
            } else {
               if (var5 != null) {
                  yieldRoutine(var3, var1.bot().getUuid());
               }

               if (!var2) {
                  var0.drafts.remove(var3.getUuid(), var1);
               }

               ResidentBreaks.interrupt(var3.getServer(), var1.bot().getUuid());
               IndependentAutonomy.playerOrder(var1.bot());
               if (var1.profession() == BotOccupation.Profession.FARMER) {
                  FarmProfession.retire(var1.bot());
               }

               var0.jobs.put(var1.bot().getUuid(), var4);
               record(var4, "我接到活了，正准备动手");
               return var2
                  ? "routine_started"
                  : "收到："
                     + var1.bot().getName().getString()
                     + " 将在 "
                     + var1.site()
                     + " "
                     + taskLabel(var1.profession(), var1.variant(), var1.quantity(), var1.destination())
                     + "。已派工，按实际结果记录。";
            }
         } else {
            return "Bot 正忙、离线或授权已变化，没有派工。";
         }
      }
   }

   static boolean stopEmployee(ServerPlayerEntity owner, UUID id) {
      var state = STATES.get(owner.getServer());
      var job = state == null ? null : state.jobs.get(id);
      if (job == null || job.order.owner() != owner) return false;
      job.halt(); finish(job, "工单已取消"); state.jobs.remove(id, job); return true;
   }

   static String cancel(ServerPlayerEntity var0, String var1) {
      ProfessionActions.State var2 = STATES.get(var0.getServer());
      if (WorkAssignments.cancel(var0, var1) || MilitaryWork.cancel(var0, var1) || ConstructionWork.cancel(var0, var1)) {
         return "已停止工单 " + var1 + "。";
      } else if (var2 == null) {
         return "没有匹配的工单。";
      } else {
         ProfessionActions.Draft var3 = var2.drafts.get(var0.getUuid());
         if (var3 != null && var3.owner() == var0 && var3.code().equals(var1)) {
            var2.drafts.remove(var0.getUuid(), var3);
            return "草案已取消。";
         } else {
            ProfessionActions.Job var4 = var2.jobs
               .values()
               .stream()
               .filter(var2x -> var2x.order.owner() == var0 && var2x.order.code().equals(var1))
               .findFirst()
               .orElse(null);
            if (var4 == null) {
               return "没有匹配的工单。";
            } else {
               var4.halt();
               finish(var4, "工单已取消");
               var2.jobs.remove(var4.order.bot().getUuid(), var4);
               return "工单已取消；已完成的实际步骤不回滚。";
            }
         }
      }
   }

   private static boolean validPin(ServerWorld var0, WorkSites.Pin var1) {
      return var1 != null && var1.in(var0) && WorkWalk.loaded(var0, var1.position());
   }

   private static boolean connected(ProfessionActions.Draft var0) {
      ServerPlayerEntity var1 = var0.owner();
      ServerPlayerEntity var2 = var0.bot();
      return LiveHiring.human(var1)
         && var1.getServer().getPlayerManager().getPlayer(var1.getUuid()) == var1
         && var1.getServerWorld() == var0.world()
         && var2.getServerWorld() == var0.world()
         && var0.stamp().equals(SocietyBotsMod.ordinaryStamp(var2));
   }

   private static boolean authorized(ProfessionActions.Job var0) {
      ProfessionActions.Draft var1 = var0.order;
      if (connected(var1) && validPin(var1.world(), var1.area()) && (var1.depot() == null || validPin(var1.world(), var1.depot()))) {
         StaffEconomy.SignedWorker var2 = member(var1.owner(), var1.bot().getUuid());
         if (var2 != null && var2.contract().equals(var1.contract()) && var2.role().profession() == var1.specialty()) {
            var0.waged = var2.role().contract() == Employment.Scheme.WAGED;

            try {
               return (
                     var1.temporary()
                        || var1.area()
                           .equals(WorkSites.get(var1.owner(), byDepot(var1.profession()) ? WorkSites.Kind.DEPOT : WorkSites.Kind.AREA, var1.site()))
                  )
                  && (var1.depot() == null || var1.depot().equals(WorkSites.get(var1.owner(), WorkSites.Kind.DEPOT, var1.destination())));
            } catch (IllegalArgumentException | IOException var3) {
               return false;
            }
         } else {
            return false;
         }
      } else {
         return false;
      }
   }

   private static boolean offShift(ProfessionActions.Job var0) {
      return var0.waged && Math.floorMod(var0.order.world().getTimeOfDay(), 24000L) >= 13000L;
   }

   private static boolean tick(ProfessionActions.Job var0) {
      ProfessionActions.Draft var1 = var0.order;
      ServerPlayerEntity var2 = var1.bot();
      ServerWorld var3 = var1.world();
      long var4 = var3.getTime();
      if (var4 % 100 == 0) WorkObservation.supply(var2, "profession", var0.preparation.age(var4) < 0 ? "not_started" : "in_progress", var0.preparation, "waiting=" + var0.waiting + ";resting=" + var0.resting + ";last=" + var0.last);
      if (var0.preparation.expired(var4) && !var0.logistics() && !var0.casting) {
         WorkObservation.supply(var2, "profession", "timeout", var0.preparation, var0.last);
         return finish(var0, "准备物资超时：检查材料箱、库存、背包空位及路线；已取物品保留在背包。" + var0.last);
      } else if (var0.done() >= var1.quantity()) {
         return finish(var0, "已完成");
      } else if (var4 >= var0.deadline) {
         return finish(var0, "已达工单期限，停止剩余步骤");
      } else if (connected(var1) && (var4 < var0.checkRights || authorized(var0))) {
         if (var4 >= var0.checkRights) {
            var0.checkRights = var4 + 20L;
         }

         boolean var6 = AdvancedPriorities.survival(var2) || ResidentSurvival.busy(var3.getServer(), var2.getUuid());
         if (!var6 && !offShift(var0)) {
            if (var0.resting) {
               ResidentBreaks.interrupt(var3.getServer(), var2.getUuid());
               var0.resting = false;
            }

            if (!var0.casting) {
               if (var0.walk != null) {
                  WorkWalk.Result var12 = var0.walk.tick();
                  if (var12 == WorkWalk.Result.MOVING) {
                     return true;
                  }

                  var0.walk.stop();
                  var0.walk = null;
                  if (var12 == WorkWalk.Result.BLOCKED) {
                     return finish(var0, "路线受阻：请检查地面、通道和领地");
                  }

                  record(var0, "已走到交互地点");
               }

               if (var0.waiting || var4 < var0.next) {
                  return true;
               } else if (var0.failed < 4 && var0.attempts < (ProfessionOrderText.SMELT_IRON.equals(var1.variant())?256+20*var1.quantity():256)) {
                  Optional var13 = choose(var0);
                  if (var13.isEmpty()) {
                     if (!var1.area().covers(var2.getBlockPos()) && !var0.logistics()) {
                        var0.walk = WorkWalk.toPoint(var2, var1.area().position()).orElse(null);
                        if (var0.walk != null) {
                           record(var0, "正前往登记工区");
                           return true;
                        }
                     }

                     var0.failed++;
                     var0.next = var4 + 40L;
                     String var14 = var0.logistics()
                        ? var0.transit.detail()
                        : (
                           CraftProfessions.supports(var1.profession(), var1.variant())
                              ? CraftProfessions.blocker(var2, var1.area(), var1.profession(), var1.variant())
                              : "没有看到可执行的动作，检查工具、作物或权限"
                        );
                     record(var0, var14);
                     return true;
                  } else {
                     ProfessionActions.Action var8 = (ProfessionActions.Action)var13.orElseThrow();
                     if (var8.preparation()) var0.preparation.begin(var4);
                     if (!inside(var0, var8)) {
                        return finish(var0, "动作目标不在已确认范围");
                     } else {
                        Map var9 = ready(var0, var8) ? Map.of("act", var8.label()) : Map.of("walk", "走向已核验的近处工作点：" + var8.label());
                        if (!var0.accepted) {
                           long var10 = ++var0.version;
                           var0.waiting = true;
                           var0.attempts++;
                           if (!SocietyBotsMod.requestConfirmedWorkStep(
                              var2.getUuid(),
                              var10,
                              "已确认 " + var1.profession() + " 工单；" + var0.done() + "/" + var1.quantity() + "；上一步实测：" + var0.last,
                              var9,
                              var7x -> var3.getServer().execute(() -> {
                                 ProfessionActions.State var8x = STATES.get(var3.getServer());
                                 if (var0.waiting && var0.version == var10 && var8x != null && var8x.jobs.get(var2.getUuid()) == var0) {
                                    var0.waiting = false;
                                    var0.next = var3.getTime() + 20L;
                                    if (authorized(var0) && !offShift(var0) && !AdvancedPriorities.survival(var2) && inside(var0, var8)) {
                                       String var9x = var7x.orElse("");
                                       if (!var9.containsKey(var9x)) {
                                          var9x = (String)var9.keySet().iterator().next();
                                       }

                                       var0.accepted = true;
                                       doStep(var0, var8, var9x);
                                    } else {
                                       var0.failed++;
                                    }
                                 }
                              })
                           )) {
                              var0.waiting = false;
                              if (authorized(var0) && inside(var0, var8)) {
                                 doStep(var0, var8, (String)var9.keySet().iterator().next());
                              }
                           }

                           return true;
                        } else if (authorized(var0) && !AdvancedPriorities.survival(var2)) {
                           var0.attempts++;
                           doStep(var0, var8, (String)var9.keySet().iterator().next());
                           return true;
                        } else {
                           return true;
                        }
                     }
                  }
               } else {
                  return finish(var0, "暂停：" + var0.last);
               }
            } else {
               Optional<Boolean> var7 = AnimalProfessions.update(var2);
               if (var7.isPresent() || !AnimalProfessions.pending(var2)) {
                  var0.casting = false;
                  accept(var0, var7.orElse(false));
                  var0.next = var4 + 20L;
               }

               return true;
            }
         } else {
            if (!var0.resting) {
               var0.halt();
               var0.resting = true;
               record(var0, var6 ? "生存优先：补给或避险后继续" : "到了休息时间，白天继续");
            }

            return true;
         }
      } else {
         return finish(var0, "权限、地点或在线状态变化，已停止");
      }
   }

   private static void doStep(ProfessionActions.Job var0, ProfessionActions.Action var1, String var2) {
      ProfessionActions.Draft var3 = var0.order;
      ServerPlayerEntity var4 = var3.bot();
      var0.next = var3.world().getTime() + 20L;
      if (var2.equals("act")) {
         if (!ready(var0, var1)) {
            var0.failed++;
            return;
         }

         boolean var5;
         try {
            var5 = var1.apply().getAsBoolean();
         } catch (RuntimeException var6) {
            var5 = false;
         }

         if (var5 && var3.profession() == BotOccupation.Profession.FISHERMAN && AnimalProfessions.pending(var4)) {
            var0.casting = true;
            record(var0, "已抛出真实鱼竿，等鱼咬钩");
         } else if (var5 && var1.preparation()) {
            WorkObservation.supply(var4, "profession", "success", var0.preparation, var1.label());
            var0.failed = 0;
            record(var0, var1.label() + "，继续原工单");
         } else {
            accept(var0, var5);
         }
      } else {
         var0.walk = (var1.requiresSight() ? WorkWalk.toInteraction(var4, var1.target()) : WorkWalk.toPoint(var4, var1.target())).orElse(null);
         if (var0.walk == null) {
            var0.failed++;
            record(var0, "离目标太远，或没有安全可走的路线");
         } else {
            record(var0, "正走向工作点");
         }
      }
   }

   private static Optional<ProfessionActions.Action> choose(ProfessionActions.Job var0) {
      ProfessionActions.Draft var1 = var0.order;

      return switch (var1.profession()) {
         case FARMER -> FarmProfession.choose(var1.bot(), var1.area(), var1.variant());
         case FISHERMAN, SHEPHERD -> AnimalProfessions.choose(var1.bot(), var1.area(), var1.profession(),
               ProfessionOrderText.husbandryStep(var1.variant(),var0.done()));
         case TRANSPORTER, CLERK, HOUSEHOLD_STEWARD -> LogisticsProfessions.choose(
            var1.owner(),
            var1.bot(),
            var1.area(),
            var1.depot(),
            var1.profession() == BotOccupation.Profession.HOUSEHOLD_STEWARD ? BotOccupation.Profession.CLERK : var1.profession(),
            var1.variant(),
            var0.transit,
            var1.quantity() - var0.done(),
            !var0.routine,
            var2x -> {
               record(var0, var2x);
               if (var1.profession() == BotOccupation.Profession.CLERK || var1.profession() == BotOccupation.Profession.HOUSEHOLD_STEWARD) {
                  say(var1.owner(), var2x);
               }
            }
         );
         default -> {
            Optional var2 = CraftProfessions.choose(var1.bot(), var1.area(), var1.profession(), var1.variant(),var0.smelting);
            if(ProfessionOrderText.SMELT_IRON.equals(var1.variant())) yield var2;
            if (var2.isPresent()) {
               yield var2;
            } else {
               Optional var3 = CraftProfessions.prepareBasic(var1.bot(), var1.area(), var1.profession(), var1.variant());
               if (var3.isPresent()) {
                  yield var3;
               } else {
                  Optional var4 = CraftProfessions.prepareStation(var1.bot(), var1.area(), var1.profession(), var1.variant());
                  yield !var4.isPresent() && !var1.temporary()
                     ? CraftProfessions.prepareFromSupply(var1.owner(), var1.bot(), var1.area(), var1.site(), var1.profession(), var1.variant())
                     : var4;
               }
            }
         }
      };
   }

   private static boolean inside(ProfessionActions.Job var0, ProfessionActions.Action var1) {
      ProfessionActions.Draft var2 = var0.order;
      BlockPos var3 = var1.target();
      return (
            var2.area().covers(var3)
               || var2.depot() != null && var2.depot().covers(var3)
               || var1.preparation() && CraftProfessions.isSupplyPoint(var2.owner(), var2.site(), var3)
         )
         && WorkWalk.loaded(var2.world(), var3)
         && var2.world().canPlayerModifyAt(var2.owner(), var3)
         && (
            !var0.routine && var2.profession() == BotOccupation.Profession.TRANSPORTER
               ? authorized(var0) && LandAuthority.mayDoExplicitWork(var2.world(), var2.owner().getUuid(), var3)
               : LandAuthority.mayWork(var2.bot(), var3)
         );
   }

   private static boolean ready(ProfessionActions.Job var0, ProfessionActions.Action var1) {
      return var1.requiresSight()
         ? WorkWalk.reachable(var0.order.bot(), var1.target())
         : WorkWalk.arrived(var0.order.bot().getBlockPos(), var1.target());
   }

   private static void accept(ProfessionActions.Job var0, boolean var1) {
      if (var1) {
         var0.preparation.clear();
         if (!var0.logistics()) {
            var0.performed++;
         }

         var0.failed = 0;
         if (!var0.logistics()) {
            record(var0, "已经执行并验证 1 步");
         }
      } else {
         var0.failed++;
         record(var0, var0.logistics() ? var0.transit.detail() : "现场状态变化或动作未成功，未计入进度");
      }
   }

   private static void record(ProfessionActions.Job var0, String var1) {
      var0.last = var1;
      LiveWork.assignmentFact(
         var0.order.owner(),
         var0.order.bot(),
         taskLabel(var0.order.profession(), var0.order.variant(), var0.order.quantity(), var0.order.destination())
            + "，"
            + var0.done()
            + "/"
            + var0.order.quantity()
            + "，"
            + var1
      );
   }

   private static boolean finish(ProfessionActions.Job var0, String var1) {
      if (var1.equals("已完成")) {
         if (var0.order.profession() == BotOccupation.Profession.HOUSEHOLD_STEWARD) {
            ProfessionTrace.step(var0.order.bot(), var0.order.profession(), "HOUSEHOLD_REVIEW");
            var snapshot = StaffEconomy.read(var0.order.owner());
            if (!snapshot.ready()) return finish(var0, "家庭名册不可用，未完成复核");
            say(var0.order.owner(), "家庭名册复核：家务席位 " + snapshot.tables().household().size()
                  + "，军务席位 " + snapshot.tables().military().size() + "；" + var0.transit.detail());
         }
         ProfessionTrace.step(var0.order.bot(), var0.order.profession(), "REPORT");
      }
      if (var0.order.profession() == BotOccupation.Profession.TRANSPORTER && var0.transit.inTransit() > 0) {
         var1 = var1 + "；尚有 " + var0.transit.inTransit() + " 件留在 Bot 背包，请检查";
      }

      record(var0, var1);
      ProfessionActions.State var2 = state(var0.order.world().getServer());
      if (var2.recent.size() >= 128 && !var2.recent.containsKey(var0.order.owner().getUuid())) {
         var2.recent.remove(var2.recent.keySet().iterator().next());
      }

      ArrayDeque var3 = var2.recent.computeIfAbsent(var0.order.owner().getUuid(), var0x -> new ArrayDeque<>());
      var3.addFirst(summary(var0));

      while (var3.size() > 12) {
         var3.removeLast();
      }

      if (connected(var0.order) && (!var0.routine || !var1.equals("已完成"))) {
         say(var0.order.owner(), summary(var0));
      }

      return false;
   }

   private static void say(ServerPlayerEntity var0, String var1) {
      var0.sendMessage(Text.literal("【Bot 工单】" + var1), false);
   }

   record Action(String label, BlockPos target, boolean requiresSight, BooleanSupplier apply, boolean preparation) {
      Action(String label, BlockPos target, boolean requiresSight, BooleanSupplier apply) {
         this(label, target, requiresSight, apply, false);
      }

      Action(String label, BlockPos target, boolean requiresSight, BooleanSupplier apply, boolean preparation) {
         Objects.requireNonNull(label);
         target = Objects.requireNonNull(target).toImmutable();
         Objects.requireNonNull(apply);
         this.apply = apply;
         this.label = label;
         this.preparation = preparation;
         this.requiresSight = requiresSight;
         this.target = target;
      }
   }

   private record AwaitingLocation(ServerPlayerEntity owner, String bot, BotOccupation.Profession action, int count, String variant, long expires) {
   }

   private record Draft(
      String code,
      ServerPlayerEntity owner,
      ServerPlayerEntity bot,
      ResidentAuthority.Stamp stamp,
      ServerWorld world,
      UUID contract,
      BotOccupation.Profession specialty,
      BotOccupation.Profession profession,
      String site,
      WorkSites.Pin area,
      boolean temporary,
      String destination,
      WorkSites.Pin depot,
      String variant,
      int quantity,
      long expires
   ) {
   }

   private static final class Job {
      final ProfessionActions.Draft order;
      final LogisticsProfessions.Session transit = new LogisticsProfessions.Session();
      final SmeltingProfession.State smelting = new SmeltingProfession.State();
      int performed;
      int failed;
      int attempts;
      long next;
      long version;
      long checkRights;
      long deadline;
      final dev.societybots.core.WorkProgress preparation = new dev.societybots.core.WorkProgress();
      boolean waiting;
      boolean resting;
      boolean casting;
      boolean waged;
      boolean accepted;
      boolean routine;
      WorkWalk walk;
      String last = "已接单，尚未执行";

      Job(ProfessionActions.Draft var1) {
         this.order = var1;
      }

      boolean logistics() {
         return this.order.profession() == BotOccupation.Profession.TRANSPORTER || this.order.profession() == BotOccupation.Profession.CLERK || this.order.profession() == BotOccupation.Profession.HOUSEHOLD_STEWARD;
      }

      int done() {
         return switch (this.order.profession()) {
            case TRANSPORTER -> this.transit.delivered();
            case CLERK, HOUSEHOLD_STEWARD -> this.transit.complete() ? 1 : 0;
            default -> this.performed;
         };
      }

      void halt() {
         if (this.walk != null) {
            this.walk.stop();
            this.walk = null;
         }

         if (this.order.profession() == BotOccupation.Profession.FISHERMAN) {
            AnimalProfessions.stop(this.order.bot());
            this.casting = false;
         }

         if (this.order.profession() == BotOccupation.Profession.FARMER) {
            FarmProfession.retire(this.order.bot());
         }

         this.waiting = false;
         this.version++;
      }
   }

   private static final class State {
      final Map<UUID, ProfessionActions.AwaitingLocation> coordinates = new HashMap<>();
      final Map<UUID, ProfessionActions.Draft> drafts = new HashMap<>();
      final Map<UUID, ProfessionActions.Job> jobs = new LinkedHashMap<>();
      final Map<UUID, ArrayDeque<String>> recent = new LinkedHashMap<>();
   }

   record UiJob(String bot, String profession, boolean needsDepot, List<String> variants, List<String> sites, List<String> depots) {
   }
}
