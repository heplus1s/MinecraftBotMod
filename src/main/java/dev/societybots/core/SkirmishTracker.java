package dev.societybots.core;

import java.util.Collections;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public final class SkirmishTracker {
   public static final long QUIET_TICKS = 600L;
   private SkirmishTracker.Cohort first;
   private SkirmishTracker.Cohort second;
   private final boolean contested;
   private final Set<UUID> losses = new HashSet<>();
   private long lastContact;
   private SkirmishTracker.Result result = SkirmishTracker.Result.ACTIVE;

   public SkirmishTracker(SkirmishTracker.Cohort var1, SkirmishTracker.Cohort var2, long var3, boolean var5) {
      this.first = Objects.requireNonNull(var1);
      this.second = Objects.requireNonNull(var2);
      if (var3 >= 0L && !var1.members.isEmpty() && Collections.disjoint(var1.members, var2.members) && (!var2.members.isEmpty() || var5)) {
         this.contested = !var2.members.isEmpty();
         this.lastContact = var3;
      } else {
         throw new IllegalArgumentException("invalid battle");
      }
   }

   public boolean reinforce(UUID var1, UUID var2, boolean var3) {
      if (this.result == SkirmishTracker.Result.ACTIVE && var2 != null && !this.first.members.contains(var2) && !this.second.members.contains(var2)) {
         if (this.first.members.contains(var1)) {
            this.first = with(this.first, var2, var3);
         } else {
            if (!this.second.members.contains(var1)) {
               return false;
            }

            this.second = with(this.second, var2, var3);
         }

         return true;
      } else {
         return false;
      }
   }

   private static SkirmishTracker.Cohort with(SkirmishTracker.Cohort var0, UUID var1, boolean var2) {
      HashSet var3 = new HashSet<>(var0.members);
      var3.add(var1);
      HashSet var4 = new HashSet<>(var0.light);
      if (var2) {
         var4.add(var1);
      }

      return new SkirmishTracker.Cohort(var3, var4);
   }

   public void contact(long var1) {
      if (this.result == SkirmishTracker.Result.ACTIVE && var1 >= this.lastContact) {
         this.lastContact = var1;
      }
   }

   public boolean casualty(UUID var1, long var2) {
      if (this.result == SkirmishTracker.Result.ACTIVE
         && var2 >= this.lastContact
         && (this.first.members.contains(var1) || this.second.members.contains(var1))
         && this.losses.add(var1)) {
         this.contact(var2);
         return true;
      } else {
         return false;
      }
   }

   public SkirmishTracker.Result tick(long var1, boolean var3) {
      if (this.result != SkirmishTracker.Result.ACTIVE) {
         return this.result;
      } else if (!var3) {
         return this.result = SkirmishTracker.Result.CEASEFIRE;
      } else {
         boolean var4 = this.lost(this.first.members) == this.first.members.size();
         boolean var5 = this.contested && this.lost(this.second.members) == this.second.members.size();
         boolean var6 = this.retreat(this.first.light);
         boolean var7 = this.contested && this.retreat(this.second.light);
         if (!var4 && !var6 || !var5 && !var7) {
            if (var4) {
               return this.result = SkirmishTracker.Result.FIRST_ELIMINATED;
            } else if (var5) {
               return this.result = SkirmishTracker.Result.SECOND_ELIMINATED;
            } else if (var6) {
               return this.result = SkirmishTracker.Result.FIRST_RETREATS;
            } else if (var7) {
               return this.result = SkirmishTracker.Result.SECOND_RETREATS;
            } else {
               return var1 >= this.lastContact && var1 - this.lastContact >= 600L ? (this.result = SkirmishTracker.Result.DISENGAGED) : this.result;
            }
         } else {
            return this.result = SkirmishTracker.Result.BOTH_EXIT;
         }
      }
   }

   private int lost(Set<UUID> var1) {
      int var2 = 0;

      for (UUID var3 : var1) {
         if (this.losses.contains(var3)) {
            var2++;
         }
      }

      return var2;
   }

   private boolean retreat(Set<UUID> var1) {
      return !var1.isEmpty() && this.lost(var1) * 5L >= var1.size() * 3L;
   }

   public record Cohort(Set<UUID> members, Set<UUID> light) {
      public Cohort(Set<UUID> members, Set<UUID> light) {
         members = Set.copyOf(members);
         light = Set.copyOf(light);
         if (!members.containsAll(light)) {
            throw new IllegalArgumentException("cohort");
         } else {
            this.light = light;
            this.members = members;
         }
      }
   }

   public static enum Result {
      ACTIVE,
      FIRST_ELIMINATED,
      SECOND_ELIMINATED,
      FIRST_RETREATS,
      SECOND_RETREATS,
      BOTH_EXIT,
      DISENGAGED,
      CEASEFIRE;
   }
}
