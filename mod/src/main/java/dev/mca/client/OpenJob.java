package dev.mca.client;

import dev.mca.Bot;
import dev.mca.Job;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;

/** Waits for the server to open the container screen after a right click. */
final class OpenJob implements Job {
    private final BlockPos pos;
    private final String block;
    private int ticks;

    OpenJob(BlockPos pos, String block) { this.pos = pos; this.block = block; }

    public String kind() { return "open"; }

    public String describe() { return "opening " + block + " at " + pos.toShortString(); }

    public Outcome tick(Bot b, Player p) {
        LocalPlayer lp = (LocalPlayer) p;
        if (lp.containerMenu != lp.inventoryMenu) return new Outcome(true, "opened " + block, b.containerView());
        if (++ticks > 40) return new Outcome(false, block + " did not open (a chest needs air above it; is it a container?)");
        return null;
    }
}
