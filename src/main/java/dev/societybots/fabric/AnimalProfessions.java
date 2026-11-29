package dev.societybots.fabric;

import dev.societybots.core.BotOccupation.Profession;
import dev.societybots.core.ProfessionOrderText;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.WeakHashMap;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.command.argument.EntityAnchorArgumentType.EntityAnchor;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.passive.AnimalEntity;
import net.minecraft.entity.passive.SheepEntity;
import net.minecraft.entity.projectile.FishingBobberEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.FluidTags;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

/** Player-backed rod and shears actions; the mod neither manufactures wool nor fabricates fishing loot. */
final class AnimalProfessions {
    private static final int ROUTE_RADIUS=14;
    private static final int CAST_WAIT=1000;
    private static final int MAX_BANK_CANDIDATES=48;
    private static final int[] PITCHES={32,42,23,53,63};
    private static final int[][] AZIMUTHS={{1,0},{0,1},{-1,0},{0,-1},{1,1},{1,-1},{-1,1},{-1,-1}};
    private static final Map<ServerPlayerEntity,Cast> CASTS=new WeakHashMap<>();

    private record Aim(int dx,int dz,int pitch) {
        Vec3d direction() {
            double horizontal=Math.hypot(dx,dz);
            var angle=Math.toRadians(pitch);
            return new Vec3d(dx/horizontal*Math.cos(angle),-Math.sin(angle),dz/horizontal*Math.cos(angle));
        }
    }
    private record Cast(ServerWorld world,WorkSites.Pin area, FishingBobberEntity hook,
                        ItemStack rod,BlockPos bank,long deadline) {}

    private AnimalProfessions() {}

    static Set<String> variants(Profession profession) {
        return switch(profession) {
            case FISHERMAN -> Set.of("fish");
            case SHEPHERD -> Set.of("shear");
            default -> Set.of();
        };
    }

    static Optional<ProfessionActions.Action> choose(ServerPlayerEntity bot,WorkSites.Pin area,Profession profession,String variant) {
        if(!SocietyBotsMod.isRegisteredOrdinary(bot) || area==null || area.kind()!=WorkSites.Kind.AREA
                || !area.in(bot.getServerWorld()) || bot.hasVehicle()) return Optional.empty();
        String mode=variant==null?"":variant.strip().toLowerCase(Locale.ROOT);
        return switch(profession) {
            case FISHERMAN -> mode.isEmpty() || mode.equals("fish") || mode.equals("钓鱼")?fish(bot,area):Optional.empty();
            case SHEPHERD -> !ProfessionOrderText.supportsHusbandry(mode)?Optional.empty():
                    mode.startsWith("feed:") || mode.startsWith("breed:")?husbandry(bot,area,mode):shear(bot,area);
            default -> Optional.empty();
        };
    }

    private static Optional<ProfessionActions.Action> fish(ServerPlayerEntity bot,WorkSites.Pin area) {
        if(toolSlot(bot,Items.FISHING_ROD)<0 || bot.fishHook!=null || pending(bot) || HookBite.COUNTDOWN==null)
            return Optional.empty();
        var current=bot.getBlockPos();
        var world=bot.getServerWorld();
        // Try the present position first; aiming is read-only until the approved cast.
        if(bank(bot,area,current)) {
            var aim=findAim(bot,area,bot.getEyePos());
            if(aim.isPresent()) return Optional.of(fishingAction(bot,area,current,aim.orElseThrow()));
        }
        // Only scan loaded, same-height, nearby shoreline candidates, then test the closest first.
        var banks=new ArrayList<BlockPos>();
        for(var mutable:BlockPos.iterate(current.add(-ROUTE_RADIUS,0,-ROUTE_RADIUS),
                current.add(ROUTE_RADIUS,0,ROUTE_RADIUS))) {
            if(mutable.equals(current) || !area.covers(mutable)
                    || mutable.getSquaredDistance(current)>ROUTE_RADIUS*ROUTE_RADIUS) continue;
            for(var direction:Direction.Type.HORIZONTAL) {
                var neighbor=mutable.offset(direction);
                if(water(world,neighbor) || water(world,neighbor.down())) {
                    if(bank(bot,area,mutable)) banks.add(mutable.toImmutable());
                    break;
                }
            }
        }
        banks.sort(Comparator.comparingDouble(pos->current.getSquaredDistance(pos)));
        for(int i=0;i<Math.min(MAX_BANK_CANDIDATES,banks.size());i++) {
            var p=banks.get(i);
            var aim=findAim(bot,area,Vec3d.ofBottomCenter(p).add(0,bot.getStandingEyeHeight(),0));
            if(aim.isPresent()) return Optional.of(fishingAction(bot,area,p,aim.orElseThrow()));
        }
        return Optional.empty();
    }

    private static ProfessionActions.Action fishingAction(ServerPlayerEntity bot,WorkSites.Pin area,BlockPos bank,Aim aim) {
        return new ProfessionActions.Action("到允许的岸边用自己的鱼竿抛钩，等真实咬钩后收线",bank,false,
                ()->cast(bot,area,bank,aim));
    }

    private static boolean cast(ServerPlayerEntity bot,WorkSites.Pin area,BlockPos target,Aim aim) {
        if(!SocietyBotsMod.isRegisteredOrdinary(bot) || bot.hasVehicle() || bot.isTouchingWater()
                || !area.in(bot.getServerWorld()) || !bank(bot,area,bot.getBlockPos())
                || bot.getPos().squaredDistanceTo(Vec3d.ofBottomCenter(target))>1.5*1.5
                || bot.fishHook!=null || pending(bot)) return false;
        int slot=toolSlot(bot,Items.FISHING_ROD);
        if(slot<0) return false;
        Vec3d eye=bot.getEyePos();
        if(!viableAim(bot,area,eye,aim)) {
            var alternative=findAim(bot,area,eye);
            if(alternative.isEmpty()) return false;
            aim=alternative.orElseThrow();
        }
        LiveWork.equip(bot,slot);
        bot.lookAt(EntityAnchor.EYES,eye.add(aim.direction().multiply(8)));
        var world=bot.getServerWorld();
        var rod=bot.getMainHandStack();
        if(!rod.isOf(Items.FISHING_ROD)) return false;
        var result=bot.interactionManager.interactItem(bot,world,rod,Hand.MAIN_HAND);
        var hook=bot.fishHook;
        if(hook==null || hook.getPlayerOwner()!=bot || hook.getWorld()!=world) return false;
        if(!result.isAccepted()) { hook.discard(); return false; }
        bot.swingHand(Hand.MAIN_HAND);
        CASTS.put(bot,new Cast(world,area,hook,bot.getMainHandStack(),bot.getBlockPos(),world.getTime()+CAST_WAIT));
        return true;
    }

    private static Optional<Aim> findAim(ServerPlayerEntity bot,WorkSites.Pin area,Vec3d eye) {
        for(int[] dir:AZIMUTHS) for(int pitch:PITCHES) {
            var aim=new Aim(dir[0],dir[1],pitch);
            if(viableAim(bot,area,eye,aim)) return Optional.of(aim);
        }
        return Optional.empty();
    }

    /** Match the broad vanilla 1.20.1 cast trajectory with a small landing buffer for random launch spread. */
    private static boolean viableAim(ServerPlayerEntity bot,WorkSites.Pin area,Vec3d eye,Aim aim) {
        var world=bot.getServerWorld();
        Vec3d unit=aim.direction();
        double horizontal=Math.hypot(unit.x,unit.z);
        Vec3d pos=eye.add(.3*unit.x/horizontal,0,.3*unit.z/horizontal);
        Vec3d velocity=unit.multiply(.6+.5/horizontal);
        var points=new ArrayList<Vec3d>(13);
        points.add(pos);
        for(int tick=0;tick<12;tick++) {
            velocity=velocity.add(0,-.03,0);
            Vec3d next=pos.add(velocity);
            var at=BlockPos.ofFloored(next);
            if(!area.covers(at) || !WorkWalk.loaded(world,at)) return false;
            points.add(next);
            if(water(world,at)) {
                if(!allowed(bot,area,at)) return false;
                // A one-block miss due to triangular jitter is permissible only inside the marked pond.
                for(var side:Direction.Type.HORIZONTAL) {
                    if(water(world,at.offset(side)) && allowed(bot,area,at.offset(side))) {
                        for(int segment=1;segment<points.size();segment++) {
                            if(world.raycast(new RaycastContext(points.get(segment-1),points.get(segment),
                                    RaycastContext.ShapeType.COLLIDER,RaycastContext.FluidHandling.NONE,bot))
                                    .getType()!=HitResult.Type.MISS) return false;
                        }
                        return true;
                    }
                }
                return false;
            }
            pos=next;
            velocity=velocity.multiply(.92);
        }
        return false;
    }

    static boolean pending(ServerPlayerEntity bot) { return CASTS.containsKey(bot); }

    /** Must be called once per server tick by the owning, still-authorized work order. */
    static Optional<Boolean> update(ServerPlayerEntity bot) {
        var cast=CASTS.get(bot);
        if(cast==null) return Optional.empty();
        var hook=cast.hook();
        var world=cast.world();
        if(!SocietyBotsMod.isRegisteredOrdinary(bot) || bot.getServerWorld()!=world || bot.hasVehicle()
                || !bot.getBlockPos().equals(cast.bank()) || !bank(bot,cast.area(),cast.bank())
                || bot.getMainHandStack()!=cast.rod() || !cast.rod().isOf(Items.FISHING_ROD)
                || bot.fishHook!=hook || hook.isRemoved() || hook.getHookedEntity()!=null || hook.isOnGround()
                || world.getTime()>=cast.deadline()) {
            stop(bot); return Optional.of(false);
        }
        var position=hook.getBlockPos();
        if(!WorkWalk.loaded(world,position) || !cast.area().covers(position)) {
            stop(bot); return Optional.of(false);
        }
        var water=water(world,position)?position:position.down();
        if(!water(world,water)) return Optional.empty();
        if(!allowed(bot,cast.area(),water)) { stop(bot); return Optional.of(false); }
        if(!HookBite.active(hook)) return Optional.empty();
        CASTS.remove(bot);
        // A positive vanilla hook countdown and no hooked entity means this is a fishing reel, not a mob/item pull.
        var catchBox=new Box(position).expand(1);
        var previous=new HashSet<Integer>();
        for(var stack:world.getEntitiesByClass(ItemEntity.class,catchBox,item->item.isAlive()))
            previous.add(stack.getId());
        var result=bot.interactionManager.interactItem(bot,world,cast.rod(),Hand.MAIN_HAND);
        boolean reeled=result.isAccepted() && bot.fishHook!=hook && hook.isRemoved();
        if(reeled) bot.swingHand(Hand.MAIN_HAND);
        else if(!hook.isRemoved() && hook.getPlayerOwner()==bot) hook.discard();
        // A restrictive datapack/plugin may remove all loot. Don't count an empty reel as a catch.
        boolean catchAppeared=reeled && !world.getEntitiesByClass(ItemEntity.class,catchBox,
                item->item.isAlive() && !item.getStack().isEmpty() && !previous.contains(item.getId())).isEmpty();
        return Optional.of(catchAppeared);
    }

    /** Cancellation discards only the hook owned by this primitive and never invokes vanilla reel. */
    static void stop(ServerPlayerEntity bot) {
        var cast=CASTS.remove(bot);
        if(cast!=null && !cast.hook().isRemoved() && cast.hook().getPlayerOwner()==bot)
            cast.hook().discard();
    }

    private static Optional<ProfessionActions.Action> husbandry(ServerPlayerEntity bot,WorkSites.Pin area,String mode) {
        boolean pair=mode.startsWith("breed:");
        var species=switch(mode.substring(mode.indexOf(':')+1)) {
            case "牛" -> EntityType.COW;
            case "猪" -> EntityType.PIG;
            case "鸡" -> EntityType.CHICKEN;
            case "兔","兔子" -> EntityType.RABBIT;
            case "山羊" -> EntityType.GOAT;
            default -> EntityType.SHEEP;
        };
        var origin=bot.getBlockPos();
        var animals=bot.getServerWorld().getEntitiesByClass(AnimalEntity.class,
                new Box(origin).expand(ROUTE_RADIUS,4,ROUTE_RADIUS),
                a->a.getType()==species && husbandryTarget(bot,area,a,pair) && foodSlot(bot,a,1)>=0);
        animals.sort(Comparator.comparingDouble(bot::squaredDistanceTo));
        for(var first:animals.stream().limit(24).toList()) {
            if(!pair) {
                var stand=shearingRange(bot,first) && allowed(bot,area,origin)?origin:shearingStand(bot,area,first);
                if(stand!=null) return Optional.of(new ProfessionActions.Action("用背包里的原版饲料喂养幼崽",stand,false,
                        ()->feedAnimal(bot,area,first,false)));
                continue;
            }
            if(foodSlot(bot,first,2)<0) continue;
            for(var second:animals.stream().limit(24).toList()) {
                if(first==second || first.squaredDistanceTo(second)>9) continue;
                var stand=pairStand(bot,area,first,second);
                if(stand!=null) return Optional.of(new ProfessionActions.Action("给一对成年动物喂食，等待原版自然繁殖",stand,false,
                        ()->feedPair(bot,area,first,second)));
            }
        }
        return Optional.empty();
    }

    private static BlockPos pairStand(ServerPlayerEntity bot,WorkSites.Pin area,AnimalEntity a,AnimalEntity b) {
        var origin=bot.getBlockPos();
        if(allowed(bot,area,origin) && shearingRange(bot,a) && shearingRange(bot,b)) return origin;
        var p=a.getBlockPos();
        if(p.getY()!=origin.getY()) return null;
        BlockPos best=null;
        double distance=ROUTE_RADIUS*ROUTE_RADIUS;
        for(var spot:BlockPos.iterate(p.add(-2,0,-2),p.add(2,0,2))) {
            double score=origin.getSquaredDistance(spot);
            if(score>=distance || !bank(bot,area,spot) || spot.equals(p) || spot.equals(b.getBlockPos())) continue;
            var eye=Vec3d.ofBottomCenter(spot).add(0,bot.getStandingEyeHeight(),0);
            if(!visibleFrom(bot,eye,a) || !visibleFrom(bot,eye,b)) continue;
            best=spot.toImmutable(); distance=score;
        }
        return best;
    }

    private static boolean visibleFrom(ServerPlayerEntity bot,Vec3d eye,AnimalEntity target) {
        return eye.squaredDistanceTo(target.getEyePos())<=9 && bot.getServerWorld().raycast(
                new RaycastContext(eye,target.getEyePos(),RaycastContext.ShapeType.COLLIDER,
                        RaycastContext.FluidHandling.NONE,bot)).getType()==HitResult.Type.MISS;
    }

    private static boolean feedPair(ServerPlayerEntity bot,WorkSites.Pin area,AnimalEntity first,AnimalEntity second) {
        if(!feedingAllowed(bot,area,first,true) || !feedingAllowed(bot,area,second,true)
                || first.squaredDistanceTo(second)>9 || foodSlot(bot,first,2)<0) return false;
        return feedAnimal(bot,area,first,true) && feedAnimal(bot,area,second,true);
    }

    private static boolean husbandryTarget(ServerPlayerEntity bot,WorkSites.Pin area,AnimalEntity a,boolean pair) {
        return a.getWorld()==bot.getWorld() && a.isAlive() && allowed(bot,area,a.getBlockPos())
                && (pair? a.getBreedingAge()==0 && !a.isInLove():a.getBreedingAge()<=-200);
    }

    private static boolean feedingAllowed(ServerPlayerEntity bot,WorkSites.Pin area,AnimalEntity a,boolean pair) {
        return SocietyBotsMod.isRegisteredOrdinary(bot) && !bot.hasVehicle() && !bot.getAbilities().creativeMode
                && area.in(bot.getServerWorld()) && allowed(bot,area,bot.getBlockPos())
                && husbandryTarget(bot,area,a,pair) && shearingRange(bot,a);
    }

    private static boolean feedAnimal(ServerPlayerEntity bot,WorkSites.Pin area,AnimalEntity a,boolean pair) {
        if(!feedingAllowed(bot,area,a,pair)) return false;
        int slot=foodSlot(bot,a,1);
        if(slot<0) return false;
        LiveWork.equip(bot,slot);
        var held=bot.getMainHandStack();
        if(held.isEmpty() || !a.isBreedingItem(held)) return false;
        int count=held.getCount(), age=a.getBreedingAge();
        bot.lookAt(EntityAnchor.EYES,a.getEyePos());
        var result=bot.interact(a,Hand.MAIN_HAND);
        if(!result.isAccepted() || held.getCount()!=count-1 || !(pair?a.isInLove():a.getBreedingAge()>age)) return false;
        bot.swingHand(Hand.MAIN_HAND);
        return true;
    }

    private static int foodSlot(ServerPlayerEntity bot,AnimalEntity target,int quantity) {
        var inv=bot.getInventory();
        for(int i=0;i<36;i++) {
            var stack=inv.getStack(i);
            if(stack.getCount()>=quantity && target.isBreedingItem(stack)) return i;
        }
        return -1;
    }

    private static Optional<ProfessionActions.Action> shear(ServerPlayerEntity bot,WorkSites.Pin area) {
        if(toolSlot(bot,Items.SHEARS)<0) return Optional.empty();
        var world=bot.getServerWorld();
        var origin=bot.getBlockPos();
        List<SheepEntity> flock=new ArrayList<>(world.getEntitiesByClass(SheepEntity.class,
                new Box(origin).expand(ROUTE_RADIUS,4,ROUTE_RADIUS),sheep->shearable(bot,area,sheep)));
        flock.sort(Comparator.comparingDouble(sheep->bot.squaredDistanceTo(sheep)));
        for(var sheep:flock) {
            var target=shearingRange(bot,sheep) && allowed(bot,area,origin)?origin:shearingStand(bot,area,sheep);
            if(target==null) continue;
            return Optional.of(new ProfessionActions.Action("靠近可剪毛的成年绵羊，用自己的剪刀剪毛",target,false,
                    ()->shearNow(bot,area,sheep)));
        }
        return Optional.empty();
    }

    private static BlockPos shearingStand(ServerPlayerEntity bot,WorkSites.Pin area,AnimalEntity sheep) {
        var position=sheep.getBlockPos();
        if(position.getY()!=bot.getBlockY()) return null;
        BlockPos best=null;
        double distance=Double.POSITIVE_INFINITY;
        for(var p:BlockPos.iterate(position.add(-2,0,-2),position.add(2,0,2))) {
            if(p.equals(position) || !bank(bot,area,p)) continue;
            var spot=Vec3d.ofBottomCenter(p);
            var eye=spot.add(0,bot.getStandingEyeHeight(),0);
            var head=sheep.getEyePos();
            if(eye.squaredDistanceTo(head)>9 || bot.getPos().squaredDistanceTo(spot)>ROUTE_RADIUS*ROUTE_RADIUS
                    || bot.getServerWorld().raycast(new RaycastContext(eye,head,RaycastContext.ShapeType.COLLIDER,
                    RaycastContext.FluidHandling.NONE,bot)).getType()!=HitResult.Type.MISS) continue;
            var score=bot.getPos().squaredDistanceTo(spot);
            if(score<distance) { distance=score; best=p.toImmutable(); }
        }
        return best;
    }

    private static boolean shearNow(ServerPlayerEntity bot,WorkSites.Pin area,SheepEntity sheep) {
        if(!SocietyBotsMod.isRegisteredOrdinary(bot) || bot.hasVehicle() || !area.in(bot.getServerWorld())
                || !allowed(bot,area,bot.getBlockPos()) || !shearable(bot,area,sheep) || !shearingRange(bot,sheep))
            return false;
        int slot=toolSlot(bot,Items.SHEARS);
        if(slot<0) return false;
        LiveWork.equip(bot,slot);
        if(!bot.getMainHandStack().isOf(Items.SHEARS)) return false;
        bot.lookAt(EntityAnchor.EYES,sheep.getEyePos());
        var result=bot.interact(sheep,Hand.MAIN_HAND);
        if(!result.isAccepted() || !sheep.isSheared()) return false;
        bot.swingHand(Hand.MAIN_HAND);
        return true;
    }

    private static boolean shearable(ServerPlayerEntity bot,WorkSites.Pin area,SheepEntity target) {
        return target.getWorld()==bot.getWorld() && target.isAlive() && !target.isBaby() && !target.isSheared()
                && allowed(bot,area,target.getBlockPos());
    }

    private static boolean shearingRange(ServerPlayerEntity bot,AnimalEntity target) {
        return bot.getEyePos().squaredDistanceTo(target.getEyePos())<=9 && bot.canSee(target);
    }

    private static int toolSlot(ServerPlayerEntity bot,Item tool) {
        var inv=bot.getInventory();
        if(bot.getMainHandStack().isOf(tool)) return inv.selectedSlot;
        for(int i=0;i<36;i++) if(inv.getStack(i).isOf(tool)) return i;
        return -1;
    }

    private static boolean bank(ServerPlayerEntity bot,WorkSites.Pin area,BlockPos p) {
        var world=bot.getServerWorld();
        var base=p.down();
        return allowed(bot,area,p) && WorkWalk.loaded(world,base) && WorkWalk.loaded(world,p.up())
                && world.getBlockState(p).isAir() && world.getBlockState(p.up()).isAir()
                && world.getBlockState(base).isFullCube(world,base) && world.getFluidState(base).isEmpty()
                && !world.getBlockState(base).isOf(net.minecraft.block.Blocks.MAGMA_BLOCK);
    }

    private static boolean allowed(ServerPlayerEntity bot,WorkSites.Pin area,BlockPos position) {
        var world=bot.getServerWorld();
        return area.covers(position) && WorkWalk.loaded(world,position) && world.canPlayerModifyAt(bot,position)
                && LandAuthority.mayWork(bot,position);
    }

    private static boolean water(ServerWorld world,BlockPos p) {
        return WorkWalk.loaded(world,p) && world.getFluidState(p).isIn(FluidTags.WATER);
    }

    private static final class HookBite {
        static final Field COUNTDOWN=find();
        private static Field find() {
            try {
                var mapping=FabricLoader.getInstance().getMappingResolver();
                var name=mapping.mapFieldName("intermediary","net.minecraft.class_1536","field_7173","I");
                var field=FishingBobberEntity.class.getDeclaredField(name);
                return field.getType()==int.class && field.trySetAccessible()?field:null;
            } catch(ReflectiveOperationException | RuntimeException | LinkageError unavailable) { return null; }
        }
        static boolean active(FishingBobberEntity bobber) {
            if(COUNTDOWN==null) return false;
            try { return COUNTDOWN.getInt(bobber)>0; }
            catch(IllegalAccessException unavailable) { return false; }
        }
    }
}
