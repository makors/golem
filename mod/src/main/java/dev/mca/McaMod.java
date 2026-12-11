package dev.mca;

import net.fabricmc.api.EnvType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Server side. The agent's body is the real client (see dev.mca.client); the server mod
 *  - applies time control (freeze/step) that the agent's client asks for,
 *  - runs arena tests with a fake player (no rendering, fast, away from the real world),
 *  - can still host a fake-player body (MCA_BODY=fake) for headless runs without a client.
 */
public class McaMod implements ModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("minecraft-agent");
    public static final String MAIN = env("MCA_BOT_NAME", "Claude");
    static final Map<String, FakeBot> BOTS = new ConcurrentHashMap<>();
    static MinecraftServer server;
    static EventLog mainEvents = new EventLog();
    static Bridge bridge;

    public static String env(String k, String def) {
        String v = System.getenv(k);
        return v == null || v.isBlank() ? def : v;
    }

    static boolean fakeBody() { return "fake".equals(env("MCA_BODY", "client")); }

    public static FakeBot bot(String name) {
        return BOTS.computeIfAbsent(name, n -> new FakeBot(server, n, n.equals(MAIN) && fakeBody() ? mainEvents : new EventLog()));
    }

    static void forget(String name) { BOTS.remove(name); }

    @Override
    public void onInitialize() {
        PayloadTypeRegistry.playC2S().register(TimePayload.TYPE, TimePayload.CODEC);
        if (FabricLoader.getInstance().getEnvironmentType() != EnvType.SERVER) return; // the client mod has its own entrypoint

        ServerPlayNetworking.registerGlobalReceiver(TimePayload.TYPE, (payload, ctx) -> {
            if (!ctx.player().getGameProfile().name().equals(MAIN)) return;
            var trm = ctx.server().tickRateManager();
            switch (payload.action()) {
                case TimePayload.FREEZE -> trm.setFrozen(true);
                case TimePayload.UNFREEZE -> trm.setFrozen(false);
                case TimePayload.STEP -> trm.stepGameIfPaused(Math.max(1, Math.min(payload.ticks(), 1200)));
                default -> {}
            }
        });

        ServerLifecycleEvents.SERVER_STARTED.register(s -> {
            server = s;
            if (fakeBody()) {
                Progress.init(() -> s.overworld().getDayTime());
                mainEvents.sink = Progress::onEvent;
                bot(MAIN);
            }
            bridge = new Bridge(s, mainEvents, McaMod::bot, MAIN);
            bridge.extra.put("/arena", b -> Arena.run(bridge, s, b));
            try {
                bridge.start(Integer.parseInt(env("MCA_BRIDGE_PORT", "25580")));
            } catch (Exception e) {
                LOG.error("could not start the bridge", e);
            }
            mainEvents.emit("server_started", "body", fakeBody() ? "fake" : "client");
            // Fake players do not survive a restart: bring the agent back (at its saved position).
            if (fakeBody() && !"false".equals(env("MCA_AUTOSPAWN", "true"))) s.execute(() -> {
                try { bot(MAIN).spawn(); } catch (Throwable t) { LOG.warn("autospawn failed", t); }
            });
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> { if (bridge != null) bridge.stop(); });
        ServerTickEvents.END_SERVER_TICK.register(s -> {
            if (fakeBody() && s.getTickCount() % (20 * 60 * 5) == 0) {
                FakeBot m = BOTS.get(MAIN);
                ServerPlayer mp = m == null ? null : m.player();
                if (mp != null && !mp.isDeadOrDying()) Progress.status(m, mp);
            }
            for (FakeBot b : BOTS.values()) {
                try { b.tick(); } catch (Throwable t) { LOG.warn("bot tick failed", t); }
            }
        });
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
            if (entity instanceof ServerPlayer p) {
                FakeBot b = BOTS.get(p.getGameProfile().name());
                if (b != null && taken > 0) b.onHurt(taken, source.getMsgId(), source.getEntity());
            }
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity instanceof ServerPlayer p) {
                FakeBot b = BOTS.get(p.getGameProfile().name());
                if (b != null) b.onDeath(p, source.getLocalizedDeathMessage(p).getString());
            }
        });
    }
}
