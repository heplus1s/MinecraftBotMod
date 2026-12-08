package dev.societybots.militia;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public final class LightUnitLedger {
   private static final String HEADER = "societybots-light-units-v4";
   private static final String V3 = "societybots-light-units-v3";
   private static final String V2 = "societybots-light-units-v2";
   private static final String LEGACY = "societybots-light-units-v1";
   private static final int MAX = 4096;
   private final Map<UUID, LightUnitLedger.Death> dead = new LinkedHashMap<>();
   private final Set<UUID> unsettled = new LinkedHashSet<>();
   private final Map<UUID, LightUnitLedger.Unit> units = new LinkedHashMap<>();
   private final Path path;

   private LightUnitLedger(Path var1) {
      this.path = var1;
   }

   public static boolean canPromoteToFormal() {
      return false;
   }

   public static UUID payOperation(UUID var0, long var1, int var3) {
      if (var1 > 0L && var3 >= 0) {
         String var4 = "societybots:levy-pay:v1:" + var0 + ":" + var1 + (var3 == 0 ? "" : ":retry:" + var3);
         return UUID.nameUUIDFromBytes(var4.getBytes(StandardCharsets.UTF_8));
      } else {
         throw new IllegalArgumentException("payroll period");
      }
   }

   public static LightUnitLedger read(Path var0) throws IOException {
      LightUnitLedger var1 = new LightUnitLedger(var0);
      if (Files.notExists(var0)) {
         return var1;
      } else if (Files.size(var0) > 64000000L) {
         throw new IOException("oversized light unit ledger");
      } else {
         List<String> var2 = Files.readAllLines(var0);
         if (!var2.isEmpty()
            && (
               "societybots-light-units-v4".equals(var2.get(0))
                  || "societybots-light-units-v3".equals(var2.get(0))
                  || "societybots-light-units-v2".equals(var2.get(0))
                  || "societybots-light-units-v1".equals(var2.get(0))
            )) {
            try {
               for (String var3 : var2.subList(1, var2.size())) {
                  String[] var5 = var3.split("\\t", -1);
                  boolean var6 = "societybots-light-units-v1".equals(var2.get(0));
                  boolean var7 = "societybots-light-units-v4".equals(var2.get(0)) || "societybots-light-units-v3".equals(var2.get(0));
                  if ("societybots-light-units-v4".equals(var2.get(0)) && var5[0].equals("DEAD")) {
                     if (var5.length != 8) {
                        throw new IllegalArgumentException("death columns");
                     }

                     LightUnitLedger.Death var12 = new LightUnitLedger.Death(
                        id(var5[1]),
                        Long.parseLong(var5[2]),
                        var5[3],
                        Integer.parseInt(var5[4]),
                        Integer.parseInt(var5[5]),
                        Integer.parseInt(var5[6]),
                        bool(var5[7])
                     );
                     if (var1.units.containsKey(var12.id()) || var1.dead.putIfAbsent(var12.id(), var12) != null) {
                        throw new IllegalArgumentException("dead identity collision");
                     }

                     if (!var12.bankSettled()) {
                        var1.unsettled.add(var12.id());
                     }
                  } else {
                     if (var5.length != (var7 ? 23 : (var6 ? 13 : 21))) {
                        throw new IllegalArgumentException("columns");
                     }

                     LightUnitLedger.Sale var8 = var5[9].isEmpty()
                        ? null
                        : new LightUnitLedger.Sale(
                           id(var5[9]), id(var5[10]), id(var5[11]), Long.parseLong(var5[12]), !var6 && bool(var5[13]), var7 && bool(var5[22])
                        );
                     if (var8 == null && !(var5[10] + var5[11] + var5[12]).isEmpty()) {
                        throw new IllegalArgumentException("sale columns");
                     }

                     LightUnitRecord var9 = var6
                        ? LightUnitRecord.OWNED
                        : new LightUnitRecord(
                           LightUnitRecord.Status.valueOf(var5[14]),
                           nullable(var5[15]),
                           Long.parseLong(var5[16]),
                           var5[17].isEmpty() ? null : LightUnitRecord.Status.valueOf(var5[17]),
                           nullable(var5[18]),
                           nullable(var5[19]),
                           Long.parseLong(var5[20])
                        );
                     LightUnitLedger.Unit var10 = new LightUnitLedger.Unit(
                        id(var5[0]),
                        nullable(var5[1]),
                        id(var5[2]),
                        LightUnitLedger.Kind.valueOf(var5[3]),
                        Long.parseLong(var5[4]),
                        bool(var5[5]),
                        Integer.parseInt(var5[6]),
                        Long.parseLong(var5[7]),
                        bool(var5[8]),
                        var8,
                        var9,
                        var7 ? LightUnitLedger.Funding.valueOf(var5[21]) : LightUnitLedger.Funding.HOUSEHOLD
                     );
                     if (var1.dead.containsKey(var10.id()) || var1.units.size() >= 4096 || var1.units.putIfAbsent(var10.id(), var10) != null) {
                        throw new IllegalArgumentException("identity collision");
                     }
                  }
               }

               return var1;
            } catch (IllegalArgumentException var11) {
               throw new IOException("invalid light unit ledger", var11);
            }
         } else {
            throw new IOException("light ledger header");
         }
      }
   }

   public LightUnitLedger.Unit get(UUID var1) {
      return this.units.get(var1);
   }

   public List<LightUnitLedger.Unit> entries() {
      return List.copyOf(this.units.values());
   }

   public boolean add(LightUnitLedger.Unit var1) {
      if (this.units.size() >= 4096 || this.dead.containsKey(var1.id()) || this.units.putIfAbsent(var1.id(), var1) != null) {
         return false;
      } else if (this.save()) {
         return true;
      } else {
         this.units.remove(var1.id());
         return false;
      }
   }

   public boolean replace(LightUnitLedger.Unit var1, LightUnitLedger.Unit var2) {
      if (!var1.id().equals(var2.id()) || var1.kind() != var2.kind() || !this.units.replace(var1.id(), var1, var2)) {
         return false;
      } else if (this.save()) {
         return true;
      } else {
         this.units.put(var1.id(), var1);
         return false;
      }
   }

   public boolean cancelNew(LightUnitLedger.Unit var1) {
      if ((var1.owner() != null || var1.campaign().status() == LightUnitRecord.Status.FREE_CIVILIAN)
         && var1.sale() == null
         && var1.nextPeriod() == 0L
         && !var1.listed()
         && this.units.remove(var1.id(), var1)) {
         if (this.save()) {
            return true;
         } else {
            this.units.put(var1.id(), var1);
            return false;
         }
      } else {
         return false;
      }
   }

   public LightUnitLedger.Death death(UUID var1) {
      return this.dead.get(var1);
   }

   public List<UUID> pendingDeaths(int var1) {
      return this.unsettled.stream().limit(var1).toList();
   }

   void deferDeath(UUID var1) {
      if (this.unsettled.remove(var1)) {
         this.unsettled.add(var1);
      }
   }

   public boolean markDead(LightUnitLedger.Unit var1, LightUnitLedger.Death var2) {
      if (var1.id().equals(var2.id()) && !var2.bankSettled() && !this.dead.containsKey(var1.id()) && this.units.remove(var1.id(), var1)) {
         this.dead.put(var2.id(), var2);
         if (this.save()) {
            this.unsettled.add(var2.id());
            return true;
         } else {
            this.dead.remove(var2.id());
            this.units.put(var1.id(), var1);
            return false;
         }
      } else {
         return false;
      }
   }

   public boolean finishBank(LightUnitLedger.Death var1) {
      if (var1.bankSettled()) {
         return true;
      } else {
         LightUnitLedger.Death var2 = new LightUnitLedger.Death(var1.id(), var1.tick(), var1.dimension(), var1.x(), var1.y(), var1.z(), true);
         if (!this.dead.replace(var1.id(), var1, var2)) {
            return false;
         } else if (this.save()) {
            this.unsettled.remove(var1.id());
            return true;
         } else {
            this.dead.put(var1.id(), var1);
            return false;
         }
      }
   }

   private boolean save() {
      Path var1 = null;

      try {
         var1 = Files.createTempFile(this.path.getParent(), "light-units-", ".tmp");
         StringBuilder var2 = new StringBuilder(this.dead.isEmpty() ? "societybots-light-units-v3" : "societybots-light-units-v4").append('\n');

         for (LightUnitLedger.Unit var3 : this.units.values()) {
            LightUnitLedger.Sale var5 = var3.sale();
            var2.append(
                  String.join(
                     "\t",
                     var3.id().toString(),
                     key(var3.owner()),
                     var3.contract().toString(),
                     var3.kind().name(),
                     Long.toString(var3.nextPeriod()),
                     Boolean.toString(var3.pending()),
                     Integer.toString(var3.retry()),
                     Long.toString(var3.retryAt()),
                     Boolean.toString(var3.listed()),
                     var5 == null ? "" : var5.buyer().toString(),
                     var5 == null ? "" : var5.contract().toString(),
                     var5 == null ? "" : var5.operation().toString(),
                     var5 == null ? "" : Long.toString(var5.effectiveTick()),
                     var5 == null ? "" : Boolean.toString(var5.captured()),
                     var3.campaign().status().name(),
                     key(var3.campaign().captor()),
                     Long.toString(var3.campaign().captureUntil()),
                     var3.campaign().departingTo() == null ? "" : var3.campaign().departingTo().name(),
                     key(var3.campaign().debtOwner()),
                     key(var3.campaign().debtContract()),
                     Long.toString(var3.campaign().debtPeriod()),
                     var3.funding().name(),
                     var5 == null ? "" : Boolean.toString(var5.botBuyer())
                  )
               )
               .append('\n');
         }

         for (LightUnitLedger.Death var29 : this.dead.values()) {
            var2.append("DEAD\t")
               .append(var29.id())
               .append('\t')
               .append(var29.tick())
               .append('\t')
               .append(var29.dimension())
               .append('\t')
               .append(var29.x())
               .append('\t')
               .append(var29.y())
               .append('\t')
               .append(var29.z())
               .append('\t')
               .append(var29.bankSettled())
               .append('\n');
         }

         Files.writeString(var1, var2);
         try (FileChannel var33 = FileChannel.open(var1, StandardOpenOption.WRITE)) {
            var33.force(true);
         }

         Files.move(var1, this.path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
         return true;
      } catch (IOException var27) {
      } finally {
         if (var1 != null) {
            try {
               Files.deleteIfExists(var1);
            } catch (IOException var24) {
            }
         }
      }

      return false;
   }

   private static String key(UUID var0) {
      return var0 == null ? "" : var0.toString();
   }

   private static UUID nullable(String var0) {
      return var0.isEmpty() ? null : id(var0);
   }

   private static UUID id(String var0) {
      return UUID.fromString(var0);
   }

   private static boolean bool(String var0) {
      boolean var10000;
      switch (var0.hashCode()) {
         case 3569038:
            if (!var0.equals("true")) {
               throw new IllegalArgumentException("boolean");
            }

            var10000 = true;
            break;
         case 97196323:
            if (var0.equals("false")) {
               var10000 = false;
               break;
            }

            throw new IllegalArgumentException("boolean");
         default:
            throw new IllegalArgumentException("boolean");
      }

      return var10000;
   }

   public record Death(UUID id, long tick, String dimension, int x, int y, int z, boolean bankSettled) {
      public Death(UUID id, long tick, String dimension, int x, int y, int z, boolean bankSettled) {
         Objects.requireNonNull(id);
         if (tick >= 0L && dimension != null && dimension.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) {
            this.bankSettled = bankSettled;
            this.dimension = dimension;
            this.id = id;
            this.tick = tick;
            this.x = x;
            this.y = y;
            this.z = z;
         } else {
            throw new IllegalArgumentException("death record");
         }
      }

      public LightUnitRecord.Status status() {
         return LightUnitRecord.Status.DEAD;
      }
   }

   public static enum Funding {
      HOUSEHOLD,
      PERSONAL_BOT;
   }

   public static enum Kind {
      WORKER,
      SOLDIER;
   }

   public record Sale(UUID buyer, UUID contract, UUID operation, long effectiveTick, boolean captured, boolean botBuyer) {
      public Sale(UUID buyer, UUID contract, UUID operation, long effectiveTick, boolean captured) {
         this(buyer, contract, operation, effectiveTick, captured, false);
      }

      public Sale(UUID buyer, UUID contract, UUID operation, long effectiveTick) {
         this(buyer, contract, operation, effectiveTick, false);
      }

      public Sale(UUID buyer, UUID contract, UUID operation, long effectiveTick, boolean captured, boolean botBuyer) {
         Objects.requireNonNull(buyer);
         Objects.requireNonNull(contract);
         Objects.requireNonNull(operation);
         if (effectiveTick >= 0L && (!captured || !botBuyer)) {
            this.botBuyer = botBuyer;
            this.buyer = buyer;
            this.captured = captured;
            this.contract = contract;
            this.effectiveTick = effectiveTick;
            this.operation = operation;
         } else {
            throw new IllegalArgumentException("effective tick");
         }
      }
   }

   public record Unit(
      UUID id,
      UUID owner,
      UUID contract,
      LightUnitLedger.Kind kind,
      long nextPeriod,
      boolean pending,
      int retry,
      long retryAt,
      boolean listed,
      LightUnitLedger.Sale sale,
      LightUnitRecord campaign,
      LightUnitLedger.Funding funding
   ) {
      public Unit(
         UUID id,
         UUID owner,
         UUID contract,
         LightUnitLedger.Kind kind,
         long nextPeriod,
         boolean pending,
         int retry,
         long retryAt,
         boolean listed,
         LightUnitLedger.Sale sale,
         LightUnitRecord campaign
      ) {
         this(id, owner, contract, kind, nextPeriod, pending, retry, retryAt, listed, sale, campaign, LightUnitLedger.Funding.HOUSEHOLD);
      }

      public Unit(
         UUID id,
         UUID owner,
         UUID contract,
         LightUnitLedger.Kind kind,
         long nextPeriod,
         boolean pending,
         int retry,
         long retryAt,
         boolean listed,
         LightUnitLedger.Sale sale
      ) {
         this(id, owner, contract, kind, nextPeriod, pending, retry, retryAt, listed, sale, LightUnitRecord.OWNED);
      }

      public Unit(
         UUID id,
         UUID owner,
         UUID contract,
         LightUnitLedger.Kind kind,
         long nextPeriod,
         boolean pending,
         int retry,
         long retryAt,
         boolean listed,
         LightUnitLedger.Sale sale,
         LightUnitRecord campaign,
         LightUnitLedger.Funding funding
      ) {
         Objects.requireNonNull(id);
         Objects.requireNonNull(contract);
         Objects.requireNonNull(kind);
         Objects.requireNonNull(campaign);
         Objects.requireNonNull(funding);
         if (campaign.status() != LightUnitRecord.Status.DEAD
            && !id.equals(owner)
            && owner != null == (campaign.status() == LightUnitRecord.Status.OWNED)
            && nextPeriod >= 0L
            && retry >= 0
            && retryAt >= 0L
            && (retry != 0 || retryAt == 0L)
            && (nextPeriod != 0L || !pending && retry == 0 && funding != LightUnitLedger.Funding.PERSONAL_BOT)
            && (owner != null || nextPeriod == 0L && !listed)
            && (campaign.departingTo() == null || sale == null && !pending)
            && (
               sale == null
                  || !pending
                     && retry == 0
                     && (owner == null || listed)
                     && !sale.buyer().equals(owner)
                     && !sale.contract().equals(contract)
                     && sale.captured() == (campaign.status() == LightUnitRecord.Status.CAPTURED)
            )) {
            this.campaign = campaign;
            this.contract = contract;
            this.funding = funding;
            this.id = id;
            this.kind = kind;
            this.listed = listed;
            this.nextPeriod = nextPeriod;
            this.owner = owner;
            this.pending = pending;
            this.retry = retry;
            this.retryAt = retryAt;
            this.sale = sale;
         } else {
            throw new IllegalArgumentException("light unit");
         }
      }

      public boolean due(long var1) {
         return this.nextPeriod > 0L && var1 >= this.nextPeriod;
      }

      public boolean mayTransfer(long var1) {
         return this.owner != null && !this.pending && !this.due(var1) && this.retry == 0 && this.sale == null && this.campaign.departingTo() == null;
      }

      public boolean marketAvailable(long tick) {
         return this.sale == null && this.campaign.departingTo() == null
            && (this.owner == null && this.campaign.status() == LightUnitRecord.Status.FREE_CIVILIAN
                || this.listed && this.mayTransfer(tick));
      }

      public LightUnitLedger.Unit payroll(long var1, boolean var3, int var4, long var5) {
         return new LightUnitLedger.Unit(
            this.id, this.owner, this.contract, this.kind, var1, var3, var4, var5, this.listed, this.sale, this.campaign, this.funding
         );
      }

      public LightUnitLedger.Unit listing(boolean var1) {
         return new LightUnitLedger.Unit(
            this.id, this.owner, this.contract, this.kind, this.nextPeriod, this.pending, this.retry, this.retryAt, var1, null, this.campaign, this.funding
         );
      }

      public LightUnitLedger.Unit stage(LightUnitLedger.Sale var1) {
         return new LightUnitLedger.Unit(
            this.id,
            this.owner,
            this.contract,
            this.kind,
            this.nextPeriod,
            this.pending,
            this.retry,
            this.retryAt,
            this.owner != null,
            var1,
            this.campaign,
            this.funding
         );
      }

      private LightUnitLedger.Unit deliver(long var1) {
         if (this.sale == null) {
            throw new IllegalStateException("no sale");
         } else {
            return new LightUnitLedger.Unit(
               this.id,
               this.sale.buyer(),
               this.sale.contract(),
               this.kind,
               var1,
               false,
               0,
               0L,
               false,
               null,
               this.campaign.change(LightUnitRecord.Status.OWNED, null, 0L),
               this.sale.botBuyer() ? LightUnitLedger.Funding.PERSONAL_BOT : LightUnitLedger.Funding.HOUSEHOLD
            );
         }
      }

      /** A staged sale is still neutral/owned by the seller until the bank confirms payment. */
      public LightUnitLedger.Unit paidDelivery(String receipt, long nextPeriod) {
         return "PAID".equals(receipt) && this.sale != null ? this.deliver(nextPeriod) : null;
      }

      public LightUnitLedger.Unit status(LightUnitRecord var1, UUID var2) {
         if (var2 != null && !var2.equals(this.owner)) throw new IllegalArgumentException("ownership requires paid delivery");
         return new LightUnitLedger.Unit(
            this.id,
            var2,
            this.contract,
            this.kind,
            var2 == null ? 0L : this.nextPeriod,
            false,
            var2 == null ? 0 : this.retry,
            var2 == null ? 0L : this.retryAt,
            false,
            null,
            var1,
            var2 == null ? LightUnitLedger.Funding.HOUSEHOLD : this.funding
         );
      }
   }
}
