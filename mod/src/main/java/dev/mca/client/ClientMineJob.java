package dev.mca.client;

import dev.mca.Bot;
import dev.mca.Job;
import dev.mca.Observe;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Holds left click on a block until it breaks: the vanilla start/continue destroy calls, crosshair on the block. */
final class ClientMineJob implements Job {
    private final BlockPos pos;
    private boolean started;
    private int ticks;
    private String blockName;

    ClientMineJob(BlockPos pos) { this.pos = pos; }

    public String kind() { return "mine"; }

    public String describe() {
        var gm = Minecraft.getInstance().gameMode;
        int stage = gm == null ? -1 : gm.getDestroyStage();
        return "mining " + blockName + " at " + pos.toShortString() + (stage >= 0 ? " (" + stage * 10 + "%)" : "");
    }

    public Outcome tick(Bot b, Player pl) {
        ClientBot bot = (ClientBot) b;
        Minecraft mc = bot.mc;
        BlockState s = mc.level.getBlockState(pos);
        if (blockName == null) blockName = Observe.blockName(s);
        if (s.isAir()) return new Outcome(true, started ? "broke " + blockName : "block is gone");
        if (!pl.isWithinBlockInteractionRange(pos, 0)) return new Outcome(false, "out of reach");
        HitResult h = bot.aim(Vec3.atCenterOf(pos));
        if (!(h instanceof BlockHitResult bh) || h.getType() != HitResult.Type.BLOCK || !bh.getBlockPos().equals(pos)) {
            return new Outcome(false, "line of sight blocked: the crosshair is on " + ClientBot.describeHit(mc, h));
        }
        if (!started) { mc.gameMode.startDestroyBlock(pos, bh.getDirection()); started = true; }
        else mc.gameMode.continueDestroyBlock(pos, bh.getDirection());
        pl.swing(InteractionHand.MAIN_HAND);
        if (++ticks > 1200) return new Outcome(false, "took over 60 s; use a better tool");
        return null;
    }

    public void cancel(Bot b, Player p) {
        var gm = Minecraft.getInstance().gameMode;
        if (gm != null && gm.isDestroying()) gm.stopDestroyBlock();
    }
}
