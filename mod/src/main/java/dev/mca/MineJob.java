package dev.mca;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Server-side (fake player) mining. Holds left click on a block until it breaks, at real mining speed for the held tool. */
public final class MineJob implements Job {
    private final BlockPos pos;
    private float progress;
    private int ticks;
    private String blockName;

    public MineJob(BlockPos pos) { this.pos = pos; }

    public String kind() { return "mine"; }

    public String describe() { return "mining " + blockName + " at " + pos.toShortString() + " (" + Math.round(progress * 100) + "%)"; }

    public Outcome tick(Bot b, Player pl) {
        FakeBot bot = (FakeBot) b;
        ServerPlayer p = (ServerPlayer) pl;
        ServerLevel level = p.level();
        BlockState s = level.getBlockState(pos);
        if (blockName == null) blockName = Observe.blockName(s);
        if (s.isAir()) return new Outcome(true, "block is gone");
        if (!p.isWithinBlockInteractionRange(pos, 0)) return new Outcome(false, "out of reach");
        Vec3 c = Vec3.atCenterOf(pos);
        BlockHitResult hit = level.clip(new ClipContext(p.getEyePosition(), c, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        if (hit.getType() == HitResult.Type.BLOCK && !hit.getBlockPos().equals(pos)) {
            return new Outcome(false, "line of sight blocked by " + Observe.blockName(level.getBlockState(hit.getBlockPos())) + " at " + hit.getBlockPos().toShortString());
        }
        bot.pack(p).lookAt(c);
        float step = s.getDestroyProgress(p, level, pos);
        if (step <= 0) return new Outcome(false, blockName + " cannot be broken");
        progress += step;
        ticks++;
        if (ticks % 4 == 1) p.swing(InteractionHand.MAIN_HAND, true);
        if (progress >= 1f) {
            level.destroyBlockProgress(p.getId(), pos, -1);
            boolean ok = p.gameMode.destroyBlock(pos);
            return ok ? new Outcome(true, "broke " + blockName) : new Outcome(false, "the server refused to break " + blockName);
        }
        level.destroyBlockProgress(p.getId(), pos, (int) (progress * 10));
        if (ticks > 1200) return new Outcome(false, "took over 60 s; use a better tool");
        return null;
    }

    public void cancel(Bot bot, Player p) { ((ServerPlayer) p).level().destroyBlockProgress(p.getId(), pos, -1); }
}
