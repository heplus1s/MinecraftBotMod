package dev.societybots.core;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class ConquestJournal {
   private final Path path;
   private Map<UUID, ConquestJournal.Capture> pending = new LinkedHashMap<>();
   private Map<ConquestJournal.Key, Long> cool = new LinkedHashMap<>();
   private static final String HEADER = "societybots-conquest-v1";

   private ConquestJournal(Path var1) {
      this.path = var1;
   }

   public static ConquestJournal read(Path var0) throws IOException {
      ConquestJournal var1 = new ConquestJournal(var0);
      if (Files.notExists(var0)) {
         return var1;
      } else if (Files.size(var0) > 1000000L) {
         throw new IOException("war claims ledger too large");
      } else {
         List<String> var2 = Files.readAllLines(var0);
         if (!var2.isEmpty() && ((String)var2.get(0)).equals("societybots-conquest-v1")) {
            try {
               for (String var3 : var2.subList(1, var2.size())) {
                  if (!var3.isBlank()) {
                     String[] var5 = var3.split("\t", -1);
                     if (var5[0].equals("C") && var5.length == 5) {
                        long var9 = Long.parseLong(var5[4]);
                        if (var9 <= 0L || var1.cool.putIfAbsent(key(var5, 1), var9) != null) {
                           throw new IllegalArgumentException();
                        }
                     } else {
                        if (var5[0].equals("I") && var5.length == 12) {
                           ConquestJournal.Capture var6 = new ConquestJournal.Capture(
                              id(var5[1]),
                              id(var5[2]),
                              id(var5[3]),
                              id(var5[4]),
                              id(var5[5]),
                              id(var5[6]),
                              key(var5, 7),
                              Integer.parseInt(var5[10]),
                              Long.parseLong(var5[11])
                           );
                           if (!var1.pending.values().stream().anyMatch(var1x -> var1x.key.equals(var6.key))
                              && var1.pending.putIfAbsent(var6.event, var6) == null) {
                              continue;
                           }

                           throw new IllegalArgumentException("duplicate intent");
                        }

                        throw new IllegalArgumentException("unknown row");
                     }
                  }
               }

               return var1;
            } catch (IllegalArgumentException var8) {
               throw new IOException("invalid war claims ledger", var8);
            }
         } else {
            throw new IOException("war claims ledger identity");
         }
      }
   }

   private static ConquestJournal.Key key(String[] var0, int var1) {
      return new ConquestJournal.Key(var0[var1], Integer.parseInt(var0[var1 + 1]), Integer.parseInt(var0[var1 + 2]));
   }

   private static UUID id(String var0) {
      return UUID.fromString(var0);
   }

   public Optional<ConquestJournal.Capture> lookup(UUID var1) {
      return Optional.ofNullable(this.pending.get(var1));
   }

   public List<ConquestJournal.Capture> pending() {
      return List.copyOf(this.pending.values());
   }

   public boolean blocked(ConquestJournal.Key var1, long var2) {
      return this.cool.getOrDefault(var1, 0L) > var2 || this.pending.values().stream().anyMatch(var1x -> var1x.key.equals(var1));
   }

   public boolean stage(ConquestJournal.Capture var1, long var2) throws IOException {
      if (!this.blocked(var1.key, var2) && this.pending.size() < 128 && !this.pending.containsKey(var1.event)) {
         LinkedHashMap var4 = new LinkedHashMap<>(this.pending);
         var4.put(var1.event, var1);
         var var5 = new LinkedHashMap<>(this.cool);
         var5.values().removeIf(var2x -> var2x <= var2);
         this.replace(var4, var5);
         return true;
      } else {
         return false;
      }
   }

   public boolean finish(UUID var1, long var2) throws IOException {
      ConquestJournal.Capture var4 = this.pending.get(var1);
      if (var4 == null) {
         return false;
      } else {
         LinkedHashMap var5 = new LinkedHashMap<>(this.pending);
         var5.remove(var1);
         var var6 = new LinkedHashMap<>(this.cool);
         if (var2 > 0L) {
            var6.merge(var4.key, var2, Math::max);
         }

         this.replace(var5, var6);
         return true;
      }
   }

   private void replace(Map<UUID, ConquestJournal.Capture> var1, Map<ConquestJournal.Key, Long> var2) throws IOException {
      ArrayList var3 = new ArrayList();
      var3.add("societybots-conquest-v1");
      var2.forEach((var1x, var2x) -> var3.add("C\t" + format(var1x) + "\t" + var2x));
      var1.values()
         .forEach(
            var1x -> var3.add(
               "I\t"
                  + var1x.event
                  + "\t"
                  + var1x.war
                  + "\t"
                  + var1x.actor
                  + "\t"
                  + var1x.scoring
                  + "\t"
                  + var1x.holder
                  + "\t"
                  + var1x.old
                  + "\t"
                  + format(var1x.key)
                  + "\t"
                  + var1x.y
                  + "\t"
                  + var1x.when
            )
         );
      Path var4 = Files.createTempFile(this.path.toAbsolutePath().getParent(), "conquest-", ".tmp");

      try {
         Files.write(var4, var3);
         try (FileChannel var7 = FileChannel.open(var4, StandardOpenOption.WRITE)) {
            var7.force(true);
         }

         Files.move(var4, this.path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
      } finally {
         Files.deleteIfExists(var4);
      }

      this.pending = var1;
      this.cool = var2;
   }

   private static String format(ConquestJournal.Key var0) {
      return var0.dimension + "\t" + var0.x + "\t" + var0.z;
   }

   public record Capture(UUID event, UUID war, UUID actor, UUID scoring, UUID holder, UUID old, ConquestJournal.Key key, int y, long when) {
      public Capture(UUID event, UUID war, UUID actor, UUID scoring, UUID holder, UUID old, ConquestJournal.Key key, int y, long when) {
         Objects.requireNonNull(event);
         Objects.requireNonNull(war);
         Objects.requireNonNull(actor);
         Objects.requireNonNull(scoring);
         Objects.requireNonNull(holder);
         Objects.requireNonNull(old);
         Objects.requireNonNull(key);
         if (!holder.equals(old) && when >= 0L && y >= -2048 && y <= 2048) {
            this.actor = actor;
            this.event = event;
            this.holder = holder;
            this.key = key;
            this.old = old;
            this.scoring = scoring;
            this.war = war;
            this.when = when;
            this.y = y;
         } else {
            throw new IllegalArgumentException();
         }
      }
   }

   public record Key(String dimension, int x, int z) {
      public Key(String dimension, int x, int z) {
         if (dimension != null && dimension.length() <= 128 && dimension.matches("[a-z0-9_.-]+:[a-z0-9/_.-]+")) {
            this.dimension = dimension;
            this.x = x;
            this.z = z;
         } else {
            throw new IllegalArgumentException("dimension");
         }
      }
   }
}
