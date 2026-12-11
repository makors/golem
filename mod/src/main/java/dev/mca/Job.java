package dev.mca;

import net.minecraft.server.level.ServerPlayer;

/** A multi-tick motor action (walking, mining, eating). One at a time per bot. */
public interface Job {
    record Outcome(boolean ok, String reason) {}

    String kind();

    String describe();

    /** Called every tick. Return null while running, an Outcome when finished. */
    Outcome tick(Bot bot, ServerPlayer p);

    default void cancel(Bot bot, ServerPlayer p) {}
}
