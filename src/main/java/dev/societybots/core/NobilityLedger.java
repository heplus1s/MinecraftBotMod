package dev.societybots.core;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.function.Consumer;

public final class NobilityLedger {
   private static final String HEADER = "societybots-nobility-v1";
   public static final long LIFETIME = 24000L;
   private final Path path;
   private Set<UUID> lords = new LinkedHashSet<>();
   private Map<UUID, NobilityLedger.Crown> crowns = new LinkedHashMap<>();
   private Map<UUID, NobilityLedger.Offer> offers = new LinkedHashMap<>();
   private Map<UUID, NobilityLedger.Evidence> evidence = new LinkedHashMap<>();
   private Map<UUID, NobilityLedger.War> victories = new LinkedHashMap<>();

   private NobilityLedger(Path var1) {
      this.path = var1;
   }

   private NobilityLedger(NobilityLedger var1) {
      this(var1.path);
      this.lords.addAll(var1.lords);
      this.crowns.putAll(var1.crowns);
      this.offers.putAll(var1.offers);
      this.evidence.putAll(var1.evidence);
      this.victories.putAll(var1.victories);
   }

   public static NobilityLedger read(Path var0) throws IOException {
      NobilityLedger var1 = new NobilityLedger(var0);
      if (Files.notExists(var0)) {
         return var1;
      } else if (Files.size(var0) > 2000000L) {
         throw new IOException("nobility ledger too large");
      } else {
         List<String> var2 = Files.readAllLines(var0);
         if (!var2.isEmpty() && "societybots-nobility-v1".equals(var2.get(0))) {
            try {
               for (String var3 : var2.subList(1, var2.size())) {
                  if (!var3.isBlank()) {
                     String[] var5 = var3.split("\\t", -1);
                     String var6;
                     switch ((var6 = var5[0]).hashCode()) {
                        case 67:
                           if (var6.equals("C")) {
                              if (var5.length != 4) {
                                 throw new IllegalArgumentException("crown");
                              }

                              UUID var13 = id(var5[1]);
                              UUID var8 = id(var5[2]);
                              UUID var9 = optional(var5[3]);
                              if (!var8.equals(var9) && !var1.crowns.values().stream().anyMatch(var1x -> var1x.king.equals(var8))) {
                                 put(var1.crowns, var13, new NobilityLedger.Crown(var13, var8, var9));
                                 continue;
                              }

                              throw new IllegalArgumentException("duplicate incumbent");
                           }
                           break;
                        case 69:
                           if (var6.equals("E")) {
                              if (var5.length != 5) {
                                 throw new IllegalArgumentException("evidence");
                              }

                              UUID var12 = id(var5[1]);
                              put(var1.evidence, var12, new NobilityLedger.Evidence(sentinel(var5[2]), sentinel(var5[3]), sentinel(var5[4])));
                              continue;
                           }
                           break;
                        case 76:
                           if (var6.equals("L")) {
                              if (var5.length == 2 && var1.lords.add(id(var5[1]))) {
                                 continue;
                              }

                              throw new IllegalArgumentException("lord");
                           }
                           break;
                        case 80:
                           if (var6.equals("P")) {
                              if (var5.length != 9) {
                                 throw new IllegalArgumentException("offer");
                              }

                              NobilityLedger.Offer var11 = new NobilityLedger.Offer(
                                 id(var5[1]),
                                 NobilityLedger.Kind.valueOf(var5[2]),
                                 id(var5[3]),
                                 optional(var5[4]),
                                 optional(var5[5]),
                                 optional(var5[6]),
                                 optional(var5[7]),
                                 tick(var5[8])
                              );
                              requireOffer(var11);
                              put(var1.offers, var11.id, var11);
                              continue;
                           }
                           break;
                        case 87:
                           if (var6.equals("W")) {
                              if (var5.length != 6) {
                                 throw new IllegalArgumentException("war");
                              }

                              NobilityLedger.War var7 = new NobilityLedger.War(id(var5[1]), id(var5[2]), id(var5[3]), tick(var5[4]), sentinel(var5[5]));
                              if (!var7.victor.equals(var7.defeated) && (var7.peace < 0L || var7.peace >= var7.won)) {
                                 put(var1.victories, var7.seat, var7);
                                 continue;
                              }

                              throw new IllegalArgumentException("war evidence");
                           }
                     }

                     throw new IllegalArgumentException("unknown row");
                  }
               }

               return var1;
            } catch (IllegalArgumentException var10) {
               throw new IOException("invalid nobility ledger", var10);
            }
         } else {
            throw new IOException("invalid nobility ledger header");
         }
      }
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

   private static String value(UUID var0) {
      return var0 == null ? "-" : var0.toString();
   }

   private static long tick(String var0) {
      long var1 = Long.parseLong(var0);
      if (var1 < 0L) {
         throw new IllegalArgumentException("negative clock");
      } else {
         return var1;
      }
   }

   private static long sentinel(String var0) {
      return var0.equals("-1") ? -1L : tick(var0);
   }

   private static void requireOffer(NobilityLedger.Offer var0) {
      if (!var0.from.equals(var0.to) && (var0.other == null || !var0.other.equals(var0.seat))) {
         boolean var1 = switch (var0.kind) {
            case LORD -> var0.seat == null
               && var0.other == null
               && (var0.via == null || var0.to != null && !var0.from.equals(var0.via) && !var0.to.equals(var0.via));
            case KING -> var0.to == null && var0.seat == null && var0.other == null && var0.via == null;
            case TRANSFER, WAR -> var0.to != null && var0.seat != null && var0.other == null && var0.via == null;
            case SWAP -> var0.to != null && var0.seat != null && var0.other != null && var0.via == null;
         };
         if (!var1) {
            throw new IllegalArgumentException("incomplete offer");
         }
      } else {
         throw new IllegalArgumentException("same principals");
      }
   }

   private void change(Consumer<NobilityLedger> var1) throws IOException {
      NobilityLedger var2 = new NobilityLedger(this);
      var1.accept(var2);
      var2.save();
      this.lords = var2.lords;
      this.crowns = var2.crowns;
      this.offers = var2.offers;
      this.evidence = var2.evidence;
      this.victories = var2.victories;
   }

   private void save() throws IOException {
      ArrayList var1 = new ArrayList();
      var1.add("societybots-nobility-v1");
      this.lords.forEach(var1x -> var1.add("L\t" + var1x));
      this.crowns.values().forEach(var1x -> var1.add("C\t" + var1x.seat + "\t" + var1x.king + "\t" + value(var1x.chancellor)));
      this.offers
         .values()
         .forEach(
            var1x -> var1.add(
               "P\t"
                  + var1x.id
                  + "\t"
                  + var1x.kind
                  + "\t"
                  + var1x.from
                  + "\t"
                  + value(var1x.to)
                  + "\t"
                  + value(var1x.via)
                  + "\t"
                  + value(var1x.seat)
                  + "\t"
                  + value(var1x.other)
                  + "\t"
                  + var1x.expires
            )
         );
      this.evidence.forEach((var1x, var2x) -> var1.add("E\t" + var1x + "\t" + var2x.since + "\t" + var2x.late + "\t" + var2x.seen));
      this.victories
         .values()
         .forEach(var1x -> var1.add("W\t" + var1x.victor + "\t" + var1x.defeated + "\t" + var1x.seat + "\t" + var1x.won + "\t" + var1x.peace));
      Path var2 = this.path.toAbsolutePath();
      Path var3 = Files.createTempFile(var2.getParent(), "nobility-", ".tmp");

      try {
         Files.write(var3, var1, StandardOpenOption.TRUNCATE_EXISTING);
         if (Files.size(var3) > 2000000L) {
            throw new IOException("nobility ledger too large");
         }

         try (FileChannel var6 = FileChannel.open(var3, StandardOpenOption.WRITE)) {
            var6.force(true);
         }

         Files.move(var3, var2, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
      } finally {
         Files.deleteIfExists(var3);
      }
   }

   public NobilityLedger.Rank rank(UUID var1) {
      return this.crown(var1).isPresent() ? NobilityLedger.Rank.KING : (this.lords.contains(var1) ? NobilityLedger.Rank.LORD : NobilityLedger.Rank.FREE);
   }

   public Optional<NobilityLedger.Crown> crown(UUID var1) {
      return this.crowns.values().stream().filter(var1x -> var1x.king.equals(var1)).findFirst();
   }

   public Optional<NobilityLedger.Crown> office(UUID var1) {
      return this.crowns.values().stream().filter(var1x -> var1 != null && var1.equals(var1x.chancellor)).findFirst();
   }

   public Collection<NobilityLedger.Crown> crowns() {
      return List.copyOf(this.crowns.values());
   }

   public Set<UUID> tracked() {
      LinkedHashSet var1 = new LinkedHashSet<>(this.lords);
      var1.addAll(this.evidence.keySet());
      this.offers.values().forEach(var1x -> var1.add(var1x.from));
      return Set.copyOf(var1);
   }

   public List<NobilityLedger.Offer> pending(long var1) {
      return this.offers.values().stream().filter(var2 -> var2.expires > var1).toList();
   }

   public Optional<NobilityLedger.Offer> offer(UUID var1, long var2) {
      NobilityLedger.Offer var4 = this.offers.get(var1);
      return var4 != null && var4.expires > var2 ? Optional.of(var4) : Optional.empty();
   }

   public Optional<NobilityLedger.War> victory(UUID var1, long var2) {
      NobilityLedger.War var4 = this.victories.get(var1);
      return var4 != null && var2 >= var4.won && var2 - var4.won <= 24000L ? Optional.of(var4) : Optional.empty();
   }

   public void observe(UUID var1, boolean var2, boolean var3, boolean var4, long var5) throws IOException {
      this.observeBatch(Map.of(var1, new NobilityLedger.Observation(var2, var3, var4)), var5);
   }

   public void observeBatch(Map<UUID, NobilityLedger.Observation> var1, long var2) throws IOException {
      LinkedHashMap var4 = new LinkedHashMap();

      for (Entry var5 : var1.entrySet()) {
         UUID var7 = (UUID)var5.getKey();
         NobilityLedger.Observation var8 = (NobilityLedger.Observation)var5.getValue();
         NobilityLedger.Evidence var9 = this.evidence.getOrDefault(var7, new NobilityLedger.Evidence(-1L, -1L, -1L));
         NobilityLedger.Evidence var10 = new NobilityLedger.Evidence(
            var8.home ? (var9.since >= 0L && var9.since <= var2 ? var9.since : var2) : -1L, var8.arrears ? var2 : var9.late, var8.active ? var2 : var9.seen
         );
         if (!var9.equals(var10)) {
            var4.put(var7, var10);
         }
      }

      if (!var4.isEmpty()) {
         this.change(var1x -> var1x.evidence.putAll(var4));
      }
   }

   public boolean settled(UUID var1, long var2, long var4) {
      NobilityLedger.Evidence var6 = this.evidence.get(var1);
      return var6 != null && var6.since >= 0L && var2 >= var6.since && var2 - var6.since >= var4;
   }

   public boolean current(UUID var1, long var2, long var4) {
      NobilityLedger.Evidence var6 = this.evidence.get(var1);
      return var6 != null && var6.seen >= 0L && var2 >= var6.seen && var2 - var6.seen <= var4;
   }

   public boolean recentArrears(UUID var1, long var2, long var4) {
      NobilityLedger.Evidence var6 = this.evidence.get(var1);
      return var6 != null && var6.late >= 0L && (var2 < var6.late || var2 - var6.late < var4);
   }

   public boolean open(NobilityLedger.Kind var1, UUID var2, UUID var3, UUID var4, UUID var5, UUID var6, long var7) throws IOException {
      NobilityLedger.Offer var9 = new NobilityLedger.Offer(UUID.randomUUID(), var1, var2, var3, var4, var5, var6, Math.addExact(var7, 24000L));
      requireOffer(var9);
      if (this.pending(var7).size() < 256
         && !this.pending(var7).stream().anyMatch(var3x -> var3x.kind == var1 && var3x.from.equals(var2) && Objects.equals(var3x.to, var3))) {
         this.change(var3x -> {
            var3x.offers.values().removeIf(var2xx -> var2xx.expires <= var7);
            var3x.offers.put(var9.id, var9);
         });
         return true;
      } else {
         return false;
      }
   }

   public boolean remove(NobilityLedger.Offer var1) throws IOException {
      if (!var1.equals(this.offers.get(var1.id))) {
         return false;
      } else {
         this.change(var1x -> var1x.offers.remove(var1.id));
         return true;
      }
   }

   public boolean forward(NobilityLedger.Offer var1) throws IOException {
      if (var1.kind == NobilityLedger.Kind.LORD && var1.via != null && var1.equals(this.offers.get(var1.id))) {
         this.change(var1x -> var1x.offers.put(var1.id, new NobilityLedger.Offer(var1.id, var1.kind, var1.from, var1.to, null, null, null, var1.expires)));
         return true;
      } else {
         return false;
      }
   }

   public boolean grant(UUID var1) throws IOException {
      if (this.rank(var1) != NobilityLedger.Rank.FREE) {
         return false;
      } else {
         this.change(var1x -> {
            var1x.lords.add(var1);
            var1x.offers.values().removeIf(var1xx -> var1xx.kind == NobilityLedger.Kind.LORD && var1xx.from.equals(var1));
         });
         return true;
      }
   }

   /** Coronation grants a permanent title. Vassal thresholds are checked by the court at crowning,
    * and later vassal departures do not revoke or demote the crown. */
   public boolean coronate(NobilityLedger.Offer var1) throws IOException {
      if (var1.kind == NobilityLedger.Kind.KING && var1.equals(this.offers.get(var1.id)) && this.rank(var1.from) == NobilityLedger.Rank.LORD) {
         UUID var2 = UUID.randomUUID();
         this.change(var2x -> {
            var2x.crowns.put(var2, new NobilityLedger.Crown(var2, var1.from, null));
            var2x.offers.remove(var1.id);
         });
         return true;
      } else {
         return false;
      }
   }

   public boolean appoint(NobilityLedger.Crown var1, UUID var2) throws IOException {
      if (var1.equals(this.crowns.get(var1.seat))
         && !var1.king.equals(var2)
         && (var2 == null || !this.office(var2).filter(var1x -> !var1x.seat.equals(var1.seat)).isPresent())
         && !Objects.equals(var1.chancellor, var2)) {
         this.change(var2x -> var2x.crowns.put(var1.seat, new NobilityLedger.Crown(var1.seat, var1.king, var2)));
         return true;
      } else {
         return false;
      }
   }

   /** Clear only the office; crown ownership and permanent rank are unchanged. */
   public boolean retainChancellors(Set<UUID> qualified) throws IOException {
      if(this.crowns.values().stream().noneMatch(c->c.chancellor!=null && !qualified.contains(c.chancellor))) return false;
      this.change(copy->copy.crowns.replaceAll((seat,c)->c.chancellor!=null && !qualified.contains(c.chancellor)
         ? new Crown(seat,c.king,null) : c));
      return true;
   }

   public void recordVictory(UUID var1, NobilityLedger.Crown var2, long var3) throws IOException {
      if (!var2.king.equals(var1) && var2.equals(this.crowns.get(var2.seat))) {
         this.change(var4 -> {
            var4.victories.values().removeIf(var2xx -> var3 - var2xx.won > 24000L);
            var4.victories.put(var2.seat, new NobilityLedger.War(var1, var2.king, var2.seat, var3, -1L));
         });
      }
   }

   public void peace(UUID var1, UUID var2, long var3) throws IOException {
      List<NobilityLedger.War> var5 = this.victories
         .values()
         .stream()
         .filter(
            var4 -> var4.peace < 0L
               && var4.won <= var3
               && var3 - var4.won <= 24000L
               && (var4.victor.equals(var1) && var4.defeated.equals(var2) || var4.victor.equals(var2) && var4.defeated.equals(var1))
         )
         .toList();
      if (!var5.isEmpty()) {
         this.change(
            var3x -> var5.forEach(
               var3xx -> var3x.victories.put(var3xx.seat, new NobilityLedger.War(var3xx.victor, var3xx.defeated, var3xx.seat, var3xx.won, var3))
            )
         );
      }
   }

   public boolean transferSignedSeat(UUID var1, UUID var2, UUID var3) throws IOException {
      NobilityLedger.Crown var4 = this.crowns.get(var1);
      if (var4 == null) {
         return false;
      } else if (var4.king.equals(var3)) {
         return true;
      } else if (var4.king.equals(var2) && this.rank(var3) == NobilityLedger.Rank.LORD) {
         this.change(var2x -> {
            var2x.crowns.put(var1, new NobilityLedger.Crown(var1, var3, null));
            var2x.victories.remove(var1);
            var2x.offers.values().removeIf(var1xx -> var1.equals(var1xx.seat) || var1.equals(var1xx.other));
         });
         return true;
      } else {
         return false;
      }
   }

   public boolean transfer(NobilityLedger.Offer var1, long var2) throws IOException {
      if (var1.equals(this.offers.get(var1.id)) && var1.expires > var2 && var1.seat != null) {
         NobilityLedger.Crown var4 = this.crowns.get(var1.seat);
         NobilityLedger.Crown var5 = this.crowns.get(var1.other);
         if (var4 == null) {
            return false;
         } else {
            boolean var6 = switch (var1.kind) {
               case TRANSFER -> var4.king.equals(var1.from) && this.rank(var1.to) == NobilityLedger.Rank.LORD;
               case SWAP -> var5 != null && var4.king.equals(var1.from) && var5.king.equals(var1.to);
               case WAR -> var4.king.equals(var1.to)
                  && this.rank(var1.from) == NobilityLedger.Rank.LORD
                  && this.victory(var1.seat, var2)
                     .filter(var1x -> var1x.victor.equals(var1.from) && var1x.defeated.equals(var1.to) && var1x.peace >= var1x.won)
                     .isPresent();
               default -> false;
            };
            if (!var6) {
               return false;
            } else {
               this.change(
                  var3 -> {
                     var3.crowns.put(var4.seat, new NobilityLedger.Crown(var4.seat, var1.kind == NobilityLedger.Kind.WAR ? var1.from : var1.to, null));
                     if (var5 != null) {
                        var3.crowns.put(var5.seat, new NobilityLedger.Crown(var5.seat, var1.from, null));
                     }

                     var3.victories.remove(var4.seat);
                     if (var5 != null) {
                        var3.victories.remove(var5.seat);
                     }

                     var3.offers
                        .values()
                        .removeIf(
                           var2xx -> Objects.equals(var2xx.seat, var4.seat)
                              || Objects.equals(var2xx.other, var4.seat)
                              || var5 != null && (Objects.equals(var2xx.seat, var5.seat) || Objects.equals(var2xx.other, var5.seat))
                        );
                  }
               );
               return true;
            }
         }
      } else {
         return false;
      }
   }

   public record Crown(UUID seat, UUID king, UUID chancellor) {
   }

   private record Evidence(long since, long late, long seen) {
   }

   public static enum Kind {
      LORD,
      KING,
      TRANSFER,
      SWAP,
      WAR;
   }

   public record Observation(boolean home, boolean arrears, boolean active) {
   }

   public record Offer(UUID id, NobilityLedger.Kind kind, UUID from, UUID to, UUID via, UUID seat, UUID other, long expires) {
   }

   public static enum Rank {
      FREE("自由人"),
      LORD("领主"),
      KING("国王");

      private final String label;

      private Rank(String var3) {
         this.label = var3;
      }

      public String label() {
         return this.label;
      }
   }

   public record War(UUID victor, UUID defeated, UUID seat, long won, long peace) {
   }
}
