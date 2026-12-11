package dev.societybots.fabric;

import dev.societybots.survival.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Predicate;
import net.minecraft.block.*;
import net.minecraft.item.BlockItem;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.*;
import net.minecraft.util.math.*;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.BlockView;
import net.minecraft.util.shape.VoxelShape;
import net.minecraft.util.shape.VoxelShapes;

/** Main-thread snapshot capture and revalidated motor. The new work route never searches through WorkWalk. */
final class SurvivalWalk {
    enum Result { MOVING, REACHED, BLOCKED }
    private final ServerPlayerEntity bot;
    private final ServerWorld world;
    private final CarpetMotion motion;
    private final BlockPos target;
    private final boolean interaction;
    private BlockPos groundAnchor;
    private Box pickupBox;
    private boolean groundVerified;
    private final ProgressWatch progress=new ProgressWatch();
    private Predicate<BlockPos> gate=p->true;
    private final Map<CellPos,BlockSnapshot.Cell> capture=new HashMap<>();
    private final ArrayDeque<BlockPos> scaffoldDebt;
    private CellPos origin,goal;
    private List<CellPos> goals=List.of();
    private int captureIndex,step;
    private CompletableFuture<PathGateway.Plan> future;
    private BlockSnapshot snapshot;
    private PathGateway.Plan plan;
    private long deadline,lastAction=-1,pausedAt=-1;
    private BlockPos breaking;
    private float dig;
    private boolean stopped;
    private boolean centering;
    private final Set<CellPos> rejectedGoals=new HashSet<>();
    private final Recovery recovery=new Recovery();
    private String blockReason="none";
    private ScaffoldUp scaffoldUp;
    private CellPos scaffoldFrom;
    private static final int R=7,LOW=-3,HIGH=5,SIDE=2*R+1,VOLUME=SIDE*SIDE*(HIGH-LOW+1);
    private static final double FOOT_CONTACT=0.02;

    private SurvivalWalk(ServerPlayerEntity bot,BlockPos target,boolean interaction,CarpetMotion motor) {
        this.bot=bot;this.world=bot.getServerWorld();this.target=target.toImmutable();this.interaction=interaction;this.motion=motor;
        scaffoldDebt=SurvivalScaffolds.debt(bot);
        deadline=bot.getServer().getTicks()+1600;
        resume();
    }
    static CellPos cell(BlockPos p) { return new CellPos(p.getX(),p.getY(),p.getZ()); }
    static BlockPos block(CellPos p) { return new BlockPos(p.x(),p.y(),p.z()); }
    static Optional<SurvivalWalk> toExactPoint(ServerPlayerEntity bot,BlockPos p) { return open(bot,p,false); }
    static Optional<SurvivalWalk> toPoint(ServerPlayerEntity bot,BlockPos p) { return open(bot,p,false); }
    static Optional<SurvivalWalk> toInteraction(ServerPlayerEntity bot,BlockPos p) { return open(bot,p,true); }
    static Optional<SurvivalWalk> toGroundPickup(ServerPlayerEntity bot,Box item,BlockPos anchor) {
        return open(bot,BlockPos.ofFloored(item.getCenter()),true).map(r->{r.pickupBox=item;return r.grounded(anchor);});
    }
    private static Optional<SurvivalWalk> open(ServerPlayerEntity bot,BlockPos p,boolean interaction) {
        if(!loaded(bot.getServerWorld(),p)) return Optional.empty();
        return CarpetMotion.open(bot).map(m->new SurvivalWalk(bot,p,interaction,m));
    }
    SurvivalWalk restrict(Predicate<BlockPos> allowed) { gate=allowed;return this; }
    SurvivalWalk grounded(BlockPos anchor) { groundAnchor=anchor.toImmutable();return this; }
    boolean prepareScout() { return loaded(world,target) && gate.test(target); }
    BlockPos destination() { return target; }
    String blockReason() { return blockReason; }
    void stop() { motion.stop();stopped=true;if(future!=null) future.cancel(false);future=null;plan=null;snapshot=null;capture.clear();captureIndex=0; }
    void pause() { motion.stop();if(pausedAt<0) pausedAt=bot.getServer().getTicks(); }
    void resume() { if(pausedAt>=0) { deadline+=bot.getServer().getTicks()-pausedAt;pausedAt=-1; } progress.resume(bot.getServer().getTicks(),bot.getX(),bot.getY(),bot.getZ());stopped=false; }
    private boolean arrived() {
        if(groundAnchor!=null && (!groundVerified || !verifiedGround(bot,groundAnchor) || !currentFooting())) return false;
        if(pickupBox!=null) return bot.getBoundingBox().expand(1.5).intersects(pickupBox)
            && world.raycast(new RaycastContext(bot.getEyePos(),pickupBox.getCenter(),RaycastContext.ShapeType.COLLIDER,
                RaycastContext.FluidHandling.NONE,bot)).getType()==HitResult.Type.MISS;
        return interaction?reachable(bot,target):bot.getPos().squaredDistanceTo(Vec3d.ofBottomCenter(target))<0.12 && liveFooting(bot.getX(),bot.getY(),bot.getZ());
    }
    Result tick() {
        if(!world.getServer().isOnThread()) throw new IllegalStateException("motor off thread");
        long now=bot.getServer().getTicks();
        if(stopped) return blocked(blockReason.equals("none")?"walk_stopped":blockReason);
        if(!SocietyBotsMod.isRegisteredOrdinary(bot) || !bot.isAlive() || bot.getServerWorld()!=world || bot.hasVehicle() || now>=deadline) return blocked("walk_unavailable_or_timeout");
        if(arrived()) { motion.stop();return Result.REACHED; }
        if(progress.stalled(now,bot.getX(),bot.getY(),bot.getZ(),breaking!=null,dig)) return blocked("walk_stalled");
        if(now<recovery.retryAt) return Result.MOVING;
        var runtime=SurvivalRuntime.of(bot.getServer());
        if(plan==null && !centering) {
            if(future!=null) {
                if(!future.isDone()) return Result.MOVING;
                if(future.isCancelled() || future.isCompletedExceptionally()) return retry("path_interrupted",now,false);
                plan=future.getNow(null);future=null;step=0;
                if(plan!=null && plan.status()==PathGateway.Status.BUDGET_EXHAUSTED && plan.steps().isEmpty()) {
                    // Queue/token backpressure is not evidence that a resource is unreachable.
                    future=runtime.paths.submit(snapshot,new PathGateway.Request(origin,goal,512,pillars()),goals,runtime.budget);
                    plan=null;progress.resume(now,bot.getX(),bot.getY(),bot.getZ());return Result.MOVING;
                }
                snapshot=null;
                if(plan==null) return retry("path_missing",now,false);
                if(plan.status()==PathGateway.Status.FOUND) {
                    goal=plan.steps().isEmpty()?origin:plan.steps().get(plan.steps().size()-1).to();
                    groundVerified=true;
                }
                if(plan.steps().isEmpty()) {
                    if(needsCentering(plan,origin,goal)) centering=true;
                    else return retry("path_no_route",now,!localInteraction(origin,cell(target),interaction));
                }
            } else {
                capture(runtime);
                return Result.MOVING;
            }
        }
        if(arrived()) { motion.stop();return Result.REACHED; }
        if(!centering && step>=plan.steps().size()) { plan=null;capture.clear();captureIndex=0;return Result.MOVING; }
        // Transient current support must not prevent snapshot capture or async submission.
        // Revalidate it once a plan step is ready to execute, before any motor or clearing action.
        if(bot.isOnGround() && !currentFooting()) return waitForFooting();
        if(centering) {
            var stance=block(goal);
            if(!bodyClear(stance) || !bodyClear(stance.up()) || !liveFooting(goal.x()+0.5,goal.y(),goal.z()+0.5))
                return retry("stance_changed",now,true);
            if(bot.getPos().squaredDistanceTo(Vec3d.ofBottomCenter(stance))<0.01)
                return retry("stance_no_interaction",now,true);
            if(!liveFooting((bot.getX()+goal.x()+0.5)/2,bot.getY(),(bot.getZ()+goal.z()+0.5)/2))
                return retry("stance_crossing",now,true);
            return motion.move(bot.getPos(),Vec3d.ofBottomCenter(stance))?Result.MOVING:blocked("motor_unavailable");
        }
        var edge=plan.steps().get(step);var to=block(edge.to());
        if(!allowed(to) || !allowed(to.up())) return blocked("walk_permission_changed");
        if(bot.getPos().squaredDistanceTo(Vec3d.ofBottomCenter(to))<0.10 && liveFooting(bot.getX(),bot.getY(),bot.getZ())) {
            motion.stop();step++;breaking=null;dig=0;recovery.progressed();return Result.MOVING;
        }
        // Every edge is checked again against the live world; stale snapshots cannot grant authority.
        for(CellPos p:edge.clear()) if(!world.getBlockState(block(p)).getCollisionShape(world,block(p)).isEmpty()) {
            motion.stop();return clear(block(p),runtime,now)?Result.MOVING:retry("clearance_changed",now,false);
        }
        if(!bodyClear(to) || !bodyClear(to.up())) return retry("body_changed",now,false);
        if(edge.primitive()==MovePrimitive.ASCEND && !bodyClear(block(edge.from()).up(2))) return retry("headroom_changed",now,false);
        if(edge.primitive()==MovePrimitive.DESCEND && !bodyClear(to.up(2))) return retry("headroom_changed",now,false);
        if(edge.primitive()==MovePrimitive.PILLAR) {
            if(world.getBlockState(block(edge.from())).isOf(Blocks.DIRT) && scaffoldDebt.contains(block(edge.from()))) {
                motion.jump(false);return motion.move(bot.getPos(),Vec3d.ofBottomCenter(to))?Result.MOVING:blocked("motor_unavailable");
            }
            if(!world.getBlockState(block(edge.from())).isAir()) return retry("pillar_changed",now,false);
            if(!edge.from().equals(scaffoldFrom)) { scaffoldFrom=edge.from();scaffoldUp=new ScaffoldUp(to.getY()); }
            boolean[] legal={true};
            scaffoldUp.tickTree(new ScaffoldUp.Context() {
                public int height() { return scaffoldDebt.contains(block(edge.from()))?to.getY():edge.from().y(); }
                public boolean pillar() { legal[0]=SurvivalScaffolds.pillar(bot,block(edge.from()),motion,runtime.budget);return legal[0]; }
                public boolean tearLast() { return false; }
                public boolean hasDebt() { return !scaffoldDebt.isEmpty(); }
            });
            return legal[0]?Result.MOVING:blocked("pillar_denied");
        }
        if(!liveFooting(to.getX()+0.5,to.getY(),to.getZ()+0.5)) return retry("landing_changed",now,false);
        if(!sweptSupport(edge)) return retry("crossing_changed",now,false);
        return motion.move(bot.getPos(),Vec3d.ofBottomCenter(to))?Result.MOVING:blocked("motor_unavailable");
    }
    private Result waitForFooting() {
        // Keep the ready plan while physics settles. No-progress and total deadlines still apply;
        // resnapshotting the same stationary pose cannot repair contact or justify spending a route retry.
        motion.stop();return Result.MOVING;
    }
    private Result blocked(String reason) { motion.stop();blockReason=reason;return Result.BLOCKED; }
    private Result retry(String reason,long now,boolean rejectGoal) {
        motion.stop();
        if(!recovery.retry(now)) return blocked(reason+"_retries_exhausted");
        if(rejectGoal && goal!=null) rejectedGoals.add(goal);
        if(future!=null) future.cancel(false);
        future=null;plan=null;snapshot=null;centering=false;capture.clear();captureIndex=step=0;breaking=null;dig=0;
        // Do not renew the progress/deadline clocks: repeated stale plans must terminate.
        return Result.MOVING;
    }
    static final class Recovery {
        private int attempts;
        long retryAt;
        boolean retry(long now) { if(attempts>=3) return false;attempts++;retryAt=now+5;return true; }
        void progressed() { attempts=0; }
    }
    static boolean needsCentering(PathGateway.Plan plan,CellPos origin,CellPos goal) {
        return plan.status()==PathGateway.Status.FOUND && plan.steps().isEmpty() && origin.equals(goal);
    }
    private boolean sweptSupport(PathGateway.Step edge) {
        // Horizontal traverse is filtered at both endpoints and the crossing, using the entity's real AABB.
        if(edge.primitive()!=MovePrimitive.WALK) return true;
        var from=block(edge.from());
        return liveFooting((from.getX()+edge.to().x()+1)/2d,from.getY(),(from.getZ()+edge.to().z()+1)/2d);
    }
    private void capture(SurvivalRuntime runtime) {
        if(captureIndex==0) {
            origin=cell(groundFeet(bot));goals=List.of();goal=segmentGoal();capture.clear();
            if(goal==null) { blockReason=interaction?"no_interaction_stance":"no_segment_stance";stopped=true;return; }
            if(goals.isEmpty()) goals=List.of(goal);
        }
        // Snapshot copying shares the global scan pool with target recognition and flood blacklisting.
        int copied=0;
        while(captureIndex<VOLUME && copied<96 && runtime.budget.scan()) {
            int index=captureIndex++,x=index%SIDE-R,z=(index/SIDE)%SIDE-R,y=index/(SIDE*SIDE)+LOW;
            CellPos p=origin.add(x,y,z);capture.put(p,sample(block(p)));copied++;
        }
        if(captureIndex==VOLUME) {
            if(cell(groundFeet(bot)).distanceSquared(origin)>4) { captureIndex=0;return; }
            snapshot=groundAnchor==null?new BlockSnapshot(capture):new BlockSnapshot(capture,groundAnchor.getY()-1,groundAnchor.getY()+1);
            future=runtime.paths.submit(snapshot,new PathGateway.Request(origin,goal,512,pillars()),goals,runtime.budget);
            capture.clear();captureIndex=0;
        }
    }
    private int pillars() { return groundAnchor==null?SurvivalScaffolds.materialCount(bot):0; }
    private CellPos segmentGoal() {
        CellPos end=cell(target);
        if(localInteraction(origin,end,interaction)) {
            // A cheap visible stance check; all graph searching is left to the async gateway.
            List<CellPos> candidates=new ArrayList<>();
            for(CellPos stance:interactionStances(origin,end,bot.getStandingEyeHeight())) {
                BlockPos p=block(stance);
                if(groundAnchor!=null && !groundStance(stance,cell(groundAnchor))) continue;
                if(rejectedGoals.contains(stance) || !allowed(p) || !approachClear(p) || !approachClear(p.up())) continue;
                Vec3d eye=Vec3d.ofBottomCenter(p).add(0,bot.getStandingEyeHeight(),0);
                var hit=world.raycast(new RaycastContext(eye,pickupBox==null?Vec3d.ofCenter(target):pickupBox.getCenter(),
                    pickupBox==null?RaycastContext.ShapeType.OUTLINE:RaycastContext.ShapeType.COLLIDER,RaycastContext.FluidHandling.NONE,bot) {
                    @Override public VoxelShape getBlockShape(BlockState state,BlockView view,BlockPos at) {
                        // Only ignore leaves occupying this stance, which its path edge must clear first.
                        return groundAnchor!=null && pickupBox==null && (at.equals(p) || at.equals(p.up()))
                            && clearable(at,state)?VoxelShapes.empty():super.getBlockShape(state,view,at);
                    }
                });
                if(pickupBox==null ? hit.getType()!=HitResult.Type.BLOCK || !hit.getBlockPos().equals(target)
                        : !pickupStance(p,pickupBox) || hit.getType()!=HitResult.Type.MISS) continue;
                candidates.add(cell(p));
            }
            candidates.sort(Comparator.comparingDouble(p->p.distanceSquared(origin)));
            goals=verifiedInteractionGoals(origin,candidates,p->liveFooting(p.x()+0.5,p.y(),p.z()+0.5),
                groundAnchor!=null && verifiedGround(bot,groundAnchor) && currentFooting() && liveInteraction());
            return goals.isEmpty()?null:goals.get(0);
        }
        List<CellPos> candidates=new ArrayList<>();
        for(CellPos p:segmentStances(origin,end)) {
            var b=block(p);
            if(groundAnchor!=null && !groundStance(p,cell(groundAnchor))) continue;
            if(!rejectedGoals.contains(p) && allowed(b) && Double.isFinite(sample(b).clearance()) && Double.isFinite(sample(b.up()).clearance())) candidates.add(p);
        }
        CellPos best=planningGoal(candidates,p->liveFooting(p.x()+0.5,p.y(),p.z()+0.5));
        if(best!=null) { goals=candidates.stream().filter(p->p.y()==best.y()).toList();return best; }
        // Vertical crowns use a bounded pillar segment, with explicit temporary debt.
        if(groundAnchor==null && end.x()==origin.x() && end.z()==origin.z() && end.y()>origin.y() && SurvivalScaffolds.materialCount(bot)>0) return origin.add(0,1,0);
        return null;
    }
    static boolean groundStance(CellPos p,CellPos anchor) {
        long dx=p.x()-anchor.x(),dz=p.z()-anchor.z();
        return Math.abs(p.y()-anchor.y())<=1 && dx*dx+dz*dz<=64;
    }
    static boolean pickupStance(BlockPos p,Box item) {
        return new Box(p.getX()+.2,p.getY(),p.getZ()+.2,p.getX()+.8,p.getY()+1.8,p.getZ()+.8).expand(1.5).intersects(item);
    }
    static boolean treeSupport(BlockState state) { return state.isIn(BlockTags.LEAVES) || state.isIn(BlockTags.LOGS); }
    static CellPos planningGoal(List<CellPos> candidates,Predicate<CellPos> supported) {
        for(CellPos p:candidates) if(supported.test(p)) return p;
        // Geometry/authority already passed. Let A* validate snapshot support before the motor rechecks it live.
        return candidates.isEmpty()?null:candidates.get(0);
    }
    static boolean localInteraction(CellPos origin,CellPos target,boolean interaction) {
        // A tall nearby crown is still an interaction target, not an exact canopy destination.
        return interaction && Math.abs(target.x()-origin.x())<=R && Math.abs(target.z()-origin.z())<=R;
    }
    static int[] segmentHeights(CellPos origin,CellPos target) {
        int toward=Math.max(LOW+1,Math.min(HIGH-1,target.y()-origin.y()));
        return java.util.stream.IntStream.rangeClosed(LOW+1,HIGH-1).boxed()
            .sorted(Comparator.comparingInt(dy->Math.abs(dy-toward))).mapToInt(Integer::intValue).toArray();
    }
    static List<CellPos> segmentStances(CellPos origin,CellPos target) {
        int dx=target.x()-origin.x(),dz=target.z()-origin.z();
        double scale=Math.max(1,Math.max(Math.abs(dx),Math.abs(dz))/5d);
        int x=origin.x()+(int)Math.round(dx/scale),z=origin.z()+(int)Math.round(dz/scale);
        int[][] offsets=scale>1?new int[][]{{0,0},{1,0},{-1,0},{0,1},{0,-1}}:new int[][]{{0,0}};
        var candidates=new ArrayList<CellPos>();
        // A blocked projected column is not a blocked route. Terminal points retain exact X/Z.
        for(int dy:segmentHeights(origin,target)) for(int[] offset:offsets)
            candidates.add(new CellPos(x+offset[0],origin.y()+dy,z+offset[1]));
        return candidates;
    }
    static List<CellPos> planningInteractionGoals(CellPos origin,List<CellPos> candidates,Predicate<CellPos> supported) {
        var stable=candidates.stream().filter(supported).toList();
        var viable=stable.isEmpty()?candidates:stable;
        // Keep all ground alternatives in one search; standability alone does not imply a route.
        var ground=viable.stream().filter(p->p.y()<=origin.y()+1).toList();
        return List.copyOf(ground.isEmpty()?viable:ground);
    }
    static List<CellPos> verifiedInteractionGoals(CellPos origin,List<CellPos> candidates,Predicate<CellPos> supported,boolean liveReachableStand) {
        // Search must still expand a node, even when no movement is necessary. The actual AABB
        // and eye ray, rather than an invented cell-center pose, certify this zero-movement goal.
        if(liveReachableStand) {
            var goals=new LinkedHashSet<CellPos>();goals.add(origin);goals.addAll(planningInteractionGoals(origin,candidates,supported));
            return List.copyOf(goals);
        }
        return planningInteractionGoals(origin,candidates,supported);
    }
    private boolean liveInteraction() {
        if(pickupBox==null) return reachable(bot,target);
        return bot.getBoundingBox().expand(1.5).intersects(pickupBox)
            && world.raycast(new RaycastContext(bot.getEyePos(),pickupBox.getCenter(),RaycastContext.ShapeType.COLLIDER,
                RaycastContext.FluidHandling.NONE,bot)).getType()==HitResult.Type.MISS;
    }
    static BlockPos groundFeet(ServerPlayerEntity bot) {
        return bot.getBlockPos().withY(groundHeight(bot.getY(),bot.isOnGround()));
    }
    static int groundHeight(double y,boolean grounded) {
        return grounded && Math.abs(y-Math.rint(y))<FOOT_CONTACT?(int)Math.rint(y):MathHelper.floor(y);
    }
    static Box groundContactBody(Box body) {
        double dy=Math.rint(body.minY)-body.minY;
        return (Math.abs(dy)<FOOT_CONTACT?body.offset(0,dy,0):body).contract(1.0e-7);
    }
    static boolean verifiedGround(ServerPlayerEntity bot,BlockPos anchor) {
        var world=bot.getServerWorld();
        return bot.isOnGround() && groundStance(cell(groundFeet(bot)),cell(anchor))
            && world.isSpaceEmpty(bot,groundContactBody(bot.getBoundingBox()))
            && currentFooting(bot.getBoundingBox(),p->loaded(world,p) && LandAuthority.mayTraverse(bot,p),p->{
                if(!loaded(world,p) || !world.getFluidState(p).isEmpty()) return List.of();
                var state=world.getBlockState(p);
                if(treeSupport(state) || state.getBlock() instanceof FallingBlock || state.isOf(Blocks.MAGMA_BLOCK)) return List.of();
                return state.getCollisionShape(world,p).getBoundingBoxes();
            });
    }
    static List<CellPos> interactionStances(CellPos origin,CellPos target,double eyeHeight) {
        Set<CellPos> candidates=new LinkedHashSet<>();
        // The whole eye-reach disk includes diagonals and standing below overhead logs.
        for(int y=origin.y()+LOW+1;y<=origin.y()+HIGH-1;y++)
            for(int dx=-4;dx<=4;dx++) for(int dz=-4;dz<=4;dz++) {
                CellPos p=new CellPos(target.x()+dx,y,target.z()+dz);
                double dy=y+eyeHeight-target.y()-0.5;
                if(Math.abs(p.x()-origin.x())<=R-1 && Math.abs(p.z()-origin.z())<=R-1
                        && dx*dx+dz*dz+dy*dy<=16) candidates.add(p);
            }
        return List.copyOf(candidates);
    }
    private BlockSnapshot.Cell sample(BlockPos p) {
        if(!allowed(p)) return BlockSnapshot.Cell.DENIED;
        var state=world.getBlockState(p);
        if(!world.getFluidState(p).isEmpty() || state.isOf(Blocks.MAGMA_BLOCK) || state.isOf(Blocks.CACTUS) || state.isOf(Blocks.FIRE) || state.isOf(Blocks.CAMPFIRE)) return BlockSnapshot.Cell.DENIED;
        List<BlockSnapshot.Surface> surfaces=(groundAnchor!=null && treeSupport(state)?List.<Box>of():state.getCollisionShape(world,p).getBoundingBoxes()).stream()
            .map(b->new BlockSnapshot.Surface(b.minX,b.maxX,b.maxY,b.minZ,b.maxZ)).toList();
        boolean pass=state.getCollisionShape(world,p).isEmpty();
        double clear=clearable(p,state)?Math.max(1,1d/Math.max(0.0001,state.calcBlockBreakingDelta(bot,world,p))):Double.POSITIVE_INFINITY;
        return new BlockSnapshot.Cell(pass,clear,surfaces,groundAnchor==null && state.isAir() && IndependentAutonomy.mayHarvest(bot,p));
    }
    private boolean allowed(BlockPos p) {
        return (groundAnchor==null || groundStance(new CellPos(p.getX(),groundAnchor.getY(),p.getZ()),cell(groundAnchor)))
            && loaded(world,p) && gate.test(p) && LandAuthority.mayTraverse(bot,p);
    }
    private boolean approachClear(BlockPos p) {
        return approachClearance(bodyClear(p),groundAnchor!=null && pickupBox==null,sample(p).clearance());
    }
    static boolean approachClearance(boolean bodyClear,boolean treeApproach,double clearance) {
        return bodyClear || treeApproach && Double.isFinite(clearance);
    }
    private boolean clearable(BlockPos p,BlockState state) {
        return allowed(p) && soft(state) && IndependentAutonomy.mayHarvest(bot,p) && world.canPlayerModifyAt(bot,p);
    }
    private boolean bodyClear(BlockPos p) { return allowed(p) && world.getFluidState(p).isEmpty() && world.getBlockState(p).getCollisionShape(world,p).isEmpty(); }
    static boolean soft(BlockState s) { return s.isIn(BlockTags.LEAVES) && s.contains(LeavesBlock.PERSISTENT) && !s.get(LeavesBlock.PERSISTENT) || s.isOf(Blocks.GRASS) || s.isOf(Blocks.TALL_GRASS) || s.isOf(Blocks.FERN) || s.isOf(Blocks.SNOW); }
    private boolean clear(BlockPos p,SurvivalRuntime runtime,long now) {
        var state=world.getBlockState(p);
        if(!clearable(p,state) || !reachable(bot,p)) return false;
        if(!p.equals(breaking)) { breaking=p;dig=0; }
        if(lastAction==now || !runtime.budget.action(bot.getUuid())) return true;
        lastAction=now;float delta=state.calcBlockBreakingDelta(bot,world,p);if(delta<=0) return false;dig+=delta;
        bot.swingHand(Hand.MAIN_HAND,true);
        if(dig>=1) { if(!bot.interactionManager.tryBreakBlock(p)) return false;breaking=null;dig=0; }
        return true;
    }
    private boolean liveFooting(double x,double y,double z) {
        return liveFooting(x,y,z,this::supportSurfaces);
    }
    private List<Box> supportSurfaces(BlockPos p) {
        if(!allowed(p) || !world.getFluidState(p).isEmpty()) return List.of();
        var state=world.getBlockState(p);
        if(state.getBlock() instanceof FallingBlock || state.isOf(Blocks.MAGMA_BLOCK) || groundAnchor!=null && treeSupport(state)) return List.of();
        return state.getCollisionShape(world,p).getBoundingBoxes();
    }
    static boolean liveFooting(double x,double y,double z,Function<BlockPos,List<Box>> surfaces) {
        return BlockSnapshot.supportedCorners(x,z,(cx,cz)->{
            // Search the whole contact tolerance: y-0.001 alone selects air just above an integer top.
            for(int by=MathHelper.floor(y-FOOT_CONTACT);by<=MathHelper.floor(y+FOOT_CONTACT);by++) {
                var p=BlockPos.ofFloored(cx,by,cz);
                for(var b:surfaces.apply(p)) if(cx>=p.getX()+b.minX && cx<=p.getX()+b.maxX
                        && cz>=p.getZ()+b.minZ && cz<=p.getZ()+b.maxZ && Math.abs(y-p.getY()-b.maxY)<FOOT_CONTACT) return true;
            }
            return false;
        })>=3;
    }
    private boolean currentFooting() {
        return currentFooting(bot.getBoundingBox(),this::allowed,this::supportSurfaces);
    }
    static boolean currentFooting(Box body,Predicate<BlockPos> allowed,Function<BlockPos,List<Box>> surfaces) {
        int minX=MathHelper.floor(body.minX+1.0e-7),maxX=MathHelper.floor(body.maxX-1.0e-7);
        int minZ=MathHelper.floor(body.minZ+1.0e-7),maxZ=MathHelper.floor(body.maxZ-1.0e-7);
        // Contact at one edge does not authorize the rest of the body's occupied columns.
        for(int x=minX;x<=maxX;x++) for(int z=minZ;z<=maxZ;z++) {
            var feet=BlockPos.ofFloored(x,body.minY,z);
            if(!allowed.test(feet) || !allowed.test(feet.up())) return false;
        }
        // Vanilla contact can hold a grounded actor over an edge with fewer than three corners.
        // Landing and swept support retain the stricter liveFooting check.
        for(int x=minX;x<=maxX;x++) for(int z=minZ;z<=maxZ;z++)
            for(int y=MathHelper.floor(body.minY-FOOT_CONTACT);y<=MathHelper.floor(body.minY+FOOT_CONTACT);y++) {
                var p=new BlockPos(x,y,z);
                if(!allowed.test(p)) continue;
                for(var b:surfaces.apply(p)) if(Math.abs(body.minY-p.getY()-b.maxY)<FOOT_CONTACT
                        && body.maxX>p.getX()+b.minX+1.0e-7 && body.minX<p.getX()+b.maxX-1.0e-7
                        && body.maxZ>p.getZ()+b.minZ+1.0e-7 && body.minZ<p.getZ()+b.maxZ-1.0e-7) return true;
            }
        return false;
    }
    static boolean loaded(ServerWorld world,BlockPos p) { return WalkTerrain.loaded(world,p); }
    static boolean loadedBetween(ServerWorld world,BlockPos a,BlockPos b) {
        for(int x=Math.min(a.getX(),b.getX())>>4;x<=Math.max(a.getX(),b.getX())>>4;x++)
            for(int z=Math.min(a.getZ(),b.getZ())>>4;z<=Math.max(a.getZ(),b.getZ())>>4;z++) if(!world.getChunkManager().isChunkLoaded(x,z)) return false;
        return true;
    }
    static boolean reachable(ServerPlayerEntity bot,BlockPos p) {
        var w=bot.getServerWorld();
        if(!loaded(w,p) || !loadedBetween(w,bot.getBlockPos(),p) || bot.getEyePos().squaredDistanceTo(Vec3d.ofCenter(p))>16) return false;
        var hit=w.raycast(new RaycastContext(bot.getEyePos(),Vec3d.ofCenter(p),RaycastContext.ShapeType.OUTLINE,RaycastContext.FluidHandling.NONE,bot));
        return hit.getType()==HitResult.Type.BLOCK && hit.getBlockPos().equals(p);
    }
}
