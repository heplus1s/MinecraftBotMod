package dev.societybots.fabric;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** The existing initial-claim price, shared by land purchases and one-chunk resales. */
final class ClaimPrices {
   private ClaimPrices() {}

   static Properties settings(Path configDir) throws IOException {
      var settings = new Properties();
      var path = configDir.resolve("societybots-homestead.properties");
      if (Files.exists(path)) try (var reader = Files.newBufferedReader(path)) { settings.load(reader); }
      return settings;
   }

   static BigInteger singleChunk(Properties settings) throws IOException {
      try {
         var price = new BigInteger(settings.getProperty("initialClaimPricePerChunk", "32").strip());
         if (price.signum() > 0 && price.bitLength() <= 30) return price;
      } catch (NumberFormatException invalid) {
         throw new IOException("Invalid initialClaimPricePerChunk", invalid);
      }
      throw new IOException("Invalid initialClaimPricePerChunk");
   }
}
