package dev.societybots.fabric;

import dev.societybots.core.DiplomacyLedger;
import dev.societybots.core.Employment;
import dev.societybots.core.OwnershipRules;
import dev.societybots.core.PayrollJournal;
import dev.societybots.core.ResidentAuthority;
import dev.societybots.core.Roster;
import dev.societybots.core.WarLedger;
import dev.societybots.militia.LightUnitEconomy;
import java.io.IOException;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.Map.Entry;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;

public final class LiveDiplomacy {
   private static final Map<MinecraftServer, LiveDiplomacy.WorldDiplomacy> WORLDS = new WeakHashMap<>();

   private LiveDiplomacy() {
   }

   static void install() {
      ServerPlayConnectionEvents.JOIN.register((var0, var1, var2) -> {
         if (LiveHiring.human(var0.player)) {
            try {
               LiveDiplomacy.WorldDiplomacy var3 = world(var2);
               if (var3.ledger.rememberHuman(var0.player.getUuid(), var0.player.getGameProfile().getName())) {
                  var3.loadedAt = Long.MIN_VALUE;
               }
            } catch (RuntimeException | IOException var4) {
            }
         }
      });
      ServerTickEvents.END_SERVER_TICK
         .register(
            var0 -> {
               if (var0.getTicks() % 100 == 61 && WORLDS.containsKey(var0)) {
                  try {
                     LiveDiplomacy.WorldDiplomacy var1 = world(var0);
                     LiveDiplomacy.Snapshot var2 = snapshot(var0, var1);
                     long var3 = now(var0);
                     var1.ledger.prune(var2::role, var3);

                     for (DiplomacyLedger.Proposal var6 : var1.ledger.allPending(var3)) {
                        if (var2.role(var6.to()) == OwnershipRules.Role.INDEPENDENT && !var1.deciding.contains(var6.id())) {
                           ServerPlayerEntity var8 = var0.getPlayerManager().getPlayer(var6.to());
                           ResidentAuthority.Stamp var9 = SocietyBotsMod.ordinaryStamp(var8);
                           if (var9 != null) {
                              var1.deciding.add(var6.id());
                              if (!SocietyBotsMod.requestDiplomaticConsent(
                                 var6.to(), description(var6.action()), var2.name(var6.from()), var5 -> var0.execute(() -> {
                                    var1.deciding.remove(var6.id());
                                    if (WORLDS.get(var0) == var1 && var9.equals(SocietyBotsMod.ordinaryStamp(var8))) {
                                       decide(var0, var1, var6, "accept".equals(var5));
                                    }
                                 })
                              )) {
                                 var1.deciding.remove(var6.id());
                                 boolean var10 = consentFallbackAccepts(var6.action());
                                 decide(var0, var1, var6, var10);
                              }
                              break;
                           }
                        }
                     }
                  } catch (RuntimeException | IOException var11) {
                  }
               }
            }
         );
      ServerLifecycleEvents.SERVER_STOPPING.register(WORLDS::remove);
   }

   static boolean consentFallbackAccepts(DiplomacyLedger.Action action) {
      return action == DiplomacyLedger.Action.ALLY || action == DiplomacyLedger.Action.TRUCE;
   }

   private static long now(MinecraftServer var0) {
      return Math.max(0L, var0.getOverworld().getTime());
   }

   private static LiveDiplomacy.WorldDiplomacy world(MinecraftServer var0) throws IOException {
      LiveDiplomacy.WorldDiplomacy var1 = WORLDS.get(var0);
      if (var1 == null) {
         var1 = new LiveDiplomacy.WorldDiplomacy(DiplomacyLedger.read(var0.getSavePath(WorldSavePath.ROOT).resolve("societybots-diplomacy.tsv")));
         WORLDS.put(var0, var1);
      }

      return var1;
   }

   private static LiveDiplomacy.Snapshot snapshot(MinecraftServer var0, LiveDiplomacy.WorldDiplomacy var1) throws IOException {
      long var2 = var0.getTicks();
      if (var1.snapshot != null && var1.loadedAt == var2) {
         return var1.snapshot;
      } else {
         HashMap var4 = new HashMap<>(var1.ledger.humans());
         HashMap var5 = new HashMap();
         HashMap var6 = new HashMap();
         var4.keySet().forEach(var1x -> var5.put(var1x, OwnershipRules.Role.HUMAN));

         for (ServerPlayerEntity var7 : var0.getPlayerManager().getPlayerList()) {
            if (connectedDiplomaticHuman(var0, var7)) {
               var5.put(var7.getUuid(), OwnershipRules.Role.HUMAN);
               var4.put(var7.getUuid(), var7.getGameProfile().getName());
            }
         }

         PayrollJournal var11 = LiveHiring.read(var0);

         for (Roster.Bot var12 : BotLifecycle.entries(var0)) {
            Employment var10 = LiveHiring.employment(var11, var12.id());
            var5.put(var12.id(), OwnershipRules.forScheme(var10.scheme()));
            var4.put(var12.id(), var12.name());
            if (var10.employer() != null) {
               var6.put(var12.id(), var10.employer());
            }
         }

         LightUnitEconomy.diplomaticParents(var0).forEach((var2x, var3) -> {
            var5.put(var2x, OwnershipRules.Role.LIGHT);
            var6.put(var2x, var3);
         });
         var1.snapshot = new LiveDiplomacy.Snapshot(Map.copyOf(var5), Map.copyOf(var6), Map.copyOf(var4));
         var1.loadedAt = var2;
         return var1.snapshot;
      }
   }

   private static boolean connectedDiplomaticHuman(MinecraftServer var0, ServerPlayerEntity var1) {
      return var1 != null
         && var1.getClass() == ServerPlayerEntity.class
         && var1.getServer() == var0
         && var0.getPlayerManager().getPlayer(var1.getUuid()) == var1;
   }

   static Map<UUID,UUID> fealty(MinecraftServer server) {
      try { var world=world(server);var result=new HashMap<UUID,UUID>();
         for(var id:snapshot(server,world).roles().keySet())world.ledger.liege(id).ifPresent(liege->result.put(id,liege));return Map.copyOf(result);
      } catch(IOException|RuntimeException unavailable) { throw new IllegalStateException("fealty unavailable",unavailable); }
   }

   public static UUID topSovereign(MinecraftServer var0, UUID var1) {
      try {
         LiveDiplomacy.WorldDiplomacy var2 = world(var0);
         LiveDiplomacy.Snapshot var3 = snapshot(var0, var2);
         return var2.ledger.faction(var3.employmentRoot(var1), var3::role);
      } catch (RuntimeException | IOException var4) {
         return null;
      }
   }

   public static boolean mayEngageSubject(MinecraftServer var0, UUID var1, UUID var2) {
      if (var0 != null && var0.isOnThread()) {
         try {
            LiveDiplomacy.WorldDiplomacy var3 = world(var0);
            LiveDiplomacy.Snapshot var4 = snapshot(var0, var3);
            return var3.ledger.relationship(var4.employmentRoot(var1), var4.employmentRoot(var2), var4::role) == DiplomacyLedger.Relation.HOSTILE;
         } catch (RuntimeException | IOException var5) {
            return false;
         }
      } else {
         return false;
      }
   }

   static boolean alliedForCapture(MinecraftServer server, UUID left, UUID right) {
      if (!server.isOnThread()) return false;
      try {
         WorldDiplomacy data = world(server);
         Snapshot roles = snapshot(server, data);
         return data.ledger.relationship(left, right, roles::role) == DiplomacyLedger.Relation.ALLIED;
      } catch (RuntimeException | IOException ignored) {
         return false;
      }
   }

   static List<DiplomacyLedger.Declaration> warDeclarations(MinecraftServer var0) throws IOException {
      return world(var0).ledger.activeDeclarations();
   }

   static Optional<DiplomacyLedger.Declaration> warDeclaration(MinecraftServer var0, UUID var1, UUID var2) throws IOException {
      if (var0 != null && var0.isOnThread() && var1 != null && var2 != null) {
         LiveDiplomacy.WorldDiplomacy var3 = world(var0);
         LiveDiplomacy.Snapshot var4 = snapshot(var0, var3);
         UUID var5 = var3.ledger.faction(var4.employmentRoot(var1), var4::role);
         UUID var7 = var3.ledger.faction(var4.employmentRoot(var2), var4::role);
         return var5 != null && var7 != null && !var5.equals(var7) ? var3.ledger.declaration(var5, var7) : Optional.empty();
      } else {
         return Optional.empty();
      }
   }

   static boolean endWar(MinecraftServer var0, DiplomacyLedger.Declaration var1) throws IOException {
      return world(var0).ledger.ceaseWar(var1.pair().a(), var1.pair().b(), var1.id(), now(var0));
   }

   static boolean warPledge(MinecraftServer var0, WarLedger.Campaign var1, UUID var2, UUID var3) throws IOException {
      if (LiveNobility.mayPledge(var0, var2) && LiveNobility.mayLead(var0, var3) && var1.includes(var2) && var1.includes(var3)) {
         LiveDiplomacy.WorldDiplomacy var4 = world(var0);
         LiveDiplomacy.Snapshot var5 = snapshot(var0, var4);
         return var4.ledger.declaration(var2, var3).isEmpty()
            ? var4.ledger.liege(var2).filter(var3::equals).isPresent()
            : var4.ledger.ceaseWarWithPledge(var1.pair().a(), var1.pair().b(), var1.id(), now(var0), var2, var3, var5::role, LiveNobility.fealtyRanks(var0));
      } else {
         return false;
      }
   }

   static boolean strictlyBotLord(MinecraftServer var0, UUID var1) throws IOException {
      if (var0 != null && var1 != null && var0.isOnThread()) {
         LiveDiplomacy.WorldDiplomacy var2 = world(var0);
         LiveDiplomacy.Snapshot var3 = snapshot(var0, var2);
         ServerPlayerEntity live = var0.getPlayerManager().getPlayer(var1);
         return (live == null || OfflineBotSaveEvidence.nativeNonShadowFake(live))
            && !var2.ledger.humans().containsKey(var1)
            && var3.role(var1) == OwnershipRules.Role.INDEPENDENT
            && LightBuyerAccess.isFormalIdentity(var0, var1)
            && LiveNobility.mayLead(var0, var1);
      } else {
         return false;
      }
   }

   static boolean strictlyHuman(MinecraftServer var0, UUID var1) throws IOException {
      if (var0 != null && var1 != null && var0.isOnThread()) {
         LiveDiplomacy.WorldDiplomacy var2 = world(var0);
         ServerPlayerEntity var3 = var0.getPlayerManager().getPlayer(var1);
         return !LightBuyerAccess.isFormalIdentity(var0, var1) && (var2.ledger.humans().containsKey(var1) || LiveHiring.human(var3));
      } else {
         return false;
      }
   }

   static String foundationName(MinecraftServer var0, UUID var1) throws IOException {
      LiveDiplomacy.WorldDiplomacy var2 = world(var0);
      LiveDiplomacy.Snapshot var3 = snapshot(var0, var2);
      String var4 = var3.names.get(var1);
      return var4 != null ? var4 : var1.toString();
   }

   static boolean foundingHuman(MinecraftServer var0, UUID var1) throws IOException {
      LiveDiplomacy.WorldDiplomacy var2 = world(var0);
      return snapshot(var0, var2).role(var1) == OwnershipRules.Role.HUMAN;
   }

   static boolean foundingSubject(MinecraftServer var0, UUID var1) throws IOException {
      LiveDiplomacy.WorldDiplomacy var2 = world(var0);
      return OwnershipRules.formalEmployer(snapshot(var0, var2).role(var1));
   }

   static Optional<UUID> foundingLiege(MinecraftServer var0, UUID var1) throws IOException {
      LiveDiplomacy.WorldDiplomacy var2 = world(var0);
      LiveDiplomacy.Snapshot var3 = snapshot(var0, var2);
      return !OwnershipRules.formalEmployer(var3.role(var1))
         ? Optional.empty()
         : var2.ledger.liege(var1).filter(var1x -> OwnershipRules.formalEmployer(var3.role(var1x)));
   }

   static Set<UUID> foundingVassals(MinecraftServer var0, UUID var1) throws IOException {
      LiveDiplomacy.WorldDiplomacy var2 = world(var0);
      LiveDiplomacy.Snapshot var3 = snapshot(var0, var2);
      return !OwnershipRules.formalEmployer(var3.role(var1))
         ? Set.of()
         : Set.copyOf(var2.ledger.vassals(var1).stream().filter(var1x -> OwnershipRules.formalEmployer(var3.role(var1x))).toList());
   }

   static List<DiplomacyLedger.Proposal> foundingInbox(MinecraftServer var0, UUID var1) throws IOException {
      LiveDiplomacy.WorldDiplomacy var2 = world(var0);
      LiveDiplomacy.Snapshot var3 = snapshot(var0, var2);
      return !OwnershipRules.formalEmployer(var3.role(var1))
         ? List.of()
         : var2.ledger.incoming(var1, now(var0)).stream().filter(var1x -> OwnershipRules.formalEmployer(var3.role(var1x.from()))).limit(24L).toList();
   }

   static void deliverFoundingDigest(MinecraftServer var0, UUID var1, String var2) {
      ServerPlayerEntity var3 = var0.getPlayerManager().getPlayer(var1);
      if (var3 != null && (LiveHiring.human(var3) || SocietyBotsMod.isRegisteredOrdinary(var3))) {
         var3.sendMessage(Text.literal("【首相】" + var2), false);
      }
   }

   static boolean foundingHostile(MinecraftServer var0, UUID var1, UUID var2) throws IOException {
      LiveDiplomacy.WorldDiplomacy var3 = world(var0);
      LiveDiplomacy.Snapshot var4 = snapshot(var0, var3);
      return OwnershipRules.formalEmployer(var4.role(var1))
         && OwnershipRules.formalEmployer(var4.role(var2))
         && var3.ledger.relationship(var1, var2, var4::role) == DiplomacyLedger.Relation.HOSTILE;
   }

   private static boolean mayProposePact(MinecraftServer var0, UUID var1, UUID var2, DiplomacyLedger.Action var3) {
      return switch (var3) {
         case INVITE -> LiveNobility.mayLead(var0, var1) && LiveNobility.mayPledge(var0, var2);
         case PLEDGE -> LiveNobility.mayLead(var0, var2) && LiveNobility.mayPledge(var0, var1);
         default -> true;
      };
   }

   private static void decide(MinecraftServer var0, LiveDiplomacy.WorldDiplomacy var1, DiplomacyLedger.Proposal var2, boolean var3) {
      try {
         LiveDiplomacy.Snapshot var4 = snapshot(var0, var1);
         if (var4.role(var2.to()) != OwnershipRules.Role.INDEPENDENT) {
            return;
         }

         if (var3 && !mayProposePact(var0, var2.from(), var2.to(), var2.action())) {
            var3 = false;
         }

         Optional var5 = var1.ledger
            .transact(var2.to(), var2.id(), var3 ? DiplomacyLedger.Action.ACCEPT : DiplomacyLedger.Action.REJECT, now(var0), var4::role, LiveNobility.fealtyRanks(var0));
         if (var5.isEmpty()) {
            if(var3&&(var2.action()==DiplomacyLedger.Action.PLEDGE||var2.action()==DiplomacyLedger.Action.INVITE)) {
               var vassal=var0.getPlayerManager().getPlayer(var2.action()==DiplomacyLedger.Action.PLEDGE?var2.from():var2.to());
               LordBusiness.fealtyChanged(var0,LiveHiring.human(vassal)?vassal:null);
            }
            if (var3 && var2.action() == DiplomacyLedger.Action.TRUCE) {
               LiveNobility.confirmWarPeace(var0, var2.from(), var2.to());
            }

            notifyActor(var0, var2.from(), var4.name(var2.to()) + (var3 ? "同意了" : "拒绝了") + "你的" + description(var2.action()) + "提案。");
         } else if (var3) {
            var1.ledger.transact(var2.to(), var2.id(), DiplomacyLedger.Action.REJECT, now(var0), var4::role, LiveNobility.fealtyRanks(var0));
         }
      } catch (RuntimeException | IOException var6) {
      }
   }

   static String action(ServerPlayerEntity var0, int var1, UUID var2) {
      if (LiveHiring.human(var0) && var1 >= 1 && var1 <= DiplomacyLedger.Action.values().length) {
         MinecraftServer var3 = var0.getServer();
         DiplomacyLedger.Action var4 = DiplomacyLedger.Action.values()[var1 - 1];

         try {
            LiveDiplomacy.WorldDiplomacy var5 = world(var3);
            UUID var6 = var0.getUuid();
            var5.ledger.rememberHuman(var6, var0.getGameProfile().getName());
            ServerPlayerEntity var7 = var3.getPlayerManager().getPlayer(var2);
            if (connectedDiplomaticHuman(var3, var7)) {
               var5.ledger.rememberHuman(var2, var7.getGameProfile().getName());
            }

            LiveDiplomacy.Snapshot var8 = snapshot(var3, var5);
            Optional<DiplomacyLedger.Proposal> var9 = var5.ledger.incoming(var6, now(var3)).stream().filter(var1x -> var1x.id().equals(var2)).findFirst();
            if (mayProposePact(var3, var6, var2, var4)
               && (
                  var4 != DiplomacyLedger.Action.ACCEPT
                     || !var9.isPresent()
                     || mayProposePact(
                        var3,
                        ((DiplomacyLedger.Proposal)var9.get()).from(),
                        ((DiplomacyLedger.Proposal)var9.get()).to(),
                        ((DiplomacyLedger.Proposal)var9.get()).action()
                     )
               )) {
               Optional var10 = var5.ledger.transact(var6, var2, var4, now(var3), var8::role, LiveNobility.fealtyRanks(var3));
               if (var10.isPresent()) {
                  return (String)var10.orElseThrow();
               } else {
                  if(var4==DiplomacyLedger.Action.LEAVE) LordBusiness.fealtyChanged(var3,null);
                  if(var4==DiplomacyLedger.Action.ACCEPT&&var9.isPresent()
                     &&(var9.get().action()==DiplomacyLedger.Action.PLEDGE||var9.get().action()==DiplomacyLedger.Action.INVITE)) {
                     var proposal=var9.get();
                     var vassal=var3.getPlayerManager().getPlayer(proposal.action()==DiplomacyLedger.Action.PLEDGE?proposal.from():proposal.to());
                     LordBusiness.fealtyChanged(var3,LiveHiring.human(vassal)?vassal:null);
                  }
                  if (var4 == DiplomacyLedger.Action.ACCEPT
                     && var9.isPresent()
                     && ((DiplomacyLedger.Proposal)var9.get()).action() == DiplomacyLedger.Action.TRUCE) {
                     LiveNobility.confirmWarPeace(var3, ((DiplomacyLedger.Proposal)var9.get()).from(), ((DiplomacyLedger.Proposal)var9.get()).to());
                  }

                  if (var4 != DiplomacyLedger.Action.ACCEPT && var4 != DiplomacyLedger.Action.REJECT) {
                     notifyActor(var3, var2, var8.name(var6) + "发起外交操作：" + description(var4) + "。打开 K → 外交查看。");
                  } else {
                     var9.ifPresent(
                        var4x -> notifyActor(var3, var4x.from(), var8.name(var6) + (var4 == DiplomacyLedger.Action.ACCEPT ? "同意了" : "拒绝了") + "你的提案。")
                     );
                  }

                  return "已处理：" + description(var4) + "。";
               }
            } else {
               return "宗主须为有效领主或国王；国王不能向他人效忠。";
            }
         } catch (RuntimeException | IOException var11) {
            return "外交账本不可用，本次未提交。";
         }
      } else {
         return "无权限。";
      }
   }

   // Chat only needs incoming offers. Opening the full view also registers the player's name.
   static List<Inbox> inbox(ServerPlayerEntity player) throws IOException {
      MinecraftServer server = player.getServer();
      WorldDiplomacy data = world(server);
      return inbox(data.ledger, snapshot(server, data), player.getUuid(), now(server));
   }

   private static List<Inbox> inbox(DiplomacyLedger ledger, Snapshot snapshot, UUID recipient, long tick) {
      return ledger.incoming(recipient, tick).stream()
         .filter(proposal -> OwnershipRules.formalEmployer(snapshot.role(proposal.from())))
         .limit(64L)
         .map(proposal -> new Inbox(proposal.id(), snapshot.name(proposal.from()), description(proposal.action())))
         .toList();
   }

   static LiveDiplomacy.View view(ServerPlayerEntity var0, String var1) {
      MinecraftServer var2 = var0.getServer();
      UUID var3 = var0.getUuid();

      try {
         LiveDiplomacy.WorldDiplomacy var4 = world(var2);
         var4.ledger.rememberHuman(var3, var0.getGameProfile().getName());
         LiveDiplomacy.Snapshot var5 = snapshot(var2, var4);
         DiplomacyLedger var6 = var4.ledger;
         Optional<UUID> var7 = var6.liege(var3).filter(var1x -> OwnershipRules.formalEmployer(var5.role(var1x)));
         List var8 = var6.vassals(var3).stream().filter(var1x -> OwnershipRules.formalEmployer(var5.role(var1x))).map(var5::name).toList();
         String var10 = var7.<String>map(var1x -> "宗主：" + var5.name(var1x))
            .orElse("独立 · 封臣 " + var8.size() + " 名" + (var8.isEmpty() ? "" : "：" + String.join("、", var8)));
         List var11 = var5.roles
            .entrySet()
            .stream()
            .filter(var1x -> !var1x.getKey().equals(var3) && OwnershipRules.formalEmployer(var1x.getValue()))
            .sorted(
               Comparator.<Entry<UUID, OwnershipRules.Role>, String>comparing(var1x -> var5.name(var1x.getKey()).toLowerCase(Locale.ROOT))
                  .thenComparing(Entry::getKey)
            )
            .limit(256L)
            .map(var4x -> target(var2, var6, var5, var3, var4x.getKey()))
            .toList();
         return new LiveDiplomacy.View(var10, var11, inbox(var6, var5, var3, now(var2)), var1);
      } catch (RuntimeException | IOException var13) {
         return new LiveDiplomacy.View("外交账本不可用", List.of(), List.of(), "未变更外交记录。");
      }
   }

   private static LiveDiplomacy.Target target(MinecraftServer var0, DiplomacyLedger var1, LiveDiplomacy.Snapshot var2, UUID var3, UUID var4) {
      Optional<UUID> var5 = var1.liege(var3);
      Optional<UUID> var6 = var1.liege(var4);
      DiplomacyLedger.Relation var7 = var1.relationship(var3, var4, var2::role);
      boolean var9 = !var5.filter(var1x -> OwnershipRules.formalEmployer(var2.role(var1x))).isPresent();
      boolean var10 = !var6.filter(var1x -> OwnershipRules.formalEmployer(var2.role(var1x))).isPresent();
      int var11 = 0;
      if (var9 && var10) {
         if (var7 == DiplomacyLedger.Relation.NEUTRAL) {
            var11 |= mask(DiplomacyLedger.Action.ALLY);
         }

         if (var7 == DiplomacyLedger.Relation.ALLIED) {
            var11 |= mask(DiplomacyLedger.Action.BREAK);
         }

         if (var7 == DiplomacyLedger.Relation.HOSTILE) {
            var11 |= mask(DiplomacyLedger.Action.TRUCE);
         } else {
            var11 |= mask(DiplomacyLedger.Action.WAR);
         }

         if (var1.vassals(var4).isEmpty() && mayProposePact(var0,var3,var4,DiplomacyLedger.Action.INVITE)) {
            var11 |= mask(DiplomacyLedger.Action.INVITE);
         }

         if (var1.vassals(var3).isEmpty() && mayProposePact(var0,var3,var4,DiplomacyLedger.Action.PLEDGE)) {
            var11 |= mask(DiplomacyLedger.Action.PLEDGE);
         }
      }

      boolean var12 = var5.filter(var4::equals).isPresent();
      if (var12) {
         var11 |= mask(DiplomacyLedger.Action.LEAVE);
      }

      String var14 = var12
         ? "你的宗主"
         : (
            var6.filter(var3::equals).isPresent()
               ? "你的封臣"
               : (var7 == DiplomacyLedger.Relation.ALLIED ? "友军／同盟" : (var7 == DiplomacyLedger.Relation.HOSTILE ? "敌对" : "中立"))
         );
      return new LiveDiplomacy.Target(var4, var2.name(var4) + (var2.role(var4) == OwnershipRules.Role.INDEPENDENT ? " [Bot]" : ""), var14, var11);
   }

   private static int mask(DiplomacyLedger.Action var0) {
      return 1 << var0.ordinal();
   }

   private static void notifyActor(MinecraftServer var0, UUID var1, String var2) {
      ServerPlayerEntity var3 = var0.getPlayerManager().getPlayer(var1);
      if (LiveHiring.human(var3)) {
         var3.sendMessage(Text.literal("【外交】" + var2), false);
         StaffNetwork.refreshDiplomacy(var3);
      }
   }

   static String description(DiplomacyLedger.Action var0) {
      return switch (var0) {
         case ALLY -> "结盟";
         case BREAK -> "解盟";
         case WAR -> "宣战";
         case TRUCE -> "停战";
         case INVITE -> "邀请效忠（贡赋10%/24000 tick；本人获批后授权上限1 note，一期有效）";
         case PLEDGE -> "申请效忠（贡赋10%/24000 tick；本人获批后授权上限1 note，一期有效）";
         case LEAVE -> "解除效忠";
         case ACCEPT -> "同意";
         case REJECT -> "拒绝";
      };
   }

   record Inbox(UUID id, String name, String description) {
   }

   private record Snapshot(Map<UUID, OwnershipRules.Role> roles, Map<UUID, UUID> parents, Map<UUID, String> names) {
      OwnershipRules.Role role(UUID var1) {
         return this.roles.getOrDefault(var1, OwnershipRules.Role.UNKNOWN);
      }

      String name(UUID var1) {
         return this.names.getOrDefault(var1, "未知");
      }

      UUID employmentRoot(UUID var1) {
         HashSet var2 = new HashSet();

         for (int var3 = 0; var1 != null && var3 < 3; var3++) {
            if (!var2.add(var1)) {
               return null;
            }

            if (OwnershipRules.formalEmployer(this.role(var1))) {
               return var1;
            }

            var1 = this.parents.get(var1);
         }

         return null;
      }
   }

   record Target(UUID id, String name, String relation, int actions) {
   }

   record View(String home, List<LiveDiplomacy.Target> targets, List<LiveDiplomacy.Inbox> inbox, String notice) {
   }

   private static final class WorldDiplomacy {
      final DiplomacyLedger ledger;
      final Set<UUID> deciding = new HashSet<>();
      long loadedAt = Long.MIN_VALUE;
      LiveDiplomacy.Snapshot snapshot;

      WorldDiplomacy(DiplomacyLedger var1) {
         this.ledger = var1;
      }
   }
}
