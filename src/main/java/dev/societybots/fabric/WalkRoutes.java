package dev.societybots.fabric;

import dev.societybots.core.Routes;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;

/** Loaded-world walk search shared by normal legs, scout admission and ridge recovery. */
final class WalkRoutes {
    private static final int OFFERS = 1024;
    private WalkRoutes() {}

    static Routes search(BlockPos from, Set<Routes.Pos> goals, int radius,
                         Predicate<BlockPos> loaded, Predicate<BlockPos> supported,
                         BiPredicate<BlockPos, BlockPos> stepClear) {
        return new Routes(new Routes.View() {
            public boolean loaded(Routes.Pos pos) { return loaded.test(block(pos)); }
            public boolean permitted(Routes.Node node) {
                BlockPos pos = block(node.pos());
                return Math.abs((long)pos.getX() - from.getX()) <= radius
                    && Math.abs((long)pos.getY() - from.getY()) <= radius
                    && Math.abs((long)pos.getZ() - from.getZ()) <= radius
                    && supported.test(pos);
            }
            public List<Routes.Arc> observedEdges(Routes.Node node) {
                List<Routes.Arc> edges = new ArrayList<>();
                BlockPos at = block(node.pos());
                for (Direction direction : Direction.Type.HORIZONTAL) {
                    for (int dy : new int[]{0, 1, -1}) {
                        BlockPos to = at.offset(direction).up(dy);
                        if (loaded.test(to) && supported.test(to) && stepClear.test(at, to))
                            edges.add(new Routes.Arc(node(to), dy == 0 ? 1 : 2));
                    }
                }
                return edges;
            }
        }, node(from), goals, OFFERS);
    }

    /** At most 1024 queued offers plus one empty poll; SEARCHING is never accepted. */
    static boolean finish(Routes route) {
        if (route == null) return false;
        for (int polls = 0; polls <= OFFERS; polls += 256) {
            Routes.State state = route.step(256);
            if (state != Routes.State.SEARCHING) return state == Routes.State.FOUND;
        }
        return false;
    }

    /** Prefer an adjacent supported ridge, and prove the whole backup path before moving. */
    static Routes ridge(BlockPos from, int rotation, Predicate<BlockPos> supported,
                        BiFunction<BlockPos, Set<Routes.Pos>, Routes> planner) {
        if (!supported.test(from)) return null;
        List<Direction> headings = List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST);
        for (int distance : new int[]{1, 2}) {
            for (int i = 0; i < 4; i++) {
                Direction direction = headings.get(Math.floorMod(i + rotation, 4));
                for (int dy : new int[]{0, 1, -1}) {
                    BlockPos to = from.offset(direction, distance).up(dy);
                    if (!supported.test(to)) continue;
                    Routes route = planner.apply(from, Set.of(node(to).pos()));
                    if (finish(route) && route.path().size() > 1) return route;
                }
            }
        }
        return null;
    }

    private static Routes.Node node(BlockPos pos) {
        return new Routes.Node(new Routes.Pos(pos.getX(), pos.getY(), pos.getZ()), Routes.Mode.WALK);
    }
    private static BlockPos block(Routes.Pos pos) { return new BlockPos(pos.x(), pos.y(), pos.z()); }
}
