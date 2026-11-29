package dev.societybots.core;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

public final class Allegiance {
   private final Map<UUID, UUID> lieges;

   public Allegiance() {
      this(Map.of());
   }

   private Allegiance(Map<UUID, UUID> var1) {
      this.lieges = Map.copyOf(var1);
   }

   public static boolean starAllows(Map<UUID, UUID> var0, UUID var1, UUID var2) {
      return var1 != null && var2 != null && !var1.equals(var2) && !var0.containsKey(var1) && !var0.containsKey(var2) && !var0.containsValue(var1);
   }

   public Optional<Allegiance> pledge(UUID var1, UUID var2, Function<UUID, OwnershipRules.Role> var3) {
      if (starAllows(this.lieges, var1, var2) && eligible(var1, var2, var3)) {
         HashSet var4 = new HashSet();
         var4.add(var1);

         for (UUID var5 = var2; var5 != null; var5 = this.lieges.get(var5)) {
            if (!var4.add(var5)) {
               return Optional.empty();
            }
         }

         HashMap var6 = new HashMap<>(this.lieges);
         var6.put(var1, var2);
         return Optional.of(new Allegiance(var6));
      } else {
         return Optional.empty();
      }
   }

   public Optional<Allegiance.Pledge> active(UUID var1, Function<UUID, OwnershipRules.Role> var2) {
      if (var1 == null) {
         return Optional.empty();
      } else {
         UUID var3 = this.lieges.get(var1);
         return var3 != null && eligible(var1, var3, var2) ? Optional.of(new Allegiance.Pledge(var1, var3)) : Optional.empty();
      }
   }

   private static boolean eligible(UUID var0, UUID var1, Function<UUID, OwnershipRules.Role> var2) {
      if (var2 != null && OwnershipRules.formalEmployer((OwnershipRules.Role)var2.apply(var0))) {
         OwnershipRules.Role var3 = (OwnershipRules.Role)var2.apply(var1);
         return var3 == OwnershipRules.Role.HUMAN || var3 == OwnershipRules.Role.INDEPENDENT;
      } else {
         return false;
      }
   }

   public record Pledge(UUID vassal, UUID liege) {
      public Pledge(UUID vassal, UUID liege) {
         Objects.requireNonNull(vassal);
         Objects.requireNonNull(liege);
         if (vassal.equals(liege)) {
            throw new IllegalArgumentException("self allegiance");
         } else {
            this.liege = liege;
            this.vassal = vassal;
         }
      }
   }
}
