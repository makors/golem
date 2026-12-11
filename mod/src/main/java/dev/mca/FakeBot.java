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
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * A server-side Carpet fake player. Used for arena tests: no client, no rendering, fast.
 * Actions go through the server's player game mode, with the same reach and sight rules as the client.
 * Crafting and containers skip the menu clicks (the client body does them with real clicks).
 */
public final class FakeBot extends Bot {
    public final MinecraftServer server;
    BlockPos openContainer;

    public FakeBot(MinecraftServer server, String name, EventLog events) {
        super(name, events);
        this.server = server;
    }

    @Override public ServerPlayer player() { return server.getPlayerList().getPlayerByName(name); }

    ServerPlayer sp() { return (ServerPlayer) requirePlayer(); }

    EntityPlayerActionPack pack(Player p) { return ((ServerPlayerInterface) p).getActionPack(); }

    /** Spawn the fake player (at its saved position, or world spawn for a new player). */
    @Override public JsonObject spawn() {
        ServerPlayer p = player();
        if (p != null) {
            if (p.isDeadOrDying()) return respawn();
            return Observe.state(this, p);
        }
        ServerLevel level = server.overworld();
        BlockPos sp = level.getRespawnData().pos();
        level.getChunkAt(sp); // load it so the heightmap is real
        BlockPos top = level.getHeightmapPos(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, sp);
        return spawnAt(Vec3.atBottomCenterOf(top));
    }

    public JsonObject spawnAt(Vec3 pos) {
        boolean ok = EntityPlayerMPFake.createFake(name, server, pos, 0, 0, server.overworld().dimension(), GameType.SURVIVAL, false);
        if (!ok) throw new ActionError("could not spawn fake player " + name);
        events.emit("spawned", "name", name);
        applyTime();
        JsonObject o = new JsonObject();
        o.addProperty("spawned", name);
        o.addProperty("note", "player data loads on the next tick; call state() to see it");
        return o;
    }

    /** Respawn after death, like pressing Respawn on the death screen (bed or world spawn). */
    @Override public JsonObject respawn() {
        ServerPlayer p = player();
        if (p == null) return spawn();
        if (!p.isDeadOrDying() && !p.isRemoved()) return Observe.state(this, p);
        ServerPlayer np = server.getPlayerList().respawn(p, false, Entity.RemovalReason.KILLED);
        events.emit("respawned", "name", name);
        lastHealth = -1;
        return Observe.state(this, np);
    }

    public void despawn() {
        ServerPlayer p = player();
        if (p instanceof EntityPlayerMPFake f) f.kill(Component.literal("done"));
    }

    // ------------------------------------------------------------- time

    @Override public boolean worldFrozen() { return server.tickRateManager().isFrozen(); }

    @Override public boolean runsNormally() { return server.tickRateManager().runsNormally(); }

    @Override protected void setWorldFrozen(boolean frozen) { server.tickRateManager().setFrozen(frozen); }

    @Override public void stepWorld(int n) { server.tickRateManager().stepGameIfPaused(n); }

    // ------------------------------------------------------------- motor

    @Override public void look(float yaw, float pitch) { ServerPlayer p = player(); if (p != null) pack(p).look(yaw, pitch); }

    @Override public void lookAt(Vec3 v) { ServerPlayer p = player(); if (p != null) pack(p).lookAt(v); }

    @Override public void setMove(float forward, float strafe) {
        ServerPlayer p = player();
        if (p != null) pack(p).setForward(forward).setStrafing(strafe);
    }

    @Override public void jumpOnce() {
        ServerPlayer p = player();
        if (p != null) pack(p).start(EntityPlayerActionPack.ActionType.JUMP, EntityPlayerActionPack.Action.once());
    }

    @Override public void holdJump(boolean on) {
        ServerPlayer p = player();
        if (p == null) return;
        if (on) pack(p).start(EntityPlayerActionPack.ActionType.JUMP, EntityPlayerActionPack.Action.continuous());
        else pack(p).stopMovement(); // also releases jump
    }

    @Override public void sneak(boolean on) { ServerPlayer p = player(); if (p != null) pack(p).setSneaking(on); }

    @Override public void sprint(boolean on) { ServerPlayer p = player(); if (p != null) pack(p).setSprinting(on); }

    @Override protected void releaseInputs() {
        ServerPlayer p = player();
        if (p == null) return;
        EntityPlayerActionPack ap = pack(p);
        ap.stopAll();
        ap.setSneaking(false);
        ap.setSprinting(false);
        if (p.isUsingItem()) p.stopUsingItem();
    }

    // ------------------------------------------------------------ actions

    @Override public JsonObject mine(int x, int y, int z) {
        ServerPlayer p = sp();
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

    @Override public JsonObject attack(int entityId) {
        ServerPlayer p = sp();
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

    @Override public JsonObject place(int x, int y, int z, String item) {
        ServerPlayer p = sp();
        ServerLevel level = p.level();
        BlockPos target = new BlockPos(x, y, z);
        if (!level.getBlockState(target).canBeReplaced()) throw new ActionError("target " + x + " " + y + " " + z + " is occupied by " + Observe.blockName(level.getBlockState(target)));
        if (item != null && !item.isEmpty()) selectItem(p, item);
        ItemStack held = p.getMainHandItem();
        if (held.isEmpty()) throw new ActionError("nothing in hand to place");
        for (Direction d : PLACE_ORDER) {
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
            throw new ActionError("place failed (" + resultName(r) + "); is something standing there?");
        }
        throw new ActionError("no solid block next to the target within reach to place against");
    }

    static final Direction[] PLACE_ORDER = {Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST, Direction.UP};

    @Override public JsonObject useOn(int x, int y, int z) {
        ServerPlayer p = sp();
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
        o.addProperty("result", resultName(r));
        o.addProperty("block", Observe.blockName(level.getBlockState(pos)));
        o.addProperty("sleeping", p.isSleeping());
        return o;
    }

    @Override public JsonObject use(String item) {
        ServerPlayer p = sp();
        if (item != null && !item.isEmpty()) selectItem(p, item);
        ItemStack held = p.getMainHandItem();
        lastAction = "use " + Observe.itemName(held);
        InteractionResult r = p.gameMode.useItem(p, p.level(), held, InteractionHand.MAIN_HAND);
        JsonObject o = new JsonObject();
        o.addProperty("result", resultName(r));
        if (p.isUsingItem()) {
            setJob(p, new UseJob());
            o.addProperty("using", true);
        }
        return o;
    }

    @Override public JsonObject equip(String item) {
        ServerPlayer p = sp();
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

    @Override public JsonObject craft(String item, int count) {
        ServerPlayer p = sp();
        lastAction = "craft " + count + " " + item;
        return Crafting.craft(p, item, Math.max(1, count));
    }

    @Override public JsonObject toss(String item, int count) {
        ServerPlayer p = sp();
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

    @Override public JsonObject openContainer(int x, int y, int z) {
        ServerPlayer p = sp();
        BlockPos pos = new BlockPos(x, y, z);
        checkBlockReach(p, pos);
        if (container(p, pos) == null) throw new ActionError("no container at " + x + " " + y + " " + z);
        openContainer = pos;
        pack(p).lookAt(Vec3.atCenterOf(pos));
        lastAction = "open " + Observe.blockName(p.level().getBlockState(pos));
        return containerView();
    }

    @Override public JsonObject closeContainer() {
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

    @Override public JsonObject containerView() {
        ServerPlayer p = sp();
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

    @Override public JsonObject containerPut(String item, int count, int slot) {
        ServerPlayer p = sp();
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
        JsonObject o = containerView();
        o.addProperty("moved", count - left);
        return o;
    }

    @Override public JsonObject containerTake(String item, int count, int slot) {
        ServerPlayer p = sp();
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
        JsonObject o = containerView();
        o.addProperty("moved", count - left);
        return o;
    }

    @Override protected void sendChat(String m) {
        server.getPlayerList().broadcastSystemMessage(Component.literal("<" + name + "> " + m), false);
    }
}
