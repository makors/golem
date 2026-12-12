package dev.mca;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.*;

/**
 * A* over block positions for a walking player: step, jump up one block, drop up to three,
 * swim through water. It never breaks or places blocks; scripts do that.
 */
public final class Pathfinder {
    private Pathfinder() {}

    public record Edge(BlockPos from, BlockPos to) {}
    public record Result(List<BlockPos> path, boolean reached, int explored) {}

    private record Node(BlockPos pos, double g, double f, Node parent) {}

    public static boolean passable(Level level, BlockPos p) {
        BlockState s = level.getBlockState(p);
        if (dangerous(s)) return false;
        if (openable(s)) return true; // the walker opens it on the way
        return s.getCollisionShape(level, p).isEmpty();
    }

    /** A wooden door or a fence gate: a player opens it by hand (iron doors need redstone). */
    public static boolean openable(BlockState s) {
        return s.is(net.minecraft.tags.BlockTags.WOODEN_DOORS) || s.is(net.minecraft.tags.BlockTags.FENCE_GATES);
    }

    public static boolean closedOpenable(BlockState s) {
        return openable(s) && s.hasProperty(net.minecraft.world.level.block.state.properties.BlockStateProperties.OPEN)
                && !s.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.OPEN);
    }

    public static boolean dangerous(BlockState s) {
        return s.getFluidState().is(FluidTags.LAVA) || s.is(Blocks.FIRE) || s.is(Blocks.SOUL_FIRE)
                || s.is(Blocks.MAGMA_BLOCK) || s.is(Blocks.CACTUS) || s.is(Blocks.SWEET_BERRY_BUSH)
                || s.is(Blocks.POWDER_SNOW) || s.is(Blocks.CAMPFIRE) || s.is(Blocks.SOUL_CAMPFIRE)
                || s.is(Blocks.WITHER_ROSE) || s.is(Blocks.COBWEB);
    }

    public static boolean water(Level level, BlockPos p) {
        return level.getBlockState(p).getFluidState().is(FluidTags.WATER);
    }

    /** Why a player cannot stand with feet at p, or null if it can. */
    public static String whyNotStandable(Level level, BlockPos p) {
        if (!passable(level, p)) return "the feet block " + p.toShortString() + " is " + Observe.blockName(level.getBlockState(p));
        if (!passable(level, p.above())) return "the head block " + p.above().toShortString() + " is " + Observe.blockName(level.getBlockState(p.above())) + " (a player needs 2 blocks of space)";
        if (water(level, p)) return null;
        BlockState below = level.getBlockState(p.below());
        if (dangerous(below)) return "the floor " + p.below().toShortString() + " is " + Observe.blockName(below);
        var floor = below.getCollisionShape(level, p.below());
        if (floor.max(Direction.Axis.Y) > 1) return "the floor is too tall to step onto (" + Observe.blockName(below) + ")";
        if (floor.isEmpty()) return "there is no floor at " + p.below().toShortString() + " (" + Observe.blockName(below) + ")";
        return null;
    }

    /** Can a player stand with feet at p? */
    public static boolean standable(Level level, BlockPos p) {
        if (!passable(level, p) || !passable(level, p.above())) return false;
        if (water(level, p)) return true; // swimming
        BlockState below = level.getBlockState(p.below());
        if (dangerous(below)) return false;
        // A fence or wall rises into the feet cell. A normal jump cannot clear it.
        var floor = below.getCollisionShape(level, p.below());
        return !floor.isEmpty() && floor.max(Direction.Axis.Y) <= 1;
    }

    public interface Goal { boolean reached(BlockPos feet); }

    public static Result find(Level level, BlockPos start, BlockPos goal, double range, int maxNodes) {
        return find(level, start, goal, feet -> Math.sqrt(feet.distSqr(goal)) <= range, maxNodes, Set.of());
    }

    /** Goal: standing at feet, the eyes are within reach of the block and see it. */
    public static Goal nearBlock(Level level, BlockPos block, double reach) {
        return feet -> {
            net.minecraft.world.phys.Vec3 eye = new net.minecraft.world.phys.Vec3(feet.getX() + 0.5, feet.getY() + 1.62, feet.getZ() + 0.5);
            if (new net.minecraft.world.phys.AABB(block).distanceToSqr(eye) >= reach * reach) return false;
            var hit = level.clip(new net.minecraft.world.level.ClipContext(eye, net.minecraft.world.phys.Vec3.atCenterOf(block),
                    net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE,
                    net.minecraft.world.phys.shapes.CollisionContext.empty()));
            return hit.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK || hit.getBlockPos().equals(block);
        };
    }

    public static Result find(Level level, BlockPos start, BlockPos goal, Goal done, int maxNodes, Set<Edge> blocked) {
        PriorityQueue<Node> open = new PriorityQueue<>(Comparator.comparingDouble(Node::f));
        Map<BlockPos, Double> best = new HashMap<>();
        Node startNode = new Node(start, 0, h(start, goal), null);
        open.add(startNode);
        best.put(start, 0.0);
        Node closest = startNode;
        double closestH = h(start, goal);
        int explored = 0;
        while (!open.isEmpty() && explored < maxNodes) {
            Node n = open.poll();
            if (n.g > best.getOrDefault(n.pos, Double.MAX_VALUE)) continue;
            explored++;
            double hn = h(n.pos, goal);
            if (hn < closestH) { closestH = hn; closest = n; }
            if (done.reached(n.pos)) return new Result(unwind(n), true, explored);
            for (Direction d : Direction.Plane.HORIZONTAL) {
                BlockPos side = n.pos.relative(d);
                // same level
                if (standable(level, side)) { push(open, best, blocked, n, side, water(level, side) ? 3 : 1, goal); continue; }
                // jump up one (needs headroom above current position)
                BlockPos up = side.above();
                if (passable(level, n.pos.above(2)) && standable(level, up) && !water(level, n.pos)) {
                    push(open, best, blocked, n, up, 2, goal); continue;
                } else if (water(level, n.pos) && standable(level, up)) {
                    push(open, best, blocked, n, up, 2, goal); continue;
                }
                // drop down up to 3
                if (passable(level, side) && passable(level, side.above())) {
                    for (int k = 1; k <= 3; k++) {
                        BlockPos down = side.below(k);
                        if (!passable(level, down.above())) break;
                        if (standable(level, down)) { push(open, best, blocked, n, down, 1 + k * 0.5, goal); break; }
                        if (!passable(level, down)) break;
                    }
                }
            }
            // swim straight up
            if (water(level, n.pos) && standable(level, n.pos.above())) push(open, best, blocked, n, n.pos.above(), 1.5, goal);
        }
        return new Result(unwind(closest), false, explored);
    }

    private static void push(PriorityQueue<Node> open, Map<BlockPos, Double> best, Set<Edge> blocked, Node from, BlockPos to, double cost, BlockPos goal) {
        if (!blocked.isEmpty() && blocked.contains(new Edge(from.pos, to))) return;
        double g = from.g + cost;
        if (g < best.getOrDefault(to, Double.MAX_VALUE)) {
            best.put(to, g);
            open.add(new Node(to, g, g + h(to, goal), from));
        }
    }

    private static double h(BlockPos a, BlockPos b) {
        return Math.abs(a.getX() - b.getX()) + Math.abs(a.getY() - b.getY()) + Math.abs(a.getZ() - b.getZ());
    }

    private static List<BlockPos> unwind(Node n) {
        LinkedList<BlockPos> out = new LinkedList<>();
        for (Node c = n; c != null; c = c.parent) out.addFirst(c.pos);
        return out;
    }
}
