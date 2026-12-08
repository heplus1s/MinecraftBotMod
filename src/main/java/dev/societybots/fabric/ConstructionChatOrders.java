package dev.societybots.fabric;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.Map.Entry;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.hit.HitResult.Type;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

final class ConstructionChatOrders {
   private static final Map<MinecraftServer, Map<UUID, ConstructionChatOrders.Pending>> DRAFTS = new WeakHashMap<>();
   private static final String NAME = "([\\p{L}\\p{N}_-]{1,24})";
   private static final String SIZE = "([1-4一二两三四])\\s*[xX×＊*乘] *([1-4一二两三四])";
   private static final String FLOOR = "(?:的)?(?:地板|地面|平台)[。！!]*";
   private static final Pattern ADDRESS = Pattern.compile("^[@＠]([\\p{L}\\p{N}_]{1,24})(?:\\s+|[，,:：]\\s*)(.+)$");
   private static final Pattern TOOLS_FIRST = Pattern.compile(
      "^(?:请|帮我|给我)*\\s*用\\s*([\\p{L}\\p{N}_-]{1,24})\\s*在\\s*([\\p{L}\\p{N}_-]{1,24})\\s*(?:铺设|铺)\\s*(?:一块\\s*)?([1-4一二两三四])\\s*[xX×＊*乘] *([1-4一二两三四])\\s*(?:的)?(?:地板|地面|平台)[。！!]*$"
   );
   private static final Pattern AREA_FIRST = Pattern.compile(
      "^(?:请|帮我|给我)*\\s*(?:去|到|在)\\s*([\\p{L}\\p{N}_-]{1,24})\\s*用\\s*([\\p{L}\\p{N}_-]{1,24})\\s*(?:铺设|铺)\\s*(?:一块\\s*)?([1-4一二两三四])\\s*[xX×＊*乘] *([1-4一二两三四])\\s*(?:的)?(?:地板|地面|平台)[。！!]*$"
   );
   private static final Pattern FOLLOW = Pattern.compile("^(确认工单|取消工单)\\s+([a-f0-9]{8})[。！!]*$");
   private static final Map<String, String> MATERIALS = Map.of(
      "石头", "stone", "圆石", "cobblestone", "石砖", "stone_bricks", "红砖", "bricks", "砖块", "bricks", "橡木木板", "oak_planks", "云杉木板", "spruce_planks", "玻璃", "glass"
   );

   private ConstructionChatOrders() {
   }

   static void clear(MinecraftServer var0) {
      DRAFTS.remove(var0);
   }

   static boolean handle(ServerPlayerEntity var0, String var1) {
      MinecraftServer var2 = var0.getServer();
      if (var2 != null
         && var2.isOnThread()
         && LiveHiring.human(var0)
         && var2.getPlayerManager().getPlayer(var0.getUuid()) == var0
         && var1 != null
         && var1.length() <= 180) {
         String var3 = var1.strip();
         Matcher var4 = FOLLOW.matcher(var3);
         Map var5 = DRAFTS.get(var2);
         long var6 = var2.getOverworld().getTime();
         if (var4.matches()) {
            String var26 = var4.group(2);
            if (!"取消工单".equals(var4.group(1)) || !BlueprintProjects.cancel(var0, var26) && !ConstructionWork.cancel(var0, var26)) {
               ConstructionChatOrders.Pending var27 = var5 == null ? null : (ConstructionChatOrders.Pending)var5.get(var0.getUuid());
               if (var27 != null && var27.code().equals(var26)) {
                  var5.remove(var0.getUuid(), var27);
                  if (var6 >= var27.expires() || var27.owner().get() != var0) {
                     tell(var0, "这份地面草案已过期，未派工。");
                     return true;
                  } else if ("取消工单".equals(var4.group(1))) {
                     tell(var0, "已取消地面草案，未派工。");
                     return true;
                  } else if (!dimension(var0).equals(var27.dimension())) {
                     tell(var0, "你已不在原来的维度，未派工。");
                     return true;
                  } else {
                     if (var27.pin() != null) {
                        try {
                           if (!var27.pin().equals(WorkSites.get(var0, WorkSites.Kind.AREA, var27.areaName()))) {
                              tell(var0, "登记的工区已经改变，请重新说一次，未派工。");
                              return true;
                           }
                        } catch (IllegalArgumentException | IOException var24) {
                           tell(var0, "无法复核工区，未派工。");
                           return true;
                        }
                     }

                     ConstructionWork.startFloor(
                        var0,
                        var27.bot(),
                        var27.material(),
                        var27.width(),
                        var27.depth(),
                        var27.forward(),
                        var27.support(),
                        var27.pin(),
                        var27.code(),
                        var27.contract()
                     );
                     return true;
                  }
               } else {
                  return false;
               }
            } else {
               return true;
            }
         } else {
            Matcher var8 = ADDRESS.matcher(var3);
            if (!var8.matches()) {
               return false;
            } else {
               String var9 = var8.group(2);
               if (isBlueprintSpeech(var9)) {
                  return blueprint(var0, var8.group(1), var9);
               } else {
                  Matcher var10 = TOOLS_FIRST.matcher(var9);
                  boolean var11 = var10.matches();
                  if (!var11) {
                     var10 = AREA_FIRST.matcher(var9);
                     if (!var10.matches()) {
                        if (!var9.matches(".*(?:铺设|铺).{0,60}(?:地板|地面|平台)[。！!]*$")) {
                           return false;
                        }

                        tell(var0, "哪一种方块、哪里、铺几格？例如 @" + var8.group(1) + " 用圆石在这里铺3×2地板。");
                        return true;
                     }
                  }

                  String var12 = var10.group(var11 ? 1 : 2);
                  String var13 = var10.group(var11 ? 2 : 1);
                  String var14 = MATERIALS.getOrDefault(var12, var12.toLowerCase(Locale.ROOT));
                  int var15 = size(var10.group(3));
                  int var16 = size(var10.group(4));
                  ServerPlayerEntity var17 = var2.getPlayerManager().getPlayer(var8.group(1));
                  UUID var18 = SocietyBotsMod.isRegisteredOrdinary(var17) && var17.getServerWorld() == var0.getServerWorld()
                     ? ConstructionWork.draftContract(var0, var17)
                     : null;
                  if (var18 == null) {
                     tell(var0, "地面工单需要同维度、在线且有权接受民用派工的直属 Bot，未派工。");
                     return true;
                  } else if (!ConstructionWork.availableMaterial(var14)) {
                     tell(var0, "这种材料不支持。可以用石头、圆石、石砖、砖块、橡木木板、云杉木板或玻璃。");
                     return true;
                  } else {
                     label130: {
                        ServerWorld var19 = var0.getServerWorld();
                        WorkSites.Pin var20 = null;
                        BlockPos var21;
                        if (Set.of("这里", "此处", "这儿", "眼前").contains(var13)) {
                           HitResult var23;
                           if (!((var23 = var0.raycast(5.0, 1.0F, false)) instanceof BlockHitResult)) {
                              break label130;
                           }

                           BlockHitResult var22 = (BlockHitResult)var23;
                           if (var22.getType() != Type.BLOCK || var22.getSide() != Direction.UP || !WorkWalk.loaded(var19, var22.getBlockPos())) {
                              break label130;
                           }

                           var21 = var22.getBlockPos().toImmutable();
                        } else {
                           try {
                              var20 = WorkSites.get(var0, WorkSites.Kind.AREA, var13);
                              if (var20 != null && var20.in(var19)) {
                                 var21 = var20.position().down();
                              } else {
                                 BlockPos var28 = SpokenWorkLocation.resolve(var0, var13, var0.getBlockPos());
                                 if (var28 == null) {
                                    tell(var0, "我找不准「" + var13 + "」。告诉我位置，或看着支撑方块说在这里铺。");
                                    return true;
                                 }

                                 var21 = var28.down();
                                 var20 = null;
                              }
                           } catch (IllegalArgumentException | IOException var25) {
                              tell(var0, "无法读取已登记工区，未派工。");
                              return true;
                           }
                        }

                        Direction var29 = var0.getHorizontalFacing();
                        String var30 = UUID.randomUUID().toString().substring(0, 8);
                        ConstructionWork.startFloor(var0, var17.getUuid(), var14, var15, var16, var29, var21, var20, var30, var18);
                        return true;
                     }

                     tell(var0, "请先对准 5 格内的支撑方块顶面，再发这条指令。");
                     return true;
                  }
               }
            }
         }
      } else {
         return false;
      }
   }

   private static boolean isBlueprintSpeech(String var0) {
      return (var0.matches(".*(?:建造|修建|搭建|盖|建一|建个|建座|建筑|照图).*(?:城堡|居民区|房|哨塔|井|蓝图|村|建筑|小屋|地堡|要塞|路灯).*")
         || var0.matches("^(?:请|帮我)?把这栋房盖完[。！!]*$"))
         && !var0.matches(".*(?:不要|别建|先别|不许|假如|怎么|如何|为什么|是不是|/).*")
         && !var0.endsWith("？")
         && !var0.endsWith("?");
   }

   private static boolean blueprint(ServerPlayerEntity var0, String var1, String var2) {
      MinecraftServer var3 = var0.getServer();
      ServerPlayerEntity var4 = var3.getPlayerManager().getPlayer(var1);
      UUID var5 = ConstructionWork.foremanContract(var0, var4);
      if (var5 == null) {
         tell(var0, "需要你名下、同维度在线的正式建筑工头。");
         return true;
      } else {
         try {
            Map var6 = WorkSites.all(var0, WorkSites.Kind.AREA);
            Map<String, WorkSites.Pin> var7 = WorkSites.all(var0, WorkSites.Kind.DEPOT);
            ServerWorld var8 = var0.getServerWorld();
            WorkSites.Pin var9 = mentioned(var6, var2);
            LinkedHashMap<String, WorkSites.Pin> var10 = new LinkedHashMap<>();
            var7.forEach((var2x, var3x) -> {
               if (var3x.in(var8)) {
                  var10.put(var2x, var3x);
               }
            });
            String var11 = var2.replace("材料去", " ").replace("材料从", " ").replace("取料", " ").replace("运料", " ");
            WorkSites.Pin var12 = mentioned(var10, var11);
            WorkSites.Pin var13 = var10.entrySet()
               .stream()
               .filter(var0x -> Set.of("工地料箱", "临时料箱", "料箱").contains(var0x.getKey()))
               .map(Entry::getValue)
               .findFirst()
               .orElse(null);
            List var14 = var10.values().stream().filter(var1x -> !var1x.equals(var13)).distinct().toList();
            if (var12 == null && var14.size() == 1) {
               var12 = (WorkSites.Pin)var14.get(0);
            }

            BlockPos var15 = null;
            if (var9 != null && var9.in(var8)) {
               var15 = var9.position();
            } else {
               Matcher var16 = Pattern.compile("(东北|东南|西北|西南|东|西|南|北)(?:面|边|方)(?:的)?(?:平地|空地|土坡)?").matcher(var2.split("[，,。；;]")[0]);
               if (var16.find()) {
                  var15 = SpokenWorkLocation.resolve(var0, var16.group(), var0.getBlockPos());
               } else if (!var2.contains("这里") && !var2.contains("此处")) {
                  if (var6.size() == 1) {
                     WorkSites.Pin var20 = (WorkSites.Pin)var6.values().iterator().next();
                     if (var20.in(var8)) {
                        var15 = var20.position();
                     }
                  }
               } else {
                  HitResult var18;
                  if ((var18 = var0.raycast(5.0, 1.0F, false)) instanceof BlockHitResult) {
                     BlockHitResult var17 = (BlockHitResult)var18;
                     if (var17.getType() == Type.BLOCK && var17.getSide() == Direction.UP) {
                        var15 = var17.getBlockPos().up();
                     }
                  }
               }
            }

            if (var15 != null && var12 != null && var13 != null && !var12.equals(var13)) {
               return BlueprintProjects.plan(var0, var4, var5, var2, var15, var12.position(), var13.position());
            } else {
               tell(var0, "请说清工地和仓库；另需登记一个不同的「工地料箱」。有多个仓库时请点名。");
               return true;
            }
         } catch (IllegalArgumentException | IOException var19) {
            tell(var0, "工地或仓库标记无法读取，未派工。");
            return true;
         }
      }
   }

   private static WorkSites.Pin mentioned(Map<String, WorkSites.Pin> var0, String var1) {
      return var0.entrySet()
         .stream()
         .filter(var1x -> var1.contains((CharSequence)var1x.getKey()))
         .max(Comparator.comparingInt(var0x -> ((String)var0x.getKey()).length()))
         .map(Entry::getValue)
         .orElse(null);
   }

   private static int size(String var0) {
      switch (var0.hashCode()) {
         case 49:
            if (!var0.equals("1")) {
               throw new IllegalArgumentException("floor dimension");
            }

            return 1;
         case 50:
            if (!var0.equals("2")) {
               throw new IllegalArgumentException("floor dimension");
            }

            return 2;
         case 51:
            if (!var0.equals("3")) {
               throw new IllegalArgumentException("floor dimension");
            }

            return 3;
         case 52:
            if (!var0.equals("4")) {
               throw new IllegalArgumentException("floor dimension");
            }
            break;
         case 19968:
            if (!var0.equals("一")) {
               throw new IllegalArgumentException("floor dimension");
            }

            return 1;
         case 19977:
            if (!var0.equals("三")) {
               throw new IllegalArgumentException("floor dimension");
            }

            return 3;
         case 20004:
            if (!var0.equals("两")) {
               throw new IllegalArgumentException("floor dimension");
            }

            return 2;
         case 20108:
            if (!var0.equals("二")) {
               throw new IllegalArgumentException("floor dimension");
            }

            return 2;
         case 22235:
            if (!var0.equals("四")) {
               throw new IllegalArgumentException("floor dimension");
            }
            break;
         default:
            throw new IllegalArgumentException("floor dimension");
      }

      return 4;
   }

   private static String dimension(ServerPlayerEntity var0) {
      return var0.getServerWorld().getRegistryKey().getValue().toString();
   }

   private static void tell(ServerPlayerEntity var0, String var1) {
      var0.sendMessage(Text.literal("【地面工单】" + var1), false);
   }

   private record Pending(
      WeakReference<ServerPlayerEntity> owner,
      String code,
      UUID bot,
      UUID contract,
      String material,
      int width,
      int depth,
      Direction forward,
      BlockPos support,
      String dimension,
      String areaName,
      WorkSites.Pin pin,
      long expires
   ) {
   }
}
