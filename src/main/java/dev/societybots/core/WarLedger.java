package dev.societybots.core;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

public final class WarLedger {
   private static final String HEADER = "societybots-wars-v1";
   private static final long LIFETIME = 24000L;
   private static final long MAX_BYTES = 8000000L;
   private final Path path;
   private Map<UUID, WarLedger.Campaign> campaigns = new LinkedHashMap<>();
   private Map<UUID, WarLedger.Offer> offers = new LinkedHashMap<>();
   private Set<WarLedger.Event> events = new LinkedHashSet<>();
   private Map<WarLedger.Plot, WarLedger.Occupation> occupations = new LinkedHashMap<>();

   private WarLedger(Path var1) {
      this.path = var1;
   }

   private WarLedger(WarLedger var1) {
      this(var1.path);
      this.campaigns.putAll(var1.campaigns);
      this.offers.putAll(var1.offers);
      this.events.addAll(var1.events);
      this.occupations.putAll(var1.occupations);
   }

   public static WarLedger read(Path var0) throws IOException {
      WarLedger var1 = new WarLedger(var0);
      if (Files.notExists(var0)) {
         return var1;
      } else if (Files.size(var0) > 8000000L) {
         throw new IOException("战争账本超限");
      } else {
         List<String> var2 = Files.readAllLines(var0);
         if (!var2.isEmpty() && "societybots-wars-v1".equals(var2.get(0))) {
            try {
               for (String var3 : var2.subList(1, var2.size())) {
                  String[] var5 = var3.split("\\t", -1);
                  String var6;
                  switch ((var6 = var5[0]).hashCode()) {
                     case 73:
                        if (var6.equals("I")) {
                           if (var5.length == 3 && var1.events.add(new WarLedger.Event(id(var5[1]), id(var5[2])))) {
                              continue;
                           }

                           throw new IllegalArgumentException("event");
                        }
                        break;
                     case 79:
                        if (var6.equals("O")) {
                           if (var5.length == 9 && dimension(var5[2])) {
                              WarLedger.Plot var27 = new WarLedger.Plot(var5[2], new WarLedger.Parcel(Integer.parseInt(var5[3]), Integer.parseInt(var5[4])));
                              WarLedger.Occupation var29 = new WarLedger.Occupation(
                                 id(var5[1]), var27.dimension, var27.parcel, id(var5[5]), id(var5[6]), id(var5[7]), tick(var5[8])
                              );
                              put(var1.occupations, var27, var29);
                              continue;
                           }

                           throw new IllegalArgumentException("occupation");
                        }
                        break;
                     case 80:
                        if (var6.equals("P")) {
                           if (var5.length != 13) {
                              throw new IllegalArgumentException("offer columns");
                           }

                           ArrayList var26 = new ArrayList();
                           if (!var5[10].equals("-")) {
                              String[] var11;
                              for (String var8 : var11 = var5[10].split(";")) {
                                 String[] var12 = var8.split(",");
                                 if (var12.length != 2) {
                                    throw new IllegalArgumentException("plot columns");
                                 }

                                 var26.add(new WarLedger.Parcel(Integer.parseInt(var12[0]), Integer.parseInt(var12[1])));
                              }
                           }

                           WarLedger.Terms var28 = new WarLedger.Terms(
                              WarLedger.Term.valueOf(var5[4]),
                              id(var5[5]),
                              id(var5[6]),
                              var5[8].equals("-") ? null : new BigInteger(var5[8]),
                              var5[9].equals("-") ? null : var5[9],
                              var26,
                              optional(var5[11])
                           );
                           WarLedger.Offer var30 = new WarLedger.Offer(id(var5[1]), id(var5[2]), id(var5[3]), var28, tick(var5[7]), flag(var5[12]));
                           put(var1.offers, var30.id, var30);
                           continue;
                        }
                        break;
                     case 87:
                        if (var6.equals("W")) {
                           if (var5.length != 16) {
                              throw new IllegalArgumentException("war columns");
                           }

                           WarLedger.Campaign var7 = new WarLedger.Campaign(
                              id(var5[1]),
                              new DiplomacyLedger.Pair(id(var5[2]), id(var5[3])),
                              tick(var5[4]),
                              tick(var5[5]),
                              Integer.parseInt(var5[6]),
                              flag(var5[7]),
                              flag(var5[8]),
                              flag(var5[9]),
                              flag(var5[10]),
                              WarLedger.State.valueOf(var5[11]),
                              WarLedger.End.valueOf(var5[12]),
                              var5[13].equals("-1") ? -1L : tick(var5[13]),
                              optional(var5[14]),
                              optional(var5[15])
                           );
                           validate(var7);
                           put(var1.campaigns, var7.id, var7);
                           continue;
                        }
                  }

                  throw new IllegalArgumentException("unknown record");
               }

               HashSet var14 = new HashSet();

               for (WarLedger.Campaign var15 : var1.campaigns.values()) {
                  if (var15.state != WarLedger.State.ENDED && !var14.add(var15.pair)) {
                     throw new IllegalArgumentException("concurrent generation");
                  }

                  if (var15.acceptedOffer != null) {
                     WarLedger.Offer var23 = var1.offers.get(var15.acceptedOffer);
                     if (var23 == null || !var23.war.equals(var15.id)) {
                        throw new IllegalArgumentException("missing accepted terms");
                     }
                  }
               }

               for (WarLedger.Offer var16 : var1.offers.values()) {
                  WarLedger.Campaign var24 = var1.campaigns.get(var16.war);
                  if (var24 == null || !var24.includes(var16.proposer) || !validTerms(var24, var16.terms)) {
                     throw new IllegalArgumentException("offer participants");
                  }
               }

               for (WarLedger.Event var17 : var1.events) {
                  if (!var1.campaigns.containsKey(var17.war)) {
                     throw new IllegalArgumentException("event missing campaign");
                  }
               }

               for (WarLedger.Occupation var18 : var1.occupations.values()) {
                  WarLedger.Campaign var25 = var1.campaigns.get(var18.war);
                  if (var25 == null
                     || !var25.includes(var18.defender)
                     || !var25.includes(var18.occupier)
                     || var18.defender.equals(var18.occupier)
                     || var18.since < var25.declaredAt) {
                     throw new IllegalArgumentException("occupation participants");
                  }
               }

               return var1;
            } catch (IllegalArgumentException var13) {
               throw new IOException("无效战争账本", var13);
            }
         } else {
            throw new IOException("战争账本标识无效");
         }
      }
   }

   private static void validate(WarLedger.Campaign var0) {
      if (var0.lastIncident < var0.declaredAt
         || var0.score < -100
         || var0.score > 100
         || var0.winner != null && !var0.includes(var0.winner)
         || var0.state == WarLedger.State.ACTIVE
            && (var0.end != WarLedger.End.NONE || var0.acceptedOffer != null || var0.endedAt != -1L || var0.winner != null || Math.abs(var0.score) == 100)
         || var0.state == WarLedger.State.FINALIZING
            && (var0.acceptedOffer == null || var0.endedAt != -1L || var0.end != WarLedger.End.AGREEMENT && var0.end != WarLedger.End.SURRENDER)
         || var0.state == WarLedger.State.ENDED && (var0.end == WarLedger.End.NONE || var0.endedAt < var0.lastIncident)
         || (var0.end == WarLedger.End.SCORE || var0.end == WarLedger.End.CORE || var0.end == WarLedger.End.ALL_CLAIMS || var0.end == WarLedger.End.SURRENDER)
            && var0.winner == null) {
         throw new IllegalArgumentException("campaign");
      }
   }

   private static boolean dimension(String var0) {
      return var0 != null && var0.matches("[a-z0-9_.-]{1,64}:[a-z0-9_./-]{1,128}");
   }

   private static boolean validTerms(WarLedger.Campaign var0, WarLedger.Terms var1) {
      return var1 != null && var0.includes(var1.from) && var0.includes(var1.to);
   }

   private static <K, V> void put(Map<K, V> var0, K var1, V var2) {
      if (var0.putIfAbsent(var1, var2) != null) {
         throw new IllegalArgumentException("duplicate");
      }
   }

   private static UUID id(String var0) {
      return UUID.fromString(var0);
   }

   private static UUID optional(String var0) {
      return var0.equals("-") ? null : id(var0);
   }

   private static String encode(Object var0) {
      return var0 == null ? "-" : var0.toString();
   }

   private static long tick(String var0) {
      long var1 = Long.parseLong(var0);
      if (var1 < 0L) {
         throw new IllegalArgumentException("clock");
      } else {
         return var1;
      }
   }

   private static boolean flag(String var0) {
      boolean var10000;
      switch (var0.hashCode()) {
         case 48:
            if (!var0.equals("0")) {
               throw new IllegalArgumentException("flag");
            }

            var10000 = false;
            break;
         case 49:
            if (var0.equals("1")) {
               var10000 = true;
               break;
            }

            throw new IllegalArgumentException("flag");
         default:
            throw new IllegalArgumentException("flag");
      }

      return var10000;
   }

   private static int bit(boolean var0) {
      return var0 ? 1 : 0;
   }

   private void change(Consumer<WarLedger> var1) throws IOException {
      WarLedger var2 = new WarLedger(this);
      var1.accept(var2);
      var2.save();
      this.campaigns = var2.campaigns;
      this.offers = var2.offers;
      this.events = var2.events;
      this.occupations = var2.occupations;
   }

   private void save() throws IOException {
      ArrayList var1 = new ArrayList();
      var1.add("societybots-wars-v1");
      this.campaigns
         .values()
         .forEach(
            var1x -> var1.add(
               String.join(
                  "\t",
                  "W",
                  var1x.id.toString(),
                  var1x.pair.a().toString(),
                  var1x.pair.b().toString(),
                  Long.toString(var1x.declaredAt),
                  Long.toString(var1x.lastIncident),
                  Integer.toString(var1x.score),
                  Integer.toString(bit(var1x.coreLostA)),
                  Integer.toString(bit(var1x.coreLostB)),
                  Integer.toString(bit(var1x.allClaimsLostA)),
                  Integer.toString(bit(var1x.allClaimsLostB)),
                  var1x.state.name(),
                  var1x.end.name(),
                  Long.toString(var1x.endedAt),
                  encode(var1x.winner),
                  encode(var1x.acceptedOffer)
               )
            )
         );
      this.offers
         .values()
         .forEach(
            var1x -> var1.add(
               String.join(
                  "\t",
                  "P",
                  var1x.id.toString(),
                  var1x.war.toString(),
                  var1x.proposer.toString(),
                  var1x.terms.kind.name(),
                  var1x.terms.from.toString(),
                  var1x.terms.to.toString(),
                  Long.toString(var1x.expires),
                  encode(var1x.terms.amount),
                  encode(var1x.terms.dimension),
                  var1x.terms.parcels.isEmpty() ? "-" : String.join(";", var1x.terms.parcels.stream().map(var0x -> var0x.x + "," + var0x.z).toList()),
                  encode(var1x.terms.seat),
                  Integer.toString(bit(var1x.surrender))
               )
            )
         );
      this.events.forEach(var1x -> var1.add("I\t" + var1x.war + "\t" + var1x.id));
      this.occupations
         .values()
         .forEach(
            var1x -> var1.add(
               String.join(
                  "\t",
                  "O",
                  var1x.war.toString(),
                  var1x.dimension,
                  Integer.toString(var1x.parcel.x),
                  Integer.toString(var1x.parcel.z),
                  var1x.owner.toString(),
                  var1x.defender.toString(),
                  var1x.occupier.toString(),
                  Long.toString(var1x.since)
               )
            )
         );
      Path var2 = this.path.toAbsolutePath();
      Path var3 = Files.createTempFile(var2.getParent(), "war-", ".tmp");

      try {
         Files.write(var3, var1);
         if (Files.size(var3) > 8000000L) {
            throw new IOException("战争账本超限");
         }

         try (FileChannel var6 = FileChannel.open(var3, StandardOpenOption.WRITE)) {
            var6.force(true);
         }

         Files.move(var3, var2, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
      } finally {
         Files.deleteIfExists(var3);
      }
   }

   public Optional<WarLedger.Campaign> get(UUID var1) {
      return Optional.ofNullable(this.campaigns.get(var1));
   }

   public Optional<WarLedger.Offer> getOffer(UUID var1) {
      return Optional.ofNullable(this.offers.get(var1));
   }

   public List<WarLedger.Campaign> active() {
      return this.campaigns.values().stream().filter(var0 -> var0.state == WarLedger.State.ACTIVE).toList();
   }

   public List<WarLedger.Campaign> finalizing() {
      return this.campaigns.values().stream().filter(var0 -> var0.state == WarLedger.State.FINALIZING).toList();
   }

   public List<WarLedger.Offer> pending(UUID var1, long var2) {
      WarLedger.Campaign var4 = this.campaigns.get(var1);
      return var4 != null && var4.state == WarLedger.State.ACTIVE
         ? this.offers.values().stream().filter(var3 -> var3.war.equals(var1) && var3.expires > var2).toList()
         : List.of();
   }

   public boolean hasIncident(UUID var1, UUID var2) {
      return var1 != null && var2 != null && this.events.contains(new WarLedger.Event(var1, var2));
   }

   public boolean ensure(UUID var1, UUID var2, UUID var3, long var4) throws IOException {
      if (var1 != null && var2 != null && var3 != null && !var2.equals(var3) && var4 >= 0L) {
         DiplomacyLedger.Pair var6 = new DiplomacyLedger.Pair(var2, var3);
         WarLedger.Campaign var7 = this.campaigns.get(var1);
         if (var7 == null) {
            if (this.campaigns.values().stream().anyMatch(var1x -> var1x.state != WarLedger.State.ENDED && var1x.pair.equals(var6))) {
               return false;
            } else {
               this.change(
                  var4x -> var4x.campaigns
                     .put(
                        var1,
                        new WarLedger.Campaign(
                           var1, var6, var4, var4, 0, false, false, false, false, WarLedger.State.ACTIVE, WarLedger.End.NONE, -1L, null, null
                        )
                     )
               );
               return true;
            }
         } else {
            return var7.declaredAt == var4 && var7.pair.equals(var6);
         }
      } else {
         return false;
      }
   }

   public boolean incident(UUID var1, UUID var2, UUID var3, WarLedger.Incident var4, int var5, long var6, boolean var8) throws IOException {
      return var4 != WarLedger.Incident.CAPTURE_CLAIM && var4 != WarLedger.Incident.OCCUPY_HUMAN
         ? this.applyIncident(var1, var2, var3, var4, var5, var6, false, var8, null)
         : false;
   }

   public boolean claimCaptured(UUID var1, UUID var2, UUID var3, long var4, boolean var6, boolean var7) throws IOException {
      return this.applyIncident(var1, var2, var3, WarLedger.Incident.CAPTURE_CLAIM, WarLedger.Incident.CAPTURE_CLAIM.maxPoints, var4, var6, var7, null);
   }

   private boolean applyIncident(
      UUID var1, UUID var2, UUID var3, WarLedger.Incident var4, int var5, long var6, boolean var8, boolean var9, Consumer<WarLedger> var10
   ) throws IOException {
      WarLedger.Campaign var11 = this.campaigns.get(var1);
      if (var11 != null
         && var11.state == WarLedger.State.ACTIVE
         && var2 != null
         && var11.includes(var3)
         && var4 != null
         && var5 > 0
         && var5 <= var4.maxPoints
         && var6 >= var11.lastIncident
         && !this.events.contains(new WarLedger.Event(var1, var2))) {
         boolean var12 = var11.pair.a().equals(var3);
         if (var4 != WarLedger.Incident.CORE || (var12 ? !var11.coreLostB : !var11.coreLostA)) {
            boolean var13 = var11.coreLostA || var4 == WarLedger.Incident.CORE && !var12;
            boolean var14 = var11.coreLostB || var4 == WarLedger.Incident.CORE && var12;
            int var15 = Math.max(-100, Math.min(100, var11.score + (var12 ? var5 : -var5)));
            boolean var16 = (var4 != WarLedger.Incident.CAPTURE_CLAIM || !var12) && var11.allClaimsLostA || var8 && !var12;
            boolean var17 = (var4 != WarLedger.Incident.CAPTURE_CLAIM || var12) && var11.allClaimsLostB || var8 && var12;
            WarLedger.End var18 = Math.abs(var15) == 100
               ? WarLedger.End.SCORE
               : (
                  !var9 || (var12 ? !var14 : !var13)
                     ? (!var9 || (var12 ? !var17 : !var16) ? WarLedger.End.NONE : WarLedger.End.ALL_CLAIMS)
                     : WarLedger.End.CORE
               );
            WarLedger.Campaign var19 = new WarLedger.Campaign(
               var11.id,
               var11.pair,
               var11.declaredAt,
               var6,
               var15,
               var13,
               var14,
               var16,
               var17,
               var18 == WarLedger.End.NONE ? WarLedger.State.ACTIVE : WarLedger.State.ENDED,
               var18,
               var18 == WarLedger.End.NONE ? -1L : var6,
               var18 == WarLedger.End.SCORE ? (var15 > 0 ? var11.pair.a() : var11.pair.b()) : (var18 != WarLedger.End.NONE ? var3 : null),
               null
            );
            this.change(var4x -> {
               var4x.events.add(new WarLedger.Event(var1, var2));
               var4x.campaigns.put(var1, var19);
               if (var19.state == WarLedger.State.ENDED) {
                  var4x.removeUnsigned(var1);
               }

               if (var10 != null) {
                  var10.accept(var4x);
               }
            });
            return true;
         } else {
            return false;
         }
      } else {
         return false;
      }
   }

   public Optional<WarLedger.Occupation> occupation(String var1, int var2, int var3) {
      if (dimension(var1) && Math.abs((long)var2) <= 1875000L && Math.abs((long)var3) <= 1875000L) {
         WarLedger.Occupation var4 = this.occupations.get(new WarLedger.Plot(var1, new WarLedger.Parcel(var2, var3)));
         return var4 != null && this.campaigns.get(var4.war).state == WarLedger.State.ACTIVE ? Optional.of(var4) : Optional.empty();
      } else {
         return Optional.empty();
      }
   }

   public List<WarLedger.Occupation> occupationsOf(UUID var1) {
      return var1 == null
         ? List.of()
         : this.occupations.values().stream().filter(var2 -> var1.equals(var2.owner) && this.campaigns.get(var2.war).state == WarLedger.State.ACTIVE).toList();
   }

   public boolean occupyHuman(UUID var1, UUID var2, UUID var3, UUID var4, String var5, WarLedger.Parcel var6, long var7) throws IOException {
      WarLedger.Campaign var9 = this.campaigns.get(var1);
      if (var9 != null
         && var9.includes(var3)
         && var4 != null
         && !var4.equals(var3)
         && var6 != null
         && dimension(var5)
         && !this.occupation(var5, var6.x, var6.z).isPresent()) {
         WarLedger.Occupation var10 = new WarLedger.Occupation(var1, var5, var6, var4, var9.opponent(var3), var3, var7);
         return this.applyIncident(
            var1,
            var2,
            var3,
            WarLedger.Incident.OCCUPY_HUMAN,
            WarLedger.Incident.OCCUPY_HUMAN.maxPoints,
            var7,
            false,
            false,
            var3x -> var3x.occupations.put(new WarLedger.Plot(var5, var6), var10)
         );
      } else {
         return false;
      }
   }

   public boolean liberateHuman(UUID var1, UUID var2, UUID var3, String var4, WarLedger.Parcel var5, long var6) throws IOException {
      if (var5 == null) {
         return false;
      } else {
         WarLedger.Campaign var8 = this.campaigns.get(var1);
         WarLedger.Occupation var9 = this.occupation(var4, var5.x, var5.z).orElse(null);
         if (var8 != null && var9 != null && var6 >= var8.lastIncident && var9.war.equals(var1) && var9.defender.equals(var2) && var9.owner.equals(var3)) {
            this.change(
               var6x -> {
                  var6x.occupations.remove(new WarLedger.Plot(var4, var5));
                  var6x.campaigns
                     .put(
                        var1,
                        new WarLedger.Campaign(
                           var8.id,
                           var8.pair,
                           var8.declaredAt,
                           var6,
                           var8.score,
                           var8.coreLostA,
                           var8.coreLostB,
                           var8.allClaimsLostA,
                           var8.allClaimsLostB,
                           var8.state,
                           var8.end,
                           var8.endedAt,
                           var8.winner,
                           var8.acceptedOffer
                        )
                     );
               }
            );
            return true;
         } else {
            return false;
         }
      }
   }

   public boolean decisiveNoPower(UUID var1, UUID var2, long var3) throws IOException {
      WarLedger.Campaign var5 = this.campaigns.get(var1);
      if (var5 != null && var5.state == WarLedger.State.ACTIVE && var5.includes(var2) && var3 >= var5.lastIncident) {
         boolean var6 = var5.pair.a().equals(var2);
         WarLedger.End var7 = (var6 ? !var5.coreLostA : !var5.coreLostB)
            ? ((var6 ? !var5.allClaimsLostA : !var5.allClaimsLostB) ? WarLedger.End.NONE : WarLedger.End.ALL_CLAIMS)
            : WarLedger.End.CORE;
         if (var7 == WarLedger.End.NONE) {
            return false;
         } else {
            this.change(var6x -> {
               var6x.campaigns.put(var1, ended(var5, var7, var3, var5.opponent(var2)));
               var6x.removeUnsigned(var1);
            });
            return true;
         }
      } else {
         return false;
      }
   }

   public boolean touchCombat(UUID var1, long var2) throws IOException {
      WarLedger.Campaign var4 = this.campaigns.get(var1);
      if (var4 == null || var4.state != WarLedger.State.ACTIVE || var2 < var4.lastIncident) {
         return false;
      } else if (var2 == var4.lastIncident) {
         return true;
      } else {
         this.change(
            var4x -> var4x.campaigns
               .put(
                  var1,
                  new WarLedger.Campaign(
                     var4.id,
                     var4.pair,
                     var4.declaredAt,
                     var2,
                     var4.score,
                     var4.coreLostA,
                     var4.coreLostB,
                     var4.allClaimsLostA,
                     var4.allClaimsLostB,
                     var4.state,
                     var4.end,
                     var4.endedAt,
                     var4.winner,
                     var4.acceptedOffer
                  )
               )
         );
         return true;
      }
   }

   public List<WarLedger.Campaign> expireIdle(long var1, long var3) throws IOException {
      if (var3 > 0L && var1 >= 0L) {
         List<WarLedger.Campaign> var5 = this.active()
            .stream()
            .filter(var4 -> var1 >= var4.lastIncident && var1 - var4.lastIncident >= var3)
            .map(var2 -> ended(var2, WarLedger.End.IDLE, var1, null))
            .toList();
         if (!var5.isEmpty()) {
            this.change(var1x -> var5.forEach(var1xx -> {
               var1x.campaigns.put(var1xx.id, var1xx);
               var1x.removeUnsigned(var1xx.id);
            }));
         }

         return var5;
      } else {
         return List.of();
      }
   }

   public boolean closeWhite(UUID var1, WarLedger.End var2, long var3) throws IOException {
      WarLedger.Campaign var5 = this.campaigns.get(var1);
      if (var5 != null
         && var5.state == WarLedger.State.ACTIVE
         && var3 >= var5.lastIncident
         && (var2 == WarLedger.End.TRUCE || var2 == WarLedger.End.LOST_AUTHORITY)) {
         this.change(var5x -> {
            var5x.campaigns.put(var1, ended(var5, var2, var3, null));
            var5x.removeUnsigned(var1);
         });
         return true;
      } else {
         return false;
      }
   }

   public Optional<WarLedger.Offer> propose(UUID var1, UUID var2, WarLedger.Terms var3, long var4) throws IOException {
      return this.propose(var1, var2, var3, var4, false);
   }

   public Optional<WarLedger.Offer> propose(UUID var1, UUID var2, WarLedger.Terms var3, long var4, boolean var6) throws IOException {
      WarLedger.Campaign var7 = this.campaigns.get(var1);
      if (var7 != null
         && var7.state == WarLedger.State.ACTIVE
         && var4 >= var7.lastIncident
         && var7.includes(var2)
         && validTerms(var7, var3)
         && (!var6 || var3.from.equals(var2))) {
         WarLedger.Offer var8 = new WarLedger.Offer(UUID.randomUUID(), var1, var2, var3, Math.addExact(var4, 24000L), var6);
         if (this.pending(var1, var4).stream().anyMatch(var1x -> var1x.proposer.equals(var2))) {
            return Optional.empty();
         } else {
            this.change(var3x -> {
               var3x.offers.values().removeIf(var3xx -> var3xx.expires <= var4 && !var3xx.id.equals(var3x.campaigns.get(var3xx.war).acceptedOffer));
               var3x.offers.put(var8.id, var8);
            });
            return Optional.of(var8);
         }
      } else {
         return Optional.empty();
      }
   }

   public boolean reject(UUID var1, UUID var2, UUID var3, long var4) throws IOException {
      WarLedger.Campaign var6 = this.campaigns.get(var1);
      WarLedger.Offer var7 = this.offers.get(var2);
      if (var6 != null && var7 != null && var6.state == WarLedger.State.ACTIVE && var7.war.equals(var1) && var7.expires > var4 && var6.includes(var3)) {
         this.change(var1x -> var1x.offers.remove(var2));
         return true;
      } else {
         return false;
      }
   }

   public boolean accept(UUID var1, UUID var2, UUID var3, long var4) throws IOException {
      WarLedger.Campaign var6 = this.campaigns.get(var1);
      WarLedger.Offer var7 = this.offers.get(var2);
      if (var6 != null
         && var7 != null
         && var6.state == WarLedger.State.ACTIVE
         && var7.war.equals(var1)
         && var7.expires > var4
         && var4 >= var6.lastIncident
         && Objects.equals(var6.opponent(var7.proposer), var3)) {
         WarLedger.End var8 = var7.surrender ? WarLedger.End.SURRENDER : WarLedger.End.AGREEMENT;
         this.change(
            var4x -> {
               var4x.campaigns
                  .put(
                     var1,
                     new WarLedger.Campaign(
                        var6.id,
                        var6.pair,
                        var6.declaredAt,
                        var6.lastIncident,
                        var6.score,
                        var6.coreLostA,
                        var6.coreLostB,
                        var6.allClaimsLostA,
                        var6.allClaimsLostB,
                        WarLedger.State.FINALIZING,
                        var8,
                        -1L,
                        var7.surrender ? var6.opponent(var7.proposer) : null,
                        var7.id
                     )
                  );
               var4x.offers.values().removeIf(var2xx -> var2xx.war.equals(var1) && !var2xx.id.equals(var7.id));
            }
         );
         return true;
      } else {
         return false;
      }
   }

   public boolean finish(UUID var1, UUID var2, long var3) throws IOException {
      WarLedger.Campaign var5 = this.campaigns.get(var1);
      if (var5 != null && var5.state == WarLedger.State.FINALIZING && Objects.equals(var5.acceptedOffer, var2) && var3 >= var5.lastIncident) {
         this.change(var4 -> var4.campaigns.put(var1, ended(var5, var5.end, var3, var5.winner)));
         return true;
      } else {
         return false;
      }
   }

   private void removeUnsigned(UUID var1) {
      this.offers.values().removeIf(var2 -> var2.war.equals(var1) && !var2.id.equals(this.campaigns.get(var1).acceptedOffer));
   }

   private static WarLedger.Campaign ended(WarLedger.Campaign var0, WarLedger.End var1, long var2, UUID var4) {
      return new WarLedger.Campaign(
         var0.id,
         var0.pair,
         var0.declaredAt,
         var0.lastIncident,
         var0.score,
         var0.coreLostA,
         var0.coreLostB,
         var0.allClaimsLostA,
         var0.allClaimsLostB,
         WarLedger.State.ENDED,
         var1,
         var2,
         var4,
         var0.acceptedOffer
      );
   }

   public record Campaign(
      UUID id,
      DiplomacyLedger.Pair pair,
      long declaredAt,
      long lastIncident,
      int score,
      boolean coreLostA,
      boolean coreLostB,
      boolean allClaimsLostA,
      boolean allClaimsLostB,
      WarLedger.State state,
      WarLedger.End end,
      long endedAt,
      UUID winner,
      UUID acceptedOffer
   ) {
      public boolean includes(UUID var1) {
         return this.pair.a().equals(var1) || this.pair.b().equals(var1);
      }

      public UUID opponent(UUID var1) {
         return this.pair.a().equals(var1) ? this.pair.b() : (this.pair.b().equals(var1) ? this.pair.a() : null);
      }

      public int scoreFor(UUID var1) {
         return this.pair.a().equals(var1) ? this.score : (this.pair.b().equals(var1) ? -this.score : 0);
      }
   }

   public static enum End {
      NONE,
      AGREEMENT,
      SURRENDER,
      SCORE,
      CORE,
      ALL_CLAIMS,
      IDLE,
      TRUCE,
      LOST_AUTHORITY;
   }

   private record Event(UUID war, UUID id) {
   }

   public static enum Incident {
      DEATH(10),
      CAPTURE(12),
      BREACH(5),
      CAPTURE_CLAIM(20),
      OCCUPY_HUMAN(25),
      CORE(40);

      public final int maxPoints;

      private Incident(int var3) {
         this.maxPoints = var3;
      }
   }

   public record Occupation(UUID war, String dimension, WarLedger.Parcel parcel, UUID owner, UUID defender, UUID occupier, long since) {
   }

   public record Offer(UUID id, UUID war, UUID proposer, WarLedger.Terms terms, long expires, boolean surrender) {
      public String operation() {
         return "societybots-war-settlement-v1:" + this.war + ":" + this.id;
      }
   }

   public record Parcel(int x, int z) {
      public Parcel(int x, int z) {
         if (Math.abs((long)x) <= 1875000L && Math.abs((long)z) <= 1875000L) {
            this.x = x;
            this.z = z;
         } else {
            throw new IllegalArgumentException("plot");
         }
      }
   }

   private record Plot(String dimension, WarLedger.Parcel parcel) {
   }

   public static enum State {
      ACTIVE,
      FINALIZING,
      ENDED;
   }

   public static enum Term {
      WHITE,
      REPARATION,
      FIEF,
      PLEDGE,
      CROWN;
   }

   public record Terms(WarLedger.Term kind, UUID from, UUID to, BigInteger amount, String dimension, List<WarLedger.Parcel> parcels, UUID seat) {
      public Terms(WarLedger.Term kind, UUID from, UUID to, BigInteger amount, String dimension, List<WarLedger.Parcel> parcels, UUID seat) {
         Objects.requireNonNull(kind);
         Objects.requireNonNull(from);
         Objects.requireNonNull(to);
         parcels = List.copyOf(parcels);
         if (!from.equals(to)
            && parcels.size() <= 64
            && new HashSet(parcels).size() == parcels.size()
            && kind == WarLedger.Term.FIEF == (dimension != null && !parcels.isEmpty())
            && (kind == WarLedger.Term.FIEF || dimension == null && parcels.isEmpty())
            && (dimension == null || dimension.matches("[a-z0-9_.-]{1,64}:[a-z0-9_./-]{1,128}"))
            && kind == WarLedger.Term.CROWN == (seat != null)
            && kind == WarLedger.Term.REPARATION == (amount != null)
            && (amount == null || amount.signum() > 0 && amount.compareTo(BigInteger.valueOf(1000000000L)) <= 0)) {
            this.amount = amount;
            this.dimension = dimension;
            this.from = from;
            this.kind = kind;
            this.parcels = parcels;
            this.seat = seat;
            this.to = to;
         } else {
            throw new IllegalArgumentException("settlement terms");
         }
      }

      public static WarLedger.Terms white(UUID var0, UUID var1) {
         return new WarLedger.Terms(WarLedger.Term.WHITE, var0, var1, null, null, List.of(), null);
      }
   }
}
