package dev.mca;

import carpet.helpers.EntityPlayerActionPack;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/** Follows an A* path by steering the fake player's real movement input (no teleporting). */
public final class PathJob implements Job {
    final BlockPos goal;
    final double range;
    Pathfinder.Goal done;
    List<BlockPos> path;
    boolean reached;
    private int index = 1;
    private int ticks, sinceProgress, replans;
    private double bestDist = Double.MAX_VALUE;

    private PathJob(BlockPos goal, double range) { this.goal = goal; this.range = range; }

    public static PathJob create(ServerPlayer p, BlockPos goal, double range) {
        PathJob j = new PathJob(goal, range);
        j.done = feet -> Math.sqrt(feet.distSqr(goal)) <= range;
        j.plan(p);
        return j;
    }

    /** Walk until the block is within reach (4 blocks from the eyes, to keep a margin) and visible. */
    public static PathJob createNear(ServerPlayer p, BlockPos block) {
        PathJob j = new PathJob(block, 0);
        j.done = Pathfinder.nearBlock(p.level(), block, Math.min(4.0, p.blockInteractionRange()));
        j.plan(p);
        return j;
    }

    private void plan(ServerPlayer p) {
        Pathfinder.Result r = Pathfinder.find(p.level(), start(p), goal, done, 6000);
        path = r.path();
        reached = r.reached();
        index = path.size() > 1 ? 1 : path.size();
        bestDist = Double.MAX_VALUE;
        sinceProgress = 0;
    }

    private static BlockPos start(ServerPlayer p) {
        BlockPos b = p.blockPosition();
        if (!Pathfinder.standable(p.level(), b) && Pathfinder.standable(p.level(), b.above())) return b.above();
        return b;
    }

    public String kind() { return "walk"; }

    public String describe() { return "walking to " + goal.toShortString() + " (step " + index + "/" + path.size() + ")"; }

    public Outcome tick(Bot bot, ServerPlayer p) {
        ticks++;
        EntityPlayerActionPack ap = bot.pack(p);
        if (p.onGround() && done.reached(p.blockPosition())) return new Outcome(true, "arrived");
        if (index >= path.size()) {
            if (reached) return new Outcome(true, "arrived");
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
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        ap.look(yaw, 0);
        ap.setForward(1);
        ap.setStrafing(0);
        boolean inWater = p.isInWater();
        if (inWater && dy >= -0.3) ap.start(EntityPlayerActionPack.ActionType.JUMP, EntityPlayerActionPack.Action.once());
        else if (p.onGround() && ((dy > 0.5 && horiz < 1.6) || (p.horizontalCollision && dy > -0.5))) {
            ap.start(EntityPlayerActionPack.ActionType.JUMP, EntityPlayerActionPack.Action.once());
        }
        double d = horiz + Math.abs(dy);
        if (d < bestDist - 0.05) { bestDist = d; sinceProgress = 0; } else sinceProgress++;
        if (sinceProgress > 40) {
            if (++replans > 4) return new Outcome(false, "stuck near " + p.blockPosition().toShortString() + " (blocked; try mining or another route)");
            plan(p);
        }
        if (ticks > 40 * 20 + path.size() * 30) return new Outcome(false, "timed out");
        return null;
    }

    public void cancel(Bot bot, ServerPlayer p) { bot.pack(p).stopMovement(); }
}
