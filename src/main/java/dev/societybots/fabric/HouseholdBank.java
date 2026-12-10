package dev.societybots.fabric;

import dev.societybots.core.Employment;
import dev.societybots.core.Payroll;
import dev.societybots.core.HouseholdPurchase;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;

public final class HouseholdBank implements Payroll.Bank {
   private static final String ADDON = "societybots";
   private static final String PURPOSE = "household";
   private static final String API = "dev.jdguo.bank.api.ModuleAccounts";
   private final MinecraftServer server;
   private final UUID owner;
   private final UUID mandate;
   private final HouseholdBank.Binding api;

   private HouseholdBank(MinecraftServer var1, UUID var2, UUID var3, HouseholdBank.Binding var4) {
      this.server = var1;
      this.owner = var2;
      this.mandate = var3;
      this.api = var4;
   }

   static HouseholdBank connect(MinecraftServer var0, UUID var1, UUID var2) {
      if (var0 != null && var0.isOnThread() && var1 != null && var2 != null) {
         HouseholdBank.Binding var3 = bind();
         return var3 == null ? null : new HouseholdBank(var0, var1, var2, var3);
      } else {
         return null;
      }
   }

   static boolean authorize(ServerPlayerEntity var0, UUID var1, UUID var2, String var3, BigDecimal var4, BigDecimal var5, long var6) {
      if (var0 != null && !ResidentActors.fake(var0) && var0.isAlive()) {
         HouseholdBank.Binding var8 = bind();
         return var8 == null ? false : successful(var8.authorize(), var0, "societybots", "household", var0.getUuid(), var1, var2, var3, var4, var5, var6);
      } else {
         return false;
      }
   }

   static boolean revoke(ServerPlayerEntity var0, UUID var1) {
      if (var0 != null && !ResidentActors.fake(var0) && var0.isAlive()) {
         HouseholdBank.Binding var2 = bind();
         return var2 != null && successful(var2.revoke(), var0, "societybots", "household", var0.getUuid(), var1);
      } else {
         return false;
      }
   }

   static boolean revokeDismissedContract(ServerPlayerEntity var0, UUID var1) {
      if (!LiveHiring.human(var0)) {
         return false;
      } else {
         HouseholdBank.Binding var2 = bind();
         if (var2 == null) {
            return false;
         } else {
            try {
               Object var3 = var2.revoke().invoke(null, var0, "societybots", "household", var0.getUuid(), var1);
               return var3 == null
                  ? false
                  : Boolean.TRUE.equals(var3.getClass().getMethod("success").invoke(var3))
                     || "not_found".equals(var3.getClass().getMethod("code").invoke(var3));
            } catch (RuntimeException | LinkageError | ReflectiveOperationException var4) {
               return false;
            }
         }
      }
   }

   public static boolean authorizeLight(ServerPlayerEntity var0, UUID var1, UUID var2, long var3) {
      return authorize(var0, var1, var2, "note", BigDecimal.ONE, BigDecimal.valueOf(120L), var3);
   }

   public static boolean authorizeLightPurchase(ServerPlayerEntity buyer, UUID contract, UUID operation, UUID unit, long expires) {
      var request=new HouseholdPurchase.Request(buyer.getUuid(),contract,operation,unit);
      return authorize(buyer,request.mandate(),unit,request.currency(),request.amount(),request.amount(),expires);
   }

   public static boolean revokeLightPurchase(ServerPlayerEntity buyer, UUID contract, UUID operation, UUID unit) {
      return revokeUnusedLight(buyer,new HouseholdPurchase.Request(buyer.getUuid(),contract,operation,unit).mandate());
   }

   /** Free-civilian buyout uses the household account as source, never the owner's personal balance. */
   public static String lightPurchase(MinecraftServer server, UUID buyer, UUID contract, UUID operation, UUID unit) {
      return lightPurchase(server,buyer,contract,operation,unit,true);
   }
   public static String lightPurchaseReceipt(MinecraftServer server, UUID buyer, UUID contract, UUID operation, UUID unit) {
      return lightPurchase(server,buyer,contract,operation,unit,false);
   }
   private static String lightPurchase(MinecraftServer server, UUID buyer, UUID contract, UUID operation, UUID unit, boolean post) {
      var bank=connect(server,buyer,contract);
      if(bank==null) return "UNAVAILABLE";
      var request=new HouseholdPurchase.Request(buyer,contract,operation,unit);
      var adapter=new HouseholdPurchase.Bank() {
         public String receipt(HouseholdPurchase.Request r) { return call(bank.api.receipt(),r); }
         public String post(HouseholdPurchase.Request r) { return call(bank.api.post(),r); }
         private String call(Method method,HouseholdPurchase.Request r) {
            try {
               Object result=method.invoke(null,server,r.addon(),r.owner(),r.purpose(),r.localKey(),r.mandate(),r.operation(),r.payee(),r.currency(),r.amount());
               return result instanceof Enum<?> outcome?outcome.name():"UNAVAILABLE";
            } catch(ReflectiveOperationException | RuntimeException | LinkageError error) { return "UNAVAILABLE"; }
         }
      };
      return post?HouseholdPurchase.settle(request,adapter):adapter.receipt(request);
   }

   public static boolean revokeUnusedLight(ServerPlayerEntity var0, UUID var1) {
      return revokeDismissedContract(var0, var1);
   }

   public static String lightPayment(MinecraftServer var0, UUID var1, UUID var2, UUID var3, UUID var4, boolean var5) {
      HouseholdBank var6 = connect(var0, var1, var2);
      if (var6 == null) {
         return "UNAVAILABLE";
      } else {
         try {
            Method var7 = var5 ? var6.api.post() : var6.api.receipt();
            return var7.invoke(null, var0, "societybots", var1, "household", var1, var2, var4, var3, "note", BigDecimal.ONE) instanceof Enum var9
               ? var9.name()
               : "UNAVAILABLE";
         } catch (RuntimeException | LinkageError | ReflectiveOperationException var10) {
            return "UNAVAILABLE";
         }
      }
   }

   @Override
   public Employment.Receipt post(Employment.Wage var1, String var2) {
      return this.call(this.api.post(), var1, var2);
   }

   @Override
   public Employment.Receipt receipt(Employment.Wage var1, String var2) {
      return this.call(this.api.receipt(), var1, var2);
   }

   @Override
   public boolean retriesIdenticalPost() {
      return true;
   }

   boolean canPost(Employment.Wage var1, String var2) {
      if (this.server.isOnThread() && this.owner.equals(var1.employer())) {
         try {
            return Boolean.TRUE
               .equals(
                  this.api
                     .canPost()
                     .invoke(
                        null, this.server, "societybots", this.owner, "household", this.owner, this.mandate, operation(var1), var1.bot(), var2, var1.amount()
                     )
               );
         } catch (RuntimeException | LinkageError | ReflectiveOperationException var3) {
            return false;
         }
      } else {
         return false;
      }
   }

   static UUID operation(Employment.Wage var0) {
      return UUID.nameUUIDFromBytes(("societybots:payroll:v1:" + var0.reference()).getBytes(StandardCharsets.UTF_8));
   }

   private Employment.Receipt call(Method var1, Employment.Wage var2, String var3) {
      if (this.server.isOnThread() && this.owner.equals(var2.employer())) {
         try {
            Employment.Receipt var10000;
            if (var1.invoke(
               null, this.server, "societybots", this.owner, "household", this.owner, this.mandate, operation(var2), var2.bot(), var3, var2.amount()
            ) instanceof Enum var5) {
               String var6;
               switch ((var6 = var5.name()).hashCode()) {
                  case 2448076:
                     if (var6.equals("PAID")) {
                        return Employment.Receipt.PAID;
                     }
                     break;
                  case 1023286998:
                     if (var6.equals("NOT_FOUND")) {
                        return Employment.Receipt.NOT_FOUND;
                     }
                     break;
                  case 1487498288:
                     if (var6.equals("UNAVAILABLE")) {
                        return Employment.Receipt.SERVER_UNAVAILABLE;
                     }
                     break;
                  case 1556727811:
                     if (var6.equals("INSUFFICIENT")) {
                        return Employment.Receipt.INSUFFICIENT;
                     }
               }

               var10000 = Employment.Receipt.UNKNOWN;
            } else {
               var10000 = Employment.Receipt.UNKNOWN;
            }

            return var10000;
         } catch (RuntimeException | LinkageError | ReflectiveOperationException var7) {
            return Employment.Receipt.SERVER_UNAVAILABLE;
         }
      } else {
         return Employment.Receipt.SERVER_UNAVAILABLE;
      }
   }

   private static boolean successful(Method var0, Object... var1) {
      try {
         Object var2 = var0.invoke(null, var1);
         return var2 != null && Boolean.TRUE.equals(var2.getClass().getMethod("success").invoke(var2));
      } catch (RuntimeException | LinkageError | ReflectiveOperationException var3) {
         return false;
      }
   }

   private static HouseholdBank.Binding bind() {
      if (!FabricLoader.getInstance().isModLoaded("bankmod")) {
         return null;
      } else {
         try {
            Class var0 = Class.forName("dev.jdguo.bank.api.ModuleAccounts");
            if (!Integer.valueOf(1).equals(var0.getMethod("paymentProtocol").invoke(null))) {
               return null;
            } else {
               Class[] var1 = new Class[]{
                  MinecraftServer.class, String.class, UUID.class, String.class, UUID.class, UUID.class, UUID.class, UUID.class, String.class, BigDecimal.class
               };
               return new HouseholdBank.Binding(
                  var0.getMethod(
                     "authorizePayment",
                     ServerPlayerEntity.class,
                     String.class,
                     String.class,
                     UUID.class,
                     UUID.class,
                     UUID.class,
                     String.class,
                     BigDecimal.class,
                     BigDecimal.class,
                     long.class
                  ),
                  var0.getMethod("revokePayment", ServerPlayerEntity.class, String.class, String.class, UUID.class, UUID.class),
                  var0.getMethod("postPayment", var1),
                  var0.getMethod("paymentReceipt", var1),
                  var0.getMethod("canPostPayment", var1)
               );
            }
         } catch (RuntimeException | LinkageError | ReflectiveOperationException var2) {
            return null;
         }
      }
   }

   private record Binding(Method authorize, Method revoke, Method post, Method receipt, Method canPost) {
   }
}
