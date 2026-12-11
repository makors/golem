package dev.mca.client;

import dev.mca.Bot;
import dev.mca.Job;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;

/** Holds right click until the item use finishes (eating, drinking); releases after 100 ticks (bows). */
final class ClientUseJob implements Job {
    private int ticks;

    public String kind() { return "use"; }

    public String describe() { return "using item (" + ticks + " ticks)"; }

    public Outcome tick(Bot b, Player p) {
        ClientBot bot = (ClientBot) b;
        ticks++;
        if (!p.isUsingItem()) { bot.holdUse = false; return new Outcome(true, "finished"); }
        if (ticks > 100) { cancel(b, p); return new Outcome(true, "released after 100 ticks"); }
        return null;
    }

    public void cancel(Bot b, Player p) {
        ((ClientBot) b).holdUse = false;
        var gm = Minecraft.getInstance().gameMode;
        if (gm != null && p.isUsingItem()) gm.releaseUsingItem(p);
    }
}
