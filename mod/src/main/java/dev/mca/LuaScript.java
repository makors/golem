package dev.mca;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.Entity;
import org.luaj.vm2.*;
import org.luaj.vm2.compiler.LuaC;
import org.luaj.vm2.lib.*;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A sandboxed Lua script driving a Bot. Scripts register event handlers; the mod calls them on the
 * server thread every tick under an instruction budget. No io, os, require, load, debug or Java access.
 */
public final class LuaScript {
    public final Bot bot;
    public final String name;
    final String source;
    final int budget;
    final Globals g;
    long ticksRun;
    private long used;
    private boolean killed;
    private final ArrayDeque<String> log = new ArrayDeque<>();

    private final List<LuaValue> onTick = new ArrayList<>(), onHurt = new ArrayList<>(), onInvFull = new ArrayList<>(),
            onJobDone = new ArrayList<>(), onDeath = new ArrayList<>(), onChat = new ArrayList<>();
    private final List<Object[]> chats = new ArrayList<>();   // {from, text, direct}

    void queueChat(String from, String text, boolean direct) {
        if (chats.size() < 50) chats.add(new Object[]{from, text, direct});
    }
    private final List<Object[]> onMobNear = new ArrayList<>(); // {radius, fn, Set<Integer> seen}
    private final List<Object[]> timers = new ArrayList<>();    // {dueTick, fn, interval}
    private final List<Object[]> jobDone = new ArrayList<>();
    private boolean invWasFull;

    /** Thrown from the instruction hook; an Error so pcall cannot swallow it. */
    static final class Killed extends Error {
        Killed(String m) { super(m, null, false, false); }
    }

    public LuaScript(Bot bot, String name, String source, int budget) {
        this.bot = bot;
        this.name = name;
        this.source = source;
        this.budget = budget > 0 ? budget : 20000;
        this.g = sandbox();
        bindApi();
    }

    private Globals globalsRef;

    private Globals sandbox() {
        Globals g = new Globals();
        globalsRef = g;
        g.load(new BaseLib());
        g.load(new PackageLib()); // the other libs register in package.loaded; removed below
        g.load(new Bit32Lib());
        g.load(new TableLib());
        g.load(new StringLib());
        g.load(new MathLib());
        g.load(new DebugLib()); // needed for the instruction hook; removed from the script's view below
        LoadState.install(g);
        LuaC.install(g);
        for (String k : new String[]{"dofile", "loadfile", "load", "loadstring", "require", "package", "collectgarbage", "debug", "module"}) g.set(k, LuaValue.NIL);
        LuaTable str = g.get("string").checktable();
        str.set("dump", LuaValue.NIL);
        LuaValue rep = str.get("rep");
        str.set("rep", new VarArgFunction() {
            public Varargs invoke(Varargs a) {
                if ((long) a.checkjstring(1).length() * a.checkint(2) > 100_000) throw new LuaError("string.rep result too large");
                return rep.invoke(a);
            }
        });
        g.running.state.hookfunc = new ZeroArgFunction() {
            public LuaValue call() {
                used += 100;
                if (killed || used > currentLimit) {
                    String where = "";
                    if (!killed) {
                        try {
                            Matcher m = LINE.matcher(globalsRef.debuglib.traceback(1));
                            if (m.find()) where = " at line " + m.group(1);
                        } catch (Throwable ignored) {}
                    }
                    killed = true;
                    throw new Killed("instruction budget exceeded (" + currentLimit + " instructions per tick)" + where);
                }
                return NIL;
            }
        };
        g.running.state.hookcount = 100;
        return g;
    }

    private long currentLimit;

    // ------------------------------------------------------------------ run

    // LuaJ resumes a coroutine on its own JVM thread. Every API call yields back
    // to this driver so all Minecraft access (including reads) stays on the game thread.
    private LuaThread main;
    private Varargs reply = LuaValue.NONE;
    private long resumeAt;
    private Job awaiting;
    private static final Set<String> ACTIONS = Set.of("walkTo","walkNear","move","lookAt","look","jump",
            "sneak","sprint","attack","mine","place","use","useOn","select","equip","craft","toss",
            "openContainer","containerPut","containerTake","closeContainer","chat","whisper","stop");

    void cancel() {
        killed = true;
        if (main != null && main.state.status == LuaThread.STATUS_SUSPENDED) main.resume(LuaValue.NONE);
        main = null;
    }

    private void advance() {
        if (main == null || ticksRun < resumeAt) return;
        if (awaiting != null) {
            if (bot.job == awaiting) return;
            awaiting = null;
            Job.Outcome result = bot.lastOutcome;
            if (result == null || !result.ok()) {
                bot.endScript("fail", result == null ? "job interrupted" : result.reason());
                return;
            }
            reply = toLua(outcomeJson(result));
        }
        while (main != null) {
            Varargs r = main.resume(reply);
            if (killed) throw new Killed(r.arg(2).tojstring());
            if (!r.arg1().toboolean()) throw new LuaError(r.arg(2).tojstring());
            if (main.state.status == LuaThread.STATUS_DEAD) {
                main = null;
                if (onTick.isEmpty() && timers.isEmpty() && onHurt.isEmpty() && onInvFull.isEmpty()
                        && onMobNear.isEmpty() && onDeath.isEmpty() && onChat.isEmpty() && onJobDone.isEmpty())
                    bot.endScript("done", r.isnoneornil(2) ? "" : r.arg(2).tojstring());
                return;
            }
            String op = r.arg(2).checkjstring();
            reply = r.arg(3).invoke(r.subargs(4));
            if (op.equals("sleep")) {
                resumeAt = ticksRun + Math.max(1, r.checkint(4));
                return;
            }
            if (ACTIONS.contains(op)) {
                if (reply.arg1().isnil()) {
                    bot.endScript("fail", op + ": " + reply.arg(2).tojstring());
                    return;
                }
                awaiting = bot.job;
                resumeAt = ticksRun + 1;
                return;
            }
        }
    }

    public void load() {
        currentLimit = budget * 10L;
        used = 0;
        try {
            LuaValue chunk = g.load(source, "script");
            main = new LuaThread(g, chunk);
            main.state.hookfunc = g.running.state.hookfunc;
            main.state.hookcount = g.running.state.hookcount;
            advance();
        } catch (Throwable t) {
            fail(t);
        }
    }

    public void tick(Player p, List<JsonObject> hurts) {
        if (bot.script != this) return;
        ticksRun++;
        currentLimit = budget;
        used = 0;
        try {
            for (Iterator<Object[]> it = new ArrayList<>(timers).iterator(); it.hasNext(); ) {
                Object[] t = it.next();
                if ((long) t[0] <= ticksRun) {
                    int interval = (int) t[2];
                    if (interval > 0) t[0] = ticksRun + interval; else timers.remove(t);
                    ((LuaValue) t[1]).call();
                    if (bot.script != this) return;
                }
            }
            List<Object[]> newChats = new ArrayList<>(chats);
            chats.clear();
            for (Object[] c : newChats) for (LuaValue f : List.copyOf(onChat)) {
                f.call(LuaValue.valueOf((String) c[0]), LuaValue.valueOf((String) c[1]), LuaValue.valueOf((boolean) c[2]));
                if (bot.script != this) return;
            }
            for (JsonObject h : hurts) for (LuaValue f : List.copyOf(onHurt)) {
                f.call(LuaValue.valueOf(h.get("amount").getAsDouble()), LuaValue.valueOf(h.get("source").getAsString()),
                        h.has("attacker_id") ? LuaValue.valueOf(h.get("attacker_id").getAsInt()) : LuaValue.NIL);
                if (bot.script != this) return;
            }
            for (Object[] m : List.copyOf(onMobNear)) {
                double r = (double) m[0];
                @SuppressWarnings("unchecked") Set<Integer> seen = (Set<Integer>) m[2];
                Set<Integer> now = new HashSet<>();
                for (Entity e : Observe.mobs(p, r, true)) {
                    now.add(e.getId());
                    if (!seen.contains(e.getId())) {
                        ((LuaValue) m[1]).call(toLua(Observe.entityJson(p, e)));
                        if (bot.script != this) return;
                    }
                }
                seen.clear();
                seen.addAll(now);
            }
            boolean full = p.getInventory().getFreeSlot() < 0;
            if (full && !invWasFull) for (LuaValue f : List.copyOf(onInvFull)) { f.call(); if (bot.script != this) return; }
            invWasFull = full;
            List<Object[]> jd = new ArrayList<>(jobDone);
            jobDone.clear();
            for (Object[] j : jd) for (LuaValue f : List.copyOf(onJobDone)) {
                f.call(LuaValue.valueOf((String) j[0]), LuaValue.valueOf((boolean) j[1]), LuaValue.valueOf((String) j[2]));
                if (bot.script != this) return;
            }
            advance();
            if (bot.script != this) return;
            for (LuaValue f : List.copyOf(onTick)) { f.call(); if (bot.script != this) return; }
        } catch (Throwable t) {
            fail(t);
        }
    }

    public void queueJobDone(String kind, boolean ok, String reason) { jobDone.add(new Object[]{kind, ok, reason}); }

    public void fireDeath() {
        currentLimit = budget;
        used = 0;
        for (LuaValue f : onDeath) f.call();
    }

    private static final Pattern LINE = Pattern.compile("(?:\\[string \"script\"\\]|script):(\\d+):");

    /** "script:12: attempt to index nil" -> "error at line 12: attempt to index nil" (traceback removed). */
    static String niceError(String msg) {
        if (msg == null) return "error";
        String first = msg.split("\n")[0].replace("stack traceback:", "").trim();
        Matcher m = LINE.matcher(first);
        if (m.find()) return "error at line " + m.group(1) + ": " + first.substring(m.end()).trim();
        Matcher m2 = LINE.matcher(msg);
        String line = m2.find() ? " (near line " + m2.group(1) + ")" : "";
        return "error: " + first + line;
    }

    private void fail(Throwable t) {
        if (bot.script != this) return;
        if (t instanceof Killed k) {
            bot.endScript("budget", k.getMessage() + " (infinite loop? do one step per tick and keep state in variables)");
        } else if (t instanceof LuaError le) {
            bot.endScript("error", niceError(le.getMessage()));
        } else if (t instanceof StackOverflowError) {
            bot.endScript("error", "stack overflow (runaway recursion)");
        } else {
            bot.endScript("error", "internal error: " + t);
            McaMod.LOG.warn("script error", t);
        }
    }

    private String lastLine;
    private int repeats;
    private boolean stuckReported;

    // stuck detection: the same line 100 times among the last 150 lines, even with other lines in between
    private final java.util.ArrayDeque<String> recent = new java.util.ArrayDeque<>();
    private final java.util.HashMap<String, Integer> recentCounts = new java.util.HashMap<>();

    private void checkStuck(String line) {
        recent.addLast(line);
        int c = recentCounts.merge(line, 1, Integer::sum);
        if (recent.size() > 150) {
            String old = recent.removeFirst();
            recentCounts.computeIfPresent(old, (k, v) -> v > 1 ? v - 1 : null);
        }
        if (c >= 100 && !stuckReported) {
            stuckReported = true;
            JsonObject e = new JsonObject();
            e.addProperty("script", name);
            e.addProperty("kind", "stuck");
            e.addProperty("message", "the script logged the same line 100 times out of its last 150 lines: " + line);
            bot.events.emit("report", e);
        }
    }

    void addLog(String line) {
        checkStuck(line);
        if (line.equals(lastLine)) {
            repeats++;
            if (repeats > 3) return; // keep the log readable
        } else {
            if (repeats > 3) log.addLast("[t" + ticksRun + "] (previous line repeated " + (repeats - 3) + " more times)");
            lastLine = line;
            repeats = 0;
        }
        String l = "[t" + ticksRun + "] " + line;
        if (l.length() > 300) l = l.substring(0, 300) + "...";
        log.addLast(l);
        while (log.size() > 40) log.removeFirst();
    }

    public List<String> logTail() { return new ArrayList<>(log); }

    /** A line from the game itself (tool broke, ...) in the script's log. */
    public void note(String line) { addLog("GAME: " + line); }

    // ------------------------------------------------------------------ API

    interface Fn { Varargs call(Varargs a); }

    private void def(String apiName, Fn f) {
        g.set(apiName, new VarArgFunction() {
            public Varargs invoke(Varargs a) {
                if (!g.running.isMainThread()) {
                    Varargs result = g.yield(LuaValue.varargsOf(LuaValue.valueOf(apiName), this, a));
                    if (killed) throw new Killed("script was stopped");
                    return result;
                }
                if (bot.script != LuaScript.this) throw new Killed("script was stopped");
                try {
                    Varargs r = f.call(a);
                    return r == null ? LuaValue.TRUE : r;
                } catch (Bot.ActionError e) {
                    return LuaValue.varargsOf(LuaValue.NIL, LuaValue.valueOf(e.getMessage()));
                }
            }
        });
    }

    private Player p() { return bot.requirePlayer(); }

    private static String str(Varargs a, int i, String def) { return a.isnoneornil(i) ? def : a.checkjstring(i); }

    private int[] xyz(Varargs a, int i) {
        if (a.arg(i).istable()) {
            LuaTable t = a.arg(i).checktable();
            return new int[]{(int) Math.floor(t.get("x").checkdouble()), (int) Math.floor(t.get("y").checkdouble()), (int) Math.floor(t.get("z").checkdouble())};
        }
        return new int[]{(int) Math.floor(a.checkdouble(i)), (int) Math.floor(a.checkdouble(i + 1)), (int) Math.floor(a.checkdouble(i + 2))};
    }

    private int argAfterXyz(Varargs a, int i) { return a.arg(i).istable() ? i + 1 : i + 3; }

    private void bindApi() {
        // Load the bundled skill only when requested. It runs under the caller's normal sandbox and budget.
        def("build", a -> {
            try (var in = LuaScript.class.getResourceAsStream("/golem/cabin.lua")) {
                if (in == null) throw new LuaError("missing cabin skill");
                return g.load(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8),
                        "cabin").call().call(a.checktable(1));
            } catch (java.io.IOException e) {
                throw new LuaError(e);
            }
        });
        def("blockInfo", a -> {
            int[] c = xyz(a, 1);
            BlockPos pos = new BlockPos(c[0], c[1], c[2]);
            if (pos.distSqr(p().blockPosition()) > 32 * 32 || !p().level().hasChunkAt(pos)
                    || p().level().isOutsideBuildHeight(pos)) return LuaValue.NIL;
            var state = p().level().getBlockState(pos);
            LuaTable info = new LuaTable();
            info.set("block", Observe.blockName(state));
            state.getValues().forEach((key, value) -> info.set(key.getName(), value.toString()));
            return info;
        });
        def("sleep", a -> LuaValue.TRUE);
        def("spawn", a -> toLua(bot.spawn()));
        def("respawn", a -> toLua(bot.respawn()));
        // events
        def("onTick", a -> { onTick.add(a.checkfunction(1)); return null; });
        def("onHurt", a -> { onHurt.add(a.checkfunction(1)); return null; });
        def("onMobNear", a -> { onMobNear.add(new Object[]{Math.min(a.checkdouble(1), 32.0), a.checkfunction(2), new HashSet<Integer>()}); return null; });
        def("onInventoryFull", a -> { onInvFull.add(a.checkfunction(1)); return null; });
        def("onChat", a -> { onChat.add(a.checkfunction(1)); return null; });
        def("whisper", a -> toLua(bot.whisper(a.checkjstring(1), a.checkjstring(2))));
        def("onJobDone", a -> { onJobDone.add(a.checkfunction(1)); return null; });
        def("onDeath", a -> { onDeath.add(a.checkfunction(1)); return null; });
        def("after", a -> { timers.add(new Object[]{ticksRun + Math.max(1, a.checkint(1)), a.checkfunction(2), 0}); return null; });
        def("every", a -> { int n = Math.max(1, a.checkint(1)); timers.add(new Object[]{ticksRun + n, a.checkfunction(2), n}); return null; });

        // control
        def("log", a -> { StringBuilder sb = new StringBuilder(); for (int i = 1; i <= a.narg(); i++) { if (i > 1) sb.append(' '); sb.append(a.arg(i).tojstring()); } addLog(sb.toString()); return null; });
        g.set("print", g.get("log"));
        def("report", a -> {
            JsonObject e = new JsonObject();
            e.addProperty("script", name);
            e.addProperty("kind", a.checkjstring(1));
            e.addProperty("message", str(a, 2, ""));
            bot.events.emit("report", e);
            addLog("REPORT " + a.checkjstring(1) + ": " + str(a, 2, ""));
            return null;
        });
        def("done", a -> { addLog("DONE " + str(a, 1, "")); bot.endScript("done", str(a, 1, "")); throw new Killed("done"); });
        def("fail", a -> { addLog("FAIL " + str(a, 1, "")); bot.endScript("fail", str(a, 1, "")); throw new Killed("fail"); });

        // actions
        def("walkTo", a -> { int[] c = xyz(a, 1); return toLua(bot.walkTo(c[0] + 0.5, c[1], c[2] + 0.5, a.optdouble(argAfterXyz(a, 1), 1.0))); });
        def("walkNear", a -> { int[] c = xyz(a, 1); return toLua(bot.walkNear(c[0], c[1], c[2])); });
        def("stop", a -> { bot.stopMotion(); return null; });
        def("lookAt", a -> { int[] c = xyz(a, 1); bot.lookAt(c[0] + 0.5, c[1] + 0.5, c[2] + 0.5); return null; });
        def("look", a -> { bot.look((float) a.checkdouble(1), (float) a.optdouble(2, 0)); return null; });
        def("move", a -> { bot.move((float) a.checkdouble(1), (float) a.optdouble(2, 0)); return null; });
        def("jump", a -> { bot.jump(); return null; });
        def("sneak", a -> { bot.sneak(a.optboolean(1, true)); return null; });
        def("sprint", a -> { bot.sprint(a.optboolean(1, true)); return null; });
        def("attack", a -> {
            int id = a.arg(1).istable() ? a.arg(1).get("id").checkint() : a.checkint(1);
            return toLua(bot.attack(id));
        });
        def("mine", a -> { int[] c = xyz(a, 1); return toLua(bot.mine(c[0], c[1], c[2])); });
        def("place", a -> { int[] c = xyz(a, 1); return toLua(bot.place(c[0], c[1], c[2], str(a, argAfterXyz(a, 1), null))); });
        def("use", a -> toLua(bot.use(str(a, 1, null))));
        def("useOn", a -> { int[] c = xyz(a, 1); return toLua(bot.useOn(c[0], c[1], c[2])); });
        def("select", a -> toLua(bot.select(a.checkint(1))));
        def("equip", a -> toLua(bot.equip(a.checkjstring(1))));
        def("craft", a -> toLua(bot.craft(a.checkjstring(1), a.optint(2, 1))));
        def("toss", a -> toLua(bot.toss(a.checkjstring(1), a.optint(2, 64))));
        def("openContainer", a -> { int[] c = xyz(a, 1); return toLua(bot.openContainer(c[0], c[1], c[2])); });
        def("containerPut", a -> toLua(bot.containerPut(a.checkjstring(1), a.optint(2, 64), a.optint(3, -1))));
        def("containerTake", a -> toLua(bot.containerTake(a.checkjstring(1), a.optint(2, 64), a.optint(3, -1))));
        def("closeContainer", a -> toLua(bot.closeContainer()));
        def("chat", a -> toLua(bot.chat(a.checkjstring(1))));

        // queries
        def("self", a -> {
            Player p = p();
            LuaTable t = new LuaTable();
            t.set("x", p.getX()); t.set("y", p.getY()); t.set("z", p.getZ());
            BlockPos b = p.blockPosition();
            t.set("bx", b.getX()); t.set("by", b.getY()); t.set("bz", b.getZ());
            t.set("health", p.getHealth()); t.set("food", p.getFoodData().getFoodLevel());
            t.set("saturation", p.getFoodData().getSaturationLevel());
            t.set("yaw", p.getYRot()); t.set("pitch", p.getXRot());
            t.set("held", Observe.itemName(p.getMainHandItem()));
            t.set("onGround", LuaValue.valueOf(p.onGround())); t.set("inWater", LuaValue.valueOf(p.isInWater()));
            t.set("light", p.level().getMaxLocalRawBrightness(b));
            t.set("air", p.getAirSupply());
            return t;
        });
        def("state", a -> toLua(Observe.state(bot, p())));
        def("inventory", a -> toLua(Observe.inventory(p()).getAsJsonObject("items")));
        def("count", a -> {
            Player p = p();
            int n = 0;
            for (int i = 0; i < 36; i++) if (Names.itemMatches(p.getInventory().getItem(i), a.checkjstring(1))) n += p.getInventory().getItem(i).getCount();
            return LuaValue.valueOf(n);
        });
        def("blockAt", a -> { int[] c = xyz(a, 1); return LuaValue.valueOf(Observe.blockName(p().level().getBlockState(new BlockPos(c[0], c[1], c[2])))); });
        def("findBlocks", a -> toLua(Observe.findBlocks(p(), a.checkjstring(1), a.optint(2, 16), a.optint(3, 10))));
        def("mobs", a -> {
            Player p = p();
            JsonArray arr = new JsonArray();
            for (Entity e : Observe.mobs(p, Math.min(a.optdouble(1, 16), 32), a.optboolean(2, true))) arr.add(Observe.entityJson(p, e));
            return toLua(arr);
        });
        def("items", a -> toLua(Observe.items(p(), Math.min(a.optdouble(1, 16), 32))));
        def("time", a -> toLua(Observe.state(bot, p()).getAsJsonObject("time")));
        def("job", a -> bot.job == null ? LuaValue.NIL : LuaValue.valueOf(bot.job.describe()));
        def("busy", a -> LuaValue.valueOf(bot.job != null));
        def("lastJob", a -> bot.lastOutcome == null ? LuaValue.NIL : toLua(outcomeJson(bot.lastOutcome)));
        def("container", a -> toLua(bot.containerView()));
        def("attackReady", a -> LuaValue.valueOf(p().getAttackStrengthScale(0.5f) >= 0.95f));
        def("canReach", a -> { int[] c = xyz(a, 1); return LuaValue.valueOf(p().isWithinBlockInteractionRange(new BlockPos(c[0], c[1], c[2]), 0)); });
        def("standable", a -> { int[] c = xyz(a, 1); return LuaValue.valueOf(Pathfinder.standable(p().level(), new BlockPos(c[0], c[1], c[2]))); });
        def("view", a -> toLua(Observe.view(p(), a.optint(1, 6))));
    }

    static JsonObject outcomeJson(Job.Outcome o) {
        JsonObject j = new JsonObject();
        j.addProperty("ok", o.ok());
        j.addProperty("reason", o.reason());
        if (o.data() != null) j.add("data", o.data());
        return j;
    }

    // ------------------------------------------------------------ JSON <-> Lua

    static LuaValue toLua(JsonElement e) {
        if (e == null || e.isJsonNull()) return LuaValue.NIL;
        if (e.isJsonObject()) {
            LuaTable t = new LuaTable();
            for (Map.Entry<String, JsonElement> en : e.getAsJsonObject().entrySet()) t.set(en.getKey(), toLua(en.getValue()));
            return t;
        }
        if (e.isJsonArray()) {
            LuaTable t = new LuaTable();
            int i = 1;
            for (JsonElement x : e.getAsJsonArray()) t.set(i++, toLua(x));
            return t;
        }
        JsonPrimitive p = e.getAsJsonPrimitive();
        if (p.isBoolean()) return LuaValue.valueOf(p.getAsBoolean());
        if (p.isNumber()) return LuaValue.valueOf(p.getAsDouble());
        return LuaValue.valueOf(p.getAsString());
    }
}
