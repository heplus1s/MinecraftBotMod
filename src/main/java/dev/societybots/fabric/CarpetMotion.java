package dev.societybots.fabric;

import java.lang.reflect.Method;
import java.util.Optional;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.util.math.Vec3d;

/** Narrow adapter to Carpet 1.4.112. No commands or privileged fallback. */
final class CarpetMotion {
    private record Api(Method pack, Method look, Method forward, Method strafe, Method stop) {
        static Api bind() {
            try {
                var player=Class.forName("carpet.fakes.ServerPlayerInterface");
                var pack=player.getMethod("getActionPack");
                var type=pack.getReturnType();
                return new Api(pack,type.getMethod("look",float.class,float.class),
                        type.getMethod("setForward",float.class),type.getMethod("setStrafing",float.class),
                        type.getMethod("stopMovement"));
            } catch(ReflectiveOperationException | LinkageError | RuntimeException unavailable) { return null; }
        }
    }
    private static final class Binding { static final Api API=Api.bind(); }
    private ServerPlayerEntity bot;
    private final Api api;
    private final Object pack;
    private CarpetMotion(Api api,Object pack) { this.api=api; this.pack=pack; }
    static Optional<CarpetMotion> open(ServerPlayerEntity bot) {
        if(!SocietyBotsMod.isRegisteredOrdinary(bot) || Binding.API==null) return Optional.empty();
        try { return Optional.ofNullable(Binding.API.pack.invoke(bot)).map(p->bind(bot,p)); }
        catch(ReflectiveOperationException | RuntimeException unavailable) { return Optional.empty(); }
    }
    private static CarpetMotion bind(ServerPlayerEntity bot,Object pack) {
        var motion=new CarpetMotion(Binding.API,pack);
        motion.bot=bot;
        return motion;
    }
    boolean move(Vec3d current,Vec3d destination) {
        bot.setJumping(destination.y > current.y + 0.1);
        var delta=destination.subtract(current);
        double distance=delta.horizontalLength();
        float yaw=(float)Math.toDegrees(Math.atan2(-delta.x,delta.z));
        try {
            api.look.invoke(pack,yaw,0f);
            api.strafe.invoke(pack,0f);
            api.forward.invoke(pack,(float)Math.min(0.70,Math.max(0.22,distance*2.8)));
            return true;
        } catch(ReflectiveOperationException | RuntimeException unavailable) {
            stop();
            return false;
        }
    }
    void jump(boolean active) { bot.setJumping(active); }
    void sneak(boolean active) { bot.setSneaking(active); }
    void stop() {
        bot.setJumping(false);
        bot.setSneaking(false);
        try { api.stop.invoke(pack); }
        catch(ReflectiveOperationException | RuntimeException unavailable) {
            try { api.forward.invoke(pack,0f); api.strafe.invoke(pack,0f); }
            catch(ReflectiveOperationException | RuntimeException ignored) { /* incompatible action controller */ }
        }
    }
}
