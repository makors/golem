package dev.mca;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.*;

/**
 * One agent body: the real Minecraft client (ClientBot) or a server-side fake player used for arena
 * tests (FakeBot). This class holds what both share: who controls the body, the running script,
 * the current motor job, time control and the replay buffer. Subclasses do the actual input.
 *
 * Exactly one controller owns the body at a time: NONE, SCRIPT or MANUAL.
 */
public abstract class Bot {
    public enum Owner { NONE, SCRIPT, MANUAL }

    public final String name;
    public final EventLog events;

    public Owner owner = Owner.NONE;
    public LuaScript script;
    public boolean scriptPaused;
    public Job job;
    public Job.Outcome lastOutcome;
    public String lastAction = "";
    /** frozen_step: manual control freezes the world and steps it per action. realtime: world keeps running. */
    public String manualTimeMode = "frozen_step";
    /** Freeze the world whenever nothing controls the body (the LLM is thinking). */
    public boolean autoFreeze = true;
    /** The arena test bot must not freeze or unfreeze the shared world. */
    public boolean controlsTime = true;

    final ArrayDeque<JsonObject> replay = new ArrayDeque<>();
    final List<JsonObject> pendingHurts = new ArrayList<>();
    /** Ticks this body has lived through while the world ran (used to count steps). */
    public volatile long ticks;
    protected long lastChatTick = -100;
    protected float lastHealth = -1;

    protected Bot(String name, EventLog events) {
        this.name = name;
        this.events = events;
    }

    // ------------------------------------------------------------- side hooks

    /** The body, or null if it is not in the world. */
    public abstract Player player();

    public abstract JsonObject spawn();

    public abstract JsonObject respawn();

    /** Is the world frozen right now (as this side sees it)? */
    public abstract boolean worldFrozen();

    /** Does the game tick this tick (not frozen, or stepping)? */
    public abstract boolean runsNormally();

    protected abstract void setWorldFrozen(boolean frozen);

    /** Step a frozen world by n ticks. */
    public abstract void stepWorld(int n);

    // motor: what a player does with keys and mouse
    public abstract void look(float yaw, float pitch);

    public abstract void setMove(float forward, float strafe);

    public abstract void jumpOnce();

    public abstract void holdJump(boolean on);

    public abstract void sneak(boolean on);

    public abstract void sprint(boolean on);

    /** Release all keys and buttons. */
    protected abstract void releaseInputs();

    // actions; each returns a short result or throws ActionError with a reason a model can act on
    public abstract JsonObject attack(int entityId);

    public abstract JsonObject mine(int x, int y, int z);

    public abstract JsonObject place(int x, int y, int z, String item);

    public abstract JsonObject useOn(int x, int y, int z);

    public abstract JsonObject use(String item);

    public abstract JsonObject equip(String item);

    public abstract JsonObject craft(String item, int count);

    public abstract JsonObject toss(String item, int count);

    public abstract JsonObject openContainer(int x, int y, int z);

    public abstract JsonObject containerPut(String item, int count, int slot);

    public abstract JsonObject containerTake(String item, int count, int slot);

    public abstract JsonObject closeContainer();

    public abstract JsonObject containerView();

    /** What the crosshair is on, if this body has a view (the client). */
    public JsonObject crosshair() { return null; }

    protected abstract void sendChat(String message);

    // ------------------------------------------------------------------ body

    public Player requirePlayer() {
        Player p = player();
        if (p == null) throw new ActionError("the agent is not in the world; call spawn first");
        if (p.isDeadOrDying()) throw new ActionError("the agent is dead; call respawn first");
        return p;
    }

    public void lookAt(Vec3 v) {
        Player p = requirePlayer();
        Vec3 eye = p.getEyePosition();
        double dx = v.x - eye.x, dy = v.y - eye.y, dz = v.z - eye.z;
        double h = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, h));
        look(yaw, pitch);
    }

    public void lookAt(double x, double y, double z) { lookAt(new Vec3(x, y, z)); }

    // ------------------------------------------------------------ control

    public void setOwner(Owner o, String why) {
        if (owner == o) return;
        owner = o;
        JsonObject e = new JsonObject();
        e.addProperty("owner", o.name().toLowerCase());
        e.addProperty("why", why);
        events.emit("control", e);
        applyTime();
    }

    /** Freeze/unfreeze the world to match who is in control. */
    protected boolean timeShared() { return false; }

    public void applyTime() {
        if (!controlsTime) return;
        boolean freeze = switch (owner) {
            case SCRIPT -> scriptPaused && autoFreeze;
            case MANUAL -> manualTimeMode.equals("frozen_step");
            case NONE -> autoFreeze;
        };
        // With several agents the world's clock is shared: tell the server what we want even if the world
        // is already in that state (someone else may be holding it there), and let it decide.
        if (timeShared() || worldFrozen() != freeze) setWorldFrozen(freeze);
    }

    public void startScript(String name, String source, int budget) {
        if (script != null) endScript("replaced", "a new script was started");
        stopMotion();
        LuaScript s = new LuaScript(this, name, source, budget);
        script = s;
        scriptPaused = false;
        setOwner(Owner.SCRIPT, "script " + name + " started");
        applyTime();
        JsonObject e = new JsonObject();
        e.addProperty("script", name);
        events.emit("script_started", e);
        s.load(); // runs top level; may end the script on error
    }

    /** End the running script. reason: done, fail, error, budget, died, stopped, replaced, timeout. */
    public void endScript(String reason, String message) {
        LuaScript s = script;
        if (s == null) return;
        script = null;
        s.cancel();
        scriptPaused = false;
        stopMotion();
        JsonObject e = new JsonObject();
        e.addProperty("script", s.name);
        e.addProperty("reason", reason);
        e.addProperty("message", message == null ? "" : message);
        e.addProperty("ticks", s.ticksRun);
        JsonArray log = new JsonArray();
        for (String l : s.logTail()) log.add(l);
        e.add("log", log);
        Player p = player();
        if (p != null && !p.isDeadOrDying()) e.add("state", Observe.state(this, p));
        events.emit("script_end", e);
        if (owner == Owner.SCRIPT) setOwner(Owner.NONE, "script ended: " + reason);
    }

    /** Claude takes the wheel. mode=pause keeps the script for later; mode=stop ends it. */
    public JsonObject takeControl(String mode, String timeMode) {
        if (timeMode != null && !timeMode.isEmpty()) manualTimeMode = timeMode;
        if (script != null) {
            if ("stop".equals(mode)) endScript("stopped", "manual control taken");
            else { scriptPaused = true; stopMotion(); events.emit("script_paused", "script", script.name); }
        }
        stopMotion();
        setOwner(Owner.MANUAL, "manual control taken");
        applyTime();
        JsonObject o = control();
        Player p = player();
        if (p != null) o.add("state", Observe.state(this, p));
        return o;
    }

    /** Hand the body back: resume the paused script if there is one, else nobody controls it. */
    public JsonObject releaseControl(boolean resume) {
        stopMotion();
        if (script != null && resume) {
            scriptPaused = false;
            setOwner(Owner.SCRIPT, "script " + script.name + " resumed");
            events.emit("script_resumed", "script", script.name);
        } else {
            if (script != null) endScript("stopped", "control released without resume");
            setOwner(Owner.NONE, "manual control released");
        }
        applyTime();
        return control();
    }

    public JsonObject control() {
        JsonObject o = new JsonObject();
        o.addProperty("owner", owner.name().toLowerCase());
        o.addProperty("script", script == null ? null : script.name);
        o.addProperty("script_paused", scriptPaused);
        o.addProperty("manual_time_mode", manualTimeMode);
        o.addProperty("auto_freeze", autoFreeze);
        o.addProperty("world_frozen", worldFrozen());
        o.addProperty("job", job == null ? null : job.describe());
        return o;
    }

    public void stopMotion() {
        Player p = player();
        if (job != null) {
            if (p != null) job.cancel(this, p);
            job = null;
        }
        releaseInputs();
    }

    // --------------------------------------------------------------- tick

    /** Call once per game tick on the game thread. */
    public void tick() {
        Player p = player();
        if (p == null || p.isDeadOrDying()) return;
        if (!runsNormally()) return;
        ticks++;
        record(p);
        if (job != null) {
            Job.Outcome out = job.tick(this, p);
            if (out != null) {
                Job done = job;
                job = null;
                setMove(0, 0);
                holdJump(false);
                lastOutcome = out;
                JsonObject e = new JsonObject();
                e.addProperty("job", done.kind());
                e.addProperty("ok", out.ok());
                e.addProperty("reason", out.reason());
                if (out.data() != null) e.add("data", out.data());
                if (owner == Owner.SCRIPT && script != null) script.queueJobDone(done.kind(), out.ok(), out.reason());
                if (owner == Owner.MANUAL) events.emit("job_done", e);
            }
        }
        if (owner == Owner.SCRIPT && script != null && !scriptPaused) {
            List<JsonObject> hurts = new ArrayList<>(pendingHurts);
            pendingHurts.clear();
            script.tick(p, hurts);
        } else {
            pendingHurts.clear();
        }
    }

    private void record(Player p) {
        JsonObject r = new JsonObject();
        r.addProperty("t", ticks);
        r.addProperty("x", round(p.getX()));
        r.addProperty("y", round(p.getY()));
        r.addProperty("z", round(p.getZ()));
        r.addProperty("hp", round(p.getHealth()));
        r.addProperty("food", p.getFoodData().getFoodLevel());
        if (p.getAirSupply() < p.getMaxAirSupply()) r.addProperty("air", p.getAirSupply());
        r.addProperty("action", lastAction);
        if (job != null) r.addProperty("job", job.describe());
        StringBuilder threats = new StringBuilder();
        for (Entity e : Observe.mobs(p, 10, true)) {
            if (threats.length() > 0) threats.append(", ");
            threats.append(Observe.typeName(e)).append('@').append(round(e.distanceTo(p)));
        }
        r.addProperty("threats", threats.toString());
        replay.addLast(r);
        while (replay.size() > 200) replay.removeFirst();
        if (lastHealth >= 0 && p.getHealth() < lastHealth && p.getHealth() <= 6 && lastHealth > 6) {
            JsonObject e = new JsonObject();
            e.addProperty("health", p.getHealth());
            events.emit("low_health", e);
        }
        lastHealth = p.getHealth();
        // out of breath: a player sees the bubbles run out; tell the script once per dive
        if (p.getAirSupply() <= 0 && !drowningReported) {
            drowningReported = true;
            JsonObject e = new JsonObject();
            e.addProperty("health", p.getHealth());
            events.emit("drowning", e);
        } else if (p.getAirSupply() >= p.getMaxAirSupply()) drowningReported = false;
    }

    private boolean drowningReported;

    public static double round(double v) { return Math.round(v * 10) / 10.0; }

    /** InteractionResult has no readable name at runtime (obfuscated classes). */
    public static String resultName(net.minecraft.world.InteractionResult r) {
        if (r.consumesAction()) return "success";
        if (r == net.minecraft.world.InteractionResult.PASS) return "pass (nothing happened)";
        return "fail (cannot do that now)";
    }

    /** A chat message from another player (or agent) arrived. Goes to the event log and to the running script's onChat. */
    public void onChat(String from, String text, boolean direct) {
        JsonObject e = new JsonObject();
        e.addProperty("from", from);
        e.addProperty("text", text);
        if (direct) e.addProperty("direct", true);
        events.emit("chat", e);
        if (script != null) script.queueChat(from, text, direct);
    }

    public void onHurt(float amount, String source, Entity attacker) {
        JsonObject h = new JsonObject();
        h.addProperty("amount", amount);
        h.addProperty("source", source);
        if (attacker != null) {
            h.addProperty("attacker", Observe.typeName(attacker));
            h.addProperty("attacker_id", attacker.getId());
        }
        if (owner == Owner.MANUAL) events.emit("hurt", h);
        pendingHurts.add(h);
    }

    public void onDeath(Player p, String message) {
        JsonObject e = new JsonObject();
        e.addProperty("message", message);
        e.addProperty("x", round(p.getX()));
        e.addProperty("y", round(p.getY()));
        e.addProperty("z", round(p.getZ()));
        e.add("replay", replaySummary());
        events.emit("died", e);
        if (script != null) {
            try { script.fireDeath(); } catch (Throwable ignored) {}
            endScript("died", message);
        }
        if (job != null) { job.cancel(this, p); job = null; }
        releaseInputs();
        if (owner == Owner.MANUAL) applyTime(); else setOwner(Owner.NONE, "died");
    }

    /** Last ~10 seconds, every 5th tick plus every tick where health changed. */
    public JsonArray replaySummary() {
        JsonArray out = new JsonArray();
        double prevHp = -1;
        int i = 0;
        int n = replay.size();
        for (JsonObject r : replay) {
            double hp = r.get("hp").getAsDouble();
            if (i % 5 == 0 || hp != prevHp || i == n - 1) out.add(r);
            prevHp = hp;
            i++;
        }
        return out;
    }

    // ------------------------------------------------------------ shared actions

    public void setJob(Player p, Job j) {
        if (job != null) job.cancel(this, p);
        job = j;
        lastOutcome = null;
    }

    public JsonObject walkTo(double x, double y, double z, double range) {
        Player p = requirePlayer();
        lastAction = "walk_to " + (int) x + " " + (int) y + " " + (int) z;
        BlockPos goal = BlockPos.containing(x, y, z);
        if (p.blockPosition().distSqr(goal) > 96 * 96) throw new ActionError("target is more than 96 blocks away; walk in shorter legs");
        PathJob j = PathJob.create(p, goal, Math.max(range, 0.5));
        String why = range < 1.5 ? Pathfinder.whyNotStandable(p.level(), goal) : null;
        if (!j.reached && j.path.size() <= 1) {
            throw new ActionError("no path toward " + goal.toShortString() + " from " + p.blockPosition().toShortString()
                    + (why != null ? ": " + why : " (blocked by terrain, leaves or water; mine a way through, or pick another target)"));
        }
        setJob(p, j);
        JsonObject o = new JsonObject();
        o.addProperty("path_length", j.path.size());
        o.addProperty("full_path", j.reached);
        if (!j.reached) o.addProperty("note", "no full path; walking to the closest reachable spot" + (why != null ? " (" + why + ")" : ""));
        return o;
    }

    /** Walk until the block at x y z is within reach and in line of sight (to mine it or use it). */
    public JsonObject walkNear(int x, int y, int z) {
        Player p = requirePlayer();
        BlockPos target = new BlockPos(x, y, z);
        if (p.isWithinBlockInteractionRange(target, 0) && seesBlock(p, target)) {
            JsonObject o = new JsonObject();
            o.addProperty("already_in_reach", true);
            return o;
        }
        lastAction = "walk_near " + x + " " + y + " " + z;
        PathJob j = PathJob.createNear(p, target);
        if (!j.reached && j.path.size() <= 1) {
            BlockHitResult hit = p.level().clip(new ClipContext(p.getEyePosition(), Vec3.atCenterOf(target), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
            String blocker = hit.getType() == HitResult.Type.BLOCK && !hit.getBlockPos().equals(target)
                    ? "; from here the view is blocked by " + Observe.blockName(p.level().getBlockState(hit.getBlockPos())) + " at " + hit.getBlockPos().toShortString()
                    : "";
            throw new ActionError("cannot get within reach of " + target.toShortString() + " (no walkable spot with a clear view; mine toward it" + blocker + ")");
        }
        setJob(p, j);
        JsonObject o = new JsonObject();
        o.addProperty("path_length", j.path.size());
        o.addProperty("full_path", j.reached);
        return o;
    }

    public static boolean seesBlock(Player p, BlockPos pos) {
        BlockHitResult hit = p.level().clip(new ClipContext(p.getEyePosition(), Vec3.atCenterOf(pos), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        return hit.getType() != HitResult.Type.BLOCK || hit.getBlockPos().equals(pos);
    }

    public JsonObject select(int slot) {
        Player p = requirePlayer();
        if (slot < 0 || slot > 8) throw new ActionError("hotbar slot must be 0-8");
        p.getInventory().setSelectedSlot(slot);
        JsonObject o = new JsonObject();
        o.addProperty("held", Observe.itemName(p.getMainHandItem()));
        return o;
    }

    /** A private message to one player (/msg), the one command agents may use. */
    public JsonObject whisper(String to, String msg) {
        requirePlayer();
        if (!to.matches("[!-~&&[^\"\\\\]]{1,16}")) throw new ActionError("not a player name: " + to);
        if (ticks - lastChatTick < 20 && !worldFrozen()) throw new ActionError("chat is limited to once per second");
        lastChatTick = ticks;
        String m = msg.length() > 200 ? msg.substring(0, 200) : msg;
        // quoted, so names like Codex#2 work (an unquoted name allows only letters, digits and _-.+)
        sendCommand("msg \"" + to + "\" " + m.replace('\n', ' '));
        JsonObject o = new JsonObject();
        o.addProperty("to", to);
        o.addProperty("said", m);
        return o;
    }

    protected void sendCommand(String command) { throw new ActionError("whisper is not supported by this body"); }

    public JsonObject chat(String msg) {
        requirePlayer();
        if (ticks - lastChatTick < 20 && !worldFrozen()) throw new ActionError("chat is limited to once per second");
        lastChatTick = ticks;
        String m = msg.length() > 200 ? msg.substring(0, 200) : msg;
        while (m.startsWith("/")) m = m.substring(1);
        sendChat(m);
        JsonObject o = new JsonObject();
        o.addProperty("said", m);
        return o;
    }

    /** Raw movement input. forward/strafe in [-1, 1] (strafe +1 is left); it stays held until changed or stop(). */
    public void move(float forward, float strafe) {
        Player p = requirePlayer();
        if (job instanceof PathJob) setJob(p, null);
        setMove(Math.max(-1, Math.min(1, forward)), Math.max(-1, Math.min(1, strafe)));
        lastAction = "move " + forward + " " + strafe;
    }

    public void jump() {
        requirePlayer();
        jumpOnce();
    }

    public void checkBlockReach(Player p, BlockPos pos) {
        if (!p.isWithinBlockInteractionRange(pos, 0)) {
            throw new ActionError("out of reach (" + round(Math.sqrt(pos.distToCenterSqr(p.getEyePosition()))) + " blocks from eyes; reach is " + p.blockInteractionRange() + ")");
        }
    }

    public static final class ActionError extends RuntimeException {
        public ActionError(String m) { super(m, null, false, false); }
    }
}
