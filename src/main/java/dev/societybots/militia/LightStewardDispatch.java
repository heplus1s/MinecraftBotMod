package dev.societybots.militia;

import dev.societybots.core.LightTaskOrders;
import dev.societybots.fabric.LightWork;
import java.util.UUID;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.BlockPos;

/** Called after the household's current steward and named worksite have been verified. */
public final class LightStewardDispatch {
    private LightStewardDispatch() {}
    public static boolean eligible(LightUnitLedger.Unit unit,UUID owner,boolean idle) {
        return idle && LightEmployeeControl.taskAuthorized(unit,owner);
    }
    public static int dispatch(ServerPlayerEntity owner,LightTaskOrders.Task task,BlockPos farm) {
        var world=owner.getServerWorld();
        if(!world.getServer().isOnThread() || task!=LightTaskOrders.Task.FARM || farm==null
                || !LightWork.ownerWorksite(world,owner.getUuid(),farm)) return 0;
        int assigned=0;
        for(var light:world.getEntitiesByClass(LightUnitEntity.class,new net.minecraft.util.math.Box(farm).expand(20),
                light->light.isAlive())) {
            var unit=LightUnitEconomy.unit(owner.getServer(),light.unitId());
            if(eligible(unit,owner.getUuid(),light.idleForOwnerTask())
                    && light.assignOwnerTask(owner,task,farm,null)) assigned++;
        }
        return assigned;
    }
}
