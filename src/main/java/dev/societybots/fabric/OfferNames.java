package dev.societybots.fabric;

import java.util.function.Function;

/** Name lookup shared by the hiring and buyout offer commands and panels. */
public final class OfferNames {
   public static final String AMBIGUOUS = "有多位同名人员，请使用完整的「身份前缀·人名」。";

   private OfferNames() {
   }

   public static String normalize(String input) {
      if (input == null) {
         return "";
      }
      String name = input.strip();
      if (name.length() >= 2 && name.startsWith("\"") && name.endsWith("\"")) {
         name = name.substring(1, name.length() - 1).strip();
      }
      return name;
   }

   public static <T> Match<T> find(Iterable<T> candidates, Function<T, String> displayName, String input) {
      String name = normalize(input);
      if (name.isEmpty()) {
         return new Match<>(null, false);
      }
      T found = null;
      for (T candidate : candidates) {
         String stored = displayName.apply(candidate);
         int separator = stored.indexOf('·');
         boolean bareMatch = separator > 0 && stored.substring(separator + 1).equalsIgnoreCase(name);
         if (stored.equalsIgnoreCase(name) || bareMatch) {
            if (found != null) {
               return new Match<>(null, true);
            }
            found = candidate;
         }
      }
      return new Match<>(found, false);
   }

   public record Match<T>(T value, boolean ambiguous) {
   }
}
