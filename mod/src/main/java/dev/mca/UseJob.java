package dev.mca;

import net.minecraft.server.level.ServerPlayer;

/** Holds right click until the item use finishes (eating, drinking, drawing a bow). */
public final class UseJob implements Job {
    private int ticks;

    public String kind() { return "use"; }

    public String describe() { return "using item (" + ticks + " ticks)"; }

    public Outcome tick(Bot bot, ServerPlayer p) {
        ticks++;
        if (!p.isUsingItem()) return new Outcome(true, "finished");
        if (ticks > 100) { p.releaseUsingItem(); return new Outcome(true, "released after 100 ticks"); }
        return null;
    }

    public void cancel(Bot bot, ServerPlayer p) { if (p.isUsingItem()) p.releaseUsingItem(); }
}
