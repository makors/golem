package dev.mca;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public class McaMod implements ModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("minecraft-agent");
    public static final String MAIN = env("MCA_BOT_NAME", "Claude");
    static final Map<String, Bot> BOTS = new ConcurrentHashMap<>();
    static MinecraftServer server;
    static EventLog mainEvents = new EventLog();
    static Bridge bridge;

    static String env(String k, String def) {
        String v = System.getenv(k);
        return v == null || v.isBlank() ? def : v;
    }

    public static Bot bot(String name) {
        return BOTS.computeIfAbsent(name, n -> new Bot(server, n, n.equals(MAIN) ? mainEvents : new EventLog()));
    }

    static void forget(String name) { BOTS.remove(name); }

    @Override
    public void onInitialize() {
        ServerLifecycleEvents.SERVER_STARTED.register(s -> {
            server = s;
            Progress.init(s);
            mainEvents.sink = Progress::onEvent;
            bot(MAIN);
            bridge = new Bridge(s, mainEvents);
            try {
                bridge.start(Integer.parseInt(env("MCA_BRIDGE_PORT", "25580")));
            } catch (Exception e) {
                LOG.error("could not start the bridge", e);
            }
            mainEvents.emit("server_started", "bot", MAIN);
            // Fake players do not survive a restart: bring the agent back (at its saved position).
            if (!"false".equals(env("MCA_AUTOSPAWN", "true"))) s.execute(() -> {
                try { bot(MAIN).spawn(); } catch (Throwable t) { LOG.warn("autospawn failed", t); }
            });
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> { if (bridge != null) bridge.stop(); });
        ServerTickEvents.END_SERVER_TICK.register(s -> {
            if (s.getTickCount() % (20 * 60 * 5) == 0) {
                Bot m = BOTS.get(MAIN);
                ServerPlayer mp = m == null ? null : m.player();
                if (mp != null && !mp.isDeadOrDying()) Progress.status(m, mp);
            }
            for (Bot b : BOTS.values()) {
                try { b.tick(); } catch (Throwable t) { LOG.warn("bot tick failed", t); }
            }
        });
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
            if (entity instanceof ServerPlayer p) {
                Bot b = BOTS.get(p.getGameProfile().name());
                if (b != null && taken > 0) b.onHurt(source, taken);
            }
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity instanceof ServerPlayer p) {
                Bot b = BOTS.get(p.getGameProfile().name());
                if (b != null) b.onDeath(p, source);
            }
        });
    }
}
