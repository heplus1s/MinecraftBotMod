package dev.societybots.core;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;

public final class BuyoutJournal {
   private static final String MAGIC = "societybots-buyout-v1";
   private final Path directory;

   public BuyoutJournal(Path var1) {
      this.directory = Objects.requireNonNull(var1);
   }

   public Optional<StaffTrade.BuyoutCheckout> pending(UUID var1) throws IOException {
      return this.read(this.path(var1), var1);
   }

   public Optional<StaffTrade.BuyoutCheckout> sold(UUID var1, UUID var2) throws IOException {
      return this.read(this.soldPath(var2), var1).filter(var1x -> var1x.pending().id().equals(var2));
   }

   private Optional<StaffTrade.BuyoutCheckout> read(Path var1, UUID var2) throws IOException {
      if (Files.notExists(var1)) {
         return Optional.empty();
      } else if (Files.size(var1) > 4096L) {
         throw new IOException("oversized buyout record");
      } else {
         List<String> var3 = Files.readAllLines(var1);
         if (var3.size() == 2 && "societybots-buyout-v1".equals(var3.get(0))) {
            try {
               String[] var4 = ((String)var3.get(1)).split("\t", -1);
               if (var4.length == 11 && var2.equals(UUID.fromString(var4[0]))) {
                  UUID var5 = UUID.fromString(var4[1]);
                  UUID var6 = UUID.fromString(var4[2]);
                  UUID var7 = UUID.fromString(var4[3]);
                  UUID var8 = UUID.fromString(var4[4]);
                  BigDecimal var9 = new BigDecimal(var4[5]);
                  BotMarket.Listing var10 = new BotMarket.Listing(var5, var2, null, var9, BotMarket.Stage.LISTED, null);
                  StaffTrade.BuyoutQuote var11 = new StaffTrade.BuyoutQuote(var10, var6, var4[6], new BigDecimal(var4[7]), Long.parseLong(var4[8]));
                  BotMarket.Listing var12 = new BotMarket.Listing(var5, var2, var7, var9, BotMarket.Stage.PAYMENT_PENDING, var8);
                  WagePricing.ContractPrice var13 = new WagePricing.ContractPrice(var2, var4[9], new BigDecimal(var4[10]), 720000L);
                  return Optional.of(new StaffTrade.BuyoutCheckout(var11, var12, var13));
               } else {
                  throw new IllegalArgumentException("worker or row");
               }
            } catch (IllegalArgumentException var14) {
               throw new IOException("invalid buyout terms", var14);
            }
         } else {
            throw new IOException("invalid buyout record");
         }
      }
   }

   public boolean lock(StaffTrade.BuyoutCheckout var1) throws IOException {
      UUID var2 = var1.pending().bot();
      Optional var3 = this.pending(var2);
      if (var3.isPresent()) {
         return ((StaffTrade.BuyoutCheckout)var3.get()).equals(var1);
      } else {
         this.write(this.path(var2), var1);
         return true;
      }
   }

   private void write(Path var1, StaffTrade.BuyoutCheckout var2) throws IOException {
      UUID var3 = var2.pending().bot();
      StaffTrade.BuyoutQuote var4 = var2.quote();
      BotMarket.Listing var5 = var2.pending();
      String var6 = String.join(
         "\t",
         var3.toString(),
         var5.id().toString(),
         var4.independentStatus().toString(),
         var5.employer().toString(),
         var5.attempt().toString(),
         var5.price().toPlainString(),
         var4.currency(),
         var4.lockedRedemption().toPlainString(),
         Long.toString(var4.expiresAt()),
         var2.stipend().currency(),
         var2.stipend().wage().toPlainString()
      );
      Files.createDirectories(this.directory);
      Path var7 = Files.createTempFile(this.directory, "buyout-", ".tmp");

      try {
         Files.writeString(var7, "societybots-buyout-v1\n" + var6 + "\n");
         try (FileChannel var10 = FileChannel.open(var7, StandardOpenOption.WRITE)) {
            var10.force(true);
         }

         Files.move(var7, var1, StandardCopyOption.ATOMIC_MOVE);
      } finally {
         Files.deleteIfExists(var7);
      }
   }

   public boolean releaseDeclined(StaffTrade.BuyoutCheckout var1, StaffTrade.BuyoutPayment var2, BooleanSupplier var3) throws IOException {
      return var1.payment().equals(var2) && this.pending(var1.pending().bot()).filter(var1::equals).isPresent() && var3.getAsBoolean() && this.clear(var1);
   }

   public boolean finishPaid(StaffTrade.BuyoutCheckout var1, StaffTrade.BuyoutPayment var2, Employment var3, long var4, boolean var6, PayrollJournal var7) throws IOException {
      UUID var8 = var1.pending().bot();
      if (var1.payment().equals(var2) && this.pending(var8).filter(var1::equals).isPresent()) {
         Payroll.State var10 = var7.entries().stream().filter(var1x -> var1x.agreement().bot().equals(var8)).findFirst().orElse(null);
         Optional var11 = this.sold(var8, var1.pending().id());
         if (var11.isPresent() && !((StaffTrade.BuyoutCheckout)var11.get()).equals(var1)) {
            return false;
         } else if (var10 != null
            && var10.agreement().scheme() == Employment.Scheme.BUYOUT
            && var10.agreement().contractId().equals(var1.pending().id())
            && var10.agreement().employer().equals(var1.pending().employer())
            && var10.price().equals(var1.stipend())) {
            if (var11.isEmpty()) {
               this.write(this.soldPath(var1.pending().id()), var1);
            }

            return this.clear(var1);
         } else {
            Optional var12 = var1.paid(var2, var3, var4, var6);
            if (var12.isEmpty()) {
               return false;
            } else {
               boolean var13 = var10 == null
                  ? var7.add((Payroll.State)var12.get())
                  : var7.activateReleased(var1.quote().independentStatus(), (Payroll.State)var12.get());
               if (!var13) {
                  return false;
               } else {
                  if (var11.isEmpty()) {
                     this.write(this.soldPath(var1.pending().id()), var1);
                  }

                  return this.clear(var1);
               }
            }
         }
      } else {
         return false;
      }
   }

   private boolean clear(StaffTrade.BuyoutCheckout var1) throws IOException {
      UUID var2 = var1.pending().bot();
      return this.pending(var2).filter(var1::equals).isPresent() && Files.deleteIfExists(this.path(var2));
   }

   private Path soldPath(UUID var1) {
      return this.directory.resolve("sale-" + var1 + ".tsv");
   }

   private Path path(UUID var1) {
      return this.directory.resolve(var1 + ".tsv");
   }
}
