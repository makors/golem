package dev.mca;

import carpet.fakes.ServerPlayerInterface;
import carpet.helpers.EntityPlayerActionPack;
import carpet.patches.EntityPlayerMPFake;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.*;

/**
 * One agent-controlled fake player. Everything here runs on the server thread.
 * Exactly one controller owns the body at a time: NONE, SCRIPT or MANUAL.
 */
public final class Bot {
    public enum Owner { NONE, SCRIPT, MANUAL }

    public final MinecraftServer server;
    public final String name;
    public final EventLog events;

    public Owner owner = Owner.NONE;
    public LuaScript script;
    public boolean scriptPaused;
    public Job job;
    public String lastAction = "";
    /** frozen_step: manual control freezes the world and steps it per action. realtime: world keeps running. */
    public String manualTimeMode = "frozen_step";
    /** Freeze the world whenever nothing controls the body (the LLM is thinking). */
    public boolean autoFreeze = true;
    /** The arena test bot must not freeze or unfreeze the shared world. */
    public boolean controlsTime = true;

    final ArrayDeque<JsonObject> replay = new ArrayDeque<>();
    final List<JsonObject> pendingHurts = new ArrayList<>();
    BlockPos openContainer;
    long ticks;
    private long lastChatTick = -100;
    private float lastHealth = -1;

    public Bot(MinecraftServer server, String name, EventLog events) {
        this.server = server;
        this.name = name;
        this.events = events;
    }

    // ------------------------------------------------------------------ body

    public ServerPlayer player() {
        return server.getPlayerList().getPlayerByName(name);
    }

    public ServerPlayer requirePlayer() {
        ServerPlayer p = player();
        if (p == null) throw new ActionError("the agent is not in the world; call spawn first");
        if (p.isDeadOrDying()) throw new ActionError("the agent is dead; call respawn first");
        return p;
    }

    public EntityPlayerActionPack pack(ServerPlayer p) {
        return ((ServerPlayerInterface) p).getActionPack();
    }

    /** Spawn the fake player (at its saved position, or world spawn for a new player). */
    public JsonObject spawn() {
        ServerPlayer p = player();
        if (p != null) {
            if (p.isDeadOrDying()) return respawn();
            return Observe.state(this, p);
        }
        ServerLevel level = server.overworld();
        BlockPos sp = level.getRespawnData().pos();
        level.getChunkAt(sp); // load it so the heightmap is real
        BlockPos top = level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, sp);
        Vec3 pos = Vec3.atBottomCenterOf(top);
        boolean ok = EntityPlayerMPFake.createFake(name, server, pos, 0, 0, level.dimension(), GameType.SURVIVAL, false);
        if (!ok) throw new ActionError("could not spawn fake player " + name);
        events.emit("spawned", "name", name);
        applyTime();
        JsonObject o = new JsonObject();
        o.addProperty("spawned", name);
        o.addProperty("note", "player data loads on the next tick; call state() to see it");
        return o;
    }

    /** Respawn after death, like pressing Respawn on the death screen (bed or world spawn). */
    public JsonObject respawn() {
        ServerPlayer p = player();
        if (p == null) return spawn();
        if (!p.isDeadOrDying() && !p.isRemoved()) return Observe.state(this, p);
        ServerPlayer np = server.getPlayerList().respawn(p, false, Entity.RemovalReason.KILLED);
        events.emit("respawned", "name", name);
        lastHealth = -1;
        return Observe.state(this, np);
    }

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
    public void applyTime() {
        if (!controlsTime) return;
        var trm = server.tickRateManager();
        boolean freeze = switch (owner) {
            case SCRIPT -> scriptPaused && autoFreeze;
            case MANUAL -> manualTimeMode.equals("frozen_step");
            case NONE -> autoFreeze;
        };
        if (trm.isFrozen() != freeze) trm.setFrozen(freeze);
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
        ServerPlayer p = player();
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
        ServerPlayer p = player();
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
        o.addProperty("world_frozen", server.tickRateManager().isFrozen());
        o.addProperty("job", job == null ? null : job.describe());
        return o;
    }

    public void stopMotion() {
        if (job != null) {
            ServerPlayer p = player();
            if (p != null) job.cancel(this, p);
            job = null;
        }
        ServerPlayer p = player();
        if (p != null) {
            EntityPlayerActionPack ap = pack(p);
            ap.stopAll();
            ap.setSneaking(false);
            ap.setSprinting(false);
            if (p.isUsingItem()) p.stopUsingItem();
        }
    }

    // --------------------------------------------------------------- tick

    public void tick() {
        ServerPlayer p = player();
        if (p == null || p.isDeadOrDying()) return;
        if (!server.tickRateManager().runsNormally()) return;
        ticks++;
        record(p);
        if (job != null) {
            Job.Outcome out = job.tick(this, p);
            if (out != null) {
                Job done = job;
                job = null;
                pack(p).stopMovement();
                JsonObject e = new JsonObject();
                e.addProperty("job", done.kind());
                e.addProperty("ok", out.ok());
                e.addProperty("reason", out.reason());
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

    private void record(ServerPlayer p) {
        JsonObject r = new JsonObject();
        r.addProperty("t", ticks);
        r.addProperty("x", round(p.getX()));
        r.addProperty("y", round(p.getY()));
        r.addProperty("z", round(p.getZ()));
        r.addProperty("hp", round(p.getHealth()));
        r.addProperty("food", p.getFoodData().getFoodLevel());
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
    }

    static double round(double v) { return Math.round(v * 10) / 10.0; }

    public void onHurt(DamageSource src, float amount) {
        JsonObject h = new JsonObject();
        h.addProperty("amount", amount);
        h.addProperty("source", src.getMsgId());
        Entity attacker = src.getEntity();
        if (attacker != null) {
            h.addProperty("attacker", Observe.typeName(attacker));
            h.addProperty("attacker_id", attacker.getId());
        }
        pendingHurts.add(h);
    }

    public void onDeath(ServerPlayer p, DamageSource src) {
        JsonObject e = new JsonObject();
        e.addProperty("message", src.getLocalizedDeathMessage(p).getString());
        e.addProperty("x", round(p.getX()));
        e.addProperty("y", round(p.getY()));
        e.addProperty("z", round(p.getZ()));
        e.add("replay", replaySummary());
        events.emit("died", e);
        if (script != null) {
            try { script.fireDeath(); } catch (Throwable ignored) {}
            endScript("died", e.get("message").getAsString());
        }
        job = null;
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

    // ------------------------------------------------------------ actions
    // Each returns a short result object or throws ActionError with a reason a model can act on.

    public void setJob(ServerPlayer p, Job j) {
        if (job != null) job.cancel(this, p);
        job = j;
    }

    public JsonObject walkTo(double x, double y, double z, double range) {
        ServerPlayer p = requirePlayer();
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
        ServerPlayer p = requirePlayer();
        BlockPos target = new BlockPos(x, y, z);
        if (p.isWithinBlockInteractionRange(target, 0) && seesBlock(p, target)) {
            JsonObject o = new JsonObject();
            o.addProperty("already_in_reach", true);
            return o;
        }
        lastAction = "walk_near " + x + " " + y + " " + z;
        PathJob j = PathJob.createNear(p, target);
        if (!j.reached && j.path.size() <= 1) {
            throw new ActionError("cannot get within reach of " + target.toShortString() + " (no walkable spot with a clear view; mine toward it)");
        }
        setJob(p, j);
        JsonObject o = new JsonObject();
        o.addProperty("path_length", j.path.size());
        o.addProperty("full_path", j.reached);
        return o;
    }

    static boolean seesBlock(ServerPlayer p, BlockPos pos) {
        BlockHitResult hit = p.level().clip(new ClipContext(p.getEyePosition(), Vec3.atCenterOf(pos), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        return hit.getType() != HitResult.Type.BLOCK || hit.getBlockPos().equals(pos);
    }

    public JsonObject mine(int x, int y, int z) {
        ServerPlayer p = requirePlayer();
        BlockPos pos = new BlockPos(x, y, z);
        lastAction = "mine " + x + " " + y + " " + z;
        BlockState s = p.level().getBlockState(pos);
        if (s.isAir()) throw new ActionError("block at " + x + " " + y + " " + z + " is already air");
        checkBlockReach(p, pos);
        setJob(p, new MineJob(pos));
        JsonObject o = new JsonObject();
        o.addProperty("mining", Observe.blockName(s));
        return o;
    }

    public JsonObject attack(int entityId) {
        ServerPlayer p = requirePlayer();
        Entity e = p.level().getEntity(entityId);
        if (e == null || !e.isAlive()) throw new ActionError("no living entity with id " + entityId);
        if (!p.isWithinEntityInteractionRange(e, 0)) throw new ActionError("out of reach (" + round(p.distanceTo(e)) + " blocks; reach is " + p.entityInteractionRange() + ")");
        Vec3 aim = e.getBoundingBox().getCenter();
        BlockHitResult hit = p.level().clip(new ClipContext(p.getEyePosition(), aim, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        if (hit.getType() != HitResult.Type.MISS) throw new ActionError("a block is in the way");
        pack(p).lookAt(aim);
        float strength = p.getAttackStrengthScale(0.5f);
        lastAction = "attack " + Observe.typeName(e);
        p.attack(e);
        p.swing(InteractionHand.MAIN_HAND, true);
        p.resetAttackStrengthTicker();
        JsonObject o = new JsonObject();
        o.addProperty("target", Observe.typeName(e));
        o.addProperty("strength", round(strength));
        if (e instanceof LivingEntity le) o.addProperty("target_health", round(le.getHealth()));
        o.addProperty("target_dead", !e.isAlive());
        return o;
    }

    public JsonObject place(int x, int y, int z, String item) {
        ServerPlayer p = requirePlayer();
        ServerLevel level = p.level();
        BlockPos target = new BlockPos(x, y, z);
        if (!level.getBlockState(target).canBeReplaced()) throw new ActionError("target " + x + " " + y + " " + z + " is occupied by " + Observe.blockName(level.getBlockState(target)));
        if (item != null && !item.isEmpty()) selectItem(p, item);
        ItemStack held = p.getMainHandItem();
        if (held.isEmpty()) throw new ActionError("nothing in hand to place");
        Direction[] order = {Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST, Direction.UP};
        for (Direction d : order) {
            BlockPos support = target.relative(d);
            BlockState ss = level.getBlockState(support);
            if (ss.getCollisionShape(level, support).isEmpty()) continue;
            if (!p.isWithinBlockInteractionRange(support, 0)) continue;
            Direction face = d.getOpposite();
            Vec3 hitVec = Vec3.atCenterOf(support).add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
            pack(p).lookAt(hitVec);
            BlockHitResult bhr = new BlockHitResult(hitVec, face, support, false);
            lastAction = "place " + Observe.itemName(held) + " at " + x + " " + y + " " + z;
            boolean wasSneaking = p.isShiftKeyDown();
            p.setShiftKeyDown(true); // so clicking a chest/table places instead of opening it
            InteractionResult r = p.gameMode.useItemOn(p, level, held, InteractionHand.MAIN_HAND, bhr);
            p.setShiftKeyDown(wasSneaking);
            if (!level.getBlockState(target).canBeReplaced()) {
                p.swing(InteractionHand.MAIN_HAND, true);
                JsonObject o = new JsonObject();
                o.addProperty("placed", Observe.blockName(level.getBlockState(target)));
                return o;
            }
            throw new ActionError("place failed (" + r + "); is something standing there?");
        }
        throw new ActionError("no solid block next to the target within reach to place against");
    }

    /** Right-click a block (door, bed, lever, crafting table does nothing). */
    public JsonObject useOn(int x, int y, int z) {
        ServerPlayer p = requirePlayer();
        ServerLevel level = p.level();
        BlockPos pos = new BlockPos(x, y, z);
        checkBlockReach(p, pos);
        Vec3 c = Vec3.atCenterOf(pos);
        Direction face = Direction.getApproximateNearest(p.getEyePosition().subtract(c));
        Vec3 hitVec = c.add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
        pack(p).lookAt(hitVec);
        lastAction = "use_on " + x + " " + y + " " + z;
        InteractionResult r = p.gameMode.useItemOn(p, level, p.getMainHandItem(), InteractionHand.MAIN_HAND, new BlockHitResult(hitVec, face, pos, false));
        p.swing(InteractionHand.MAIN_HAND, true);
        JsonObject o = new JsonObject();
        o.addProperty("result", r.toString());
        o.addProperty("block", Observe.blockName(level.getBlockState(pos)));
        o.addProperty("sleeping", p.isSleeping());
        return o;
    }

    /** Use the held item (eat, drink, throw, equip armor). Long uses run as a job. */
    public JsonObject use(String item) {
        ServerPlayer p = requirePlayer();
        if (item != null && !item.isEmpty()) selectItem(p, item);
        ItemStack held = p.getMainHandItem();
        lastAction = "use " + Observe.itemName(held);
        InteractionResult r = p.gameMode.useItem(p, p.level(), held, InteractionHand.MAIN_HAND);
        JsonObject o = new JsonObject();
        o.addProperty("result", r.toString());
        if (p.isUsingItem()) {
            setJob(p, new UseJob());
            o.addProperty("using", true);
        }
        return o;
    }

    public JsonObject select(int slot) {
        ServerPlayer p = requirePlayer();
        if (slot < 0 || slot > 8) throw new ActionError("hotbar slot must be 0-8");
        p.getInventory().setSelectedSlot(slot);
        JsonObject o = new JsonObject();
        o.addProperty("held", Observe.itemName(p.getMainHandItem()));
        return o;
    }

    /** Put an item in the main hand, moving it to the hotbar if needed (as a player would in the inventory screen). */
    public JsonObject equip(String item) {
        ServerPlayer p = requirePlayer();
        selectItem(p, item);
        JsonObject o = new JsonObject();
        o.addProperty("held", Observe.itemName(p.getMainHandItem()));
        return o;
    }

    void selectItem(ServerPlayer p, String item) {
        Inventory inv = p.getInventory();
        int slot = -1;
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            if (Names.itemMatches(inv.getItem(i), item)) { slot = i; break; }
        }
        if (slot < 0) throw new ActionError("no " + item + " in inventory");
        if (slot < 9) inv.setSelectedSlot(slot);
        else inv.pickSlot(slot);
    }

    public JsonObject craft(String item, int count) {
        ServerPlayer p = requirePlayer();
        lastAction = "craft " + count + " " + item;
        return Crafting.craft(p, item, Math.max(1, count));
    }

    public JsonObject toss(String item, int count) {
        ServerPlayer p = requirePlayer();
        Inventory inv = p.getInventory();
        int left = count;
        for (int i = 0; i < Inventory.INVENTORY_SIZE && left > 0; i++) {
            ItemStack s = inv.getItem(i);
            if (!Names.itemMatches(s, item)) continue;
            ItemStack taken = s.split(Math.min(left, s.getCount()));
            left -= taken.getCount();
            p.drop(taken, false, true);
        }
        JsonObject o = new JsonObject();
        o.addProperty("dropped", count - left);
        return o;
    }

    public JsonObject openContainer(int x, int y, int z) {
        ServerPlayer p = requirePlayer();
        BlockPos pos = new BlockPos(x, y, z);
        checkBlockReach(p, pos);
        if (container(p, pos) == null) throw new ActionError("no container at " + x + " " + y + " " + z);
        openContainer = pos;
        pack(p).lookAt(Vec3.atCenterOf(pos));
        lastAction = "open " + Observe.blockName(p.level().getBlockState(pos));
        return containerView(p);
    }

    public JsonObject closeContainer() {
        openContainer = null;
        JsonObject o = new JsonObject();
        o.addProperty("closed", true);
        return o;
    }

    Container container(ServerPlayer p, BlockPos pos) {
        ServerLevel level = p.level();
        BlockState s = level.getBlockState(pos);
        if (s.getBlock() instanceof ChestBlock cb) return ChestBlock.getContainer(cb, s, level, pos, true);
        BlockEntity be = level.getBlockEntity(pos);
        return be instanceof Container c ? c : null;
    }

    Container requireOpen(ServerPlayer p) {
        if (openContainer == null) throw new ActionError("no container open; call open_container first");
        if (!p.isWithinBlockInteractionRange(openContainer, 1.0)) { openContainer = null; throw new ActionError("walked away from the container; it closed"); }
        Container c = container(p, openContainer);
        if (c == null) { openContainer = null; throw new ActionError("the container is gone"); }
        return c;
    }

    public JsonObject containerView(ServerPlayer p) {
        Container c = requireOpen(p);
        JsonObject o = new JsonObject();
        o.addProperty("container", Observe.blockName(p.level().getBlockState(openContainer)));
        JsonArray slots = new JsonArray();
        for (int i = 0; i < c.getContainerSize(); i++) {
            ItemStack s = c.getItem(i);
            if (s.isEmpty()) continue;
            JsonObject so = new JsonObject();
            so.addProperty("slot", i);
            so.addProperty("item", Observe.itemName(s));
            so.addProperty("count", s.getCount());
            slots.add(so);
        }
        o.add("slots", slots);
        o.addProperty("size", c.getContainerSize());
        if (c.getContainerSize() == 3) o.addProperty("furnace_slots", "0=input 1=fuel 2=output");
        return o;
    }

    /** Move items from the player's inventory into the open container (slot -1 = any). */
    public JsonObject containerPut(String item, int count, int slot) {
        ServerPlayer p = requirePlayer();
        Container c = requireOpen(p);
        Inventory inv = p.getInventory();
        int left = count;
        for (int i = 0; i < Inventory.INVENTORY_SIZE && left > 0; i++) {
            ItemStack s = inv.getItem(i);
            if (!Names.itemMatches(s, item)) continue;
            for (int j = 0; j < c.getContainerSize() && left > 0 && !s.isEmpty(); j++) {
                if (slot >= 0 && j != slot) continue;
                if (c.getContainerSize() == 3 && slot < 0 && j == 2) continue; // never into furnace output
                ItemStack t = c.getItem(j);
                if (!c.canPlaceItem(j, s)) continue;
                if (t.isEmpty()) {
                    int n = Math.min(left, Math.min(s.getCount(), s.getMaxStackSize()));
                    c.setItem(j, s.split(n));
                    left -= n;
                } else if (ItemStack.isSameItemSameComponents(s, t) && t.getCount() < t.getMaxStackSize()) {
                    int n = Math.min(left, Math.min(s.getCount(), t.getMaxStackSize() - t.getCount()));
                    t.grow(n);
                    s.shrink(n);
                    left -= n;
                }
            }
        }
        c.setChanged();
        lastAction = "container_put " + item;
        JsonObject o = containerView(p);
        o.addProperty("moved", count - left);
        return o;
    }

    /** Take items out of the open container (slot -1 = any slot with that item; item "*" = anything). */
    public JsonObject containerTake(String item, int count, int slot) {
        ServerPlayer p = requirePlayer();
        Container c = requireOpen(p);
        int left = count;
        for (int j = 0; j < c.getContainerSize() && left > 0; j++) {
            if (slot >= 0 && j != slot) continue;
            ItemStack t = c.getItem(j);
            if (t.isEmpty()) continue;
            if (!"*".equals(item) && !Names.itemMatches(t, item)) continue;
            ItemStack taken = t.split(Math.min(left, t.getCount()));
            int n = taken.getCount();
            p.getInventory().add(taken);
            if (!taken.isEmpty()) { t.grow(taken.getCount()); n -= taken.getCount(); left -= n; break; }
            left -= n;
        }
        c.setChanged();
        lastAction = "container_take " + item;
        JsonObject o = containerView(p);
        o.addProperty("moved", count - left);
        return o;
    }

    public JsonObject chat(String msg) {
        ServerPlayer p = requirePlayer();
        if (ticks - lastChatTick < 20) throw new ActionError("chat is limited to once per second");
        lastChatTick = ticks;
        String m = msg.length() > 200 ? msg.substring(0, 200) : msg;
        server.getPlayerList().broadcastSystemMessage(Component.literal("<" + p.getGameProfile().name() + "> " + m), false);
        JsonObject o = new JsonObject();
        o.addProperty("said", m);
        return o;
    }

    public void lookAt(double x, double y, double z) {
        ServerPlayer p = requirePlayer();
        pack(p).lookAt(new Vec3(x, y, z));
    }

    public void look(float yaw, float pitch) {
        ServerPlayer p = requirePlayer();
        pack(p).look(yaw, pitch);
    }

    /** Raw movement input. forward/strafe in [-1, 1]; it stays held until changed or stop(). */
    public void move(float forward, float strafe) {
        ServerPlayer p = requirePlayer();
        if (job instanceof PathJob) setJob(p, null);
        pack(p).setForward(Math.max(-1, Math.min(1, forward))).setStrafing(Math.max(-1, Math.min(1, strafe)));
        lastAction = "move " + forward + " " + strafe;
    }

    public void jump() {
        ServerPlayer p = requirePlayer();
        pack(p).start(EntityPlayerActionPack.ActionType.JUMP, EntityPlayerActionPack.Action.once());
    }

    public void sneak(boolean on) { pack(requirePlayer()).setSneaking(on); }

    public void sprint(boolean on) { pack(requirePlayer()).setSprinting(on); }

    void checkBlockReach(ServerPlayer p, BlockPos pos) {
        if (!p.isWithinBlockInteractionRange(pos, 0)) {
            throw new ActionError("out of reach (" + round(Math.sqrt(pos.distToCenterSqr(p.getEyePosition()))) + " blocks from eyes; reach is " + p.blockInteractionRange() + ")");
        }
    }

    public static final class ActionError extends RuntimeException {
        public ActionError(String m) { super(m, null, false, false); }
    }
}
