package dev.societybots.militia;

import dev.societybots.fabric.BlueprintProjects;
import dev.societybots.fabric.TerritoryTransferCleanup;
import dev.societybots.fabric.CombatArms;
import dev.societybots.fabric.LiveWars;
import dev.societybots.fabric.CombatBoundary;
import dev.societybots.fabric.LandAuthority;
import dev.societybots.fabric.LightBuyerAccess;
import dev.societybots.fabric.LightWork;
import dev.societybots.fabric.QuickWarOrders;
import dev.societybots.fabric.VillageSettlements;
import dev.societybots.fabric.WarSkirmishes;
import dev.societybots.fabric.WalkTerrain;
import dev.societybots.core.MovementWatchdog;
import dev.societybots.core.Routes;
import dev.societybots.core.WalkPlanning;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.function.Predicate;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.BarrelBlockEntity;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.LightningEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.Entity.RemovalReason;
import net.minecraft.entity.ai.pathing.Path;
import net.minecraft.entity.attribute.EntityAttributes;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.passive.VillagerEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.item.HoeItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.village.VillagerData;
import net.minecraft.village.VillagerProfession;
import net.minecraft.world.World;

public final class LightUnitEntity extends VillagerEntity {
   private static final String DATA = "societybots:light_unit_v1";
   private static final String LEGACY_ID = "societybots:light_worker";
   private int appearance;
   private String personalName;
   private UUID boundContract;
   private UUID blueprintCargo;
   // Old saved assignments default to epoch 0. The owning area is checked even if the unit was unloaded at transfer.
   private long territoryBindingEpoch;
   private long foodBindingEpoch;
   private UUID haulOrderer;
   private int blueprintBlocked;
   private BlockPos blueprintGoal;
   private BlockPos projectApproachGoal;
   private BlockPos projectWaypoint;
   private double projectApproachDistance;
   private LightUnitRecord.Status campaign = LightUnitRecord.Status.OWNED;
   private boolean carrying;
   private boolean deathSettled;
   private final java.util.Map<UUID, Long> interactions = new java.util.HashMap<>();
   private long truceUntil;
   private long nextStrike;
   private WorkerWork.Kind kind = WorkerWork.Kind.IDLE;
   private final dev.societybots.core.LightTaskOrders.State ownerTasks = new dev.societybots.core.LightTaskOrders.State();
   private UUID taskOwner;
   private BlockPos taskAnchor;
   private BlockPos naturalGoal;
   private int nextNaturalScan;
   private BlockPos camp;
   private BlockPos source;
   private BlockPos target;
   private BlockPos food;
   private BlockPos pathGoal;
   private int hunger = 20;
   private int effort;
   private int cell;
   private int next;
   private int nextPath;
   private final SimpleInventory supplies = new SimpleInventory(8);
   private final SimpleInventory cargo = new SimpleInventory(9);
   private WorkerWork.State state = WorkerWork.State.IDLE;
   private boolean resting;
   private boolean fetchSeed;
   private final dev.societybots.core.WorkProgress seedPreparation = new dev.societybots.core.WorkProgress();
   private boolean standbyApproached;
   private BlockPos idleGoal;
   private int nextIdle;
   private int interactionUntil;
   private LightIdleActivity.Activity lastIdle;
   private boolean idleSupplyFailed;
   private net.minecraft.util.math.Vec3d observationStart;
   private boolean escorting;
   private boolean combatPath;
   private final MovementWatchdog<BlockPos> movementWatchdog = new MovementWatchdog<>();
   private BlockPos failedPathGoal;
   private int avoidGoalUntil;
   private BlockPos backupGoal;
   private int backupUntil;
   private int recoveryHeading;
   private Path workPath;

   public LightUnitEntity(ServerWorld var1) {
      super(EntityType.VILLAGER, var1);
      this.getAttributeInstance(EntityAttributes.GENERIC_MOVEMENT_SPEED).setBaseValue(0.26);
      this.setCanPickUpLoot(false);
   }

   public static LightUnitEntity restore(ServerWorld var0, NbtCompound var1) {
      String var2 = var1.getString("id");
      if (!var1.containsUuid("UUID")) {
         return null;
      } else {
         if ("societybots:light_worker".equals(var2)) {
            if (!var1.containsUuid("WorkContract")) {
               return null;
            }
         } else if (!"minecraft:villager".equals(var2)
            || !var1.contains("societybots:light_unit_v1", 10)
            || !var1.getCompound("societybots:light_unit_v1").containsUuid("WorkContract")) {
            return null;
         }

         LightUnitEntity var3 = new LightUnitEntity(var0);
         var3.readNbt(var1);
         return var3;
      }
   }

   @Override
   protected void initGoals() {
   }

   @Override
   protected void mobTick() {
   }

   @Override
   public boolean canBreed() {
      return false;
   }

   @Override
   public boolean isReadyToBreed() {
      return false;
   }

   @Override
   public boolean canUsePortals() {
      return false;
   }

   @Override
   public void onStruckByLightning(ServerWorld world, LightningEntity lightning) {
      this.damage(this.getDamageSources().lightningBolt(), 5.0F);
   }

   public int appearance() {
      return this.appearance;
   }

   public LightUnitRecord.Status campaignStatus() {
      return this.campaign;
   }

   int satiety() {
      return this.hunger;
   }

   public boolean needsFood() {
      return this.hunger < 5 || this.state == WorkerWork.State.NO_FOOD;
   }

   public boolean workStopped() {
      return this.state == WorkerWork.State.NO_ACCESS
         || this.state == WorkerWork.State.UNAVAILABLE
         || this.state == WorkerWork.State.BLOCKED
         || this.state == WorkerWork.State.HURT;
   }

   boolean leisureReady() {
      return this.isAlive()
         && this.getHealth() >= this.getMaxHealth() * 0.7F
         && this.hunger >= 12
         && !this.resting
         && this.getTarget() == null
         && this.blueprintGoal == null
         && !this.busyCargo()
         && this.campaign == LightUnitRecord.Status.FREE_CIVILIAN;
   }

   public UUID unitId() {
      return this.getUuid();
   }

   public boolean canPromoteToFormal() {
      return LightUnitLedger.canPromoteToFormal();
   }

   boolean becomeCivilian() {
      if (this.boundContract == null && this.getServer() != null && LightUnitEconomy.registerCivilian(this.getServer(), this.unitId())) {
         LightUnitLedger.Unit var1 = LightUnitEconomy.unit(this.getServer(), this.unitId());
         if (var1 == null) {
            return false;
         } else {
            this.refreshContract(var1);
            this.setPersistent();
            this.updateDisplayName(var1);
            return true;
         }
      } else {
         return false;
      }
   }

   boolean cancelNew() {
      return this.getServer() != null && LightUnitEconomy.unregisterNew(this.getServer(), this.unitId());
   }

   public String personalName() {
      if (this.personalName == null) this.personalName = LightUnitNames.name(this.getServer(), this.unitId());
      return this.personalName;
   }

   public String displayName() {
      var unit = LightUnitEconomy.unit(this.getServer(), this.unitId());
      return LightNames.display(this.personalName(), unit == null ? this.campaign : unit.campaign().status(),
            unit == null ? LightUnitLedger.Kind.WORKER : unit.kind());
   }

   private void updateDisplayName(LightUnitLedger.Unit unit) {
      String display = LightNames.display(this.personalName(), unit.campaign().status(), unit.kind());
      if (!this.hasCustomName() || !display.equals(this.getCustomName().getString())) this.setCustomName(Text.literal(display));
      this.setCustomNameVisible(true);
   }

   void refreshContract(LightUnitLedger.Unit var1) {
      this.updateDisplayName(var1);
      LightUnitRecord.Status var2 = var1.campaign().status();
      if (!var1.contract().equals(this.boundContract) || var2 != this.campaign) {
         LightUnitRecord.Status var3 = this.campaign;
         this.boundContract = var1.contract();
         this.idleSupplyFailed = false;
         this.lastIdle = null;
         this.haulOrderer = null;
         this.campaign = var2;
         this.kind = WorkerWork.Kind.IDLE;
         this.clearOwnerTask();
         this.camp = null;
         this.source = null;
         this.target = null;
         this.food = null;
         this.cell = 0;
         this.fetchSeed = false;
          this.seedPreparation.clear();
          this.standbyApproached = false;
         this.setTarget(null);
         if (var3 != this.campaign) {
            if (this.hostile()) {
               ItemStack var4 = this.getMainHandStack();
               if (!var4.isEmpty() && !this.carrying) {
                  ItemStack var5 = this.supplies.addStack(var4);
                  if (!var5.isEmpty()) {
                     this.dropStack(var5);
                  }
               }

               this.equipStack(EquipmentSlot.MAINHAND, new ItemStack(this.campaign == LightUnitRecord.Status.BANDIT ? Items.STONE_SWORD : Items.WOODEN_SWORD));
               this.setEquipmentDropChance(EquipmentSlot.MAINHAND, 0.0F);
            } else if (var3 == LightUnitRecord.Status.DESERTER || var3 == LightUnitRecord.Status.BANDIT) {
               this.equipStack(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
               this.setEquipmentDropChance(EquipmentSlot.MAINHAND, 0.085F);
            }
         }

         this.pause(statusText(this.campaign));
         this.repaint();
      }
   }

   private static WorkerWork.State statusText(LightUnitRecord.Status var0) {
      return switch (var0) {
         case OWNED -> WorkerWork.State.IDLE;
         case FREE_CIVILIAN -> WorkerWork.State.FREE;
         case DESERTER -> WorkerWork.State.DESERTED;
         case BANDIT -> WorkerWork.State.BANDIT;
         case CAPTURED -> WorkerWork.State.SURRENDER;
         case DEAD -> WorkerWork.State.UNAVAILABLE;
      };
   }

   private void repaint() {
      byte var1 = switch (this.campaign) {
         case OWNED -> {
            switch (this.kind) {
               case IDLE:
                  yield 0;
               case FARM:
                  yield 1;
               case HAUL:
                  yield 2;
               default:
                  throw new IncompatibleClassChangeError();
            }
         }
         case FREE_CIVILIAN -> 0;
         case DESERTER -> 3;
         case BANDIT -> 4;
         case CAPTURED -> 5;
         case DEAD -> 0;
      };
      this.setAppearance(var1);
   }

   private void setAppearance(int var1) {
      this.appearance = var1;

      VillagerProfession var2 = switch (var1) {
         case 1 -> VillagerProfession.FARMER;
         case 2 -> VillagerProfession.MASON;
         case 3 -> VillagerProfession.TOOLSMITH;
         case 4 -> VillagerProfession.WEAPONSMITH;
         case 5 -> VillagerProfession.NITWIT;
         default -> VillagerProfession.NONE;
      };
      VillagerData var3 = this.getVillagerData();
      if (var3.getProfession() != var2) {
         this.setVillagerData(var3.withProfession(var2));
      }
   }

   boolean belongs(UUID var1) {
      LightUnitLedger.Unit var2 = LightUnitEconomy.unit(this.getServer(), this.unitId());
      return var1 != null && var2 != null && var1.equals(var2.owner());
   }

   private boolean hostile() {
      return this.campaign == LightUnitRecord.Status.DESERTER || this.campaign == LightUnitRecord.Status.BANDIT;
   }

   boolean canNegotiate(ServerPlayerEntity var1) {
      return this.hostile() && this.getTarget() == null && this.getServer() != null
         ? this.getServer().getOverworld().getTime() >= this.truceUntil && var1.squaredDistanceTo(this) <= 576.0
         : false;
   }

   boolean busyCargo() {
      return this.carrying || !this.cargo.isEmpty();
   }

   int addFood(ItemStack var1) {
      if (var1 != null && !var1.isEmpty() && var1.isFood()) {
         ItemStack var2 = this.supplies.addStack(var1.copy());
         int var3 = var1.getCount() - var2.getCount();
         var1.decrement(var3);
         return var3;
      } else {
         return 0;
      }
   }

   @Override
   public boolean cannotDespawn() {
      return true;
   }

   @Override
   public ActionResult interactMob(PlayerEntity player, Hand hand) {
      if (hand != Hand.MAIN_HAND) {
         return ActionResult.CONSUME;
      } else if (player instanceof ServerPlayerEntity var3) {
         if (player.isSpectator()) {
            return ActionResult.PASS;
         } else {
            this.interactionUntil = this.age + 100;
            if (this.idleGoal != null) { this.stopWalking(); this.idleGoal = null; }
            long now = this.getWorld().getTime();
            this.interactions.entrySet().removeIf(entry -> entry.getValue() != now);
            if (this.interactions.put(player.getUuid(), now) != null) return ActionResult.CONSUME;
            boolean var4 = this.belongs(player.getUuid());
            LightUnitLedger.Unit var5 = LightUnitEconomy.unit(this.getServer(), this.unitId());
            if (var5 == null) {
               return ActionResult.CONSUME;
            } else if (!var4 && var5 != null && var5.funding() == LightUnitLedger.Funding.PERSONAL_BOT && var5.owner() != null) {
               player.sendMessage(Text.literal(this.displayName() + "：小的只听 " + LightBuyerAccess.registeredName(this.getServer(), var5.owner()) + " 大人调遣。"), false);
               return ActionResult.CONSUME;
            } else {
               boolean var6 = LightUnitEconomy.listed(this) || LightUnitEconomy.recruitable(var3, this);
               if (!var4 && !var6) {
                  player.sendMessage(Text.literal(this.statusLine()), false);
                  return ActionResult.CONSUME;
               } else {
                  ItemStack var7 = player.getStackInHand(hand);
                  if (var4 && var7.isFood()) {
                     int var14 = this.addFood(var7);
                     player.sendMessage(Text.literal(this.displayName() + "：" + (var14 > 0 ? "多谢东家，带上 " + var14 + " 份干粮。" : "粮袋装满了，东家。")), false);
                     return ActionResult.CONSUME;
                  } else if (var4
                     && var5.kind() == LightUnitLedger.Kind.SOLDIER
                     && var5.campaign().status() == LightUnitRecord.Status.OWNED
                     && !var5.listed()
                     && var5.sale() == null
                     && var5.campaign().departingTo() == null
                     && player.isSneaking()
                     && var7.isEmpty()
                     && !this.busyCargo()
                     && CombatArms.weapon(this.getMainHandStack())
                     && !WarSkirmishes.controlsLight(var3.getServerWorld(), this.unitId())) {
                     ItemStack var13 = this.getMainHandStack();
                     if (var3.getInventory().insertStack(var13) && var13.isEmpty()) {
                        this.equipStack(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
                     }

                     player.sendMessage(Text.literal(this.displayName() + "：" + (var13.isEmpty() ? "武器已交还。" : "背包无空位，武器暂留。")), false);
                     return ActionResult.CONSUME;
                  } else if (var4
                     && var5 != null
                     && var5.kind() == LightUnitLedger.Kind.SOLDIER
                     && var5.campaign().status() == LightUnitRecord.Status.OWNED
                     && !var5.listed()
                     && var5.sale() == null
                     && var5.campaign().departingTo() == null
                     && CombatArms.weapon(var7)
                     && !this.busyCargo()
                     && this.getMainHandStack().isEmpty()) {
                     this.equipStack(EquipmentSlot.MAINHAND, var7.split(1));
                     this.setEquipmentDropChance(EquipmentSlot.MAINHAND, 1.0F);
                     player.sendMessage(Text.literal(this.displayName() + "：已收下武器。远程武器需要另备弹药。"), false);
                     return ActionResult.CONSUME;
                  } else if (var4
                     && var5.kind() == LightUnitLedger.Kind.SOLDIER
                     && var5.campaign().status() == LightUnitRecord.Status.OWNED
                     && !var5.listed()
                     && var5.sale() == null
                     && var5.campaign().departingTo() == null
                     && CombatArms.supply(var7)) {
                     ItemStack var12 = var7.copyWithCount(Math.min(var7.getCount(), 16));
                     int var15 = var12.getCount() - this.supplies.addStack(var12).getCount();
                     var7.decrement(var15);
                     player.sendMessage(Text.literal(this.displayName() + "：" + (var15 > 0 ? "已收下 " + var15 + " 份军需。" : "军需袋装满了。")), false);
                     return ActionResult.CONSUME;
                  } else if (var4 && var7.getItem() instanceof HoeItem && !this.busyCargo() && this.getMainHandStack().isEmpty()) {
                     ItemStack var11 = var7.split(1);
                     this.equipStack(EquipmentSlot.MAINHAND, var11);
                     this.setEquipmentDropChance(EquipmentSlot.MAINHAND, 1.0F);
                     player.sendMessage(Text.literal(this.displayName() + "：锄头收下了，东家。"), false);
                     return ActionResult.CONSUME;
                  } else {
                     WorkerNetwork.select(var3, this);
                     LightUnitArcade.Progress var8 = LightUnitArcade.read(this);
                     int var9 = var8.learnedGreed().orElse(var8.baseGreed());
                     OptionalLong var10 = var8.verifiedRounds();
                     player.sendMessage(
                        Text.literal(
                           this.statusLine()
                              + " 饱食 "
                              + this.hunger
                              + "/20，生命 "
                              + Math.round(this.getHealth())
                              + "/20，贪婪 "
                              + var9
                              + (var10.isPresent() ? "，已结算 " + var10.getAsLong() + " 局" : "")
                              + "。"
                        ),
                        false
                     );
                     WorkerNetwork.openFromUnit(var3);
                     return ActionResult.CONSUME;
                  }
               }
            }
         }
      } else {
         return ActionResult.SUCCESS;
      }
   }

   public String statusLine() {
      MinecraftServer var1 = this.getServer();
      LightUnitLedger.Unit var2 = LightUnitEconomy.unit(var1, this.unitId());
      return this.displayName() + "：" + (var2 == null
            || var2.retry() <= 0 && !var2.due(var1.getOverworld().getTime())
            || this.state != WorkerWork.State.WORKING && this.state != WorkerWork.State.IDLE
         ? this.state.line()
         : WorkerWork.State.WAGE_DUE.line());
   }

   @Override
   public void tick() {
      if (this.getWorld() instanceof ServerWorld world) this.watchMovement(world);
      World var2;
      if ((var2 = this.getWorld()) instanceof ServerWorld) {
         ServerWorld var1 = (ServerWorld)var2;
         if (WarSkirmishes.controlsLight(var1, this.unitId()) && !QuickWarOrders.lightsHavePath(var1, this.unitId())) {
            this.warStop();
         }
      }

      World var4;
      if ((var4 = this.getWorld()) instanceof ServerWorld) {
         ServerWorld var3 = (ServerWorld)var4;
         if ((this.escorting || this.combatPath) && !this.guardPath(var3)) {
            this.setTarget(null);
            this.stopWalking();
            this.combatPath = false;
            this.state = WorkerWork.State.NO_ACCESS;
         }
      }

      if (this.observationStart == null) this.observationStart = this.getPos();
      super.tick();
      if (this.getWorld() instanceof ServerWorld world && this.kind == WorkerWork.Kind.FARM
            && this.seedPreparation.expired(world.getTime())) {
         this.observeSupply("timeout");
         this.giveUpSeeds();
      }
      if (!this.getWorld().isClient && this.age % 100 == 0) {
         if (this.observationStart == null) this.observationStart = this.getPos();
         dev.societybots.fabric.WorkObservation.arrival("light_worker", this.getNavigation().isIdle() ? "stopped" : "moving", this, this.observationStart, this.pathGoal != null ? this.pathGoal : (this.kind == WorkerWork.Kind.IDLE ? this.camp : (this.fetchSeed ? this.target : this.source)));
         if (this.kind == WorkerWork.Kind.FARM || this.fetchSeed || this.state == WorkerWork.State.SUPPLY_FAILED)
            this.observeSupply(this.seedPreparation.age(this.getWorld().getTime()) >= 0 ? "in_progress" : (this.state == WorkerWork.State.SUPPLY_FAILED ? "SUPPLY_FAILED" : "ready"));
      }
      World var6;
      if ((var6 = this.getWorld()) instanceof ServerWorld) {
         ServerWorld var5 = (ServerWorld)var6;
         if (this.isAlive()) {
            if (this.next == 0) {
               this.next = this.age + 20 + Math.floorMod(this.unitId().hashCode(), 24);
            }

            if (this.age < this.next) {
               return;
            }

            this.next = this.age + 20;
            LightUnitLedger.Unit var7 = LightUnitEconomy.unit(var5.getServer(), this.unitId());
            if (var7 == null) {
               LightUnitArcade.cancel(this);
               if (LightUnitEconomy.isDead(var5.getServer(), this.unitId())) {
                  this.discard();
               } else {
                  this.pause(WorkerWork.State.UNAVAILABLE);
               }

               return;
            }

            this.refreshContract(var7);
            this.invalidateStaleWork(var5, var7.owner());
            this.repaint();
            if (!var7.listed() && var7.sale() == null && var7.campaign().departingTo() == null) {
               if (this.hunger < 12) {
                  this.eatPacked();
               }

               if (QuickWarOrders.controlsLight(var5, this.unitId())) {
                  LightUnitArcade.cancel(this);
                  this.setTarget(null);
                  this.escorting = false;
                  this.combatPath = false;
                  this.state = WorkerWork.State.WORKING;
                  return;
               }

               if (WarSkirmishes.controlsLight(var5, this.unitId())) {
                  LightUnitArcade.cancel(this);
                  this.warStop();
                  this.state = WorkerWork.State.WORKING;
                  return;
               }

               if (this.ownerTasks.active() != null && this.ownerTaskStep(var5, var7)) {
                  LightUnitArcade.cancel(this);
                  return;
               }

               if (this.campaign == LightUnitRecord.Status.OWNED && var7.kind() == LightUnitLedger.Kind.WORKER
                     && dev.societybots.fabric.RegionalWorks.lightTick(var5,this,var7.owner())) return;

               if (this.campaign == LightUnitRecord.Status.OWNED && var7.kind() == LightUnitLedger.Kind.WORKER
                     && dev.societybots.fabric.LordProduction.lightTick(var5,this,var7.owner())) return;

               if (this.campaign == LightUnitRecord.Status.OWNED
                  && var7.kind() == LightUnitLedger.Kind.WORKER
                  && this.kind == WorkerWork.Kind.IDLE
                  && (this.blueprintCargo != null || !this.busyCargo())
                  && this.blueprintStep(var5, var7.owner())) {
                  LightUnitArcade.cancel(this);
                  return;
               }

               if (this.campaign == LightUnitRecord.Status.OWNED && this.kind == WorkerWork.Kind.IDLE && !this.busyCargo()) {
                  BlueprintProjects.Escort var8 = BlueprintProjects.escort(var5, this.unitId(), var7.owner(), this.getBlockPos());
                  if (var8 != null) {
                     this.escorting = true;
                     LightUnitArcade.cancel(this);
                     if (!var8.stop()
                        && this.hunger >= 5
                        && !WorkerWork.needsRecovery(this.getHealth(), this.getMaxHealth(), this.resting)
                        && CombatBoundary.corridor(var5, this.unitId(), this.getBlockPos(), var8.point())) {
                        this.state = WorkerWork.State.WORKING;
                        this.nearOrWalk(var5, var8.point());
                        if (!this.guardPath(var5)) {
                           this.pause(WorkerWork.State.NO_ACCESS);
                        }
                     } else {
                        this.pause(this.hunger < 5 ? WorkerWork.State.NO_FOOD : WorkerWork.State.UNAVAILABLE);
                     }

                     return;
                  }
               }

               if (this.escorting) {
                  this.escorting = false;
                  this.stopWalking();
               }

               if (this.campaign == LightUnitRecord.Status.FREE_CIVILIAN
                  && var7.kind() == LightUnitLedger.Kind.WORKER
                  && this.hunger >= 5
                  && this.getHealth() >= this.getMaxHealth() * 0.7F) {
                  if (this.homeStep(var5)) {
                     LightUnitArcade.cancel(this);
                     return;
                  }

                  BlockPos var9 = VillageSettlements.migrationTarget(var5, this.unitId(), this.getBlockPos());
                  if (var9 != null && !this.near(var9) && this.loadedCorridor(var5, var9, 42.0)) {
                     LightUnitArcade.cancel(this);
                     this.state = WorkerWork.State.SETTLING;
                     this.nearOrWalk(var5, var9, 42.0);
                     return;
                  }
               }

               if (var7.kind() == LightUnitLedger.Kind.WORKER && this.leisureReady()) {
                  LightUnitArcade.Eligibility var10 = this.campaign == LightUnitRecord.Status.FREE_CIVILIAN
                     ? LightUnitArcade.Eligibility.FREE
                     : LightUnitArcade.Eligibility.OWNED_IDLE;
                  if (LightUnitArcade.tick(this, var10, var7.owner())) {
                     this.state = WorkerWork.State.ARCADE;
                     return;
                  }
               } else {
                  LightUnitArcade.cancel(this);
               }

               if (this.campaign != LightUnitRecord.Status.OWNED) {
                  this.campaignStep(var5, var7.owner());
                  return;
               }

               if (var7.kind() != LightUnitLedger.Kind.WORKER) {
                  this.pause(WorkerWork.State.IDLE);
                  return;
               }

               this.step(var5, var7.owner());
               return;
            }

            LightUnitArcade.cancel(this);
            this.setTarget(null);
            this.pause(WorkerWork.State.TRADING);
            return;
         }
      }
   }

   private boolean homeStep(ServerWorld var1) {
      if (this.getMainHandStack().isEmpty() && !this.busyCargo()) {
         HashMap<Item, Integer> var2 = new HashMap<>();

         for (int var3 = 0; var3 < this.supplies.size(); var3++) {
            ItemStack var4 = this.supplies.getStack(var3);
            if (!var4.isEmpty() && !var4.hasNbt()) {
               var2.merge(var4.getItem(), var4.getCount(), Integer::sum);
            }
         }

         VillageSettlements.HomeStep var7 = VillageSettlements.civilianHome(var1, this.unitId(), this.getBlockPos(), var2);
         if (var7 != null && this.loadedCorridor(var1, var7.target(), 18.0)) {
            this.state = WorkerWork.State.WORKING;
            if (!this.nearOrWalk(var1, var7.target(), 18.0)) {
               return true;
            } else {
               for (int var8 = 0; var8 < this.supplies.size(); var8++) {
                  ItemStack var5 = this.supplies.getStack(var8);
                  if (var5.isOf(var7.material()) && var5.getCount() >= var7.count() && !var5.hasNbt()) {
                     ItemStack var6 = this.supplies.removeStack(var8, var7.count());
                     this.equipStack(EquipmentSlot.MAINHAND, var6);
                     if (VillageSettlements.placeCivilianHome(var1, this.unitId(), var7.target(), var6)) {
                        this.supplies.markDirty();
                        this.spend();
                     } else if (!var6.isEmpty()) {
                        this.supplies.setStack(var8, var5.isEmpty() ? var6 : restoreHomeMaterial(var5, var6.getCount()));
                     }

                     this.equipStack(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
                     break;
                  }
               }

               return true;
            }
         } else {
            return false;
         }
      } else {
         return false;
      }
   }

   private static ItemStack restoreHomeMaterial(ItemStack var0, int var1) {
      var0.increment(var1);
      return var0;
   }

   public SimpleInventory engineeringCargo() { return this.cargo; }
   public SimpleInventory engineeringSupplies() { return this.supplies; }
   public boolean engineeringReady() { return this.hunger>=5 && !WorkerWork.needsRecovery(this.getHealth(),this.getMaxHealth(),this.resting); }
   public boolean engineeringApproach(ServerWorld world,BlockPos point) {
      if(!this.engineeringReady())return false;
      if(!WorkerLand.loaded(world,point)||!this.blueprintCorridor(world,point)) {this.pause(WorkerWork.State.UNAVAILABLE);return false;}
      this.state=WorkerWork.State.WORKING;
      return this.projectApproach(world,point);
   }
   /** Excavation needs to leave the dig column, even inside the usual interaction radius. */
   public boolean engineeringApproachFooting(ServerWorld world,BlockPos feet) {
      if(!this.engineeringReady())return false;
      if(!WalkTerrain.standable(world,feet)||!this.movementPermitted(world,feet)||!this.movementPermitted(world,feet.up())
            ||!this.blueprintCorridor(world,feet)){this.pause(WorkerWork.State.UNAVAILABLE);return false;}
      this.state=WorkerWork.State.WORKING;
      if(!feet.isWithinDistance(this.getPos(),3.0)){this.projectApproach(world,feet);return false;}
      double floor=WalkTerrain.floorY(world,feet);
      if(Math.hypot(this.getX()-feet.getX()-.5,this.getZ()-feet.getZ()-.5)<=.18&&Math.abs(this.getY()-floor)<=.6){this.stopWalking();return true;}
      if(this.backupGoal!=null)return false;
      if(this.pathGoal!=null&&!feet.equals(this.pathGoal))this.stopWalking();
      // Navigation can finish near a cell edge. Align within the checked foot/head column.
      if(BlockPos.ofFloored(this.getX(),this.getY()+.5,this.getZ()).equals(feet)){
         this.getNavigation().stop();this.getMoveControl().moveTo(feet.getX()+.5,floor,feet.getZ()+.5,1.0);return false;
      }
      if(this.getNavigation().isIdle()&&this.age>=this.nextPath&&WorkerLand.pathBudget(world)){
         this.nextPath=this.age+20;
         var path=this.walkPath(world,java.util.Set.of(feet));
         if(this.safeNavigationPath(world,path)){this.pathGoal=feet.toImmutable();this.startWalking(path,1.0);}
      }
      return false;
   }
   public void engineeringSpent() { this.spend(); }
   public void engineeringPause() { this.pause(WorkerWork.State.BLOCKED); }

   public boolean productionWorker(UUID owner) {
      if(!(this.getWorld() instanceof ServerWorld world))return false;
      var unit=LightUnitEconomy.unit(world.getServer(),this.unitId());
      return this.isAlive()&&unit!=null&&unit.kind()==LightUnitLedger.Kind.WORKER
         &&LightUnitEconomy.ownedBy(world.getServer(),this.unitId(),owner);
   }
   public boolean productionAvailable(UUID owner) {
      if(!this.productionWorker(owner))return false;
      var world=(ServerWorld)this.getWorld();
      return this.kind==WorkerWork.Kind.IDLE
         &&this.ownerTasks.active()==null&&this.blueprintCargo==null&&this.getMainHandStack().isEmpty()&&this.engineeringReady()
         &&!BlueprintProjects.crewAssigned(world,this.unitId())&&!dev.societybots.fabric.RegionalWorks.assigned(world.getServer(),this.unitId())
         &&!dev.societybots.fabric.LordProduction.assigned(world.getServer(),this.unitId())
         &&!QuickWarOrders.controlsLight(world,this.unitId())&&!WarSkirmishes.controlsLight(world,this.unitId());
   }

   public boolean blueprintAvailable(UUID var1) {
      return this.isAlive()
         && this.campaign == LightUnitRecord.Status.OWNED
         && this.kind == WorkerWork.Kind.IDLE
         && !this.busyCargo()
         && !dev.societybots.fabric.RegionalWorks.assigned(this.getWorld().getServer(),this.unitId())
         && !dev.societybots.fabric.LordProduction.assigned(this.getWorld().getServer(),this.unitId())
         && this.getMainHandStack().isEmpty()
         && this.belongs(var1);
   }

   public ItemStack blueprintHeld(UUID var1) {
      return var1 != null && var1.equals(this.blueprintCargo) && this.carrying ? this.getMainHandStack().copy() : ItemStack.EMPTY;
   }

   public void blueprintEmptyBucket() {
      ItemStack var1 = this.supplies.addStack(new ItemStack(Items.BUCKET));
      if (!var1.isEmpty()) {
         this.dropStack(var1);
      }
   }

   private boolean blueprintStep(ServerWorld var1, UUID var2) {
      // Empty hands must reach order/staging; project cargo must reach place/deliver.
      BlockPos var3 = this.getMainHandStack().isEmpty() || this.blueprintCargo != null
         ? null : BlueprintProjects.yieldStand(var1, this, var2);
      if (var3 != null) {
         this.state = WorkerWork.State.WORKING;
         if (this.pathGoal != null && !this.pathGoal.equals(var3)) {
            this.stopWalking();
         }

         if (this.getNavigation().isIdle() && this.age >= this.nextPath && this.loadedCorridor(var1, var3, 8.0) && WorkerLand.pathBudget(var1)) {
            this.nextPath = this.age + 20;
            this.pathGoal = var3;
            Path var10 = this.farmApproachPath(var1, var3, 8.0);
            if (var10 != null) {
               this.startWalking(var10, 0.8);
            }
         }

         return true;
      } else {
         ItemStack var4 = this.blueprintCargo == null ? ItemStack.EMPTY : this.getMainHandStack();
         BlueprintProjects.Order var5 = BlueprintProjects.order(var1, this, var2, this.blueprintCargo, var4);
         if (var5.condition() == BlueprintProjects.Condition.NONE) {
            this.blueprintGoal = null;
            if (this.blueprintCargo != null) {
               this.pause(WorkerWork.State.BLOCKED);
               return true;
            } else {
               return false;
            }
         } else if (this.hunger < 5) {
            this.pause(WorkerWork.State.NO_FOOD);
            return true;
         } else if (WorkerWork.needsRecovery(this.getHealth(), this.getMaxHealth(), this.resting)) {
            this.step(var1, var2);
            return true;
         } else {
            BlueprintProjects.Task var6 = var5.task();
            if (var6 == null) {
               this.pause(switch (var5.condition()) {
                  case SLEEP -> WorkerWork.State.UNAVAILABLE;
                  case DENIED -> WorkerWork.State.NO_ACCESS;
                  case NO_STOCK, BLOCKED -> WorkerWork.State.BLOCKED;
                  default -> WorkerWork.State.WORKING;
               });
               this.blueprintGoal = null;
               return true;
            } else {
               this.state = WorkerWork.State.WORKING;
               this.setAppearance(2);
               BlockPos var7 = var6.pos();
               if (!var7.equals(this.blueprintGoal)) {
                  this.blueprintGoal = var7;
                  this.blueprintBlocked = 0;
                  this.projectApproachGoal = null;
               }

               if (!WorkerLand.loaded(var1, var7) || !this.blueprintCorridor(var1, var7)) {
                  this.pause(WorkerWork.State.UNAVAILABLE);
                  return true;
               }
               if (BlueprintProjects.scaffoldStep(var1,this,var2,var6)) return true;
               if (!this.projectApproach(var1, var7)) {
                  if (++this.blueprintBlocked >= 9) {
                     this.pause(WorkerWork.State.BLOCKED);
                     BlueprintProjects.routeBlocked(var1, var6);
                  }

                  return true;
               } else {
                  boolean var8 = BlueprintProjects.isBox(var1, var6);
                  if (!var6.deliver() && var8) {
                     if (var4.isEmpty()) {
                        ItemStack var9 = BlueprintProjects.take(var1, this, var2, var6);
                        if (!var9.isEmpty()) {
                           if(BlueprintProjects.stashScaffold(this,var6,var9)) return true;
                           this.equipStack(EquipmentSlot.MAINHAND, var9);
                           this.setEquipmentDropChance(EquipmentSlot.MAINHAND, 1.0F);
                           this.carrying = true;
                           this.blueprintCargo = var6.project();
                           this.spend();
                           this.blueprintBlocked = 0;
                        }
                     }
                  } else if (!var4.isEmpty() && (BlueprintProjects.act(var1, this, var2, var6, var4)
                     || var6.deliver() && BlueprintProjects.recoverDelivery(var1, this, var2, var6, var4))) {
                     if (var4.isEmpty()) {
                        this.equipStack(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
                        this.carrying = false;
                        this.blueprintCargo = null;
                     }

                     this.spend();
                     this.blueprintBlocked = 0;
                  } else if (++this.blueprintBlocked >= 3) {
                     this.pause(WorkerWork.State.BLOCKED);
                     BlueprintProjects.routeBlocked(var1, var6);
                  }

                  return true;
               }
            }
         }
      }
   }

   private boolean projectApproach(ServerWorld world,BlockPos target) {
      if (!target.equals(this.projectApproachGoal)) {
         this.projectApproachGoal = target.toImmutable();
         this.projectWaypoint = null;
         this.projectApproachDistance = Double.POSITIVE_INFINITY;
      }
      if(target.isWithinDistance(this.getPos(),3.0)){this.stopWalking();return true;}
      double distance = Math.sqrt(target.getSquaredDistance(this.getPos()));
      // Count consecutive checks without progress, rather than the total length of the approach.
      if (distance + 0.25 < this.projectApproachDistance) {
         this.projectApproachDistance = distance;
         this.blueprintBlocked = 0;
      }
      // Keep an active leg stable as the worker moves, then advance at its arrival tolerance.
      if (this.projectWaypoint == null || this.near(this.projectWaypoint)) this.projectWaypoint = this.segmentGoal(target);
      this.nearOrWalk(world, this.projectWaypoint, 26.0, target);
      return false;
   }

   private boolean blueprintCorridor(ServerWorld var1, BlockPos var2) {
      var waypoint=this.segmentGoal(var2);
      if(!this.loadedCorridor(var1,waypoint,26.0))return false;
      var from=this.getBlockPos();
      int steps=Math.max(Math.abs(waypoint.getX()-from.getX()),Math.max(Math.abs(waypoint.getY()-from.getY()),Math.abs(waypoint.getZ()-from.getZ())));
      for(int i=0;i<=steps;i++) {
         double t=steps==0?0:(double)i/steps;
         var p=BlockPos.ofFloored(from.getX()+(waypoint.getX()-from.getX())*t,from.getY()+(waypoint.getY()-from.getY())*t,from.getZ()+(waypoint.getZ()-from.getZ())*t);
         if(!this.movementPermitted(var1,p)||!this.movementPermitted(var1,p.up()))return false;
      }
      return true;
   }

   private boolean loadedCorridor(ServerWorld var1, BlockPos var2, double var3) {
      BlockPos var5 = this.getBlockPos();
      if (!WorkerLand.loaded(var1, var2) || !var2.isWithinDistance(this.getPos(), var3)) {
         return false;
      } else {
         for (int var6 = Math.min(var5.getX(), var2.getX()) >> 4; var6 <= Math.max(var5.getX(), var2.getX()) >> 4; var6++) {
            for (int var7 = Math.min(var5.getZ(), var2.getZ()) >> 4; var7 <= Math.max(var5.getZ(), var2.getZ()) >> 4; var7++) {
               if (!var1.getChunkManager().isChunkLoaded(var6, var7)) {
                  return false;
               }
            }
         }

         return true;
      }
   }

   private void campaignStep(ServerWorld var1, UUID var2) {
      this.state = statusText(this.campaign);
      if (this.campaign == LightUnitRecord.Status.CAPTURED) {
         this.setTarget(null);
         this.stopWalking();
      } else {
         long var3 = var1.getServer().getOverworld().getTime();
         if (this.hostile() && var2 == null) {
            if (var1.getClosestPlayer(
               this.getX(),
               this.getY(),
               this.getZ(),
               6.0,
               var2x -> var2x instanceof ServerPlayerEntity var3x
                  && this.validCampaignVictim(var3x)
                  && CombatBoundary.corridor(var1, this.unitId(), this.getBlockPos(), var3x.getBlockPos())
            ) instanceof ServerPlayerEntity var6) {
               this.setTarget(var6);
               this.truceUntil = var3 + 100L;
               if (this.squaredDistanceTo(var6) <= 4.0 && this.canSee(var6)) {
                  if (var3 >= this.nextStrike) {
                     this.nextStrike = var3 + 20L;
                     this.tryAttack(var6);
                  }
               } else if (WorkerLand.loaded(var1, var6.getBlockPos()) && this.age >= this.nextPath && WorkerLand.pathBudget(var1)) {
                  this.nextPath = this.age + 40;
                  this.combatPath = true;
                  this.getNavigation().startMovingTo(var6, 1.0);
                  if (!this.guardPath(var1)) {
                     this.pause(WorkerWork.State.NO_ACCESS);
                     this.setTarget(null);
                     this.combatPath = false;
                  }
               }

               return;
            }

            if (this.getTarget() != null || this.combatPath) {
               this.setTarget(null);
               this.stopWalking();
               this.combatPath = false;
            }
         }

         if (Math.floorMod(this.age + this.unitId().hashCode(), 100) < 20) {
            BlockPos var7 = this.getBlockPos()
               .add(Math.floorMod(this.unitId().hashCode() + this.age, 7) - 3, 0, Math.floorMod(this.unitId().hashCode() - this.age, 7) - 3);
            if (this.hostile()) {
               if (CombatBoundary.corridor(var1, this.unitId(), this.getBlockPos(), var7)) {
                  this.combatPath = true;
                  this.nearOrWalk(var1, var7);
                  if (!this.guardPath(var1)) {
                     this.pause(WorkerWork.State.NO_ACCESS);
                  }
               }
            } else if (WorkerLand.loaded(var1, var7)) {
               this.nearOrWalk(var1, var7);
            }
         }
      }
   }

   private boolean validCampaignVictim(ServerPlayerEntity var1) {
      return var1.isAlive() && !var1.isSpectator() && !var1.isCreative() && var1.getWorld() == this.getWorld();
   }

   public UUID warContract(UUID var1) {
      LightUnitLedger.Unit var2 = LightUnitEconomy.unit(this.getServer(), this.unitId());
      return var2 != null
            && var2.kind() == LightUnitLedger.Kind.SOLDIER
            && var1.equals(var2.owner())
            && this.warReady()
            && !var2.listed()
            && var2.sale() == null
            && var2.campaign().departingTo() == null
            && var2.campaign().status() == LightUnitRecord.Status.OWNED
         ? var2.contract()
         : null;
   }

   public ItemStack combatAmmo(Predicate<ItemStack> var1) {
      for (int var2 = 0; var2 < this.supplies.size(); var2++) {
         ItemStack var3 = this.supplies.getStack(var2);
         if (!var3.isEmpty() && var1.test(var3)) {
            return var3;
         }
      }

      return ItemStack.EMPTY;
   }

   public boolean warReady() {
      return this.isAlive()
         && this.campaign == LightUnitRecord.Status.OWNED
         && !this.busyCargo()
         && this.hunger >= 5
         && !WorkerWork.needsRecovery(this.getHealth(), this.getMaxHealth(), this.resting)
         && CombatArms.weapon(this.getMainHandStack());
   }

   public void warStop() {
      this.setTarget(null);
      this.getNavigation().stop();
      this.combatPath = false;
   }

   public boolean warHit(LivingEntity var1) {
      if (WarSkirmishes.mayLightStrike(this, var1) && this.warReady() && this.canSee(var1) && !(this.squaredDistanceTo(var1) > 4.0)) {
         ItemStack var2 = this.getMainHandStack();
         float var3 = !var2.isOf(Items.WOODEN_SWORD) && !var2.isOf(Items.GOLDEN_SWORD)
            ? (
               var2.isOf(Items.STONE_SWORD)
                  ? 5.0F
                  : (var2.isOf(Items.IRON_SWORD) ? 6.0F : (var2.isOf(Items.DIAMOND_SWORD) ? 7.0F : (var2.isOf(Items.NETHERITE_SWORD) ? 8.0F : 5.0F)))
            )
            : 4.0F;
         return CombatArms.meleeHit(this, var1, var3);
      } else {
         return false;
      }
   }

   @Override
   public boolean tryAttack(Entity target) {
      World var3;
      if ((var3 = this.getWorld()) instanceof ServerWorld) {
         ServerWorld var2 = (ServerWorld)var3;
         if (WarSkirmishes.controlsLight(var2, this.unitId()) || QuickWarOrders.controlsLight(var2, this.unitId())) {
            return false;
         }
      }

      LightUnitLedger.Unit var4 = LightUnitEconomy.unit(this.getServer(), this.unitId());
      if (var4 != null && !var4.listed() && var4.sale() == null && var4.campaign().departingTo() == null) {
         boolean var5 = var4.campaign().hostile() && var4.owner() == null;
         if (var4.campaign().status() != LightUnitRecord.Status.OWNED && !var5) {
            return false;
         } else {
            World var7;
            if ((var7 = this.getWorld()) instanceof ServerWorld) {
               ServerWorld var6 = (ServerWorld)var7;
               if (CombatBoundary.target(this, target, var5)
                  && CombatBoundary.corridor(var6, this.unitId(), this.getBlockPos(), target.getBlockPos())
                  && !(this.squaredDistanceTo(target) > 4.0)
                  && this.canSee(target)) {
                  ItemStack var8 = this.getMainHandStack();
                  float var9 = var8.isOf(Items.STONE_SWORD) ? 5.0F : (var8.isOf(Items.WOODEN_SWORD) ? 4.0F : 3.0F);
                  return target instanceof LivingEntity var10 && CombatBoundary.meleeWeapon(var8)
                     ? CombatArms.meleeHit(this, var10, var9)
                     : target.damage(this.getDamageSources().mobAttack(this), var9);
               }
            }

            return false;
         }
      } else {
         return false;
      }
   }

   @Override
   public boolean damage(DamageSource source, float amount) {
      World var4;
      if ((var4 = this.getWorld()) instanceof ServerWorld) {
         ServerWorld var3 = (ServerWorld)var4;
         Entity var6;
         if ((var6 = source.getAttacker()) instanceof ServerPlayerEntity) {
            ServerPlayerEntity var5 = (ServerPlayerEntity)var6;
            if (!(amount <= 0.0F)) {
               LightUnitLedger.Unit var7 = LightUnitEconomy.unit(var3.getServer(), this.unitId());
               if (var7 == null) {
                  return super.damage(source, amount);
               }

               if (var7.campaign().status() == LightUnitRecord.Status.CAPTURED) {
                  return false;
               }

               if (var7.kind() == LightUnitLedger.Kind.SOLDIER
                  && var7.owner() != null
                  && this.getHealth() - amount <= 4.0F
                  && LightUnitEconomy.captureMilitary(var3, this, var5)) {
                  this.setHealth(4.0F);
                  this.setTarget(null);
                  this.stopWalking();
                  return true;
               }

               if (var7.campaign().hostile() && var7.sale() == null && !var5.isCreative() && !var5.isSpectator()) {
                  this.truceUntil = var3.getServer().getOverworld().getTime() + 100L;
                  boolean var8 = super.damage(source, Math.min(amount, Math.max(0.0F, this.getHealth() - 4.0F)));
                  if (this.getHealth() <= 4.001F && this.isAlive() && LightUnitEconomy.capture(var3, this, var5)) {
                     this.setHealth(Math.max(this.getHealth(), 4.0F));
                     this.setTarget(null);
                     this.stopWalking();
                     return true;
                  }

                  return var8;
               }

               return super.damage(source, amount);
            }
         }
      }

      return super.damage(source, amount);
   }

   private boolean guardPath(ServerWorld var1) {
      BlockPos var2 = this.getBlockPos();
      if (!CombatBoundary.safe(var1, this.unitId(), var2)) {
         return false;
      } else {
         Path var3 = this.getNavigation().getCurrentPath();
         if (var3 != null && !var3.isFinished()) {
            BlockPos var4 = var3.getNodePos(var3.getCurrentNodeIndex());
            return CombatBoundary.corridor(var1, this.unitId(), var2, var4);
         } else {
            return true;
         }
      }
   }

   private void invalidateStaleWork(ServerWorld world, UUID owner) {
      boolean missingProject = this.blueprintCargo != null && !BlueprintProjects.exists(world, this.blueprintCargo);
      // After cancel, older builds cleared blueprintCargo but left carrying+mainhand set; treat that orphan haul the same.
      boolean orphanHaul = this.carrying && this.blueprintCargo == null && !this.getMainHandStack().isEmpty()
         && this.kind == WorkerWork.Kind.IDLE;
      if (missingProject || orphanHaul) {
         this.blueprintGoal = null;
         this.blueprintCargo = null;
         // Cancelled/removed projects leave no delivery target. Drop stranded haul so the worker can accept a new order.
         // Do not invent a recipient chest; physical items stay in-world for recovery.
         if (this.carrying || !this.getMainHandStack().isEmpty()) {
            ItemStack held = this.getMainHandStack();
            if (!held.isEmpty()) {
               this.dropStack(held.copy());
               this.equipStack(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            }
            this.carrying = false;
         }
         this.state = WorkerWork.State.IDLE;
      }
      if (owner == null) return;
      boolean lostSource = this.source != null && TerritoryTransferCleanup.revokedBinding(world, owner, this.source, this.territoryBindingEpoch);
      boolean lostDestination = this.target != null && TerritoryTransferCleanup.revokedBinding(world, owner, this.target, this.territoryBindingEpoch);
      boolean lostCamp = this.camp != null && TerritoryTransferCleanup.revokedBinding(world, owner, this.camp, this.territoryBindingEpoch);
      if (lostSource || lostDestination || lostCamp) {
         this.clearOwnerTask();
         this.source = null;
         this.target = null;
         this.camp = null;
         this.kind = WorkerWork.Kind.IDLE;
         this.haulOrderer = null;
         this.fetchSeed = false;
         this.pause(WorkerWork.State.NO_ACCESS);
      }
      if (this.food != null && TerritoryTransferCleanup.revokedBinding(world, owner, this.food, this.foodBindingEpoch)) this.food = null;
   }

   private void step(ServerWorld var1, UUID var2) {
      Predicate<BlockPos> var3 = point -> WorkerLand.permits(var1, this.unitId(), point)
            && (var2 == null || !TerritoryTransferCleanup.fenced(var1, var2, point));
      UUID var4 = (this.kind == WorkerWork.Kind.HAUL || this.ownerTasks.active() != null) && var2 != null && var2.equals(this.haulOrderer) ? this.haulOrderer : null;
      Predicate<BlockPos> var5 = point -> (var2 == null
               || !TerritoryTransferCleanup.invalidatedBinding(var1, var2, point, this.territoryBindingEpoch))
               && (var4 == null ? var3.test(point) : this.haulPermit(var1, var4, point))
               && (this.ownerTasks.active() == null || LightWork.ownerWorksite(var1, var2, point));
      this.resting = WorkerWork.needsRecovery(this.getHealth(), this.getMaxHealth(), this.resting);
      if (this.kind == WorkerWork.Kind.IDLE) {
         if (!this.resting && (this.state == WorkerWork.State.HURT || this.state == WorkerWork.State.WORKING
               || this.state == WorkerWork.State.TRADING || this.state == WorkerWork.State.ARCADE
               || this.state == WorkerWork.State.SETTLING))
            this.state = this.idleSupplyFailed ? WorkerWork.State.SUPPLY_FAILED : WorkerWork.State.IDLE;
         this.idleStep(var1, var2, var3);
      } else if (this.resting) {
         this.state = WorkerWork.State.HURT;
         if (this.camp != null && var3.test(this.camp) && this.nearOrWalk(var1, this.camp) && this.hunger >= 12) {
            this.heal(1.0F);
            this.spend();
         } else if (this.camp == null || !var3.test(this.camp)) {
            this.pause(WorkerWork.State.NO_ACCESS);
         }
      } else if (!WorkerLand.loaded(var1, this.source) || !WorkerLand.loaded(var1, this.target)) {
         this.pause(WorkerWork.State.UNAVAILABLE);
      } else if (var5.test(this.source) && var5.test(this.target)) {
         if (this.hunger < 5) {
            if (this.food != null && var3.test(this.food) && this.nearOrWalk(var1, this.food)) {
               ItemStack var6 = LightWork.take(var1, this.food, var3, ItemStack::isFood, 1);
               if (!var6.isEmpty()) {
                  this.addFood(var6);
                  this.eatPacked();
               }
            }

            if (this.hunger < 5) {
               if (this.food != null && var3.test(this.food) && !this.near(this.food)) {
                  this.state = WorkerWork.State.NO_FOOD;
               } else {
                  this.pause(WorkerWork.State.NO_FOOD);
               }

               return;
            }
         }

         this.state = WorkerWork.State.WORKING;
         if (this.kind == WorkerWork.Kind.FARM) {
            this.farm(var1, var5);
         } else if (this.kind == WorkerWork.Kind.HAUL) {
            this.haul(var1, var5);
         }
      } else {
         this.pause(WorkerWork.State.NO_ACCESS);
      }
   }

   private void idleStep(ServerWorld world, UUID owner, Predicate<BlockPos> permit) {
      if (this.camp == null) this.camp = this.getBlockPos().toImmutable();
      var unit = LightUnitEconomy.unit(world.getServer(), this.unitId());
      boolean wageDue = unit == null || unit.retry() > 0 || unit.due(world.getServer().getOverworld().getTime());
      boolean approaching = !this.near(this.camp) && !this.standbyApproached;
      var activity = LightIdleActivity.choose(new LightIdleActivity.Context(
         unit != null && owner != null && unit.kind() == LightUnitLedger.Kind.WORKER,
         this.campaign, this.kind, this.idleSupplyFailed ? WorkerWork.State.SUPPLY_FAILED : this.state, this.hunger, this.getHealth(), this.getMaxHealth(), this.resting,
         unit == null || unit.listed() || unit.sale() != null || unit.campaign().departingTo() != null,
         wageDue, this.busyCargo() || this.age < this.interactionUntil, approaching));
      if (activity != this.lastIdle) {
         org.slf4j.LoggerFactory.getLogger("societybots.observation").info(
            "SB_LIGHT_IDLE unit={} activity={} state={}", this.unitId(), activity, this.state);
         this.lastIdle = activity;
      }
      if (activity != LightIdleActivity.Activity.WANDER && this.idleGoal != null) {
         this.stopWalking(); this.idleGoal = null;
      }
      if (activity == LightIdleActivity.Activity.REST) {
         this.state = WorkerWork.State.HURT;
         if (permit.test(this.camp) && this.nearOrWalk(world, this.camp) && this.hunger >= 12) {
            this.heal(1.0F); this.spend();
         } else if (!permit.test(this.camp)) this.pause(WorkerWork.State.NO_ACCESS);
         return;
      }
      if (activity == LightIdleActivity.Activity.EAT) {
         if (this.food != null && permit.test(this.food) && this.nearOrWalk(world, this.food)) {
            ItemStack meal = LightWork.take(world, this.food, permit, ItemStack::isFood, 1);
            if (!meal.isEmpty()) { this.addFood(meal); this.eatPacked(); }
         }
         if (this.hunger < WorkerWork.STOP_BELOW) {
            if (this.food == null || !permit.test(this.food) || this.near(this.food)) this.stopWalking();
            if (this.state != WorkerWork.State.SUPPLY_FAILED) this.state = WorkerWork.State.NO_FOOD;
         } else if (this.state == WorkerWork.State.NO_FOOD) this.state = WorkerWork.State.IDLE;
         return;
      }
      if (activity == LightIdleActivity.Activity.HOLD) {
         if (this.idleSupplyFailed || this.state == WorkerWork.State.SUPPLY_FAILED || wageDue || this.age < this.interactionUntil || this.busyCargo()) {
            this.stopWalking(); return;
         }
         if (approaching && permit.test(this.camp) && this.loadedCorridor(world, this.camp, 26.0)) {
            this.nearOrWalk(world, this.camp);
            this.standbyApproached = this.pathGoal != null;
         }
         return;
      }
      if (activity != LightIdleActivity.Activity.WANDER) return;
      this.standbyApproached = true; // Never recreate the one-time standby approach after idle movement.
      if (this.idleGoal != null) {
         Path path = this.getNavigation().getCurrentPath();
         if (path == null || path.isFinished() || !this.idlePathAllowed(world, path, permit)) {
            this.stopWalking(); this.idleGoal = null;
         }
         return;
      }
      if (this.age < this.nextIdle || !this.getNavigation().isIdle()) return;
      this.nextIdle = this.age + 160 + this.random.nextInt(81);
      BlockPos goal = this.camp.add(this.random.nextInt(9) - 4, 0, this.random.nextInt(9) - 4);
      if (this.near(goal) || !WorkerLand.loaded(world, goal) || !LightUnitPopulation.safeGround(world, goal)
            || !permit.test(goal) || !this.loadedCorridor(world, goal, 12) || !WorkerLand.pathBudget(world)) return;
      Path path = this.walkPath(world, java.util.Set.of(goal));
      if (path == null || !path.reachesTarget() || !this.idlePathAllowed(world, path, permit)) return;
      this.idleGoal = goal; this.pathGoal = goal;
      this.startWalking(path, 0.65);
   }

   private boolean idlePathAllowed(ServerWorld world, Path path, Predicate<BlockPos> permit) {
      for (int i = path.getCurrentNodeIndex(); i < path.getLength(); i++) {
         BlockPos p = path.getNodePos(i);
         if (!p.isWithinDistance(this.camp, 6) || !WorkerLand.loaded(world, p)
               || !WorkerLand.loaded(world, p.up()) || !permit.test(p)
               || !LightUnitPopulation.safeGround(world, p)) return false;
      }
      return true;
   }

   private void farm(ServerWorld var1, Predicate<BlockPos> var2) {
      // Also bound subsequent approaches and refill trips after productive work.
      this.seedPreparation.begin(var1.getTime());
      if (this.busyCargo()) {
         this.deliver(var1, var2);
      } else {
         if (this.fetchSeed) {
            if (!this.seedTrip(var1, var2)) {
               return;
            }

            this.fetchSeed = false;
            if (this.seedStack().isEmpty()) {
               this.cell = (this.cell + 1) % 9;
               return;
            }
         }

         // Recorded points may be soil blocks or crop/standing cells. Resolve each column.
         BlockPos var3 = LightWork.cropCell(var1, this.source.add(this.cell % 3 - 1, 0, this.cell / 3 - 1), var2);
         LightWork.Crop var4 = LightWork.crop(var1, var3, var2);
         if (var4 == LightWork.Crop.UNAVAILABLE) {
            this.cell = (this.cell + 1) % 9;
            this.pause(WorkerWork.State.NO_ACCESS);
         } else if (var4 == LightWork.Crop.OTHER) {
            // Even a plot with no actionable crop must approach its recorded work point.
            if (this.nearOrWalk(var1, this.source) && !this.seedStack().isEmpty()) this.seedPreparation.clear();
            this.cell = (this.cell + 1) % 9;
         } else if (this.nearOrWalk(var1, var3)) {
            if (var4 == LightWork.Crop.MATURE_WHEAT) {
               List<ItemStack> var5 = LightWork.harvestWheat(var1, var3, var2, var1x -> var1x.size() <= this.cargo.size());
               if (var5.isEmpty()) {
                  this.cell = (this.cell + 1) % 9;
                  return;
               }

               int var6 = 0;

               for (ItemStack var7 : var5) {
                  if (var7.isOf(Items.WHEAT_SEEDS)) {
                     this.keepSeed(var7);
                  }

                  if (!var7.isEmpty()) {
                     this.cargo.setStack(var6++, var7);
                  }
               }

               if (this.getMainHandStack().getItem() instanceof HoeItem) {
                  this.getMainHandStack().damage(1, this, var0 -> var0.sendEquipmentBreakStatus(EquipmentSlot.MAINHAND));
               }

               this.spend();
            }

            ItemStack var9 = this.seedStack();
            boolean sowed = !var9.isEmpty() && LightWork.sowWheat(var1, var3, var2, var9);
            if (sowed) {
               this.supplies.markDirty();
               this.spend();
            }

            if (sowed || !var9.isEmpty() || var4 == LightWork.Crop.MATURE_WHEAT) {
               this.observeSupply("ready");
               this.seedPreparation.clear();
            }
            if (!sowed && var4 == LightWork.Crop.EMPTY_FARMLAND && var9.isEmpty()) {
               this.fetchSeed = true;
            } else {
               this.cell = (this.cell + 1) % 9;
            }
         }
      }
   }

   private boolean seedTrip(ServerWorld var1, Predicate<BlockPos> var2) {
      this.seedPreparation.begin(var1.getTime());
      if (this.seedPreparation.expired(var1.getTime()) || !LightWork.containerAvailable(var1, this.target, var2)) {
         this.observeSupply(this.seedPreparation.expired(var1.getTime()) ? "timeout" : "missing_chest_or_access");
         this.giveUpSeeds();
         return false;
      }
      if (!this.nearOrWalk(var1, this.target)) {
         return false;
      } else {
         ItemStack var3 = LightWork.take(var1, this.target, var2, var0 -> var0.isOf(Items.WHEAT_SEEDS), 8);
         if (var3.isEmpty()) {
            this.observeSupply("missing_items");
            this.giveUpSeeds();
            return false;
         }
         this.keepSeed(var3);
         if (!var3.isEmpty()) {
            this.cargo.setStack(0, var3);
         }

         this.observeSupply("success");
         // Keep the same budget until we return to a work cell with supplies.
         return true;
      }
   }

   private void observeSupply(String status) {
      dev.societybots.fabric.WorkObservation.supply(this, "light_seed", status, this.seedPreparation,
         "kind=" + this.kind + ";state=" + this.state + ";fetch_seed=" + this.fetchSeed + ";chest=" + this.target + ";source=" + this.source + ";navigation_idle=" + this.getNavigation().isIdle());
   }

   private void giveUpSeeds() {
      String message = WorkerWork.State.SUPPLY_FAILED.line();
      org.slf4j.LoggerFactory.getLogger("societybots.observation").warn(
         "SB_SUPPLY source=light_seed status=SUPPLY_FAILED uuid={} message={}", this.getUuid(), message);
      if (this.getServer() != null) {
         LightUnitLedger.Unit unit = LightUnitEconomy.unit(this.getServer(), this.unitId());
         ServerPlayerEntity owner = unit == null || unit.owner() == null ? null
            : this.getServer().getPlayerManager().getPlayer(unit.owner());
         if (owner != null) owner.sendMessage(Text.literal(this.displayName() + "：" + message), false);
      }
      this.fetchSeed = false;
      this.seedPreparation.clear();
      this.kind = WorkerWork.Kind.IDLE;
      this.clearOwnerTask();
      this.idleSupplyFailed = true;
      this.camp = this.getBlockPos().toImmutable();
      this.standbyApproached = false;
      this.pause(WorkerWork.State.SUPPLY_FAILED);
      this.repaint();
   }

   private void haul(ServerWorld var1, Predicate<BlockPos> var2) {
      if (this.busyCargo()) {
         this.deliver(var1, var2);
      } else if (this.nearOrWalk(var1, this.source) && LightWork.containerAvailable(var1, this.target, var2)) {
         ItemStack var3 = LightWork.take(var1, this.source, var2, var0 -> true, 16);
         if (!var3.isEmpty()) {
            this.equipStack(EquipmentSlot.MAINHAND, var3);
            this.setEquipmentDropChance(EquipmentSlot.MAINHAND, 1.0F);
            this.carrying = true;
            this.spend();
         }
      }
   }

   private void deliver(ServerWorld var1, Predicate<BlockPos> var2) {
      if (this.nearOrWalk(var1, this.target)) {
         if (this.carrying) {
            ItemStack var3 = this.getMainHandStack();
            if (LightWork.put(var1, this.target, var2, var3) > 0) {
               this.spend();
            }

            if (!var3.isEmpty()) {
               this.pause(WorkerWork.State.BLOCKED);
               return;
            }

            this.equipStack(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
            this.carrying = false;
         }

         for (int var5 = 0; var5 < this.cargo.size(); var5++) {
            ItemStack var4 = this.cargo.getStack(var5);
            if (!var4.isEmpty()) {
               if (LightWork.put(var1, this.target, var2, var4) > 0) {
                  this.cargo.markDirty();
                  this.spend();
               }

               if (!var4.isEmpty()) {
                  this.pause(WorkerWork.State.BLOCKED);
                  return;
               }
            }
         }
      }
   }

   private ItemStack seedStack() {
      for (int var1 = 0; var1 < this.supplies.size(); var1++) {
         if (this.supplies.getStack(var1).isOf(Items.WHEAT_SEEDS)) {
            return this.supplies.getStack(var1);
         }
      }

      return ItemStack.EMPTY;
   }

   private void keepSeed(ItemStack var1) {
      if (!var1.isEmpty() && var1.isOf(Items.WHEAT_SEEDS)) {
         ItemStack var2 = var1.copyWithCount(Math.min(var1.getCount(), 8));
         int var3 = var2.getCount() - this.supplies.addStack(var2.copy()).getCount();
         var1.decrement(var3);
      }
   }

   private void eatPacked() {
      for (int var1 = 0; var1 < this.supplies.size(); var1++) {
         ItemStack var2 = this.supplies.getStack(var1);
         if (!var2.isEmpty() && var2.getItem().getFoodComponent() != null) {
            int var3 = var2.getItem().getFoodComponent().getHunger();
            if (var3 > 0) {
               this.supplies.removeStack(var1, 1);
               this.supplies.markDirty();
               this.hunger = Math.min(20, this.hunger + var3);
               return;
            }
         }
      }
   }

   private void spend() {
      if (++this.effort >= 8) {
         this.effort = 0;
         this.hunger = Math.max(0, this.hunger - 1);
      }
   }

   private void pause(WorkerWork.State var1) {
      this.state = var1;
      this.stopWalking();
   }

   private void stopWalking() {
      if (!this.getNavigation().isIdle()) {
         this.getNavigation().stop();
      }

      this.pathGoal = null;
      this.idleGoal = null;
      this.backupGoal = null;
      this.workPath = null;
      this.movementWatchdog.clear();
   }

   private void startWalking(Path path, double speed) {
      this.workPath = path;
      this.getNavigation().startMovingAlong(path, speed);
   }

   private BlockPos segmentGoal(BlockPos goal) {
      BlockPos from = this.getBlockPos();
      Routes.Pos next = WalkPlanning.segment(new Routes.Pos(from.getX(), from.getY(), from.getZ()),
         new Routes.Pos(goal.getX(), goal.getY(), goal.getZ()));
      return new BlockPos(next.x(), next.y(), next.z());
   }

   private boolean movementPermitted(ServerWorld world, BlockPos pos) {
      if (this.combatPath || this.escorting) return CombatBoundary.safe(world, this.unitId(), pos);
      var unit = LightUnitEconomy.unit(world.getServer(), this.unitId());
      UUID owner = unit == null ? null : unit.owner();
      if (owner != null && TerritoryTransferCleanup.fenced(world, owner, pos)) return false;
      return (this.kind == WorkerWork.Kind.HAUL || this.ownerTasks.active() != null) && owner != null && owner.equals(this.haulOrderer)
         ? this.haulPermit(world, owner, pos) : LandAuthority.mayTraverseLight(world, this.unitId(), pos);
   }

   private boolean safeNavigationPath(ServerWorld world, Path path) {
      if (path == null || path.getEnd() == null || !path.reachesTarget()) return false;
      BlockPos previous = path.getNodePos(Math.max(0, path.getCurrentNodeIndex() - 1));
      for (int i = path.getCurrentNodeIndex(); i < path.getLength(); i++) {
         BlockPos pos = path.getNodePos(i);
         if (!WalkTerrain.standable(world, pos) || !this.movementPermitted(world, pos)
               || !previous.equals(pos) && !WalkTerrain.stepClear(world, previous, pos)) return false;
         previous = pos;
      }
      return true;
   }

   private void watchMovement(ServerWorld world) {
      if (this.pathGoal == null) return;
      if (WarSkirmishes.controlsLight(world, this.unitId()) || QuickWarOrders.controlsLight(world, this.unitId())) return;
      Path ownedPath = this.getNavigation().getCurrentPath();
      if (ownedPath != null && ownedPath != this.workPath) {
         // Another controller owns motion now; discard only this work observer's stale goal.
         this.pathGoal = null; this.idleGoal = null; this.backupGoal = null; this.workPath = null;
         this.movementWatchdog.clear(); return;
      }
      if (this.backupGoal != null && (this.near(this.backupGoal) || this.age >= this.backupUntil)) {
         this.getNavigation().stop(); this.backupGoal = null; this.nextPath = this.age;
      }
      Path path = this.getNavigation().getCurrentPath();
      if (path != null && !path.isFinished() && !this.safeNavigationPath(world, path)) {
         this.unstick(world, this.pathGoal, "terrain_or_land_denied"); return;
      }
      if (this.near(this.pathGoal)) { this.movementWatchdog.clear(); return; }
      if (this.movementWatchdog.stalled(world.getTime(), this.getX(), this.getY(), this.getZ()))
         this.unstick(world, this.pathGoal, "stationary_200_ticks");
   }

   private void unstick(ServerWorld world, BlockPos failed, String cause) {
      this.getNavigation().stop();
      this.backupGoal = null;
      this.failedPathGoal = failed.toImmutable(); this.avoidGoalUntil = this.age + 200;
      this.movementWatchdog.progress(world.getTime(), this.getX(), this.getY(), this.getZ());
      dev.societybots.fabric.WorkObservation.movement(this, "RECOVERING", cause, failed);
      this.nextIdle = this.age;
      if (this.kind == WorkerWork.Kind.FARM) this.cell = (this.cell + 1) % 9;
      int first = Math.floorMod(this.recoveryHeading++, 4);
      for (int i = 0; i < 4; i++) {
         var direction = net.minecraft.util.math.Direction.fromHorizontal((first + i) % 4);
         for (int dy = -1; dy <= 1; dy++) {
            BlockPos backup = this.getBlockPos().offset(direction, 2).up(dy);
            if (!this.loadedCorridor(world, backup, 4) || !LightUnitPopulation.safeGround(world, backup)
                  || !this.movementPermitted(world, backup) || !WorkerLand.pathBudget(world)) continue;
            if (this.idleGoal != null && this.camp != null && !backup.isWithinDistance(this.camp, 6)) continue;
            Path path = this.walkPath(world, java.util.Set.of(backup));
            if (!this.safeNavigationPath(world, path)) continue;
            this.backupGoal = backup; this.backupUntil = this.age + 80;
            this.startWalking(path, 0.8);
            return;
         }
      }
      this.pathGoal = null; this.idleGoal = null;
      this.state = WorkerWork.State.BLOCKED;
      this.nextPath = this.age + 20;
      dev.societybots.fabric.WorkObservation.movement(this, "BLOCKED", "no_permitted_backup:" + cause, failed);
   }

   private boolean near(BlockPos var1) {
      return var1 != null && dev.societybots.core.WorkProgress.arrived(
         this.getBlockX(), this.getBlockY(), this.getBlockZ(), var1.getX(), var1.getY(), var1.getZ());
   }

   private boolean nearOrWalk(ServerWorld var1, BlockPos var2) {
      return this.nearOrWalk(var1, var2, 64.0);
   }

   private boolean nearOrWalk(ServerWorld var1, BlockPos var2, double var3) {
      return this.nearOrWalk(var1, var2, var3, null);
   }

   private boolean nearOrWalk(ServerWorld var1, BlockPos var2, double var3, BlockPos projectTarget) {
      if (this.backupGoal != null) return false;
      if (this.near(var2)) {
         this.stopWalking();
         return true;
      } else {
         if (this.pathGoal != null && !this.pathGoal.equals(var2)) {
            this.getNavigation().stop();
            this.pathGoal = null;
            this.idleGoal = null;
         }

         if (var2 != null && !(var2.equals(this.failedPathGoal) && this.age < this.avoidGoalUntil)
            && this.loadedCorridor(var1, var2, Math.min(64, var3)) && this.getNavigation().isIdle() && this.age >= this.nextPath && WorkerLand.pathBudget(var1)
            )
          {
            this.nextPath = this.age + 60;
            this.pathGoal = var2;
            BlockPos segment = segmentGoal(var2);
            // All endpoints use safe stands, including containers and crops at soil height.
            var stands = this.approachStands(var1, segment, Math.min(64, var3));
            Path path = this.farmApproachPath(var1, segment, stands);
            // Only intermediate project legs can move. Charge a second search only if the first ran.
            boolean detour = path == null && projectTarget != null && !var2.equals(projectTarget)
               && (stands.isEmpty() || WorkerLand.pathBudget(var1));
            if (detour) path = this.segmentDetourPath(var1, segment, projectTarget);
            if (path != null && this.safeNavigationPath(var1, path)) {
               if (detour) {
                  this.projectWaypoint = path.getTarget();
                  this.pathGoal = this.projectWaypoint;
               }
               this.startWalking(path, 1.0);
            } else if (this.movementWatchdog.failed(var2)) {
               this.unstick(var1, var2, "same_target_failed_twice");
            }
         }

         return false;
      }
   }

   private Path farmApproachPath(ServerWorld world, BlockPos goal, double range) {
      return this.farmApproachPath(world, goal, this.approachStands(world, goal, range));
   }

   private java.util.Set<BlockPos> approachStands(ServerWorld world, BlockPos goal, double range) {
      java.util.Set<BlockPos> stands = new java.util.HashSet<>();
      for (BlockPos p : BlockPos.iterate(goal.add(-1, -1, -1), goal.add(1, 1, 1))) {
         if (this.loadedCorridor(world, p, range) && WorkerLand.loaded(world, p)
               && this.movementPermitted(world, p) && LightUnitPopulation.safeGround(world, p)) {
            stands.add(p.toImmutable());
         }
      }
      return stands;
   }

   private Path farmApproachPath(ServerWorld world, BlockPos goal, java.util.Set<BlockPos> stands) {
      Path path = stands.isEmpty() ? null : this.walkPath(world, stands);
      if (path == null || path.getEnd() == null) return null;
      var end = path.getEnd();
      return dev.societybots.core.WorkProgress.arrived(end.x, end.y, end.z, goal.getX(), goal.getY(), goal.getZ())
         ? path : null;
   }

   /** Search the two rings outside the normal approach in one bounded, multi-goal walk. */
   private Path segmentDetourPath(ServerWorld world, BlockPos segment, BlockPos target) {
      BlockPos from = this.getBlockPos();
      double remaining = from.getSquaredDistance(target);
      java.util.Set<BlockPos> stands = new java.util.HashSet<>();
      for (int dx = -3; dx <= 3; dx++) for (int dz = -3; dz <= 3; dz++) {
         if (Math.abs(dx) <= 1 && Math.abs(dz) <= 1) continue;
         for (int dy = -1; dy <= 1; dy++) {
            BlockPos p = segment.add(dx, dy, dz);
            if (this.near(p) || p.getSquaredDistance(from) > WalkPlanning.SEGMENT_LENGTH * WalkPlanning.SEGMENT_LENGTH
                  || p.getSquaredDistance(target) >= remaining || !WalkTerrain.standable(world, p)
                  || !this.blueprintCorridor(world, p)) continue;
            stands.add(p);
            break; // One footing per column, at most 40 destinations for Routes.
         }
      }
      return stands.isEmpty() ? null : this.walkPath(world, stands);
   }

   /** Same loaded-cell graph as WorkWalk; vanilla navigation only executes the resulting steps. */
   private Path walkPath(ServerWorld world, java.util.Set<BlockPos> goals) {
      BlockPos from = walkStart(BlockPos.ofFloored(this.getX(), this.getY() + 0.5, this.getZ()),
         pos -> WalkTerrain.loaded(world, pos) && WalkTerrain.loaded(world, pos.up())
            && this.movementPermitted(world, pos) && this.movementPermitted(world, pos.up()),
         pos -> WalkTerrain.standable(world, pos));
      if (from == null) return null;
      java.util.Set<Routes.Pos> destinations = new java.util.HashSet<>();
      for (BlockPos goal : goals) destinations.add(new Routes.Pos(goal.getX(), goal.getY(), goal.getZ()));
      Routes.View view = new Routes.View() {
         public boolean loaded(Routes.Pos p) { return WalkTerrain.loaded(world, new BlockPos(p.x(), p.y(), p.z())); }
         public boolean permitted(Routes.Node node) {
            Routes.Pos p = node.pos();
            BlockPos pos = new BlockPos(p.x(), p.y(), p.z());
            return Math.abs((long)p.x() - from.getX()) <= WalkPlanning.SEGMENT_LENGTH + 12
               && Math.abs((long)p.z() - from.getZ()) <= WalkPlanning.SEGMENT_LENGTH + 12
               && Math.abs((long)p.y() - from.getY()) <= WalkPlanning.SEGMENT_LENGTH + 12 && WalkTerrain.standable(world, pos)
               && movementPermitted(world, pos);
         }
         public List<Routes.Arc> observedEdges(Routes.Node node) {
            BlockPos pos = new BlockPos(node.pos().x(), node.pos().y(), node.pos().z());
            List<Routes.Arc> edges = new ArrayList<>();
            for (var direction : net.minecraft.util.math.Direction.Type.HORIZONTAL) for (int dy = -1; dy <= 1; dy++) {
               BlockPos to = pos.offset(direction).up(dy);
               if (WalkTerrain.stepClear(world, pos, to))
                  edges.add(new Routes.Arc(new Routes.Node(new Routes.Pos(to.getX(), to.getY(), to.getZ()), Routes.Mode.WALK), dy == 0 ? 1 : 2));
            }
            return edges;
         }
      };
      Routes route = new Routes(view, new Routes.Node(new Routes.Pos(from.getX(), from.getY(), from.getZ()), Routes.Mode.WALK), destinations, 1024);
      Routes.State result;
      do { result = route.step(256); } while (result == Routes.State.SEARCHING);
      if (result != Routes.State.FOUND) return null;
      List<net.minecraft.entity.ai.pathing.PathNode> nodes = new ArrayList<>();
      for (Routes.Node node : route.path()) {
         var step = new net.minecraft.entity.ai.pathing.PathNode(node.pos().x(), node.pos().y(), node.pos().z());
         step.type = net.minecraft.entity.ai.pathing.PathNodeType.WALKABLE;
         nodes.add(step);
      }
      var end = nodes.get(nodes.size() - 1);
      return new Path(nodes, new BlockPos(end.x, end.y, end.z), true);
   }

   /** Recover a terrain origin at staging without moving the entity or escaping a denied cell. */
   private static BlockPos walkStart(BlockPos from, Predicate<BlockPos> allowed, Predicate<BlockPos> standable) {
      if (!allowed.test(from)) return null;
      if (standable.test(from)) return from;
      BlockPos best = null;
      double distance = Double.POSITIVE_INFINITY;
      for (BlockPos pos : BlockPos.iterate(from.add(-1, -1, -1), from.add(1, 1, 1))) {
         if (Math.abs(pos.getX() - from.getX()) + Math.abs(pos.getY() - from.getY()) + Math.abs(pos.getZ() - from.getZ()) > 1
               || !allowed.test(pos) || !standable.test(pos)) continue;
         double candidate = pos.getSquaredDistance(from);
         if (candidate < distance) { best = pos.toImmutable(); distance = candidate; }
      }
      return best;
   }

   public long beginTaskUtterance() { return this.ownerTasks.beginUtterance(); }
   public long taskRevision() { return this.ownerTasks.revision(); }

   boolean idleForOwnerTask() {
      return this.kind == WorkerWork.Kind.IDLE && this.state == WorkerWork.State.IDLE && !this.busyCargo()
            && (this.ownerTasks.active() == null || this.ownerTasks.active() == dev.societybots.core.LightTaskOrders.Task.STOP);
   }

   private void clearOwnerTask() {
      this.ownerTasks.cancel();
      this.taskOwner = null;
      this.taskAnchor = null;
      this.naturalGoal = null;
      this.nextNaturalScan = 0;
   }

   boolean assignOwnerTask(ServerPlayerEntity owner, dev.societybots.core.LightTaskOrders.Task task,
                           BlockPos from, BlockPos to) {
      ServerWorld world = owner.getServerWorld();
      var unit = LightUnitEconomy.unit(world.getServer(), this.unitId());
      if (!world.getServer().isOnThread() || this.getWorld() != world || !this.isAlive()
            || !LightEmployeeControl.taskAuthorized(unit, owner.getUuid())
            || BlueprintProjects.crewAssigned(world, this.unitId())
            || QuickWarOrders.controlsLight(world, this.unitId()) || WarSkirmishes.controlsLight(world, this.unitId())) return false;
      if (task == dev.societybots.core.LightTaskOrders.Task.FARM || task == dev.societybots.core.LightTaskOrders.Task.HAUL) {
         if (from == null) from = this.source;
         if (to == null) to = this.target;
         if (task == dev.societybots.core.LightTaskOrders.Task.FARM) {
            if (from != null && (!WorkerLand.loaded(world,from)
                  || !world.getBlockState(from).isOf(Blocks.FARMLAND)
                     && (!WorkerLand.loaded(world,from.down()) || !world.getBlockState(from.down()).isOf(Blocks.FARMLAND)))) from=null;
            if (from == null) for (BlockPos p : BlockPos.iterate(owner.getBlockPos().add(-4,-2,-4), owner.getBlockPos().add(4,1,4))) {
               if (LightWork.ownerWorksite(world, owner.getUuid(), p) && world.getBlockState(p).isOf(Blocks.FARMLAND)) { from=p.toImmutable(); break; }
            }
            if (to == null) for (BlockPos p : BlockPos.iterate(this.getBlockPos().add(-8,-2,-8), this.getBlockPos().add(8,2,8))) {
               if (LightWork.ownerWorksite(world, owner.getUuid(), p)
                     && LightWork.containerAvailable(world,p,point->LightWork.ownerWorksite(world,owner.getUuid(),point))) { to=p.toImmutable(); break; }
            }
         }
         if (from == null || to == null || from.equals(to) || !from.isWithinDistance(this.getPos(),20)
               || !to.isWithinDistance(this.getPos(),20) || !from.isWithinDistance(to,20)
               || !LightWork.ownerWorksite(world,owner.getUuid(),from) || !LightWork.ownerWorksite(world,owner.getUuid(),to)
               || !LightWork.containerAvailable(world,to,point->LightWork.ownerWorksite(world,owner.getUuid(),point))
               || task == dev.societybots.core.LightTaskOrders.Task.HAUL
                  && !LightWork.containerAvailable(world,from,point->LightWork.ownerWorksite(world,owner.getUuid(),point))) return false;
      }
      this.refreshContract(unit);
      if (task == dev.societybots.core.LightTaskOrders.Task.HAUL && !this.carrying && !this.getMainHandStack().isEmpty()) {
         ItemStack held=this.getMainHandStack();
         var remainder=this.supplies.addStack(held.copy());
         this.equipStack(EquipmentSlot.MAINHAND,remainder);
         if(!remainder.isEmpty()) return false;
      }
      this.clearOwnerTask();
      this.ownerTasks.assign(task);
      this.taskOwner=owner.getUuid();
      this.taskAnchor=(task == dev.societybots.core.LightTaskOrders.Task.RALLY || task == dev.societybots.core.LightTaskOrders.Task.FOLLOW
            ? owner.getBlockPos() : this.getBlockPos()).toImmutable();
      this.kind=switch(task) { case FARM -> WorkerWork.Kind.FARM; case HAUL -> WorkerWork.Kind.HAUL; default -> WorkerWork.Kind.IDLE; };
      this.source=from;
      this.target=to;
      this.haulOrderer=owner.getUuid();
      this.territoryBindingEpoch=TerritoryTransferCleanup.bindingEpoch(world);
      this.cell=0;
      this.fetchSeed=false;
      this.seedPreparation.clear();
      this.idleSupplyFailed=false;
      this.stopWalking();
      this.state=task==dev.societybots.core.LightTaskOrders.Task.STOP?WorkerWork.State.IDLE:WorkerWork.State.WORKING;
      if (this.kind == WorkerWork.Kind.FARM) this.seedPreparation.begin(world.getTime());
      this.repaint();
      return true;
   }

   /** Bounded deterministic execution; deliberately contains no model hook. */
   private boolean ownerTaskStep(ServerWorld world, LightUnitLedger.Unit unit) {
      if (!LightEmployeeControl.taskAuthorized(unit,this.taskOwner)) {
         this.clearOwnerTask(); this.kind=WorkerWork.Kind.IDLE; this.pause(WorkerWork.State.NO_ACCESS); return true;
      }
      if (this.ownerTasks.active() == dev.societybots.core.LightTaskOrders.Task.STOP) {
         this.pause(WorkerWork.State.IDLE); return true;
      }
      if (this.ownerTasks.active() == dev.societybots.core.LightTaskOrders.Task.FARM || this.ownerTasks.active() == dev.societybots.core.LightTaskOrders.Task.HAUL) return false;
      if (this.hunger < WorkerWork.STOP_BELOW || WorkerWork.needsRecovery(this.getHealth(),this.getMaxHealth(),this.resting)) {
         this.pause(this.hunger < WorkerWork.STOP_BELOW?WorkerWork.State.NO_FOOD:WorkerWork.State.HURT); return true;
      }
      if (this.ownerTasks.active() == dev.societybots.core.LightTaskOrders.Task.FOLLOW || this.ownerTasks.active() == dev.societybots.core.LightTaskOrders.Task.RALLY) {
         var owner=world.getServer().getPlayerManager().getPlayer(this.taskOwner);
         BlockPos goal=this.ownerTasks.active() == dev.societybots.core.LightTaskOrders.Task.FOLLOW
               ? owner != null && owner.isAlive() && owner.getServerWorld()==world ? owner.getBlockPos() : null : this.taskAnchor;
         if (goal == null || !this.loadedCorridor(world,goal,64) || !this.movementPermitted(world,goal)) this.pause(WorkerWork.State.UNAVAILABLE);
         else { this.state=WorkerWork.State.WORKING; this.nearOrWalk(world,goal); }
         return true;
      }
      boolean chop=this.ownerTasks.active() == dev.societybots.core.LightTaskOrders.Task.CHOP;
      if (this.naturalGoal != null && !LightWork.naturalTarget(world,this.unitId(),this.taskOwner,this.naturalGoal,chop)) {
         this.naturalGoal=null; this.stopWalking();
      }
      if (this.naturalGoal == null && this.taskAnchor != null) {
         if(this.age < this.nextNaturalScan) return true;
         this.nextNaturalScan=this.age+100;
         double distance=Double.MAX_VALUE;
         for(BlockPos p:BlockPos.iterate(this.taskAnchor.add(-8,-2,-8),this.taskAnchor.add(8,5,8))) {
            if(!WorkerLand.loaded(world,p)) continue;
            var block=world.getBlockState(p);
            if(chop?!block.isIn(net.minecraft.registry.tag.BlockTags.LOGS):!block.isOf(Blocks.SWEET_BERRY_BUSH)) continue;
            double d=p.getSquaredDistance(this.getPos());
            if(d<distance && LightWork.naturalTarget(world,this.unitId(),this.taskOwner,p,chop)) { this.naturalGoal=p.toImmutable(); distance=d; }
         }
      }
      if(this.naturalGoal == null) { this.pause(WorkerWork.State.UNAVAILABLE); return true; }
      if(!this.approachHarvest(world,this.naturalGoal,chop)) return true;
      var loot=LightWork.harvestNatural(world,this.unitId(),this.taskOwner,this.naturalGoal,chop,stacks->{
         var copy=new SimpleInventory(this.cargo.size());
         for(int i=0;i<this.cargo.size();i++) copy.setStack(i,this.cargo.getStack(i).copy());
         for(var stack:stacks) if(!copy.addStack(stack.copy()).isEmpty()) return false;
         return true;
      });
      if(loot.isEmpty()) { this.pause(WorkerWork.State.BLOCKED); return true; }
      for(var stack:loot) { var excess=this.cargo.addStack(stack); if(!excess.isEmpty()) this.dropStack(excess); }
      if(!this.carrying && !this.getMainHandStack().isEmpty() && this.getMainHandStack().isDamageable())
         this.getMainHandStack().damage(1,this,e->e.sendEquipmentBreakStatus(EquipmentSlot.MAINHAND));
      this.spend(); this.naturalGoal=null; this.nextNaturalScan=0; this.state=WorkerWork.State.WORKING;
      return true;
   }

   private boolean visibleHarvest(ServerWorld world, net.minecraft.util.math.Vec3d eye, BlockPos goal) {
      if(eye.squaredDistanceTo(net.minecraft.util.math.Vec3d.ofCenter(goal))>20.25) return false;
      var hit=world.raycast(new net.minecraft.world.RaycastContext(eye,net.minecraft.util.math.Vec3d.ofCenter(goal),
            net.minecraft.world.RaycastContext.ShapeType.OUTLINE,net.minecraft.world.RaycastContext.FluidHandling.NONE,this));
      return hit.getType()==net.minecraft.util.hit.HitResult.Type.BLOCK && hit.getBlockPos().equals(goal);
   }

   /** A top log needs a visible stand back from the trunk, not arrival inside its base. */
   private boolean approachHarvest(ServerWorld world,BlockPos goal,boolean chop) {
      if(this.visibleHarvest(world,this.getEyePos(),goal)) { this.stopWalking(); return true; }
      if(!this.getNavigation().isIdle() || this.age<this.nextPath || !WorkerLand.pathBudget(world)) return false;
      this.nextPath=this.age+40;
      BlockPos root=LightWork.naturalApproach(world,goal,chop), stand=null;
      double distance=Double.MAX_VALUE;
      for(BlockPos p:BlockPos.iterate(root.add(-3,-1,-3),root.add(3,1,3))) {
         double d=p.getSquaredDistance(this.getPos());
         if(d>=distance || !this.loadedCorridor(world,p,20) || !WalkTerrain.standable(world,p)
               || !this.movementPermitted(world,p) || p.equals(this.failedPathGoal) && this.age<this.avoidGoalUntil) continue;
         var eye=net.minecraft.util.math.Vec3d.ofBottomCenter(p).add(0,this.getEyeY()-this.getY(),0);
         if(this.visibleHarvest(world,eye,goal)) { stand=p.toImmutable(); distance=d; }
      }
      if(stand==null) { this.pause(WorkerWork.State.BLOCKED); return false; }
      this.pathGoal=stand;
      Path path=this.walkPath(world,java.util.Set.of(stand));
      if(path!=null && this.safeNavigationPath(world,path)) this.startWalking(path,1.0);
      else if(this.movementWatchdog.failed(stand)) this.unstick(world,stand,"harvest_approach_failed_twice");
      return false;
   }

   boolean assignWork(ServerWorld var1, WorkerWork.Kind var2, BlockPos var3, BlockPos var4) {
      return this.assignWork(var1, var2, var3, var4, null);
   }

   boolean assignWork(ServerWorld var1, WorkerWork.Kind var2, BlockPos var3, BlockPos var4, UUID var5) {
      LightUnitLedger.Unit var6 = LightUnitEconomy.unit(var1.getServer(), this.unitId());
      if (var6 != null
         && var6.owner() != null
         && !var6.listed()
         && var6.campaign().departingTo() == null
         && !this.busyCargo()
         && !BlueprintProjects.crewAssigned(var1, this.unitId())) {
         this.refreshContract(var6);
         this.standbyApproached = false;
         if (var2 == WorkerWork.Kind.IDLE) {
            this.clearOwnerTask();
            this.seedPreparation.clear();
            this.idleSupplyFailed = false;
            this.fetchSeed = false;
            this.kind = var2;
            this.haulOrderer = null;
            this.source = null;
            this.target = null;
            this.pause(WorkerWork.State.IDLE);
            this.repaint();
            return true;
         } else {
            UUID var7 = var2 == WorkerWork.Kind.HAUL && var6.funding() != LightUnitLedger.Funding.PERSONAL_BOT && var6.owner().equals(var5) ? var5 : null;
            Predicate<BlockPos> var8 = var7 == null ? var2x -> WorkerLand.permits(var1, this.unitId(), var2x) : var3x -> this.haulPermit(var1, var7, var3x);
            if (var8.test(var3)
               && var8.test(var4)
               && !TerritoryTransferCleanup.fenced(var1, var6.owner(), var3)
               && !TerritoryTransferCleanup.fenced(var1, var6.owner(), var4)
               && !var3.equals(var4)
               && var3.isWithinDistance(this.getPos(), 20.0)
               && var4.isWithinDistance(this.getPos(), 20.0)
               && var3.isWithinDistance(var4, 20.0)
               && LightWork.containerAvailable(var1, var4, var8)
               && (var2 != WorkerWork.Kind.HAUL || LightWork.containerAvailable(var1, var3, var8))) {
               if (var2 == WorkerWork.Kind.HAUL && !this.getMainHandStack().isEmpty()) {
                  ItemStack var11 = this.getMainHandStack();
                  ItemStack var10 = this.supplies.addStack(var11.copy());
                  this.equipStack(EquipmentSlot.MAINHAND, var10);
                  if (!var10.isEmpty()) {
                     return false;
                  }
               } else if (var2 == WorkerWork.Kind.FARM && this.getMainHandStack().isEmpty()) {
                  for (int var9 = 0; var9 < this.supplies.size(); var9++) {
                     if (this.supplies.getStack(var9).getItem() instanceof HoeItem) {
                        this.equipStack(EquipmentSlot.MAINHAND, this.supplies.removeStack(var9, 1));
                        this.setEquipmentDropChance(EquipmentSlot.MAINHAND, 1.0F);
                        break;
                     }
                  }
               }

               if (this.camp == null || !var8.test(this.camp)) {
                  this.camp = var3.toImmutable();
               }

               if (this.camp.isWithinDistance(var3, 20.0) && this.camp.isWithinDistance(var4, 20.0)) {
                  this.source = var3.toImmutable();
                  this.clearOwnerTask();
                  this.target = var4.toImmutable();
                  this.territoryBindingEpoch = TerritoryTransferCleanup.bindingEpoch(var1);
                  this.idleSupplyFailed = false;
                  this.kind = var2;
                  this.haulOrderer = var7;
                  this.cell = 0;
                  this.fetchSeed = false;
                  this.seedPreparation.clear();
                  this.state = WorkerWork.State.WORKING;
                  if (var2 == WorkerWork.Kind.FARM) {
                     // Successful assignment precedes the acceptance acknowledgement.
                     this.seedPreparation.begin(var1.getTime());
                     this.observeSupply("in_progress");
                  }
                  this.stopWalking();
                  this.repaint();
                  return true;
               } else {
                  return false;
               }
            } else {
               return false;
            }
         }
      } else {
         return false;
      }
   }

   boolean recallToCamp(ServerWorld world) {
      BlockPos home = this.camp;
      if (home == null || !WorkerLand.loaded(world, home) || !WorkerLand.permits(world, this.unitId(), home)
            || !this.loadedCorridor(world, home, 26) || !this.assignWork(world, WorkerWork.Kind.IDLE, null, null)) return false;
      this.interactionUntil = this.age; this.nextIdle = this.age + 200;
      this.nearOrWalk(world, home);
      this.standbyApproached = this.pathGoal != null || this.near(home);
      return true;
   }

   private boolean haulPermit(ServerWorld var1, UUID var2, BlockPos var3) {
      return LandAuthority.mayDoExplicitWork(var1, var2, var3);
   }

   boolean assignFood(ServerWorld var1, BlockPos var2) {
      LightUnitLedger.Unit var3 = LightUnitEconomy.unit(var1.getServer(), this.unitId());
      if (var3 != null
         && var3.owner() != null
         && !var3.listed()
         && var2 != null
         && var2.isWithinDistance(this.getPos(), 20.0)
         && !TerritoryTransferCleanup.fenced(var1, var3.owner(), var2)
         && LightWork.containerAvailable(var1, var2, var2x -> WorkerLand.permits(var1, this.unitId(), var2x))) {
         this.food = var2.toImmutable();
         this.foodBindingEpoch = TerritoryTransferCleanup.bindingEpoch(var1);
         return true;
      } else {
         return false;
      }
   }

   @Override
   public void onDeath(DamageSource damageSource) {
      World var3;
      if ((var3 = this.getWorld()) instanceof ServerWorld) {
         ServerWorld var2 = (ServerWorld)var3;
         if (!this.deathSettled && (this.getRemovalReason() == null || this.getRemovalReason() == RemovalReason.KILLED)) {
            this.deathSettled = true;
            LightUnitArcade.cancel(this);
            if (!LightUnitEconomy.isDead(var2.getServer(), this.unitId())) {
               Entity attacker = damageSource.getAttacker();
               var proof = attacker == null ? null : LightUnitEconomy.armedCasualty(
                  this, LightUnitEconomy.unit(var2.getServer(), this.unitId())
               );
               // Queueing death may synchronously clear the live ledger row and equipment.
               if (LightUnitEconomy.queueDeath(var2, this) && proof != null) {
                  LiveWars.scoreArmedLightCasualty(var2, attacker, proof, false);
               }
            }
         }
      }

      super.onDeath(damageSource);
   }

   @Override
   protected void dropInventory() {
   }

   @Override
   protected void dropEquipment(DamageSource source, int lootingMultiplier, boolean allowDrops) {
   }

   @Override
   protected void dropLoot(DamageSource damageSource, boolean causedByPlayer) {
   }

   void leaveRemains(ServerWorld var1) {
      ArrayList<ItemStack> var2 = new ArrayList<>();

      SimpleInventory[] var6;
      for (SimpleInventory var3 : var6 = new SimpleInventory[]{this.supplies, this.cargo}) {
         for (int var7 = 0; var7 < var3.size(); var7++) {
            ItemStack var8 = var3.removeStack(var7);
            if (!var8.isEmpty()) {
               var2.add(var8);
            }
         }
      }

      for (EquipmentSlot var12 : EquipmentSlot.values()) {
         ItemStack var23 = this.getEquippedStack(var12);
         if (!var23.isEmpty()) {
            this.equipStack(var12, ItemStack.EMPTY);
            var2.add(var23);
         }
      }

      BlockPos var13 = this.getBlockPos();
      if (!var2.isEmpty() && LandAuthority.mayPlacePublicRemains(var1, this.unitId(), var13)) {
         int[] var24;
         for (int var15 : var24 = new int[]{4, 0, 1, 2, 3, 5, 6, 7, 8}) {
            BlockPos var25 = var13.add(var15 % 3 - 1, 0, var15 / 3 - 1);
            BlockEntity var10;
            if (LightUnitPopulation.safeGround(var1, var25)
               && LandAuthority.mayPlacePublicRemains(var1, this.unitId(), var25)
               && var1.getBlockState(var25).isReplaceable()
               && var1.getBlockEntity(var25) == null
               && var1.setBlockState(var25, Blocks.BARREL.getDefaultState(), 3)
               && (var10 = var1.getBlockEntity(var25)) instanceof BarrelBlockEntity) {
               BarrelBlockEntity var9 = (BarrelBlockEntity)var10;
               var9.setCustomName(Text.literal(LightNames.relic(this.personalName())));

               for (int var11 = 0; var11 < var2.size(); var11++) {
                  var9.setStack(var11, (ItemStack)var2.get(var11));
               }

               var9.markDirty();
               return;
            }
         }
      }

      for (ItemStack var16 : var2) {
         ItemEntity var22 = new ItemEntity(var1, this.getX(), this.getY(), this.getZ(), var16);
         var22.setToDefaultPickupDelay();
         var22.setInvulnerable(true);
         var1.spawnEntity(var22);
      }
   }

   @Override
   public void writeCustomDataToNbt(NbtCompound nbt) {
      super.writeCustomDataToNbt(nbt);
      NbtCompound var2 = new NbtCompound();
      nbt.put("societybots:light_unit_v1", var2);
      var2.putString("PersonalName", this.personalName());
      if (this.boundContract != null) {
         var2.putUuid("WorkContract", this.boundContract);
      }

      if (this.blueprintCargo != null) {
         var2.putUuid("BlueprintCargo", this.blueprintCargo);
      }

      if (this.haulOrderer != null) {
         var2.putUuid("HaulOrderer", this.haulOrderer);
      }

      var2.putString("Campaign", this.campaign.name());
      var2.putBoolean("Carrying", this.carrying);
      var2.putString("Job", this.kind.name());
      if(this.ownerTasks.active() != null && this.taskOwner != null) {
         var2.putString("OwnerTask",this.ownerTasks.active().id());
         var2.putUuid("TaskOwner",this.taskOwner);
         savePos(var2,"TaskAnchor",this.taskAnchor);
      }
      var2.putBoolean("IdleSupplyFailed", this.idleSupplyFailed);
      var2.putInt("Food", this.hunger);
      var2.putInt("Effort", this.effort);
      var2.putInt("Cell", this.cell);
      savePos(var2, "Camp", this.camp);
      var2.putLong("TerritoryBindingEpoch", this.territoryBindingEpoch);
      var2.putLong("FoodBindingEpoch", this.foodBindingEpoch);
      savePos(var2, "Source", this.source);
      savePos(var2, "Destination", this.target);
      savePos(var2, "RationBox", this.food);
      var2.put("Supplies", this.supplies.toNbtList());
      var2.put("Cargo", this.cargo.toNbtList());
   }

   @Override
   public void readCustomDataFromNbt(NbtCompound nbt) {
      super.readCustomDataFromNbt(nbt);
      this.setCanPickUpLoot(false);
      this.setPersistent();
      nbt = nbt.contains("societybots:light_unit_v1", 10) ? nbt.getCompound("societybots:light_unit_v1") : nbt;
      this.personalName = LightUnitNames.get(this.getServer()).remember(this.unitId(), nbt.getString("PersonalName"));
      this.boundContract = nbt.containsUuid("WorkContract") ? nbt.getUuid("WorkContract") : null;
      this.haulOrderer = nbt.containsUuid("HaulOrderer") ? nbt.getUuid("HaulOrderer") : null;

      try {
         this.campaign = LightUnitRecord.Status.valueOf(nbt.getString("Campaign"));
      } catch (IllegalArgumentException var3) {
         this.campaign = LightUnitRecord.Status.OWNED;
      }

      this.carrying = nbt.getBoolean("Carrying") && !this.getMainHandStack().isEmpty();
      this.blueprintCargo = this.carrying && nbt.containsUuid("BlueprintCargo") ? nbt.getUuid("BlueprintCargo") : null;

      try {
         this.kind = WorkerWork.Kind.valueOf(nbt.getString("Job"));
      } catch (IllegalArgumentException var2) {
         this.kind = WorkerWork.Kind.IDLE;
      }

      this.idleSupplyFailed = nbt.getBoolean("IdleSupplyFailed");
      if (this.idleSupplyFailed && this.kind == WorkerWork.Kind.IDLE) this.state = WorkerWork.State.SUPPLY_FAILED;
      this.hunger = nbt.contains("Food", 3) ? Math.max(0, Math.min(20, nbt.getInt("Food"))) : 20;
      this.effort = Math.max(0, Math.min(7, nbt.getInt("Effort")));
      this.cell = Math.floorMod(nbt.getInt("Cell"), 9);
      this.camp = readPos(nbt, "Camp");
      this.territoryBindingEpoch = Math.max(0L, nbt.getLong("TerritoryBindingEpoch"));
      this.foodBindingEpoch = Math.max(0L, nbt.getLong("FoodBindingEpoch"));
      this.source = readPos(nbt, "Source");
      this.target = readPos(nbt, "Destination");
      this.food = readPos(nbt, "RationBox");
      this.clearOwnerTask();
      if(nbt.containsUuid("TaskOwner")) try {
         this.ownerTasks.assign(dev.societybots.core.LightTaskOrders.Task.valueOf(nbt.getString("OwnerTask").toUpperCase(java.util.Locale.ROOT)));
         this.taskOwner=nbt.getUuid("TaskOwner");
         this.taskAnchor=readPos(nbt,"TaskAnchor");
      } catch(IllegalArgumentException invalid) { this.clearOwnerTask(); }
      this.seedPreparation.clear();
      if (this.kind == WorkerWork.Kind.FARM) this.seedPreparation.begin(this.getWorld().getTime());
      this.supplies.readNbtList(nbt.getList("Supplies", 10));
      this.cargo.readNbtList(nbt.getList("Cargo", 10));
      var entry = LightUnitEconomy.unit(this.getServer(), this.unitId());
      if (entry != null) this.updateDisplayName(entry);
      this.repaint();
   }

   private static void savePos(NbtCompound var0, String var1, BlockPos var2) {
      if (var2 != null) {
         var0.putLong(var1, var2.asLong());
      }
   }

   private static BlockPos readPos(NbtCompound var0, String var1) {
      return var0.contains(var1, 4) ? BlockPos.fromLong(var0.getLong(var1)) : null;
   }
}
