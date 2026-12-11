package dev.mca;

import com.google.gson.JsonObject;
import net.minecraft.world.entity.player.Player;

/** A multi-tick motor action (walking, mining, eating, crafting). One at a time per body. */
public interface Job {
    record Outcome(boolean ok, String reason, JsonObject data) {
        public Outcome(boolean ok, String reason) { this(ok, reason, null); }
    }

    String kind();

    String describe();

    /** Called every tick. Return null while running, an Outcome when finished. */
    Outcome tick(Bot bot, Player p);

    default void cancel(Bot bot, Player p) {}
}
