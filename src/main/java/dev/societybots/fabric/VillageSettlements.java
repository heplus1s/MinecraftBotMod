package dev.societybots.fabric;

import dev.societybots.core.BotOccupation;
import dev.societybots.core.Employment;
import dev.societybots.core.Payroll;
import dev.societybots.core.PayrollJournal;
import dev.societybots.core.Roster;
import dev.societybots.militia.LightUnitEconomy;
import dev.societybots.militia.LightUnitEntity;
import java.io.BufferedReader;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.Map.Entry;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.stream.StreamSupport;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.BedBlock;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.BarrelBlockEntity;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.LootableContainerBlockEntity;
import net.minecraft.block.enums.BedPart;
import net.minecraft.entity.passive.VillagerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtHelper;
import net.minecraft.nbt.NbtList;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.tag.StructureTags;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.BlockPos.Mutable;
import net.minecraft.world.BlockView;
import net.minecraft.world.PersistentState;
import net.minecraft.world.World;
import net.minecraft.world.Heightmap.Type;
import net.minecraft.world.chunk.ChunkSection;
import net.minecraft.world.chunk.WorldChunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class VillageSettlements extends PersistentState {
   private static final int MAX_TOWNS = 16;
   private static final int MAX_PHASE = 7;
   private static final long INHABITED_LIMIT = 7200L;
   private static final int[][] CANDIDATES = new int[][]{new int[2], {8, 0}, {0, 8}, {-8, 0}, {0, -8}, {8, 8}, {-8, 8}, {-8, -8}, {8, -8}};
   private final Map<UUID, VillageSettlements.Town> towns = new LinkedHashMap<>();
   private static final Map<ServerWorld, Integer> SCAN = new WeakHashMap<>();
   private final Map<UUID, UUID> settledResidents = new HashMap<>();
   private final Map<UUID, VillageSettlements.Home> homes = new LinkedHashMap<>();
   private final Map<BlockPos, VillageSettlements.Witness> construction = new HashMap<>();
   private final Map<UUID, BlockPos> warCores = new HashMap<>();
   private final Map<BlockPos, VillageSettlements.WarDamage> warDamage = new LinkedHashMap<>();
   private final Map<UUID, UUID> repairJobs = new HashMap<>();
   private final Map<UUID,UUID> fortificationJobs=new HashMap<>();
   private final Set<UUID> fortified=new HashSet<>();
   private final Map<UUID, Set<BlockPos>> repairTargets = new HashMap<>();
   private static final int WAR_DAMAGE_CAP = 8192;
   private static final int REPAIR_BATCH = 128;
   private static final int MAX_WITNESSES = 65536;
   private static final int MAX_HOMES = 256;
   private static final Map<ServerWorld, Map<UUID, WorkWalk>> WALKS = new WeakHashMap<>();
   private static final Logger LOG = LoggerFactory.getLogger("SocietyBotsVillages");
   private static final BlueprintCatalog.Bucket[] PHASES = new BlueprintCatalog.Bucket[]{
      BlueprintCatalog.Bucket.INFRASTRUCTURE,
      BlueprintCatalog.Bucket.INFRASTRUCTURE,
      BlueprintCatalog.Bucket.T0,
      BlueprintCatalog.Bucket.T1,
      BlueprintCatalog.Bucket.T2,
      BlueprintCatalog.Bucket.T2,
      BlueprintCatalog.Bucket.T3
   };
   private static final int[] MIN_TIER = new int[]{20, 91, 201, 501};
   private static VillageSettlements.Settings settings;
   private static final Set<String> NATIVE_UNOPENED_LOOT = Set.of(
      "minecraft:chests/simple_dungeon",
      "minecraft:chests/abandoned_mineshaft",
      "minecraft:chests/buried_treasure",
      "minecraft:chests/igloo_chest",
      "minecraft:chests/desert_pyramid",
      "minecraft:chests/jungle_temple",
      "minecraft:chests/ruined_portal",
      "minecraft:chests/shipwreck_map",
      "minecraft:chests/shipwreck_supply",
      "minecraft:chests/shipwreck_treasure",
      "minecraft:chests/underwater_ruin_big",
      "minecraft:chests/underwater_ruin_small",
      "minecraft:chests/stronghold_corridor",
      "minecraft:chests/stronghold_crossing",
      "minecraft:chests/stronghold_library",
      "minecraft:chests/woodland_mansion",
      "minecraft:chests/pillager_outpost",
      "minecraft:chests/ancient_city",
      "minecraft:chests/ancient_city_ice_box"
   );

   private VillageSettlements() {
   }

   static void install() {
      ServerLifecycleEvents.SERVER_STARTED.register(var0 -> settings = VillageSettlements.Settings.load());
      ServerTickEvents.END_SERVER_TICK.register(var0 -> {
         ServerWorld var1 = var0.getOverworld();
         if (settings != null && var1 != null) {
            walk(var1);
            progressFormalHomes(var1, var0.getTicks());
            if (var0.getTicks() % 200 == 135) {
               tick(var1);
            }
         }
      });
   }

   private static VillageSettlements get(ServerWorld var0) {
      return var0.getPersistentStateManager().getOrCreate(VillageSettlements::read, VillageSettlements::new, "societybots_villages");
   }

   static List<dev.societybots.core.FortificationPlan.Rect> buildingBounds(ServerWorld world, UUID lord) {
      var state=get(world);var points=new ArrayList<BlockPos>();
      state.construction.forEach((pos,witness)->{if(lord.equals(witness.owner()))points.add(pos);});
      state.homes.forEach((id,home)->{if(lord.equals(id)||lord.equals(state.settledResidents.get(id))) home.queue().forEach(c->points.add(c.pos()));});
      if(points.isEmpty())return List.of();
      return List.of(new dev.societybots.core.FortificationPlan.Rect(points.stream().mapToInt(BlockPos::getX).min().orElseThrow(),points.stream().mapToInt(BlockPos::getZ).min().orElseThrow(),points.stream().mapToInt(BlockPos::getX).max().orElseThrow(),points.stream().mapToInt(BlockPos::getZ).max().orElseThrow()));
   }

   private static boolean available(ServerWorld var0, BlockPos var1) {
      return WorkWalk.loaded(var0, var1);
   }

   private static boolean unclaimed(ServerWorld var0, UUID var1, BlockPos var2) {
      return LandAuthority.mayPlacePublicRemains(var0, var1, var2);
   }

   private static void tick(ServerWorld var0) {
      MinecraftServer var1 = var0.getServer();
      get(var0).pruneProjects(var0);
      List var2 = var0.getPlayers().stream().filter(SocietyBotsMod::isRegisteredOrdinary).toList();
      if (!var2.isEmpty()) {
         int var3 = SCAN.getOrDefault(var0, 0);
         SCAN.put(var0, var3 + 1);
         ServerPlayerEntity var4 = (ServerPlayerEntity)var2.get(Math.floorMod(var3, var2.size()));
         UUID var5 = var4.getUuid();
         if (!BlueprintProjects.explicitBusy(var1, var5)
               && AdvancedPriorities.level(var4) == dev.societybots.core.AdvancedArbitration.Level.FREE_AUTONOMY) {
            VillageSettlements var6 = get(var0);
            VillageSettlements.Town var7 = var6.towns.get(var5);
            boolean var8 = LightBuyerAccess.liveIndependent(var4);
            if (var8 && LiveNobility.mayLead(var1, var5)) {
               if (var7 != null && var7.job != null) {
                  if (!BlueprintProjects.exists(var0, var7.job)) {
                     var6.record(new Town(var5, var7.center, var7.phase, null, var7.firstHome));
                  } else if (BlueprintProjects.finished(var0, var7.job)) {
                     int var30 = var7.phase + 1;
                     var6.record(new VillageSettlements.Town(var5, var7.center, var30, null, var7.firstHome));
                  } else {
                     BlockPos var31 = var7.center.west().north(2);
                     restock(var0, var4, var31, var2x -> mayBuild(var0, var5, var2x), BlueprintProjects.villageRequirements(var0, var7.job));
                  }
               } else if (var7 == null || !repairStep(var0, var6, var7, var4)) {
                  if(var7!=null&&fortificationStep(var0,var6,var7,var4))return;
                  if (var7 == null || var7.phase < 7) {
                     BigInteger var9 = readBalance(var0, var5);
                     if (var9 != null) {
                        long var10;
                        try {
                           int var12 = LightUnitEconomy.diplomaticParents(var1).values().stream().mapToInt(var1x -> var5.equals(var1x) ? 1 : 0).sum();
                           var10 = (long)var12 * settings.reserveMonths;
                           PayrollJournal var13 = LiveHiring.read(var1);

                           for (Payroll.State var14 : var13.entries()) {
                              Employment var16 = var14.agreement();
                              if (var5.equals(var16.employer()) && var16.terms() != null) {
                                 if (var14.price() == null || !var14.price().currency().equals("note")) {
                                    return;
                                 }

                                 long var17 = settings.reserveMonths * 720000L;
                                 long var19 = 1L + (var17 - 1L) / var16.terms().interval() + var16.consecutiveMisses();
                                 var10 = Math.addExact(
                                    var10, var16.terms().wages().multiply(BigDecimal.valueOf(var19)).setScale(0, RoundingMode.CEILING).longValueExact()
                                 );
                              }
                           }
                        } catch (IllegalArgumentException | ArithmeticException | IOException var29) {
                           return;
                        }

                        if (canSpend(var9, MIN_TIER[0], settings.labor, var10)) {
                           if (var7 == null) {
                              if (var6.towns.size() >= 16) {
                                 return;
                              }

                              int[] var32 = CANDIDATES[Math.floorMod(var3 / var2.size(), CANDIDATES.length)];
                              BlockPos var34 = VillageLandPurchases.pendingCenter(var0, var5);
                              BlockPos var36 = var4.getBlockPos().add(var32[0] * 4, 0, var32[1] * 4);
                              BlockPos var38 = var34 != null ? var34 : new BlockPos((var36.getX() >> 4) * 16 + 8, var36.getY(), (var36.getZ() >> 4) * 16 + 8);
                              boolean var40 = var34 != null && VillageLandPurchases.approved(var0, var5, var34);
                              if (!safeSite(var0, var5, var38, var6, var40, lordResidence(var1, var5) ? var5 : null)) {
                                 return;
                              }

                              Long var42 = openingBudget();
                              if (var42 == null
                                 || !canSpend(var9, var42, settings.labor, var10)
                                 || !VillageLandPurchases.acquire(var0, var5, var38, BigDecimal.valueOf(var42 + settings.labor), BigDecimal.valueOf(var10))) {
                                 return;
                              }

                              var7 = new VillageSettlements.Town(var5, var38, 0, null, null);
                              var6.record(var7);
                           }

                           BlockPos var33 = var7.center.west().north(2);
                           BlockPos var35 = var7.center.east().north(2);
                           if (available(var0, var7.center) && mayBuild(var0, var5, var33) && mayBuild(var0, var5, var35)) {
                              if (store(var0, var4, var5, var33) && store(var0, var4, var5, var35)) {
                                 Map<String, BlueprintCatalog.Template> var37 = BlueprintCatalog.load();
                                 BotOccupation.Profession var39 = BotLifecycle.entries(var1)
                                    .stream()
                                    .filter(var1x -> var1x.id().equals(var5))
                                    .findFirst()
                                    .map(Roster.Bot::profession)
                                    .orElse(BotOccupation.Profession.NONE);
                                 String var41 = biomeStyle(var0, var7.center);

                                 for (BlueprintCatalog.Template var43 : pick(var37, PHASES[var7.phase], var7.phase, var9, settings.labor, var10, var39, var41,
                                       !dev.societybots.core.FortificationPlan.fullCity(new BigDecimal(var9),LiveNobility.rank(var1,var5)==dev.societybots.core.NobilityLedger.Rank.KING))) {
                                    for (BlockPos var44 : lots(var7.center, var7.phase, var43)) {
                                       try {
                                          if (mustFit(var0, var5, var44, var43)) {
                                             String var21 = var41.equals("taiga") && !var43.style().equals("taiga") ? "spruce" : "original";
                                             List<BlueprintCatalog.Cell> var22 = BlueprintProjects.compile(
                                                var37,
                                                List.of(new BlueprintCatalog.Module(var43.id(), 0, 0, 0, 0, var21)),
                                                var44,
                                                var2x -> mayBuild(var0, var5, var2x)
                                             );
                                             if (!var22.stream().anyMatch(var2x -> !var0.getBlockState(var2x.pos()).isAir() || var6.homeTaken(var0, var2x.pos())
                                                 || OldHomeSales.reserved(var0, var2x.pos()))) {
                                                Predicate<BlockPos> var23 = var2x -> mayBuild(var0, var5, var2x);
                                                Map<Item, Integer> var24 = BlueprintCatalog.materials(var22);
                                                long var25 = var24.values().stream().mapToLong(Integer::longValue).sum();
                                                if (!canSpend(var9, var25, settings.labor, var10)) {
                                                   return;
                                                }

                                                restock(var0, var4, var33, var23, var24);
                                                UUID var27 = BlueprintProjects.startVillage(var0, var4, var33, var35, var22);
                                                if (var27 != null) {
                                                   if (var7.phase == 2 && !var6.warCores.containsKey(var5)) {
                                                      var22.stream()
                                                         .filter(VillageSettlements::warBreakable)
                                                         .findFirst()
                                                         .ifPresent(var2x -> var6.warCores.put(var5, var2x.pos().toImmutable()));
                                                   }

                                                   var6.record(
                                                      new VillageSettlements.Town(
                                                         var5, var7.center, var7.phase, var27, var7.phase == 2 ? var44 : var7.firstHome
                                                      )
                                                   );
                                                } else if (var4.squaredDistanceTo(Vec3d.ofCenter(var33)) > 144.0) {
                                                   send(var0, var4, var7.center);
                                                }

                                                return;
                                             }
                                          }
                                       } catch (IllegalArgumentException var28) {
                                       }
                                    }
                                 }
                              } else {
                                 sendToward(var0, var4, var7.center);
                              }
                           }
                        }
                     }
                  }
               }
            } else {
               if ((var8 || VillageSettlements.LayerTwo.eligible(var1, var5)) && !buildFormalHome(var0, var4, var8) && !var8) {
                  sendFormal(var0, var4, var6);
               }
            }
         }
      }
   }

   private static boolean fortificationStep(ServerWorld world,VillageSettlements state,Town town,ServerPlayerEntity lord) {
      UUID id=lord.getUuid(),job=state.fortificationJobs.get(id);
      BlockPos warehouse=town.center.west().north(2),staging=town.center.east().north(2);
      if(job!=null){
         if(!BlueprintProjects.exists(world,job)){state.fortificationJobs.remove(id);state.markDirty();return false;}
         if(BlueprintProjects.finished(world,job)){state.fortificationJobs.remove(id);state.fortified.add(id);state.markDirty();return false;}
         restock(world,lord,warehouse,p->mayBuild(world,id,p),BlueprintProjects.villageRequirements(world,job));return true;
      }
      if(state.fortified.contains(id)||town.phase<3)return false;
      var cash=titleSavings(world.getServer(),id);var reserve=titleReserve(world.getServer(),id);
      if(cash==null||reserve==null)return false;
      boolean city=dev.societybots.core.FortificationPlan.fullCity(cash,LiveNobility.rank(world.getServer(),id)==dev.societybots.core.NobilityLedger.Rank.KING);
      if(city&&town.phase<7)return false;
      try {
         var draft=FortificationProjects.plan(world,id,List.of(),List.of(),cash,false,new dev.societybots.core.FortificationPlan.Preference(null,cash.subtract(reserve).max(BigDecimal.ZERO)),p->mayBuild(world,id,p));
         if(cash.subtract(reserve).compareTo(BigDecimal.valueOf(draft.cost()+settings.labor))<0)return false;
         restock(world,lord,warehouse,p->mayBuild(world,id,p),BlueprintCatalog.materials(draft.cells()));
         job=BlueprintProjects.startVillage(world,lord,warehouse,staging,draft.cells());
         if(job==null)return false;state.fortificationJobs.put(id,job);state.markDirty();return true;
      } catch(IOException|IllegalArgumentException unavailable){return false;}
   }

   private static Long openingBudget() {
      Map<String, BlueprintCatalog.Template> var0 = BlueprintCatalog.load();
      long var1 = Long.MAX_VALUE;
      long var3 = Long.MAX_VALUE;
      long var5 = Long.MAX_VALUE;

      for (BlueprintCatalog.Template var7 : var0.values()) {
         if (var7.bucket() == BlueprintCatalog.Bucket.INFRASTRUCTURE) {
            if (priority(var7, 0, BotOccupation.Profession.NONE) == 0) {
               var1 = Math.min(var1, (long)var7.blockCount());
            }

            if (priority(var7, 1, BotOccupation.Profession.NONE) == 0) {
               var3 = Math.min(var3, (long)var7.blockCount());
            }
         }

         if (var7.bucket() == BlueprintCatalog.Bucket.T0 || var7.bucket() == BlueprintCatalog.Bucket.T1) {
            var5 = Math.min(var5, (long)var7.blockCount());
         }
      }

      return var1 != Long.MAX_VALUE && var3 != Long.MAX_VALUE && var5 != Long.MAX_VALUE ? var1 + var3 + var5 : null;
   }

   static boolean mayBuild(ServerWorld var0, UUID var1, BlockPos var2) {
      return !TerritoryTransferCleanup.fenced(var0, var1, var2) && available(var0, var2)
            && VillageLandPurchases.owns(var0, var1, var2) && LandAuthority.mayWorkAsOwner(var0, var1, var2);
   }

   private static boolean canSpend(BigInteger var0, long var1, int var3, long var4) {
      return var0.compareTo(BigInteger.valueOf(var4).add(BigInteger.valueOf(var1 + var3))) > 0;
   }

   static BlueprintCatalog.Bucket affordableHome(BigInteger var0, int var1) {
      if (var0 == null) {
         return BlueprintCatalog.Bucket.UNCLASSIFIED;
      } else if (var1 == 1 && var0.compareTo(BigInteger.valueOf(MIN_TIER[2])) > 0) {
         return BlueprintCatalog.Bucket.T2;
      } else {
         if (var1 == 1 || var1 == 3) {
            if (var0.compareTo(BigInteger.valueOf(MIN_TIER[1])) > 0) {
               return BlueprintCatalog.Bucket.T1;
            }

            if (var0.compareTo(BigInteger.valueOf(MIN_TIER[0])) > 0) {
               return BlueprintCatalog.Bucket.T0;
            }
         }

         if (var1 == 2) {
            if (var0.compareTo(BigInteger.valueOf(MIN_TIER[2])) > 0) {
               return BlueprintCatalog.Bucket.T2;
            }

            if (var0.compareTo(BigInteger.valueOf(MIN_TIER[1])) > 0) {
               return BlueprintCatalog.Bucket.T1;
            }
         }

         return BlueprintCatalog.Bucket.UNCLASSIFIED;
      }
   }

   private static List<BlueprintCatalog.Template> pick(
      Map<String, BlueprintCatalog.Template> var0,
      BlueprintCatalog.Bucket var1,
      int var2,
      BigInteger var3,
      int var4,
      long var5,
      BotOccupation.Profession var7,
      String var8,
      boolean fortressFirst
   ) {
      return var0.values()
         .stream()
         .filter(var1x -> !var1x.id().matches("ft[0-4]_.*") && var1x.bucket() == var1 && var1x.size().getX() <= 22 && var1x.size().getZ() <= 22)
         .filter(var4x -> canSpend(var3, var4x.blockCount(), var4, var5))
         .sorted(
            Comparator.<BlueprintCatalog.Template>comparingInt(t -> var2==2&&fortressFirst&&!t.id().matches(".*(castle|fortress|keep|堡).*" )?1:0)
               .thenComparingInt(var2x -> priority(var2x, var2, var7))
               .thenComparingInt(var1x -> var1x.style().equals(var8) ? 0 : (var1x.style().equals("generic") ? 1 : 2))
               .thenComparing(BlueprintCatalog.Template::id)
         )
         .limit(64L)
         .toList();
   }

   private static String biomeStyle(ServerWorld var0, BlockPos var1) {
      String var2 = var0.getBiome(var1).getKey().map(var0x -> var0x.getValue().getPath()).orElse("plains");
      if (var2.contains("badlands")) {
         return "badlands";
      } else if (var2.contains("jungle")) {
         return "jungle";
      } else if (var2.contains("swamp")) {
         return "swamp";
      } else if (var2.contains("beach") || var2.contains("ocean") || var2.contains("shore")) {
         return "coastal";
      } else if (var2.contains("peak") || var2.contains("meadow") || var2.contains("slope") || var2.contains("windswept")) {
         return "mountain";
      } else if (var2.contains("snow") || var2.contains("frozen") || var2.contains("ice")) {
         return "snowy";
      } else if (var2.contains("taiga") || var2.contains("grove")) {
         return "taiga";
      } else if (var2.contains("desert")) {
         return "desert";
      } else {
         return var2.contains("savanna") ? "savanna" : "plains";
      }
   }

   private static int priority(BlueprintCatalog.Template var0, int var1, BotOccupation.Profession var2) {
      String var3 = (var0.id() + " " + var0.label()).toLowerCase(Locale.ROOT);

      String var4 = switch (var1) {
         case 0 -> "road|street|plaza|道路|小广场";
         case 1 -> "well|fountain|水井";
         default -> "";
         case 4 -> {
            switch (var2) {
               case ARMORER:
               case MASON:
               case TOOLSMITH:
               case WEAPONSMITH:
               case MINER:
               case BUILDER:
                  yield "workshop|smith|forge|工坊|铁匠";
               case BUTCHER:
               case FARMER:
               case FISHERMAN:
               case SHEPHERD:
                  yield "granary|farmhouse|farm|粮仓|农舍|农场";
               case CARTOGRAPHER:
               case TRANSPORTER:
               case CLERK:
               case HOUSEHOLD_STEWARD:
                  yield "market|warehouse|集市|仓库";
               case CLERIC:
               case FLETCHER:
               case LEATHERWORKER:
               case LIBRARIAN:
               default:
                  yield "workshop|market|工坊|集市";
               case SOLDIER:
               case OFFICER:
               case CAVALRY:
                  yield "barrack|watchtower|兵营|哨塔";
            }
         }
         case 5 -> "warehouse|granary|粮仓|仓库";
      };
      return !var4.isEmpty() && !Arrays.stream(var4.split("\\|")).anyMatch(var3::contains) ? 1 : 0;
   }

   private static List<BlockPos> lots(BlockPos var0, int var1, BlueprintCatalog.Template var2) {
      int var3 = var2.size().getX();
      int var4 = var2.size().getZ();

      BlockPos var5 = switch (var1) {
         case 0 -> var0.add(0, 0, 3);
         case 1 -> var0.add(-var3 - 1, 0, 4);
         case 2 -> var0.add(3, 0, -var4 - 4);
         case 3 -> var0.add(-var3 - 3, 0, -var4 - 4);
         case 4 -> var0.add(8, 0, 8);
         case 5 -> var0.add(-var3 - 8, 0, 8);
         default -> var0.add(-var3 / 2, 0, 23 - var4);
      };
      return List.of(
         var5,
         var0.add(-23, 0, -23),
         var0.add(23 - var3, 0, -23),
         var0.add(-23, 0, 23 - var4),
         var0.add(23 - var3, 0, 23 - var4),
         var0.add(5, 0, 5),
         var0.add(-var3 - 5, 0, 5),
         var0.add(-var3 / 2, 0, -23),
         var0.add(-var3 / 2, 0, 23 - var4)
      );
   }

   private static boolean mustFit(ServerWorld var0, UUID var1, BlockPos var2, BlueprintCatalog.Template var3) {
      int var4 = var3.size().getX();
      int var5 = var3.size().getZ();

      for (int var6 = 0; var6 < var4; var6++) {
         for (int var7 = 0; var7 < var5; var7++) {
            BlockPos var8 = var2.add(var6, 0, var7);
            if (!mayBuild(var0, var1, var8)) {
               return false;
            }
         }
      }

      return var3.cells().stream().noneMatch(var0x -> machine(var0x.state()));
   }

   private static boolean safeSite(ServerWorld var0, UUID var1, BlockPos var2, VillageSettlements var3, boolean var4, UUID var5) {
      if (available(var0, var2) && siteColumn(var0, var1, var2, var4)) {
         int var6 = settings.distance;
         if (var3.towns.values().stream().anyMatch(var3x -> !var3x.mayor.equals(var5) && horizontal(var3x.center, var2) < (long)var6 * var6)) {
            return false;
         } else if (var0.getPlayers().stream().anyMatch(var2x -> !ResidentActors.fake(var2x) && horizontal(var2x.getBlockPos(), var2) < (long)var6 * var6)) {
            return false;
         } else {
            for (int var7 = var2.getX() - var6 >> 4; var7 <= var2.getX() + var6 >> 4; var7++) {
               for (int var8 = var2.getZ() - var6 >> 4; var8 <= var2.getZ() + var6 >> 4; var8++) {
                  BlockPos var9 = new BlockPos((var7 << 4) + 8, var2.getY(), (var8 << 4) + 8);
                  if (horizontal(var9, var2) <= (long)(var6 + 12) * (var6 + 12)) {
                     WorldChunk var10 = var0.getChunkManager().getWorldChunk(var7, var8);
                     if (var10 == null) {
                        return false;
                     }

                     boolean var11 = var5 != null && mayBuild(var0, var5, var9);
                     if (!var11 && !siteColumn(var0, var1, var9, var4)
                        || !var11 && var10.getInhabitedTime() > 7200L
                        || villagesIn(var0, var10)
                        || !terrainSurvey(var0, var3, var10, var11 ? var5 : null, var7, var8)) {
                        return false;
                     }
                  }
               }
            }

            if (!var0.getEntitiesByClass(VillagerEntity.class, new Box(var2).expand(var6, 32.0, var6), var0x -> var0x.getClass() == VillagerEntity.class)
               .isEmpty()) {
               return false;
            } else {
               for (int var12 = -5; var12 <= 5; var12++) {
                  for (int var13 = -5; var13 <= 5; var13++) {
                     BlockPos var14 = var2.add(var12, 0, var13);
                     if (!available(var0, var14)
                        || !siteColumn(var0, var1, var14, var4)
                        || !var0.getBlockState(var14).isAir()
                        || !var0.getBlockState(var14.up()).isAir()) {
                        return false;
                     }

                     BlockState var15 = var0.getBlockState(var14.down());
                     if (!var15.isOf(Blocks.GRASS_BLOCK)
                        && !var15.isOf(Blocks.DIRT)
                        && !var15.isOf(Blocks.STONE)
                        && !var15.isOf(Blocks.COARSE_DIRT)
                        && !var15.isOf(Blocks.PODZOL)) {
                        return false;
                     }
                  }
               }

               return true;
            }
         }
      } else {
         return false;
      }
   }

   static boolean villagesIn(ServerWorld var0, WorldChunk var1) {
      Registry<net.minecraft.world.gen.structure.Structure> var2 = var0.getRegistryManager().get(RegistryKeys.STRUCTURE);
      return var1.getStructureReferences()
         .keySet()
         .stream()
         .anyMatch(
            var1x -> var2.getEntry(var1x).isIn(StructureTags.VILLAGE)
               || var2.getKey(var1x)
                  .map(var0xx -> var0xx.getValue().getNamespace().equals("minecraft") && var0xx.getValue().getPath().startsWith("village_"))
                  .orElse(false)
         );
   }

   static boolean noConstructionInBand(ServerWorld var0, BlockPos var1) {
      int var2 = var1.getX() >> 4;
      int var3 = var1.getZ() >> 4;
      WorldChunk var4 = var0.getChunkManager().getWorldChunk(var2, var3);
      return var4 != null && terrainSurvey(var0, get(var0), var4, null, var2, var3);
   }

   /** Permit only witnessed self-built starter stations during a wilderness excavation survey. */
   static boolean noForeignConstructionInBand(ServerWorld world, UUID owner, BlockPos pos) {
      var chunk=world.getChunkManager().getWorldChunk(pos.getX()>>4,pos.getZ()>>4);
      return chunk!=null && terrainSurvey(world,get(world),chunk,owner,pos.getX()>>4,pos.getZ()>>4);
   }

   static boolean isNativeUnopenedLoot(BlockEntity var0) {
      if (var0 instanceof LootableContainerBlockEntity var1) {
         NbtCompound var2 = var1.createNbt();
         return !var2.contains("Items")
            && !var2.contains("CustomName")
            && var2.getString("Lock").isEmpty()
            && NATIVE_UNOPENED_LOOT.contains(var2.getString("LootTable"));
      } else {
         return false;
      }
   }

   private static boolean terrainSurvey(ServerWorld var0, VillageSettlements var1, WorldChunk var2, UUID var3, int var4, int var5) {
      ChunkSection[] var6 = var2.getSectionArray();
      Mutable var7 = new Mutable();
      int[] var8 = new int[256];
      int var9 = Integer.MAX_VALUE;
      int var10 = Integer.MIN_VALUE;

      for (int var11 = 0; var11 < 16; var11++) {
         for (int var12 = 0; var12 < 16; var12++) {
            int var13 = var2.sampleHeightmap(Type.WORLD_SURFACE, var11, var12);
            var8[var11 * 16 + var12] = var13;
            var9 = Math.min(var9, var13 - 8);
            var10 = Math.max(var10, var13 + 24);
         }
      }

      int var22 = Math.max(0, var2.getSectionIndex(var9));
      int var23 = Math.min(var6.length - 1, var2.getSectionIndex(var10));

      for (int var24 = var22; var24 <= var23; var24++) {
         ChunkSection var14 = var6[var24];
         if (!var14.isEmpty() && var14.hasAny(var0x -> machine(var0x) || artificial(var0x))) {
            int var15 = (var2.getBottomSectionCoord() + var24) * 16;

            for (int var16 = 0; var16 < 16; var16++) {
               for (int var17 = 0; var17 < 16; var17++) {
                  int var18 = var8[var16 * 16 + var17];

                  for (int var19 = Math.max(0, var18 - 8 - var15); var19 <= Math.min(15, var18 + 24 - var15); var19++) {
                     BlockState var20 = var14.getBlockState(var16, var19, var17);
                     if (machine(var20)) {
                        return false;
                     }

                     if (artificial(var20)) {
                        var7.set(var4 * 16 + var16, var15 + var19, var5 * 16 + var17);
                        if (!var20.isOf(Blocks.CHEST) && !var20.isOf(Blocks.TRAPPED_CHEST) && !var20.isOf(Blocks.BARREL)
                           || !isNativeUnopenedLoot(var2.getBlockEntity(var7))) {
                           VillageSettlements.Witness var21 = var1.construction.get(var7);
                           if (var3 == null
                              || var21 == null
                              || !var3.equals(var21.owner)
                              || !witnessState(var21.state).equals(witnessState(var20)) && (!var20.isOf(Blocks.BARREL) || !ownedStore(var0, var3, var7))) {
                              return false;
                           }
                        }
                     }
                  }
               }
            }
         }
      }

      return true;
   }

   private static boolean siteColumn(ServerWorld var0, UUID var1, BlockPos var2, boolean var3) {
      return unclaimed(var0, var1, var2) || var3 && mayBuild(var0, var1, var2);
   }

   private static boolean artificial(BlockState var0) {
      if (var0.isOf(Blocks.FARMLAND) || var0.getBlock() instanceof net.minecraft.block.CropBlock) return true;
      if (var0.isAir()) {
         return false;
      } else {
         String var1 = Registries.BLOCK.getId(var0.getBlock()).getPath();
         switch (var1.hashCode()) {
            case -1645069965:
               if (var1.equals("polished_granite")) {
                  return true;
               }
               break;
            case -1396219994:
               if (var1.equals("barrel")) {
                  return true;
               }
               break;
            case -1393046460:
               if (var1.equals("beacon")) {
                  return true;
               }
               break;
            case -1380802478:
               if (var1.equals("bricks")) {
                  return true;
               }
               break;
            case -898538269:
               if (var1.equals("smoker")) {
                  return true;
               }
               break;
            case -761143606:
               if (var1.equals("ender_chest")) {
                  return true;
               }
               break;
            case -758067976:
               if (var1.equals("enchanting_table")) {
                  return true;
               }
               break;
            case -505639592:
               if (var1.equals("furnace")) {
                  return true;
               }
               break;
            case -504019183:
               if (var1.equals("crafting_table")) {
                  return true;
               }
               break;
            case -501672540:
               if (var1.equals("polished_andesite")) {
                  return true;
               }
               break;
            case -476692649:
               if (var1.equals("fletching_table")) {
                  return true;
               }
               break;
            case -257227613:
               if (var1.equals("polished_diorite")) {
                  return true;
               }
               break;
            case -155548860:
               if (var1.equals("trapped_chest")) {
                  return true;
               }
               break;
            case -5782814:
               if (var1.equals("damaged_anvil")) {
                  return true;
               }
               break;
            case 3020035:
               if (var1.equals("bell")) {
                  return true;
               }
               break;
            case 3327649:
               if (var1.equals("loom")) {
                  return true;
               }
               break;
            case 92975308:
               if (var1.equals("anvil")) {
                  return true;
               }
               break;
            case 94627585:
               if (var1.equals("chest")) {
                  return true;
               }
               break;
            case 98436988:
               if (var1.equals("glass")) {
                  return true;
               }
               break;
            case 249386820:
               if (var1.equals("stonecutter")) {
                  return true;
               }
               break;
            case 571004489:
               if (var1.equals("cartography_table")) {
                  return true;
               }
               break;
            case 1172333710:
               if (var1.equals("smithing_table")) {
                  return true;
               }
               break;
            case 1378766353:
               if (var1.equals("blast_furnace")) {
                  return true;
               }
               break;
            case 1467901393:
               if (var1.equals("grindstone")) {
                  return true;
               }
               break;
            case 1807616631:
               if (var1.equals("brewing_stand")) {
                  return true;
               }
               break;
            case 2049113808:
               if (var1.equals("chipped_anvil")) {
                  return true;
               }
         }

         return var1.endsWith("_bed")
            || var1.endsWith("_sign")
            || var1.endsWith("_planks")
            || var1.endsWith("_bricks")
            || var1.endsWith("_stairs")
            || var1.endsWith("_slab")
            || var1.endsWith("_fence")
            || var1.endsWith("_wall")
            || var1.endsWith("_door")
            || var1.endsWith("_glass")
            || var1.endsWith("_glass_pane")
            || var1.contains("concrete");
      }
   }

   static boolean ownedStore(ServerWorld var0, UUID var1, BlockPos var2) {
      if (mayBuild(var0, var1, var2) && available(var0, var2)) {
         VillageSettlements.Witness var3 = get(var0).construction.get(var2);
         BlockEntity var5;
         if (var3 != null && var1.equals(var3.owner) && var3.state.isOf(Blocks.BARREL) && (var5 = var0.getBlockEntity(var2)) instanceof BarrelBlockEntity) {
            BarrelBlockEntity var4 = (BarrelBlockEntity)var5;
            if (var4.hasCustomName() && barrelName(var1).equals(var4.getName().getString())) {
               return true;
            }
         }

         return false;
      } else {
         return false;
      }
   }

   static boolean constructionClear(ServerWorld var0, UUID var1, BlockPos var2) {
      if (!machineryClear(var0, var2)) {
         return false;
      } else {
         VillageSettlements var3 = get(var0);
         if (var3.construction.size() >= 65536 && !var3.construction.containsKey(var2)) {
            return false;
         } else {
            for (BlockPos var4 : BlockPos.iterate(var2.add(-3, -3, -3), var2.add(3, 3, 3))) {
               if (!available(var0, var4)) {
                  return false;
               }

               BlockState var6 = var0.getBlockState(var4);
               if (artificial(var6)) {
                  VillageSettlements.Witness var7 = var3.construction.get(var4);
                  if ((var7 == null || !var1.equals(var7.owner) || !witnessState(var6).equals(witnessState(var7.state))) && (!var6.isOf(Blocks.BARREL) || !ownedStore(var0, var1, var4))) {
                     return false;
                  }
               }
            }

            return true;
         }
      }
   }

   static void rememberConstruction(ServerWorld var0, UUID var1, BlockPos var2, BlockState var3) {
      get(var0).rememberConstruction(var1, var2, var3);
   }

   private void rememberConstruction(UUID owner, BlockPos pos, BlockState state) {
      if ((artificial(state) || state.isOf(Blocks.WATER)) && (construction.size() < MAX_WITNESSES || construction.containsKey(pos))) {
         construction.put(pos.toImmutable(), new Witness(owner, state));
         markDirty();
      }
   }

   private static BlockState witnessState(BlockState state) {
      if (state.contains(net.minecraft.state.property.Properties.LIT)) state = state.with(net.minecraft.state.property.Properties.LIT, false);
      if (state.contains(net.minecraft.block.BedBlock.OCCUPIED)) state = state.with(net.minecraft.block.BedBlock.OCCUPIED, false);
      if (state.isOf(Blocks.FARMLAND)) state = state.with(net.minecraft.block.FarmlandBlock.MOISTURE, 0);
      if (state.getBlock() instanceof net.minecraft.block.CropBlock crop) state = crop.getDefaultState();
      return state;
   }

   static boolean witnessedConstruction(ServerWorld world, UUID owner, BlockPos pos) {
      if (!available(world,pos)) return false;
      var witness = get(world).construction.get(pos);
      return witness != null && owner.equals(witness.owner)
         && witnessState(witness.state).equals(witnessState(world.getBlockState(pos)));
   }

   private static boolean warBreakable(BlueprintCatalog.Cell var0) {
      BlockState var1 = var0.state();
      return artificial(var1) && !machine(var1) && !var1.hasBlockEntity() && var1.getFluidState().isEmpty() && BlueprintProjects.homePartner(var0) == null;
   }

   static boolean warStructure(ServerWorld var0, UUID var1, BlockPos var2, BlockState var3) {
      if (var0 != null
         && var1 != null
         && var2 != null
         && var3 != null
         && available(var0, var2)
         && var0.getBlockState(var2).equals(var3)
         && warBreakable(new BlueprintCatalog.Cell(var2, var3))) {
         VillageSettlements var4 = get(var0);
         return var4.warDamage.containsKey(var2) || var4.warDamage.size() >= 8192
            ? false
            : originalWarWitness(var0, var4, var1, var2, var3) && machineryClear(var0, var2);
      } else {
         return false;
      }
   }

   private static boolean originalWarWitness(ServerWorld var0, VillageSettlements var1, UUID var2, BlockPos var3, BlockState var4) {
      VillageSettlements.Town var5 = var1.towns.get(var2);
      VillageSettlements.Witness var6 = var1.construction.get(var3);
      return var5 != null
            && var5.phase >= 3
            && var6 != null
            && var2.equals(var6.owner)
            && var4.equals(var6.state)
            && LightBuyerAccess.isFormalIdentity(var0.getServer(), var2)
            && mayBuild(var0, var2, var3)
         ? Math.abs((var3.getX() >> 4) - (var5.center.getX() >> 4)) <= 1 && Math.abs((var3.getZ() >> 4) - (var5.center.getZ() >> 4)) <= 1
         : false;
   }

   static boolean warCore(ServerWorld var0, UUID var1, BlockPos var2) {
      if (var0 != null && var1 != null && var2 != null && available(var0, var2)) {
         VillageSettlements var3 = get(var0);
         VillageSettlements.Town var4 = var3.towns.get(var1);
         if (var4 == null) {
            return false;
         } else {
            BlockPos var5 = var3.warCores.getOrDefault(var1, var4.firstHome);
            return var2.equals(var5) && warStructure(var0, var1, var2, var0.getBlockState(var2));
         }
      } else {
         return false;
      }
   }

   static BlockPos warAnchor(ServerWorld var0, UUID var1, BlockPos var2) {
      if (var0 != null && var1 != null && var2 != null && available(var0, var2)) {
         VillageSettlements var3 = get(var0);
         VillageSettlements.Town var4 = var3.towns.get(var1);
         if (var4 == null) {
            return null;
         } else {
            BlockPos var5 = var3.warCores.getOrDefault(var1, var4.firstHome);
            if (var5 != null && var5.getX() >> 4 == var2.getX() >> 4 && var5.getZ() >> 4 == var2.getZ() >> 4) {
               return warCore(var0, var1, var5) ? var5 : null;
            } else {
               return null;
            }
         }
      } else {
         return null;
      }
   }

   static boolean warClaimSafe(ServerWorld var0, UUID var1, BlockPos var2) {
      if (var0 != null
         && var1 != null
         && var2 != null
         && available(var0, var2)
         && LightBuyerAccess.isFormalIdentity(var0.getServer(), var1)
         && mayBuild(var0, var1, var2)) {
         int var3 = var2.getX() >> 4;
         int var4 = var2.getZ() >> 4;
         WorldChunk var5 = var0.getChunkManager().getWorldChunk(var3, var4);
         return var5 != null && !villagesIn(var0, var5) && terrainSurvey(var0, get(var0), var5, var1, var3, var4);
      } else {
         return false;
      }
   }

   static boolean recordWarDamage(ServerWorld var0, UUID var1, BlockPos var2, BlockState var3) {
      if (var0 != null
         && var1 != null
         && var2 != null
         && var3 != null
         && available(var0, var2)
         && var0.getBlockState(var2).isAir()
         && warBreakable(new BlueprintCatalog.Cell(var2, var3))
         && LiveWars.atWar(var0.getServer(), var1)) {
         VillageSettlements var4 = get(var0);
         if (var4.warDamage.size() < 8192 && !var4.warDamage.containsKey(var2) && originalWarWitness(var0, var4, var1, var2, var3)) {
            var4.warDamage.put(var2.toImmutable(), new VillageSettlements.WarDamage(var1, var3, var0.getTime()));
            var4.markDirty();
            return true;
         } else {
            return false;
         }
      } else {
         return false;
      }
   }

   static boolean mayRunRepair(ServerWorld var0, UUID var1, UUID var2) {
      return var2 != null && (!var2.equals(get(var0).repairJobs.get(var1)) || !LiveWars.atWar(var0.getServer(), var1));
   }

   private static boolean repairStep(ServerWorld var0, VillageSettlements var1, VillageSettlements.Town var2, ServerPlayerEntity var3) {
      UUID var4 = var2.mayor;
      if (LiveWars.atWar(var0.getServer(), var4)) {
         return var1.repairJobs.containsKey(var4);
      } else {
         UUID var5 = var1.repairJobs.get(var4);
         BlockPos var6 = var2.center.west().north(2);
         BlockPos var7 = var2.center.east().north(2);
         if (var5 != null) {
            if (!BlueprintProjects.exists(var0, var5)) {
               var1.repairJobs.remove(var4);
               var1.repairTargets.remove(var4);
               var1.markDirty();
               return false;
            }
            if (BlueprintProjects.finished(var0, var5)) {
               for (BlockPos var13 : var1.repairTargets.getOrDefault(var4, Set.of())) {
                  VillageSettlements.WarDamage var16 = var1.warDamage.get(var13);
                  if (var16 != null
                     && var4.equals(var16.owner)
                     && available(var0, var13)
                     && var0.getBlockState(var13).equals(var16.state)
                     && originalWarWitness(var0, var1, var4, var13, var16.state)) {
                     var1.warDamage.remove(var13);
                  }
               }

               var1.repairJobs.remove(var4);
               var1.repairTargets.remove(var4);
               var1.markDirty();
            } else {
               restock(var0, var3, var6, var2x -> mayBuild(var0, var4, var2x), BlueprintProjects.villageRequirements(var0, var5));
            }

            return true;
         } else {
            ArrayList<BlueprintCatalog.Cell> var8 = new ArrayList<>();

            for (Entry var9 : var1.warDamage.entrySet()) {
               BlockPos var11 = (BlockPos)var9.getKey();
               VillageSettlements.WarDamage var12 = (VillageSettlements.WarDamage)var9.getValue();
               if (var4.equals(var12.owner)
                  && available(var0, var11)
                  && var0.getBlockState(var11).isAir()
                  && machineryClear(var0, var11)
                  && originalWarWitness(var0, var1, var4, var11, var12.state)) {
                  var8.add(new BlueprintCatalog.Cell(var11, var12.state));
                  if (var8.size() >= 128) {
                     break;
                  }
               }
            }

            if (var8.isEmpty()) {
               return false;
            } else if (store(var0, var3, var4, var6) && store(var0, var3, var4, var7)) {
               var8.sort(
                  Comparator.<BlueprintCatalog.Cell>comparingInt(var0x -> var0x.pos().getY())
                     .thenComparingInt(var0x -> var0x.pos().getX())
                     .thenComparingInt(var0x -> var0x.pos().getZ())
               );
               if (!var6.isWithinDistance(var3.getPos(), 3.2)) {
                  sendToward(var0, var3, var2.center);
                  return true;
               } else {
                  restock(var0, var3, var6, var2x -> mayBuild(var0, var4, var2x), BlueprintCatalog.materials(var8));
                  UUID var14 = BlueprintProjects.startVillage(var0, var3, var6, var7, var8);
                  if (var14 != null) {
                     var1.repairJobs.put(var4, var14);
                     var1.repairTargets.put(var4, Set.copyOf(var8.stream().map(BlueprintCatalog.Cell::pos).toList()));
                     var1.markDirty();
                  }

                  return true;
               }
            } else {
               sendToward(var0, var3, var2.center);
               return true;
            }
         }
      }
   }

   private static boolean machine(BlockState var0) {
      if (var0.isAir()) {
         return false;
      } else {
         Identifier var1 = Registries.BLOCK.getId(var0.getBlock());
         if (!var1.getNamespace().equals("minecraft")) {
            return true;
         } else {
            String var2;
            switch ((var2 = var1.getPath()).hashCode()) {
               case -1628999030:
                  if (var2.equals("moving_piston")) {
                     return true;
                  }
                  break;
               case -1541147505:
                  if (var2.equals("sticky_piston")) {
                     return true;
                  }
                  break;
               case -1276634906:
                  if (var2.equals("piston_head")) {
                     return true;
                  }
                  break;
               case -1227590910:
                  if (var2.equals("redstone_block")) {
                     return true;
                  }
                  break;
               case -1211577292:
                  if (var2.equals("hopper")) {
                     return true;
                  }
                  break;
               case -1210875279:
                  if (var2.equals("redstone_torch")) {
                     return true;
                  }
                  break;
               case -987991687:
                  if (var2.equals("piston")) {
                     return true;
                  }
                  break;
               case -885704051:
                  if (var2.equals("powered_rail")) {
                     return true;
                  }
                  break;
               case -880905839:
                  if (var2.equals("target")) {
                     return true;
                  }
                  break;
               case -870596413:
                  if (var2.equals("redstone_lamp")) {
                     return true;
                  }
                  break;
               case -870260880:
                  if (var2.equals("redstone_wire")) {
                     return true;
                  }
                  break;
               case -844673834:
                  if (var2.equals("comparator")) {
                     return true;
                  }
                  break;
               case -436781176:
                  if (var2.equals("repeater")) {
                     return true;
                  }
                  break;
               case -267658254:
                  if (var2.equals("redstone_wall_torch")) {
                     return true;
                  }
                  break;
               case -241312132:
                  if (var2.equals("activator_rail")) {
                     return true;
                  }
                  break;
               case 3492754:
                  if (var2.equals("rail")) {
                     return true;
                  }
                  break;
               case 102865802:
                  if (var2.equals("lever")) {
                     return true;
                  }
                  break;
               case 241511093:
                  if (var2.equals("dispenser")) {
                     return true;
                  }
                  break;
               case 348607190:
                  if (var2.equals("observer")) {
                     return true;
                  }
                  break;
               case 455962475:
                  if (var2.equals("daylight_detector")) {
                     return true;
                  }
                  break;
               case 757782635:
                  if (var2.equals("detector_rail")) {
                     return true;
                  }
                  break;
               case 970976792:
                  if (var2.equals("tripwire_hook")) {
                     return true;
                  }
                  break;
               case 1511885354:
                  if (var2.equals("tripwire")) {
                     return true;
                  }
                  break;
               case 1925736398:
                  if (var2.equals("dropper")) {
                     return true;
                  }
            }

            return var1.getPath().endsWith("_pressure_plate") || var1.getPath().endsWith("_button");
         }
      }
   }

   static boolean machineryClear(ServerWorld var0, BlockPos var1) {
      for (int var2 = var1.getX() - 4 >> 4; var2 <= var1.getX() + 4 >> 4; var2++) {
         for (int var3 = var1.getZ() - 4 >> 4; var3 <= var1.getZ() + 4 >> 4; var3++) {
            WorldChunk var4 = var0.getChunkManager().getWorldChunk(var2, var3);
            if (var4 == null) {
               return false;
            }

            ChunkSection[] var5 = var4.getSectionArray();

            for (int var6 = Math.max(0, var4.getSectionIndex(var1.getY() - 4));
               var6 <= Math.min(var5.length - 1, var4.getSectionIndex(var1.getY() + 4));
               var6++
            ) {
               ChunkSection var7 = var5[var6];
               if (!var7.isEmpty() && var7.hasAny(VillageSettlements::machine)) {
                  boolean[] var8 = new boolean[1];
                  var7.getBlockStateContainer().count((var1x, var2x) -> {
                     if (var2x > 0 && machine(var1x)) {
                        var8[0] = true;
                     }
                  });
                  if (var8[0]) {
                     return false;
                  }
               }
            }
         }
      }

      return true;
   }

   private static long horizontal(BlockPos var0, BlockPos var1) {
      long var2 = (long)var0.getX() - var1.getX();
      long var4 = (long)var0.getZ() - var1.getZ();
      return var2 * var2 + var4 * var4;
   }

   private static String barrelName(UUID var0) {
      return "家园物资：" + var0;
   }

   private static boolean store(ServerWorld var0, ServerPlayerEntity var1, UUID var2, BlockPos var3) {
      if (!mayBuild(var0, var2, var3) || !constructionClear(var0, var2, var3)) {
         return false;
      } else if (var0.getBlockEntity(var3) instanceof BarrelBlockEntity) {
         return ownedStore(var0, var2, var3);
      } else if (var0.getBlockState(var3).isAir()
         && var0.getBlockState(var3.down()).isSolidBlock(var0, var3.down())
         && var0.getOtherEntities(null, new Box(var3)).isEmpty()
         && var3.isWithinDistance(var1.getPos(), 3.2)) {
         PlayerInventory var4 = var1.getInventory();
         int var5 = -1;

         for (int var6 = 0; var6 < 36; var6++) {
            if (var4.getStack(var6).isOf(Items.BARREL) && !var4.getStack(var6).hasNbt()) {
               var5 = var6;
               break;
            }
         }

         if (var5 < 0) {
            return false;
         } else {
            ItemStack var9 = var4.getStack(var5);
            var9.decrement(1);
            if (!var0.setBlockState(var3, Blocks.BARREL.getDefaultState())) {
               var9.increment(1);
               return false;
            } else {
               BlockEntity var8;
               if ((var8 = var0.getBlockEntity(var3)) instanceof BarrelBlockEntity) {
                  BarrelBlockEntity var7 = (BarrelBlockEntity)var8;
                  var7.setCustomName(Text.literal(barrelName(var2)));
                  var7.markDirty();
                  var4.markDirty();
                  rememberConstruction(var0, var2, var3, var0.getBlockState(var3));
                  return true;
               } else {
                  var0.setBlockState(var3, Blocks.AIR.getDefaultState());
                  var9.increment(1);
                  return false;
               }
            }
         }
      } else {
         return false;
      }
   }

   private static void restock(ServerWorld var0, ServerPlayerEntity var1, BlockPos var2, Predicate<BlockPos> var3, Map<Item, Integer> var4) {
      BlockEntity var6;
      if (!var4.values().stream().noneMatch(var0x -> var0x > 0)
         && var3.test(var2)
         && constructionClear(var0, var1.getUuid(), var2)
         && (var6 = var0.getBlockEntity(var2)) instanceof BarrelBlockEntity) {
         BarrelBlockEntity var5 = (BarrelBlockEntity)var6;
         if (var2.isWithinDistance(var1.getPos(), 3.2)) {
            HashMap<Item, Integer> var14 = new HashMap<>();

            for (int var15 = 0; var15 < var5.size(); var15++) {
               ItemStack var9 = var5.getStack(var15);
               if (!var9.hasNbt()) {
                  var14.merge(var9.getItem(), var9.getCount(), Integer::sum);
               }
            }

            PlayerInventory var16 = var1.getInventory();

            for (int var17 = 0; var17 < 36; var17++) {
               ItemStack var18 = var16.getStack(var17);
               if (!var18.isEmpty() && !var18.hasNbt()) {
                  int var19 = Math.min(var18.getCount(), var4.getOrDefault(var18.getItem(), 0) - var14.getOrDefault(var18.getItem(), 0));
                  if (var19 > 0) {
                     ItemStack var20 = var18.copy();
                     var20.setCount(var19);
                     int var13 = LightWork.put(var0, var2, var3, var20);
                     if (var13 > 0) {
                        var18.decrement(var13);
                        var14.merge(var18.getItem(), var13, Integer::sum);
                     }
                  }
               }
            }

            var16.markDirty();
         } else {
            Map var7 = WALKS.computeIfAbsent(var0, var0x -> new HashMap<>());
            if (!var7.containsKey(var1.getUuid()) && IndependentAutonomy.buildingPathPermitted(var1)) {
               for (BlockPos var10 : StreamSupport.stream(net.minecraft.util.math.Direction.Type.HORIZONTAL.spliterator(), false)
                  .map(var2::offset)
                  .filter(var2x -> available(var0, var2x) && var3.test(var2x))
                  .sorted(Comparator.comparingDouble(var1x -> var1x.getSquaredDistance(var1.getPos())))
                  .toList()) {
                  Optional var12 = WorkWalk.toPoint(var1, var10);
                  if (var12.isPresent()) {
                     IndependentAutonomy.building(var1);
                     var7.put(var1.getUuid(), (WorkWalk)var12.get());
                     break;
                  }
               }
            }
         }
      }
   }

   public static VillageSettlements.HomeStep civilianHome(ServerWorld var0, UUID var1, BlockPos var2, Map<Item, Integer> var3) {
      return settings != null && var0.getRegistryKey().equals(World.OVERWORLD) && LightUnitEconomy.isFreeCivilian(var0.getServer(), var1)
         ? resolveHome(var0, var1, var1, 3, var2, var3)
         : null;
   }

   private static VillageSettlements.HomeStep resolveHome(ServerWorld var0, UUID var1, UUID var2, int var3, BlockPos var4, Map<Item, Integer> var5) {
      VillageSettlements var6 = get(var0);
      VillageSettlements.Home var7 = var6.homes.get(var1);
      if (var7 != null && homeRevoked(var0, var6, var1, var7)) {
         // Pending title changes pause placement; confirmed revocations cannot resume after a failed save.
         if (!confirmedHomeRevocation(var0, var6, var1, var7)) return null;
         var6.homes.remove(var1);
         var6.markDirty();
         var7 = null;
      }
      if (var7 != null && !var2.equals(var7.permit)) {
         if (var7.next < var7.queue.size() && (var3 == 3 || !var1.equals(var2))) {
            return null;
         }

         var7 = null;
      }

      if (var7 == null || var7.next >= var7.queue.size()) {
         if (var5.isEmpty() || var3 == 3 && Math.floorMod(var0.getTime() + var1.hashCode(), 200) >= 20 || var6.homes.size() >= MAX_HOMES && var7 == null) {
            return null;
         }

         if (var7 != null && (var3 == 3 && var7.tier >= 1 || var3 == 2 && var7.tier >= 2)) {
            return null;
         }

         BlockPos var8;
         Predicate<BlockPos> var9;
         if (var3 == 3) {
            VillageSettlements.Town var26 = var6.towns.get(var6.settledResidents.get(var1));
            if (var26 == null || var26.phase < 3 || !var26.center.isWithinDistance(var4, 32.0)) {
               return null;
            }

            var8 = var26.center;
            var9 = var2x -> mayBuild(var0, var26.mayor, var2x);
         } else if (var1.equals(var2)) {
            var8 = VillageLandPurchases.pendingResidenceCenter(var0, var1);
            if (var8 == null || !VillageLandPurchases.residenceApproved(var0, var1, var8)) {
               return null;
            }

            var9 = var2x -> mayBuild(var0, var1, var2x);
         } else {
            VillageSettlements.Town var10 = var6.towns.get(var2);
            if (var10 != null && var10.phase >= 3 && var10.center.isWithinDistance(var4, 32.0) && LightBuyerAccess.independent(var0.getServer(), var2)) {
               var8 = var10.center;
               var9 = var2x -> mayBuild(var0, var2, var2x);
            } else {
               ServerPlayerEntity var11 = var0.getServer().getPlayerManager().getPlayer(var2);
               if (var11 == null || ResidentActors.fake(var11) || var11.getServerWorld() != var0) {
                  return null;
               }

               try {
                  WorkSites.Pin var12 = approvedHousing(var11, var1);
                  if (var12 == null || !var12.in(var0) || !var12.covers(var4)) {
                     return null;
                  }

                  var8 = var12.position();
                  var9 = var3x -> var12.covers(var3x) && unclaimed(var0, var1, var3x);
               } catch (IllegalArgumentException | IOException var25) {
                  return null;
               }
            }
         }

         BigInteger var27 = readBalance(var0, var1);
         BlueprintCatalog.Bucket var28 = affordableHome(var27, var3);
         if (var28 == BlueprintCatalog.Bucket.UNCLASSIFIED) {
            return null;
         }

         long var29;
         try {
            var29 = var3 == 3 ? 0L : (var3 == 2 ? lightReserve(var0.getServer(), var1) : employmentReserve(var0.getServer(), var1));
         } catch (IllegalArgumentException | ArithmeticException | IOException var23) {
            return null;
         }

         int var14 = var28.ordinal() - BlueprintCatalog.Bucket.T0.ordinal();
         if (var7 != null && var7.tier >= var14) {
            return null;
         }

         Map<String, BlueprintCatalog.Template> var15 = BlueprintCatalog.load();

         for (int var16 = var14; var16 >= (var3 == 2 ? 1 : 0) && (var7 == null || var16 > var7.tier); var16--) {
            BlueprintCatalog.Bucket var17 = BlueprintCatalog.Bucket.values()[BlueprintCatalog.Bucket.T0.ordinal() + var16];

            for (BlueprintCatalog.Template var18 : var15.values()) {
               if (var18.bucket() == var17
                  && var18.size().getX() <= 14
                  && var18.size().getZ() <= 14
                  && var18.size().getY() <= 6
                  && canSpend(var27, var18.blockCount(), 0, var29)
                  && var18.bom().containsKey("original")
                  && !var18.bom()
                     .get("original")
                     .entrySet()
                     .stream()
                     .anyMatch(var1x -> var1x.getKey() == Items.WATER_BUCKET || var5.getOrDefault(var1x.getKey(), 0) < var1x.getValue())
                  && !var18.cells().stream().anyMatch(var0x -> machine(var0x.state()))) {
                  for (BlockPos var20 : homeLots(var8, var3, var3 != 3 && var1.equals(var2), var18)) {
                     try {
                        if (var20.isWithinDistance(var4, 16.0) && lineLoaded(var0, var4, var20)) {
                           List<BlueprintCatalog.Cell> var22 = BlueprintProjects.compile(var15, List.of(new BlueprintCatalog.Module(var18.id(), 0, 0, 0, 0, "original")), var20, var9)
                              .stream()
                              .sorted(
                                 Comparator.<BlueprintCatalog.Cell>comparingInt(var0x -> var0x.pos().getY())
                                    .thenComparing(var0x -> BlueprintCatalog.follower(var0x.state()))
                              )
                              .toList();
                           if (!var22.stream()
                                 .anyMatch(
                                    var2x -> !var0.getBlockState(var2x.pos()).isAir()
                                       || var6.homeTaken(var0, var2x.pos())
                                       || OldHomeSales.reserved(var0, var2x.pos())
                                       || BlueprintProjects.reserved(var0, var2x.pos())
                                 )
                              && var0.getBlockState(var20.down()).isSolidBlock(var0, var20.down())) {
                              if (var7 != null && var1.equals(var2) && var7.next >= var7.queue.size()) OldHomeSales.remember(var0, var1, var7.tier, var7.queue);
                              var7 = new VillageSettlements.Home(var2, var20, var18.id(), var16, 0, var22, TerritoryTransferCleanup.bindingEpoch(var0));
                              var6.homes.put(var1, var7);
                              var6.markDirty();
                              break;
                           }
                        }
                     } catch (IllegalArgumentException var24) {
                     }
                  }

                  if (var7 != null && var7.next == 0) {
                     break;
                  }
               }
            }

            if (var7 != null && var7.next == 0) {
               break;
            }
         }
      }

      return nextHomeStep(var0, var6, var1, var2, var3, var4, var5, var7);
   }

   private static VillageSettlements.HomeStep nextHomeStep(
      ServerWorld var0, VillageSettlements var1, UUID var2, UUID var3, int var4, BlockPos var5, Map<Item, Integer> var6, VillageSettlements.Home var7
   ) {
      if (var7 != null && var7.next < var7.queue.size() && (var4 != 2 || var7.tier >= 1)) {
         BlueprintCatalog.Cell var8 = var7.queue.get(var7.next);
         if (homePermission(var0, var2, var3, var4, var8.pos()) && lineLoaded(var0, var5, var8.pos())) {
            if (!BlueprintCatalog.follower(var8.state())) {
               Item var11 = BlueprintCatalog.item(var8.state());
               int var12 = BlueprintCatalog.cost(var8.state());
               return var6.getOrDefault(var11, 0) >= var12 ? new VillageSettlements.HomeStep(var8.pos(), var11, var12) : null;
            } else {
               int var9;
               for (var9 = var7.next; var9 < var7.queue.size() && BlueprintCatalog.follower(var7.queue.get(var9).state()); var9++) {
                  BlueprintCatalog.Cell var10 = var7.queue.get(var9);
                  if (!homePermission(var0, var2, var3, var4, var10.pos()) || !var0.getBlockState(var10.pos()).equals(var10.state())) {
                     return null;
                  }
               }

               var1.homes.put(var2, new VillageSettlements.Home(var3, var7.origin, var7.template, var7.tier, var9, var7.queue, var7.territoryEpoch));
               var1.markDirty();
               if (var9 >= var7.queue.size()) OldHomeSales.completed(var0, var2);
               return null;
            }
         } else {
            return null;
         }
      } else {
         return null;
      }
   }

   private static List<BlockPos> homeLots(BlockPos var0, int var1, boolean var2, BlueprintCatalog.Template var3) {
      if (var2) {
         int var4 = var3.size().getX();
         int var5 = var3.size().getZ();
         return List.of(
            var0.add(-var4 / 2, 0, -var5 / 2), var0.add(-7, 0, -7), var0.add(8 - var4, 0, -7), var0.add(-7, 0, 8 - var5), var0.add(8 - var4, 0, 8 - var5)
         );
      } else {
         return var1 == 2
            ? List.of(var0, var0.add(3, 0, 3), var0.add(-3, 0, -3))
            : List.of(var0.add(4, 0, 5), var0.add(13, 0, 5), var0.add(4, 0, 15), var0.add(-11, 0, 13), var0.add(-13, 0, 4));
      }
   }

   private boolean homeTaken(ServerWorld world, BlockPos pos) {
      return this.homes.entrySet().stream().anyMatch(entry ->
            !confirmedHomeRevocation(world, this, entry.getKey(), entry.getValue())
            && entry.getValue().queue.stream().anyMatch(cell -> cell.pos().equals(pos)));
   }

   private static WorkSites.Pin approvedHousing(ServerPlayerEntity var0, UUID var1) throws IOException {
      String var2 = LightBuyerAccess.registeredName(var0.getServer(), var1);
      return WorkSites.get(var0, WorkSites.Kind.AREA, "居所_" + var2);
   }

   private static boolean homeRevoked(ServerWorld world, VillageSettlements state, UUID resident, Home home) {
      UUID mayor = state.settledResidents.get(resident);
      return home.queue.stream().anyMatch(cell -> {
         BlockPos pos = cell.pos();
         return TerritoryTransferCleanup.invalidatedBinding(world, home.permit, pos, home.territoryEpoch)
             || TerritoryTransferCleanup.invalidatedBinding(world, resident, pos, home.territoryEpoch)
             || mayor != null && TerritoryTransferCleanup.invalidatedBinding(world, mayor, pos, home.territoryEpoch);
      });
   }

   private static boolean confirmedHomeRevocation(ServerWorld world, VillageSettlements state, UUID resident, Home home) {
      UUID mayor = state.settledResidents.get(resident);
      return home.queue.stream().anyMatch(cell -> {
         BlockPos pos = cell.pos();
         return TerritoryTransferCleanup.revokedBinding(world, home.permit, pos, home.territoryEpoch)
             || TerritoryTransferCleanup.revokedBinding(world, resident, pos, home.territoryEpoch)
             || mayor != null && TerritoryTransferCleanup.revokedBinding(world, mayor, pos, home.territoryEpoch);
      });
   }

   private static boolean homePermission(ServerWorld var0, UUID var1, UUID var2, int var3, BlockPos var4) {
      if (var3 == 3) {
         VillageSettlements var10 = get(var0);
         VillageSettlements.Town var11 = var10.towns.get(var10.settledResidents.get(var1));
         return var11 != null && var11.phase >= 3 && var4.isWithinDistance(var11.center, 32.0)
            ? LightBuyerAccess.independent(var0.getServer(), var11.mayor) && mayBuild(var0, var11.mayor, var4)
            : false;
      } else if (var1.equals(var2)) {
         BlockPos var9 = VillageLandPurchases.pendingResidenceCenter(var0, var1);
         return var9 != null && VillageLandPurchases.residenceApproved(var0, var1, var9) && mayBuild(var0, var1, var4);
      } else {
         VillageSettlements.Town var5 = get(var0).towns.get(var2);
         if (var5 != null && var5.phase >= 3 && var4.isWithinDistance(var5.center, 32.0) && LightBuyerAccess.independent(var0.getServer(), var2)) {
            return mayBuild(var0, var2, var4);
         } else if (!unclaimed(var0, var1, var4)) {
            return false;
         } else {
            ServerPlayerEntity var6 = var0.getServer().getPlayerManager().getPlayer(var2);
            if (var6 != null && !ResidentActors.fake(var6) && var6.getServerWorld() == var0) {
               try {
                  WorkSites.Pin var7 = approvedHousing(var6, var1);
                  return var7 != null && var7.in(var0) && var7.covers(var4);
               } catch (IllegalArgumentException | IOException var8) {
                  return false;
               }
            } else {
               return false;
            }
         }
      }
   }

   public static boolean placeCivilianHome(ServerWorld var0, UUID var1, BlockPos var2, ItemStack var3) {
      return LightUnitEconomy.isFreeCivilian(var0.getServer(), var1) && placePrivateHome(var0, var1, var1, 3, var2, var3);
   }

   private static boolean placePrivateHome(ServerWorld var0, UUID var1, UUID var2, int var3, BlockPos var4, ItemStack var5) {
      VillageSettlements var6 = get(var0);
      VillageSettlements.Home var7 = var6.homes.get(var1);
      if (var7 != null && !homeRevoked(var0, var6, var1, var7) && var2.equals(var7.permit) && var7.next < var7.queue.size()) {
         BlueprintCatalog.Cell var8 = var7.queue.get(var7.next);
         if (var8.pos().equals(var4) && !machine(var8.state()) && machineryClear(var0, var4) && !BlueprintProjects.reserved(var0, var4)) {
            UUID var9 = var2;
            if (var3 == 3) {
               VillageSettlements.Town var10 = var6.towns.get(var6.settledResidents.get(var1));
               if (var10 == null) {
                  return false;
               }

               var9 = var10.mayor;
            } else if (!mayBuild(var0, var2, var4)) {
               var9 = var1;
            }

            if (!constructionClear(var0, var9, var4)) {
               return false;
            } else {
               BlockPos var12 = BlueprintProjects.homePartner(var8);
               BlueprintCatalog.Cell var11 = var12 == null ? null : var7.queue.stream().filter(var1x -> var1x.pos().equals(var12)).findFirst().orElse(null);
               if (var12 == null
                  || var11 != null
                     && !machine(var11.state())
                     && !BlueprintProjects.reserved(var0, var12)
                     && machineryClear(var0, var12)
                     && constructionClear(var0, var9, var12)) {
                  LightUnitEntity placer = var3 == 3 && var0.getEntity(var1) instanceof LightUnitEntity unit ? unit : null;
                  if (!BlueprintProjects.placeHome(var0, var8, var11, var5, var4x -> homePermission(var0, var1, var2, var3, var4x), placer)) {
                     return false;
                  } else {
                     rememberConstruction(var0, var9, var4, var8.state());
                     if (var11 != null) {
                        rememberConstruction(var0, var9, var11.pos(), var11.state());
                     }

                     var6.homes.put(var1, new VillageSettlements.Home(var2, var7.origin, var7.template, var7.tier, var7.next + 1, var7.queue, var7.territoryEpoch));
                     if (var7.next + 1 >= var7.queue.size()) OldHomeSales.completed(var0, var1);
                     var6.markDirty();
                     return true;
                  }
               } else {
                  return false;
               }
            }
         } else {
            return false;
         }
      } else {
         return false;
      }
   }

   public static BlockPos migrationTarget(ServerWorld var0, UUID var1, BlockPos var2) {
      MinecraftServer var3 = var0.getServer();
      if (settings != null && var0.getRegistryKey().equals(World.OVERWORLD) && LightUnitEconomy.isFreeCivilian(var3, var1)) {
         VillageSettlements var4 = get(var0);
         UUID var5 = var4.settledResidents.get(var1);
         VillageSettlements.Town var6 = var5 == null ? nearest(var0, var2) : var4.towns.get(var5);
         if (var6 != null
            && var6.phase >= 3
            && var6.center.isWithinDistance(var2, 40.0)
            && LightBuyerAccess.independent(var3, var6.mayor)
            && mayBuild(var0, var6.mayor, var6.center)) {
            BlockPos var7 = var6.center.south();
            VillageSettlements.Home var8 = var4.homes.get(var1);
            if (var8 != null && var8.next >= var8.queue.size()) {
               var7 = houseEntrance(var0, var6, var8.origin, var7);
            } else if (var6.phase >= 7 && var6.firstHome != null) {
               var7 = houseEntrance(var0, var6, var6.firstHome, var7);
            }

            if (!lineLoaded(var0, var2, var7)) {
               return null;
            } else if (var5 != null && var2.isWithinDistance(var7, 9.0)) {
               return null;
            } else if (var2.isWithinDistance(var7, 4.0)) {
               if (var4.settledResidents.size() < 4096) {
                  var4.settledResidents.put(var1, var6.mayor);
                  var4.markDirty();
               }

               return null;
            } else {
               return var7;
            }
         } else {
            return null;
         }
      } else {
         return null;
      }
   }

   private static BlockPos houseEntrance(ServerWorld var0, VillageSettlements.Town var1, BlockPos var2, BlockPos var3) {
      for (BlockPos var4 : List.of(var2.west(2), var2.north(2), var2.west().north(), var2.west(), var2.north())) {
         if (mayBuild(var0, var1.mayor, var4)
            && available(var0, var4.up())
            && available(var0, var4.down())
            && var0.getBlockState(var4).isAir()
            && var0.getBlockState(var4.up()).isAir()
            && var0.getBlockState(var4.down()).isSolidBlock(var0, var4.down())) {
            return var4;
         }
      }

      return var3;
   }

   private static VillageSettlements.Town nearest(ServerWorld var0, BlockPos var1) {
      MinecraftServer var2 = var0.getServer();
      return get(var0)
         .towns
         .values()
         .stream()
         .filter(
            var3 -> var3.phase >= 3
               && var3.center.isWithinDistance(var1, 40.0)
               && available(var0, var3.center)
               && LightBuyerAccess.independent(var2, var3.mayor)
         )
         .min(Comparator.comparingDouble(var1x -> var1x.center.getSquaredDistance(var1)))
         .orElse(null);
   }

   private static boolean lineLoaded(ServerWorld var0, BlockPos var1, BlockPos var2) {
      int var3 = var2.getX() - var1.getX();
      int var4 = var2.getZ() - var1.getZ();
      int var5 = Math.max(Math.abs(var3), Math.abs(var4));

      for (int var6 = 0; var6 <= var5; var6++) {
         BlockPos var7 = var5 == 0 ? var1 : var1.add(var3 * var6 / var5, 0, var4 * var6 / var5);
         if (!available(var0, var7)
            || !available(var0, var7.east(2))
            || !available(var0, var7.west(2))
            || !available(var0, var7.north(2))
            || !available(var0, var7.south(2))) {
            return false;
         }
      }

      return true;
   }

   private static UUID wagedEmployer(MinecraftServer var0, UUID var1) {
      try {
         Employment var2 = LiveHiring.employment(LiveHiring.read(var0), var1);
         return var2.scheme() == Employment.Scheme.WAGED ? var2.employer() : null;
      } catch (IllegalArgumentException | IOException var3) {
         return null;
      }
   }

   private static Map<Item, Integer> inventoryStock(ServerPlayerEntity var0) {
      HashMap<Item, Integer> var1 = new HashMap<>();
      PlayerInventory var2 = var0.getInventory();

      for (int var3 = 0; var3 < 36; var3++) {
         ItemStack var4 = var2.getStack(var3);
         if (!var4.isEmpty() && !var4.hasNbt()) {
            var1.merge(var4.getItem(), var4.getCount(), Integer::sum);
         }
      }

      return var1;
   }

   static boolean currentHomeUsesChunk(ServerWorld world,UUID owner,int chunkX,int chunkZ) {
      Home home=get(world).homes.get(owner);
      return home!=null && home.queue.stream().anyMatch(c -> (c.pos().getX() >> 4) == chunkX && (c.pos().getZ() >> 4) == chunkZ);
   }

   static BlockPos settledHome(ServerWorld world, UUID owner) {
      Home home = get(world).homes.get(owner);
      return home != null && owner.equals(home.permit()) && home.next() == home.queue().size()
         && available(world, home.origin()) && LandAuthority.ownsTitle(world, owner, home.origin()) ? home.origin() : null;
   }

   static Home verifiedHome(ServerWorld world, UUID owner, String template, BlockPos origin) {
      var catalog=BlueprintCatalog.load(); var entry=catalog.get(template);
      if(entry==null || entry.bucket().ordinal()<BlueprintCatalog.Bucket.T0.ordinal()
            || entry.bucket().ordinal()>BlueprintCatalog.Bucket.T3.ordinal()) return null;
      try {
         var cells=BlueprintProjects.compile(catalog,List.of(new BlueprintCatalog.Module(template,0,0,0,0,"original")),origin,
            pos -> available(world,pos) && LandAuthority.ownsTitle(world,owner,pos));
         if(cells.isEmpty() || cells.stream().anyMatch(c -> !BlueprintProjects.stateMatches(c.state(),world.getBlockState(c.pos())))) return null;
         return new Home(owner,origin,template,entry.bucket().ordinal()-BlueprintCatalog.Bucket.T0.ordinal(),cells.size(),cells,TerritoryTransferCleanup.bindingEpoch(world));
      } catch(IllegalArgumentException invalid) { return null; }
   }

   static boolean registerCompletedHome(ServerPlayerEntity owner,String template,BlockPos origin) {
      var world=owner.getServerWorld(); var home=verifiedHome(world,owner.getUuid(),template,origin);
      if(home==null) return false;
      var state=get(world); var prior=state.homes.get(owner.getUuid());
      if(prior!=null && prior.next()<prior.queue().size()) return false;
      if(prior!=null && !prior.origin().equals(origin) && owner.getUuid().equals(prior.permit()))
         OldHomeSales.remember(world,owner.getUuid(),prior.tier(),prior.queue());
      state.homes.put(owner.getUuid(),home); state.markDirty(); OldHomeSales.completed(world,owner.getUuid());
      world.getPersistentStateManager().save(); return true;
   }

   static boolean autonomousWalking(ServerWorld world, UUID owner) {
      return WALKS.getOrDefault(world, Map.of()).containsKey(owner);
   }

   /** Skill entry: reuse the existing paid land acquisition and inventory-backed home builder. */
   static boolean advanceCareerHome(ServerPlayerEntity bot) {
      return settings != null && LightBuyerAccess.liveIndependent(bot)
         && AdvancedPriorities.level(bot) == dev.societybots.core.AdvancedArbitration.Level.FREE_AUTONOMY
         && !BlueprintProjects.explicitBusy(bot.getServer(),bot.getUuid())
         && buildFormalHome(bot.getServerWorld(),bot,true);
   }

   private static boolean buildFormalHome(ServerWorld var0, ServerPlayerEntity var1, boolean var2) {
      if (var2 && !IndependentAutonomy.homeWorkAllowed(var1)) return false;
      if (var2 && !get(var0).homes.containsKey(var1.getUuid()) && !ResidentCamp.readyForPaidHome(var1)) return false;
      if (var2) LOG.info("SB_SETTLE bot={} status=ATTEMPT",var1.getName().getString());
      MinecraftServer var3 = var0.getServer();
      UUID var4 = var1.getUuid();
      UUID var5 = var2 ? null : wagedEmployer(var3, var4);
      if (!var2 && var5 == null) {
         return false;
      } else {
         VillageSettlements var6 = get(var0);
         VillageSettlements.Home var7 = var6.homes.get(var4);
         boolean var8 = var5 != null && var7 != null && var7.next < var7.queue.size() && var5.equals(var7.permit);
         BlockPos var9 = personalResidence(var0, var6, var1, var5);
         if (var9 == null && !var8) {
            if (var2) LOG.info("SB_SETTLE bot={} status=WAITING_LAND_OR_RESERVE",var1.getName().getString());
            return false;
         } else {
            UUID var10 = var9 != null ? var4 : var5;
            if (var9 != null && !var9.isWithinDistance(var1.getBlockPos(), 12.0)) {
               sendToward(var0, var1, var9);
               return true;
            } else {
               int var11 = var2 ? 1 : 2;
               VillageSettlements.HomeStep var12 = resolveHome(var0, var4, var10, var11, var1.getBlockPos(), inventoryStock(var1));
               boolean advanced = var12 != null && applyHomeStep(var0, var1, var10, var11, var12);
               if (var2) LOG.info("SB_SETTLE bot={} status={}",var1.getName().getString(),
                     settledHome(var0,var4) != null ? "SETTLED" : advanced ? "PROGRESS" : "WAITING_SITE_OR_MATERIALS");
               return advanced;
            }
         }
      }
   }

   private static void progressFormalHomes(ServerWorld var0, int var1) {
      VillageSettlements var2 = get(var0);
      MinecraftServer var3 = var0.getServer();

      for (Entry var4 : var2.homes.entrySet()) {
         UUID var6 = (UUID)var4.getKey();
         VillageSettlements.Home var7 = (VillageSettlements.Home)var4.getValue();
         if (var7.next < var7.queue.size() && Math.floorMod(var1 + var6.hashCode(), 10) == 0) {
            ServerPlayerEntity var8 = var3.getPlayerManager().getPlayer(var6);
            if (var8 != null
               && SocietyBotsMod.isRegisteredOrdinary(var8)
               && var8.getServerWorld() == var0
               && !BlueprintProjects.explicitBusy(var3, var6)
               && (LightBuyerAccess.liveIndependent(var8)
                  ? IndependentAutonomy.homeWorkAllowed(var8) && dev.societybots.core.ProfessionChains.mayRun(AdvancedPriorities.level(var8))
                  : !ResidentSurvival.mustSuspend(var8))) {
               boolean var9 = LightBuyerAccess.liveIndependent(var8);
               if (var9 || VillageSettlements.LayerTwo.eligible(var3, var6)) {
                  int var10 = var9 ? 1 : 2;
                  UUID var11 = var9 ? null : wagedEmployer(var3, var6);
                  if ((var9 || var11 != null) && (var6.equals(var7.permit) || var7.permit.equals(var11)) && (var10 != 2 || var7.tier >= 1)) {
                     VillageSettlements.HomeStep var12 = nextHomeStep(var0, var2, var6, var7.permit, var10, var8.getBlockPos(), inventoryStock(var8), var7);
                     if (var12 != null) {
                        applyHomeStep(var0, var8, var7.permit, var10, var12);
                     }
                  }
               }
            }
         }
      }
   }

   private static boolean applyHomeStep(ServerWorld var0, ServerPlayerEntity var1, UUID var2, int var3, VillageSettlements.HomeStep var4) {
      UUID var5 = var1.getUuid();
      if (!homePermission(var0, var5, var2, var3, var4.target)) {
         return false;
      } else if (var4.target.isWithinDistance(var1.getEyePos(), 3.5) && !var1.getBoundingBox().intersects(new Box(var4.target))) {
         Map var6 = WALKS.get(var0);
         if (var6 != null) {
            WorkWalk var7 = (WorkWalk)var6.remove(var5);
            if (var7 != null) {
               var7.stop();
            }
         }

         PlayerInventory var10 = var1.getInventory();

         for (int var8 = 0; var8 < 36; var8++) {
            ItemStack var9 = var10.getStack(var8);
            if (var9.isOf(var4.material) && var9.getCount() >= var4.count && !var9.hasNbt()) {
               if (placePrivateHome(var0, var5, var2, var3, var4.target, var9)) {
                  IndependentAutonomy.building(var1);
                  if (var3 == 1) LOG.info("SB_SETTLE bot={} status={}",var1.getName().getString(),
                        settledHome(var0,var5) != null ? "SETTLED" : "PROGRESS");
                  var10.markDirty();
                  var1.swingHand(Hand.MAIN_HAND, true);
               }

               return true;
            }
         }

         return false;
      } else {
         return moveNearHomeCell(var0, var1, var4.target);
      }
   }

   private static boolean moveNearHomeCell(ServerWorld var0, ServerPlayerEntity var1, BlockPos var2) {
      if (!IndependentAutonomy.buildingPathPermitted(var1)) return false;
      WorkWalk var3 = Optional.ofNullable(WALKS.get(var0)).map(var1x -> var1x.get(var1.getUuid())).orElse(null);
      if (var3 != null) {
         return true;
      } else {
         ArrayList<BlockPos> var4 = new ArrayList<>();

         for (int var5 = -3; var5 <= 3; var5++) {
            for (int var6 = -3; var6 <= 3; var6++) {
               if (var5 != 0 || var6 != 0) {
                  BlockPos var7 = new BlockPos(var2.getX() + var5, var1.getBlockY(), var2.getZ() + var6);
                  if (!var7.equals(var1.getBlockPos())
                     && available(var0, var7)
                     && available(var0, var7.up())
                     && available(var0, var7.down())
                     && LandAuthority.mayTraverse(var1, var7)
                     && var0.getBlockState(var7).isAir()
                     && var0.getBlockState(var7.up()).isAir()
                     && var0.getBlockState(var7.down()).isSolidBlock(var0, var7.down())) {
                     Vec3d var8 = Vec3d.ofBottomCenter(var7).add(0.0, var1.getStandingEyeHeight(), 0.0);
                     if (var2.isWithinDistance(var8, 2.95)) {
                        var4.add(var7);
                     }
                  }
               }
            }
         }

         var4.sort(Comparator.comparingDouble(var1x -> var1x.getSquaredDistance(var1.getBlockPos())));

         for (BlockPos var9 : var4) {
            WorkWalk var11 = WorkWalk.toPoint(var1, var9).orElse(null);
            if (var11 != null) {
               IndependentAutonomy.building(var1);
               WALKS.computeIfAbsent(var0, var0x -> new HashMap<>()).put(var1.getUuid(), var11);
               return true;
            }
         }

         return false;
      }
   }

   private static BlockPos personalResidence(ServerWorld var0, VillageSettlements var1, ServerPlayerEntity var2, UUID var3) {
      MinecraftServer var4 = var0.getServer();
      UUID var5 = var2.getUuid();
      BlockPos var6 = VillageLandPurchases.pendingResidenceCenter(var0, var5);
      if (var6 != null && VillageLandPurchases.residenceApproved(var0, var5, var6)) {
         return mayBuild(var0, var5, var6) ? var6 : null;
      } else {
         BigInteger var7 = readBalance(var0, var5);
         if (var7 == null) {
            return null;
         } else {
            long var8;
            try {
               var8 = var3 == null ? employmentReserve(var4, var5) : lightReserve(var4, var5);
            } catch (IllegalArgumentException | ArithmeticException | IOException var18) {
               return null;
            }

            int var10 = var3 == null ? 1 : 2;
            BlueprintCatalog.Bucket var11 = affordableHome(var7, var10);
            if (var11 == BlueprintCatalog.Bucket.UNCLASSIFIED) {
               return null;
            } else {
               long var12 = BlueprintCatalog.load()
                  .values()
                  .stream()
                  .filter(
                     var1x -> (var1x.bucket() == BlueprintCatalog.Bucket.T1 || var10 == 1 && var1x.bucket() == BlueprintCatalog.Bucket.T0)
                        && var1x.size().getX() <= 14
                        && var1x.size().getZ() <= 14
                        && var1x.size().getY() <= 6
                  )
                  .mapToLong(BlueprintCatalog.Template::blockCount)
                  .min()
                  .orElse(Long.MAX_VALUE);
               if (var12 != Long.MAX_VALUE && canSpend(var7, var12, 0, var8)) {
                  VillageSettlements.ResidenceAffiliation var14 = var3 == null ? null : residenceAffiliation(var0, var1, var3, var2.getBlockPos());
                  if (var3 != null && var14 == null) {
                     return null;
                  } else {
                     int[] var15 = CANDIDATES[Math.floorMod(var0.getTime() / 200L + var5.hashCode(), CANDIDATES.length)];
                     BlockPos var16 = var2.getBlockPos().add(var15[0] * 4, 0, var15[1] * 4);
                     BlockPos var17 = var6 == null ? new BlockPos((var16.getX() >> 4) * 16 + 8, var16.getY(), (var16.getZ() >> 4) * 16 + 8) : var6;
                     if ((var14 == null || inRing(var14, var17))
                        && available(var0, var17)
                        && unclaimed(var0, var5, var17)
                        && safeSite(var0, var5, var17, var1, false, var14 == null ? null : var14.trustedLord)) {
                        return VillageLandPurchases.acquireResidence(var0, var5, var17, BigDecimal.valueOf(var12), BigDecimal.valueOf(var8))
                              && VillageLandPurchases.residenceApproved(var0, var5, var17)
                           ? var17
                           : null;
                     } else {
                        return null;
                     }
                  }
               } else {
                  return null;
               }
            }
         }
      }
   }

   private static VillageSettlements.ResidenceAffiliation residenceAffiliation(ServerWorld var0, VillageSettlements var1, UUID var2, BlockPos var3) {
      MinecraftServer var4 = var0.getServer();
      VillageSettlements.Town var5 = var1.towns.get(var2);
      if (confirmedTown(var0, var5) && horizontal(var5.center, var3) <= 9216L) {
         return new VillageSettlements.ResidenceAffiliation(var5.center, var5.mayor, 24, 72);
      } else {
         VillageSettlements.Town var6 = var1.towns
            .values()
            .stream()
            .filter(var2x -> horizontal(var2x.center, var3) <= 4096L && confirmedTown(var0, var2x))
            .min(Comparator.comparingLong(var1x -> horizontal(var1x.center, var3)))
            .orElse(null);
         if (var6 != null) {
            return new VillageSettlements.ResidenceAffiliation(var6.center, var6.mayor, 24, 72);
         } else {
            ServerPlayerEntity var7 = var4.getPlayerManager().getPlayer(var2);
            if (LiveHiring.human(var7) && var7.getServerWorld() == var0) {
               try {
                  for (String var8 : List.of("聚落", "家园", "领地家园", "定居点")) {
                     WorkSites.Pin var10 = WorkSites.get(var7, WorkSites.Kind.AREA, var8);
                     if (var10 != null
                        && var10.in(var0)
                        && available(var0, var10.position())
                        && horizontal(var10.position(), var3) <= (long)(settings.distance + 80) * (settings.distance + 80)) {
                        return new VillageSettlements.ResidenceAffiliation(var10.position(), null, settings.distance, settings.distance + 48);
                     }
                  }

                  return null;
               } catch (IllegalArgumentException | IOException var11) {
                  return null;
               }
            } else {
               return null;
            }
         }
      }
   }

   private static boolean confirmedTown(ServerWorld var0, VillageSettlements.Town var1) {
      if (var1 != null && var1.phase >= 3 && available(var0, var1.center)) {
         ServerPlayerEntity var2 = var0.getServer().getPlayerManager().getPlayer(var1.mayor);
         return var2 != null
            && var2.getServerWorld() == var0
            && LightBuyerAccess.liveIndependent(var2)
            && VillageLandPurchases.approved(var0, var1.mayor, var1.center);
      } else {
         return false;
      }
   }

   private static boolean inRing(VillageSettlements.ResidenceAffiliation var0, BlockPos var1) {
      long var2 = horizontal(var0.anchor, var1);
      return var2 >= (long)var0.min * var0.min && var2 <= (long)var0.max * var0.max;
   }

   private static long employmentReserve(MinecraftServer var0, UUID var1) throws IOException {
      long var2 = lightReserve(var0, var1);
      PayrollJournal var4 = LiveHiring.read(var0);

      for (Payroll.State var5 : var4.entries()) {
         Employment var7 = var5.agreement();
         if (var1.equals(var7.employer()) && var7.terms() != null) {
            if (var5.price() == null || !var5.price().currency().equals("note")) {
               throw new IOException("Cannot price wage reserve");
            }

            long var8 = settings.reserveMonths * 720000L;
            long var10 = 1L + (var8 - 1L) / var7.terms().interval() + var7.consecutiveMisses();
            var2 = Math.addExact(var2, var7.terms().wages().multiply(BigDecimal.valueOf(var10)).setScale(0, RoundingMode.CEILING).longValueExact());
         }
      }

      return var2;
   }

   static int newWorkerReserveMonths() {
      return settings == null ? 0 : settings.reserveMonths();
   }

   static BigDecimal titleReserve(MinecraftServer var0, UUID var1) {
      if (var0 != null && var1 != null && settings != null && var0.isOnThread()) {
         try {
            return BigDecimal.valueOf(employmentReserve(var0, var1));
         } catch (IllegalArgumentException | ArithmeticException | IOException var2) {
            return null;
         }
      } else {
         return null;
      }
   }

   static BigDecimal titleSavings(MinecraftServer var0, UUID var1) {
      if (var0 != null && var1 != null && var0.isOnThread() && FabricLoader.getInstance().isModLoaded("bankmod")) {
         try {
            Class var2 = Class.forName("dev.jdguo.bank.persistence.BankRuntime");
            if (var2.getField("server").get(null) != var0) {
               return null;
            } else {
               Object var3 = var2.getMethod("books").invoke(null);
               return var3.getClass().getMethod("balanceExact", UUID.class, String.class).invoke(var3, var1, "note") instanceof BigDecimal var5 ? var5 : null;
            }
         } catch (RuntimeException | LinkageError | ReflectiveOperationException var6) {
            return null;
         }
      } else {
         return null;
      }
   }

   // Registration and revalidation share the same checks without expanding general building rights.
   record ResidenceSite(BlockView blocks, Predicate<BlockPos> loaded, BiPredicate<UUID, BlockPos> owned) {
      ResidenceSite(ServerWorld world) {
         this(world, pos -> available(world, pos), (owner, pos) -> !TerritoryTransferCleanup.fenced(world, owner, pos)
            && available(world, pos) && LandAuthority.ownsResidence(world, owner, pos));
      }

      BlockState at(BlockPos pos) {
         return loaded.test(pos) ? blocks.getBlockState(pos) : null;
      }

      BlueprintCatalog.Cell roof(BlockPos bed) {
         for (int height = 1; height <= 6; height++) {
            BlockPos pos = bed.up(height);
            BlockState state = at(pos);
            if (state == null) break;
            // A full opaque block cuts off direct sky. Never certify a container or machine as construction.
            if (state.isOpaqueFullCube(blocks, pos) && !state.hasBlockEntity() && !machine(state) && BlueprintCatalog.safe(state)) {
               return new BlueprintCatalog.Cell(pos, state);
            }
         }
         return null;
      }
   }

   record ResidenceVerification(boolean success, String message) {}

   static ResidenceVerification verifyResidence(ServerPlayerEntity player, BlockPos focus) {
      ServerWorld world = player.getServerWorld();
      if (world != world.getServer().getOverworld()) return new ResidenceVerification(false, "请在主世界核验领主居所。");
      var result = get(world).verifyResidence(new ResidenceSite(world), player.getUuid(), focus, TerritoryTransferCleanup.bindingEpoch(world));
      if (result.success()) world.getPersistentStateManager().save();
      return result;
   }

   ResidenceVerification verifyResidence(ResidenceSite site, UUID owner, BlockPos focus, long epoch) {
      if (!site.loaded.test(focus)) return new ResidenceVerification(false, "核验位置未加载或超出世界范围。");
      if (epoch < 0 || !site.owned.test(owner, focus)) {
         return new ResidenceVerification(false, "核验位置须在你本人拥有且可用的 LandMod 领地内。");
      }
      Home prior = homes.get(owner);
      if (prior != null && prior.next < prior.queue.size()) return new ResidenceVerification(false, "你还有未完工的住宅。");
      if (prior == null && homes.size() >= MAX_HOMES) return new ResidenceVerification(false, "住宅登记数量已达上限。");

      String failure = "附近未找到完整的床，请靠近床或指定床的坐标。";
      for (BlockPos pos : BlockPos.iterateOutwards(focus, 6, 3, 6)) {
         BlockState bed = site.at(pos);
         if (bed == null || !(bed.getBlock() instanceof BedBlock) || !BlueprintCatalog.safe(bed)) continue;
         var facing = bed.get(BedBlock.FACING);
         BlockPos foot = bed.get(BedBlock.PART) == BedPart.FOOT ? pos.toImmutable() : pos.offset(facing.getOpposite());
         BlockPos head = foot.offset(facing);
         BlockState a = site.at(foot), b = site.at(head);
         if (a == null || b == null || !a.isOf(bed.getBlock()) || !b.isOf(bed.getBlock())
               || a.get(BedBlock.PART) != BedPart.FOOT || b.get(BedBlock.PART) != BedPart.HEAD
               || a.get(BedBlock.FACING) != facing || b.get(BedBlock.FACING) != facing) continue;
         if (!site.owned.test(owner, foot) || !site.owned.test(owner, head)) {
            failure = "整张床须位于你本人拥有且可用的 LandMod 领地内。";
            continue;
         }
         var aboveFoot = site.roof(foot);
         var aboveHead = site.roof(head);
         if (aboveFoot == null || aboveHead == null) {
            failure = "床头和床尾上方 6 格内都须有完整、不透光的实体屋顶。";
            continue;
         }
         if (!site.owned.test(owner, aboveFoot.pos()) || !site.owned.test(owner, aboveHead.pos())) {
            failure = "屋顶须位于你本人拥有且可用的 LandMod 领地内。";
            continue;
         }
         var cells = List.of(new BlueprintCatalog.Cell(foot, a), new BlueprintCatalog.Cell(head, b), aboveFoot, aboveHead);
         long needed = cells.stream().filter(c -> artificial(c.state()) && !construction.containsKey(c.pos())).count();
         if (construction.size() + needed > MAX_WITNESSES) return new ResidenceVerification(false, "建造记录已满，无法登记居所。");
         for (var cell : cells) rememberConstruction(owner, cell.pos(), cell.state());
         homes.put(owner, new Home(owner, foot, "verified_shelter", 1, cells.size(), cells, epoch));
         markDirty();
         return new ResidenceVerification(true, "已核验并登记 T1 居所（" + foot.toShortString() + "）。稳定居住时长仍需累计。");
      }
      return new ResidenceVerification(false, failure);
   }

   static boolean lordResidence(MinecraftServer server, UUID owner) {
      if (server == null || owner == null || !server.isOnThread() || server.getOverworld() == null) return false;
      ServerWorld world = server.getOverworld();
      return get(world).lordResidence(new ResidenceSite(world), owner);
   }

   boolean lordResidence(ResidenceSite site, UUID owner) {
      Home home = homes.get(owner);
      if (home == null || !owner.equals(home.permit) || home.queue.isEmpty() || home.next != home.queue.size()
            || home.tier < 1 || home.tier > 2 || !site.owned.test(owner, home.origin)) return false;
      for (var cell : home.queue) {
         if (!site.owned.test(owner, cell.pos())) return false;
         BlockState actual = site.at(cell.pos());
         if (actual == null || !residenceMatches(actual, cell.state())) return false;
         if (artificial(actual)) {
            Witness witness = construction.get(cell.pos());
            if (witness == null || !owner.equals(witness.owner) || !residenceMatches(actual, witness.state)) return false;
         }
      }
      return true;
   }

   private static boolean residenceMatches(BlockState actual, BlockState saved) {
      // Sleeping changes OCCUPIED, not the identity, location or orientation of the bed.
      return actual.equals(saved) || actual.getBlock() instanceof BedBlock && witnessState(actual).equals(witnessState(saved));
   }

   private static long lightReserve(MinecraftServer var0, UUID var1) throws IOException {
      return LightUnitEconomy.diplomaticParents(var0).values().stream().filter(var1::equals).count() * settings.reserveMonths;
   }

   private static void sendToward(ServerWorld var0, ServerPlayerEntity var1, BlockPos var2) {
      BlockPos var3 = var1.getBlockPos();
      if (Math.abs(var3.getY() - var2.getY()) <= 1 && lineLoaded(var0, var3, var2)) {
         int var4 = var2.getX() - var3.getX();
         int var5 = var2.getZ() - var3.getZ();
         int var6 = Math.max(Math.abs(var4), Math.abs(var5));
         if (var6 != 0) {
            int var7 = Math.min(var6, 10);
            BlockPos var8 = var3.add(var4 * var7 / var6, 0, var5 * var7 / var6);
            send(var0, var1, var8);
         }
      }
   }

   private static void sendFormal(ServerWorld var0, ServerPlayerEntity var1, VillageSettlements var2) {
      if (!BotLifecycle.entries(var0.getServer())
         .stream()
         .filter(var1x -> var1x.id().equals(var1.getUuid()))
         .anyMatch(
            var2x -> var2x.home().dimension().equals(var0.getRegistryKey().getValue().toString())
               && new BlockPos(var2x.home().x(), var2x.home().y(), var2x.home().z()).isWithinDistance(var1.getBlockPos(), 16.0)
         )) {
         VillageSettlements.Town var3 = nearest(var0, var1.getBlockPos());
         if (var3 != null) {
            BlockPos var4 = var3.center.south();
            if (LandAuthority.mayWork(var1, var4) && lineLoaded(var0, var1.getBlockPos(), var4)) {
               send(var0, var1, var4);
            }
         }
      }
   }

   private static void send(ServerWorld var0, ServerPlayerEntity var1, BlockPos var2) {
      if (available(var0, var2) && !var1.getBlockPos().isWithinDistance(var2, 2.0) && IndependentAutonomy.buildingPathPermitted(var1)) {
         WALKS.computeIfAbsent(var0, var0x -> new HashMap<>()).computeIfAbsent(var1.getUuid(), ignored -> {
            WorkWalk next = WorkWalk.toPoint(var1, var2).orElse(null);
            if (next != null) IndependentAutonomy.building(var1);
            return next;
         });
      }
   }

   private static void walk(ServerWorld var0) {
      Map<UUID, WorkWalk> var1 = WALKS.get(var0);
      if (var1 != null && !var1.isEmpty()) {
         MinecraftServer var2 = var0.getServer();
         var1.entrySet()
            .removeIf(
               var2x -> {
                  ServerPlayerEntity var3 = var2.getPlayerManager().getPlayer((UUID)var2x.getKey());
                  WorkWalk var4 = (WorkWalk)var2x.getValue();
                  if (var3 != null
                     && var3.getServerWorld() == var0
                     && !BlueprintProjects.explicitBusy(var2, (UUID)var2x.getKey())
                     && !ProfessionActions.busy(var2, (UUID)var2x.getKey())
                     && !ResidentSurvival.busy(var2, (UUID)var2x.getKey())
                     && AdvancedPriorities.level(var3) == dev.societybots.core.AdvancedArbitration.Level.FREE_AUTONOMY) {
                     WorkWalk.Result result = var4.tick();
                     if (result == WorkWalk.Result.MOVING) return false;
                     if (result == WorkWalk.Result.BLOCKED) IndependentAutonomy.buildingPathFailed(var3);
                  }
                  var4.stop();
                  return true;
               }
            );
      }
   }

   private static BigInteger readBalance(ServerWorld var0, UUID var1) {
      if (!FabricLoader.getInstance().isModLoaded("bankmod")) {
         return null;
      } else {
         try {
            Class var2 = Class.forName("dev.jdguo.bank.persistence.BankRuntime");
            if (var2.getField("server").get(null) != var0.getServer()) {
               return null;
            } else {
               Object var3 = var2.getMethod("books").invoke(null);
               return var3.getClass().getMethod("balance", UUID.class, String.class).invoke(var3, var1, "note") instanceof BigInteger var5 ? var5 : null;
            }
         } catch (RuntimeException | LinkageError | ReflectiveOperationException var6) {
            return null;
         }
      }
   }

   static void invalidateTerritory(ServerWorld world, UUID formerOwner, net.minecraft.util.math.ChunkPos parcel, Set<UUID> removedProjects) {
      VillageSettlements state = get(world);
      Set<UUID> revokedResidents = new HashSet<>();
      boolean changed = state.homes.entrySet().removeIf(entry -> {
         Home home = entry.getValue();
         boolean revoked = (formerOwner.equals(home.permit()) || formerOwner.equals(entry.getKey())
                  || formerOwner.equals(state.settledResidents.get(entry.getKey())))
               && (TerritorialWorkInvalidation.contains(parcel, home.origin())
                  || home.queue().stream().anyMatch(cell -> TerritorialWorkInvalidation.contains(parcel, cell.pos())));
         if (revoked) revokedResidents.add(entry.getKey());
         return revoked;
      });
      for (var entry : state.towns.entrySet()) {
         Town town = entry.getValue();
         boolean revokedJob = removedProjects.contains(town.job());
         boolean revokedHome = formerOwner.equals(entry.getKey()) && TerritorialWorkInvalidation.contains(parcel, town.firstHome());
         if (revokedJob || revokedHome) {
            entry.setValue(new Town(town.mayor(), town.center(), town.phase(),
                  revokedJob ? null : town.job(), revokedHome ? null : town.firstHome()));
            changed = true;
         }
      }
      UUID fortJob=state.fortificationJobs.get(formerOwner);if(removedProjects.contains(fortJob))state.fortificationJobs.remove(formerOwner);
      state.fortified.remove(formerOwner);
      UUID repairJob = state.repairJobs.get(formerOwner);
      if (removedProjects.contains(repairJob) || state.repairTargets.getOrDefault(formerOwner, Set.of()).stream()
            .anyMatch(pos -> TerritorialWorkInvalidation.contains(parcel, pos))) {
         state.repairJobs.remove(formerOwner);
         state.repairTargets.remove(formerOwner);
         changed = true;
      }
      changed |= state.warDamage.entrySet().removeIf(entry -> formerOwner.equals(entry.getValue().owner())
            && TerritorialWorkInvalidation.contains(parcel, entry.getKey()));
      // Stop only routes whose former authority was revoked, not the winner's valid approach.
      var walks = WALKS.get(world);
      if (walks != null) walks.entrySet().removeIf(entry -> {
         if (!revokedResidents.contains(entry.getKey()) && !(formerOwner.equals(entry.getKey())
               && TerritorialWorkInvalidation.contains(parcel, entry.getValue().destination()))) return false;
         entry.getValue().stop();
         return true;
      });
      if (changed) state.markDirty();
   }

   private void pruneProjects(ServerWorld var1) {
      HashSet var2 = new HashSet();

      for (VillageSettlements.Town var3 : this.towns.values()) {
         if (var3.job != null) {
            var2.add(var3.job);
         }
      }

      var2.addAll(this.repairJobs.values());
      var2.addAll(this.fortificationJobs.values());
      BlueprintProjects.retireFinishedVillages(var1, var2);
   }

   private void record(VillageSettlements.Town var1) {
      this.towns.put(var1.mayor, var1);
      this.markDirty();
   }

   @Override
   public NbtCompound writeNbt(NbtCompound nbt) {
      NbtList var2 = new NbtList();

      for (VillageSettlements.Town var3 : this.towns.values()) {
         NbtCompound var5 = new NbtCompound();
         var5.putUuid("mayor", var3.mayor);
         var5.putLong("center", var3.center.asLong());
         var5.putInt("phase", var3.phase);
         if (var3.job != null) {
            var5.putUuid("job", var3.job);
         }

         if (var3.firstHome != null) {
            var5.putLong("firstHome", var3.firstHome.asLong());
         }

         var2.add(var5);
      }

      nbt.put("towns", var2);
      NbtList forts=new NbtList();this.towns.keySet().forEach(id->{if(fortified.contains(id)||fortificationJobs.containsKey(id)){var row=new NbtCompound();row.putUuid("lord",id);row.putBoolean("built",fortified.contains(id));if(fortificationJobs.containsKey(id))row.putUuid("job",fortificationJobs.get(id));forts.add(row);}});nbt.put("fortifications",forts);
      NbtList var9 = new NbtList();
      this.settledResidents.forEach((var1, var2x) -> {
         NbtCompound var3x = new NbtCompound();
         var3x.putUuid("unit", var1);
         var3x.putUuid("mayor", var2x);
         var9.add(var3x);
      });
      nbt.put("settled", var9);
      NbtList var10 = new NbtList();
      this.homes.forEach((var1, var2x) -> {
         NbtCompound var3x = new NbtCompound();
         var3x.putUuid("resident", var1);
         var3x.putUuid("permit", var2x.permit);
         var3x.putLong("origin", var2x.origin.asLong());
         var3x.putString("template", var2x.template);
         var3x.putInt("tier", var2x.tier);
         var3x.putInt("next", var2x.next);
         var3x.putLong("territoryEpoch", var2x.territoryEpoch);
         NbtList var4 = new NbtList();

         for (BlueprintCatalog.Cell var5x : var2x.queue) {
            NbtCompound var7x = new NbtCompound();
            var7x.putLong("pos", var5x.pos().asLong());
            var7x.put("state", NbtHelper.fromBlockState(var5x.state()));
            var4.add(var7x);
         }

         var3x.put("cells", var4);
         var10.add(var3x);
      });
      nbt.put("homes", var10);
      NbtList var11 = new NbtList();
      this.construction.forEach((var1, var2x) -> {
         NbtCompound var3x = new NbtCompound();
         var3x.putLong("pos", var1.asLong());
         var3x.putUuid("owner", var2x.owner);
         var3x.put("state", NbtHelper.fromBlockState(var2x.state));
         var11.add(var3x);
      });
      nbt.put("witnesses", var11);
      NbtList var6 = new NbtList();
      this.warCores.forEach((var1, var2x) -> {
         NbtCompound var3x = new NbtCompound();
         var3x.putUuid("owner", var1);
         var3x.putLong("pos", var2x.asLong());
         var6.add(var3x);
      });
      nbt.put("warCores", var6);
      NbtList var7 = new NbtList();
      this.warDamage.forEach((var1, var2x) -> {
         NbtCompound var3x = new NbtCompound();
         var3x.putUuid("owner", var2x.owner);
         var3x.putLong("pos", var1.asLong());
         var3x.put("old", NbtHelper.fromBlockState(var2x.state));
         var3x.putLong("time", var2x.tick);
         var7.add(var3x);
      });
      nbt.put("warDamage", var7);
      NbtList var8 = new NbtList();
      this.repairJobs.forEach((var2x, var3x) -> {
         NbtCompound var4 = new NbtCompound();
         var4.putUuid("owner", var2x);
         var4.putUuid("job", var3x);
         var4.putLongArray("targets", this.repairTargets.getOrDefault(var2x, Set.of()).stream().mapToLong(BlockPos::asLong).toArray());
         var8.add(var4);
      });
      nbt.put("repairJobs", var8);
      return nbt;
   }

   static VillageSettlements read(NbtCompound var0) {
      VillageSettlements var1 = new VillageSettlements();
      NbtList var2 = var0.getList("towns", 10);

      for (int var3 = 0; var3 < Math.min(16, var2.size()); var3++) {
         NbtCompound var4 = var2.getCompound(var3);
         int var5 = var4.getInt("phase");
         if (var4.containsUuid("mayor") && var4.contains("center", 4) && var5 >= 0 && var5 <= 7) {
            VillageSettlements.Town var6 = new VillageSettlements.Town(
               var4.getUuid("mayor"),
               BlockPos.fromLong(var4.getLong("center")),
               var5,
               var4.containsUuid("job") ? var4.getUuid("job") : null,
               var4.contains("firstHome", 4) ? BlockPos.fromLong(var4.getLong("firstHome")) : null
            );
            var1.towns.putIfAbsent(var6.mayor, var6);
         }
      }

      NbtList var20 = var0.getList("settled", 10);

      for (int var21 = 0; var21 < Math.min(4096, var20.size()); var21++) {
         NbtCompound var23 = var20.getCompound(var21);
         if (var23.containsUuid("unit") && var23.containsUuid("mayor") && var1.towns.containsKey(var23.getUuid("mayor"))) {
            var1.settledResidents.put(var23.getUuid("unit"), var23.getUuid("mayor"));
         }
      }

      NbtList var22 = var0.getList("homes", 10);

      for (int var24 = 0; var24 < Math.min(MAX_HOMES, var22.size()); var24++) {
         try {
            NbtCompound var26 = var22.getCompound(var24);
            NbtList var7 = var26.getList("cells", 10);
            int var8 = var26.getInt("next");
            int var9 = var26.getInt("tier");
            if (!var7.isEmpty() && var8 >= 0 && var8 <= var7.size() && var9 >= 0 && var9 <= 3) {
               ArrayList var10 = new ArrayList(var7.size());

               for (int var11 = 0; var11 < var7.size(); var11++) {
                  NbtCompound var12 = var7.getCompound(var11);
                  BlockState var13 = NbtHelper.toBlockState(Registries.BLOCK.getReadOnlyWrapper(), var12.getCompound("state"));
                  if (!BlueprintCatalog.safe(var13)) {
                     throw new IllegalArgumentException("invalid house cell");
                  }

                  var10.add(new BlueprintCatalog.Cell(BlockPos.fromLong(var12.getLong("pos")), var13));
               }

               var1.homes
                  .putIfAbsent(
                     var26.getUuid("resident"),
                     new VillageSettlements.Home(
                        var26.getUuid("permit"), BlockPos.fromLong(var26.getLong("origin")), var26.getString("template"), var9, var8, List.copyOf(var10), var26.getLong("territoryEpoch")
                     )
                  );
            }
         } catch (IllegalArgumentException var19) {
            LOG.warn("Skipped invalid autonomous home job", (Throwable)var19);
         }
      }

      NbtList var25 = var0.getList("witnesses", 10);

      for (int var27 = 0; var27 < Math.min(MAX_WITNESSES, var25.size()); var27++) {
         NbtCompound var29 = var25.getCompound(var27);
         if (var29.containsUuid("owner") && var29.contains("pos", 4)) {
            BlockState var32 = NbtHelper.toBlockState(Registries.BLOCK.getReadOnlyWrapper(), var29.getCompound("state"));
            if ((artificial(var32) || var32.isOf(Blocks.WATER)) && !machine(var32)) {
               var1.construction.put(BlockPos.fromLong(var29.getLong("pos")), new VillageSettlements.Witness(var29.getUuid("owner"), var32));
            }
         }
      }

      NbtList var28 = var0.getList("warCores", 10);

      for (int var30 = 0; var30 < Math.min(16, var28.size()); var30++) {
         NbtCompound var33 = var28.getCompound(var30);
         if (var33.containsUuid("owner") && var33.contains("pos", 4) && var1.towns.containsKey(var33.getUuid("owner"))) {
            var1.warCores.putIfAbsent(var33.getUuid("owner"), BlockPos.fromLong(var33.getLong("pos")));
         }
      }

      NbtList var31 = var0.getList("warDamage", 10);

      for (int var34 = 0; var34 < Math.min(8192, var31.size()); var34++) {
         try {
            NbtCompound var36 = var31.getCompound(var34);
            if (var36.containsUuid("owner") && var36.contains("pos", 4) && var1.towns.containsKey(var36.getUuid("owner"))) {
               BlockPos var38 = BlockPos.fromLong(var36.getLong("pos"));
               BlockState var40 = NbtHelper.toBlockState(Registries.BLOCK.getReadOnlyWrapper(), var36.getCompound("old"));
               if (warBreakable(new BlueprintCatalog.Cell(var38, var40))) {
                  var1.warDamage.putIfAbsent(var38, new VillageSettlements.WarDamage(var36.getUuid("owner"), var40, var36.getLong("time")));
               }
            }
         } catch (RuntimeException var18) {
            LOG.warn("Skipped invalid authorized war damage", (Throwable)var18);
         }
      }

      NbtList var35 = var0.getList("repairJobs", 10);

      for (int var37 = 0; var37 < Math.min(16, var35.size()); var37++) {
         NbtCompound var39 = var35.getCompound(var37);
         if (var39.containsUuid("owner") && var39.containsUuid("job") && var1.towns.containsKey(var39.getUuid("owner"))) {
            UUID var41 = var39.getUuid("owner");
            var1.repairJobs.putIfAbsent(var41, var39.getUuid("job"));
            HashSet var42 = new HashSet();

            long[] var17;
            for (long var43 : var17 = Arrays.stream(var39.getLongArray("targets")).limit(128L).toArray()) {
               var42.add(BlockPos.fromLong(var43));
            }

            var1.repairTargets.putIfAbsent(var41, Set.copyOf(var42));
         }
      }

      var forts=var0.getList("fortifications",10);for(int i=0;i<forts.size();i++)try{var row=forts.getCompound(i);var lord=row.getUuid("lord");if(var1.towns.containsKey(lord)){if(row.getBoolean("built"))var1.fortified.add(lord);if(row.containsUuid("job"))var1.fortificationJobs.put(lord,row.getUuid("job"));}}catch(RuntimeException invalid){LOG.warn("Invalid saved fortification",invalid);}
      return var1;
   }

   record Home(UUID permit, BlockPos origin, String template, int tier, int next, List<BlueprintCatalog.Cell> queue, long territoryEpoch) {
   }

   public record HomeStep(BlockPos target, Item material, int count) {
   }

   private static final class LayerTwo {
      static boolean eligible(MinecraftServer var0, UUID var1) {
         return LightBuyerAccess.mayMaintainTeam(var0, var1) && !LightBuyerAccess.independent(var0, var1);
      }
   }

   private record ResidenceAffiliation(BlockPos anchor, UUID trustedLord, int min, int max) {
   }

   private record Settings(int distance, int labor, int reserveMonths) {
      static VillageSettlements.Settings load() {
         Path var0 = FabricLoader.getInstance().getConfigDir().resolve("societybots-villages.properties");
         Properties var1 = new Properties();

         try {
            if (Files.notExists(var0)) {
               Files.writeString(var0, "safeDistance=96\nlaborBudget=20\npayrollReserveMonths=3\n", StandardOpenOption.CREATE_NEW);
            }

            try (BufferedReader var4 = Files.newBufferedReader(var0)) {
               var1.load(var4);
            }

            return new VillageSettlements.Settings(
               number(var1, "safeDistance", 96, 96, 512), number(var1, "laborBudget", 20, 0, 10000), number(var1, "payrollReserveMonths", 3, 1, 24)
            );
         } catch (IllegalArgumentException | IOException var13) {
            VillageSettlements.LOG.warn("Invalid village settings; autonomous building disabled", (Throwable)var13);
            return null;
         }
      }

      static int number(Properties var0, String var1, int var2, int var3, int var4) {
         return Math.min(var4, Math.max(var3, Integer.parseInt(var0.getProperty(var1, Integer.toString(var2)))));
      }
   }

   private record Town(UUID mayor, BlockPos center, int phase, UUID job, BlockPos firstHome) {
   }

   private record WarDamage(UUID owner, BlockState state, long tick) {
   }

   private record Witness(UUID owner, BlockState state) {
   }
}
