package dev.mca;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import net.minecraft.world.entity.player.Player;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Writes what happened to agent-logs/ in the server folder, so a person coming back can read it:
 * events.jsonl (everything) and progress.log (one readable line per thing that matters).
 */
public final class Progress {
    static Path DIR = Paths.get(McaMod.env("MCA_LOG_DIR", "agent-logs"));
    static final Gson GSON = new Gson();
    static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    /** Game time source for the "[day N HH:MM]" stamp (the server's or the client's world). */
    static java.util.function.LongSupplier dayTime = () -> -1;

    public static void init(java.util.function.LongSupplier time) {
        dayTime = time;
        try { Files.createDirectories(DIR); } catch (IOException ignored) {}
    }

    static synchronized void append(String file, String line) {
        try {
            Files.writeString(DIR.resolve(file), line + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ignored) {}
    }

    static String gameClock() {
        long t = dayTime.getAsLong();
        if (t < 0) return "";
        long day = t / 24000 + 1;
        long tod = (t + 6000) % 24000;
        return String.format("day %d %02d:%02d", day, tod / 1000, (tod % 1000) * 60 / 1000);
    }

    public static void onEvent(JsonObject e) {
        append("events.jsonl", GSON.toJson(e));
        String type = e.get("type").getAsString();
        String line = switch (type) {
            case "script_started" -> "script " + str(e, "script") + " started";
            case "script_end" -> "script " + str(e, "script") + " ended: " + str(e, "reason") + (str(e, "message").isEmpty() ? "" : " (" + str(e, "message") + ")");
            case "died" -> "DIED: " + str(e, "message") + " at " + str(e, "x") + " " + str(e, "y") + " " + str(e, "z");
            case "respawned" -> "respawned";
            case "spawned" -> "spawned " + str(e, "name");
            case "control" -> "control -> " + str(e, "owner") + " (" + str(e, "why") + ")";
            case "low_health" -> "low health: " + str(e, "health");
            case "chat" -> (e.has("direct") ? "whisper from " : "chat from ") + str(e, "from") + ": " + str(e, "text");
            case "drowning" -> "out of air, drowning (health " + str(e, "health") + ")";
            case "report" -> "report from " + str(e, "script") + ": " + str(e, "kind") + " " + str(e, "message");
            case "note" -> "NOTE: " + str(e, "message");
            case "status" -> "status: " + str(e, "message");
            case "tool_broke" -> "tool broke: " + str(e, "item");
            case "connected" -> "client joined " + str(e, "server");
            case "disconnected" -> "client lost the server " + str(e, "server");
            default -> null;
        };
        if (line != null) append("progress.log", LocalDateTime.now().format(TS) + " [" + gameClock() + "] " + line);
    }

    static String str(JsonObject e, String k) { return e.has(k) && !e.get(k).isJsonNull() ? e.get(k).getAsString() : ""; }

    /** A status line every few minutes so the log shows the agent was alive and where. */
    public static void status(Bot bot, Player p) {
        JsonObject inv = Observe.inventory(p).getAsJsonObject("items");
        StringBuilder items = new StringBuilder();
        int n = 0;
        for (var en : inv.entrySet()) { if (n++ >= 12) { items.append(" ..."); break; } items.append(en.getKey()).append(' ').append(en.getValue().getAsInt()).append(", "); }
        JsonObject e = new JsonObject();
        e.addProperty("message", String.format("at %d %d %d, health %.0f, food %d, owner %s, items: %s",
                p.blockPosition().getX(), p.blockPosition().getY(), p.blockPosition().getZ(), p.getHealth(),
                p.getFoodData().getFoodLevel(), bot.owner.name().toLowerCase(), items));
        bot.events.emit("status", e);
    }
}
