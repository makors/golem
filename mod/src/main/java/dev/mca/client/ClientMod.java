package dev.mca.client;

import com.google.gson.JsonObject;
import dev.mca.*;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.AccessibilityOnboardingScreen;
import net.minecraft.client.player.LocalPlayer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Client side: this Minecraft client is the agent's body. Starts the local bridge (127.0.0.1:MCA_CLIENT_PORT)
 * that the MCP server talks to, joins MCA_SERVER, rejoins after a disconnect, writes the progress log and
 * saves a timelapse frame every MCA_FRAME_EVERY seconds while the world is running.
 */
public final class ClientMod implements ClientModInitializer {
    static ClientBot bot;
    static Bridge bridge;
    static final EventLog EVENTS = new EventLog();
    static long lastFrame, lastStatus, lastFrameTicks = -1;
    static volatile boolean framing;

    /** LocalPlayerMixin: hold the player while the world is frozen and not stepping. */
    public static boolean holdPlayer() {
        Minecraft mc = Minecraft.getInstance();
        return bot != null && mc.level != null && !mc.level.tickRateManager().runsNormally();
    }

    public static boolean holdingUse() { return bot != null && bot.holdUse; }

    @Override
    public void onInitializeClient() {
        if ("false".equals(McaMod.env("MCA_AGENT", "true"))) return;
        Minecraft mc = Minecraft.getInstance();
        String name = mc.getUser().getName();
        bot = new ClientBot(name, EVENTS);
        Progress.init(() -> mc.level == null ? -1 : mc.level.getDayTime());
        EVENTS.sink = Progress::onEvent;
        bridge = new Bridge(mc, EVENTS, n -> bot, name);
        bridge.raw.put("/frame", b -> {
            byte[] png = Frames.png(Bridge.i(b, "width", 640));
            if ("jpeg".equals(Bridge.s(b, "format", "png"))) return new Bridge.Raw("image/jpeg", Frames.jpeg(png, 0.85f));
            return new Bridge.Raw("image/png", png);
        });
        bridge.extra.put("/client", b -> bridge.onServer(ClientMod::info));
        try {
            bridge.start(Integer.parseInt(McaMod.env("MCA_CLIENT_PORT", "25581")));
        } catch (Exception e) {
            McaMod.LOG.error("could not start the client bridge", e);
        }
        LiveView.start();
        // Chat from other players and agents: an event for the model, and onChat for the running script.
        net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents.CHAT.register((message, signed, sender, params, at) -> {
            if (sender == null || sender.name().equals(bot.name)) return;
            if (params.chatType().is(net.minecraft.network.chat.ChatType.MSG_COMMAND_OUTGOING)) return;
            boolean direct = params.chatType().is(net.minecraft.network.chat.ChatType.MSG_COMMAND_INCOMING);
            String text = signed != null ? signed.signedContent() : message.getString();
            mc.execute(() -> bot.onChat(sender.name(), text, direct));
        });
        ClientTickEvents.END_CLIENT_TICK.register(c -> {
            try { bot.clientTick(); } catch (Throwable t) { McaMod.LOG.warn("agent tick failed", t); }
            autoConnect(c);
            periodic(c);
        });
    }

    static JsonObject info() {
        Minecraft mc = Minecraft.getInstance();
        JsonObject o = new JsonObject();
        o.addProperty("name", bot.name);
        o.addProperty("server", ClientBot.serverAddress());
        o.addProperty("connected", mc.level != null && mc.player != null);
        o.addProperty("fps", mc.getFps());
        o.addProperty("window", mc.getWindow().getWidth() + "x" + mc.getWindow().getHeight());
        o.addProperty("screen", mc.screen == null ? "none" : mc.screen.getClass().getSimpleName());
        o.addProperty("frames_dir", framesDir().toAbsolutePath().toString());
        return o;
    }

    /** Join the server on start, and again after a disconnect (server restart), every 15 s. */
    static void autoConnect(Minecraft mc) {
        if (mc.level != null || "false".equals(McaMod.env("MCA_AUTOCONNECT", "true"))) return;
        boolean idle = mc.screen instanceof TitleScreen || mc.screen instanceof DisconnectedScreen || mc.screen instanceof AccessibilityOnboardingScreen;
        if (!idle || System.currentTimeMillis() - bot.connectAttempt < 15000) return;
        bot.connect();
    }

    static Path framesDir() { return Paths.get(McaMod.env("MCA_FRAMES_DIR", "agent-frames")); }

    static final DateTimeFormatter FRAME_TS = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    static void periodic(Minecraft mc) {
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null) return;
        long now = System.currentTimeMillis();
        if (now - lastStatus > 5 * 60_000L) {
            lastStatus = now;
            if (!p.isDeadOrDying()) Progress.status(bot, p);
        }
        int every = Integer.parseInt(McaMod.env("MCA_FRAME_EVERY", "3"));
        // Timelapse: a frame whenever the player has lived through game ticks since the last one, so scripts and
        // manual steps are both in it, and the frozen stretches while the model thinks are not.
        boolean inGame = mc.screen == null || mc.screen instanceof net.minecraft.client.gui.screens.DeathScreen
                || mc.screen instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
        if (every > 0 && !framing && inGame && mc.getOverlay() == null && now - lastFrame > every * 1000L && bot.ticks != lastFrameTicks) {
            lastFrame = now;
            lastFrameTicks = bot.ticks;
            framing = true;
            Thread t = new Thread(() -> {
                try {
                    byte[] jpg = Frames.jpeg(Frames.png(640), 0.8f);
                    Path dir = framesDir().resolve(LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE));
                    Files.createDirectories(dir);
                    Files.write(dir.resolve(LocalDateTime.now().format(FRAME_TS) + ".jpg"), jpg);
                    LiveView.remember(jpg);
                } catch (Throwable t2) {
                    McaMod.LOG.warn("timelapse frame failed: {}", t2.toString());
                } finally { framing = false; }
            }, "mca-frame");
            t.setDaemon(true);
            t.start();
        }
    }
}
