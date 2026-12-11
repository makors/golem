package dev.mca;

import com.google.gson.*;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.*;
import java.util.function.Supplier;

/**
 * Local HTTP API (127.0.0.1 only) used by the MCP server and tools. All world access is
 * handed to the server thread; manual actions advance time according to the control mode.
 */
public final class Bridge {
    private static final Gson GSON = new GsonBuilder().serializeNulls().create();
    private final MinecraftServer server;
    private final EventLog events;
    private HttpServer http;

    public Bridge(MinecraftServer server, EventLog events) {
        this.server = server;
        this.events = events;
    }

    public void start(int port) throws IOException {
        http = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 16);
        http.setExecutor(Executors.newFixedThreadPool(8, r -> { Thread t = new Thread(r, "mca-bridge"); t.setDaemon(true); return t; }));
        http.createContext("/", this::handle);
        http.start();
        McaMod.LOG.info("minecraft-agent bridge listening on 127.0.0.1:{}", port);
    }

    public void stop() { if (http != null) http.stop(0); }

    <T> T onServer(Supplier<T> f) {
        CompletableFuture<T> fut = new CompletableFuture<>();
        server.execute(() -> {
            try { fut.complete(f.get()); } catch (Throwable t) { fut.completeExceptionally(t); }
        });
        try {
            return fut.get(20, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException re) throw re;
            throw new RuntimeException(e.getCause());
        } catch (InterruptedException | TimeoutException e) {
            throw new RuntimeException("server thread did not answer in time", e);
        }
    }

    private void handle(HttpExchange ex) throws IOException {
        int code = 200;
        JsonElement out;
        try {
            String path = ex.getRequestURI().getPath();
            Map<String, String> q = query(ex.getRequestURI().getRawQuery());
            JsonObject body = new JsonObject();
            if ("POST".equals(ex.getRequestMethod())) {
                String s = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                if (!s.isBlank()) body = JsonParser.parseString(s).getAsJsonObject();
            }
            for (var e : q.entrySet()) if (!body.has(e.getKey())) body.addProperty(e.getKey(), e.getValue());
            out = route(path, body);
        } catch (Bot.ActionError e) {
            code = 409;
            JsonObject o = new JsonObject();
            o.addProperty("error", e.getMessage());
            out = o;
        } catch (Throwable t) {
            code = 500;
            JsonObject o = new JsonObject();
            o.addProperty("error", t.toString());
            out = o;
            McaMod.LOG.warn("bridge error", t);
        }
        byte[] bytes = GSON.toJson(out).getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(code, bytes.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
    }

    private static Map<String, String> query(String raw) {
        Map<String, String> m = new HashMap<>();
        if (raw == null) return m;
        for (String kv : raw.split("&")) {
            int i = kv.indexOf('=');
            if (i > 0) m.put(URLDecoder.decode(kv.substring(0, i), StandardCharsets.UTF_8), URLDecoder.decode(kv.substring(i + 1), StandardCharsets.UTF_8));
        }
        return m;
    }

    static String s(JsonObject b, String k, String def) { return b.has(k) && !b.get(k).isJsonNull() ? b.get(k).getAsString() : def; }
    static double d(JsonObject b, String k, double def) { return b.has(k) && !b.get(k).isJsonNull() ? b.get(k).getAsDouble() : def; }
    static int i(JsonObject b, String k, int def) { return b.has(k) && !b.get(k).isJsonNull() ? (int) Math.floor(b.get(k).getAsDouble()) : def; }
    static boolean bool(JsonObject b, String k, boolean def) { return b.has(k) && !b.get(k).isJsonNull() ? b.get(k).getAsBoolean() : def; }

    private Bot bot(JsonObject b) { return McaMod.bot(s(b, "bot", McaMod.MAIN)); }

    private JsonElement route(String path, JsonObject b) throws Exception {
        switch (path) {
            case "/health": { JsonObject o = new JsonObject(); o.addProperty("ok", true); return o; }
            case "/events": {
                JsonObject o = new JsonObject();
                o.add("events", events.since((long) d(b, "since", 0), (long) Math.min(d(b, "wait", 0), 60000)));
                o.addProperty("last", events.last());
                return o;
            }
            case "/spawn": return onServer(() -> bot(b).spawn());
            case "/respawn": return onServer(() -> bot(b).respawn());
            case "/state": return onServer(() -> {
                Bot bot = bot(b);
                ServerPlayer p = bot.player();
                if (p == null) { JsonObject o = new JsonObject(); o.addProperty("spawned", false); o.add("control", bot.control()); return o; }
                return Observe.state(bot, p);
            });
            case "/view": return onServer(() -> Observe.view(bot(b).requirePlayer(), i(b, "radius", 6)));
            case "/find": return onServer(() -> Observe.findBlocks(bot(b).requirePlayer(), s(b, "name", "stone"), i(b, "radius", 16), i(b, "max", 10)));
            case "/items": return onServer(() -> Observe.items(bot(b).requirePlayer(), d(b, "radius", 16)));
            case "/control": return onServer(() -> bot(b).control());
            case "/control/take": return onServer(() -> bot(b).takeControl(s(b, "mode", "pause"), s(b, "time_mode", null)));
            case "/control/release": return onServer(() -> bot(b).releaseControl(bool(b, "resume", true)));
            case "/settings": return onServer(() -> {
                Bot bot = bot(b);
                if (b.has("auto_freeze")) bot.autoFreeze = b.get("auto_freeze").getAsBoolean();
                if (b.has("manual_time_mode")) {
                    String m = b.get("manual_time_mode").getAsString();
                    if (!m.equals("frozen_step") && !m.equals("realtime")) throw new Bot.ActionError("manual_time_mode is frozen_step or realtime");
                    bot.manualTimeMode = m;
                }
                bot.applyTime();
                return bot.control();
            });
            case "/script": {
                long since = events.last();
                onServer(() -> { bot(b).startScript(s(b, "name", "script"), s(b, "source", ""), i(b, "budget", 20000)); return null; });
                JsonObject o = new JsonObject();
                o.addProperty("started", s(b, "name", "script"));
                o.add("events", events.since(since, 0));
                o.addProperty("last", events.last());
                return o;
            }
            case "/script/stop": return onServer(() -> { Bot bot = bot(b); bot.endScript("stopped", s(b, "why", "stopped by the agent")); return bot.control(); });
            case "/note": { JsonObject e = new JsonObject(); e.addProperty("message", s(b, "message", "")); events.emit("note", e); return e; }
            case "/script/log": return onServer(() -> {
                Bot bot = bot(b);
                JsonObject o = bot.control();
                JsonArray log = new JsonArray();
                if (bot.script != null) { for (String l : bot.script.logTail()) log.add(l); o.addProperty("ticks", bot.script.ticksRun); }
                o.add("log", log);
                return o;
            });
            case "/replay": return onServer(() -> bot(b).replaySummary());
            case "/act": return act(b);
            case "/arena": return Arena.run(this, server, events, b);
            default: throw new Bot.ActionError("unknown endpoint " + path);
        }
    }

    /** One manual action, then advance time (frozen_step: step the world; realtime: wait). */
    private JsonElement act(JsonObject b) throws Exception {
        String action = s(b, "action", "");
        long since = events.last();
        int[] budget = new int[1];
        JsonObject invBefore = onServer(() -> { ServerPlayer p = bot(b).player(); return p == null ? new JsonObject() : Observe.inventory(p).getAsJsonObject("items"); });
        JsonElement result = onServer(() -> {
            Bot bot = bot(b);
            if (bot.owner != Bot.Owner.MANUAL) {
                throw new Bot.ActionError("manual control is not active (owner: " + bot.owner.name().toLowerCase()
                        + (bot.script != null ? ", script " + bot.script.name + " running" : "") + "); call take_control first");
            }
            budget[0] = 4;
            switch (action) {
                case "walk_to": budget[0] = i(b, "max_ticks", 600); return bot.walkTo(d(b, "x", 0), d(b, "y", 0), d(b, "z", 0), d(b, "range", 1));
                case "walk_near": budget[0] = i(b, "max_ticks", 600); return bot.walkNear(i(b, "x", 0), i(b, "y", 0), i(b, "z", 0));
                case "mine": budget[0] = 1200; return bot.mine(i(b, "x", 0), i(b, "y", 0), i(b, "z", 0));
                case "attack": budget[0] = 6; return bot.attack(i(b, "id", -1));
                case "place": return bot.place(i(b, "x", 0), i(b, "y", 0), i(b, "z", 0), s(b, "item", null));
                case "use": budget[0] = 100; return bot.use(s(b, "item", null));
                case "use_on": budget[0] = 6; return bot.useOn(i(b, "x", 0), i(b, "y", 0), i(b, "z", 0));
                case "select": return bot.select(i(b, "slot", 0));
                case "equip": return bot.equip(s(b, "item", ""));
                case "craft": return bot.craft(s(b, "item", ""), i(b, "count", 1));
                case "toss": return bot.toss(s(b, "item", ""), i(b, "count", 64));
                case "open_container": return bot.openContainer(i(b, "x", 0), i(b, "y", 0), i(b, "z", 0));
                case "container_put": return bot.containerPut(s(b, "item", ""), i(b, "count", 64), i(b, "slot", -1));
                case "container_take": return bot.containerTake(s(b, "item", "*"), i(b, "count", 64), i(b, "slot", -1));
                case "close_container": return bot.closeContainer();
                case "chat": budget[0] = 1; return bot.chat(s(b, "message", ""));
                case "look_at": budget[0] = 1; bot.lookAt(d(b, "x", 0), d(b, "y", 0), d(b, "z", 0)); return new JsonObject();
                case "look": budget[0] = 1; bot.look((float) d(b, "yaw", 0), (float) d(b, "pitch", 0)); return new JsonObject();
                case "move": {
                    budget[0] = Math.max(1, Math.min(i(b, "ticks", 10), 200));
                    bot.move((float) d(b, "forward", 1), (float) d(b, "strafe", 0));
                    if (bool(b, "jump", false)) bot.pack(bot.requirePlayer()).start(carpet.helpers.EntityPlayerActionPack.ActionType.JUMP, carpet.helpers.EntityPlayerActionPack.Action.continuous());
                    return new JsonObject();
                }
                case "jump": budget[0] = 10; bot.jump(); return new JsonObject();
                case "sneak": budget[0] = 2; bot.sneak(bool(b, "on", true)); return new JsonObject();
                case "sprint": budget[0] = 1; bot.sprint(bool(b, "on", true)); return new JsonObject();
                case "stop": budget[0] = 1; bot.stopMotion(); return new JsonObject();
                case "wait": budget[0] = Math.max(1, Math.min(i(b, "ticks", 20), 1200)); return new JsonObject();
                default: throw new Bot.ActionError("unknown action " + action);
            }
        });
        boolean hold = action.equals("move") || action.equals("wait");
        int advanced = advance(bot(b), budget[0], hold ? budget[0] : Math.min(4, budget[0]));
        if (action.equals("move")) onServer(() -> { ServerPlayer p = bot(b).player(); if (p != null) bot(b).pack(p).stopMovement(); return null; });
        JsonObject o = new JsonObject();
        o.addProperty("action", action);
        o.add("result", result);
        o.addProperty("ticks_advanced", advanced);
        JsonArray ev = events.since(since, 0);
        if (ev.size() > 0) o.add("events", ev);
        JsonObject invAfter = onServer(() -> { ServerPlayer p = bot(b).player(); return p == null ? new JsonObject() : Observe.inventory(p).getAsJsonObject("items"); });
        JsonObject diff = new JsonObject();
        java.util.Set<String> keys = new java.util.TreeSet<>(invBefore.keySet());
        keys.addAll(invAfter.keySet());
        for (String k : keys) {
            int d = (invAfter.has(k) ? invAfter.get(k).getAsInt() : 0) - (invBefore.has(k) ? invBefore.get(k).getAsInt() : 0);
            if (d != 0) diff.addProperty(k, d);
        }
        o.add("inventory_change", diff);
        o.add("state", onServer(() -> {
            Bot bot = bot(b);
            ServerPlayer p = bot.player();
            return p == null ? new JsonObject() : Observe.state(bot, p);
        }));
        return o;
    }

    /**
     * Run game ticks after a manual action: at least minTicks, and while a motor job runs, up to maxTicks.
     * frozen_step steps the frozen world; realtime just waits for the running world.
     */
    int advance(Bot bot, int maxTicks, int minTicks) throws InterruptedException {
        int done = 0;
        while (done < maxTicks) {
            boolean jobRunning = onServer(() -> bot.job != null);
            boolean dead = onServer(() -> bot.player() == null || bot.player().isDeadOrDying());
            if (dead) break;
            if (!jobRunning && done >= minTicks) break;
            int chunk = Math.min(jobRunning ? 5 : Math.max(1, minTicks - done), maxTicks - done);
            chunk = Math.min(chunk, 20);
            final int c = chunk;
            if (onServer(() -> server.tickRateManager().isFrozen())) {
                onServer(() -> server.tickRateManager().stepGameIfPaused(c));
                while (onServer(() -> server.tickRateManager().isSteppingForward())) Thread.sleep(5);
            } else {
                long target = onServer(() -> (long) server.getTickCount()) + c;
                while (onServer(() -> (long) server.getTickCount()) < target) Thread.sleep(10);
            }
            done += c;
        }
        return done;
    }
}
