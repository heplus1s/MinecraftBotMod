package dev.societybots.fabric;

import java.util.UUID;

/** A package order is its own contract, independent of hired BUILDER employment. */
final class HostedContractPolicy {
   private HostedContractPolicy() {}

   static boolean eligible(boolean formal, boolean independent, boolean lord, boolean busy) {
      return !busy && (formal && independent || lord);
   }

   static UUID create(boolean formal, boolean independent, boolean lord, boolean busy) {
      requireEligible(formal, independent, lord, busy);
      return UUID.randomUUID();
   }

   static void requireEligible(boolean formal, boolean independent, boolean lord, boolean busy) {
      if (busy) throw new IllegalArgumentException("承包人已有工单");
      if (!eligible(formal, independent, lord, false))
         throw new IllegalArgumentException("承包人须为空闲独立正式 Bot 或可领队的领主");
   }
}
