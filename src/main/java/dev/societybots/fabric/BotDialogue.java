package dev.societybots.fabric;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import dev.societybots.core.ResidentAuthority;
import java.util.*;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;

/** Two model turns, never a chat trigger or an execution channel. */
final class BotDialogue {
    private BotDialogue() {}
    private record Conversation(ServerPlayerEntity asker,ServerPlayerEntity first,ServerPlayerEntity second,
                                ResidentAuthority.Stamp firstStamp,ResidentAuthority.Stamp secondStamp,boolean group) {}
    private static final Map<MinecraftServer,Set<Conversation>> ACTIVE=new WeakHashMap<>();
    private static final Map<MinecraftServer,Map<UUID,Long>> NEXT=new WeakHashMap<>();
    static void install() {
        ServerLifecycleEvents.SERVER_STOPPING.register(s->{ACTIVE.remove(s);NEXT.remove(s);});
    }
    static LiteralArgumentBuilder<ServerCommandSource> command() {
        return CommandManager.literal("dialogue").then(channel("public",false)).then(channel("group",true));
    }
    private static LiteralArgumentBuilder<ServerCommandSource> channel(String name,boolean group) {
        return CommandManager.literal(name)
                .then(CommandManager.argument("first",StringArgumentType.word())
                    .then(CommandManager.argument("second",StringArgumentType.word()).executes(ctx->start(ctx.getSource(),
                            StringArgumentType.getString(ctx,"first"),StringArgumentType.getString(ctx,"second"),group))));
    }
    private static int start(ServerCommandSource source,String a,String b,boolean group) {
        var s=source.getServer(); var asker=source.getPlayer(); var players=s.getPlayerManager();
        var first=players.getPlayer(a); var second=players.getPlayer(b);
        var x=SocietyBotsMod.ordinaryStamp(first); var y=SocietyBotsMod.ordinaryStamp(second);
        if(first==second || x==null || y==null || !human(s,asker))
            return fail(source,"需要两名不同的在线 Bot 和真人发起者。");
        var c=new Conversation(asker,first,second,x,y,group);
        if(!valid(s,c)) return fail(source,group?"只能在自己的家庭组里发起，包括两位已加入的 Bot。":"公屏对话由有权限的真人发起。");
        long now=s.getOverworld().getTime();
        var conversations=ACTIVE.computeIfAbsent(s,k->new HashSet<>());
        var cooldowns=NEXT.computeIfAbsent(s,k->new HashMap<>());
        cooldowns.values().removeIf(until->until<=now);
        if(conversations.size()>=6 || cooldowns.containsKey(first.getUuid()) || cooldowns.containsKey(second.getUuid())
                || conversations.stream().anyMatch(active->active.first()==first || active.second()==first
                        || active.first()==second || active.second()==second)) return fail(source,"这两位 Bot 暂时无法开始新对话。");
        conversations.add(c);
        boolean scheduled=SocietyBotsMod.requestDialogueLine(c.first().getUuid(),"请向另一位居民简短打招呼，话题是今天的游戏生活。",
                line->s.execute(()->next(s,c,line)));
        if(!scheduled) { remove(s,c);return fail(source,"本地模型未启用或正在忙。"); }
        cooldowns.put(first.getUuid(),now+200);
        cooldowns.put(second.getUuid(),now+200);
        return 1;
    }
    private static void next(MinecraftServer s,Conversation c,String line) {
        if(!ACTIVE.getOrDefault(s,Set.of()).contains(c)) return;
        if(line==null || !valid(s,c)) { remove(s,c);return; }
        send(s,c,c.first(),line);
        boolean scheduled=SocietyBotsMod.requestDialogueLine(c.second().getUuid(),"回应另一位居民刚刚说过的这一句，只生成你的台词："+line,
                answer->s.execute(()->{
                    if(remove(s,c) && answer!=null && valid(s,c)) send(s,c,c.second(),answer);
                }));
        if(!scheduled) remove(s,c);
    }
    private static boolean remove(MinecraftServer s,Conversation c) {
        var set=ACTIVE.get(s);
        return set!=null && set.remove(c);
    }
    private static boolean human(MinecraftServer s,ServerPlayerEntity p) {
        return p!=null && p.isAlive() && !ResidentActors.fake(p) && s.getPlayerManager().getPlayer(p.getUuid())==p;
    }
    private static boolean valid(MinecraftServer s,Conversation c) {
        if(!human(s,c.asker()) || !c.firstStamp().equals(SocietyBotsMod.ordinaryStamp(c.first()))
                || !c.secondStamp().equals(SocietyBotsMod.ordinaryStamp(c.second()))) return false;
        var owner=c.asker().getUuid();
        return c.group()?FamilyRosterAccess.isMember(s,owner,c.first().getUuid())
                && FamilyRosterAccess.isMember(s,owner,c.second().getUuid())
                :ResidentActors.canConfigure(c.asker().getCommandSource());
    }
    private static void send(MinecraftServer s,Conversation c,ServerPlayerEntity actor,String line) {
        var owner=c.asker().getUuid();
        var message=Text.literal((c.group()?"[家庭] ":"[Bot公屏] ")+"<"+actor.getGameProfile().getName()+"> "+line);
        for(var viewer:s.getPlayerManager().getPlayerList())
            if(!ResidentActors.fake(viewer) && (!c.group() || owner.equals(viewer.getUuid())
                    || FamilyRosterAccess.isMember(s,owner,viewer.getUuid()))) viewer.sendMessage(message,false);
    }
    private static int fail(ServerCommandSource source,String line) { source.sendError(Text.literal(line));return 0; }
}
