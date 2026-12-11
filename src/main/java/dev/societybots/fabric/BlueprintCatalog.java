package dev.societybots.fabric;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.Map.Entry;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.BedBlock;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.DoorBlock;
import net.minecraft.block.SlabBlock;
import net.minecraft.block.TallPlantBlock;
import net.minecraft.block.enums.BedPart;
import net.minecraft.block.enums.DoubleBlockHalf;
import net.minecraft.block.enums.SlabType;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtHelper;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtList;
import net.minecraft.registry.Registries;
import net.minecraft.registry.RegistryWrapper.Impl;
import net.minecraft.structure.StructureTemplate;
import net.minecraft.util.BlockMirror;
import net.minecraft.util.BlockRotation;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3i;
import org.slf4j.LoggerFactory;

final class BlueprintCatalog {
   static final Set<String> THEMES = Set.of("original", "castle", "spruce");
   private static final Map<String, String> VANILLA = Map.of(
      "plains_house",
      "village/plains/houses/plains_small_house_1",
      "village_well",
      "village/plains/town_centers/plains_fountain_01",
      "village_lamp",
      "village/plains/plains_lamp_1"
   );
   private static final Map<String, String> LABELS = Map.of("plains_house", "平原民居", "village_well", "乡村水井", "village_lamp", "村庄路灯");
   private static final Map<String, BlueprintCatalog.Cached> CACHE = new HashMap<>();
   private static Map<String, BlueprintCatalog.Template> snapshot = Map.of();
   private static long lastIndexed;
   private static final Map<BlueprintCatalog.Template, BlueprintCatalog.Expanded> EXPANDED = new LinkedHashMap<BlueprintCatalog.Template, BlueprintCatalog.Expanded>(
      16, 0.75F, true
   ) {
      private static final long serialVersionUID = 1L;

      @Override
      protected boolean removeEldestEntry(Entry<BlueprintCatalog.Template, BlueprintCatalog.Expanded> var1) {
         return this.size() > 8;
      }
   };
   private static final Map<String, List<String>> STYLES = Map.ofEntries(
      Map.entry("plains", List.of("plains", "平原")),
      Map.entry("taiga", List.of("taiga", "viking", "pine", "针叶林", "松木")),
      Map.entry("desert", List.of("desert", "oasis", "nilotic", "沙漠", "绿洲", "沙岩")),
      Map.entry("savanna", List.of("savanna", "savannah", "热带草原", "稀树草原")),
      Map.entry("snowy", List.of("snowy", "igloo", "christmas", "雪原", "冰屋")),
      Map.entry("mediterranean", List.of("mediterranean", "iberian", "地中海", "伊比利亚")),
      Map.entry("swedish", List.of("swedish", "sweden", "瑞典")),
      Map.entry("swamp", List.of("swamp", "沼泽")),
      Map.entry("jungle", List.of("jungle", "热带丛林", "丛林")),
      Map.entry("mountain", List.of("mountain", "alpine", "山地", "高山")),
      Map.entry("badlands", List.of("badlands", "mesa", "恶地")),
      Map.entry("coastal", List.of("coastal", "beach", "滨海", "海滩"))
   );
   private static final List<List<String>> FEATURE_WORDS = List.of(
      List.of("road", "street", "直路", "道路", "街道"),
      List.of("well", "fountain", "水井", "喷泉"),
      List.of("plaza", "square", "广场"),
      List.of("house", "home", "民居", "居民区", "住宅", "房屋"),
      List.of("castle", "fort", "tower", "城堡", "哨塔", "堡垒"),
      List.of("barn", "warehouse", "granary", "仓库", "粮仓"),
      List.of("smith", "forge", "workshop", "工坊", "铁匠铺"),
      List.of("market", "集市", "市场"),
      List.of("bridge", "boardwalk", "桥", "栈道"),
      List.of("lamp", "lantern", "路灯", "照明")
   );

   private BlueprintCatalog() {
   }

   static void install() {
      ServerLifecycleEvents.SERVER_STARTED.register(var0 -> {
         synchronized (BlueprintCatalog.class) {
            lastIndexed = 0L;
            load();
         }
      });
   }

   static synchronized Map<String, BlueprintCatalog.Template> load() {
      long var0 = System.nanoTime();
      if (lastIndexed != 0L && var0 - lastIndexed < 2000000000L) {
         return snapshot;
      } else {
         LinkedHashMap<String, BlueprintCatalog.Template> var2 = new LinkedHashMap<>();
         Path var3 = externalDirectory();

         try {
            Files.createDirectories(var3);
            if (!Files.isDirectory(var3, LinkOption.NOFOLLOW_LINKS)) {
               throw new IOException("蓝图库不可为符号链接");
            }

            BlueprintCatalog.Bucket[] var7;
            for (BlueprintCatalog.Bucket var4 : var7 = BlueprintCatalog.Bucket.values()) {
               Path var8 = var3;
               boolean var9 = true;

               String[] var13;
               for (String var10 : var13 = var4.directory.split("/")) {
                  if (!var10.isEmpty()) {
                     var8 = var8.resolve(var10);
                     if (!Files.isDirectory(var8, LinkOption.NOFOLLOW_LINKS)) {
                        var9 = false;
                        break;
                     }
                  }
               }

               if (var9) {
                  loadExternal(var8, var4, var2);
               }
            }
         } catch (IOException var14) {
            LoggerFactory.getLogger("SocietyBots").warn("Blueprint directory unreadable", (Throwable)var14);
         }

         CACHE.keySet().removeIf(var1 -> !var1.startsWith("vanilla/") && !var2.containsKey(var1));
         VANILLA.entrySet()
            .stream()
            .sorted(Entry.comparingByKey())
            .forEach(
               var1 -> {
                  if (!var2.containsKey(var1.getKey())) {
                     BlueprintCatalog.Cached var2x = CACHE.get("vanilla/" + var1.getKey());
                     if (var2x != null) {
                        var2.put(var1.getKey(), var2x.template());
                     } else {
                        BlueprintCatalog.Source var3x = () -> StructureTemplate.class
                           .getResourceAsStream("/data/minecraft/structures/" + (String)var1.getValue() + ".nbt");

                        try (InputStream var6 = var3x.open()) {
                           if (var6 != null) {
                              BlueprintCatalog.Metadata var7x = scan(var1.getKey(), LABELS.get(var1.getKey()), var6, false).metadata();
                              BlueprintCatalog.Bucket var8x = switch (var1.getKey()) {
                                 case "village_lamp", "village_well" -> BlueprintCatalog.Bucket.INFRASTRUCTURE;
                                 default -> BlueprintCatalog.Bucket.building(var7x.size(), var7x.count());
                              };
                              BlueprintCatalog.Template var10x = new BlueprintCatalog.Template(var1.getKey(), var7x, var8x, "plains", var3x, null);
                              CACHE.put("vanilla/" + var1.getKey(), new BlueprintCatalog.Cached(var1.getValue(), var10x));
                              var2.put(var1.getKey(), var10x);
                           }
                        } catch (RuntimeException | IOException var19) {
                           LoggerFactory.getLogger("SocietyBots").warn("Cannot read vanilla blueprint {}", var1.getKey(), var19);
                        }
                     }
                  }
               }
            );
         snapshot = Collections.unmodifiableMap(var2);
         lastIndexed = System.nanoTime();
         return snapshot;
      }
   }

   static Path externalDirectory() {
      return FabricLoader.getInstance().getConfigDir().resolve("societybots/blueprints");
   }

   static Template external(dev.societybots.core.FortificationManifest.Piece piece) throws IOException {
      String stamp=signature(piece.path());
      Source source=() -> { if(!stamp.equals(signature(piece.path()))) throw new IOException("external blueprint changed");return Files.newInputStream(piece.path(),LinkOption.NOFOLLOW_LINKS); };
      try(var input=source.open()) {
         var meta=scan(piece.id(),piece.id(),input,false).metadata();
         if(meta.size().getX()!=piece.x()||meta.size().getY()!=piece.y()||meta.size().getZ()!=piece.z()) throw new IOException("manifest dimensions differ");
         return new Template(piece.id(),meta,Bucket.UNCLASSIFIED,piece.style(),source,null);
      }
   }

   private static String signature(Path var0) throws IOException {
      if (!Files.isRegularFile(var0, LinkOption.NOFOLLOW_LINKS)) {
         throw new IOException("蓝图不是普通文件");
      } else {
         return var0 + ":" + Files.size(var0) + ":" + Files.getLastModifiedTime(var0, LinkOption.NOFOLLOW_LINKS);
      }
   }

   private static void loadExternal(Path directory, BlueprintCatalog.Bucket bucket, Map<String, BlueprintCatalog.Template> result) throws IOException {
      try (Stream<Path> files = Files.list(directory)) {
         for (Path file : files.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                 .filter(path -> path.getFileName().toString().matches("[a-z0-9_-]{1,32}\\.nbt"))
                 .sorted().limit(4096L).toList()) {
            String filename = file.getFileName().toString();
            String id = filename.substring(0, filename.length() - 4);
            if (result.containsKey(id)) {
               LoggerFactory.getLogger("SocietyBots").warn("Skipped duplicate blueprint id {} in {}", id, directory);
               continue;
            }
            try {
               long size = Files.size(file);
               if (size < 1L || size > 524288L) continue;
               String stamp = signature(file);
               BlueprintCatalog.Cached cached = CACHE.get(id);
               if (cached != null && cached.signature().equals(stamp)) {
                  result.put(id, cached.template());
                  continue;
               }
               BlueprintCatalog.Source source = () -> {
                  if (!stamp.equals(signature(file))) throw new IOException("蓝图已修改，请重新打开目录");
                  return Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS);
               };
               try (InputStream input = source.open()) {
                  BlueprintCatalog.Metadata meta = scan(id, id, input, false).metadata();
                  if (bucket != BlueprintCatalog.Bucket.UNCLASSIFIED
                      && bucket != BlueprintCatalog.Bucket.INFRASTRUCTURE
                      && BlueprintCatalog.Bucket.building(meta.size(), meta.count()) != bucket) {
                     throw new IOException("蓝图净方块数或尺寸不符合建筑分级");
                  }
                  BlueprintCatalog.Template template = new BlueprintCatalog.Template(id, meta, bucket, style(id), source, null);
                  CACHE.put(id, new BlueprintCatalog.Cached(stamp, template));
                  result.put(id, template);
               }
            } catch (RuntimeException | IOException e) {
               LoggerFactory.getLogger("SocietyBots").warn("Skipped blueprint {}: {}", id, e.getMessage());
            }
         }
      }
   }

   private static String style(String var0) {
      for (String var1 : new TreeSet<>(STYLES.keySet())) {
         if (var0.startsWith(var1 + "_")) {
            return var1;
         }
      }

      for (String var3 : new TreeSet<>(STYLES.keySet())) {
         if (STYLES.get(var3).stream().anyMatch(var1x -> var0.startsWith(var1x + "_") || var0.contains("_" + var1x + "_"))) {
            return var3;
         }
      }

      return "generic";
   }

   static Map<String, BlueprintCatalog.Template> shortlist(Map<String, BlueprintCatalog.Template> var0, String var1) {
      if (var0.size() <= 24) {
         return var0;
      } else {
         String var2 = var1.toLowerCase(Locale.ROOT);
         Comparator<BlueprintCatalog.Template> var3 = Comparator.<BlueprintCatalog.Template>comparingInt(
               var1x -> {
                  int var2x = var2.contains(var1x.id()) ? 32 : 0;
                  if (!var1x.label().equals(var1x.id()) && var2.contains(var1x.label().toLowerCase(Locale.ROOT))) {
                     var2x += 16;
                  }

                  if (STYLES.getOrDefault(var1x.style(), List.of()).stream().anyMatch(var2::contains)) {
                     var2x += 8;
                  }

                  for (List<String> var4x : FEATURE_WORDS) {
                     if (var4x.stream().anyMatch(var2::contains)
                        && var4x.stream().anyMatch(var1xx -> var1x.id().contains(var1xx) || var1x.label().contains(var1xx))) {
                        var2x += 4;
                     }
                  }

                  return var2x;
               }
            )
            .reversed()
            .thenComparingInt(BlueprintCatalog.Template::blockCount)
            .thenComparing(BlueprintCatalog.Template::id);
         List<BlueprintCatalog.Template> var4 = var0.values().stream().sorted(var3).toList();
         LinkedHashMap<String, BlueprintCatalog.Template> var5 = new LinkedHashMap<>();

         BlueprintCatalog.Bucket[] var9;
         for (BlueprintCatalog.Bucket var6 : var9 = BlueprintCatalog.Bucket.values()) {
            var4.stream()
               .filter(var1x -> var1x.bucket() == var6)
               .limit(var6 == BlueprintCatalog.Bucket.UNCLASSIFIED ? 2 : 3)
               .forEach(var1x -> var5.put(var1x.id(), var1x));
         }

         for (BlueprintCatalog.Template var10 : var4) {
            if (var5.size() >= 24) {
               break;
            }

            var5.putIfAbsent(var10.id(), var10);
         }

         return Collections.unmodifiableMap(var5);
      }
   }

   private static boolean skip(BlockState var0) {
      return var0.isAir()
         || var0.isOf(Blocks.STRUCTURE_VOID)
         || var0.isOf(Blocks.STRUCTURE_BLOCK)
         || var0.isOf(Blocks.JIGSAW)
         || var0.isOf(Blocks.BARRIER)
         || var0.isOf(Blocks.LIGHT)
         || var0.isOf(Blocks.WATER) && !var0.getFluidState().isStill();
   }

   private static List<BlockState> validatePalette(NbtList var0) throws IOException {
      Impl var1 = Registries.BLOCK.getReadOnlyWrapper();
      if (!var0.isEmpty() && var0.size() <= 32768) {
         ArrayList var2 = new ArrayList(var0.size());

         for (int var3 = 0; var3 < var0.size(); var3++) {
            NbtCompound var4 = var0.getCompound(var3);
            Identifier var5 = Identifier.tryParse(var4.getString("Name"));
            if (var5 == null || !var5.getNamespace().equals("minecraft") || !Registries.BLOCK.containsId(var5)) {
               throw new IOException("非原版或未知蓝图方块：" + var4.getString("Name"));
            }

            BlockState var6 = NbtHelper.toBlockState(var1, var4);
            if (!skip(var6) && !safe(var6)) {
               throw new IOException("不支持的蓝图方块：" + var5);
            }

            var2.add(var6);
         }

         return var2;
      } else {
         throw new IOException("蓝图调色板无效");
      }
   }

   static BlueprintCatalog.Template read(String var0, String var1, InputStream var2) throws IOException {
      BlueprintCatalog.Scan var3 = scan(var0, var1, var2, true);
      return new BlueprintCatalog.Template(var0, var3.metadata(), BlueprintCatalog.Bucket.UNCLASSIFIED, style(var0), null, expand(var3.cells()));
   }

   private static BlueprintCatalog.Expanded expand(List<BlueprintCatalog.Cell> var0) {
      TreeMap var1 = new TreeMap();

      for (String var2 : THEMES) {
         var1.put(var2, materials(var0.stream().map(var1x -> new BlueprintCatalog.Cell(var1x.pos(), recolor(var1x.state(), var2))).toList()));
      }

      return new BlueprintCatalog.Expanded(List.copyOf(var0), Map.copyOf(var1));
   }

   private static BlueprintCatalog.Scan scan(String var0, String var1, InputStream var2, boolean var3) throws IOException {
      if (var2 == null) {
         throw new IOException("蓝图文件缺失：" + var0);
      } else {
         Vec3i var6;
         NbtCompound var4;
         try (GZIPInputStream var7 = new GZIPInputStream(var2)) {
            byte[] var8 = var7.readNBytes(2000001);
            if (var8.length > 2000000) throw new IOException("蓝图过大");
            try (DataInputStream var11 = new DataInputStream(new ByteArrayInputStream(var8))) {
               var4 = NbtIo.read(var11);
            }
         }

         NbtList var41 = var4.getList("size", 3);
         if (var41.size() != 3) {
            throw new IOException("蓝图缺少尺寸");
         } else {
            var6 = new Vec3i(var41.getInt(0), var41.getInt(1), var41.getInt(2));
            if (var6.getX() >= 1 && var6.getX() <= 48 && var6.getY() >= 1 && var6.getY() <= 48 && var6.getZ() >= 1 && var6.getZ() <= 48) {
               List var43;
               if (var4.contains("palettes", 9)) {
                  NbtList var44 = var4.getList("palettes", 9);
                  if (var44.isEmpty() || var44.size() > 128) {
                     throw new IOException("蓝图调色板无效");
                  }

                  var43 = validatePalette(var44.getList(0));

                  for (int var46 = 1; var46 < var44.size(); var46++) {
                     if (validatePalette(var44.getList(var46)).size() != var43.size()) {
                        throw new IOException("蓝图调色板长度不一致");
                     }
                  }
               } else {
                  var43 = validatePalette(var4.getList("palette", 10));
               }

               ArrayList<BlueprintCatalog.Cell> var45 = var3 ? new ArrayList<>() : null;
               BitSet var47 = new BitSet(var6.getX() * var6.getY() * var6.getZ());
               NbtList var48 = var4.getList("blocks", 10);
               if (var48.size() > 32768) {
                  throw new IOException("蓝图格数超过限制");
               } else {
                  int var49 = 0;
                  int var12 = 0;

                  while (var12 < var48.size()) {
                     NbtCompound var13 = var48.getCompound(var12);
                     NbtList var14 = var13.getList("pos", 3);
                     if (var14.size() == 3 && var13.contains("state", 3)) {
                        int var15 = var14.getInt(0);
                        int var16 = var14.getInt(1);
                        int var17 = var14.getInt(2);
                        int var18 = var13.getInt("state");
                        if (var15 >= 0
                           && var16 >= 0
                           && var17 >= 0
                           && var15 < var6.getX()
                           && var16 < var6.getY()
                           && var17 < var6.getZ()
                           && var18 >= 0
                           && var18 < var43.size()) {
                           int var19 = (var16 * var6.getZ() + var17) * var6.getX() + var15;
                           if (var47.get(var19)) {
                              throw new IOException("重复的蓝图坐标");
                           }

                           var47.set(var19);
                           BlockState var20 = (BlockState)var43.get(var18);
                           if (!skip(var20)) {
                              var49++;
                              if (var45 != null) {
                                 var45.add(new BlueprintCatalog.Cell(new BlockPos(var15, var16, var17), var20));
                              }
                           }

                           var12++;
                           continue;
                        }

                        throw new IOException("蓝图方块位置或调色板索引无效");
                     }

                     throw new IOException("蓝图方块条目无效");
                  }

                  if (var49 == 0) {
                     throw new IOException("蓝图没有可施工方块");
                  } else {
                     String var50 = var4.getString("SocietyBotsLabel");
                     if (!var50.isEmpty() && var50.matches("[\\p{L}\\p{N} _-]{1,32}")) {
                        var1 = var50;
                     }

                     return new BlueprintCatalog.Scan(
                        new BlueprintCatalog.Metadata(var1, var6, var49), var45 == null ? List.of() : var45
                     );
                  }
               }
            } else {
               throw new IOException("蓝图每轴应为 1–48 格");
            }
         }
      }
   }

   static boolean safe(BlockState var0) {
      Identifier var1 = Registries.BLOCK.getId(var0.getBlock());
      return var1.getNamespace().equals("minecraft")
         && !var1.getPath().contains("command_block")
         && !var0.isOf(Blocks.BARRIER)
         && !var0.isOf(Blocks.BEDROCK)
         && !var0.isOf(Blocks.LIGHT)
         && !var0.isOf(Blocks.SPAWNER)
         && !var0.isOf(Blocks.END_PORTAL)
         && !var0.isOf(Blocks.END_PORTAL_FRAME)
         && !var0.isOf(Blocks.NETHER_PORTAL)
         && !var0.isOf(Blocks.END_GATEWAY)
         && !var0.isOf(Blocks.REINFORCED_DEEPSLATE)
         && !var0.isOf(Blocks.STRUCTURE_BLOCK)
         && !var0.isOf(Blocks.JIGSAW)
         && !var0.isOf(Blocks.MOVING_PISTON)
         && !var0.isOf(Blocks.PISTON_HEAD)
         && !var0.isOf(Blocks.BUDDING_AMETHYST)
         && !var0.isOf(Blocks.INFESTED_STONE)
         && !var1.getPath().startsWith("infested_")
         && !var0.isOf(Blocks.TNT)
         && item(var0) != Items.AIR;
   }

   static Item item(BlockState var0) {
      if (var0.isOf(Blocks.WATER)) {
         return Items.WATER_BUCKET;
      } else if (var0.isOf(Blocks.DIRT_PATH)) {
         return Items.DIRT;
      } else if (var0.isOf(Blocks.WALL_TORCH)) {
         return Items.TORCH;
      } else if (var0.isOf(Blocks.SOUL_WALL_TORCH)) {
         return Items.SOUL_TORCH;
      } else {
         Identifier var1 = Registries.BLOCK.getId(var0.getBlock());
         String var2 = var1.getPath();
         if (var2.endsWith("_wall_banner")) {
            return Registries.ITEM.get(new Identifier(var1.getNamespace(), var2.replace("_wall_banner", "_banner")));
         } else {
            return !var2.endsWith("_wall_sign") && !var2.endsWith("_wall_hanging_sign")
               ? var0.getBlock().asItem()
               : Registries.ITEM.get(new Identifier(var1.getNamespace(), var2.replace("_wall_", "_")));
         }
      }
   }

   static boolean follower(BlockState var0) {
      return var0.getBlock() instanceof DoorBlock && var0.get(DoorBlock.HALF) == DoubleBlockHalf.UPPER
         || var0.getBlock() instanceof BedBlock && var0.get(BedBlock.PART) == BedPart.HEAD
         || var0.getBlock() instanceof TallPlantBlock && var0.get(TallPlantBlock.HALF) == DoubleBlockHalf.UPPER;
   }

   static Map<Item, Integer> materials(Collection<BlueprintCatalog.Cell> var0) {
      HashMap<Item, Integer> var1 = new HashMap<>();

      for (BlueprintCatalog.Cell var2 : var0) {
         if (!follower(var2.state())) {
            var1.merge(item(var2.state()), cost(var2.state()), Integer::sum);
         }
      }

      return Map.copyOf(var1);
   }

   static int cost(BlockState var0) {
      return var0.getBlock() instanceof SlabBlock && var0.get(SlabBlock.TYPE) == SlabType.DOUBLE ? 2 : 1;
   }

   static List<BlueprintCatalog.Cell> rotate(BlueprintCatalog.Template var0, BlueprintCatalog.Module var1, BlockPos var2) {
      BlockRotation var3 = switch (var1.rotation()) {
         case 0 -> BlockRotation.NONE;
         case 90 -> BlockRotation.CLOCKWISE_90;
         case 180 -> BlockRotation.CLOCKWISE_180;
         case 270 -> BlockRotation.COUNTERCLOCKWISE_90;
         default -> throw new IllegalArgumentException("仅支持 0/90/180/270 度");
      };
      BlockPos var4 = var2.add(var1.x(), var1.y(), var1.z());
      return var0.cells().stream().map(var4x -> {
         BlockPos var5 = StructureTemplate.transformAround(var4x.pos(), BlockMirror.NONE, var3, BlockPos.ORIGIN);
         BlockPos var6 = StructureTemplate.applyTransformedOffset(var4, BlockMirror.NONE, var3, var0.size().getX(), var0.size().getZ());
         return new BlueprintCatalog.Cell(var6.add(var5), recolor(var4x.state(), var1.palette()).rotate(var3));
      }).toList();
   }

   static BlockState recolor(BlockState var0, String var1) {
      if (var1.equals("original")) {
         return var0;
      } else {
         Identifier var2 = Registries.BLOCK.getId(var0.getBlock());
         String var3 = var2.getPath();
         String var4 = var3;
         if (var1.equals("castle")) {
            if (var3.equals("cobblestone") || var3.equals("mossy_cobblestone")) {
               var4 = "stone_bricks";
            } else if (var3.startsWith("cobblestone_")) {
               var4 = "stone_brick_" + var3.substring("cobblestone_".length());
            } else if (var3.endsWith("_planks")) {
               var4 = "stone_bricks";
            }
         } else {
            if (!var1.equals("spruce")) {
               throw new IllegalArgumentException("未知材质主题");
            }

            var4 = var3.replaceFirst(
               "^(stripped_)?(?:dark_oak|oak|birch|jungle|acacia|mangrove|cherry)_(log|wood|planks|stairs|slab|fence|door|trapdoor|fence_gate)$", "$1spruce_$2"
            );
         }

         Identifier var5 = new Identifier(var2.getNamespace(), var4);
         if (!var4.equals(var3) && Registries.BLOCK.containsId(var5)) {
            NbtCompound var6 = NbtHelper.fromBlockState(var0);
            var6.putString("Name", var5.toString());
            if (var4.equals("stone_bricks")) {
               var6.remove("Properties");
            }

            return NbtHelper.toBlockState(Registries.BLOCK.getReadOnlyWrapper(), var6);
         } else {
            return var0;
         }
      }
   }

   static enum Bucket {
      UNCLASSIFIED(""),
      T0("buildings/t0_micro"),
      T1("buildings/t1_simple"),
      T2("buildings/t2_standard"),
      T3("buildings/t3_luxury"),
      INFRASTRUCTURE("infrastructure");

      final String directory;

      private Bucket(String var3) {
         this.directory = var3;
      }

      static BlueprintCatalog.Bucket building(Vec3i var0, int var1) {
         if (var1 >= 20 && var1 <= 90 && var0.getX() >= 3 && var0.getZ() >= 3 && var0.getY() >= 3) {
            return T0;
         } else if (var1 >= 91 && var1 <= 200) {
            return T1;
         } else if (var1 >= 201 && var1 <= 500) {
            return T2;
         } else {
            return var1 > 500 ? T3 : UNCLASSIFIED;
         }
      }
   }

   private record Cached(String signature, BlueprintCatalog.Template template) {
   }

   record Cell(BlockPos pos, BlockState state) {
   }

   private record Expanded(List<BlueprintCatalog.Cell> cells, Map<String, Map<Item, Integer>> bom) {
   }

   private record Metadata(String label, Vec3i size, int count) {
   }

   record Module(String id, int x, int y, int z, int rotation, String palette) {
   }

   private record Scan(BlueprintCatalog.Metadata metadata, List<BlueprintCatalog.Cell> cells) {
   }

   @FunctionalInterface
   private interface Source {
      InputStream open() throws IOException;
   }

   static final class Template {
      private final String id;
      private final String style;
      private final BlueprintCatalog.Metadata meta;
      private final BlueprintCatalog.Bucket bucket;
      private final BlueprintCatalog.Source source;
      private final BlueprintCatalog.Expanded direct;

      private Template(
         String var1, BlueprintCatalog.Metadata var2, BlueprintCatalog.Bucket var3, String var4, BlueprintCatalog.Source var5, BlueprintCatalog.Expanded var6
      ) {
         this.id = var1;
         this.meta = var2;
         this.bucket = var3;
         this.style = var4;
         this.source = var5;
         this.direct = var6;
      }

      String id() {
         return this.id;
      }

      String label() {
         return this.meta.label();
      }

      Vec3i size() {
         return this.meta.size();
      }

      int blockCount() {
         return this.meta.count();
      }

      BlueprintCatalog.Bucket bucket() {
         return this.bucket;
      }

      String style() {
         return this.style;
      }

      List<BlueprintCatalog.Cell> cells() {
         return this.expanded().cells();
      }

      Map<String, Map<Item, Integer>> bom() {
         return this.expanded().bom();
      }

      private BlueprintCatalog.Expanded expanded() {
         if (this.direct != null) return this.direct;
         synchronized (BlueprintCatalog.EXPANDED) {
            BlueprintCatalog.Expanded cached = BlueprintCatalog.EXPANDED.get(this);
            if (cached != null) return cached;
            try (InputStream input = this.source.open()) {
               BlueprintCatalog.Scan result = BlueprintCatalog.scan(this.id, this.meta.label(), input, true);
               if (!result.metadata().equals(this.meta)) throw new IOException("蓝图已修改，请重新打开目录");
               BlueprintCatalog.Expanded expanded = BlueprintCatalog.expand(result.cells());
               BlueprintCatalog.EXPANDED.put(this, expanded);
               return expanded;
            } catch (RuntimeException | IOException e) {
               throw new IllegalArgumentException("蓝图不可用：" + this.id + "（" + e.getMessage() + "）", e);
            }
         }
      }
   }
}
