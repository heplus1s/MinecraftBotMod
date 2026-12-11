package dev.societybots.core;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.function.Function;
import java.util.function.Predicate;

public final class DiplomacyLedger {
   private static final String MAGIC = "societybots-diplomacy-v1";
   private static final long COOLDOWN = 400L;
   private static final long EXPIRES = 24000L;
   private final Path path;
   private Map<DiplomacyLedger.Pair, DiplomacyLedger.Relation> relations = new LinkedHashMap<>();
   private Map<UUID, UUID> pledges = new LinkedHashMap<>();
   private Map<UUID, DiplomacyLedger.Proposal> offers = new LinkedHashMap<>();
   private Map<UUID, Long> cooldown = new LinkedHashMap<>();
   private Map<UUID, String> humans = new LinkedHashMap<>();
   private Map<DiplomacyLedger.Pair, DiplomacyLedger.Declaration> declarations = new LinkedHashMap<>();
   private Map<DiplomacyLedger.Pair, Long> ceasefires = new LinkedHashMap<>();

   public DiplomacyLedger(Path var1) {
      this.path = Objects.requireNonNull(var1);
   }

   private DiplomacyLedger(DiplomacyLedger var1) {
      this(var1.path);
      this.relations.putAll(var1.relations);
      this.pledges.putAll(var1.pledges);
      this.offers.putAll(var1.offers);
      this.cooldown.putAll(var1.cooldown);
      this.humans.putAll(var1.humans);
      this.declarations.putAll(var1.declarations);
      this.ceasefires.putAll(var1.ceasefires);
   }

   public static DiplomacyLedger read(Path var0) throws IOException {
      DiplomacyLedger var1 = new DiplomacyLedger(var0);
      if (Files.notExists(var0)) {
         return var1;
      } else if (Files.size(var0) > 1500000L) {
         throw new IOException("外交账本超限");
      } else {
         List<String> var2 = Files.readAllLines(var0);
         if (!var2.isEmpty() && ((String)var2.get(0)).equals("societybots-diplomacy-v1")) {
            try {
               for (String var3 : var2.subList(1, var2.size())) {
                  if (!var3.isBlank()) {
                     String[] var5 = var3.split("\t", -1);
                     String var6;
                     switch ((var6 = var5[0]).hashCode()) {
                        case 67:
                           if (var6.equals("C")) {
                              if (var5.length != 3) {
                                 throw new IllegalArgumentException();
                              }

                              put(var1.cooldown, id(var5[1]), tick(var5[2]));
                              continue;
                           }
                           break;
                        case 70:
                           if (var6.equals("F")) {
                              if (var5.length != 4) {
                                 throw new IllegalArgumentException();
                              }

                              put(var1.ceasefires, new DiplomacyLedger.Pair(id(var5[1]), id(var5[2])), tick(var5[3]));
                              continue;
                           }
                           break;
                        case 72:
                           if (var6.equals("H")) {
                              if (var5.length == 3 && validName(var5[2])) {
                                 put(var1.humans, id(var5[1]), var5[2]);
                                 continue;
                              }

                              throw new IllegalArgumentException();
                           }
                           break;
                        case 76:
                           if (var6.equals("L")) {
                              if (var5.length == 3 && Allegiance.starAllows(var1.pledges, id(var5[1]), id(var5[2]))) {
                                 put(var1.pledges, id(var5[1]), id(var5[2]));
                                 continue;
                              }

                              throw new IllegalArgumentException();
                           }
                           break;
                        case 80:
                           if (var6.equals("P")) {
                              if (var5.length != 6) {
                                 throw new IllegalArgumentException();
                              }

                              DiplomacyLedger.Action var14 = DiplomacyLedger.Action.valueOf(var5[4]);
                              if (dual(var14) && !id(var5[2]).equals(id(var5[3]))) {
                                 DiplomacyLedger.Proposal var8 = new DiplomacyLedger.Proposal(id(var5[1]), id(var5[2]), id(var5[3]), var14, tick(var5[5]));
                                 put(var1.offers, var8.id, var8);
                                 continue;
                              }

                              throw new IllegalArgumentException();
                           }
                           break;
                        case 82:
                           if (var6.equals("R")) {
                              if (var5.length != 4) {
                                 throw new IllegalArgumentException();
                              }

                              DiplomacyLedger.Relation var13 = DiplomacyLedger.Relation.valueOf(var5[3]);
                              if (var13 == DiplomacyLedger.Relation.NEUTRAL) {
                                 throw new IllegalArgumentException();
                              }

                              put(var1.relations, new DiplomacyLedger.Pair(id(var5[1]), id(var5[2])), var13);
                              continue;
                           }
                           break;
                        case 87:
                           if (var6.equals("W")) {
                              if (var5.length != 5) {
                                 throw new IllegalArgumentException();
                              }

                              DiplomacyLedger.Pair var7 = new DiplomacyLedger.Pair(id(var5[1]), id(var5[2]));
                              put(var1.declarations, var7, new DiplomacyLedger.Declaration(id(var5[3]), var7, tick(var5[4])));
                              continue;
                           }
                     }

                     throw new IllegalArgumentException();
                  }
               }

               HashSet var10 = new HashSet();

               for (DiplomacyLedger.Declaration var11 : var1.declarations.values()) {
                  if (var1.relations.get(var11.pair) != DiplomacyLedger.Relation.HOSTILE
                     || var1.pledges.containsKey(var11.pair.a)
                     || var1.pledges.containsKey(var11.pair.b)
                     || !var10.add(var11.id)) {
                     throw new IllegalArgumentException("war association");
                  }
               }

               return var1;
            } catch (IllegalArgumentException var9) {
               throw new IOException("无效外交记录", var9);
            }
         } else {
            throw new IOException("外交账本标识无效");
         }
      }
   }

   private static <K, V> void put(Map<K, V> var0, K var1, V var2) {
      if (var0.putIfAbsent(var1, var2) != null) {
         throw new IllegalArgumentException("duplicate");
      }
   }

   private static UUID id(String var0) {
      return UUID.fromString(var0);
   }

   private static long tick(String var0) {
      long var1 = Long.parseLong(var0);
      if (var1 < 0L) {
         throw new IllegalArgumentException();
      } else {
         return var1;
      }
   }

   private static boolean dual(DiplomacyLedger.Action var0) {
      return var0 == DiplomacyLedger.Action.ALLY
         || var0 == DiplomacyLedger.Action.TRUCE
         || var0 == DiplomacyLedger.Action.INVITE
         || var0 == DiplomacyLedger.Action.PLEDGE;
   }

   private static boolean validName(String var0) {
      return var0 != null && var0.matches("[A-Za-z0-9_]{1,16}");
   }

   public Map<UUID, String> humans() {
      return Map.copyOf(this.humans);
   }

   public Optional<UUID> liege(UUID var1) {
      return Optional.ofNullable(this.pledges.get(var1));
   }

   public List<UUID> vassals(UUID var1) {
      return this.pledges.entrySet().stream().filter(var1x -> var1x.getValue().equals(var1)).map(Entry::getKey).sorted().toList();
   }

   public List<DiplomacyLedger.Proposal> incoming(UUID var1, long var2) {
      return this.offers.values().stream().filter(var3 -> var3.to.equals(var1) && var3.until > var2).toList();
   }

   public List<DiplomacyLedger.Proposal> allPending(long var1) {
      return this.offers.values().stream().filter(var2 -> var2.until > var1).toList();
   }

   public UUID faction(UUID var1, Function<UUID, OwnershipRules.Role> var2) {
      if (var1 != null && OwnershipRules.formalEmployer((OwnershipRules.Role)var2.apply(var1))) {
         UUID var3 = this.pledges.get(var1);
         return var3 != null && OwnershipRules.formalEmployer((OwnershipRules.Role)var2.apply(var3)) ? var3 : var1;
      } else {
         return null;
      }
   }

   public DiplomacyLedger.Relation relationship(UUID var1, UUID var2, Function<UUID, OwnershipRules.Role> var3) {
      var1 = this.faction(var1, var3);
      var2 = this.faction(var2, var3);
      if (var1 == null || var2 == null) {
         return DiplomacyLedger.Relation.NEUTRAL;
      } else {
         return var1.equals(var2)
            ? DiplomacyLedger.Relation.ALLIED
            : this.relations.getOrDefault(new DiplomacyLedger.Pair(var1, var2), DiplomacyLedger.Relation.NEUTRAL);
      }
   }

   public Optional<DiplomacyLedger.Declaration> declaration(UUID var1, UUID var2) {
      return var1 != null && var2 != null && !var1.equals(var2)
         ? Optional.ofNullable(this.declarations.get(new DiplomacyLedger.Pair(var1, var2)))
         : Optional.empty();
   }

   public List<DiplomacyLedger.Declaration> activeDeclarations() {
      return List.copyOf(this.declarations.values());
   }

   public boolean ceaseWar(UUID var1, UUID var2, UUID var3, long var4) throws IOException {
      return this.closeDeclaration(var1, var2, var3, var4, null, null);
   }

   public boolean ceaseWarWithPledge(UUID var1, UUID var2, UUID var3, long var4, UUID var6, UUID var7, Function<UUID, OwnershipRules.Role> var8) throws IOException {
      return ceaseWarWithPledge(var1,var2,var3,var4,var6,var7,var8,id->null);
   }

   public boolean ceaseWarWithPledge(UUID var1, UUID var2, UUID var3, long var4, UUID var6, UUID var7,
                                    Function<UUID, OwnershipRules.Role> var8, Function<UUID, NobilityLedger.Rank> ranks) throws IOException {
      return var6 != null
            && var7 != null
            && vassalRankAllows(ranks.apply(var6))
            && var8 != null
            && OwnershipRules.formalEmployer((OwnershipRules.Role)var8.apply(var6))
            && OwnershipRules.formalEmployer((OwnershipRules.Role)var8.apply(var7))
         ? this.closeDeclaration(var1, var2, var3, var4, var6, var7)
         : false;
   }

   private boolean closeDeclaration(UUID var1, UUID var2, UUID var3, long var4, UUID var6, UUID var7) throws IOException {
      if (var4 >= 0L && var1 != null && var2 != null && !var1.equals(var2) && var3 != null) {
         DiplomacyLedger.Pair var8 = new DiplomacyLedger.Pair(var1, var2);
         DiplomacyLedger.Declaration var9 = this.declarations.get(var8);
         if (var9 != null && var9.id.equals(var3)) {
            if (var6 == null
               || !var6.equals(var7)
                  && var8.equals(new DiplomacyLedger.Pair(var6, var7))
                  && Allegiance.starAllows(this.pledges, var6, var7)
                  && !this.declarations.keySet().stream().anyMatch(var2x -> !var2x.equals(var8) && (var2x.a.equals(var6) || var2x.b.equals(var6)))) {
               DiplomacyLedger var10 = new DiplomacyLedger(this);
               var10.peace(var8, var4);
               if (var6 != null) {
                  var10.pledges.put(var6, var7);
               }

               this.commit(var10);
               return true;
            } else {
               return false;
            }
         } else {
            return false;
         }
      } else {
         return false;
      }
   }

   private void peace(DiplomacyLedger.Pair var1, long var2) {
      this.declarations.remove(var1);
      this.relations.remove(var1);
      this.ceasefires.put(var1, Math.addExact(var2, 400L));
      this.offers.values().removeIf(var1x -> new DiplomacyLedger.Pair(var1x.from, var1x.to).equals(var1));
   }

   public boolean rememberHuman(UUID var1, String var2) throws IOException {
      if (var1 != null && validName(var2) && !var2.equals(this.humans.get(var1)) && (this.humans.size() < 512 || this.humans.containsKey(var1))) {
         DiplomacyLedger var3 = new DiplomacyLedger(this);
         var3.humans.put(var1, var2);
         this.commit(var3);
         return true;
      } else {
         return false;
      }
   }

   public boolean prune(Function<UUID, OwnershipRules.Role> var1, long var2) throws IOException {
      DiplomacyLedger var4 = new DiplomacyLedger(this);
      var4.clean(var1, var2);
      if (this.relations.equals(var4.relations)
         && this.pledges.equals(var4.pledges)
         && this.offers.equals(var4.offers)
         && this.cooldown.equals(var4.cooldown)
         && this.declarations.equals(var4.declarations)
         && this.ceasefires.equals(var4.ceasefires)) {
         return false;
      } else {
         this.commit(var4);
         return true;
      }
   }

   private void clean(Function<UUID, OwnershipRules.Role> var1, long var2) {
      Predicate<UUID> var4 = var1x -> OwnershipRules.formalEmployer((OwnershipRules.Role)var1.apply(var1x));
      this.relations.keySet().removeIf(var1x -> !var4.test(var1x.a) || !var4.test(var1x.b));
      this.pledges.entrySet().removeIf(var1x -> !var4.test(var1x.getKey()) || !var4.test(var1x.getValue()));
      this.offers.values().removeIf(var3 -> var3.until <= var2 || !var4.test(var3.from) || !var4.test(var3.to));
      this.cooldown.entrySet().removeIf(var3 -> var3.getValue() <= var2 || !var4.test(var3.getKey()));
      this.declarations.keySet().removeIf(var1x -> !var4.test(var1x.a) || !var4.test(var1x.b));
      this.ceasefires.entrySet().removeIf(var3 -> var3.getValue() <= var2 || !var4.test(var3.getKey().a) || !var4.test(var3.getKey().b));
   }

   public Optional<String> transact(UUID var1, UUID var2, DiplomacyLedger.Action var3, long var4, Function<UUID, OwnershipRules.Role> var6) throws IOException {
      return transact(var1,var2,var3,var4,var6,id->null);
   }

   /** Fealty needs current rank evidence at both proposal and acceptance. */
   public Optional<String> transact(UUID var1, UUID var2, DiplomacyLedger.Action var3, long var4,
                                    Function<UUID, OwnershipRules.Role> var6, Function<UUID, NobilityLedger.Rank> ranks) throws IOException {
      if (var1 != null && var2 != null && var3 != null && var4 >= 0L && OwnershipRules.formalEmployer((OwnershipRules.Role)var6.apply(var1))) {
         DiplomacyLedger var7 = new DiplomacyLedger(this);
         var7.clean(var6, var4);
         String var8 = var7.change(var1, var2, var3, var4, var6, ranks);
         if (var8 != null) {
            return Optional.of(var8);
         } else {
            this.commit(var7);
            return Optional.empty();
         }
      } else {
         return Optional.of("只有独立外交主体能操作。");
      }
   }

   private String change(UUID var1, UUID var2, DiplomacyLedger.Action var3, long var4, Function<UUID, OwnershipRules.Role> var6, Function<UUID, NobilityLedger.Rank> ranks) {
      if (var3 != DiplomacyLedger.Action.ACCEPT && var3 != DiplomacyLedger.Action.REJECT) {
         if (this.cooldown.getOrDefault(var1, 0L) > var4) {
            return "请等外交冷却结束。";
         } else if (var3 == DiplomacyLedger.Action.LEAVE) {
            if (!var2.equals(this.pledges.get(var1))) {
               return "你没有向该宗主效忠。";
            } else {
               this.pledges.remove(var1);
               this.cooldown.put(var1, var4 + 400L);
               return null;
            }
         } else if (!var1.equals(var2) && OwnershipRules.formalEmployer((OwnershipRules.Role)var6.apply(var2))) {
            DiplomacyLedger.Pair var10 = new DiplomacyLedger.Pair(var1, var2);
            if (dual(var3)) {
               String var11 = this.verifyProposal(var1, var2, var3, ranks);
               if (var11 != null) {
                  return var11;
               }

               if (this.offers.values().stream().anyMatch(var2x -> var2x.action == var3 && new DiplomacyLedger.Pair(var2x.from, var2x.to).equals(var10))) {
                  return "已有同类提案等待回复。";
               }

               if (this.offers.size() >= 256) {
                  return "待处理提案已满。";
               }

               DiplomacyLedger.Proposal var9 = new DiplomacyLedger.Proposal(UUID.randomUUID(), var1, var2, var3, var4 + 24000L);
               this.offers.put(var9.id, var9);
            } else {
               if (this.pledges.containsKey(var1) || this.pledges.containsKey(var2)) {
                  return "需要对方与我方宗主处理阵营外交。";
               }

               DiplomacyLedger.Relation var12 = this.relations.getOrDefault(var10, DiplomacyLedger.Relation.NEUTRAL);
               if (var3 == DiplomacyLedger.Action.WAR) {
                  if (this.declarations.containsKey(var10)) {
                     return "这场战争已登记。";
                  }

                  if (this.ceasefires.getOrDefault(var10, 0L) > var4) {
                     return "双方仍处于停战冷却。";
                  }

                  this.relations.put(var10, DiplomacyLedger.Relation.HOSTILE);
                  this.declarations.put(var10, new DiplomacyLedger.Declaration(UUID.randomUUID(), var10, var4));
               } else {
                  if (var3 != DiplomacyLedger.Action.BREAK) {
                     return "未知外交动作。";
                  }

                  if (var12 != DiplomacyLedger.Relation.ALLIED) {
                     return "当前并未结盟。";
                  }

                  this.relations.remove(var10);
               }

               this.offers
                  .values()
                  .removeIf(
                     var1x -> (var1x.action == DiplomacyLedger.Action.ALLY || var1x.action == DiplomacyLedger.Action.TRUCE)
                        && new DiplomacyLedger.Pair(var1x.from, var1x.to).equals(var10)
                  );
            }

            this.cooldown.put(var1, var4 + 400L);
            return null;
         } else {
            return "该对象不是可用的外交主体。";
         }
      } else {
         DiplomacyLedger.Proposal var7 = this.offers.get(var2);
         if (var7 != null && var7.to.equals(var1)) {
            if (var3 == DiplomacyLedger.Action.ACCEPT) {
               String var8 = this.applyProposal(var7, var4, ranks);
               if (var8 != null) {
                  return var8;
               }
            }

            this.offers.remove(var2);
            return null;
         } else {
            return "提案已失效或不属于你。";
         }
      }
   }

   public static boolean vassalRankAllows(NobilityLedger.Rank rank) {
      return rank != null && rank != NobilityLedger.Rank.KING;
   }

   private String verifyProposal(UUID var1, UUID var2, DiplomacyLedger.Action var3, Function<UUID, NobilityLedger.Rank> ranks) {
      if (var3 == DiplomacyLedger.Action.INVITE || var3 == DiplomacyLedger.Action.PLEDGE) {
         UUID var6 = var3 == DiplomacyLedger.Action.INVITE ? var2 : var1;
         UUID var5 = var3 == DiplomacyLedger.Action.INVITE ? var1 : var2;
         if (!vassalRankAllows(ranks.apply(var6))) return "国王不能向他人效忠；需核验封臣爵位。";
         if (this.declarations.keySet().stream().anyMatch(var1x -> var1x.a.equals(var6) || var1x.b.equals(var6))) {
            return "参战主体须先结束战争再效忠。";
         } else {
            return !Allegiance.starAllows(this.pledges, var6, var5) ? "效忠冲突：需先解除原宗主关系；已有封臣者不能另行效忠。" : null;
         }
      } else if (!this.pledges.containsKey(var1) && !this.pledges.containsKey(var2)) {
         DiplomacyLedger.Relation var4 = this.relations.getOrDefault(new DiplomacyLedger.Pair(var1, var2), DiplomacyLedger.Relation.NEUTRAL);
         if (var3 == DiplomacyLedger.Action.ALLY && var4 != DiplomacyLedger.Relation.NEUTRAL) {
            return "仅中立阵营可结盟。";
         } else {
            return var3 == DiplomacyLedger.Action.TRUCE && var4 != DiplomacyLedger.Relation.HOSTILE ? "仅敌对阵营可请求停战。" : null;
         }
      } else {
         return "仅双方宗主能变更阵营外交。";
      }
   }

   private String applyProposal(DiplomacyLedger.Proposal var1, long var2, Function<UUID, NobilityLedger.Rank> ranks) {
      String var4 = this.verifyProposal(var1.from, var1.to, var1.action, ranks);
      if (var4 != null) {
         return var4;
      } else {
         switch (var1.action) {
            case ALLY:
               this.relations.put(new DiplomacyLedger.Pair(var1.from, var1.to), DiplomacyLedger.Relation.ALLIED);
               break;
            case BREAK:
            case WAR:
            default:
               throw new IllegalArgumentException("proposal");
            case TRUCE:
               this.peace(new DiplomacyLedger.Pair(var1.from, var1.to), var2);
               break;
            case INVITE:
            case PLEDGE:
               this.relations.remove(new DiplomacyLedger.Pair(var1.from, var1.to));
               if (var1.action == DiplomacyLedger.Action.INVITE) {
                  this.pledges.put(var1.to, var1.from);
               } else {
                  this.pledges.put(var1.from, var1.to);
               }
         }

         return null;
      }
   }

   private void commit(DiplomacyLedger var1) throws IOException {
      ArrayList var2 = new ArrayList();
      var2.add("societybots-diplomacy-v1");
      var1.humans.forEach((var1x, var2x) -> var2.add("H\t" + var1x + "\t" + var2x));
      var1.relations.forEach((var1x, var2x) -> var2.add("R\t" + var1x.a + "\t" + var1x.b + "\t" + var2x));
      var1.pledges.forEach((var1x, var2x) -> var2.add("L\t" + var1x + "\t" + var2x));
      var1.offers.values().forEach(var1x -> var2.add("P\t" + var1x.id + "\t" + var1x.from + "\t" + var1x.to + "\t" + var1x.action + "\t" + var1x.until));
      var1.cooldown.forEach((var1x, var2x) -> var2.add("C\t" + var1x + "\t" + var2x));
      var1.declarations.forEach((var1x, var2x) -> var2.add("W\t" + var1x.a + "\t" + var1x.b + "\t" + var2x.id + "\t" + var2x.declaredAt));
      var1.ceasefires.forEach((var1x, var2x) -> var2.add("F\t" + var1x.a + "\t" + var1x.b + "\t" + var2x));
      if (var2.size() > 12000) {
         throw new IOException("外交记录已满");
      } else {
         Path var3 = this.path.toAbsolutePath().getParent();
         Path var4 = Files.createTempFile(var3, "diplomacy-", ".tmp");

         try {
            Files.write(var4, var2);
            try (FileChannel var7 = FileChannel.open(var4, StandardOpenOption.WRITE)) {
               var7.force(true);
            }

            Files.move(var4, this.path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
         } finally {
            Files.deleteIfExists(var4);
         }

         this.relations = var1.relations;
         this.pledges = var1.pledges;
         this.offers = var1.offers;
         this.cooldown = var1.cooldown;
         this.humans = var1.humans;
         this.declarations = var1.declarations;
         this.ceasefires = var1.ceasefires;
      }
   }

   public static enum Action {
      ALLY,
      BREAK,
      WAR,
      TRUCE,
      INVITE,
      PLEDGE,
      LEAVE,
      ACCEPT,
      REJECT;
   }

   public record Declaration(UUID id, DiplomacyLedger.Pair pair, long declaredAt) {
   }

   public record Pair(UUID a, UUID b) {
      public Pair(UUID a, UUID b) {
         Objects.requireNonNull(a);
         Objects.requireNonNull(b);
         if (a.equals(b)) {
            throw new IllegalArgumentException("same subject");
         } else {
            if (a.compareTo(b) > 0) {
               UUID var3 = a;
               a = b;
               b = var3;
            }

            this.a = a;
            this.b = b;
         }
      }
   }

   public record Proposal(UUID id, UUID from, UUID to, DiplomacyLedger.Action action, long until) {
   }

   public static enum Relation {
      NEUTRAL,
      ALLIED,
      HOSTILE;
   }
}
