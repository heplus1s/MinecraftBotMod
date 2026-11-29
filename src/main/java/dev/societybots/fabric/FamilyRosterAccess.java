package dev.societybots.fabric;

import dev.societybots.core.FamilyRoster;
import java.io.IOException;
import java.util.*;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.WorldSavePath;
import org.slf4j.LoggerFactory;

/** Read-only public bridge for land protection. Consent is checked by the owning server. */
public final class FamilyRosterAccess {
    private FamilyRosterAccess() {}
    private record Invite(UUID owner,UUID member,long expiry) {}
    private static final class State {
        final FamilyRoster roster;
        final Map<UUID,Invite> invites=new HashMap<>();
        State(FamilyRoster roster){this.roster=roster;}
    }
    private static final Map<MinecraftServer,State> STATES=new WeakHashMap<>();
    static void install() {
        ServerLifecycleEvents.SERVER_STARTED.register(server->{
            try {
                STATES.put(server,new State(FamilyRoster.read(server.getSavePath(WorldSavePath.ROOT).resolve("societybots-family.tsv"))));
            } catch(IOException ex) {
                LoggerFactory.getLogger("SocietyBots").warn("Family roster unavailable; land group access disabled",ex);
            }
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(STATES::remove);
    }
    public static boolean ready(MinecraftServer server) {
        return server!=null && server.isOnThread() && STATES.containsKey(server);
    }
    public static boolean isMember(MinecraftServer server,UUID owner,UUID member) {
        return ready(server) && STATES.get(server).roster.includes(owner,member);
    }
    private static boolean human(ServerPlayerEntity p) {
        return p!=null && p.getServer()!=null && p.isAlive() && !ResidentActors.fake(p)
                && p.getServer().getPlayerManager().getPlayer(p.getUuid())==p;
    }
    static int invite(ServerCommandSource source,String name) {
        var owner=source.getPlayer();
        var server=source.getServer();
        var member=server.getPlayerManager().getPlayer(name);
        if(!human(owner) || member==null || member==owner || !ready(server)) return reply(source,"找不到合适的在线邀请对象。",0);
        var state=STATES.get(server);
        state.invites.values().removeIf(i->server.getOverworld().getTime()>=i.expiry());
        if(state.invites.size()>=256 || state.invites.containsKey(member.getUuid()))
            return reply(source,"该成员已有待处理邀请。",0);
        var invite=new Invite(owner.getUuid(),member.getUuid(),server.getOverworld().getTime()+1200);
        state.invites.put(member.getUuid(),invite);
        if(ResidentActors.fake(member)) {
            var stamp=SocietyBotsMod.ordinaryStamp(member);
            if(stamp==null || !SocietyBotsMod.requestFamilyDecision(member.getUuid(),answer->server.execute(()->{
                if(STATES.get(server)!=state || state.invites.get(member.getUuid())!=invite) return;
                state.invites.remove(member.getUuid());
                if("join".equals(answer) && stamp.equals(SocietyBotsMod.ordinaryStamp(member))
                        && server.getOverworld().getTime()<invite.expiry() && human(owner)
                        && state.roster.join(invite.owner(),invite.member()))
                    reply(source,"Bot 已接受家庭权限邀请。",1);
                else if(human(owner)) reply(source,"Bot 未加入家庭。",0);
            }))) {
                state.invites.remove(member.getUuid()); return reply(source,"Bot 不可用或模型忙，未邀请。",0);
            }
        } else {
            member.sendMessage(Text.literal(owner.getGameProfile().getName()+" 邀请你加入家庭权限组。接受：/botmod family accept "
                    +owner.getGameProfile().getName()+"（不影响财产、雇佣或工资）"),false);
        }
        return reply(source,"已发出家庭权限邀请。",1);
    }
    static int accept(ServerCommandSource source,String name) {
        var member=source.getPlayer();
        var server=source.getServer();
        var owner=server.getPlayerManager().getPlayer(name);
        if(!human(member) || !human(owner) || !ready(server)) return reply(source,"邀请无效。",0);
        var state=STATES.get(server);
        var invite=state.invites.get(member.getUuid());
        if(invite==null || !invite.owner().equals(owner.getUuid()) || server.getOverworld().getTime()>=invite.expiry())
            return reply(source,"没有匹配且未过期的邀请。",0);
        state.invites.remove(member.getUuid());
        return state.roster.join(owner.getUuid(),member.getUuid())?reply(source,"已加入家庭权限组。",1)
                :reply(source,"已有家庭或无法保存。",0);
    }
    static int leave(ServerCommandSource source) {
        var member=source.getPlayer();
        var server=source.getServer();
        if(!human(member) || !ready(server)) return 0;
        var state=STATES.get(server);
        state.invites.remove(member.getUuid());
        return state.roster.remove(member.getUuid(),member.getUuid())?reply(source,"已退出家庭权限组。",1):0;
    }
    static int remove(ServerCommandSource source,String id) {
        var owner=source.getPlayer();
        var server=source.getServer();
        if(!human(owner) || !ready(server)) return 0;
        var player=server.getPlayerManager().getPlayer(id);
        UUID member;
        try { member=player==null?UUID.fromString(id):player.getUuid(); }
        catch(IllegalArgumentException invalid){return reply(source,"请输入在线成员名或 UUID。",0);}
        var state=STATES.get(server);
        var outstanding=state.invites.get(member);
        boolean cancelled=outstanding!=null && outstanding.owner().equals(owner.getUuid());
        if(cancelled) state.invites.remove(member);
        if(state.roster.remove(owner.getUuid(),member)) return reply(source,"家庭成员权限已撤回。",1);
        return cancelled?reply(source,"家庭邀请已取消。",1):reply(source,"该成员不在你的家庭组。",0);
    }
    private static int reply(ServerCommandSource source,String text,int result) {
        source.sendFeedback(()->Text.literal(text),false); return result;
    }
}
