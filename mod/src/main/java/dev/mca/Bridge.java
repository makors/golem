package dev.mca;

import com.google.gson.*;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import net.minecraft.world.entity.player.Player;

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
 * handed to the game thread (client or server); manual actions advance time according to the control mode.
 */
public final class Bridge {
    private static final Gson GSON = new GsonBuilder().serializeNulls().create();
    private final Executor game;
    private final EventLog events;
    private final java.util.function.Function<String, Bot> bots;
    private final String mainName;
    private HttpServer http;

    public interface Route { JsonElement handle(JsonObject body) throws Exception; }

    /** Binary answer (a PNG frame). */
    public record Raw(String contentType, byte[] bytes) {}

    public interface RawRoute { Raw handle(JsonObject body) throws Exception; }

    /** Side-specific endpoints (the arena on the server, frames on the client). */
    public final Map<String, Route> extra = new HashMap<>();
    public final Map<String, RawRoute> raw = new HashMap<>();

    public Bridge(Executor game, EventLog events, java.util.function.Function<String, Bot> bots, String mainName) {
        this.game = game;
        this.events = events;
        this.bots = bots;
        this.mainName = mainName;
    }

    public void start(int port) throws IOException {
        http = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 16);
        http.setExecutor(Executors.newFixedThreadPool(8, r -> { Thread t = new Thread(r, "mca-bridge"); t.setDaemon(true); return t; }));
        http.createContext("/", this::handle);
        http.start();
        McaMod.LOG.info("Golem bridge listening on 127.0.0.1:{}", port);
    }

    public void stop() { if (http != null) http.stop(0); }

    public <T> T onServer(Supplier<T> f) {
        CompletableFuture<T> fut = new CompletableFuture<>();
        game.execute(() -> {
            try { fut.complete(f.get()); } catch (Throwable t) { fut.completeExceptionally(t); }
        });
        try {
            return fut.get(20, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof RuntimeException re) throw re;
            throw new RuntimeException(e.getCause());
        } catch (InterruptedException | TimeoutException e) {
            throw new RuntimeException("game thread did not answer in time", e);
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
            RawRoute rr = raw.get(path);
            if (rr != null) {
                Raw r = rr.handle(body);
                ex.getResponseHeaders().add("Content-Type", r.contentType());
                ex.sendResponseHeaders(200, r.bytes().length);
                try (OutputStream os = ex.getResponseBody()) { os.write(r.bytes()); }
                return;
            }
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

    public static String s(JsonObject b, String k, String def) { return b.has(k) && !b.get(k).isJsonNull() ? b.get(k).getAsString() : def; }
    public static double d(JsonObject b, String k, double def) { return b.has(k) && !b.get(k).isJsonNull() ? b.get(k).getAsDouble() : def; }
    public static int i(JsonObject b, String k, int def) { return b.has(k) && !b.get(k).isJsonNull() ? (int) Math.floor(b.get(k).getAsDouble()) : def; }
    public static boolean bool(JsonObject b, String k, boolean def) { return b.has(k) && !b.get(k).isJsonNull() ? b.get(k).getAsBoolean() : def; }

    private Bot bot(JsonObject b) { return bots.apply(s(b, "bot", mainName)); }

    private JsonElement route(String path, JsonObject b) throws Exception {
        switch (path) {
            case "/health": { JsonObject o = new JsonObject(); o.addProperty("ok", true); return o; }
            case "/events": {
                JsonObject o = new JsonObject();
                synchronized (events) {
                    o.add("events", events.since((long) d(b, "since", 0), (long) Math.min(d(b, "wait", 0), 60000)));
                    o.addProperty("last", events.last());
                }
                return o;
            }
            case "/spawn": return onServer(() -> bot(b).spawn());
            case "/respawn": return onServer(() -> bot(b).respawn());
            case "/state": return onServer(() -> {
                Bot bot = bot(b);
                Player p = bot.player();
                if (p == null) { JsonObject o = new JsonObject(); o.addProperty("spawned", false); o.add("control", bot.control()); return o; }
                return Observe.state(bot, p);
            });
            case "/view": return onServer(() -> Observe.view(bot(b).requirePlayer(), i(b, "radius", 6)));
            case "/inspect": return onServer(() -> Observe.inspect(bot(b).requirePlayer(), b.getAsJsonArray("points")));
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
            default: {
                Route r = extra.get(path);
                if (r == null) throw new Bot.ActionError("unknown endpoint " + path);
                return r.handle(b);
            }
        }
    }

    /** One manual action, then advance time (frozen_step: step the world; realtime: wait). */
    private JsonElement act(JsonObject b) throws Exception {
        String action = s(b, "action", "");
        long since = events.last();
        int[] budget = new int[1];
        Bot body = bot(b);
        record Start(JsonObject inventory, JsonElement result, Job job) {}
        Start start = onServer(() -> {
            Player p = body.player();
            JsonObject inventory = p == null ? new JsonObject() : Observe.inventory(p).getAsJsonObject("items");
            JsonElement result = beginAction(body, b, action, budget);
            return new Start(inventory, result, body.job);
        });
        boolean hold = action.equals("move") || action.equals("wait");
        int advanced = advance(body, budget[0], hold ? budget[0] : Math.min(4, budget[0]));
        // Read outcome, state and inventory from the same tick. Each separate dispatch can
        // cost a whole rendered frame, especially on a 5 FPS client.
        JsonObject o = onServer(() -> {
            if (action.equals("move")) { body.setMove(0, 0); body.holdJump(false); }
            JsonObject reply = new JsonObject();
            reply.addProperty("action", action);
            reply.add("result", start.result());
            reply.addProperty("ticks_advanced", advanced);
            if (start.job() != null) {
                if (body.job == start.job()) {
                    JsonObject running = new JsonObject();
                    running.addProperty("running", body.job.describe());
                    reply.add("job", running);
                } else if (body.lastOutcome != null) reply.add("job", LuaScript.outcomeJson(body.lastOutcome));
            }
            Player p = body.player();
            reply.add("state", p == null ? new JsonObject() : Observe.state(body, p));
            return reply;
        });
        JsonArray ev = events.since(since, 0);
        if (ev.size() > 0) o.add("events", ev);
        JsonObject invBefore = start.inventory();
        JsonObject state = o.getAsJsonObject("state");
        JsonObject invAfter = state.has("inventory") ? state.getAsJsonObject("inventory").getAsJsonObject("items") : new JsonObject();
        JsonObject diff = new JsonObject();
        java.util.Set<String> keys = new java.util.TreeSet<>(invBefore.keySet());
        keys.addAll(invAfter.keySet());
        for (String k : keys) {
            int d = (invAfter.has(k) ? invAfter.get(k).getAsInt() : 0) - (invBefore.has(k) ? invBefore.get(k).getAsInt() : 0);
            if (d != 0) diff.addProperty(k, d);
        }
        o.add("inventory_change", diff);
        return o;
    }

    private JsonElement beginAction(Bot bot, JsonObject b, String action, int[] budget) {
        bot.lastOutcome = null;
        if (bot.owner == Bot.Owner.NONE) bot.takeControl("pause", null); // nobody had it: take it implicitly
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
            case "craft": budget[0] = 400; return bot.craft(s(b, "item", ""), i(b, "count", 1));
            case "toss": return bot.toss(s(b, "item", ""), i(b, "count", 64));
            case "open_container": budget[0] = 60; return bot.openContainer(i(b, "x", 0), i(b, "y", 0), i(b, "z", 0));
            case "container_put": return bot.containerPut(s(b, "item", ""), i(b, "count", 64), i(b, "slot", -1));
            case "container_take": return bot.containerTake(s(b, "item", "*"), i(b, "count", 64), i(b, "slot", -1));
            case "close_container": return bot.closeContainer();
            case "chat": budget[0] = 1; return bot.chat(s(b, "message", ""));
            case "whisper": budget[0] = 1; return bot.whisper(s(b, "to", ""), s(b, "message", ""));
            case "look_at": budget[0] = 1; bot.lookAt(d(b, "x", 0), d(b, "y", 0), d(b, "z", 0)); return new JsonObject();
            case "look": budget[0] = 1; bot.look((float) d(b, "yaw", 0), (float) d(b, "pitch", 0)); return new JsonObject();
            case "move": {
                budget[0] = Math.max(1, Math.min(i(b, "ticks", 10), 200));
                bot.move((float) d(b, "forward", 1), (float) d(b, "strafe", 0));
                if (bool(b, "jump", false)) bot.holdJump(true);
                return new JsonObject();
            }
            case "jump": budget[0] = 10; bot.jump(); return new JsonObject();
            case "sneak": budget[0] = 2; bot.sneak(bool(b, "on", true)); return new JsonObject();
            case "sprint": budget[0] = 1; bot.sprint(bool(b, "on", true)); return new JsonObject();
            case "stop": budget[0] = 1; bot.stopMotion(); return new JsonObject();
            case "wait": budget[0] = Math.max(1, Math.min(i(b, "ticks", 20), 1200)); return new JsonObject();
            default: throw new Bot.ActionError("unknown action " + action);
        }
    }

    /**
     * Run game ticks after a manual action: at least minTicks, and while a motor job runs, up to maxTicks.
     * frozen_step steps the frozen world; realtime just waits for the running world. Ticks are counted
     * on the body itself, so this works the same for the client and the fake player.
     */
    public int advance(Bot bot, int maxTicks, int minTicks) throws InterruptedException {
        int done = 0;
        record Step(long start, int ticks) {}
        while (done < maxTicks) {
            int elapsed = done;
            Step step = onServer(() -> {
                if (bot.player() == null || bot.player().isDeadOrDying()) return null;
                if (bot.job == null && elapsed >= minTicks) return null;
                int chunk = Math.min(bot.job != null ? 5 : minTicks - elapsed, Math.min(20, maxTicks - elapsed));
                long start = bot.ticks;
                if (bot.worldFrozen()) bot.stepWorld(chunk);
                return new Step(start, chunk);
            });
            if (step == null) break;
            long start = step.start();
            int c = step.ticks();
            long deadline = System.currentTimeMillis() + 2000L + c * 100L;
            while (bot.ticks < start + c && System.currentTimeMillis() < deadline) Thread.sleep(5);
            done += (int) Math.min(c, bot.ticks - start);
            if (bot.ticks == start) break; // nothing is ticking (disconnected or paused); do not spin
        }
        return done;
    }
}
