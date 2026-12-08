package dev.societybots.militia;

import dev.societybots.core.LightTaskOrders;
import dev.societybots.core.OrderLanguage;
import dev.societybots.fabric.SocietyBotsMod;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import java.util.Objects;

/** Explicit owner speech only; a personal name takes precedence over the right-click selection. */
public final class LightTaskChat {
    private LightTaskChat() {}
    public static boolean handle(ServerPlayerEntity owner,String raw) {
        String text=OrderLanguage.normalize(raw);
        var nearby=owner.getServerWorld().getEntitiesByClass(LightUnitEntity.class,owner.getBoundingBox().expand(24),
                light->light.isAlive() && light.squaredDistanceTo(owner)<=576);
        String speech=text;
        var named=nearby.stream().filter(light->LightNames.addressedBody(speech,light.personalName()).isPresent()).toList();
        var selected=WorkerNetwork.chatSelected(owner);
        var choice=LightNames.selectForChat(text,nearby.stream().map(light->new LightNames.ChatCandidate(
                light.unitId(),light.personalName(),LightEmployeeControl.taskAuthorized(
                        LightUnitEconomy.unit(owner.getServer(),light.unitId()),owner.getUuid()))).toList(),
                selected==null?null:selected.unitId());
        boolean byName=choice.addressed();
        LightUnitEntity namedWorker=null;
        if(byName) {
            var owned=named.stream().filter(light->LightEmployeeControl.taskAuthorized(
                    LightUnitEconomy.unit(owner.getServer(),light.unitId()),owner.getUuid())).toList();
            if(choice.unit()==null) {
                owner.sendMessage(Text.literal(named.get(0).displayName()+"："+
                        (owned.isEmpty()?"目前不归您调遣。":"附近有重名工人，请走近后再点名。")),false);
                return true;
            }
            namedWorker=named.stream().filter(light->light.unitId().equals(choice.unit())).findFirst().orElseThrow();
            text=LightNames.addressedBody(text,namedWorker.personalName()).orElseThrow();
            WorkerNetwork.selectForChat(owner,namedWorker);
        }
        boolean addressed=text.matches("^@?(?:轻量工人|领地工人|工人)(?:[ ,:!！、，：]|(?=去|过来|跟|集合|砍|采集|种|搬|停)).*");
        addressed=addressed || byName;
        text=text.replaceFirst("^@?(?:轻量工人|领地工人|工人)[ ,:!！、，：]*", "");
        var worker=byName?namedWorker:selected;
        if(worker==null && addressed) {
            var candidates=owner.getServerWorld().getEntitiesByClass(LightUnitEntity.class,owner.getBoundingBox().expand(24),
                    light->light.isAlive() && LightEmployeeControl.taskAuthorized(
                            LightUnitEconomy.unit(owner.getServer(),light.unitId()),owner.getUuid()));
            if(candidates.size()==1) worker=candidates.get(0);
        }
        if(worker==null) {
            if(addressed) owner.sendMessage(Text.literal("东家，请先右键选中要派活的工人。"),false);
            return addressed;
        }
        // A selected light unit must not intercept speech addressed to a formal Bot or another person.
        if(!addressed && !OrderLanguage.body(text).matches("^(?:去|把|在|从|过来|跟|随|到我|集合|砍|采集|收集|捡|拾取|摘|种|收麦|收割|搬|运货|运东西|停|取消任务|歇工).*")) return false;
        var unit=LightUnitEconomy.unit(owner.getServer(),worker.unitId());
        if(!LightEmployeeControl.taskAuthorized(unit,owner.getUuid())) {
            if(addressed) owner.sendMessage(Text.literal(worker.displayName()+"：目前不归您调遣。"),false);
            return addressed;
        }
        if(LightTaskOrders.rules(text).isEmpty()) {
            if(addressed) owner.sendMessage(Text.literal(worker.displayName()+"：东家，请直接说要我做什么。"),false);
            return addressed;
        }
        var light=worker;
        long revision=light.beginTaskUtterance();
        var contract=unit.contract();
        var world=owner.getServerWorld();
        var source=WorkerNetwork.chatSource(owner);
        var target=WorkerNetwork.chatTarget(owner);
        String command=text;
        var pending=LightTaskOrders.request(command,light.unitId().toString(),true,SocietyBotsMod.lightTaskModelEnabled(),
                ()->SocietyBotsMod.requestLightTask(light.unitId(),command));
        // Stop immediately, even when the model lane is slow; the one permitted proposal cannot restart work.
        if(LightTaskOrders.rules(command).orElseThrow()==LightTaskOrders.Task.STOP) {
            boolean stopped=light.assignOwnerTask(owner,LightTaskOrders.Task.STOP,null,null);
            owner.sendMessage(Text.literal(light.displayName()+"："+(stopped?"东家，我停工候着，手里的东西留好。":"正在执行合同任务，暂时接不了。")),false);
            return true;
        }
        pending.whenComplete((decision,error)->owner.getServer().execute(()->{
            var current=LightUnitEconomy.unit(owner.getServer(),light.unitId());
            if(owner.getServer().getPlayerManager().getPlayer(owner.getUuid())!=owner || !owner.isAlive()
                    || owner.getServerWorld()!=world || world.getEntity(light.unitId())!=light || !light.isAlive()
                    || owner.squaredDistanceTo(light)>576 || light.taskRevision()!=revision
                    || !LightEmployeeControl.taskAuthorized(current,owner.getUuid()) || !Objects.equals(current.contract(),contract)) return;
            if(error!=null || decision.isEmpty()) return;
            var task=decision.orElseThrow();
            boolean accepted=light.assignOwnerTask(owner,task,source,target);
            String ack=accepted?switch(task) {
                case CHOP -> "东家，我去砍附近能安全够到的树。";
                case GATHER -> "东家，我去采附近成熟的浆果。";
                case FOLLOW -> "东家，我跟着您走。";
                case RALLY -> "东家，我到您这里集合。";
                case FARM -> "东家，我去照料这片麦田。";
                case HAUL -> "东家，我按记下的两个箱子搬货。";
                case STOP -> "东家，我停工候着，手里的东西留好。";
            }:"东家，工位、材料或权限还没齐，这活暂时接不了。";
            owner.sendMessage(Text.literal(light.displayName()+"："+ack),false);
        }));
        return true;
    }
}
