package dev.societybots.fabric;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.tree.ArgumentCommandNode;
import java.util.List;
import java.util.function.Function;
import java.util.stream.Stream;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class OfferNamesTest {
   private CommandDispatcher<ServerCommandSource> dispatcher() {
      var dispatcher = new CommandDispatcher<ServerCommandSource>();
      dispatcher.register(CommandManager.literal("botmod").then(LiveBuyout.command()).then(LiveHiring.command()));
      return dispatcher;
   }

   static Stream<Arguments> offerCases() {
      return Stream.of("buyout", "hiring").flatMap(command -> Stream.of(
         Arguments.of(command, "夏辰", "夏辰"),
         Arguments.of(command, "自由民·夏辰", "自由民·夏辰"),
         Arguments.of(command, "\"自由民 夏辰\"", "自由民 夏辰"),
         Arguments.of(command, "Worker_7.+-", "Worker_7.+-"),
         Arguments.of(command, "  \"自由民 夏辰\"  ", "自由民 夏辰")
      ));
   }

   @ParameterizedTest(name = "{0} offer {1}")
   @MethodSource("offerCases")
   void actualOfferCommandParsesAndLookupReceivesNormalizedName(String command, String argument, String expected) {
      String input = "botmod " + command + " offer " + argument;
      var parsed = dispatcher().parse(input, null);
      assertTrue(parsed.getExceptions().isEmpty(), parsed.getExceptions().toString());
      assertFalse(parsed.getReader().canRead(), "Unparsed name suffix");
      var context = parsed.getContext().build(input);
      assertNotNull(context.getCommand());
      String name = StringArgumentType.getString(context, "name");
      assertEquals(expected, OfferNames.normalize(name));
      assertEquals(expected, OfferNames.find(List.of(expected), Function.identity(), name).value());
   }

   @ParameterizedTest
   @ValueSource(strings = {"buyout", "hiring"})
   void confirmCodesKeepSingleWordArgument(String command) {
      var dispatcher = dispatcher();
      var code = (ArgumentCommandNode<ServerCommandSource, ?>) dispatcher.getRoot().getChild("botmod")
         .getChild(command).getChild("confirm").getChild("code");
      assertEquals(StringArgumentType.StringType.SINGLE_WORD, ((StringArgumentType) code.getType()).getType());
      String input = "botmod " + command + " confirm a09f12bc";
      var parsed = dispatcher.parse(input, null);
      assertTrue(parsed.getExceptions().isEmpty());
      assertFalse(parsed.getReader().canRead());
      assertEquals("a09f12bc", StringArgumentType.getString(parsed.getContext().build(input), "code"));
   }

   @Test void stripsWhitespaceAndOnlyOneSurroundingQuotePair() {
      assertEquals("夏辰", OfferNames.normalize(" \t夏辰\n"));
      assertEquals("自由民  夏辰", OfferNames.normalize(" \"  自由民  夏辰  \" "));
      assertEquals("\"夏辰\"", OfferNames.normalize("\"\"夏辰\"\""));
      assertEquals("\"夏辰", OfferNames.normalize("\"夏辰"));
   }

   @Test void barePersonalNameMatchesPrefixedDisplayName() {
      var match = find(List.of("自由民·夏辰", "自由民·曹海"), " 夏辰 ");
      assertEquals("自由民·夏辰", match.value());
      assertFalse(match.ambiguous());
   }

   @Test void fullDisplayNameDisambiguatesSamePersonalName() {
      var match = find(List.of("自由民·夏辰", "工人·夏辰"), "\"自由民·夏辰\"");
      assertEquals("自由民·夏辰", match.value());
      assertFalse(match.ambiguous());
   }

   @Test void ambiguousBareNameNeverPicksByIterationOrder() {
      for (var names : List.of(List.of("自由民·夏辰", "工人·夏辰"), List.of("工人·夏辰", "自由民·夏辰"))) {
         var match = find(names, "夏辰");
         assertNull(match.value());
         assertTrue(match.ambiguous());
      }
   }

   @Test void bareExactNameCannotHideAnotherPrefixedMatch() {
      var match = find(List.of("夏辰", "自由民·夏辰"), "夏辰");
      assertNull(match.value());
      assertTrue(match.ambiguous());
   }

   @Test void asciiNamesRemainCaseInsensitiveWithOrWithoutPrefix() {
      assertEquals("Worker_7.+-", find(List.of("Worker_7.+-"), "worker_7.+-").value());
      assertEquals("自由民·Alex", find(List.of("自由民·Alex"), "alex").value());
      assertEquals("自由民·Alex", find(List.of("自由民·Alex"), "自由民·ALEX").value());
   }

   @Test void duplicateFullNamesAreAlsoAmbiguous() {
      var match = find(List.of("Alex", "ALEX"), "alex");
      assertNull(match.value());
      assertTrue(match.ambiguous());
   }

   @Test void missingOrPartialNameDoesNotMatch() {
      for (String query : List.of("夏", "自由民·曹海", "NoSuchBot")) {
         var match = find(List.of("自由民·夏辰"), query);
         assertNull(match.value());
         assertFalse(match.ambiguous());
      }
   }

   @Test void blankOrNullInputDoesNotMatch() {
      for (String query : new String[]{null, "", "  ", "\" \""}) {
         var match = find(List.of("自由民·夏辰"), query);
         assertNull(match.value());
         assertFalse(match.ambiguous());
      }
   }

   private OfferNames.Match<String> find(List<String> names, String query) {
      return OfferNames.find(names, Function.identity(), query);
   }
}
