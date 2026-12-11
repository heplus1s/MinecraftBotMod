package dev.societybots.fabric;

import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.societybots.core.ConquestJournal;
import dev.societybots.core.DiplomacyLedger;
import dev.societybots.core.ResidentAuthority;
import dev.societybots.core.TerritoryTransferJournal.Change;
import dev.societybots.core.TerritoryTransferJournal.Parcel;
import dev.societybots.core.WarLedger;
import dev.societybots.militia.LightUnitEconomy;
import dev.societybots.militia.LightUnitEntity;
import java.io.BufferedReader;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.BiPredicate;
import java.util.Map.Entry;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.BlockState;
import net.minecraft.command.argument.BlockPosArgumentType;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.boss.ServerBossBar;
import net.minecraft.entity.boss.BossBar.Color;
import net.minecraft.entity.boss.BossBar.Style;
import net.minecraft.item.AxeItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.PickaxeItem;
import net.minecraft.registry.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.network.ServerPlayerInteractionManager;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraft.world.Heightmap.Type;
import net.minecraft.world.chunk.WorldChunk;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class LiveWars {
   private static final Logger LOG = LoggerFactory.getLogger("SocietyBotsWars");
   private static final int HOLD = 600;
   private static final int RADIUS = 32;
   private static final int STEP = 5;
   private static final int COOLDOWN = 6000;
   private static final Map<MinecraftServer, LiveWars.StateBook> STATES = new WeakHashMap<>();
   private static final Map<MinecraftServer, Map<UUID, Object>> REPORT_CONNECTIONS = new WeakHashMap<>();
   private static final ThreadLocal<LiveWars.TreatyCapture> TREATY_CAPTURE = new ThreadLocal<>();
   private static final ThreadLocal<LiveWars.DirectedBreak> DIRECTED_BREAK = new ThreadLocal<>();
   private static final Map<MinecraftServer, Map<UUID, LiveWars.Demolition>> DEMOLITIONS = new WeakHashMap<>();

   public static boolean directedBreakAuthorized(ServerPlayerInteractionManager var0, BlockPos var1) {
      LiveWars.DirectedBreak var2 = DIRECTED_BREAK.get();
      return var2 != null && var2.manager == var0 && var2.pos.equals(var1);
   }

   private LiveWars() {
   }

   static void install() {
      WarLandBridge.install();
      WarSkirmishes.install();
      ServerLifecycleEvents.SERVER_STOPPING.register(var0 -> {
         DEMOLITIONS.remove(var0);
         REPORT_CONNECTIONS.remove(var0);
         LiveWars.StateBook var1 = STATES.remove(var0);
         if (var1 != null) {
            var1.progress.values().forEach(var0x -> var0x.bar.clearPlayers());
         }
      });
      ServerTickEvents.END_SERVER_TICK.register(LiveWars::tick);
      PlayerBlockBreakEvents.AFTER.register((var0, var1, var2, var3, var4) -> {
         if (var0 instanceof ServerWorld var5 && var1 instanceof ServerPlayerEntity var6) {
            onBreak(var5, var6, var2, var3);
         }
      });
      ServerLivingEntityEvents.AFTER_DEATH
         .register(
            (var0, var1) -> {
               Entity var3;
               if ((var3 = var1.getAttacker()) instanceof ServerPlayerEntity) {
                  ServerPlayerEntity var2 = (ServerPlayerEntity)var3;
                  World var6;
                  if (var0 instanceof ServerPlayerEntity var4
                     && actual(var2)
                     && var2 != var4
                     && var2.getWorld() == var4.getWorld()
                     && (var6 = var2.getWorld()) instanceof ServerWorld) {
                     ServerWorld var5 = (ServerWorld)var6;
                     scoreCasualty(var5, var2.getUuid(), var4.getUuid(), var4.getUuid(), false);
                  }
               }
            }
         );
   }

   private static LiveWars.StateBook book(MinecraftServer var0) throws IOException {
      if (var0 != null && var0.isOnThread()) {
         LiveWars.StateBook var1 = STATES.get(var0);
         if (var1 == null) {
            Path var2 = var0.getSavePath(WorldSavePath.ROOT);
            var1 = new LiveWars.StateBook(WarLedger.read(var2.resolve("societybots-wars.tsv")), ConquestJournal.read(var2.resolve("societybots-conquest.tsv")));
            STATES.put(var0, var1);
         }

         return var1;
      } else {
         throw new IOException("off thread");
      }
   }

   private static long now(MinecraftServer var0) {
      return Math.max(0L, var0.getOverworld().getTime());
   }

   private static String dimension(ServerWorld var0) {
      return var0.getRegistryKey().getValue().toString();
   }

   private static ConquestJournal.Key key(ServerWorld var0, BlockPos var1) {
      return new ConquestJournal.Key(dimension(var0), var1.getX() >> 4, var1.getZ() >> 4);
   }

   private static UUID op(String var0) {
      return UUID.nameUUIDFromBytes(var0.getBytes(StandardCharsets.UTF_8));
   }

   private static void sync(LiveWars.StateBook var0, DiplomacyLedger.Declaration var1) throws IOException {
      var0.wars.ensure(var1.id(), var1.pair().a(), var1.pair().b(), var1.declaredAt());
   }

   private static LiveWars.War war(MinecraftServer var0, UUID var1, UUID var2) throws IOException {
      DiplomacyLedger.Declaration var3 = LiveDiplomacy.warDeclaration(var0, var1, var2).orElse(null);
      if (var3 == null) {
         return null;
      } else {
         LiveWars.StateBook var4 = book(var0);
         sync(var4, var3);
         WarLedger.Campaign var5 = var4.wars.get(var3.id()).orElse(null);
         UUID var6 = LiveDiplomacy.topSovereign(var0, var1);
         return var5 != null && var5.state() == WarLedger.State.ACTIVE && var6 != null && var5.includes(var6) ? new LiveWars.War(var3, var5, var6) : null;
      }
   }

   public static boolean hostile(MinecraftServer var0, UUID var1, UUID var2) {
      try {
         return war(var0, var1, var2) != null;
      } catch (RuntimeException | IOException var3) {
         return false;
      }
   }

   static String peacefulTransferState(MinecraftServer server,String dimension,int chunkX,int chunkZ,java.util.List<UUID> parties) {
      if(server==null||!server.isOnThread()||parties.isEmpty()) return "UNKNOWN";
      try {
         var state=book(server);
         if(state.wars.occupation(dimension,chunkX,chunkZ).isPresent()) return "CONTESTED";
         for(UUID party:parties) {
            // Read declarations even for a free subject so I/O failures cannot imply peace.
            var declarations=LiveDiplomacy.warDeclarations(server);
            UUID sovereign=LiveDiplomacy.topSovereign(server,party);
            for(var declaration:declarations) if(sovereign!=null && (declaration.pair().a().equals(sovereign)||declaration.pair().b().equals(sovereign))) {
               sync(state,declaration); var campaign=state.wars.get(declaration.id()).orElse(null);
               if(campaign==null) return "UNKNOWN";
               if(campaign.state()!=WarLedger.State.ENDED) return "WARTIME";
            }
         }
         return "PEACEFUL";
      } catch(RuntimeException|IOException unavailable) { return "UNKNOWN"; }
   }

   static boolean atWar(MinecraftServer var0, UUID var1) {
      try {
         UUID var2 = LiveDiplomacy.topSovereign(var0, var1);
         if (var2 == null) {
            return false;
         } else {
            LiveWars.StateBook var3 = book(var0);

            for (DiplomacyLedger.Declaration var4 : LiveDiplomacy.warDeclarations(var0)) {
               if (var4.pair().a().equals(var2) || var4.pair().b().equals(var2)) {
                  sync(var3, var4);
                  WarLedger.Campaign var6 = var3.wars.get(var4.id()).orElse(null);
                  if (var6 != null && var6.state() != WarLedger.State.ENDED) {
                     return true;
                  }
               }
            }

            return false;
         }
      } catch (RuntimeException | IOException var7) {
         return true;
      }
   }

   public static boolean safeWarGround(ServerWorld var0, UUID var1, BlockPos var2) {
      if (WorkWalk.loaded(var0, var2) && WarLandBridge.accessible()) {
         MinecraftServer var3 = var0.getServer();

         try {
            for (BlockPos var4 : BlockPos.iterate(var2.add(-1, 0, -1), var2.add(1, 0, 1))) {
               if (!WorkWalk.loaded(var0, var4)) {
                  return false;
               }

               if (!LandAuthority.mayEnterCombat(var0, var1, var4)) {
                  UUID var6 = WarLandBridge.owner(var0, var4);
                  if (var6 == null || !LiveDiplomacy.strictlyBotLord(var3, var6) || !hostile(var3, var1, var6)) {
                     return false;
                  }
               }
            }

            return VillageSettlements.machineryClear(var0, var2);
         } catch (RuntimeException | IOException var7) {
            return false;
         }
      } else {
         return false;
      }
   }

   static boolean mayBreak(ServerPlayerEntity var0, ServerWorld var1, BlockPos var2, UUID var3, BlockState var4) {
      try {
         MinecraftServer var5 = var1.getServer();
         if (actual(var0)
            && var0.getServerWorld() == var1
            && !(var0.getPos().squaredDistanceTo(Vec3d.ofCenter(var2)) > 36.0)
            && var3.equals(WarLandBridge.owner(var1, var2))
            && LiveDiplomacy.strictlyBotLord(var5, var3)
            && var1.getBlockEntity(var2) == null
            && VillageSettlements.warStructure(var1, var3, var2, var4)) {
            LiveWars.War var6 = war(var5, var0.getUuid(), var3);
            if (var6 == null) {
               return false;
            } else {
               if (ResidentActors.fake(var0)) {
                  ItemStack var7 = var0.getMainHandStack();
                  if (!WarSkirmishes.engaged(var5, var0.getUuid())
                     || !(var7.getItem() instanceof AxeItem) && !(var7.getItem() instanceof PickaxeItem)
                     || !safeWarGround(var1, var0.getUuid(), var2)) {
                     return false;
                  }
               }

               LiveWars.StateBook var9 = book(var5);
               var9.armed
                  .put(
                     new LiveWars.BreakKey(var0.getUuid(), key(var1, var2), var2.toImmutable()),
                     new LiveWars.BreakPermit(var3, var4, var6.declaration.id(), var6.side, now(var5), VillageSettlements.warCore(var1, var3, var2))
                  );
               return true;
            }
         } else {
            return false;
         }
      } catch (RuntimeException | IOException var8) {
         return false;
      }
   }

   private static void onBreak(ServerWorld var0, ServerPlayerEntity var1, BlockPos var2, BlockState var3) {
      try {
         MinecraftServer var4 = var0.getServer();
         LiveWars.StateBook var5 = book(var4);
         long var6 = now(var4);
         LiveWars.BreakPermit var8 = var5.armed.remove(new LiveWars.BreakKey(var1.getUuid(), key(var0, var2), var2));
         if (var8 == null || var8.tick != var6 || !var8.state.equals(var3) || !var8.owner.equals(WarLandBridge.owner(var0, var2))) {
            return;
         }

         LiveWars.War var9 = war(var4, var1.getUuid(), var8.owner);
         if (var9 == null || !var9.declaration.id().equals(var8.war) || !VillageSettlements.recordWarDamage(var0, var8.owner, var2, var3)) {
            return;
         }

         WarLedger.Incident var10 = var8.core ? WarLedger.Incident.CORE : WarLedger.Incident.BREACH;
         var5.wars.incident(var8.war, op("siege:" + dimension(var0) + ":" + var2.asLong()), var8.side, var10, var10.maxPoints, var6, false);
         resolve(var4, var5, var9.declaration);
      } catch (RuntimeException | IOException var11) {
         LOG.warn("Unable to persist war damage", (Throwable)var11);
      }
   }

   public static void scoreCasualty(ServerWorld var0, UUID var1, UUID var2, UUID var3, boolean var4) {
      if (var1 != null && var2 != null && var3 != null) {
         try {
            MinecraftServer var5 = var0.getServer();
            LiveWars.StateBook var6 = book(var5);
            LiveWars.War var7 = war(var5, var1, var2);
            if (var7 == null) {
               return;
            }

            WarLedger.Incident var8 = var4 ? WarLedger.Incident.CAPTURE : WarLedger.Incident.DEATH;
            var6.wars.incident(var7.declaration.id(), op("casualty:" + var2), var7.side, var8, var8.maxPoints, now(var5), false);
            resolve(var5, var6, var7.declaration);
         } catch (RuntimeException | IOException var9) {
            LOG.warn("Unable to persist war casualty", (Throwable)var9);
         }
      }
   }

   /**
    * Formal roster path retained for registered combatants. A generic UUID
    * cannot authorize points for a light unit, even if an order listed it.
    */
   public static void scoreCohortCasualty(ServerWorld world, UUID attacker, UUID defender, UUID casualty, boolean capture) {
      if (!capture && world != null && attacker != null && defender != null && casualty != null
            && LightBuyerAccess.isFormalIdentity(world.getServer(), casualty)) {
         scoreCohortIncident(world, attacker, defender, casualty, false);
      }
   }

   /** Requires evidence from the live onDeath/capture path and a real combat source. */
   public static void scoreArmedLightCasualty(ServerWorld world, Entity attacker, LightUnitEconomy.ArmedCasualty proof, boolean capture) {
      if (world == null || proof == null || attacker == null || attacker.getWorld() != world
            || proof.unit().equals(attacker.getUuid())) {
         return;
      }
      MinecraftServer server = world.getServer();
      if (server == null || !server.isOnThread()) {
         return;
      }
      UUID actor;
      if (attacker instanceof ServerPlayerEntity player && actual(player)) {
         actor = player.getUuid();
      } else if (!capture && attacker instanceof LightUnitEntity soldier && soldier.isAlive()
            && world.getEntity(soldier.unitId()) == soldier) {
         actor = LightUnitEconomy.warOwner(server, soldier.unitId()).orElse(null);
      } else {
         actor = null;
      }
      if (actor != null && !actor.equals(proof.owner())) {
         scoreCohortIncident(world, actor, proof.owner(), proof.unit(), capture);
      }
   }

   private static void scoreCohortIncident(ServerWorld var0, UUID var1, UUID var2, UUID var3, boolean var4) {
      if (var1 != null && var2 != null && var3 != null) {
         try {
            MinecraftServer var5 = var0.getServer();
            LiveWars.StateBook var6 = book(var5);
            LiveWars.War var7 = war(var5, var1, var2);
            if (var7 == null) {
               return;
            }

            WarLedger.Incident var8 = var4 ? WarLedger.Incident.CAPTURE : WarLedger.Incident.DEATH;
            var6.wars.incident(var7.declaration.id(), op("casualty:" + var3), var7.side, var8, var8.maxPoints, now(var5), false);
            resolve(var5, var6, var7.declaration);
         } catch (RuntimeException | IOException var9) {
            LOG.warn("Unable to record cohort casualty", (Throwable)var9);
         }
      }
   }

   static boolean signed(MinecraftServer var0, WarLedger.Offer var1) throws IOException {
      LiveWars.StateBook var2 = book(var0);
      return var2.wars.get(var1.war()).filter(var1x -> var1x.state() == WarLedger.State.FINALIZING && var1.id().equals(var1x.acceptedOffer())).isPresent()
         && var2.wars.getOffer(var1.id()).filter(var1::equals).isPresent();
   }

   public static boolean mayCaptureGuard(ServerWorld var0, ServerPlayerEntity var1, UUID var2, BlockPos var3) {
      return actual(var1)
         && var1.getServerWorld() == var0
         && var1.getPos().squaredDistanceTo(Vec3d.ofCenter(var3)) <= 8.0
         && CombatBoundary.meleeWeapon(var1.getMainHandStack())
         && (!ResidentActors.fake(var1) || WarSkirmishes.engaged(var0.getServer(), var1.getUuid()))
         && hostile(var0.getServer(), var1.getUuid(), var2)
         && safeWarGround(var0, var1.getUuid(), var3);
   }

   public static void recordDamage(ServerWorld var0, LivingEntity var1, Entity var2) {
      WarSkirmishes.actualImpact(var0, var1, var2);
      if (var2 instanceof ServerPlayerEntity var3 && actual(var3) && var3.getWorld() == var0 && var1 != var3) {
         if (var1 instanceof ServerPlayerEntity var4) {
            if (var4.isDead()) {
               scoreCasualty(var0, var3.getUuid(), var4.getUuid(), var4.getUuid(), false);
            } else {
               recordContact(var0, var3.getUuid(), var4.getUuid());
            }
         } else if (var1 instanceof LightUnitEntity var5) {
            LightUnitEconomy.warOwner(var0.getServer(), var5.unitId()).ifPresent(var2x -> recordContact(var0, var3.getUuid(), var2x));
         }
      }
   }

   public static void recordContact(ServerWorld var0, UUID var1, UUID var2) {
      try {
         MinecraftServer var3 = var0.getServer();
         LiveWars.War var4 = war(var3, var1, var2);
         if (var4 != null) {
            book(var3).wars.touchCombat(var4.declaration.id(), now(var3));
         }
      } catch (RuntimeException | IOException var5) {
      }
   }

   private static boolean actual(ServerPlayerEntity var0) {
      return var0 != null
         && var0.isAlive()
         && !var0.isSpectator()
         && !var0.isCreative()
         && var0.getServer() != null
         && var0.getServer().getPlayerManager().getPlayer(var0.getUuid()) == var0
         && (LiveHiring.human(var0) || SocietyBotsMod.isRegisteredOrdinary(var0));
   }

   private static boolean exactDeclaration(MinecraftServer var0, UUID var1, UUID var2, UUID var3) throws IOException {
      return LiveDiplomacy.warDeclarations(var0)
         .stream()
         .anyMatch(var3x -> var3x.id().equals(var1) && var3x.pair().equals(new DiplomacyLedger.Pair(var2, var3)));
   }

   private static WarLedger.Occupation occupation(ServerWorld var0, BlockPos var1) throws IOException {
      if (WorkWalk.loaded(var0, var1) && WarLandBridge.accessible()) {
         MinecraftServer var2 = var0.getServer();
         WarLedger.Occupation var3 = book(var2).wars.occupation(dimension(var0), var1.getX() >> 4, var1.getZ() >> 4).orElse(null);
         return var3 != null
               && var3.owner().equals(WarLandBridge.owner(var0, var1))
               && LiveDiplomacy.strictlyHuman(var2, var3.owner())
               && exactDeclaration(var2, var3.war(), var3.defender(), var3.occupier())
            ? var3
            : null;
      } else {
         return null;
      }
   }

   public static boolean workSealed(ServerWorld var0, BlockPos var1) {
      try {
         return occupation(var0, var1) != null;
      } catch (RuntimeException | IOException var2) {
         return true;
      }
   }

   public static boolean recruitmentSealed(ServerPlayerEntity var0, BlockPos var1) {
      if (var0 == null) {
         return true;
      } else {
         try {
            ServerWorld var2 = var0.getServerWorld();
            WarLedger.Occupation var3 = occupation(var2, var0.getBlockPos());
            WarLedger.Occupation var4 = var1 == null ? null : occupation(var2, var1);
            return var3 != null && var3.owner().equals(var0.getUuid()) || var4 != null && var4.owner().equals(var0.getUuid());
         } catch (RuntimeException | IOException var5) {
            return true;
         }
      }
   }

   static boolean denyHumanBuild(ServerPlayerEntity var0, ServerWorld var1, BlockPos var2) {
      try {
         WarLedger.Occupation var3 = occupation(var1, var2);
         return var3 != null && LiveHiring.human(var0) && var3.owner().equals(var0.getUuid());
      } catch (RuntimeException | IOException var4) {
         return false;
      }
   }

   private static boolean needsOfflineRoot(MinecraftServer var0, UUID var1) throws IOException {
      if (LiveHiring.human(var0.getPlayerManager().getPlayer(var1))) {
         return true;
      } else {
         int var2 = WarLandBridge.count(var0, var1);
         if (var2 < 2) {
            return false;
         } else {
            int var3 = 0;

            for (WarLedger.Occupation var4 : book(var0).wars.occupationsOf(var1)) {
               if (exactDeclaration(var0, var4.war(), var4.defender(), var4.occupier())) {
                  UUID var6 = WarLandBridge.recordedOwner(var0, var4.dimension(), var4.parcel().x(), var4.parcel().z());
                  if (var6 == null || var1.equals(var6)) {
                     var3++;
                  }
               }
            }

            return var2 - var3 >= 2;
         }
      }
   }

   private static List<WarLedger.Occupation> activeOccupations(MinecraftServer var0, UUID var1) throws IOException {
      ArrayList var2 = new ArrayList();

      for (WarLedger.Occupation var3 : book(var0).wars.occupationsOf(var1)) {
         if (exactDeclaration(var0, var3.war(), var3.defender(), var3.occupier())
            && var1.equals(WarLandBridge.recordedOwner(var0, var3.dimension(), var3.parcel().x(), var3.parcel().z()))) {
            var2.add(var3);
         }
      }

      return var2;
   }

   private static void dispatchJoinReports(MinecraftServer var0) {
      Map var1 = REPORT_CONNECTIONS.computeIfAbsent(var0, var0x -> new HashMap<>());
      HashSet var2 = new HashSet();

      for (ServerPlayerEntity var3 : var0.getPlayerManager().getPlayerList()) {
         if (LiveHiring.human(var3) && var3.networkHandler != null) {
            UUID var5 = var3.getUuid();
            var2.add(var5);
            if (var1.put(var5, var3.networkHandler) != var3.networkHandler) {
               reportAfterJoin(var3);
            }
         }
      }

      var1.keySet().retainAll(var2);
   }

   private static void reportAfterJoin(ServerPlayerEntity var0) {
      if (LiveHiring.human(var0)) {
         try {
            MinecraftServer var1 = var0.getServer();
            if (LightBuyerAccess.isFormalIdentity(var1, var0.getUuid())) {
               return;
            }

            Path var2 = var1.getSavePath(WorldSavePath.ROOT).resolve("societybots-war-notices");
            Path var3 = var2.resolve(var0.getUuid() + ".txt");
            LinkedHashSet var4 = new LinkedHashSet();
            if (Files.exists(var3)) {
               if (Files.size(var3) > 200000L) {
                  return;
               }

               var4.addAll(Files.readAllLines(var3));
            }

            ArrayList<WarLedger.Occupation> var5 = new ArrayList<>();

            for (WarLedger.Occupation var6 : activeOccupations(var1, var0.getUuid())) {
               String var8 = var6.war() + "|" + var6.dimension() + "|" + var6.parcel().x() + "," + var6.parcel().z() + "|" + var6.since();
               if (var4.add(var8)) {
                  var5.add(var6);
               }
            }

            if (var5.isEmpty()) {
               return;
            }

            Files.createDirectories(var2);
            ArrayList var29 = new ArrayList(var4);
            Path var30 = Files.createTempFile(var2, "war-notice-", ".tmp");

            try {
               Files.write(var30, var29.subList(Math.max(0, var29.size() - 300), var29.size()));
               try (FileChannel var10 = FileChannel.open(var30, StandardOpenOption.WRITE)) {
                  var10.force(true);
               }

               Files.move(var30, var3, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
               Files.deleteIfExists(var30);
            }

            ArrayList var32 = new ArrayList();

            for (WarLedger.Occupation var33 : var5.subList(0, Math.min(4, var5.size()))) {
               ServerPlayerEntity var11 = var1.getPlayerManager().getPlayer(var33.occupier());
               String var12 = var11 == null ? LiveDiplomacy.foundationName(var1, var33.occupier()) : var11.getGameProfile().getName();
               var32.add(var33.dimension() + " 区块 " + var33.parcel().x() + "," + var33.parcel().z() + "（" + var12 + "）");
            }

            say(var0, "战报：" + String.join("；", var32) + (var5.size() > 4 ? " 等 " + var5.size() + " 块" : "") + "被军事占领。产权、建筑和物资不受占领规则改动；可反攻或议和光复。");
            LOG.debug("Delivered war occupation report for {}: {} new occupation(s)", var0.getUuid(), var5.size());
         } catch (RuntimeException | IOException var28) {
            LOG.warn("War join report could not be delivered; no claim or occupation was changed", (Throwable)var28);
         }
      }
   }

   private static BlockPos anchor(ServerWorld var0, BlockPos var1, UUID var2, boolean var3) {
      WorldChunk var4 = var0.getChunkManager().getWorldChunk(var1.getX() >> 4, var1.getZ() >> 4);
      if (var4 == null) {
         return null;
      } else {
         if (var3) {
            BlockPos var5 = VillageSettlements.warAnchor(var0, var2, var1);
            if (var5 != null) {
               return var5;
            }
         }

         int[] var8;
         for (int var13 : var8 = new int[]{8, 6, 10, 4, 12}) {
            int var9 = (var1.getX() & -16) + var13;
            int var10 = (var1.getZ() & -16) + 8;
            int var11 = var4.sampleHeightmap(Type.MOTION_BLOCKING_NO_LEAVES, var9 & 15, var10 & 15) + 1;
            BlockPos var12 = new BlockPos(var9, var11, var10);
            if (WorkWalk.loaded(var0, var12)
               && WorkWalk.loaded(var0, var12.up())
               && WorkWalk.loaded(var0, var12.down())
               && var0.getBlockState(var12).isAir()
               && var0.getBlockState(var12.up()).isAir()
               && var0.getBlockState(var12.down()).isSolidBlock(var0, var12.down())
               && VillageSettlements.machineryClear(var0, var12)) {
               return var12;
            }
         }

         return null;
      }
   }

   private static boolean guardLoaded(ServerWorld var0, BlockPos var1) {
      for (int var2 = var1.getX() - 32 >> 4; var2 <= var1.getX() + 32 >> 4; var2++) {
         for (int var3 = var1.getZ() - 32 >> 4; var3 <= var1.getZ() + 32 >> 4; var3++) {
            if (var0.getChunkManager().getWorldChunk(var2, var3) == null) {
               return false;
            }
         }
      }

      return true;
   }

   private static LiveWars.Site site(ServerPlayerEntity var0) throws IOException {
      if (!actual(var0)) {
         return null;
      } else {
         MinecraftServer var1 = var0.getServer();
         ServerWorld var2 = var0.getServerWorld();
         BlockPos var3 = var0.getBlockPos();
         UUID var4 = WarLandBridge.owner(var2, var3);
         if (var4 == null) {
            return null;
         } else {
            UUID var5 = var0.getUuid();
            WarLedger.Occupation var6 = occupation(var2, var3);
            boolean var7 = LiveDiplomacy.strictlyBotLord(var1, var4);
            boolean var8 = !var7 && LiveDiplomacy.strictlyHuman(var1, var4);
            if (!var7 && !var8) {
               return null;
            } else {
               boolean var9 = var8 && var6 != null && var4.equals(var5);
               if (var8 && !var9 && ResidentActors.fake(var0) && !needsOfflineRoot(var1, var4)) {
                  return null;
               } else if (var6 != null && !var9) {
                  return null;
               } else {
                  LiveWars.War var10 = war(var1, var5, var9 ? var6.occupier() : var4);
                  if (var10 == null) {
                     return null;
                  } else {
                     UUID var11 = LiveHiring.human(var0) ? var5 : var10.side;
                     if (!LiveHiring.human(var0) && !LiveDiplomacy.strictlyBotLord(var1, var11)) {
                        return null;
                     } else if (!LiveHiring.human(var0) && !var5.equals(var11) && !WarSkirmishes.engaged(var1, var5)) {
                        return null;
                     } else {
                        BlockPos var12 = anchor(var2, var3, var4, var7);
                        if (var12 == null || !var12.isWithinDistance(var0.getPos(), 8.0) || !guardLoaded(var2, var12)) {
                           return null;
                        } else {
                           return var7 && !VillageSettlements.warClaimSafe(var2, var4, var12)
                              ? null
                              : new LiveWars.Site(
                                 key(var2, var12),
                                 var4,
                                 var12,
                                 var10,
                                 var9 ? LiveWars.Mode.LIBERATE_HUMAN : (var7 ? LiveWars.Mode.TAKE_BOT : LiveWars.Mode.OCCUPY_HUMAN),
                                 var11
                              );
                        }
                     }
                  }
               }
            }
         }
      }
   }

   private static CaptureProgress.Candidate contender(ServerPlayerEntity actor, Site site) {
      return new CaptureProgress.Candidate(actor.getUuid(), new CaptureProgress.Scope(
         site.key, site.owner, site.war.declaration.id(), site.war.side, site.holder,
         site.anchor.asLong(), site.mode.name()));
   }

   private static Map<ConquestJournal.Key, Map<CaptureProgress.Candidate, Site>> contenders(
      MinecraftServer server, ConquestJournal.Key only
   ) throws IOException {
      Map<ConquestJournal.Key, Map<CaptureProgress.Candidate, Site>> results = new HashMap<>();
      for (ServerPlayerEntity actor : server.getPlayerManager().getPlayerList()) {
         // Avoid touching unrelated worlds/parcels when rescanning during Land's guarded commit.
         if (only != null && !key(actor.getServerWorld(), actor.getBlockPos()).equals(only)) continue;
         Site site = site(actor);
         if (site != null && (only == null || only.equals(site.key))) {
            results.computeIfAbsent(site.key, ignored -> new HashMap<>()).put(contender(actor, site), site);
         }
      }
      return results;
   }

   private static boolean guarded(ServerWorld world, Site site) {
      UUID defending = site.mode == Mode.LIBERATE_HUMAN ? site.war.campaign.opponent(site.war.side) : site.owner;
      return WarSkirmishes.defenders(world, defending, site.anchor, RADIUS) > 0;
   }

   private static BiPredicate<UUID, UUID> allied(MinecraftServer server) {
      return (left, right) -> LiveDiplomacy.alliedForCapture(server, left, right);
   }

   private static void showProgress(Progress progress, ServerWorld world, Text name) {
      progress.bar.setName(name);
      progress.bar.setPercent(progress.held / (float) HOLD);
      for (ServerPlayerEntity viewer : new ArrayList<>(progress.bar.getPlayers())) {
         if (viewer.getWorld() != world || !progress.anchor.isWithinDistance(viewer.getPos(), 48.0)) {
            progress.bar.removePlayer(viewer);
         }
      }
      for (ServerPlayerEntity viewer : world.getPlayers()) {
         if (LiveHiring.human(viewer) && progress.anchor.isWithinDistance(viewer.getPos(), 48.0)) {
            progress.bar.addPlayer(viewer);
         }
      }
   }

   private static boolean confirmProgress(
      MinecraftServer server, ServerWorld world, CaptureProgress.Candidate winner
   ) throws IOException {
      ConquestJournal.Key key = winner.scope().parcel();
      Map<CaptureProgress.Candidate, Site> fresh = contenders(server, key).getOrDefault(key, Map.of());
      Site current = fresh.get(winner);
      return current != null && CaptureProgress.ready(winner, List.copyOf(fresh.keySet()), allied(server), guarded(world, current));
   }

   private static void advanceProgress(MinecraftServer server, StateBook state) throws IOException {
      Set<ConquestJournal.Key> seen = new HashSet<>();
      long tick = now(server);
      for (var parcel : contenders(server, null).entrySet()) {
         ConquestJournal.Key key = parcel.getKey();
         if (state.claims.blocked(key, tick)) continue;

         List<CaptureProgress.Candidate> candidates = List.copyOf(parcel.getValue().keySet());
         Progress previous = state.progress.get(key);
         CaptureProgress.Candidate winner = CaptureProgress.select(candidates,
            previous == null ? null : previous.scope, previous == null ? null : previous.actor);
         Site selected = parcel.getValue().get(winner);
         ServerPlayerEntity actor = server.getPlayerManager().getPlayer(winner.actor());
         if (!actual(actor)) continue;
         ServerWorld world = actor.getServerWorld();
         seen.add(key);

         boolean contested = CaptureProgress.contested(candidates, allied(server));
         // Freeze an existing meter during a contest, even if its earlier actor left. Once
         // the contest clears, only the exact incumbent scope can resume that meter.
         Progress progress = previous;
         if (previous == null || (!contested && !previous.scope.equals(winner.scope()))) {
            if (previous != null) previous.bar.clearPlayers();
            progress = new Progress(winner, selected);
            state.progress.put(key, progress);
         }

         if (contested) {
            showProgress(progress, world, Text.literal("争夺中"));
            continue;
         }

         progress.actor = winner.actor();
         boolean defenders = guarded(world, selected);
         progress.held = CaptureProgress.advance(progress.held, progress.scope, winner.scope(), false, defenders, STEP, HOLD);
         showProgress(progress, world, Text.literal(defenders ? "守军仍在 · 进度回退"
            : selected.mode == Mode.LIBERATE_HUMAN ? "解除军事占领" : "军事控制中"));
         if (progress.held < HOLD || !confirmProgress(server, world, winner)) continue;

         UUID operation = UUID.randomUUID();
         War war = selected.war;
         WarLedger.Parcel land = new WarLedger.Parcel(key.x(), key.z());
         if (selected.mode == Mode.OCCUPY_HUMAN) {
            if (!ResidentActors.fake(actor) || needsOfflineRoot(server, selected.owner)) {
               state.wars.occupyHuman(war.declaration.id(), operation, war.side, selected.owner, key.dimension(), land, tick);
            }
         } else if (selected.mode == Mode.LIBERATE_HUMAN) {
            state.wars.liberateHuman(war.declaration.id(), war.side, selected.owner, key.dimension(), land, tick);
         } else {
            ConquestJournal.Capture capture = new ConquestJournal.Capture(
               operation, war.declaration.id(), actor.getUuid(), war.side, selected.holder, selected.owner, key, selected.anchor.getY(), tick);
            if (state.claims.stage(capture, tick)) finishCapture(server, state, capture);
         }
         resolve(server, state, war.declaration);
         progress.bar.clearPlayers();
         state.progress.remove(key);
      }
      state.progress.entrySet().removeIf(entry -> {
         if (seen.contains(entry.getKey())) return false;
         entry.getValue().bar.clearPlayers();
         return true;
      });
   }

   static boolean authorizeConquest(ServerPlayerEntity var0, ServerWorld var1, BlockPos var2, UUID var3, UUID var4) {
      try {
         MinecraftServer var5 = var1.getServer();
         LiveWars.TreatyCapture var6 = TREATY_CAPTURE.get();
         if (var6 != null && var6.server == var5 && var6.operation.equals(var4) && var6.key.equals(key(var1, var2))) {
            WarLedger.Terms var12 = var6.approved.terms();
            return var12.kind() == WarLedger.Term.FIEF
               && var12.from().equals(var3)
               && var12.to().equals(var0.getUuid())
               && actual(var0)
               && var0.getServerWorld() == var1
               && signed(var5, var6.approved)
               && LiveDiplomacy.strictlyBotLord(var5, var3)
               && var3.equals(WarLandBridge.owner(var1, var2))
               && VillageSettlements.warClaimSafe(var1, var3, var2);
         } else {
            LiveWars.StateBook var7 = book(var5);
            ConquestJournal.Capture var8 = var7.claims.lookup(var4).orElse(null);
            if (var8 != null
               && actual(var0)
               && var0.getServerWorld() == var1
               && var0.getUuid().equals(var8.holder())
               && var8.old().equals(var3)
               && key(var1, var2).equals(var8.key())
               && var3.equals(WarLandBridge.owner(var1, var2))
               && LiveDiplomacy.strictlyBotLord(var5, var3)) {
               ServerPlayerEntity var9 = var5.getPlayerManager().getPlayer(var8.actor());
               LiveWars.Site var10 = site(var9);
               return var10 != null
                  && var10.mode == LiveWars.Mode.TAKE_BOT
                  && var10.key.equals(var8.key())
                  && var10.war.declaration.id().equals(var8.war())
                  && var10.war.side.equals(var8.scoring())
                  && var10.holder.equals(var8.holder())
                  && var10.anchor.getY() == var8.y()
                  && confirmProgress(var5, var1, contender(var9, var10));
            } else {
               return false;
            }
         }
      } catch (RuntimeException | IOException var11) {
         return false;
      }
   }

   static void invalidateProgress(MinecraftServer server, Parcel parcel) throws IOException {
      var progress = book(server).progress.remove(new ConquestJournal.Key(parcel.dimension(), parcel.chunkX(), parcel.chunkZ()));
      if (progress != null) progress.bar.clearPlayers();
   }

   private static Change ownerChange(ConquestJournal.Key key, UUID prior, UUID winner, UUID operation) {
      return new Change(new Parcel(key.dimension(), key.x(), key.z()), prior, winner, operation);
   }

   private static void finishCapture(MinecraftServer var0, LiveWars.StateBook var1, ConquestJournal.Capture var2) throws IOException {
      ServerPlayerEntity var3 = var0.getPlayerManager().getPlayer(var2.holder());
      if (var3 != null) {
         ServerWorld var4 = var3.getServerWorld();
         if (dimension(var4).equals(var2.key().dimension())) {
            BlockPos var5 = new BlockPos(var2.key().x() * 16 + 8, var2.y(), var2.key().z() * 16 + 8);
            if (WorkWalk.loaded(var4, var5)) {
               Change ownerChange = ownerChange(var2.key(), var2.old(), var2.holder(), var2.event());
               String var6 = WarLandBridge.capture(var3, var4, var5, var2.old(), var2.event());
               if ("applied".equals(var6)) {
                  if (!TerritoryTransferCleanup.complete(var0, ownerChange)) {
                     return;
                  }

                  WarLedger.Campaign var7 = var1.wars.get(var2.war()).orElse(null);
                  if (var7 != null && var7.state() == WarLedger.State.ACTIVE && !var1.wars.hasIncident(var2.war(), var2.event())) {
                     int var8 = WarLandBridge.count(var0, var2.old());
                     var1.wars
                        .claimCaptured(
                           var2.war(), var2.event(), var2.scoring(), now(var0), var8 == 0, var8 == 0 && WarSkirmishes.confirmedDefeat(var0, var2.old())
                        );
                  }

                  LightUnitEconomy.releaseAfterConquest(var4, var5, var2.old());
                  var1.claims.finish(var2.event(), now(var0) + 6000L);
               } else if (var6 != null && var6.startsWith("rejected:")) {
                  TerritoryTransferCleanup.abortRejected(var0, ownerChange);
                  var1.claims.finish(var2.event(), 0L);
               }
            }
         }
      }
   }

   private static void resolve(MinecraftServer var0, LiveWars.StateBook var1, DiplomacyLedger.Declaration var2) throws IOException {
      WarLedger.Campaign var3 = var1.wars.get(var2.id()).orElse(null);
      if (var3 != null && var3.state() == WarLedger.State.ENDED && LiveDiplomacy.endWar(var0, var2)) {
         for (UUID var4 : List.of(var2.pair().a(), var2.pair().b())) {
            WarSkirmishes.withdraw(var0, var4);
            ServerPlayerEntity var6 = var0.getPlayerManager().getPlayer(var4);
            if (actual(var6)) {
               say(var6, "战事结束：" + var3.end() + "；战争分数 " + var3.scoreFor(var4) + "。");
            }
         }
      }
   }

   private static void tick(MinecraftServer var0) {
      int var1 = var0.getTicks();
      tickDemolitions(var0);
      if (var1 % 5 == 2) {
         dispatchJoinReports(var0);

         try {
            LiveWars.StateBook var2 = book(var0);
            long var10 = now(var0);
            var var5 = LiveDiplomacy.warDeclarations(var0);

            for (DiplomacyLedger.Declaration var6 : var5) {
               sync(var2, var6);
               resolve(var0, var2, var6);
            }

            if (var1 % 100 == 2) {
               HashSet var11 = new HashSet();
               var5.forEach(var1x -> var11.add(var1x.id()));

               for (WarLedger.Campaign var12 : var2.wars.active()) {
                  if (!var11.contains(var12.id())) {
                     var2.wars.closeWhite(var12.id(), WarLedger.End.TRUCE, var10);
                  }
               }

               TerritoryTransferCleanup.retry(var0);
               var2.wars.expireIdle(var10, idleTicks());
               finalizePeace(var0, var2);
               offerDecisions(var0, var2);

               for (ConquestJournal.Capture var13 : var2.claims.pending()) {
                  finishCapture(var0, var2, var13);
               }
            }

            var2.armed.values().removeIf(var2x -> var2x.tick < var10);
            if (!var5.isEmpty()) {
               advanceProgress(var0, var2);
            } else {
               var2.progress.values().forEach(var0x -> var0x.bar.clearPlayers());
               var2.progress.clear();
            }
         } catch (RuntimeException | IOException var9) {
            LiveWars.StateBook var3 = STATES.get(var0);
            if (var3 != null) {
               var3.progress.values().forEach(var0x -> var0x.bar.clearPlayers());
               var3.progress.clear();
            }

            if (var1 % 200 == 2) {
               LOG.warn("War ledger is not writable; no change authorized", (Throwable)var9);
            }
         }
      }
   }

   private static long idleTicks() {
      try {
         Path var0 = FabricLoader.getInstance().getConfigDir().resolve("societybots-wars.properties");
         if (Files.notExists(var0)) {
            return 72000L;
         } else {
            Properties var1 = new Properties();
            try (BufferedReader var4 = Files.newBufferedReader(var0)) {
               var1.load(var4);
            }

            return Math.min(90, Math.max(1, Integer.parseInt(var1.getProperty("idleGameDays", "3")))) * 24000L;
         }
      } catch (IllegalArgumentException | IOException var13) {
         return 72000L;
      }
   }

   private static void finalizePeace(MinecraftServer var0, LiveWars.StateBook var1) throws IOException {
      for (WarLedger.Campaign var2 : var1.wars.finalizing()) {
         WarLedger.Offer var4 = var1.wars.getOffer(var2.acceptedOffer()).orElse(null);
         if (var4 != null) {
            WarLedger.Terms var5 = var4.terms();

            boolean var6 = switch (var5.kind()) {
               case WHITE -> true;
               case REPARATION -> payReparation(var0, var5, var4.operation());
               case FIEF -> applyFief(var0, var4);
               case PLEDGE -> LiveDiplomacy.warPledge(var0, var2, var5.from(), var5.to());
               case CROWN -> LiveNobility.applyWarCrown(var0, var4);
            };
            if (var6) {
               var1.wars.finish(var2.id(), var4.id(), now(var0));
            }
         }
      }
   }

   private static boolean applyFief(MinecraftServer var0, WarLedger.Offer var1) throws IOException {
      WarLedger.Terms var2 = var1.terms();
      if (var2.parcels().size() == 1 && signed(var0, var1) && LiveDiplomacy.strictlyBotLord(var0, var2.from())) {
         ServerPlayerEntity var3 = var0.getPlayerManager().getPlayer(var2.to());
         if (actual(var3) && (LiveDiplomacy.strictlyHuman(var0, var2.to()) || LiveDiplomacy.strictlyBotLord(var0, var2.to()))) {
            ServerWorld var4 = var3.getServerWorld();
            if (!dimension(var4).equals(var2.dimension())) {
               return false;
            } else {
               WarLedger.Parcel var5 = var2.parcels().get(0);
               BlockPos var6 = new BlockPos(var5.x() * 16 + 8, var4.getBottomY() + 1, var5.z() * 16 + 8);
               if (!WorkWalk.loaded(var4, var6)) {
                  return false;
               } else {
                  BlockPos var7 = anchor(var4, var6, var2.from(), true);
                  if (var7 == null) {
                     return false;
                  } else {
                     UUID var8 = op(var1.operation() + ":fief");

                     boolean var10;
                     try {
                        TREATY_CAPTURE.set(new LiveWars.TreatyCapture(var0, var1, var8, key(var4, var7)));
                        Change ownerChange = ownerChange(key(var4, var7), var2.from(), var2.to(), var8);
                        String result = WarLandBridge.capture(var3, var4, var7, var2.from(), var8);
                        if (result != null && result.startsWith("rejected:")) {
                           TerritoryTransferCleanup.abortRejected(var0, ownerChange);
                        }
                        var10 = "applied".equals(result) && TerritoryTransferCleanup.complete(var0, ownerChange);
                     } finally {
                        TREATY_CAPTURE.remove();
                     }

                     return var10;
                  }
               }
            }
         } else {
            return false;
         }
      } else {
         return false;
      }
   }

   private static boolean payReparation(MinecraftServer var0, WarLedger.Terms var1, String var2) {
      try {
         if (Class.forName("dev.jdguo.bank.persistence.BankRuntime").getField("server").get(null) != var0) {
            return false;
         } else {
            Class var3 = Class.forName("dev.jdguo.bank.api.MarketSettlement");
            Object var4 = var3.getMethod("transfer", UUID.class, UUID.class, String.class, BigInteger.class, String.class)
               .invoke(null, var1.from(), var1.to(), "note", var1.amount(), var2);
            return var4 != null && Boolean.TRUE.equals(var4.getClass().getMethod("success").invoke(var4));
         }
      } catch (RuntimeException | LinkageError | ReflectiveOperationException var5) {
         return false;
      }
   }

   private static void offerDecisions(MinecraftServer var0, LiveWars.StateBook var1) throws IOException {
      for (WarLedger.Campaign var2 : var1.wars.active()) {
         for (WarLedger.Offer var4 : var1.wars.pending(var2.id(), now(var0))) {
            UUID var6 = var2.opponent(var4.proposer());
            ServerPlayerEntity var7 = var0.getPlayerManager().getPlayer(var6);
            ResidentAuthority.Stamp var8 = SocietyBotsMod.ordinaryStamp(var7);
            if (var8 != null && var1.deciding.add(var4.id())) {
               if (!SocietyBotsMod.requestDiplomaticConsent(
                  var6,
                  "战后条款：" + var4.terms().kind() + (var4.terms().amount() == null ? "" : "，个人账户央行券 " + var4.terms().amount()),
                  LightBuyerAccess.registeredName(var0, var4.proposer()),
                  var7x -> var0.execute(() -> {
                     var1.deciding.remove(var4.id());
                     if (var8.equals(SocietyBotsMod.ordinaryStamp(var7))) {
                        try {
                           if ("accept".equals(var7x)) {
                              var1.wars.accept(var2.id(), var4.id(), var6, now(var0));
                           } else {
                              var1.wars.reject(var2.id(), var4.id(), var6, now(var0));
                           }
                        } catch (IllegalArgumentException | IOException var8x) {
                        }
                     }
                  })
               )) {
                  var1.deciding.remove(var4.id());
               }

               return;
            }
         }
      }
   }

   private static boolean exactDemolition(ServerPlayerEntity var0, BlockPos var1, BlockState var2, UUID var3, UUID var4) {
      if (actual(var0)
         && ResidentActors.fake(var0)
         && WorkWalk.loaded(var0.getServerWorld(), var1)
         && var0.getServerWorld().getBlockState(var1).equals(var2)
         && WorkWalk.reachable(var0, var1)
         && var3.equals(WarLandBridge.owner(var0.getServerWorld(), var1))) {
         ServerWorld var5 = var0.getServerWorld();
         ItemStack var6 = var0.getMainHandStack();
         if ((var6.getItem() instanceof AxeItem || var6.getItem() instanceof PickaxeItem)
            && Registries.ITEM.getId(var6.getItem()).getNamespace().equals("minecraft")
            && VillageSettlements.warStructure(var5, var3, var1, var2)
            && safeWarGround(var5, var0.getUuid(), var1)) {
            try {
               LiveWars.War var7 = war(var5.getServer(), var0.getUuid(), var3);
               return var7 != null && var7.declaration.id().equals(var4);
            } catch (RuntimeException | IOException var8) {
               return false;
            }
         } else {
            return false;
         }
      } else {
         return false;
      }
   }

   private static int breach(ServerPlayerEntity var0, String var1, BlockPos var2) {
      if (actual(var0) && LiveHiring.human(var0)) {
         try {
            MinecraftServer var3 = var0.getServer();
            ServerPlayerEntity var4 = var3.getPlayerManager().getPlayer(var1);
            if (actual(var4) && var4.getServerWorld() == var0.getServerWorld() && WarSkirmishes.canCommand(var3, var0.getUuid(), var4.getUuid())) {
               ServerWorld var5 = var4.getServerWorld();
               UUID var6 = WarLandBridge.owner(var5, var2);
               if (var6 == null) {
                  return 0;
               } else {
                  LiveWars.War var7 = war(var3, var4.getUuid(), var6);
                  if (var7 == null) {
                     return 0;
                  } else {
                     BlockState var8 = var5.getBlockState(var2);
                     if (!exactDemolition(var4, var2, var8, var6, var7.declaration.id())) {
                        return 0;
                     } else {
                        float var9 = var8.calcBlockBreakingDelta(var4, var5, var2);
                        if (Float.isFinite(var9) && !(var9 <= 0.0F)) {
                           Map var10 = DEMOLITIONS.computeIfAbsent(var3, var0x -> new HashMap<>());
                           if (var10.containsKey(var4.getUuid())) {
                              return 0;
                           } else {
                              int var11 = Math.min(600, Math.max(1, (int)Math.ceil(1.0F / var9)));
                              if (1.0F / var9 > 600.0F) {
                                 return 0;
                              } else {
                                 var10.put(
                                    var4.getUuid(),
                                    new LiveWars.Demolition(
                                       var0.getUuid(), var4.getUuid(), var7.declaration.id(), var6, dimension(var5), var2.toImmutable(), var8, var11
                                    )
                                 );
                                 say(var0, "已派单点破拆，目标、武器或权限变化即停。");
                                 return 1;
                              }
                           }
                        } else {
                           return 0;
                        }
                     }
                  }
               }
            } else {
               return 0;
            }
         } catch (RuntimeException | IOException var12) {
            return 0;
         }
      } else {
         return 0;
      }
   }

   private static void tickDemolitions(MinecraftServer var0) {
      Map var1 = DEMOLITIONS.get(var0);
      if (var1 != null && !var1.isEmpty()) {
         Iterator var2 = var1.entrySet().iterator();

         while (var2.hasNext()) {
            Entry var3 = (Entry)var2.next();
            LiveWars.Demolition var4 = (LiveWars.Demolition)var3.getValue();
            ServerPlayerEntity var5 = var0.getPlayerManager().getPlayer(var4.officer);
            if (!actual(var5)
               || !var4.dimension.equals(dimension(var5.getServerWorld()))
               || !WarSkirmishes.canCommand(var0, var4.actor, var4.officer)
               || !exactDemolition(var5, var4.pos, var4.state, var4.owner, var4.war)) {
               var2.remove();
            } else if (var4.remaining > 1) {
               var3.setValue(new LiveWars.Demolition(var4.actor, var4.officer, var4.war, var4.owner, var4.dimension, var4.pos, var4.state, var4.remaining - 1));
            } else {
               DIRECTED_BREAK.set(new LiveWars.DirectedBreak(var5.interactionManager, var4.pos));

               try {
                  var5.interactionManager.tryBreakBlock(var4.pos);
               } finally {
                  DIRECTED_BREAK.remove();
               }

               var2.remove();
            }
         }
      }
   }

   static LiteralArgumentBuilder<ServerCommandSource> command() {
      LiteralArgumentBuilder var0 = CommandManager.literal("war").requires(var0x -> {
         Entity var2;
         if ((var2 = var0x.getEntity()) instanceof ServerPlayerEntity) {
            ServerPlayerEntity var1x = (ServerPlayerEntity)var2;
            if (LiveHiring.human(var1x)) {
               return true;
            }
         }

         return false;
      });
      var0.executes(var0x -> status(((ServerCommandSource)var0x.getSource()).getPlayer()));

      for (String var1 : List.of("white", "surrender", "pledge", "crown", "fief")) {
         var0.then(
            CommandManager.literal(var1)
               .then(
                  CommandManager.argument("target", StringArgumentType.word())
                     .executes(var1x -> offer(var1x.getSource().getPlayer(), var1, StringArgumentType.getString(var1x, "target"), null))
               )
         );
      }

      var0.then(
         CommandManager.literal("reparation")
            .then(
               CommandManager.argument("target", StringArgumentType.word())
                  .then(
                     CommandManager.argument("amount", LongArgumentType.longArg(1L, 1000000000L))
                        .executes(
                           var0x -> offer(
                              var0x.getSource().getPlayer(),
                              "reparation",
                              StringArgumentType.getString(var0x, "target"),
                              BigInteger.valueOf(LongArgumentType.getLong(var0x, "amount"))
                           )
                        )
                  )
            )
      );

      for (String var3 : List.of("accept", "reject")) {
         var0.then(
            CommandManager.literal(var3)
               .then(
                  CommandManager.argument("proposal", StringArgumentType.word())
                     .executes(var1x -> decide(var1x.getSource().getPlayer(), StringArgumentType.getString(var1x, "proposal"), var3.equals("accept")))
               )
         );
      }

      var0.then(
         CommandManager.literal("breach")
            .then(
               CommandManager.argument("officer", StringArgumentType.word())
                  .then(
                     CommandManager.argument("block", BlockPosArgumentType.blockPos())
                        .executes(
                           var0x -> breach(
                              var0x.getSource().getPlayer(), StringArgumentType.getString(var0x, "officer"), BlockPosArgumentType.getBlockPos(var0x, "block")
                           )
                        )
                  )
            )
      );
      var0.then(CommandManager.literal("withdraw").executes(var0x -> {
         ServerPlayerEntity var1x = var0x.getSource().getPlayer();
         WarSkirmishes.withdraw(var1x.getServer(), var1x.getUuid());
         return 1;
      }));
      var0.then(
         CommandManager.literal("muster")
            .then(
               CommandManager.argument("enemy", StringArgumentType.word())
                  .then(CommandManager.argument("crew", StringArgumentType.greedyString()).executes(var0x -> {
                     ServerPlayerEntity var1x = var0x.getSource().getPlayer();
                     UUID var2 = target(var1x, StringArgumentType.getString(var0x, "enemy"));
                     if (var2 == null) {
                        return 0;
                     } else {
                        ArrayList var3x = new ArrayList();
                        ArrayList var4 = new ArrayList();

                        String[] var8;
                        for (String var5 : var8 = StringArgumentType.getString(var0x, "crew").strip().split("\\s+")) {
                           try {
                              var4.add(UUID.fromString(var5));
                           } catch (IllegalArgumentException var9) {
                              if (var5.matches("[A-Za-z0-9_]{1,16}")) {
                                 var3x.add(var5);
                              }
                           }
                        }

                        say(var1x, WarSkirmishes.start(var1x, var2, var1x.getBlockPos(), var3x, var4));
                        return 1;
                     }
                  }))
            )
      );
      return var0;
   }

   private static UUID target(ServerPlayerEntity var0, String var1) {
      ServerPlayerEntity var2 = var0.getServer().getPlayerManager().getPlayer(var1);
      if (var2 != null) {
         return var2.getUuid();
      } else {
         try {
            return UUID.fromString(var1);
         } catch (IllegalArgumentException var3) {
            return null;
         }
      }
   }

   private static int status(ServerPlayerEntity var0) {
      if (var0 == null) {
         return 0;
      } else {
         try {
            MinecraftServer var1 = var0.getServer();
            LiveWars.StateBook var2 = book(var1);
            UUID var3 = var0.getUuid();
            ArrayList<WarLedger.Campaign> var4 = new ArrayList<>();
            var4.addAll(var2.wars.active());
            var4.addAll(var2.wars.finalizing());

            for (WarLedger.Campaign var5 : var4) {
               if (var5.includes(var3)) {
                  say(var0, "对 " + var5.opponent(var3) + "：分数 " + var5.scoreFor(var3) + "，" + var5.state());

                  for (WarLedger.Offer var7 : var2.wars.pending(var5.id(), now(var1))) {
                     say(var0, "条款 " + var7.terms().kind() + "：/botmod war accept " + var7.id());
                  }
               }
            }

            say(var0, "白和平 /botmod war white <对象>；投降 /botmod war surrender <对象>。");
            return 1;
         } catch (RuntimeException | IOException var9) {
            say(var0, "战争账本不可用。");
            return 0;
         }
      }
   }

   private static int offer(ServerPlayerEntity var0, String var1, String var2, BigInteger var3) {
      if (var0 == null) {
         return 0;
      } else {
         try {
            MinecraftServer var4 = var0.getServer();
            UUID var5 = var0.getUuid();
            UUID var6 = target(var0, var2);
            LiveWars.War var7 = var6 == null ? null : war(var4, var5, var6);
            if (var7 != null && var5.equals(var7.side) && var7.campaign.includes(var6)) {
               WarLedger.Term var10000;
               label94: {
                  switch (var1.hashCode()) {
                     case -1920339417:
                        if (var1.equals("reparation")) {
                           var10000 = WarLedger.Term.REPARATION;
                           break label94;
                        }
                        break;
                     case -985653831:
                        if (var1.equals("pledge")) {
                           var10000 = WarLedger.Term.PLEDGE;
                           break label94;
                        }
                        break;
                     case 3142820:
                        if (var1.equals("fief")) {
                           var10000 = WarLedger.Term.FIEF;
                           break label94;
                        }
                        break;
                     case 94935223:
                        if (var1.equals("crown")) {
                           var10000 = WarLedger.Term.CROWN;
                           break label94;
                        }
                  }

                  var10000 = WarLedger.Term.WHITE;
               }

               WarLedger.Term var8 = var10000;
               UUID var10 = var8 == WarLedger.Term.CROWN ? LiveNobility.warSeat(var4, var5) : null;
               if (var8 == WarLedger.Term.CROWN && var10 == null) {
                  say(var0, "没有可让渡的有效王位。");
                  return 0;
               } else {
                  BlockPos var11 = var0.getBlockPos();
                  ServerWorld var12 = var0.getServerWorld();
                  if (var8 != WarLedger.Term.FIEF
                     || var6.equals(WarLandBridge.owner(var12, var11))
                        && LiveDiplomacy.strictlyBotLord(var4, var6)
                        && VillageSettlements.warClaimSafe(var12, var6, var11)) {
                     if (var8 == WarLedger.Term.PLEDGE && (!LiveNobility.mayPledge(var4,var5) || !LiveNobility.mayLead(var4, var6))) {
                        say(var0, "宗主须有权接受效忠，国王不能作为封臣签署。");
                        return 0;
                     } else {
                        WarLedger.Terms var13 = var8 == WarLedger.Term.FIEF
                           ? new WarLedger.Terms(
                              var8, var6, var5, null, dimension(var12), List.of(new WarLedger.Parcel(var11.getX() >> 4, var11.getZ() >> 4)), null
                           )
                           : new WarLedger.Terms(var8, var5, var6, var3, null, List.of(), var10);
                        WarLedger.Offer var14 = book(var4).wars.propose(var7.declaration.id(), var5, var13, now(var4), var1.equals("surrender")).orElse(null);
                        say(var0, var14 == null ? "已经有待签署的条款。" : "已提交，另一方须验证并签署：" + var14.id());
                        return var14 == null ? 0 : 1;
                     }
                  } else {
                     say(var0, "只能在已核验的敌对 Bot 区块上提出议让。");
                     return 0;
                  }
               }
            } else {
               say(var0, "只接受宣战双方首脑各自签署。");
               return 0;
            }
         } catch (RuntimeException | IOException var15) {
            say(var0, "未能记录条款。");
            return 0;
         }
      }
   }

   private static int decide(ServerPlayerEntity var0, String var1, boolean var2) {
      if (var0 == null) {
         return 0;
      } else {
         try {
            MinecraftServer var3 = var0.getServer();
            LiveWars.StateBook var4 = book(var3);
            UUID var5 = UUID.fromString(var1);
            WarLedger.Offer var6 = var4.wars.getOffer(var5).orElse(null);
            if (var6 == null) {
               return 0;
            } else {
               boolean var7 = var2
                  ? var4.wars.accept(var6.war(), var5, var0.getUuid(), now(var3))
                  : var4.wars.reject(var6.war(), var5, var0.getUuid(), now(var3));
               say(var0, var7 ? "条款已更新。" : "没有本方可签条款。");
               return var7 ? 1 : 0;
            }
         } catch (RuntimeException | IOException var8) {
            say(var0, "未处理。");
            return 0;
         }
      }
   }

   private static void say(ServerPlayerEntity var0, String var1) {
      if (var0 != null) {
         var0.sendMessage(Text.literal("【战争】" + var1), false);
      }
   }

   private record BreakKey(UUID actor, ConquestJournal.Key chunk, BlockPos pos) {
   }

   private record BreakPermit(UUID owner, BlockState state, UUID war, UUID side, long tick, boolean core) {
   }

   private record Demolition(UUID actor, UUID officer, UUID war, UUID owner, String dimension, BlockPos pos, BlockState state, int remaining) {
   }

   private record DirectedBreak(ServerPlayerInteractionManager manager, BlockPos pos) {
   }

   private static enum Mode {
      TAKE_BOT,
      OCCUPY_HUMAN,
      LIBERATE_HUMAN;
   }

   private static final class Progress {
      final CaptureProgress.Scope scope;
      final BlockPos anchor;
      final ServerBossBar bar = new ServerBossBar(Text.literal("战时控制"), Color.RED, Style.PROGRESS);
      UUID actor;
      int held;

      Progress(CaptureProgress.Candidate candidate, Site site) {
         this.scope = candidate.scope();
         this.actor = candidate.actor();
         this.anchor = site.anchor.toImmutable();
      }
   }

   private record Site(ConquestJournal.Key key, UUID owner, BlockPos anchor, LiveWars.War war, LiveWars.Mode mode, UUID holder) {
   }

   private static final class StateBook {
      final WarLedger wars;
      final ConquestJournal claims;
      final Map<ConquestJournal.Key, LiveWars.Progress> progress = new HashMap<>();
      final Map<LiveWars.BreakKey, LiveWars.BreakPermit> armed = new HashMap<>();
      final Set<UUID> deciding = new HashSet<>();

      StateBook(WarLedger var1, ConquestJournal var2) {
         this.wars = var1;
         this.claims = var2;
      }
   }

   private record TreatyCapture(MinecraftServer server, WarLedger.Offer approved, UUID operation, ConquestJournal.Key key) {
   }

   private record War(DiplomacyLedger.Declaration declaration, WarLedger.Campaign campaign, UUID side) {
   }
}
