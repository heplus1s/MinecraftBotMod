package dev.societybots.fabric;

import dev.societybots.core.BotOccupation.Profession;
import java.util.ArrayList;
import java.io.IOException;
import net.fabricmc.fabric.api.transfer.v1.item.InventoryStorage;
import net.fabricmc.fabric.api.transfer.v1.item.PlayerInventoryStorage;
import net.fabricmc.fabric.api.transfer.v1.storage.StorageUtil;
import net.fabricmc.fabric.api.transfer.v1.transaction.Transaction;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.block.Blocks;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.inventory.CraftingInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.recipe.CraftingRecipe;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameRules;

/** Bounded, opt-in craft orders. The live recipe and the Bot's own physical inventory are authoritative. */
final class CraftProfessions {
    private static final int MAIN_SLOTS=36;
    private static final int STATION_REACH=16;
    private static final Item[] PLANKS={Items.OAK_PLANKS,Items.SPRUCE_PLANKS,Items.BIRCH_PLANKS,
            Items.JUNGLE_PLANKS,Items.ACACIA_PLANKS,Items.DARK_OAK_PLANKS,Items.MANGROVE_PLANKS,
            Items.CHERRY_PLANKS,Items.BAMBOO_PLANKS,Items.CRIMSON_PLANKS,Items.WARPED_PLANKS};
    private static final Item[] STONES={Items.COBBLESTONE,Items.BLACKSTONE,Items.COBBLED_DEEPSLATE};
    private record Spec(String variant, String recipe, String label, Item output, int count, Item[][] grid) {}
    private static final Map<Profession,List<Spec>> CATALOG=Map.ofEntries(
            Map.entry(Profession.ARMORER,List.of(
                    recipe("iron_helmet","铁头盔",Items.IRON_HELMET,1,"XXX/X X",'X',Items.IRON_INGOT),
                    recipe("iron_chestplate","铁胸甲",Items.IRON_CHESTPLATE,1,"X X/XXX/XXX",'X',Items.IRON_INGOT))),
            Map.entry(Profession.BUTCHER,List.of(
                    recipe("rabbit_stew","rabbit_stew_from_brown_mushroom","兔肉煲",Items.RABBIT_STEW,1,"PRA/BC",
                            'P',Items.BAKED_POTATO,'R',Items.COOKED_RABBIT,'A',Items.CARROT,'B',Items.BOWL,'C',Items.BROWN_MUSHROOM),
                    recipe("rabbit_stew","rabbit_stew_from_red_mushroom","兔肉煲",Items.RABBIT_STEW,1,"PRA/BC",
                            'P',Items.BAKED_POTATO,'R',Items.COOKED_RABBIT,'A',Items.CARROT,'B',Items.BOWL,'C',Items.RED_MUSHROOM))),
            Map.entry(Profession.CARTOGRAPHER,List.of(
                    recipe("map","空地图",Items.MAP,1,"PPP/PCP/PPP",'P',Items.PAPER,'C',Items.COMPASS),
                    recipe("compass","指南针",Items.COMPASS,1," I /IRI/ I ",'I',Items.IRON_INGOT,'R',Items.REDSTONE))),
            Map.entry(Profession.CLERIC,List.of(
                    recipe("fermented_spider_eye","发酵蛛眼",Items.FERMENTED_SPIDER_EYE,1,"EMS",
                            'E',Items.SPIDER_EYE,'M',Items.BROWN_MUSHROOM,'S',Items.SUGAR),
                    recipe("brewing_stand","酿造台",Items.BREWING_STAND,1," B /SSS",'B',Items.BLAZE_ROD,'S',STONES))),
            Map.entry(Profession.FLETCHER,List.of(
                    recipe("arrow","箭",Items.ARROW,4,"F/S/A",'F',Items.FLINT,'S',Items.STICK,'A',Items.FEATHER),
                    recipe("bow","弓",Items.BOW,1," ST/S T/ ST",'S',Items.STICK,'T',Items.STRING))),
            Map.entry(Profession.LEATHERWORKER,List.of(
                    recipe("leather_boots","皮革靴子",Items.LEATHER_BOOTS,1,"L L/L L",'L',Items.LEATHER),
                    recipe("leather_helmet","皮革帽子",Items.LEATHER_HELMET,1,"LLL/L L",'L',Items.LEATHER))),
            Map.entry(Profession.LIBRARIAN,List.of(
                    recipe("book","书",Items.BOOK,1,"PPP/L",'P',Items.PAPER,'L',Items.LEATHER),
                    recipe("bookshelf","书架",Items.BOOKSHELF,1,"PPP/BBB/PPP",'P',PLANKS,'B',Items.BOOK))),
            Map.entry(Profession.MASON,List.of(
                    recipe("stone_bricks","石砖",Items.STONE_BRICKS,4,"SS/SS",'S',Items.STONE),
                    recipe("polished_andesite","磨制安山岩",Items.POLISHED_ANDESITE,4,"SS/SS",'S',Items.ANDESITE))),
            Map.entry(Profession.TOOLSMITH,List.of(
                    recipe("iron_pickaxe","铁镐",Items.IRON_PICKAXE,1,"III/ S / S ",'I',Items.IRON_INGOT,'S',Items.STICK),
                    recipe("iron_shovel","铁锹",Items.IRON_SHOVEL,1,"I/S/S",'I',Items.IRON_INGOT,'S',Items.STICK))),
            Map.entry(Profession.WEAPONSMITH,List.of(
                    recipe("iron_sword","铁剑",Items.IRON_SWORD,1,"I/I/S",'I',Items.IRON_INGOT,'S',Items.STICK),
                    recipe("shield","盾牌",Items.SHIELD,1,"PIP/PPP/ P ",'P',PLANKS,'I',Items.IRON_INGOT))));

    /** Stage 0 uses the same live-recipe planner and inventory commit as profession orders. */
    static boolean stage0Craft(ServerPlayerEntity bot, Item output) {
        Spec spec = output == Items.STONE_PICKAXE
                ? recipe("stone_pickaxe","石镐",Items.STONE_PICKAXE,1,"CCC/ S / S ",'C',STONES,'S',Items.STICK)
                : output == Items.FURNACE
                ? recipe("furnace","熔炉",Items.FURNACE,1,"CCC/C C/CCC",'C',STONES)
                : CATALOG.values().stream().flatMap(List::stream).filter(v -> v.output() == output).findFirst().orElse(null);
        if (spec == null) return false;
        var area = new WorkSites.Pin(WorkSites.Kind.AREA, bot.getServerWorld().getRegistryKey().getValue().toString(), bot.getBlockPos(), 4);
        var table = findTable(bot, area);
        return table != null && apply(bot, bot.getServerWorld(), area, table, spec);
    }

    /** Place only an inventory-owned vanilla station on a permitted, empty adjacent cell. */
    static BlockPos stage0Place(ServerPlayerEntity bot, Item item) {
        if (item != Items.CRAFTING_TABLE && item != Items.FURNACE) return null;
        var area = new WorkSites.Pin(WorkSites.Kind.AREA, bot.getServerWorld().getRegistryKey().getValue().toString(), bot.getBlockPos(), 4);
        for (var direction : net.minecraft.util.math.Direction.Type.HORIZONTAL) {
            var target = bot.getBlockPos().offset(direction);
            if (!placeable(bot, area, target) || !IndependentAutonomy.mayHarvest(bot, target)) continue;
            for (int slot = 0; slot < MAIN_SLOTS; slot++) {
                var stack = bot.getInventory().getStack(slot);
                if (!stack.isOf(item) || stack.hasNbt()) continue;
                var block = item == Items.FURNACE ? Blocks.FURNACE : Blocks.CRAFTING_TABLE;
                if (!bot.getServerWorld().setBlockState(target, block.getDefaultState())) return null;
                stack.decrement(1);
                VillageSettlements.rememberConstruction(bot.getServerWorld(),bot.getUuid(),target,bot.getServerWorld().getBlockState(target));
                bot.getInventory().markDirty();
                return target.toImmutable();
            }
        }
        return null;
    }

    private CraftProfessions() {}

    static List<String> variants(Profession profession) {
        if(profession==null) return List.of();
        var variants=new LinkedHashSet<String>();
        for(var spec:CATALOG.getOrDefault(profession,List.of())) variants.add(spec.variant());
        return List.copyOf(variants);
    }

    static boolean supports(Profession profession,String variant) {
        if(profession==Profession.TOOLSMITH && dev.societybots.core.ProfessionOrderText.SMELT_IRON.equals(variant)) return true;
        return profession!=null && CATALOG.containsKey(profession) && variant!=null && (variant.isEmpty()
                || CATALOG.get(profession).stream().anyMatch(spec->matches(spec,variant)));
    }

    static Optional<ProfessionActions.Action> choose(ServerPlayerEntity bot,WorkSites.Pin area,
                                                      Profession profession,String variant,SmeltingProfession.State smelting) {
        if(profession==Profession.TOOLSMITH && dev.societybots.core.ProfessionOrderText.SMELT_IRON.equals(variant))
            return SmeltingProfession.choose(bot,area,smelting);
        return choose(bot,area,profession,variant);
    }

    static Optional<ProfessionActions.Action> choose(ServerPlayerEntity bot,WorkSites.Pin area,
                                                      Profession profession,String variant) {
        if(!supports(profession,variant) || !SocietyBotsMod.isRegisteredOrdinary(bot)
                || area==null || area.kind()!=WorkSites.Kind.AREA || !area.in(bot.getServerWorld())) return Optional.empty();
        var world=bot.getServerWorld();
        Spec selected=null;
        for(var spec:CATALOG.get(profession)) if((variant.isEmpty() || matches(spec,variant))
                && prepared(bot,spec)!=null) { selected=spec; break; }
        if(selected==null) return Optional.empty();
        var table=findTable(bot,area);
        if(table==null) return Optional.empty();
        final var target=table;
        final var spec=selected;
        return Optional.of(new ProfessionActions.Action("在工作台合成 "+spec.count()+" 件"+spec.label(),
                target,true,()->apply(bot,world,area,target,spec)));
    }

    private static BlockPos findTable(ServerPlayerEntity bot,WorkSites.Pin area) {
        var world=bot.getServerWorld();
        BlockPos table=null;
        int rx=Math.min(STATION_REACH,area.radius());
        int ry=Math.min(4,area.radius());
        var point=area.position();
        var at=bot.getBlockPos();
        var lower=new BlockPos(Math.max(point.getX()-rx,at.getX()-STATION_REACH),
                Math.max(point.getY()-ry,at.getY()-STATION_REACH),Math.max(point.getZ()-rx,at.getZ()-STATION_REACH));
        var upper=new BlockPos(Math.min(point.getX()+rx,at.getX()+STATION_REACH),
                Math.min(point.getY()+ry,at.getY()+STATION_REACH),Math.min(point.getZ()+rx,at.getZ()+STATION_REACH));
        if(lower.getX()>upper.getX() || lower.getY()>upper.getY() || lower.getZ()>upper.getZ()) return null;
        double nearest=STATION_REACH*STATION_REACH;
        boolean visible=false;
        for(var pos:BlockPos.iterate(lower,upper)) {
            double distance=bot.squaredDistanceTo(Vec3d.ofCenter(pos));
            if(distance>STATION_REACH*STATION_REACH || visible && distance>nearest
                    || !accessibleTable(bot,world,area,pos)) continue;
            boolean reachable=WorkWalk.reachable(bot,pos);
            if((reachable || !visible) && (reachable && !visible || distance<=nearest)) {
                table=pos.toImmutable();
                nearest=distance;
                visible=reachable;
            }
        }
        return table;
    }
    private static final Spec STICK=recipe("stick","木棍",Items.STICK,4,"P/P",'P',PLANKS);
    static Optional<ProfessionActions.Action> prepareBasic(ServerPlayerEntity bot,WorkSites.Pin area,Profession job,String variant) {
        var spec=requested(job,variant);
        if(spec==null) return Optional.empty();
        var missing=need(bot,spec);
        if(missing==null || !List.of(missing.choices()).contains(Items.STICK) || prepared(bot,STICK)==null) return Optional.empty();
        var at=bot.getBlockPos();
        if(!permittedFoot(bot,area,at)) return Optional.empty();
        return Optional.of(new ProfessionActions.Action("用自己的木板合成木棍",at,false,()->{
            if(!permittedFoot(bot,area,at) || !bot.getBlockPos().equals(at)) return false;
            return commit(bot,prepared(bot,STICK));
        },true));
    }
    private static final Spec BENCH=recipe("crafting_table","工作台",Items.CRAFTING_TABLE,1,"PP/PP",'P',PLANKS);
    static Optional<ProfessionActions.Action> prepareStation(ServerPlayerEntity bot,WorkSites.Pin area,Profession job,String variant) {
        var spec=requested(job,variant);
        if(spec==null || prepared(bot,spec)==null || findTable(bot,area)!=null) return Optional.empty();
        var at=bot.getBlockPos();
        if(!permittedFoot(bot,area,at)) return Optional.empty();
        var plan=stationPlan(bot,spec);
        if(plan==null) return Optional.empty();
        for(var direction:net.minecraft.util.math.Direction.Type.HORIZONTAL) {
            var target=at.offset(direction);
            if(!placeable(bot,area,target)) continue;
            return Optional.of(new ProfessionActions.Action("在身旁放下自己的工作台",at,false,()->{
                var live=stationPlan(bot,spec);
                if(live==null || !permittedFoot(bot,area,at) || !bot.getBlockPos().equals(at) || !placeable(bot,area,target)
                        || findTable(bot,area)!=null) return false;
                if(!bot.getServerWorld().setBlockState(target,Blocks.CRAFTING_TABLE.getDefaultState())) return false;
                return commit(bot,live);
            },true));
        }
        return Optional.empty();
    }
    private static boolean permittedFoot(ServerPlayerEntity bot,WorkSites.Pin area,BlockPos at) {
        var w=bot.getServerWorld();
        return SocietyBotsMod.isRegisteredOrdinary(bot) && area.in(w) && area.covers(at) && WorkWalk.loaded(w,at)
                && w.canPlayerModifyAt(bot,at) && LandAuthority.mayWork(bot,at);
    }
    private static boolean placeable(ServerPlayerEntity bot,WorkSites.Pin area,BlockPos at) {
        var w=bot.getServerWorld();
        return permittedFoot(bot,area,at) && w.getBlockState(at).isAir() && w.getBlockState(at.up()).isAir()
                && w.getBlockState(at.down()).isSideSolidFullSquare(w,at.down(),net.minecraft.util.math.Direction.UP)
                && w.getOtherEntities(null,new net.minecraft.util.math.Box(at)).isEmpty();
    }
    private static ArrayList<ItemStack> stationPlan(ServerPlayerEntity bot,Spec target) {
        var slots=copyMain(bot);
        if(withdraw(slots,new Item[]{Items.CRAFTING_TABLE}).isEmpty()) {
            slots=prepared(bot,BENCH,slots);
            if(slots==null || withdraw(slots,new Item[]{Items.CRAFTING_TABLE}).isEmpty()) return null;
        }
        return prepared(bot,target,copyStacks(slots))==null?null:slots;
    }
    private static ArrayList<ItemStack> copyMain(ServerPlayerEntity bot) {
        var copy=new ArrayList<ItemStack>(MAIN_SLOTS);
        for(int i=0;i<MAIN_SLOTS;i++) copy.add(bot.getInventory().getStack(i).copy());
        return copy;
    }
    private static ArrayList<ItemStack> copyStacks(List<ItemStack> original) {
        var copy=new ArrayList<ItemStack>(MAIN_SLOTS);
        for(var stack:original) copy.add(stack.copy());
        return copy;
    }
    private record Need(Item[] choices,int count) {}

    private static Spec requested(Profession job,String variant) {
        return CATALOG.getOrDefault(job,List.of()).stream()
                .filter(spec->matches(spec,variant)).findFirst().orElse(null);
    }
    private static Need need(ServerPlayerEntity bot,Spec spec) {
        var copy=new ArrayList<ItemStack>(MAIN_SLOTS);
        for(int slot=0;slot<MAIN_SLOTS;slot++) copy.add(bot.getInventory().getStack(slot).copy());
        Item[] first=null;
        int missing=0;
        for(var group:spec.grid()) {
            if(group==null || !withdraw(copy,group).isEmpty()) continue;
            if(first==null) first=group;
            if(java.util.Arrays.equals(group,first)) missing++;
        }
        return first==null?null:new Need(first,missing);
    }
    static String blocker(ServerPlayerEntity bot,WorkSites.Pin area,Profession job,String variant) {
        if(dev.societybots.core.ProfessionOrderText.SMELT_IRON.equals(variant)) return "请检查工区内空熔炉、背包粗铁、燃料和铁锭空位";
        var spec=requested(job,variant);
        if(spec==null) return "需要指定支持的具体配方";
        var missing=need(bot,spec);
        if(missing==null) {
            if(prepared(bot,spec)==null) return "配方现在做不了，可能没解锁，或者背包没空位";
            if(findTable(bot,area)==null) return stationPlan(bot,spec)==null
                    ?"附近没找到可用工作台。给我一个工作台，或再给四块木板，我就能接着做"
                    :"我有工作台材料，但没找到能放工作台的空地";
            return "我暂时够不到工作台";
        }
        return "缺 "+missing.count()+" 件 "+missing.choices()[0].getName().getString()
                +"；指定工区的材料箱无可用补给";
    }
    private static WorkSites.Pin supply(ServerPlayerEntity owner,String site) {
        try { return WorkSites.get(owner,WorkSites.Kind.DEPOT,site+"材料箱"); }
        catch(IOException|IllegalArgumentException e) { return null; }
    }
    static boolean isSupplyPoint(ServerPlayerEntity owner,String site,BlockPos pos) {
        var pin=supply(owner,site);
        return pin!=null && pin.in(owner.getServerWorld()) && pin.position().equals(pos);
    }
    static Optional<ProfessionActions.Action> prepareFromSupply(ServerPlayerEntity owner,ServerPlayerEntity bot,
            WorkSites.Pin area,String site,Profession job,String variant) {
        var spec=requested(job,variant);
        if(spec==null || !area.in(bot.getServerWorld())) return Optional.empty();
        var pin=supply(owner,site);
        var missing=need(bot,spec);
        if(pin==null || missing==null) return Optional.empty();
        var box=LogisticsProfessions.container(owner,bot,pin,false);
        if(box==null) return Optional.empty();
        var choices=List.of(missing.choices());
        boolean stock=false;
        for(int slot=0;slot<box.size();slot++) {
            var item=box.getStack(slot);
            if(!item.isEmpty() && !item.hasNbt() && choices.contains(item.getItem())) { stock=true; break; }
        }
        if(!stock) return Optional.empty();
        return Optional.of(new ProfessionActions.Action("从已登记材料箱补充 "+missing.choices()[0].getName().getString(),
                pin.position(),true,()->{
            if(!pin.equals(supply(owner,site))) return false;
            var liveBox=LogisticsProfessions.container(owner,bot,pin,true);
            var liveNeed=need(bot,spec);
            if(liveBox==null || liveNeed==null) return false;
            var allowed=List.of(liveNeed.choices());
            try(var tx=Transaction.openOuter()) {
                long moved=StorageUtil.move(InventoryStorage.of(liveBox,null),PlayerInventoryStorage.of(bot),
                        v->!v.hasNbt() && allowed.contains(v.getItem()),liveNeed.count(),tx);
                if(moved==0) return false;
                tx.commit();
                return true;
            }
        },true));
    }

    private static boolean matches(Spec spec,String variant) {
        return spec.variant().equals(variant) || ("minecraft:"+spec.variant()).equals(variant)
                || spec.label().equals(variant);
    }

    private static boolean accessibleTable(ServerPlayerEntity bot,ServerWorld world,WorkSites.Pin area,BlockPos table) {
        return bot.getServerWorld()==world && area.in(world) && area.covers(table)
                && WorkWalk.loaded(world,table) && world.getBlockState(table).isOf(Blocks.CRAFTING_TABLE)
                && world.canPlayerModifyAt(bot,table) && LandAuthority.mayWork(bot,table);
    }

    private static boolean apply(ServerPlayerEntity bot,ServerWorld world,WorkSites.Pin area,BlockPos table,Spec spec) {
        if(!SocietyBotsMod.isRegisteredOrdinary(bot) || !accessibleTable(bot,world,area,table)
                || !WorkWalk.reachable(bot,table)) return false;
        return commit(bot,prepared(bot,spec));
    }
    private static boolean commit(ServerPlayerEntity bot,ArrayList<ItemStack> plan) {
        if(plan==null) return false;
        // The server thread owns these stacks. No ingredient, recipe or output mutation exists before a full plan succeeds.
        var inventory=bot.getInventory();
        for(int i=0;i<MAIN_SLOTS;i++) if(!ItemStack.areEqual(inventory.getStack(i),plan.get(i)))
            inventory.setStack(i,plan.get(i));
        inventory.markDirty();
        return true;
    }

    /** Simulate complete consumption and insertion on copies; failure leaves every real inventory slot alone. */
    private static ArrayList<ItemStack> prepared(ServerPlayerEntity bot,Spec spec) {
        return prepared(bot,spec,copyMain(bot));
    }
    private static ArrayList<ItemStack> prepared(ServerPlayerEntity bot,Spec spec,ArrayList<ItemStack> slots) {
        var world=bot.getServerWorld();
        var live=world.getRecipeManager().get(new Identifier("minecraft",spec.recipe())).orElse(null);
        if(!(live instanceof CraftingRecipe recipe)) return null;
        if(world.getGameRules().getBoolean(GameRules.DO_LIMITED_CRAFTING)
                && !recipe.isIgnoredInRecipeBook() && !bot.getRecipeBook().contains(recipe)) return null;
        var handler=new ScreenHandler(null,-1) {
            @Override public boolean canUse(PlayerEntity player) { return false; }
            @Override public ItemStack quickMove(PlayerEntity player,int slot) { return ItemStack.EMPTY; }
        };
        var crafting=new CraftingInventory(handler,3,3);
        for(int i=0;i<spec.grid().length;i++) {
            var ingredient=spec.grid()[i];
            if(ingredient==null) continue;
            var taken=withdraw(slots,ingredient);
            if(taken.isEmpty()) return null;
            crafting.setStack(i,taken);
        }
        if(!recipe.matches(crafting,world)) return null;
        var result=recipe.craft(crafting,world.getRegistryManager());
        // Vanilla 1.20.1 writes Damage:0 NBT even on unused armor, bows, shields and tools.
        // Accept exactly the canonical output metadata, never a recipe's custom enchantment, name or stored data.
        if(!ItemStack.areEqual(result,new ItemStack(spec.output(),spec.count()))) return null;
        if(!insert(slots,result)) return null;
        for(var remains:recipe.getRemainder(crafting))
            if(!remains.isEmpty() && !insert(slots,remains)) return null;
        return slots;
    }

    private static ItemStack withdraw(List<ItemStack> slots,Item[] items) {
        for(int i=0;i<slots.size();i++) {
            var stack=slots.get(i);
            // Named, signed or component-bearing inputs are not silently consumed by a preset.
            if(stack.isEmpty() || stack.hasNbt()) continue;
            for(var item:items) if(stack.isOf(item)) return stack.split(1);
        }
        return ItemStack.EMPTY;
    }

    private static boolean insert(List<ItemStack> slots,ItemStack original) {
        var stack=original.copy();
        for(var existing:slots) if(!existing.isEmpty() && ItemStack.canCombine(existing,stack)) {
            int moved=Math.min(stack.getCount(),Math.max(0,existing.getMaxCount()-existing.getCount()));
            existing.increment(moved);
            stack.decrement(moved);
            if(stack.isEmpty()) return true;
        }
        for(int i=0;i<slots.size();i++) if(slots.get(i).isEmpty()) {
            int moved=Math.min(stack.getCount(),stack.getMaxCount());
            slots.set(i,stack.split(moved));
            if(stack.isEmpty()) return true;
        }
        return false;
    }

    private static Spec recipe(String name,String label,Item output,int count,String pattern,Object... symbols) {
        return recipe(name,name,label,output,count,pattern,symbols);
    }

    private static Spec recipe(String name,String id,String label,Item output,int count,String pattern,Object... symbols) {
        var grid=new Item[9][];
        var rows=pattern.split("/");
        for(int y=0;y<rows.length;y++) for(int x=0;x<rows[y].length();x++) {
            char symbol=rows[y].charAt(x);
            if(symbol==' ') continue;
            for(int i=0;i<symbols.length;i+=2) if(((Character)symbols[i]).charValue()==symbol) {
                var item=symbols[i+1];
                grid[3*y+x]=item instanceof Item one?new Item[]{one}:(Item[])item;
                break;
            }
            if(grid[3*y+x]==null) throw new IllegalArgumentException("Unknown crafting symbol: "+symbol);
        }
        return new Spec(name,id,label,output,count,grid);
    }
}
