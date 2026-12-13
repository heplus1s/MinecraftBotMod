package dev.societybots.fabric;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import dev.societybots.militia.LightUnitEconomy;
import dev.societybots.militia.LightUnitEntity;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.Map.Entry;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import java.util.function.Predicate;
import net.minecraft.block.BedBlock;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.DoorBlock;
import net.minecraft.block.TallPlantBlock;
import net.minecraft.block.entity.LootableContainerBlockEntity;
import net.minecraft.block.enums.BedPart;
import net.minecraft.entity.Entity;
import net.minecraft.fluid.Fluids;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtHelper;
import net.minecraft.nbt.NbtList;
import net.minecraft.registry.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Direction.Type;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.PersistentState;
import org.slf4j.LoggerFactory;

public final class BlueprintProjects extends PersistentState {
   private static final String KEY = "societybots_blueprint_projects";
   private static final Map<MinecraftServer, dev.societybots.core.EngineeringThrottle> THROTTLES = new WeakHashMap<>();
   static boolean throttle(ServerWorld world, boolean dig, int blocks) {
      return THROTTLES.computeIfAbsent(world.getServer(), s -> new dev.societybots.core.EngineeringThrottle(8, 4))
         .take(world.getServer().getTicks(), dig ? dev.societybots.core.EngineeringThrottle.Action.DIG : dev.societybots.core.EngineeringThrottle.Action.PLACE, blocks);
   }
   private static final int MAX_PROJECTS = 24;
   private final Map<UUID, BlueprintProjects.Project> projects = new LinkedHashMap<>();
   private static final Map<MinecraftServer, Set<UUID>> PLANNING = new WeakHashMap<>();
   private static final Comparator<BlueprintCatalog.Cell> BY_LAYER = Comparator.<BlueprintCatalog.Cell>comparingInt(var0 -> var0.pos().getY())
      .thenComparingInt(var0 -> var0.pos().getX())
      .thenComparingInt(var0 -> var0.pos().getZ());

   private static BlueprintProjects get(ServerWorld var0) {
      return var0.getPersistentStateManager().getOrCreate(BlueprintProjects::read, BlueprintProjects::new, "societybots_blueprint_projects");
   }

   static boolean plan(ServerPlayerEntity var0, ServerPlayerEntity var1, UUID var2, String var3, BlockPos var4, BlockPos var5, BlockPos var6) {
      ServerWorld var7 = var0.getServerWorld();
      MinecraftServer var8 = var7.getServer();
      long acceptedEpoch = TerritoryTransferCleanup.bindingEpoch(var7);
      if (var5.equals(var6) || !var5.isWithinDistance(var6, 24.0) || !var4.isWithinDistance(var6, 24.0) || !boxes(var7, var0.getUuid(), var5, var6)) {
         say(var0, var1.getGameProfile().getName(), "仓库与工地料箱须是不同的、已加载且有权限的单箱或木桶，彼此距不超过 24 格。");
         return true;
      } else if (!ConstructionWork.busy(var8, var1.getUuid()) && !WorkAssignments.busy(var8, var1.getUuid()) && !LiveWork.busy(var8, var1.getUuid())) {
         if (BlueprintCatalog.load().containsKey(var3)) {
            try { direct(var0,var1,hostingContract(var0,var1),var3,var4,var5,var6,java.math.BigInteger.valueOf(BlueprintCatalog.load().get(var3).blockCount()),"note"); }
            catch (IllegalArgumentException refused) { say(var0,var1.getGameProfile().getName(),"未开工："+refused.getMessage()); }
            return true;
         }
         Map var9 = BlueprintCatalog.shortlist(BlueprintCatalog.load(), var3);
         Set var10 = PLANNING.computeIfAbsent(var8, var0x -> new HashSet<>());
         if (!var10.add(var1.getUuid())) {
            say(var0, var1.getGameProfile().getName(), "我正在看图，请稍候。");
            return true;
         } else {
            IndependentAutonomy.playerOrder(var1);
            if (!SocietyBotsMod.requestBlueprint(var1.getUuid(), var3, var9, var10x -> var8.execute(() -> {
               var10.remove(var1.getUuid());
               if (var8.getPlayerManager().getPlayer(var0.getUuid()) == var0 && var0.getServerWorld() == var7) {
                  String var11 = var1.getGameProfile().getName();
                  if (!var2.equals(ConstructionWork.foremanContract(var0, var1))) {
                     say(var0, var11, "工头合同已变化，未开工。");
                  } else {
                     try {
                        List var12 = parse(var10x, var9.keySet());
                        UUID owner = var0.getUuid();
                        if (TerritoryTransferCleanup.invalidatedBinding(var7, owner, var5, acceptedEpoch)
                              || TerritoryTransferCleanup.invalidatedBinding(var7, owner, var6, acceptedEpoch)) {
                           throw new IllegalArgumentException("仓库或料箱所属领地已易主");
                        }
                        List<BlueprintCatalog.Cell> var13 = compile(var9, var12, var4,
                              point -> !TerritoryTransferCleanup.invalidatedBinding(var7, owner, point, acceptedEpoch)
                                    && LandAuthority.mayDoExplicitWork(var7, owner, point));
                        add(var7, var0, var1, var2, var5, var6, var13);
                     } catch (IllegalArgumentException var14) {
                        say(var0, var11, "未开工：" + var14.getMessage());
                     }
                  }
               }
            }))) {
               var10.remove(var1.getUuid());
               say(var0, var1.getGameProfile().getName(), "动作模型未开启或正忙，未开工。");
            }

            return true;
         }
      } else {
         say(var0, var1.getGameProfile().getName(), "我有活儿在手，眼下接不了新工单。");
         return true;
      }
   }

   static UUID hostingContract(ServerPlayerEntity owner,ServerPlayerEntity foreman) {
      requireHostedParties(owner,foreman);
      var server=owner.getServer(); var id=foreman.getUuid();
      return HostedContractPolicy.create(SocietyBotsMod.isRegisteredOrdinary(foreman),LightBuyerAccess.independent(server,id),LiveNobility.mayLead(server,id),explicitBusy(server,id));
   }
   private static void requireHostedParties(ServerPlayerEntity owner,ServerPlayerEntity foreman) {
      if (!LiveHiring.human(owner) || !owner.isAlive() || owner.isSpectator()) throw new IllegalArgumentException("托管业主须为在场的真人玩家");
      if (foreman==null || !foreman.isAlive() || foreman.isSpectator() || owner.getUuid().equals(foreman.getUuid()) || owner.getServerWorld()!=foreman.getServerWorld())
         throw new IllegalArgumentException("承包人须为同维度在场的另一位居民或领主");
   }
   private static boolean eligibleHostedContractor(ServerWorld world,ServerPlayerEntity foreman,UUID ownProject) {
      if(foreman==null || !foreman.isAlive() || foreman.isSpectator()) return false;
      var server=world.getServer(); var id=foreman.getUuid();
      return HostedContractPolicy.eligible(SocietyBotsMod.isRegisteredOrdinary(foreman),LightBuyerAccess.independent(server,id),LiveNobility.mayLead(server,id),explicitBusy(server,id,ownProject));
   }
   static void direct(ServerPlayerEntity owner,ServerPlayerEntity foreman,UUID contract,String template,BlockPos origin,BlockPos warehouse,BlockPos staging,java.math.BigInteger amount,String currency) {
      requireHostedParties(owner,foreman);
      if (contract==null || amount==null || amount.signum()<=0 || amount.bitLength()>63 || currency==null || !currency.matches("[a-z0-9_]{1,32}")) throw new IllegalArgumentException("无有效托管订单标识或托管金额");
      var server=owner.getServer(); var contractor=foreman.getUuid();
      HostedContractPolicy.requireEligible(SocietyBotsMod.isRegisteredOrdinary(foreman),LightBuyerAccess.independent(server,contractor),LiveNobility.mayLead(server,contractor),explicitBusy(server,contractor));
      if (warehouse.equals(staging) || !warehouse.isWithinDistance(staging,24.0) || !origin.isWithinDistance(staging,24.0)) throw new IllegalArgumentException("仓库与工地料箱须不同且在24格范围内");
      var world=owner.getServerWorld();
      var catalog=BlueprintCatalog.load();
      if(!catalog.containsKey(template)) throw new IllegalArgumentException("目录中没有该蓝图");
      var cells=compile(catalog,List.of(new BlueprintCatalog.Module(template,0,0,0,0,"original")),origin,p->LandAuthority.mayDoExplicitWork(world,owner.getUuid(),p));
      Project project=add(world,owner,foreman,contract,warehouse,staging,cells);
      if(project.done.cardinality()>0) { get(world).projects.remove(project.id); get(world).markDirty(); throw new IllegalArgumentException("托管工地须为空，已有匹配方块未计价、未冻结"); }
      project.hosted=true; project.amount=amount.toString(); project.currency=currency;
      project.escrow="botmod:project:"+project.id;
      project.expiresAtTick=world.getTime()+168000L;
      if(project.crew.size()<2) { get(world).projects.remove(project.id); get(world).markDirty(); throw new IllegalArgumentException("至少需要两名同一归属的空闲轻量工人，未冻结托管款"); }
      get(world).markDirty();
      world.getPersistentStateManager().save();
      ContractCompanions.log(project.escrow,"PREPARING");
      hostedTick(world,project);
   }
   static void installHosting() {
      ContractCompanions.install();
      net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(server -> {
         ContractCompanions.tick(server);
         for(var world:server.getWorlds()) scaffoldTick(world);
         if(server.getTicks()%20!=0) return;
         for(var world:server.getWorlds()) OldHomeSales.tick(world);
         for(var world:server.getWorlds()) for(var project:List.copyOf(get(world).projects.values())) if(project.hosted) hostedTick(world,project);
      });
   }
   static boolean activePermit(MinecraftServer server,String id) {
      // Offline parties pause work, but a frozen project's existing Land permits survive.
      for(var world:server.getWorlds()) for(var p:get(world).projects.values()) if(p.hosted&&!p.cancelled&&(!p.finished()||p.hasScaffolds())&&world.getTime()<p.expiresAtTick&&!territoryRevoked(world,p)
         && p.crew.keySet().stream().anyMatch(worker->permitId(p,worker).equals(id)) && ContractCompanions.frozen(p.escrow,p.employer,p.foreman,p.currency,new java.math.BigInteger(p.amount))) return true;
      return false;
   }
   private static boolean liveHostedContract(ServerWorld world,Project p) {
      var owner=world.getServer().getPlayerManager().getPlayer(p.employer);
      var foreman=world.getServer().getPlayerManager().getPlayer(p.foreman);
      return p.contract!=null && !p.employer.equals(p.foreman) && p.escrow.equals("botmod:project:"+p.id)
         && !p.cancelled && world.getTime()<p.expiresAtTick
         && owner!=null && LiveHiring.human(owner) && owner.isAlive() && !owner.isSpectator()
         && owner.getServerWorld()==world && foreman!=null && foreman.getServerWorld()==world
         && eligibleHostedContractor(world,foreman,p.id);
   }
   private static String permitId(Project p,UUID worker) { return p.permits.id(p.escrow,worker); }
   private static void hostedTick(ServerWorld world,Project p) {
      if(p.finished() && !p.cancelled && "RELEASED".equals(p.hostState)) return;
      if(territoryRevoked(world,p) || !p.finished() && world.getTime()>=p.expiresAtTick) p.cancelled=true;
      var owner=world.getServer().getPlayerManager().getPlayer(p.employer); var foreman=world.getServer().getPlayerManager().getPlayer(p.foreman);
      if(!p.finished()) {
         if(owner!=null && (!LiveHiring.human(owner) || !owner.isAlive() || owner.isSpectator())) p.cancelled=true;
         // Present but not-yet-ordinary foreman (e.g. carpet spawn before botmod load) must pause like offline, not cancel.
         if(foreman!=null && SocietyBotsMod.isRegisteredOrdinary(foreman) && !eligibleHostedContractor(world,foreman,p.id)) p.cancelled=true;
      }
      String state=ContractCompanions.escrow(p.escrow);
      if(p.cancelled || p.finished() && !p.hasScaffolds()) {
         settleHosted(world.getServer(),world,p);
         if(p.cancelled && "SETTLED".equals(p.hostState)) get(world).projects.remove(p.id);
      } else {
         if("NONE".equals(state) && liveHostedContract(world,p)) {
            ContractCompanions.freeze(p.employer,p.foreman,p.currency,new java.math.BigInteger(p.amount),p.escrow);
            state=ContractCompanions.escrow(p.escrow);
         }
         boolean granted=liveHostedContract(world,p) && ContractCompanions.frozen(p.escrow,p.employer,p.foreman,p.currency,new java.math.BigInteger(p.amount));
         BlockPos min=new BlockPos(
            Math.min(Math.min(p.cells.stream().mapToInt(c->c.pos().getX()).min().orElseThrow(), p.warehouse.getX()), p.staging.getX()),
            Math.min(Math.min(p.cells.stream().mapToInt(c->c.pos().getY()).min().orElseThrow(), p.warehouse.getY()), p.staging.getY()),
            Math.min(Math.min(p.cells.stream().mapToInt(c->c.pos().getZ()).min().orElseThrow(), p.warehouse.getZ()), p.staging.getZ()));
         BlockPos max=new BlockPos(
            Math.max(Math.max(p.cells.stream().mapToInt(c->c.pos().getX()).max().orElseThrow(), p.warehouse.getX()), p.staging.getX()),
            Math.max(Math.max(p.cells.stream().mapToInt(c->c.pos().getY()).max().orElseThrow(), p.warehouse.getY()), p.staging.getY()),
            Math.max(Math.max(p.cells.stream().mapToInt(c->c.pos().getZ()).max().orElseThrow(), p.warehouse.getZ()), p.staging.getZ()));
         p.hostState=p.permits.tick(granted,p.crew.keySet(),
               worker -> ContractCompanions.allows(world,worker,min) && ContractCompanions.allows(world,worker,max)
                  && p.parcelRepresentatives.stream().filter(pos -> p.positions.containsKey(pos))
                     .allMatch(pos -> ContractCompanions.allows(world,worker,pos)),
               worker -> {
                  UUID landOwner = LandAuthority.constructionPermitOwner(world,p.employer,min,max);
                  return landOwner != null && ContractCompanions.grant(world.getServer(),world.getRegistryKey().getValue().toString(),
                     p.expiresAtTick,permitId(p,worker),landOwner,worker,min,max);
               });
      }
      get(world).markDirty();
      if(!p.hostState.equals(p.loggedHostState)) { p.loggedHostState=p.hostState; ContractCompanions.log(p.escrow,p.hostState); }
   }

   static void settleHosted(MinecraftServer server,ServerWorld world,Project p) {
      BlockPos min=new BlockPos(p.cells.stream().mapToInt(c->c.pos().getX()).min().orElseThrow(),p.cells.stream().mapToInt(c->c.pos().getY()).min().orElseThrow(),p.cells.stream().mapToInt(c->c.pos().getZ()).min().orElseThrow());
      BlockPos max=new BlockPos(p.cells.stream().mapToInt(c->c.pos().getX()).max().orElseThrow(),p.cells.stream().mapToInt(c->c.pos().getY()).max().orElseThrow(),p.cells.stream().mapToInt(c->c.pos().getZ()).max().orElseThrow());
      boolean reclaimed=true;
      for(var worker:p.crew.keySet()) {
         boolean revoked=ContractCompanions.revoke(server,permitId(p,worker),p.cancelled?"cancelled":"complete");
         // Missing helpers and already-ended IDs fail closed in allows; neither blocks settlement.
         reclaimed &= revoked || !ContractCompanions.allows(world,worker,min) && !ContractCompanions.allows(world,worker,max)
            && p.parcelRepresentatives.stream().filter(pos -> p.positions.containsKey(pos))
               .noneMatch(pos -> ContractCompanions.allows(world,worker,pos));
      }
      if(ContractCompanions.frozen(p.escrow,p.employer,p.foreman,p.currency,new java.math.BigInteger(p.amount))) {
         ContractCompanions.finish(p.escrow,!p.cancelled,dev.societybots.core.ProjectSettlement.ratio(p.done.cardinality(),p.cells.size()));
      }
      String state=ContractCompanions.escrow(p.escrow), outcome=p.cancelled?"SETTLED":"RELEASED";
      p.hostState=reclaimed&&(outcome.equals(state)||p.cancelled&&"NONE".equals(state))?outcome:"SETTLEMENT_PENDING";
   }

   static List<BlueprintCatalog.Module> parse(String response, Set<String> templates) {
      if (response == null || response.isBlank() || response.length() > 4 * 1024 * 1024) {
         throw new IllegalArgumentException("没有有效的模块布局");
      }
      try (JsonReader reader = new JsonReader(new StringReader(response))) {
         reader.setLenient(false);
         reader.beginObject();
         if (!reader.nextName().equals("modules")) throw new IOException();
         reader.beginArray();
         List<BlueprintCatalog.Module> modules = new ArrayList<>();
         while (reader.hasNext()) {
            reader.beginObject();
            Set<String> fields = new HashSet<>();
            String template = null;
            String palette = "original";
            int dx = 0, dy = 0, dz = 0, rotation = 0;
            while (reader.hasNext()) {
               String key = reader.nextName();
               if (!fields.add(key)) throw new IOException();
               switch (key) {
                  case "templateId" -> {
                     if (reader.peek() != JsonToken.STRING) throw new IOException();
                     template = reader.nextString();
                  }
                  case "palette" -> {
                     if (reader.peek() != JsonToken.STRING) throw new IOException();
                     palette = reader.nextString();
                  }
                  case "dx" -> dx = integer(reader, 29999984);
                  case "dy" -> dy = integer(reader, 4095);
                  case "dz" -> dz = integer(reader, 29999984);
                  case "rotation" -> rotation = integer(reader, 270);
                  default -> throw new IOException();
               }
            }
            reader.endObject();
            if (template == null || !templates.contains(template) || !BlueprintCatalog.THEMES.contains(palette)
                || !Set.of(0, 90, 180, 270).contains(rotation)
                || !fields.containsAll(Set.of("templateId", "dx", "dy", "dz", "rotation"))) throw new IOException();
            modules.add(new BlueprintCatalog.Module(template, dx, dy, dz, rotation, palette));
         }
         reader.endArray();
         reader.endObject();
         if (modules.isEmpty() || reader.peek() != JsonToken.END_DOCUMENT) throw new IOException();
         return List.copyOf(modules);
      } catch (IllegalStateException | NumberFormatException | IOException e) {
         throw new IllegalArgumentException("模型返回值不是受限的模块布局");
      }
   }

   private static int integer(JsonReader var0, int var1) throws IOException {
      if (var0.peek() != JsonToken.NUMBER) {
         throw new IOException();
      } else {
         String var2 = var0.nextString();
         if (!var2.matches("-?(0|[1-9][0-9]{0,8})")) {
            throw new IOException();
         } else {
            int var3 = Integer.parseInt(var2);
            if (Math.abs(var3) > var1) {
               throw new IOException();
            } else {
               return var3;
            }
         }
      }
   }

   static List<BlueprintCatalog.Cell> compile(
      Map<String, BlueprintCatalog.Template> var0, List<BlueprintCatalog.Module> var1, BlockPos var2, Predicate<BlockPos> var3
   ) {
      TreeMap<BlockPos, BlueprintCatalog.Cell> var4 = new TreeMap<>();
      for (BlueprintCatalog.Module var6 : var1) {
         BlueprintCatalog.Template var8 = (BlueprintCatalog.Template)var0.get(var6.id());
         int var9 = var8.size().getX();
         int var10 = var8.size().getY();
         int var11 = var8.size().getZ();
         if (var6.rotation() == 90 || var6.rotation() == 270) {
            int var12 = var9;
            var9 = var11;
            var11 = var12;
         }

         for (int var19 = 0; var19 < var9; var19++) {
            for (int var13 = 0; var13 < var10; var13++) {
               for (int var14 = 0; var14 < var11; var14++) {
                  BlockPos var15 = var2.add(var6.x() + var19, var6.y() + var13, var6.z() + var14);
                  if (!var3.test(var15)) {
                     throw new IllegalArgumentException("地块未加载或超出雇主领地：" + var15.toShortString());
                  }
               }
            }
         }

         for (BlueprintCatalog.Cell var20 : BlueprintCatalog.rotate(var8, var6, var2)) {
            BlueprintCatalog.Cell var22 = var4.putIfAbsent(var20.pos(), var20);
            if (var22 != null && !var22.state().equals(var20.state())) {
               throw new IllegalArgumentException("模块重叠且材料冲突");
            }

         }
      }

      for (BlueprintCatalog.Cell var16 : var4.values()) {
         BlockPos var18 = partner(var16);
         if (var18 != null && (!var4.containsKey(var18) || !complements(var16, (BlueprintCatalog.Cell)var4.get(var18)))) {
            throw new IllegalArgumentException("门、床或高植被的配对不完整：" + var16.pos().toShortString());
         }
      }

      return var4.values().stream().sorted(BY_LAYER).toList();
   }

   private static boolean complements(BlueprintCatalog.Cell var0, BlueprintCatalog.Cell var1) {
      return var0.state().getBlock() == var1.state().getBlock()
         && BlueprintCatalog.follower(var0.state()) != BlueprintCatalog.follower(var1.state())
         && var0.pos().equals(partner(var1));
   }

   private static BlockPos partner(BlueprintCatalog.Cell var0) {
      BlockState var1 = var0.state();
      if (!(var1.getBlock() instanceof DoorBlock) && !(var1.getBlock() instanceof TallPlantBlock)) {
         if (var1.getBlock() instanceof BedBlock) {
            Direction var2 = var1.get(BedBlock.FACING);
            return var0.pos().offset(var1.get(BedBlock.PART) == BedPart.HEAD ? var2.getOpposite() : var2);
         } else {
            return null;
         }
      } else {
         return BlueprintCatalog.follower(var1) ? var0.pos().down() : var0.pos().up();
      }
   }

   private static boolean boxes(ServerWorld var0, UUID var1, BlockPos var2, BlockPos var3) {
      return boxes(var0, var2x -> LandAuthority.mayDoExplicitWork(var0, var1, var2x), var2, var3);
   }

   private static boolean boxes(ServerWorld var0, Predicate<BlockPos> var1, BlockPos var2, BlockPos var3) {
      return LightWork.containerAvailable(var0, var2, var1) && LightWork.containerAvailable(var0, var3, var1);
   }

   private static Project add(
      ServerWorld var0, ServerPlayerEntity var1, ServerPlayerEntity var2, UUID var3, BlockPos var4, BlockPos var5, List<BlueprintCatalog.Cell> var6
   ) {
      if (!boxes(var0, var1.getUuid(), var4, var5)) {
         throw new IllegalArgumentException("仓库或料箱已不可用");
      } else {
         BlueprintProjects var7 = get(var0);
         if (var7.projects.size() >= 24) {
            var7.projects.values().removeIf(p -> p.finished() && (!p.hosted || "RELEASED".equals(p.hostState)));
         }

         if (var7.projects.size() < 24
            && !var7.projects
               .values()
               .stream()
               .anyMatch(
                  var5x -> !var5x.finished() && exists(var0, var5x.id)
                     && (
                        var5x.employer.equals(var1.getUuid())
                           || var5x.foreman.equals(var2.getUuid()) && !var5x.autonomous
                           || var5x.warehouse.equals(var4)
                           || var5x.warehouse.equals(var5)
                           || var5x.staging.equals(var5)
                           || var5x.staging.equals(var4)
                           || var6.stream().anyMatch(var1xx -> var5x.positions.containsKey(var1xx.pos()))
                     )
               )) {
            if (var6.stream().anyMatch(var2x -> var2x.pos().equals(var4) || var2x.pos().equals(var5))) {
               throw new IllegalArgumentException("蓝图和料箱重叠");
            } else {
               String var8 = var2.getGameProfile().getName();
               BlueprintProjects.Project var9 = new BlueprintProjects.Project(UUID.randomUUID(), var1.getUuid(), var2.getUuid(), var3, var8, var4, var5, var6);

               var9.territoryEpoch = TerritoryTransferCleanup.bindingEpoch(var0);
               for (int var10 = 0; var10 < var6.size(); var10++) {
                  BlueprintCatalog.Cell var11 = (BlueprintCatalog.Cell)var6.get(var10);
                  BlockState var12 = var0.getBlockState(var11.pos());
                  if (stateMatches(var11.state(), var12)) {
                     var9.complete(var10);
                  } else if (!var12.isAir()) {
                     throw new IllegalArgumentException("不拆旧方块，位置已被占用：" + var11.pos().toShortString());
                  }
               }

               Map<Item, Integer> var15 = BlueprintCatalog.materials(var6);
               Map<Item, Integer> var16 = remaining(var9);
               Predicate<BlockPos> var17 = permit(var0, var9);
               stock(var0, var4, var17).forEach((var1x, var2x) -> var16.computeIfPresent(var1x, (var1xx, var2xx) -> var2xx - var2x));
               stock(var0, var5, var17).forEach((var1x, var2x) -> var16.computeIfPresent(var1x, (var1xx, var2xx) -> var2xx - var2x));

               try {
                  assignCrew(var0, var9);
               } catch (IllegalArgumentException var14) {
                  say(var1, var8, var14.getMessage());
               }

               IndependentAutonomy.playerOrder(var2);
               var7.projects.put(var9.id, var9);
               var7.markDirty();
               reportMaterials(var1, var8, "总需求", var15);
               reportMaterials(var1, var8, "当前缺口", var16);
               say(var1, var8, "工单 " + var9.id.toString().substring(0, 8) + "：按高度逐层施工，领地变动即停。");
               return var9;
            }
         } else {
            throw new IllegalArgumentException("已有施工计划占用这个工头、仓库或地块");
         }
      }
   }

   static List<dev.societybots.core.FortificationPlan.Rect> buildingBounds(ServerWorld world, UUID lord) {
      var out=new ArrayList<dev.societybots.core.FortificationPlan.Rect>();
      for(var p:get(world).projects.values()) if(p.employer.equals(lord)&&!p.cancelled&&!p.cells.isEmpty()) out.add(new dev.societybots.core.FortificationPlan.Rect(p.cells.stream().mapToInt(c->c.pos().getX()).min().orElseThrow(),p.cells.stream().mapToInt(c->c.pos().getZ()).min().orElseThrow(),p.cells.stream().mapToInt(c->c.pos().getX()).max().orElseThrow(),p.cells.stream().mapToInt(c->c.pos().getZ()).max().orElseThrow()));
      return out;
   }
   static UUID engineering(ServerPlayerEntity owner,ServerPlayerEntity foreman,BlockPos warehouse,BlockPos staging,List<BlueprintCatalog.Cell> cells) {
      var contract=ConstructionWork.foremanContract(owner,foreman);
      if(contract==null||explicitBusy(owner.getServer(),foreman.getUuid())) throw new IllegalArgumentException("idle contracted foreman required");
      return add(owner.getServerWorld(),owner,foreman,contract,warehouse,staging,cells).id;
   }

   static void revise(ServerPlayerEntity owner, String id, List<BlueprintCatalog.Module> modules) {
      var state=get(owner.getServerWorld());
      var p=state.projects.values().stream().filter(x -> x.employer.equals(owner.getUuid()) && x.id.toString().startsWith(id)).findFirst().orElseThrow(() -> new IllegalArgumentException("unknown project"));
      if(p.hosted || p.autonomous || p.cancelled) throw new IllegalArgumentException("only explicit non-escrow projects can be revised");
      var cells=new ArrayList<>(compile(BlueprintCatalog.load(),modules,BlockPos.ORIGIN,pos -> LandAuthority.mayDoExplicitWork(owner.getServerWorld(),owner.getUuid(),pos)));
      // Completed work remains part of the plan and its accounting.
      var byPos=new HashMap<BlockPos,BlueprintCatalog.Cell>(); cells.forEach(c -> byPos.put(c.pos(),c));
      for(int i=p.done.nextSetBit(0);i>=0;i=p.done.nextSetBit(i+1)) {
         var c=p.cells.get(i);var replacement=byPos.putIfAbsent(c.pos(),c);
         if(replacement!=null && !replacement.state().equals(c.state())) throw new IllegalArgumentException("revision conflicts with completed work");
      }
      cells=new ArrayList<>(byPos.values());cells.sort(BY_LAYER);
      for(var c:cells) if(c.pos().equals(p.staging)||c.pos().equals(p.warehouse)
         || !LandAuthority.mayDoExplicitWork(owner.getServerWorld(),owner.getUuid(),c.pos())
         || !owner.getServerWorld().getBlockState(c.pos()).isAir() && !stateMatches(c.state(),owner.getServerWorld().getBlockState(c.pos()))) throw new IllegalArgumentException("revision site occupied or denied");
      for(var other:state.projects.values()) if(other!=p&&!other.finished()&&cells.stream().anyMatch(c->other.positions.containsKey(c.pos()))) throw new IllegalArgumentException("project overlap");
      var next=new Project(p.id,p.employer,p.foreman,p.contract,p.name,p.warehouse,p.staging,cells);
      if(p.scaffolds.values().stream().flatMap(java.util.Collection::stream).anyMatch(next.positions::containsKey))throw new IllegalArgumentException("revision overlaps scaffold debt");
      next.scaffolds.putAll(p.scaffolds);
      next.crew.putAll(p.crew);next.crewOwner=p.crewOwner;next.territoryEpoch=TerritoryTransferCleanup.bindingEpoch(owner.getServerWorld());next.revision=p.revision+1;
      for(int i=0;i<cells.size();i++) if(stateMatches(cells.get(i).state(),owner.getServerWorld().getBlockState(cells.get(i).pos()))) next.complete(i);
      state.projects.put(p.id,next);state.markDirty();
   }

   static boolean explicitBusy(MinecraftServer var0, UUID var1) {
      return explicitBusy(var0,var1,null);
   }

   private static boolean explicitBusy(MinecraftServer var0, UUID var1, UUID ownProject) {
      if (!PLANNING.getOrDefault(var0, Set.of()).contains(var1)
         && !ConstructionWork.busy(var0, var1)
         && !WorkAssignments.busy(var0, var1)
         && !LiveWork.busy(var0, var1)
         && !MilitaryWork.busy(var0, var1)) {
         for (ServerWorld var2 : var0.getWorlds()) {
            if (get(var2).projects.values().stream().anyMatch(var1x -> explicitProjectBusy(var1x,var1,ownProject) && (var1x.hosted || exists(var2, var1x.id)))) {
               return true;
            }
         }

         return false;
      } else {
         return true;
      }
   }

   static boolean explicitProjectBusy(Project p,UUID contractor,UUID ownProject) {
      return !p.id.equals(ownProject) && !p.cancelled && (!p.finished()||p.hasScaffolds()) && !p.autonomous && p.foreman.equals(contractor);
   }

   static int committedMaterial(ServerWorld world,UUID owner,Item item){
      int total=0;for(var p:get(world).projects.values())if(!p.finished()&&!p.cancelled&&p.employer.equals(owner))total=(int)Math.min(Integer.MAX_VALUE,(long)total+remaining(p).getOrDefault(item,0));return total;
   }

   static Map<Item, Integer> villageRequirements(ServerWorld var0, UUID var1) {
      BlueprintProjects.Project var2 = get(var0).projects.get(var1);
      if (var2 != null && var2.autonomous && !var2.finished() && !territoryRevoked(var0, var2)) {
         Map<Item, Integer> var3 = remaining(var2);
         stock(var0, var2.staging, permit(var0, var2)).forEach((var1x, var2x) -> var3.computeIfPresent(var1x, (var1xx, var2xx) -> Math.max(0, var2xx - var2x)));
         inTransit(var0, var2).forEach((var1x, var2x) -> var3.computeIfPresent(var1x, (var1xx, var2xx) -> Math.max(0, var2xx - var2x)));
         return var3;
      } else {
         return Map.of();
      }
   }

   static boolean finished(ServerWorld var0, UUID var1) {
      BlueprintProjects.Project var2 = get(var0).projects.get(var1);
      return var2 != null && var2.finished() && !var2.hasScaffolds() && !territoryRevoked(var0, var2);
   }

   static UUID startVillage(ServerWorld var0, ServerPlayerEntity var1, BlockPos var2, BlockPos var3, List<BlueprintCatalog.Cell> var4) {
      UUID var5 = var1.getUuid();
      if (LightBuyerAccess.liveIndependent(var1)
         && LiveNobility.mayLead(var0.getServer(), var5)
         && !explicitBusy(var0.getServer(), var5)
         && VillageSettlements.ownedStore(var0, var5, var2)
         && VillageSettlements.ownedStore(var0, var5, var3)) {
         BlueprintProjects var6 = get(var0);
         if (var6.projects.size() >= 24) {
            var6.projects.values().removeIf(var0x -> var0x.finished() && !var0x.autonomous && (!var0x.hosted || "RELEASED".equals(var0x.hostState)));
         }

         if (var6.projects.size() >= 24
            || var6.projects
               .values()
               .stream()
               .anyMatch(
                  var4x -> !var4x.finished() && exists(var0, var4x.id)
                     && (
                        var4x.foreman.equals(var5)
                           || var4x.staging.equals(var3)
                           || var4x.warehouse.equals(var2)
                           || var4.stream().anyMatch(var1xx -> var4x.positions.containsKey(var1xx.pos()))
                     )
               )) {
            return null;
         } else if (!var4.isEmpty()
            && !var4.stream()
               .anyMatch(
                  var4x -> var4x.pos().equals(var2)
                     || var4x.pos().equals(var3)
                     || !VillageSettlements.mayBuild(var0, var5, var4x.pos())
                     || !var0.getBlockState(var4x.pos()).isAir()
               )) {
            BlueprintProjects.Project var7 = new BlueprintProjects.Project(
               UUID.randomUUID(), var5, var5, UUID.randomUUID(), var1.getGameProfile().getName(), var2, var3, var4
            );
            var7.autonomous = true;
            var7.territoryEpoch = TerritoryTransferCleanup.bindingEpoch(var0);

            try {
               assignCrew(var0, var7);
            } catch (IllegalArgumentException var12) {
               return null;
            }

            Map<Item, Integer> var8 = remaining(var7);
            Predicate<BlockPos> var9 = var2x -> VillageSettlements.mayBuild(var0, var5, var2x);
            Map<Item, Integer> var10 = stock(var0, var2, var9);
            Map<Item, Integer> var11 = stock(var0, var3, var9);
            if (var8.entrySet()
               .stream()
               .anyMatch(var2x -> (Integer)var2x.getValue() > var10.getOrDefault(var2x.getKey(), 0) + var11.getOrDefault(var2x.getKey(), 0))) {
               return null;
            } else {
               var6.projects.put(var7.id, var7);
               var6.markDirty();
               return var7.id;
            }
         } else {
            return null;
         }
      } else {
         return null;
      }
   }

   static boolean reserved(ServerWorld var0, BlockPos var1) {
      return get(var0)
         .projects
         .values()
         .stream()
         .anyMatch(var1x -> (!var1x.finished()||var1x.hasScaffolds()) && exists(var0, var1x.id) && (var1x.positions.containsKey(var1) || var1x.scaffolds.values().stream().anyMatch(debt->debt.contains(var1)) || var1x.warehouse.equals(var1) || var1x.staging.equals(var1)));
   }

   static void retireFinishedVillages(ServerWorld var0, Set<UUID> var1) {
      BlueprintProjects var2 = get(var0);
      MinecraftServer var3 = var0.getServer();
      if (var2.projects
         .values()
         .removeIf(var3x -> var3x.autonomous && var3x.finished() && !var3x.hasScaffolds() && !var1.contains(var3x.id) && var3x.crew.keySet().stream().allMatch(var3xx -> {
            Entity var5;
            if ((var5 = var0.getEntity(var3xx)) instanceof LightUnitEntity) {
               LightUnitEntity var4 = (LightUnitEntity)var5;
               return var4.blueprintHeld(var3x.id).isEmpty();
            } else {
               return !LightUnitEconomy.ownedBy(var3, var3xx, var3x.crewOwner);
            }
         }))) {
         var2.markDirty();
      }
   }

   static Set<UUID> invalidateTerritory(ServerWorld world, UUID formerOwner, net.minecraft.util.math.ChunkPos parcel) {
      BlueprintProjects state = get(world);
      Set<UUID> removed = new HashSet<>();
      state.projects.entrySet().removeIf(entry -> {
         Project project = entry.getValue();
         if (!formerOwner.equals(project.employer)) return false;
         if (!TerritorialWorkInvalidation.contains(parcel, project.warehouse)
               && !TerritorialWorkInvalidation.contains(parcel, project.staging)
               && project.positions.keySet().stream().noneMatch(pos -> TerritorialWorkInvalidation.contains(parcel, pos))) return false;
         removed.add(entry.getKey());
         if(project.hosted) { project.cancelled=true; project.hostState="CANCEL_PENDING"; project.leases.clear(); return false; }
         // Position ownership just changed: clear the old leases, never place or return their physical cargo.
         project.leases.clear();
         return true;
      });
      if (!removed.isEmpty()) state.markDirty();
      return removed;
   }

   public static boolean exists(ServerWorld world, UUID project) {
      Project state = project == null ? null : get(world).projects.get(project);
      return state != null && state.parcelRepresentatives.stream().noneMatch(pos ->
            TerritoryTransferCleanup.revokedBinding(world, state.employer, pos, state.territoryEpoch));
   }

   private static boolean territoryRevoked(ServerWorld world, Project project) {
      return project.parcelRepresentatives.stream().anyMatch(pos ->
            TerritoryTransferCleanup.invalidatedBinding(world, project.employer, pos, project.territoryEpoch));
   }

   private static Predicate<BlockPos> permit(ServerWorld var0, BlueprintProjects.Project var1) {
      return pos -> !TerritoryTransferCleanup.fenced(var0, var1.employer, pos)
         && (var1.autonomous ? VillageSettlements.mayBuild(var0, var1.employer, pos)
                             : LandAuthority.mayDoExplicitWork(var0, var1.employer, pos));
   }

   private static void assignCrew(ServerWorld var0, BlueprintProjects.Project var1) {
      List<LightUnitEntity> var2 = var0.getEntitiesByClass(
         LightUnitEntity.class,
         new Box(var1.staging).expand(24.0),
         var2x -> !crewAssigned(var0, var2x.unitId()) && (var2x.blueprintAvailable(var1.foreman) || var2x.blueprintAvailable(var1.employer))
      );
      boolean var3 = var2.stream().anyMatch(var1x -> var1x.blueprintAvailable(var1.foreman));
      UUID var4 = var3 ? var1.foreman : var1.employer;
      List<LightUnitEntity> var5 = var2.stream()
         .filter(var1x -> var1x.blueprintAvailable(var4))
         .sorted(Comparator.<LightUnitEntity>comparingDouble(var1x -> var1x.getBlockPos().getSquaredDistance(var1.warehouse)).thenComparing(Entity::getUuid))
         .limit(8L)
         .toList();
      if (var5.size() < 2) {
         throw new IllegalArgumentException("至少需要两名同一归属的空闲轻量工人靠近工地，暂未开工。");
      } else {
         var1.crewOwner = var4;
         int var6 = 0;

         for (LightUnitEntity var7 : var5) {
            var1.crew.put(var7.unitId(), var6++ == 0);
         }
      }
   }

   private static Map<Item, Integer> remaining(BlueprintProjects.Project project) {
      return new HashMap<>(project.materialNeed);
   }

   private static Map<Item, Integer> stock(ServerWorld var0, BlockPos var1, Predicate<BlockPos> var2) {
      HashMap<Item, Integer> var3 = new HashMap<>();
      if (!LightWork.containerAvailable(var0, var1, var2)) {
         return var3;
      } else {
         LootableContainerBlockEntity var4 = LightWork.physicalContainer(var0, var1, null);
         if (var4 != null) {
            for (int var5 = 0; var5 < var4.size(); var5++) {
               ItemStack var6 = var4.getStack(var5);
               if (!var6.isEmpty() && !var6.hasNbt()) {
                  var3.merge(var6.getItem(), var6.getCount(), Integer::sum);
               }
            }
         }

         return var3;
      }
   }

   private static void reportMaterials(ServerPlayerEntity var0, String var1, String var2, Map<Item, Integer> var3) {
      List<Entry<Item, Integer>> var4 = var3.entrySet()
         .stream()
         .filter(var0x -> (Integer)var0x.getValue() > 0)
         .sorted(Comparator.comparing(var0x -> Registries.ITEM.getId((Item)var0x.getKey()).toString()))
         .toList();
      if (var4.isEmpty()) {
         say(var0, var1, var2 + "：无。");
      } else {
         for (int var5 = 0; var5 < var4.size(); var5 += 10) {
            MutableText var6 = Text.literal("【" + var1 + "】" + var2 + "：");

            for (Entry var7 : var4.subList(var5, Math.min(var5 + 10, var4.size()))) {
               if (!var6.getSiblings().isEmpty()) {
                  var6.append("，");
               }

               var6.append(Text.translatable(((Item)var7.getKey()).getTranslationKey())).append(" ×" + var7.getValue());
            }

            var0.sendMessage(var6, false);
         }
      }
   }

   static boolean cancel(ServerPlayerEntity var0, String var1) {
      BlueprintProjects var2 = get(var0.getServerWorld());
      Optional var3 = var2.projects
         .values()
         .stream()
         .filter(var2x -> var2x.employer.equals(var0.getUuid()) && var2x.id.toString().startsWith(var1))
         .findFirst();
      if (var3.isEmpty()) {
         return false;
      } else {
         BlueprintProjects.Project var4 = (BlueprintProjects.Project)var3.orElseThrow();
         if (var4.hosted) { var4.cancelled=true; var4.hostState="CANCEL_PENDING"; hostedTick(var0.getServerWorld(),var4); }
         else var2.projects.remove(var4.id);
         var2.markDirty();
         say(var0, var4.name, "已撤下工单；已施工方块和工人手上的实物保留。");
         return true;
      }
   }

   private static boolean scope(ServerWorld var0, BlueprintProjects.Project var1) {
      if (var1.cancelled || var1.hosted && (var0.getTime()>=var1.expiresAtTick || !"ACTIVE".equals(var1.hostState) || !ContractCompanions.frozen(var1.escrow,var1.employer,var1.foreman,var1.currency,new java.math.BigInteger(var1.amount))) || territoryRevoked(var0, var1)) return false;
      if (var1.hosted) return liveHostedContract(var0,var1);
      if (var1.validatedTick != var0.getTime()) {
         var1.validatedTick = var0.getTime();
         MinecraftServer var2 = var0.getServer();
         ServerPlayerEntity var3 = var2.getPlayerManager().getPlayer(var1.employer);
         ServerPlayerEntity var4 = var2.getPlayerManager().getPlayer(var1.foreman);
         var1.valid = var1.autonomous
            ? var3 != null
               && var3.getServerWorld() == var0
               && LightBuyerAccess.liveIndependent(var3)
               && LiveNobility.mayLead(var2, var1.foreman)
               && !explicitBusy(var2, var1.foreman)
               && VillageSettlements.mayRunRepair(var0, var1.employer, var1.id)
            : var3 != null && var3.getServerWorld() == var0 && var1.contract.equals(ConstructionWork.foremanContract(var3, var4));
      }

      return var1.valid;
   }

   public static BlockPos yieldStand(ServerWorld var0, LightUnitEntity var1, UUID var2) {
      if (var2 == null) {
         return null;
      } else {
         for (BlueprintProjects.Project var3 : get(var0).projects.values()) {
            if (!var3.finished() && var2.equals(var3.crewOwner) && var3.crew.containsKey(var1.unitId()) && scope(var0, var3)) {
               BlockPos var5 = var1.getBlockPos();
               int var6 = var3.cells.get(var3.done.nextClearBit(0)).pos().getY();
               if (Math.abs(var5.getY() - var6) <= 2) {
                  Box var7 = var1.getBoundingBox();
                  boolean var8 = false;

                  for (BlockPos var9 : BlockPos.iterate(var5.add(-1, -1, -1), var5.add(1, 2, 1))) {
                     Integer var11 = var3.positions.get(var9);
                     if (var11 != null && !var3.done.get(var11) && var9.getY() == var6 && var7.intersects(new Box(var9))) {
                        var8 = true;
                        break;
                     }
                  }

                  if (var8) {
                     Predicate var14 = permit(var0, var3);

                     for (int var15 = 1; var15 <= 5; var15++) {
                        for (int var16 = -var15; var16 <= var15; var16++) {
                           for (int var12 = -var15; var12 <= var15; var12++) {
                              if (Math.max(Math.abs(var16), Math.abs(var12)) == var15) {
                                 BlockPos var13 = var5.add(var16, 0, var12);
                                 if (!var3.positions.containsKey(var13)
                                    && !var3.positions.containsKey(var13.up())
                                    && !var13.equals(var3.staging)
                                    && !var13.equals(var3.warehouse)
                                    && WorkWalk.loaded(var0, var13)
                                    && WorkWalk.loaded(var0, var13.up())
                                    && WorkWalk.loaded(var0, var13.down())
                                    && var14.test(var13)
                                    && var0.getBlockState(var13).isAir()
                                    && var0.getBlockState(var13.up()).isAir()
                                    && var0.getBlockState(var13.down()).isSolidBlock(var0, var13.down())
                                    && var0.getOtherEntities(var1, new Box(var13).expand(0.2, 0.8, 0.2), var0x -> var0x.isAlive() && !var0x.isSpectator())
                                       .isEmpty()) {
                                    return var13;
                                 }
                              }
                           }
                        }
                     }
                  }
               }
            }
         }

         return null;
      }
   }

   public static BlueprintProjects.Order order(ServerWorld var0, LightUnitEntity var1, UUID var2, UUID var3, ItemStack var4) {
      BlueprintProjects var5 = get(var0);
      Iterator var7 = var5.projects.values().iterator();

      while (true) {
         BlueprintProjects.Project var6;
         while (true) {
            if (!var7.hasNext()) {
               return new BlueprintProjects.Order(BlueprintProjects.Condition.NONE, null);
            }

            var6 = (BlueprintProjects.Project)var7.next();
            if (var2 != null && (var6.foreman.equals(var2) || var6.employer.equals(var2)) && (!var6.autonomous || var6.id.equals(var3) || scope(var0, var6))) {
               if (!var6.finished()) {
                  if (!var6.crew.isEmpty() || !scope(var0, var6) || !var1.getBlockPos().isWithinDistance(var6.staging, 24.0)) {
                     break;
                  }

                  try {
                     assignCrew(var0, var6);
                     var5.markDirty();
                     break;
                  } catch (IllegalArgumentException var20) {
                  }
               } else if (var6.id.equals(var3) && var2.equals(var6.crewOwner)) {
                  if (!scope(var0, var6)) {
                     return status(var0, var6, BlueprintProjects.Condition.DENIED);
                  }

                  return new BlueprintProjects.Order(
                     BlueprintProjects.Condition.WORK, new BlueprintProjects.Task(var6.id, var6.staging, var4.getItem(), var4.getCount(), true)
                  );
               }
            }
         }

         Boolean var8 = var6.crew.get(var1.unitId());
         if (var8 != null && Objects.equals(var2, var6.crewOwner) && (var3 == null || var3.equals(var6.id))) {
            if (!scope(var0, var6)) {
               return status(var0, var6, BlueprintProjects.Condition.DENIED);
            } else if (WorkWalk.loaded(var0, var6.warehouse) && WorkWalk.loaded(var0, var6.staging)) {
               Predicate var9 = permit(var0, var6);
               if (!boxes(var0, var9, var6.warehouse, var6.staging)) {
                  return status(var0, var6, BlueprintProjects.Condition.DENIED);
               } else {
                  int var10 = var6.done.nextClearBit(0);
                  int var11 = var6.cells.get(var10).pos().getY();

                  if (!WorkWalk.loaded(var0, var6.cells.get(var10).pos())) return status(var0,var6,Condition.SLEEP);
                  if (var8) {
                     if (!var4.isEmpty()) {
                        return new BlueprintProjects.Order(
                           BlueprintProjects.Condition.WORK, new BlueprintProjects.Task(var6.id, var6.staging, var4.getItem(), var4.getCount(), true)
                        );
                     } else {
                        Map<Item, Integer> var21 = remaining(var6);
                        Map<Item, Integer> var22 = stock(var0, var6.staging, var9);
                        Map<Item, Integer> var14 = stock(var0, var6.warehouse, var9);
                        Map<Item, Integer> var15 = inTransit(var0, var6);
                        if (var21.entrySet()
                           .stream()
                           .noneMatch(
                              var3x -> var22.getOrDefault(var3x.getKey(), 0) + var14.getOrDefault(var3x.getKey(), 0) + var15.getOrDefault(var3x.getKey(), 0)
                                 > 0
                           )) {
                           reportMaterialsIfChanged(var0, var6, BlueprintProjects.Condition.NO_STOCK, var21);
                           return new BlueprintProjects.Order(BlueprintProjects.Condition.NO_STOCK, null);
                        } else {
                           for (var itemNeed : var21.entrySet().stream().sorted(Comparator.comparing(e -> Registries.ITEM.getId(e.getKey()).toString())).toList()) {
                              Item item=itemNeed.getKey();
                              int count=Math.min(16,itemNeed.getValue()-var22.getOrDefault(item,0)-var15.getOrDefault(item,0));
                              if(count>0&&var14.getOrDefault(item,0)>0)return new Order(Condition.WORK,new Task(var6.id,var6.warehouse,item,count,false));
                           }

                           return new BlueprintProjects.Order(BlueprintProjects.Condition.WORK, null);
                        }
                     }
                  } else {
                     return buildOrder(var0, var6, var1, var9, var4, var10, var11);
                  }
               }
            } else {
               return status(var0, var6, BlueprintProjects.Condition.SLEEP);
            }
         }
      }
   }

   private static BlueprintProjects.Order buildOrder(
      ServerWorld var0, BlueprintProjects.Project var1, LightUnitEntity var2, Predicate<BlockPos> var3, ItemStack var4, int var5, int var6
   ) {
      if(var6>var2.getBlockY()+2 && scaffoldCount(var2)<Math.min(16,var6-var2.getBlockY())) {
         if(!var4.isEmpty())return new Order(Condition.WORK,new Task(var1.id,var1.staging,var4.getItem(),var4.getCount(),true));
         return new Order(Condition.WORK,new Task(var1.id,var1.staging,net.minecraft.item.Items.DIRT,16,false,true));
      }
      Map<Item, Integer> var7 = var4.isEmpty() ? stock(var0, var1.staging, var3) : Map.of();
      boolean var8 = false;
      boolean var9 = false;

      for (int var10 : var1.queue.candidates()) {
         if (!var1.done.get(var10)) {
            BlueprintCatalog.Cell var11 = var1.cells.get(var10);
            if(!WorkWalk.loaded(var0,var11.pos()))continue;
            if(!var3.test(var11.pos()))return status(var0,var1,Condition.DENIED);
            BlockState var12 = var11.state();
            if (!BlueprintCatalog.follower(var12)) {
               BlueprintProjects.Lease var13 = var1.leases.get(var10);
               if (var13 == null || var13.expires() <= var0.getTime() || var13.worker().equals(var2.unitId())) {
                  if (!var0.getBlockState(var11.pos()).isAir()) {
                     if (!stateMatches(var12, var0.getBlockState(var11.pos()))) {
                        var9 = true;
                     } else {
                        BlockPos var17 = partner(var11);
                        if (var17 == null || var3.test(var17) && stateMatches(var1.cells.get(var1.positions.get(var17)).state(), var0.getBlockState(var17))) {
                           var1.complete(var10);
                           if (var17 != null) {
                              var1.complete(var1.positions.get(var17));
                           }

                           get(var0).markDirty();
                           return new BlueprintProjects.Order(BlueprintProjects.Condition.WORK, null);
                        }

                        var9 = true;
                     }
                  } else if (!ready(var0, var1, var11, var3)) {
                     var9 = true;
                  } else {
                     Item var14 = BlueprintCatalog.item(var12);
                     int var15 = BlueprintCatalog.cost(var12);
                     if (var4.isEmpty() || var4.isOf(var14) && var4.getCount() >= var15) {
                        if (!var4.isEmpty() || var7.getOrDefault(var14, 0) >= var15) {
                           if (var13 == null || var13.expires() <= var0.getTime()) {
                              var1.leases.put(var10, new BlueprintProjects.Lease(var2.unitId(), var0.getTime() + 160L));
                           }

                           return new BlueprintProjects.Order(
                              BlueprintProjects.Condition.WORK,
                              new BlueprintProjects.Task(var1.id, var4.isEmpty() ? var1.staging : var11.pos(), var14, var15, false)
                           );
                        }

                        var8 = true;
                     }
                  }
               }
            }
         }
      }

      if (!var4.isEmpty()) {
         return new BlueprintProjects.Order(
            BlueprintProjects.Condition.WORK, new BlueprintProjects.Task(var1.id, var1.staging, var4.getItem(), var4.getCount(), true)
         );
      } else if (var8) {
         Map<Item, Integer> var16 = remaining(var1);
         stock(var0, var1.staging, var3).forEach((var1x, var2x) -> var16.computeIfPresent(var1x, (var1xx, var2xx) -> var2xx - var2x));
         stock(var0, var1.warehouse, var3).forEach((var1x, var2x) -> var16.computeIfPresent(var1x, (var1xx, var2xx) -> var2xx - var2x));
         inTransit(var0, var1).forEach((var1x, var2x) -> var16.computeIfPresent(var1x, (var1xx, var2xx) -> var2xx - var2x));
         if (var16.values().stream().anyMatch(var0x -> var0x > 0)) {
            reportMaterialsIfChanged(var0, var1, BlueprintProjects.Condition.NO_STOCK, var16);
            return new BlueprintProjects.Order(BlueprintProjects.Condition.NO_STOCK, null);
         } else {
            return new BlueprintProjects.Order(BlueprintProjects.Condition.WORK, null);
         }
      } else {
         return var9 ? status(var0, var1, BlueprintProjects.Condition.BLOCKED) : new BlueprintProjects.Order(BlueprintProjects.Condition.WORK, null);
      }
   }

   private static final class ScaffoldAction {
      final int height; final boolean teardown; BlockPos root;
      final dev.societybots.survival.TaskNode<dev.societybots.survival.ScaffoldUp.Context> node;
      ScaffoldAction(int height,boolean teardown){this.height=height;this.teardown=teardown;node=teardown?new dev.societybots.survival.ScaffoldTearDown():new dev.societybots.survival.ScaffoldUp(height);}
   }

   /** Soft natural terrain that upward scaffold may convert to dirt footing (live: grass roof over under-slab staging). */
   static boolean softNaturalScaffoldClearable(net.minecraft.block.BlockState state) {
      var b = state.getBlock();
      return b == Blocks.GRASS_BLOCK || b == Blocks.DIRT || b == Blocks.COARSE_DIRT || b == Blocks.ROOTED_DIRT
         || b == Blocks.PODZOL || b == Blocks.MYCELIUM || b == Blocks.MOSS_BLOCK
         || b == Blocks.SNOW || b == Blocks.SNOW_BLOCK || b == Blocks.DIRT_PATH;
   }

   /**
    * Hosted construction allows require the target cell to be replaceable (Land ConstructionPermits).
    * Soft natural feet already occupied by grass/dirt fail that gate forever, so soft conversion must
    * not ask allows — same rationale as soft ceiling clearance to AIR (t506u live 203,87,125).
    * Air feet still need allows before placing new footing.
    */
   static boolean scaffoldFeetRequiresConstructionAllows(net.minecraft.block.BlockState at) {
      return at.isAir() || !softNaturalScaffoldClearable(at);
   }

   private static int scaffoldCount(LightUnitEntity worker){int count=0;var inv=worker.engineeringSupplies();for(int i=0;i<inv.size();i++)if(inv.getStack(i).isOf(net.minecraft.item.Items.DIRT)&&!inv.getStack(i).hasNbt())count+=inv.getStack(i).getCount();return count;}
   public static boolean stashScaffold(LightUnitEntity worker,Task task,ItemStack stack){
      if(!task.scaffold())return false;
      var remainder=worker.engineeringSupplies().addStack(stack);if(!remainder.isEmpty())worker.dropStack(remainder);return true;
   }
   /** Horizontal Manhattan reach for climb/teardown. Live plains_house staging→first cell is ~7 (> old 5). */
   static final int SCAFFOLD_HORIZONTAL = 12;
   public static boolean scaffoldStep(ServerWorld world,LightUnitEntity worker,UUID owner,Task task){
      var p=get(world).projects.get(task.project());if(p==null||!p.crew.containsKey(worker.unitId())||!Objects.equals(owner,p.crewOwner)||!scope(world,p))return false;
      var debt=p.scaffolds.get(worker.unitId());
      int horizontal=Math.abs(task.pos().getX()-worker.getBlockX())+Math.abs(task.pos().getZ()-worker.getBlockZ());
      boolean down=task.deliver()||isBox(world,task)||horizontal>SCAFFOLD_HORIZONTAL;
      if(down && debt!=null&&!debt.isEmpty()) {p.scaffoldActions.compute(worker.unitId(),(id,a)->a!=null&&a.teardown?a:new ScaffoldAction(0,true));return true;}
      if(!isBox(world,task)&&task.pos().getY()>worker.getBlockY()+2&&horizontal<=SCAFFOLD_HORIZONTAL){
         p.scaffoldActions.putIfAbsent(worker.unitId(),new ScaffoldAction(task.pos().getY(),false));return true;
      }
      return p.scaffoldActions.containsKey(worker.unitId());
   }

   static BlockPos scaffoldPillarYieldStand(BlockPos root, BlockPos feet, Predicate<BlockPos> usable) {
      for (var direction : Type.HORIZONTAL) {
         var side = feet.offset(direction);
         if (side.getX() == root.getX() && side.getZ() == root.getZ()) continue;
         if (usable.test(side)) return side;
         if (usable.test(side.down())) return side.down();
      }
      return null;
   }

   static boolean ownsScaffoldFooting(BlockPos root, BlockPos feet, java.util.Deque<BlockPos> debt) {
      return root.equals(feet) && debt != null && root.down().equals(debt.peekLast());
   }

   private static void scaffoldMountOntoFooting(LightUnitEntity worker, BlockPos root) {
      // A no-jump placement fills the worker's current feet cell.
      if (worker.getY() < root.getY() + 1.0) {
         worker.setPosition(Vec3d.ofBottomCenter(root.up()));
         worker.setOnGround(true);
      }
   }

   private static boolean scaffoldPillarBlockedByEntity(ServerWorld world, Project p, LightUnitEntity worker,
                                                        BlockPos root, Predicate<BlockPos> allowed) {
      var occupants = world.getOtherEntities(worker, new Box(root), Entity::isAlive);
      if (occupants.isEmpty()) return false;
      boolean ownsFooting = ownsScaffoldFooting(root, worker.getBlockPos(), p.scaffolds.get(worker.unitId()));
      LightUnitEntity yielding = null;
      for (var other : occupants) {
         if (!(other instanceof LightUnitEntity mate) || !p.crew.containsKey(mate.unitId())) return true;
         if (ownsFooting) continue;
         if (!mate.getNavigation().isIdle()) return true;
         var climb = p.scaffoldActions.get(mate.unitId());
         if (climb != null && !climb.teardown && ownsScaffoldFooting(root, mate.getBlockPos(), p.scaffolds.get(mate.unitId()))) return true;
         if (mate.engineeringReady()) yielding = mate;
      }
      // The builder standing on its own last footing keeps the column even on a narrow pillar.
      if (ownsFooting) return false;

      // Before the first footing, move one idle teammate at a time. A yielding worker must
      // finish stepping clear instead of sending the waiting builder back the other way.
      if (yielding != null && worker.getNavigation().isIdle()) {
         var mate = yielding;
         var stand = scaffoldPillarYieldStand(root, mate.getBlockPos(), pos ->
            WalkTerrain.standable(world, pos) && allowed.test(pos) && allowed.test(pos.up())
               && world.getOtherEntities(mate, new Box(pos).stretch(0, 1, 0), Entity::isAlive).isEmpty());
         if (stand != null) mate.engineeringApproachFooting(world, stand);
      }
      return true;
   }

   private static void scaffoldTick(ServerWorld world){
      for(var p:get(world).projects.values()) {
         if(p.finished())p.scaffolds.forEach((worker,debt)->{if(!debt.isEmpty())p.scaffoldActions.putIfAbsent(worker,new ScaffoldAction(0,true));});
         for(var entry:List.copyOf(p.scaffoldActions.entrySet())) {
            if(!(world.getEntity(entry.getKey()) instanceof LightUnitEntity worker)||!worker.engineeringReady()||!LightUnitEconomy.ownedBy(world.getServer(),entry.getKey(),p.crewOwner)||!scope(world,p))continue;
            var action=entry.getValue();var debt=p.scaffolds.computeIfAbsent(entry.getKey(),k->new java.util.ArrayDeque<>());var allowed=permit(world,p);
            var context=new dev.societybots.survival.ScaffoldUp.Context(){
               public int height(){return worker.getBlockY()+2;}
               public boolean hasDebt(){return !debt.isEmpty();}
               public boolean pillar(){
                  if(action.root==null){if(!worker.isOnGround())return false;action.root=worker.getBlockPos().toImmutable();}
                  var root=action.root;
                  if(TerritoryTransferCleanup.invalidatedBinding(world,p.employer,root,p.territoryEpoch)||p.positions.containsKey(root)||root.equals(p.staging)||root.equals(p.warehouse)
                     ||!WorkWalk.loaded(world,root)||!world.getBlockState(root.down()).isFullCube(world,root.down())||!world.getFluidState(root).isEmpty())return false;
                  if(scaffoldPillarBlockedByEntity(world,p,worker,root,allowed)){
                     action.root=null; // A yielding worker must retry from its new feet.
                     return false;
                  }
                  // Soft natural ceilings above the feet block headroom for the jump/place gate (live: grass/dirt at y89 over under-slab crews).
                  // Must run before allows(root.up(2)) gate: that same soft ceiling is what fails hosted allows mid-climb.
                  // Clear to AIR (passage). Do not convert headroom to solid dirt — that still blocks the climb (t504u 31ec6b8).
                  for(int dy=1;dy<=2;dy++){
                     var ceiling=root.up(dy);
                     if(p.positions.containsKey(ceiling)||ceiling.equals(p.staging)||ceiling.equals(p.warehouse)||!WorkWalk.loaded(world,ceiling)||!allowed.test(ceiling)
                        ||!world.getFluidState(ceiling).isEmpty())continue;
                     var ceil=world.getBlockState(ceiling);
                     if(ceil.isAir()||!softNaturalScaffoldClearable(ceil))continue;
                     // Passage clearance is not blueprint placement; do not require allows(ceiling) beyond permit AABB.
                     worker.getNavigation().stop();
                     if(!throttle(world,false,1))return false;
                     if(world.setBlockState(ceiling,Blocks.AIR.getDefaultState(),3)){
                        // Prior grass→dirt mistake may have recorded this cell as dirt footing debt; drop it.
                        debt.remove(ceiling);
                        action.root=null;get(world).markDirty();return true;
                     }
                     return false;
                  }
                  if(!allowed.test(root)||!allowed.test(root.up(2)))return false;
                  var at=world.getBlockState(root);
                  // Soft feet conversion is clearance into footing, not blueprint placement.
                  // LandApi.allowsConstructionPlacement passes isReplaceable; grass/dirt fail forever (t506u).
                  if(p.hosted){
                     if(scaffoldFeetRequiresConstructionAllows(at)&&!ContractCompanions.allows(world,worker.unitId(),root))return false;
                     if(!ContractCompanions.allows(world,worker.unitId(),root.up(2)))return false;
                  }
                  boolean convertSoft=!at.isAir()&&softNaturalScaffoldClearable(at);
                  if(!at.isAir()&&!convertSoft)return false;
                  int slot=-1;
                  if(!convertSoft){
                     for(int i=0;i<worker.engineeringSupplies().size();i++)if(worker.engineeringSupplies().getStack(i).isOf(net.minecraft.item.Items.DIRT)&&!worker.engineeringSupplies().getStack(i).hasNbt()){slot=i;break;}
                     if(slot<0)return false;
                  }
                  worker.getNavigation().stop();
                  // Soft conversion at feet does not require a jump that the ceiling would block.
                  // After soft headroom is already AIR, light workers stay on the floor; requiring jump before
                  // dirt footing deadlocks with empty scaffold debt (t504u 75ab58d).
                  boolean headroomOpen=world.getBlockState(root.up()).isAir()&&world.getBlockState(root.up(2)).isAir();
                  if(!convertSoft&&!headroomOpen){
                     worker.getJumpControl().setActive();
                     if(worker.getY()<root.getY()+1.01)return false;
                  }
                  if(!convertSoft&&headroomOpen&&!worker.isOnGround())return false;
                  if(!throttle(world,false,1))return false;
                  // Consume plain dirt supplies but place coarse dirt so outdoor grass cannot reclaim the pillar.
                  if(world.setBlockState(root,Blocks.COARSE_DIRT.getDefaultState(),3)){
                     scaffoldMountOntoFooting(worker,root);
                     if(!convertSoft)worker.engineeringSupplies().getStack(slot).decrement(1);
                     debt.addLast(root);action.root=null;get(world).markDirty();return true;
                  }return false;
               }
               public boolean tearLast(){
                  var block=debt.peekLast();if(block==null)return true;
                  if(TerritoryTransferCleanup.invalidatedBinding(world,p.employer,block,p.territoryEpoch)||!allowed.test(block)||!WorkWalk.loaded(world,block)||p.hosted&&!ContractCompanions.allows(world,worker.unitId(),block))return false;
                  if(!(world.getBlockState(block).isOf(Blocks.DIRT)||world.getBlockState(block).isOf(Blocks.COARSE_DIRT))){debt.removeLast();get(world).markDirty();return true;}
                  if(!worker.isOnGround()||!block.isWithinDistance(worker.getEyePos(),4.0)||!world.getFluidState(block.down()).isEmpty()
                     ||!world.getBlockState(block.down()).isFullCube(world,block.down())||!world.getOtherEntities(worker,new Box(block).stretch(0,2,0),Entity::isAlive).isEmpty()
                     ||p.positions.containsKey(block)||!throttle(world,true,1))return false;
                  if(world.breakBlock(block,false,worker)) {var remainder=worker.engineeringSupplies().addStack(new ItemStack(net.minecraft.item.Items.DIRT));if(!remainder.isEmpty())worker.dropStack(remainder);debt.removeLast();get(world).markDirty();return true;}return false;
               }
            };
            if(action.node.tickTree(context))p.scaffoldActions.remove(entry.getKey());
         }
      }
   }

   private static boolean ready(ServerWorld var0, BlueprintProjects.Project var1, BlueprintCatalog.Cell var2, Predicate<BlockPos> var3) {
      BlockPos var4 = var2.pos();
      BlockState var5 = var2.state();

      Direction[] var9;
      for (Direction var6 : var9 = Direction.values()) {
         if (!WorkWalk.loaded(var0, var4.offset(var6))) {
            return false;
         }
      }

      if (var3.test(var4) && var5.canPlaceAt(var0, var4)) {
         BlockPos var10 = partner(var2);
         if (var10 == null || var3.test(var10) && var0.getBlockState(var10).isAir()) {
            if (var5.isOf(Blocks.WATER)) {
               if (!var0.getBlockState(var4.down()).isSolidBlock(var0, var4.down())) {
                  return false;
               }

               for (Direction var11 : Type.HORIZONTAL) {
                  BlockPos var13 = var4.offset(var11);
                  if (!var3.test(var13) && !var0.getBlockState(var13).isSolidBlock(var0, var13)) {
                     return false;
                  }
               }
            }

            return true;
         } else {
            return false;
         }
      } else {
         return false;
      }
   }

   static boolean stateMatches(BlockState var0, BlockState var1) {
      return var0.equals(var1) || var0.isOf(Blocks.WATER) && var1.isOf(Blocks.WATER);
   }

   public static BlueprintProjects.Escort escort(ServerWorld var0, UUID var1, UUID var2, BlockPos var3) {
      MilitaryWork.LightOrder var4 = MilitaryWork.lightOrder(var0, var1, var2, var3);
      return var4 == null ? null : new BlueprintProjects.Escort(var4.point(), var4.stop());
   }


   /** Land construction AABB for a hosted project: blueprint cells union warehouse and staging. */
   static BlockPos[] hostedPermitBounds(Project p) {
      int minX=Math.min(Math.min(p.cells.stream().mapToInt(c->c.pos().getX()).min().orElseThrow(), p.warehouse.getX()), p.staging.getX());
      int minY=Math.min(Math.min(p.cells.stream().mapToInt(c->c.pos().getY()).min().orElseThrow(), p.warehouse.getY()), p.staging.getY());
      int minZ=Math.min(Math.min(p.cells.stream().mapToInt(c->c.pos().getZ()).min().orElseThrow(), p.warehouse.getZ()), p.staging.getZ());
      int maxX=Math.max(Math.max(p.cells.stream().mapToInt(c->c.pos().getX()).max().orElseThrow(), p.warehouse.getX()), p.staging.getX());
      int maxY=Math.max(Math.max(p.cells.stream().mapToInt(c->c.pos().getY()).max().orElseThrow(), p.warehouse.getY()), p.staging.getY());
      int maxZ=Math.max(Math.max(p.cells.stream().mapToInt(c->c.pos().getZ()).max().orElseThrow(), p.warehouse.getZ()), p.staging.getZ());
      return new BlockPos[]{new BlockPos(minX,minY,minZ), new BlockPos(maxX,maxY,maxZ)};
   }
   public static boolean mayTraverse(ServerWorld world,UUID worker,BlockPos point){
      for(var p:get(world).projects.values())if(mayTraverse(p,worker,point,
         () -> scope(world,p) && LightUnitEconomy.ownedBy(world.getServer(),worker,p.crewOwner),
         // Hosted Land construction permits cover blueprint cells only. Approach footing, staging and
         // warehouse stay under mayDoExplicitWork (permit); requiring allows() there blocks haul when
         // boxes sit below the house Y-range (live QA: permit y90-96 vs staging y84 / warehouse y82).
         pos -> permit(world,p).test(pos) && (!p.hosted || !p.positions.containsKey(pos) || ContractCompanions.allows(world,worker,pos)),
         pos -> WalkTerrain.loaded(world,pos) && !TerritoryTransferCleanup.fenced(world,p.employer,pos)
            && !LiveWars.workSealed(world,pos) && world.getBlockState(pos).isAir()
            && !LandAuthority.hasForeignTitle(world,p.employer,pos)))return true;return false;
   }

   /** Travel through project air does not grant permission to place, break or open containers. */
   static boolean mayTraverse(Project project,UUID worker,BlockPos point,BooleanSupplier scopedOwner,
                              Predicate<BlockPos> workPermit,Predicate<BlockPos> airTravel) {
      return project.crew.containsKey(worker) && (!project.finished()||project.hasScaffolds())
         && scopedOwner.getAsBoolean()
         && (!project.finished() && project.travelBounds.contains(point.getX()+0.5,point.getY()+0.5,point.getZ()+0.5)
               && airTravel.test(point) || workPermit.test(point));
   }

   public static boolean crewAssigned(ServerWorld var0, UUID var1) {
      return get(var0).projects.values().stream().anyMatch(var2 -> (!var2.finished()||var2.hasScaffolds()) && exists(var0, var2.id) && var2.crew.containsKey(var1) && (!var2.autonomous || scope(var0, var2)));
   }

   public static boolean isBox(ServerWorld var0, BlueprintProjects.Task var1) {
      BlueprintProjects.Project var2 = get(var0).projects.get(var1.project());
      return var2 != null && (var2.warehouse.equals(var1.pos()) || var2.staging.equals(var1.pos()));
   }

   /** A builder returning unusable cargo must be able to free its hand beside staging. */
   public static boolean recoverDelivery(ServerWorld world, LightUnitEntity worker, UUID owner, Task task, ItemStack carried) {
      var project = get(world).projects.get(task.project());
      return recoverDelivery(project, worker.unitId(), owner, task,
         () -> scope(world, project) && worker.isAlive() && !carried.isEmpty()
            && task.pos().isWithinDistance(worker.getPos(), 3.2),
         () -> project.warehouse.isWithinDistance(worker.getPos(), 3.2)
            && (!project.autonomous || VillageSettlements.ownedStore(world, project.employer, project.warehouse))
               ? LightWork.put(world, project.warehouse, permit(world, project), carried) : 0,
         () -> {
            if (worker.dropStack(carried.copy()) == null) return false;
            carried.setCount(0);
            return true;
         });
   }

   static boolean recoverDelivery(Project project, UUID worker, UUID owner, Task task, BooleanSupplier ready,
                                  IntSupplier warehousePut, BooleanSupplier drop) {
      return project != null && Boolean.FALSE.equals(project.crew.get(worker))
         && Objects.equals(owner, project.crewOwner) && task.project().equals(project.id)
         && task.deliver() && task.pos().equals(project.staging) && ready.getAsBoolean()
         && (warehousePut.getAsInt() > 0 || drop.getAsBoolean());
   }

   public static boolean act(ServerWorld var0, LightUnitEntity var1, UUID var2, BlueprintProjects.Task var3, ItemStack var4) {
      BlueprintProjects var5 = get(var0);
      BlueprintProjects.Project var6 = var5.projects.get(var3.project());
      if (var6 != null
         && var6.crew.containsKey(var1.unitId())
         && scope(var0, var6)
         && var2.equals(var6.crewOwner)
         && var1.isAlive()
         && var3.pos().isWithinDistance(var1.getPos(), 3.2)) {
         Predicate var7 = permit(var0, var6);
         if (boxes(var0, var7, var6.warehouse, var6.staging)
            && var7.test(var3.pos())
            && (
               !var6.autonomous
                  || VillageSettlements.ownedStore(var0, var6.employer, var6.warehouse)
                     && VillageSettlements.ownedStore(var0, var6.employer, var6.staging)
                     && VillageSettlements.constructionClear(var0, var6.employer, var3.pos())
            )) {
            if (var6.hosted && !var3.deliver() && !ContractCompanions.allows(var0,var1.unitId(),var3.pos())) return false;
            if (var3.deliver()) {
               return var3.pos().equals(var6.staging) && LightWork.put(var0, var6.staging, var7, var4) > 0;
            } else if (var4.isOf(var3.item()) && var4.getCount() >= var3.count() && !var4.hasNbt()) {
               Integer var8 = var6.positions.get(var3.pos());
               if (var8 != null && !var6.done.get(var8)) {
                  BlueprintProjects.Lease var9 = var6.leases.get(var8);
                  if (var9 != null && var9.expires() > var0.getTime() && var9.worker.equals(var1.unitId())) {
                     BlueprintCatalog.Cell var10 = var6.cells.get(var8);
                     BlockPos var11 = var10.pos();
                     BlockState var12 = var10.state();
                     if (var6.queue.ready(var8) && ready(var0, var6, var10, var7) && usable(var0, var11, var12, var1)
                        )
                      {
                        BlockPos var13 = partner(var10);
                        int var14 = var13 == null ? -1 : var6.positions.get(var13);
                        BlockState var15 = var14 < 0 ? null : var6.cells.get(var14).state();
                        if ((var13 == null || !var6.hosted || ContractCompanions.allows(var0,var1.unitId(),var13)) && (var13 == null
                           || usable(var0, var13, var15, var1) && (!var6.autonomous || VillageSettlements.constructionClear(var0, var6.employer, var13)))) {
                           if (!throttle(var0, false, var13 == null ? 1 : 2)) return false;
                           var4.decrement(var3.count());
                           if (!var0.setBlockState(var11, var12, 2)) {
                              var4.increment(var3.count());
                              return false;
                           } else if (var13 != null && !var0.setBlockState(var13, var15, 2)) {
                              var0.setBlockState(var11, Blocks.AIR.getDefaultState(), 2);
                              var4.increment(var3.count());
                              return false;
                           } else {
                              if (var12.isOf(Blocks.WATER)) {
                                 var0.scheduleFluidTick(var11, Fluids.WATER, 5);
                              }

                              if (var12.isOf(Blocks.WATER)) {
                                 var1.blueprintEmptyBucket();
                              }

                              if (var6.autonomous) {
                                 VillageSettlements.rememberConstruction(var0, var6.employer, var11, var12);
                                 if (var13 != null) {
                                    VillageSettlements.rememberConstruction(var0, var6.employer, var13, var15);
                                 }
                              }

                              var6.complete(var8);
                              if (var14 >= 0) {
                                 var6.complete(var14);
                              }

                              var5.markDirty();
                              var6.reported = BlueprintProjects.Condition.WORK;
                              if (var6.finished()) {
                                 status(var0, var6, BlueprintProjects.Condition.DONE);
                              }

                              return true;
                           }
                        } else {
                           return false;
                        }
                     } else {
                        return false;
                     }
                  } else {
                     return false;
                  }
               } else {
                  return false;
               }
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

   static boolean placeHome(ServerWorld var0, BlueprintCatalog.Cell var1, BlueprintCatalog.Cell var2, ItemStack var3, Predicate<BlockPos> var4, LightUnitEntity placer) {
      BlockPos var5 = var1.pos();
      BlockState var6 = var1.state();
      int var7 = BlueprintCatalog.cost(var6);
      if (!var3.isEmpty() && var3.getCount() >= var7 && !var3.hasNbt() && var3.isOf(BlueprintCatalog.item(var6)) && !var6.isOf(Blocks.WATER) && var4.test(var5)
         )
       {
         Direction[] var11;
         for (Direction var8 : var11 = Direction.values()) {
            if (!WorkWalk.loaded(var0, var5.offset(var8))) {
               return false;
            }
         }

         if (var6.canPlaceAt(var0, var5) && usable(var0, var5, var6, placer)) {
            if (var2 == null || var4.test(var2.pos()) && usable(var0, var2.pos(), var2.state(), placer)) {
               var3.decrement(var7);
               if (!var0.setBlockState(var5, var6, 2)) {
                  var3.increment(var7);
                  return false;
               } else if (var2 != null && !var0.setBlockState(var2.pos(), var2.state(), 2)) {
                  var0.setBlockState(var5, Blocks.AIR.getDefaultState(), 2);
                  var3.increment(var7);
                  return false;
               } else {
                  return true;
               }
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

   static BlockPos homePartner(BlueprintCatalog.Cell var0) {
      return partner(var0);
   }

   private static boolean usable(ServerWorld var0, BlockPos var1, BlockState var2, Entity exclude) {
      return var0.getBlockState(var1).isAir() && var2.getCollisionShape(var0, var1).isEmpty()
         || var0.getBlockState(var1).isAir() && !occupiedByOther(
            var0.getOtherEntities(null, new Box(var1), var0x -> var0x.isAlive() && !var0x.isSpectator()), exclude);
   }

   static <T> boolean occupiedByOther(List<T> occupants, T exclude) {
      return occupants.stream().anyMatch(occupant -> occupant != exclude);
   }

   public static ItemStack take(ServerWorld var0, LightUnitEntity var1, UUID var2, BlueprintProjects.Task var3) {
      BlueprintProjects.Project var4 = get(var0).projects.get(var3.project());
      if (var4 != null
         && var4.crew.containsKey(var1.unitId())
         && scope(var0, var4)
         && var2.equals(var4.crewOwner)
         && !var3.deliver()
         && isBox(var0, var3)
         && var3.pos().isWithinDistance(var1.getPos(), 3.2)) {
         Predicate var5 = permit(var0, var4);
         return boxes(var0, var5, var4.warehouse, var4.staging)
               && (
                  !var4.autonomous
                     || VillageSettlements.ownedStore(var0, var4.employer, var4.warehouse)
                        && VillageSettlements.ownedStore(var0, var4.employer, var4.staging)
                        && VillageSettlements.constructionClear(var0, var4.employer, var3.pos())
               )
            ? LightWork.take(var0, var3.pos(), var5, var1x -> var1x.isOf(var3.item()) && !var1x.hasNbt(), var3.count())
            : ItemStack.EMPTY;
      } else {
         return ItemStack.EMPTY;
      }
   }

   public static void routeBlocked(ServerWorld var0, BlueprintProjects.Task var1) {
      BlueprintProjects.Project var2 = get(var0).projects.get(var1.project());
      if (var2 != null) {
         status(var0, var2, BlueprintProjects.Condition.BLOCKED);
      }
   }

   private static BlueprintProjects.Order status(ServerWorld var0, BlueprintProjects.Project var1, BlueprintProjects.Condition var2) {
      if (var1.reported != var2) {
         var1.reported = var2;
         ServerPlayerEntity var3 = var0.getServer().getPlayerManager().getPlayer(var1.employer);
         if (var3 != null) {
            say(var3, var1.name, switch (var2) {
               case DONE -> "东家，照图完工，共 " + var1.cells.size() + " 格。";
               case SLEEP -> "工地或料箱未加载，暂不施工。";
               case DENIED -> "东家，工头合约或领地、料箱权限变了，先停手。";
               default -> "";
               case BLOCKED -> "东家，路被堵了，或下一格放不下，先停手。";
            });
         }
      }

      return new BlueprintProjects.Order(var2, null);
   }

   private static Map<Item, Integer> inTransit(ServerWorld var0, BlueprintProjects.Project var1) {
      HashMap<Item, Integer> var2 = new HashMap<>();

      for (UUID var3 : var1.crew.keySet()) {
         Entity var6;
         if ((var6 = var0.getEntity(var3)) instanceof LightUnitEntity) {
            LightUnitEntity var5 = (LightUnitEntity)var6;
            if (LightUnitEconomy.ownedBy(var0.getServer(), var3, var1.crewOwner)) {
               ItemStack var7 = var5.blueprintHeld(var1.id);
               if (!var7.isEmpty()) {
                  var2.merge(var7.getItem(), var7.getCount(), Integer::sum);
               }
            }
         }
      }

      return var2;
   }

   private static void reportMaterialsIfChanged(ServerWorld var0, BlueprintProjects.Project var1, BlueprintProjects.Condition var2, Map<Item, Integer> var3) {
      if (var1.reported != var2) {
         var1.reported = var2;
         ServerPlayerEntity var4 = var0.getServer().getPlayerManager().getPlayer(var1.employer);
         if (var4 != null) {
            reportMaterials(var4, var1.name, "缺料停工", var3);
         }
      }
   }

   private static void say(ServerPlayerEntity var0, String var1, String var2) {
      var0.sendMessage(Text.literal("【" + var1 + "】" + var2), false);
   }

   @Override
   public NbtCompound writeNbt(NbtCompound nbt) {
      NbtList var2 = new NbtList();

      for (BlueprintProjects.Project var3 : this.projects.values()) {
         NbtCompound var5 = new NbtCompound();
         var5.putUuid("id", var3.id);
         var5.putUuid("owner", var3.employer);
         var5.putUuid("foreman", var3.foreman);
         var5.putUuid("contract", var3.contract);
         var5.putBoolean("autonomous", var3.autonomous);
         if(var3.hosted) new HostedProjectRecord(var3.id,var3.employer,var3.foreman,var3.contract,var3.escrow,new java.math.BigInteger(var3.amount),var3.currency,var3.cancelled,var3.expiresAtTick).write(var5);
         var5.putLong("territoryEpoch", var3.territoryEpoch);
         var5.putString("name", var3.name);
         var5.putLong("warehouse", var3.warehouse.asLong());
         var5.putLong("staging", var3.staging.asLong());
         var5.putLongArray("finished", var3.done.toLongArray());
         var5.putInt("revision", var3.revision);
         ProjectProgress.write(var5,var3.queue);
         NbtList scaffoldRows=new NbtList();
         var3.scaffolds.forEach((worker,debt)->{ var r=new NbtCompound();r.putUuid("worker",worker);r.putLongArray("blocks",debt.stream().mapToLong(BlockPos::asLong).toArray());scaffoldRows.add(r); });
         var5.put("scaffolds",scaffoldRows);
         NbtList var6 = new NbtList();
         var3.crew.forEach((var1, var2x) -> {
            NbtCompound var3x = new NbtCompound();
            var3x.putUuid("id", var1);
            var3x.putBoolean("haul", var2x);
            var3.permits.write(var1, var3x);
            var6.add(var3x);
         });
         if (var3.crewOwner != null) {
            var5.putUuid("crewOwner", var3.crewOwner);
         }

         var5.put("crew", var6);
         NbtList var7 = new NbtList();

         for (BlueprintCatalog.Cell var8 : var3.cells) {
            NbtCompound var10 = new NbtCompound();
            var10.putLong("pos", var8.pos().asLong());
            var10.put("block", NbtHelper.fromBlockState(var8.state()));
            var7.add(var10);
         }

         var5.put("queue", var7);
         var2.add(var5);
      }

      nbt.put("projects", var2);
      return nbt;
   }

   static BlueprintProjects read(NbtCompound var0) {
      BlueprintProjects var1 = new BlueprintProjects();
      NbtList var2 = var0.getList("projects", 10);

      for (int var3 = 0; var3 < Math.min(24, var2.size()); var3++) {
         try {
            NbtCompound var4 = var2.getCompound(var3);
            NbtList var5 = var4.getList("queue", 10);
            if (!var5.isEmpty()) {
               ArrayList var6 = new ArrayList();

               for (int var7 = 0; var7 < var5.size(); var7++) {
                  NbtCompound var8 = var5.getCompound(var7);
                  BlockState var9 = NbtHelper.toBlockState(Registries.BLOCK.getReadOnlyWrapper(), var8.getCompound("block"));
                  if (!BlueprintCatalog.safe(var9)) {
                     throw new IllegalArgumentException("invalid saved block");
                  }

                  var6.add(new BlueprintCatalog.Cell(BlockPos.fromLong(var8.getLong("pos")), var9));
               }

               BlueprintProjects.Project var13 = new BlueprintProjects.Project(
                  var4.getUuid("id"),
                  var4.getUuid("owner"),
                  var4.getUuid("foreman"),
                  var4.getUuid("contract"),
                  var4.getString("name"),
                  BlockPos.fromLong(var4.getLong("warehouse")),
                  BlockPos.fromLong(var4.getLong("staging")),
                  var6
               );
               var13.revision=var4.getInt("revision");
               var13.autonomous = var4.getBoolean("autonomous");
               var13.hosted=var4.getBoolean("hosted"); var13.cancelled=var4.getBoolean("cancelled");
               var13.escrow=var4.getString("escrow"); var13.amount=var4.getString("amount"); var13.currency=var4.getString("currency");
               if(var13.hosted) HostedProjectRecord.read(var4);
               var13.expiresAtTick=var4.getLong("expiresAtTick");
               var13.hostState="PREPARING";
               var13.territoryEpoch = var4.getLong("territoryEpoch");
               BitSet var14 = ProjectProgress.read(var4,var13.queue);
               if(var14.length()>var6.size())throw new IllegalArgumentException("saved progress out of bounds");

               for (int var15 = var14.nextSetBit(0); var15 >= 0 && var15 < var6.size(); var15 = var14.nextSetBit(var15 + 1)) {
                  var13.complete(var15);
               }

               NbtList var16 = var4.getList("crew", 10);
               var13.crewOwner = var4.containsUuid("crewOwner") ? var4.getUuid("crewOwner") : null;

               for (int var10 = 0; var10 < var16.size() && var10 < 8; var10++) {
                  NbtCompound var11 = var16.getCompound(var10);
                  var13.crew.put(var11.getUuid("id"), var11.getBoolean("haul"));
                  var13.permits.read(var11.getUuid("id"), var11);
               }

               var scaffoldRows=var4.getList("scaffolds",10);
               for(int i=0;i<scaffoldRows.size();i++){
                  var r=scaffoldRows.getCompound(i);var worker=r.getUuid("worker");if(!var13.crew.containsKey(worker))throw new IllegalArgumentException("scaffold owner");
                  var debt=new java.util.ArrayDeque<BlockPos>();for(long value:r.getLongArray("blocks")){var pos=BlockPos.fromLong(value);if(var13.positions.containsKey(pos)||pos.equals(var13.warehouse)||pos.equals(var13.staging))throw new IllegalArgumentException("scaffold overlaps project");debt.add(pos);}var13.scaffolds.put(worker,debt);
               }
               var1.projects.put(var13.id, var13);
            }
         } catch (RuntimeException var12) {
            LoggerFactory.getLogger("SocietyBots").warn("Invalid blueprint project row", (Throwable)var12);
         }
      }

      return var1;
   }

   public static enum Condition {
      NONE,
      WORK,
      DONE,
      SLEEP,
      DENIED,
      NO_STOCK,
      BLOCKED;
   }

   public record Escort(BlockPos point, boolean stop) {
   }

   private record Lease(UUID worker, long expires) {
   }

   public record Order(BlueprintProjects.Condition condition, BlueprintProjects.Task task) {
   }

   static final class Project {
      final UUID id;
      final UUID employer;
      final UUID foreman;
      final UUID contract;
      final String name;
      final BlockPos warehouse;
      final BlockPos staging;
      final List<BlueprintCatalog.Cell> cells;
      final Box travelBounds;
      final Map<BlockPos, Integer> positions = new HashMap<>();
      final Map<Item,Integer> materialNeed=new HashMap<>();
      final List<BlockPos> parcelRepresentatives;
      long territoryEpoch;
      final BitSet done = new BitSet();
      final dev.societybots.core.LayeredWorkQueue queue;
      int revision;
      final Map<Integer, BlueprintProjects.Lease> leases = new HashMap<>();
      final Map<UUID, Boolean> crew = new LinkedHashMap<>();
      final Map<UUID,java.util.ArrayDeque<BlockPos>> scaffolds=new LinkedHashMap<>();
      final Map<UUID,ScaffoldAction> scaffoldActions=new HashMap<>();
      final HostedPermits permits = new HostedPermits();
      UUID crewOwner;
      BlueprintProjects.Condition reported;
      long validatedTick = Long.MIN_VALUE;
      boolean valid;
      boolean autonomous;
      boolean hosted, cancelled;
      long expiresAtTick;
      String escrow="", amount="0", currency="note", hostState="PREPARING", loggedHostState="";
      int remaining;

      Project(UUID var1, UUID var2, UUID var3, UUID var4, String var5, BlockPos var6, BlockPos var7, List<BlueprintCatalog.Cell> var8) {
         this.id = var1;
         this.employer = var2;
         this.foreman = var3;
         this.contract = var4;
         this.name = var5;
         this.warehouse = var6;
         this.staging = var7;
         this.cells = List.copyOf(var8);
         this.remaining = var8.size();
         this.queue = new dev.societybots.core.LayeredWorkQueue(cells.size(), i -> cells.get(i).pos().getY(), false, done);

         Map<Long, BlockPos> parcels = new HashMap<>();
         Box travel = new Box(var6).union(new Box(var7));
         parcels.put(net.minecraft.util.math.ChunkPos.toLong(var6), var6);
         parcels.put(net.minecraft.util.math.ChunkPos.toLong(var7), var7);
         for (int var9 = 0; var9 < var8.size(); var9++) {
            BlockPos pos = var8.get(var9).pos();
            travel = travel.union(new Box(pos));
            this.positions.put(pos, var9);
            var block=var8.get(var9).state();if(block!=null&&!BlueprintCatalog.follower(block))materialNeed.merge(BlueprintCatalog.item(block),BlueprintCatalog.cost(block),Math::addExact);
            parcels.putIfAbsent(net.minecraft.util.math.ChunkPos.toLong(pos), pos);
         }
         this.parcelRepresentatives = List.copyOf(parcels.values());
         this.travelBounds = travel.expand(3.0);
      }

      boolean hasScaffolds() {return scaffolds.values().stream().anyMatch(debt->!debt.isEmpty());}
      boolean finished() {
         return this.remaining == 0;
      }

      void complete(int var1) {
         if (!this.done.get(var1)) {
            this.done.set(var1);
            this.queue.complete(var1);
            var block=cells.get(var1).state();if(block!=null&&!BlueprintCatalog.follower(block))materialNeed.computeIfPresent(BlueprintCatalog.item(block),(item,count)->count-BlueprintCatalog.cost(block));
            this.remaining--;
            this.leases.remove(var1);
         }
      }
   }

   public record Task(UUID project, BlockPos pos, Item item, int count, boolean deliver, boolean scaffold) {
      public Task(UUID project,BlockPos pos,Item item,int count,boolean deliver){this(project,pos,item,count,deliver,false);}
   }
}
