package dev.mca;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Follows an A* path by steering the body's movement keys and view (no teleporting). */
public final class PathJob implements Job {
    final BlockPos goal;
    final double range;
    Pathfinder.Goal done;
    List<BlockPos> path;
    boolean reached;
    private int index = 1;
    private int ticks, sinceProgress, replans;
    private double bestDist = Double.MAX_VALUE;
    private BlockPos opened;   // a door or gate this walk opened, closed again once through
    private int useCooldown;
    // Remember blocked transitions only for this walk. The target can still be approached from another side.
    private final Set<Pathfinder.Edge> blocked = new HashSet<>();

    private PathJob(BlockPos goal, double range) { this.goal = goal; this.range = range; }

    public static PathJob create(Player p, BlockPos goal, double range) {
        PathJob j = new PathJob(goal, range);
        j.done = feet -> Math.sqrt(feet.distSqr(goal)) <= range;
        j.plan(p);
        return j;
    }

    /** Walk until the block is within reach (4 blocks from the eyes, to keep a margin) and visible. */
    public static PathJob createNear(Player p, BlockPos block) {
        PathJob j = new PathJob(block, 0);
        j.done = Pathfinder.nearBlock(p.level(), block, Math.min(4.0, p.blockInteractionRange()));
        j.plan(p);
        return j;
    }

    private void plan(Player p) {
        Pathfinder.Result r = Pathfinder.find(p.level(), start(p), goal, done, 6000, blocked);
        path = r.path();
        reached = r.reached();
        index = path.size() > 1 ? 1 : path.size();
        bestDist = Double.MAX_VALUE;
        sinceProgress = 0;
    }

    private static BlockPos start(Player p) {
        BlockPos b = p.blockPosition();
        if (!Pathfinder.standable(p.level(), b) && Pathfinder.standable(p.level(), b.above())) return b.above();
        return b;
    }

    public String kind() { return "walk"; }

    public String describe() { return "walking to " + goal.toShortString() + " (step " + index + "/" + path.size() + ")"; }

    public Outcome tick(Bot bot, Player p) {
        Outcome o = step(bot, p);
        if (o != null) {
            bot.sneak(false);
            if (opened != null && Pathfinder.openable(p.level().getBlockState(opened)) && !Pathfinder.closedOpenable(p.level().getBlockState(opened))
                    && !p.blockPosition().equals(opened) && !p.blockPosition().equals(opened.below())
                    && p.getEyePosition().distanceTo(Vec3.atCenterOf(opened)) < 4) {
                try { bot.useOn(opened.getX(), opened.getY(), opened.getZ()); } catch (RuntimeException ignored) {}
            }
        }
        return o;
    }

    /**
     * True if a block next to the feet (diagonals too) has no floor within 4 blocks: a cliff or ravine edge.
     * The planned path never drops more than 3, but walking momentum and cut corners can carry the player over.
     */
    static boolean nearCliff(net.minecraft.world.level.Level level, BlockPos feet) {
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            if (dx == 0 && dz == 0) continue;
            BlockPos side = feet.offset(dx, 0, dz);
            if (!Pathfinder.passable(level, side) || !Pathfinder.passable(level, side.above())) continue;
            boolean floor = false;
            for (int k = 1; k <= 4 && !floor; k++) {
                BlockPos b = side.below(k);
                floor = Pathfinder.water(level, b) || !level.getBlockState(b).getCollisionShape(level, b).isEmpty();
            }
            if (!floor) return true;
        }
        return false;
    }

    private Outcome step(Bot bot, Player p) {
        ticks++;
        if (p.onGround() && done.reached(p.blockPosition())) return new Outcome(true, "arrived");
        if (index >= path.size()) {
            if (reached) return p.onGround() || p.isInWater() ? new Outcome(true, "arrived") : null; // still falling
            String why = range < 1.5 ? Pathfinder.whyNotStandable(p.level(), goal) : null;
            return new Outcome(false, "no path to " + goal.toShortString() + "; stopped at the closest reachable spot" + (why != null ? " (" + why + ")" : ""));
        }
        BlockPos node = path.get(index);
        Vec3 target = Vec3.atBottomCenterOf(node);
        double dx = target.x - p.getX(), dz = target.z - p.getZ();
        double horiz = Math.sqrt(dx * dx + dz * dz);
        double dy = node.getY() - p.getY();
        if (horiz < 0.35 && dy > -1.5 && dy < 0.6) {
            index++;
            bestDist = Double.MAX_VALUE;
            sinceProgress = 0;
            return null;
        }
        if (Math.abs(dy) > 3.5) { // fell off or got knocked away
            if (++replans > 5) return new Outcome(false, "kept losing the path");
            plan(p);
            return null;
        }
        if (useCooldown > 0) useCooldown--;
        // open a closed door or gate on the path; close it again behind us so mobs stay out
        if (useCooldown == 0 && horiz < 2.5) {
            for (BlockPos b : new BlockPos[]{node, node.above()}) {
                if (Pathfinder.closedOpenable(p.level().getBlockState(b))) {
                    bot.sneak(false);
                    try { bot.useOn(b.getX(), b.getY(), b.getZ()); opened = b; } catch (RuntimeException ignored) {}
                    useCooldown = 10;
                    return null;
                }
            }
        }
        if (opened != null && useCooldown == 0) {
            var st = p.level().getBlockState(opened);
            boolean through = Vec3.atBottomCenterOf(opened).distanceTo(p.position()) > 1.6 && !p.blockPosition().equals(opened) && !p.blockPosition().equals(opened.below());
            if (!Pathfinder.openable(st)) opened = null;
            else if (through && !Pathfinder.closedOpenable(st) && p.getEyePosition().distanceTo(Vec3.atCenterOf(opened)) < 4) {
                try { bot.useOn(opened.getX(), opened.getY(), opened.getZ()); } catch (RuntimeException ignored) {}
                opened = null; useCooldown = 6;
                return null;
            }
        }
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        bot.look(yaw, 0);
        bot.setMove(1, 0);
        // sneak along cliff edges (sneaking never walks off a ledge), except on a planned step down
        bot.sneak(p.onGround() && dy > -0.5 && nearCliff(p.level(), p.blockPosition()));
        boolean inWater = p.isInWater();
        if (inWater && dy >= -0.3) bot.jumpOnce();
        else if (p.onGround() && ((dy > 0.5 && horiz < 1.6) || (p.horizontalCollision && dy > -0.5))) bot.jumpOnce();
        double d = horiz + Math.abs(dy);
        if (d < bestDist - 0.05) { bestDist = d; sinceProgress = 0; } else sinceProgress++;
        if (sinceProgress > 40) {
            if (index > 0) blocked.add(new Pathfinder.Edge(path.get(index - 1), node));
            if (++replans > 4) return new Outcome(false, "stuck near " + p.blockPosition().toShortString() + " (blocked; try mining or another route)");
            plan(p);
        }
        if (ticks > 40 * 20 + path.size() * 30) return new Outcome(false, "timed out");
        return null;
    }

    public void cancel(Bot bot, Player p) { bot.setMove(0, 0); bot.sneak(false); }
}
