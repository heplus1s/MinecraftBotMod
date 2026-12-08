package dev.societybots.fabric;

import dev.societybots.core.BotLeases;
import dev.societybots.core.ResidentAuthority;
import static dev.societybots.fabric.WorkWalk.loaded;
import static dev.societybots.fabric.WorkWalk.reachable;
import java.util.*;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.block.*;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.inventory.CraftingInventory;
import net.minecraft.item.*;
import net.minecraft.recipe.CraftingRecipe;
import net.minecraft.screen.ScreenHandler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

/** Explicit, one-block single-player work trial. No autonomous world scanning or permission elevation. */
final class LiveWork {
    private LiveWork() {}
    private static final Map<MinecraftServer, State> STATES = new WeakHashMap<>();
    private static final class State {
        final BotLeases leases=new BotLeases();
        final Map<UUID, Dig> digging=new HashMap<>();
        final Map<UUID, Approach> walking=new HashMap<>();
        final Map<UUID, WorkFact> facts=new HashMap<>();
        final Map<UUID, Integer> pending=new HashMap<>();
        long revision;
    }
    private record WorkFact(UUID owner, ResidentAuthority.Stamp stamp, String result) {}
    static String report(ServerPlayerEntity human,ServerPlayerEntity bot) {
        var state=STATES.get(bot.getServer());
        var fact=state==null?null:state.facts.get(bot.getUuid());
        return fact!=null && fact.owner().equals(human.getUuid()) && fact.stamp().equals(SocietyBotsMod.ordinaryStamp(bot))
                ?fact.result():"没有可汇报的工作记录。";
    }
    static boolean busy(MinecraftServer server,UUID id) {
        var state=STATES.get(server);
        return state!=null && (state.walking.containsKey(id) || state.digging.containsKey(id));
    }
    static boolean pendingOrder(MinecraftServer server,UUID id) {
        var state=STATES.get(server);
        return state!=null && state.pending.getOrDefault(id,0)>server.getTicks();
    }
    @SuppressWarnings("resource") // Minecraft owns the server lifetime.
    static void assignmentFact(ServerPlayerEntity owner,ServerPlayerEntity bot,String text) {
        var stamp=SocietyBotsMod.ordinaryStamp(bot);
        if(stamp!=null) STATES.computeIfAbsent(bot.getServer(),key->new State()).facts.put(bot.getUuid(),
                new WorkFact(owner.getUuid(),stamp,text));
    }
    private record Ore(BlockPos pos, BlockState block) {}
    private record ToolRecipe(Item output, List<Item> materials) {}
    private record Selection(int slot, BlockPos table, ToolRecipe recipe) {}
    private record Trial(ServerCommandSource source, ServerPlayerEntity host, ServerPlayerEntity bot,
                         ResidentAuthority.Stamp stamp, ServerWorld world, Ore ore) {}
    private static final class Dig {
        final Trial trial;
        final BotLeases.Lease lease;
        final ItemStack held;
        final int startTick;
        float progress;
        Dig(Trial trial,BotLeases.Lease lease,ItemStack held,int startTick) {
            this.trial=trial; this.lease=lease; this.held=held; this.startTick=startTick;
        }
    }
    private record Approach(Trial trial,WorkWalk walk) {}
    static void install() {
        ServerTickEvents.END_SERVER_TICK.register(server->{
            var state=STATES.get(server);
            if (state==null) return;
            var walker=state.walking.values().iterator();
            while(walker.hasNext()) {
                var a=walker.next();
                if(!advance(a,state)) { a.walk().stop(); walker.remove(); }
            }
            var iter=state.digging.values().iterator();
            while (iter.hasNext()) {
                var job=iter.next();
                if (!tick(job,server,state)) {
                    state.leases.release(job.lease,job.trial.bot().getUuid());
                    iter.remove();
                }
            }
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server->{
            var state=STATES.remove(server);
            if(state!=null) state.walking.values().forEach(a->a.walk().stop());
        });
    }
    static int request(ServerCommandSource source,String name) {
        var server=source.getServer();
        var human=source.getPlayer();
        if (!isSoloHost(server,human)) return error(source,"该动作只允许在独立单人存档中由房主测试。");
        var bot=server.getPlayerManager().getPlayer(name);
        var stamp=SocietyBotsMod.ordinaryStamp(bot);
        if (stamp==null) return error(source,"需要已登记在线的生存 Bot。");
        var state=STATES.computeIfAbsent(server,key->new State());
        if (LiveBuyout.locked(server,bot.getUuid()) || LiveRedemption.locked(server,bot.getUuid()) || WorkAssignments.busy(server,bot.getUuid()) || ConstructionWork.busy(server,bot.getUuid()) || MilitaryWork.busy(server,bot.getUuid()) || busy(server,bot.getUuid()) || pendingOrder(server,bot.getUuid())) return error(source,"此 Bot 正在处理一个区块。");
        ResidentBreaks.interrupt(server,bot.getUuid());
        var hit=human.raycast(5,1,false);
        if (!(hit instanceof net.minecraft.util.hit.BlockHitResult h) || hit.getType()!=HitResult.Type.BLOCK)
            return error(source,"请用准星指向要授权的矿石。");
        var world=human.getServerWorld();
        var pos=h.getBlockPos().toImmutable();
        if (!loaded(world,pos)) return error(source,"目标区块未加载。");
        var block=world.getBlockState(pos);
        if (!oreType(block)) return error(source,"仅支持铜矿石、钻石矿石及深板岩变体。");
        var trial=new Trial(source,human,bot,stamp,world,new Ore(pos,block));
        if (!authorized(trial)) return error(source,"Bot 与矿石不在同一维度，或没有目标权限。");
        if (!reachable(bot,pos)) {
            if (bot.squaredDistanceTo(Vec3d.ofCenter(pos))>16*16)
                return error(source,"目标离 Bot 超过 16 格。");
            if(WorkWalk.toInteraction(bot,pos).isEmpty())
                return error(source,"未找到可用的接近动作：需要 Carpet 及同高度可站立的作业位置。");
            IndependentAutonomy.playerOrder(bot);
            state.pending.put(bot.getUuid(),server.getTicks()+240);
            if(!SocietyBotsMod.requestWorkDecision(bot.getUuid(),++state.revision,
                    "玩家指定一块矿石；矿点还不够近；已找到可站立的位置。",Map.of("approach","沿可用短路走到矿点附近"),
                    result->server.execute(()->{
                state.pending.remove(bot.getUuid());
                if (STATES.get(server)!=state || !authorized(trial)
                        || WorkAssignments.busy(server,bot.getUuid()) || ConstructionWork.busy(server,bot.getUuid()) || MilitaryWork.busy(server,bot.getUuid()) || busy(server,bot.getUuid())) return;
                if (!result.filter("approach"::equals).isPresent()) {
                    message(trial,result.isEmpty()?"动作模型没返回有效选择，Bot 没有移动。":"Bot 选择等待，没有移动。");
                    return;
                }
                var walk=WorkWalk.toInteraction(bot,pos).orElse(null);
                if(walk==null) { message(trial,"地形或位置已变化，不能前往。"); return; }
                state.walking.put(bot.getUuid(),new Approach(trial,walk));
                message(trial,"Bot 正沿短路线走向矿点。");
            }))) { state.pending.remove(bot.getUuid()); return error(source,"模型未启用或请求已满。"); }
            message(trial,"等待模型确认是否前往指定矿石。");
            return 1;
        }
        var selection=select(trial);
        if (selection==null) return error(source,"未找到合适的镐；工作台、配方材料或背包空间不足。");
        if (!decide(trial,selection,state))
            return error(source,"模型未启用或正在处理别的请求；没有动作被执行。");
        message(trial,"等待模型选择实际动作；超时不执行。");
        return 1;
    }
    private static boolean decide(Trial trial, Selection selection, State state) {
        var bot=trial.bot();
        var world=trial.world();
        var server=world.getServer();
        var pos=trial.ore().pos();
        String choice=selection.slot()>=0?"mine":"craft";
        var action=choice.equals("mine")?"用现有合适的镐挖该矿石":"在附近工作台用自己的材料合成镐";
        IndependentAutonomy.playerOrder(bot);
        state.pending.put(bot.getUuid(),server.getTicks()+240);
        boolean accepted=SocietyBotsMod.requestWorkDecision(bot.getUuid(),++state.revision,
                "玩家指定矿石："+trial.ore().block().getBlock().getTranslationKey()+"；目标进入作业距离。"
                +" 上一步："+report(trial.host(),bot),Map.of(choice,action),result->server.execute(()->{
            state.pending.remove(bot.getUuid());
            if (STATES.get(server)!=state || !isSoloHost(server,trial.host())
                    || !ResidentActors.canConfigure(trial.host().getCommandSource())) return;
            if (!result.filter(choice::equals).isPresent()) {
                message(trial,"模型选择等待或请求未通过；本轮未改变世界或背包。"); return;
            }
            if (!valid(trial) || WorkAssignments.busy(server,bot.getUuid()) || ConstructionWork.busy(server,bot.getUuid()) || MilitaryWork.busy(server,bot.getUuid()) || busy(server,bot.getUuid()) || !selection.equals(select(trial))) {
                message(trial,"目标、工具或工作状态已变化，未执行。"); return;
            }
            var target=selection.table()==null?pos:selection.table();
            var resource=new BotLeases.Resource(world.getRegistryKey().getValue().toString(),target.getX(),target.getY(),target.getZ());
            var lease=state.leases.claim(resource,bot.getUuid(),server.getTicks(),240).orElse(null);
            if (lease==null) { message(trial,"其他 Bot 已占用该矿石或工作台。"); return; }
            if (selection.recipe()!=null) {
                boolean crafted;
                try { crafted=craft(trial.bot(),selection); }
                finally { state.leases.release(lease,bot.getUuid()); }
                if (!crafted) { message(trial,"合成条件变化，未扣材料。"); return; }
                message(trial,"Bot 已用自己的材料合成镐，正在重新检查原矿点。");
                // At most one follow-up. Never retry crafting or retarget another block.
                var next=valid(trial)?select(trial):null;
                if (next==null || next.slot()<0 || !decide(trial,next,state))
                    message(trial,"合成已完成；矿点不可用或模型繁忙，未挖矿。");
            } else {
                equip(bot,selection.slot());
                var held=bot.getMainHandStack();
                if (!suitable(held,trial.ore().block())) {
                    state.leases.release(lease,bot.getUuid());
                    message(trial,"工具已变化，未开始挖掘。"); return;
                }
                state.digging.put(bot.getUuid(),new Dig(trial,lease,held,server.getTicks()));
                message(trial,"Bot 开始挖掘，只处理你指定的一块。");
            }
        }));
        if(!accepted) state.pending.remove(bot.getUuid());
        return accepted;
    }
    private static boolean isSoloHost(MinecraftServer server,ServerPlayerEntity human) {
        return !server.isDedicated() && human!=null && !ResidentActors.fake(human)
                && server.isHost(human.getGameProfile()) && server.getPlayerManager().getPlayer(human.getUuid())==human
                && server.getPlayerManager().getPlayerList().stream().allMatch(p->p==human || ResidentActors.fake(p));
    }
    private static boolean authorized(Trial t) {
        var bot=t.bot(); var world=t.world(); var pos=t.ore().pos();
        return isSoloHost(world.getServer(),t.host()) && ResidentActors.canConfigure(t.host().getCommandSource())
                && t.stamp().equals(SocietyBotsMod.ordinaryStamp(bot)) && bot.getServerWorld()==world
                && loaded(world,pos) && world.getBlockState(pos).equals(t.ore().block())
                && world.canPlayerModifyAt(bot,pos) && LandAuthority.mayWork(bot,pos);
    }
    private static boolean valid(Trial t) { return authorized(t) && reachable(t.bot(),t.ore().pos()); }
    private static boolean advance(Approach approach,State state) {
        var trial=approach.trial();
        if (AdvancedPriorities.survival(trial.bot())) return false;
        if(!authorized(trial)) { message(trial,"矿点或权限已经变化；已停止前往。"); return false; }
        return switch(approach.walk().tick()) {
            case MOVING -> true;
            case BLOCKED -> { message(trial,"短路线受阻，Bot 停止行走。"); yield false; }
            case REACHED -> {
                approach.walk().stop();
                var selected=select(trial);
                if(selected==null || !decide(trial,selected,state)) message(trial,"已到达；当前无法开始挖掘。");
                yield false;
            }
        };
    }
    private static boolean oreType(BlockState block) {
        return block.isOf(Blocks.DIAMOND_ORE) || block.isOf(Blocks.DEEPSLATE_DIAMOND_ORE)
                || block.isOf(Blocks.COPPER_ORE) || block.isOf(Blocks.DEEPSLATE_COPPER_ORE);
    }
    private static boolean suitable(ItemStack stack,BlockState ore) {
        return stack.getItem() instanceof PickaxeItem && stack.isSuitableFor(ore)
                && (!stack.isDamageable() || stack.getDamage()<stack.getMaxDamage()-1);
    }
    private static Selection select(Trial t) {
        var inv=t.bot().getInventory(); int slot=-1; float speed=0;
        for (int i=0;i<36;i++) {
            var item=inv.getStack(i);
            if (suitable(item,t.ore().block()) && item.getMiningSpeedMultiplier(t.ore().block())>speed) {
                speed=item.getMiningSpeedMultiplier(t.ore().block()); slot=i;
            }
        }
        if (slot>=0) return new Selection(slot,null,null);
        return pickaxeRecipe(t.bot(),t.ore().block());
    }
    static boolean canCraftPickaxe(ServerPlayerEntity bot,BlockState ore) { return pickaxeRecipe(bot,ore)!=null; }
    static boolean craftPickaxe(ServerPlayerEntity bot,BlockState ore) {
        var selection=pickaxeRecipe(bot,ore);
        return selection!=null && craft(bot,selection);
    }
    private static Selection pickaxeRecipe(ServerPlayerEntity bot,BlockState ore) {
        var table=nearbyTable(bot);
        if (table==null || bot.getInventory().getEmptySlot()<0) return null;
        if (ore.isOf(Blocks.DIAMOND_ORE) || ore.isOf(Blocks.DEEPSLATE_DIAMOND_ORE))
            return count(bot,Items.IRON_INGOT)>=3 && count(bot,Items.STICK)>=2
                    ?new Selection(-1,table,new ToolRecipe(Items.IRON_PICKAXE,List.of(Items.IRON_INGOT,Items.STICK))):null;
        for (Item stone : List.of(Items.COBBLESTONE,Items.COBBLED_DEEPSLATE,Items.BLACKSTONE))
            if (count(bot,stone)>=3 && count(bot,Items.STICK)>=2)
                return new Selection(-1,table,new ToolRecipe(Items.STONE_PICKAXE,List.of(stone,Items.STICK)));
        if (count(bot,Items.IRON_INGOT)>=3 && count(bot,Items.STICK)>=2)
            return new Selection(-1,table,new ToolRecipe(Items.IRON_PICKAXE,List.of(Items.IRON_INGOT,Items.STICK)));
        return null;
    }
    private static int count(ServerPlayerEntity bot,Item item) {
        int total=0;
        for(int i=0;i<36;i++) if(bot.getInventory().getStack(i).isOf(item)) total+=bot.getInventory().getStack(i).getCount();
        return total;
    }
    private static BlockPos nearbyTable(ServerPlayerEntity bot) {
        var at=bot.getBlockPos();
        var world=bot.getServerWorld();
        for (var p:BlockPos.iterate(at.add(-4,-3,-4),at.add(4,4,4)))
            if (loaded(world,p) && world.getBlockState(p).isOf(Blocks.CRAFTING_TABLE)
                    && world.canPlayerModifyAt(bot,p) && LandAuthority.mayWork(bot,p) && reachable(bot,p)) return p.toImmutable();
        return null;
    }
    static void equip(ServerPlayerEntity bot,int slot) {
        var inv=bot.getInventory();
        if(slot<9) inv.selectedSlot=slot;
        else inv.swapSlotWithHotbar(slot);
        inv.markDirty();
    }
    private static boolean craft(ServerPlayerEntity bot, Selection s) {
        var inv=bot.getInventory();
        var world=bot.getServerWorld();
        int empty=inv.getEmptySlot();
        if(empty<0 || !reachable(bot,s.table()) || !world.canPlayerModifyAt(bot,s.table())
                || !LandAuthority.mayWork(bot,s.table()) || !world.getBlockState(s.table()).isOf(Blocks.CRAFTING_TABLE)) return false;
        var recipeId=new Identifier(s.recipe().output()==Items.IRON_PICKAXE?"minecraft:iron_pickaxe":"minecraft:stone_pickaxe");
        var recipe=world.getRecipeManager().get(recipeId).orElse(null);
        if(!(recipe instanceof CraftingRecipe vanilla)) return false;
        var handler=new ScreenHandler(null,-1) {
            public boolean canUse(PlayerEntity p) { return false; }
            public ItemStack quickMove(PlayerEntity p,int slot) { return ItemStack.EMPTY; }
        };
        var grid=new CraftingInventory(handler,3,3);
        var head=s.recipe().materials().get(0); var handle=s.recipe().materials().get(1);
        for(int i=0;i<3;i++) grid.setStack(i,new ItemStack(head));
        grid.setStack(4,new ItemStack(handle)); grid.setStack(7,new ItemStack(handle));
        if(count(bot,head)<3 || count(bot,handle)<2 || !vanilla.matches(grid,world)
                || vanilla.getRemainder(grid).stream().anyMatch(x->!x.isEmpty())) return false;
        var result=vanilla.craft(grid,world.getRegistryManager());
        if(!result.isOf(s.recipe().output()) || result.getCount()!=1) return false;
        consume(bot,head,3); consume(bot,handle,2);
        inv.setStack(empty,result); inv.markDirty(); return true;
    }
    private static void consume(ServerPlayerEntity bot,Item item,int amount) {
        var inv=bot.getInventory();
        for(int i=0;i<36 && amount>0;i++) {
            var s=inv.getStack(i); if(!s.isOf(item)) continue;
            int n=Math.min(amount,s.getCount()); inv.removeStack(i,n); amount-=n;
        }
    }
    private static boolean tick(Dig work,MinecraftServer server,State s) {
        var t=work.trial; var p=t.ore().pos(); var b=t.bot();
        if (AdvancedPriorities.survival(b)) return false;
        if (!valid(t) || b.getMainHandStack()!=work.held || !suitable(work.held,t.ore().block())
                || !s.leases.holds(work.lease,b.getUuid(),server.getTicks()) || server.getTicks()-work.startTick>=200) {
            message(t,"位置、权限或工具已变化，已停止挖掘。"); return false;
        }
        work.progress+=t.ore().block().calcBlockBreakingDelta(b,t.world(),p);
        if (work.progress<1) return true;
        b.swingHand(net.minecraft.util.Hand.MAIN_HAND,true);
        boolean broken=b.interactionManager.tryBreakBlock(p);
        message(t,broken?"Bot 已挖掘指定矿石，掉落按原版规则处理。":"破坏被游戏规则拒绝。");
        return false;
    }
    private static void message(Trial t,String msg) {
        var state=STATES.get(t.world().getServer());
        if(state!=null && t.stamp().equals(SocietyBotsMod.ordinaryStamp(t.bot())))
            state.facts.put(t.bot().getUuid(),new WorkFact(t.host().getUuid(),t.stamp(),msg));
        t.source().sendFeedback(()->Text.literal(msg),false);
    }
    private static int error(ServerCommandSource source,String message) { source.sendError(Text.literal(message)); return 0; }
}
