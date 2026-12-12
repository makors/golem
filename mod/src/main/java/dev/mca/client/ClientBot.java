package dev.mca.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import dev.mca.*;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DeathScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.AbstractFurnaceMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * The agent's body is this Minecraft client. Everything goes through what a player has: movement keys
 * (AgentInput), the mouse (yaw/pitch), left and right click on whatever is under the crosshair
 * (MultiPlayerGameMode, the same calls vanilla makes for a click), hotbar keys, and clicks in inventory
 * and container screens. All of it runs on the client thread.
 */
public final class ClientBot extends Bot {
    final Minecraft mc = Minecraft.getInstance();
    public final AgentInput input = new AgentInput();
    /** Keep right click held (eating, drinking, drawing a bow). Read by GameModeMixin. */
    public boolean holdUse;
    BlockPos openedAt;
    private boolean deadReported, wasConnected;
    private float hurtHealth = -1;
    private ItemStack lastHand;
    private int lastSlot;
    long connectAttempt;

    public ClientBot(String name, EventLog events) { super(name, events); }

    @Override public LocalPlayer player() { return mc.level == null ? null : mc.player; }

    LocalPlayer lp() { return (LocalPlayer) requirePlayer(); }

    static String serverAddress() { return McaMod.env("MCA_SERVER", "127.0.0.1:25565"); }

    // ------------------------------------------------------------- session

    @Override public JsonObject spawn() {
        LocalPlayer p = player();
        if (p != null) {
            if (p.isDeadOrDying()) return respawn();
            return Observe.state(this, p);
        }
        connect();
        JsonObject o = new JsonObject();
        o.addProperty("connecting", serverAddress());
        o.addProperty("note", "joining takes a few seconds; call state() to see when the body is in the world");
        return o;
    }

    void connect() {
        connectAttempt = System.currentTimeMillis();
        String addr = serverAddress();
        ConnectScreen.startConnecting(new TitleScreen(), mc, ServerAddress.parseString(addr),
                new ServerData("Golem", addr, ServerData.Type.OTHER), false, null);
    }

    @Override public JsonObject respawn() {
        LocalPlayer p = player();
        if (p == null) return spawn();
        if (!p.isDeadOrDying() && !(mc.screen instanceof DeathScreen)) return Observe.state(this, p);
        p.respawn();
        mc.setScreen(null);
        events.emit("respawned", "name", name);
        lastHealth = -1;
        hurtHealth = -1;
        JsonObject o = new JsonObject();
        o.addProperty("respawning", true);
        return o;
    }

    // ------------------------------------------------------------- time

    // A freeze/unfreeze we asked for and the server has not confirmed yet (a round trip), so results don't show a stale state.
    private Boolean pendingFrozen;
    private long pendingSince;

    @Override public boolean worldFrozen() {
        boolean actual = mc.level != null && mc.level.tickRateManager().isFrozen();
        if (pendingFrozen != null) {
            if (pendingFrozen == actual || System.currentTimeMillis() - pendingSince > 3000) pendingFrozen = null;
            else return pendingFrozen;
        }
        return actual;
    }

    @Override public boolean runsNormally() { return mc.level != null && mc.level.tickRateManager().runsNormally(); }

    @Override protected void setWorldFrozen(boolean frozen) {
        if (mc.getConnection() != null && ClientPlayNetworking.canSend(TimePayload.TYPE)) {
            pendingFrozen = frozen;
            pendingSince = System.currentTimeMillis();
            ClientPlayNetworking.send(new TimePayload(frozen ? TimePayload.FREEZE : TimePayload.UNFREEZE, 0));
        }
    }

    @Override public void stepWorld(int n) {
        if (mc.getConnection() != null && ClientPlayNetworking.canSend(TimePayload.TYPE))
            ClientPlayNetworking.send(new TimePayload(TimePayload.STEP, n));
    }

    // ------------------------------------------------------------- tick

    /** Every client tick: keep our input installed, notice hurt/death/disconnect, then run jobs and scripts. */
    public void clientTick() {
        LocalPlayer p = mc.player;
        if (p == null || mc.level == null) {
            if (wasConnected) {
                wasConnected = false;
                job = null;
                events.emit("disconnected", "server", serverAddress());
            }
            return;
        }
        if (!wasConnected) {
            wasConnected = true;
            events.emit("connected", "server", serverAddress());
            applyTime();
        }
        if (p.input != input) p.input = input;
        ItemStack hand = p.getMainHandItem();
        if (lastHand != null && !lastHand.isEmpty() && lastHand.isDamageableItem() && hand.isEmpty()
                && p.getInventory().getSelectedSlot() == lastSlot) {
            JsonObject e = new JsonObject();
            e.addProperty("item", Observe.itemName(lastHand));
            events.emit("tool_broke", e);
            if (script != null) script.note("your " + Observe.itemName(lastHand) + " broke");
        }
        lastHand = hand.copy();
        lastSlot = p.getInventory().getSelectedSlot();
        float hp = p.getHealth();
        if (hurtHealth >= 0 && hp < hurtHealth && runsNormally()) {
            DamageSource src = p.getLastDamageSource();
            onHurt(hurtHealth - hp, src == null ? "unknown" : src.getMsgId(), src == null ? null : src.getEntity());
        }
        hurtHealth = hp;
        boolean dead = p.isDeadOrDying() || mc.screen instanceof DeathScreen;
        if (dead && !deadReported) {
            deadReported = true;
            String msg = mc.screen instanceof DeathScreen ds ? ((dev.mca.client.mixin.DeathScreenAccess) ds).mca$cause().getString() : "died";
            holdUse = false;
            onDeath(p, msg);
        } else if (!dead) deadReported = false;
        tick();
    }

    // ------------------------------------------------------------- motor

    @Override public void look(float yaw, float pitch) {
        LocalPlayer p = player();
        if (p == null) return;
        p.setYRot(yaw);
        p.setXRot(Math.max(-90, Math.min(90, pitch)));
        p.setYHeadRot(yaw);
    }

    @Override public void setMove(float forward, float strafe) { input.forward = forward; input.strafe = strafe; }

    @Override public void jumpOnce() { input.jumpOnce = true; }

    @Override public void holdJump(boolean on) { input.jumpHeld = on; }

    @Override public void sneak(boolean on) { input.sneak = on; }

    @Override public void sprint(boolean on) { input.sprint = on; }

    @Override protected void releaseInputs() {
        input.reset();
        holdUse = false;
        LocalPlayer p = player();
        if (p != null && mc.gameMode != null) {
            if (p.isUsingItem()) mc.gameMode.releaseUsingItem(p);
            if (mc.gameMode.isDestroying()) mc.gameMode.stopDestroyBlock();
        }
    }

    /** Look at a point and return what the crosshair is on (vanilla picking, same as the player sees). */
    HitResult aim(Vec3 v) {
        lookAt(v);
        mc.gameRenderer.pick(1.0f);
        return mc.hitResult;
    }

    static String describeHit(Minecraft mc, HitResult h) {
        if (h instanceof EntityHitResult eh) return Observe.typeName(eh.getEntity()) + " (id " + eh.getEntity().getId() + ")";
        if (h instanceof BlockHitResult bh && h.getType() == HitResult.Type.BLOCK)
            return Observe.blockName(mc.level.getBlockState(bh.getBlockPos())) + " at " + bh.getBlockPos().toShortString();
        return "nothing";
    }

    @Override public JsonObject crosshair() {
        HitResult h = mc.hitResult;
        JsonObject o = new JsonObject();
        if (h instanceof EntityHitResult eh) {
            o.addProperty("entity", Observe.typeName(eh.getEntity()));
            o.addProperty("id", eh.getEntity().getId());
        } else if (h instanceof BlockHitResult bh && h.getType() == HitResult.Type.BLOCK) {
            BlockPos b = bh.getBlockPos();
            o.addProperty("block", Observe.blockName(mc.level.getBlockState(b)));
            o.addProperty("pos", b.getX() + " " + b.getY() + " " + b.getZ());
            o.addProperty("face", bh.getDirection().getName());
        } else o.addProperty("nothing", true);
        return o;
    }

    // ------------------------------------------------------------ actions

    @Override public JsonObject attack(int entityId) {
        LocalPlayer p = lp();
        Entity e = mc.level.getEntity(entityId);
        if (e == null || !e.isAlive()) throw new ActionError("no living entity with id " + entityId);
        if (!p.isWithinEntityInteractionRange(e, 0)) throw new ActionError("out of reach (" + round(p.distanceTo(e)) + " blocks; reach is " + p.entityInteractionRange() + ")");
        HitResult h = aim(e.getBoundingBox().getCenter());
        if (!(h instanceof EntityHitResult eh) || eh.getEntity() != e) {
            throw new ActionError("the crosshair is on " + describeHit(mc, h) + ", not on the " + Observe.typeName(e) + " (something is in the way)");
        }
        float strength = p.getAttackStrengthScale(0.5f);
        lastAction = "attack " + Observe.typeName(e);
        mc.gameMode.attack(p, e);
        p.swing(InteractionHand.MAIN_HAND);
        JsonObject o = new JsonObject();
        o.addProperty("target", Observe.typeName(e));
        o.addProperty("strength", round(strength));
        if (e instanceof LivingEntity le) o.addProperty("target_health_before", round(le.getHealth()));
        return o;
    }

    @Override public JsonObject mine(int x, int y, int z) {
        LocalPlayer p = lp();
        BlockPos pos = new BlockPos(x, y, z);
        lastAction = "mine " + x + " " + y + " " + z;
        BlockState s = mc.level.getBlockState(pos);
        if (s.isAir()) throw new ActionError("block at " + x + " " + y + " " + z + " is already air");
        checkBlockReach(p, pos);
        setJob(p, new ClientMineJob(pos));
        JsonObject o = new JsonObject();
        o.addProperty("mining", Observe.blockName(s));
        return o;
    }

    /** Blocks that open or toggle on right click; placing against them would use them instead. */
    static final Set<String> INTERACTIVE = Set.of("crafting_table", "chest", "trapped_chest", "barrel", "furnace", "blast_furnace",
            "smoker", "ender_chest", "anvil", "chipped_anvil", "damaged_anvil", "enchanting_table", "lever", "loom", "cartography_table",
            "stonecutter", "grindstone", "smithing_table", "brewing_stand", "hopper", "dispenser", "dropper", "note_block",
            "repeater", "comparator", "crafter", "bell", "beacon", "lectern", "jukebox", "composter", "cake");

    static boolean interactive(BlockState s) {
        String n = Observe.blockName(s);
        return INTERACTIVE.contains(n) || n.endsWith("_door") || n.endsWith("_trapdoor") || n.endsWith("_bed")
                || n.endsWith("_button") || n.endsWith("_fence_gate") || n.endsWith("shulker_box") || n.endsWith("_sign");
    }

    static final Direction[] PLACE_ORDER = {Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST, Direction.UP};

    // Probe the centre first, then inset corners when a block hides part of the face.
    // Every probe uses the real crosshair. Only the winning hit gets a click.
    private static final double[][] FACE_PROBES = {{0, 0}, {-.36, -.36}, {.36, -.36}, {-.36, .36}, {.36, .36}};

    @Override public JsonObject place(int x, int y, int z, String item) {
        LocalPlayer p = lp();
        BlockPos target = new BlockPos(x, y, z);
        BlockState ts = mc.level.getBlockState(target);
        if (!ts.canBeReplaced()) throw new ActionError("target " + x + " " + y + " " + z + " is occupied by " + Observe.blockName(ts));
        if (item != null && !item.isEmpty()) selectItem(p, item);
        ItemStack held = p.getMainHandItem();
        if (held.isEmpty()) throw new ActionError("nothing in hand to place");
        String why = "no solid block next to the target within reach to place against";
        for (Direction d : PLACE_ORDER) {
            BlockPos support = target.relative(d);
            BlockState ss = mc.level.getBlockState(support);
            if (ss.getCollisionShape(mc.level, support).isEmpty() || interactive(ss)) continue;
            if (!p.isWithinBlockInteractionRange(support, 0)) continue;
            Direction face = d.getOpposite();
            Vec3 hitVec = Vec3.atCenterOf(support).add(face.getStepX() * 0.5, face.getStepY() * 0.5, face.getStepZ() * 0.5);
            HitResult h = null;
            BlockHitResult bh = null;
            for (double[] offset : FACE_PROBES) {
                double u = offset[0], v = offset[1];
                Vec3 point = switch (face.getAxis()) {
                    case X -> hitVec.add(0, v, u);
                    case Y -> hitVec.add(u, 0, v);
                    case Z -> hitVec.add(u, v, 0);
                };
                HitResult probe = aim(point);
                if (h == null) h = probe; // report the centre blocker for recovery scripts
                if (probe instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK
                        && ((hit.getBlockPos().equals(support) && hit.getDirection() == face)
                            || hit.getBlockPos().equals(target))) {
                    bh = hit;
                    break;
                }
            }
            if (bh == null) {
                why = "the crosshair cannot reach a face to place against (it lands on " + describeHit(mc, h) + ")";
                continue;
            }
            lastAction = "place " + Observe.itemName(held) + " at " + x + " " + y + " " + z;
            InteractionResult r = mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, bh);
            if (r.consumesAction()) p.swing(InteractionHand.MAIN_HAND);
            BlockState now = mc.level.getBlockState(target);
            if (!now.canBeReplaced()) {
                JsonObject o = new JsonObject();
                o.addProperty("placed", Observe.blockName(now));
                return o;
            }
            throw new ActionError("place failed (" + resultName(r) + "); is something standing there?");
        }
        throw new ActionError(why);
    }

    @Override public JsonObject useOn(int x, int y, int z) {
        LocalPlayer p = lp();
        BlockPos pos = new BlockPos(x, y, z);
        checkBlockReach(p, pos);
        BlockHitResult bh = aimAtBlock(p, pos);
        lastAction = "use_on " + x + " " + y + " " + z;
        InteractionResult r = mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, bh);
        if (r.consumesAction()) p.swing(InteractionHand.MAIN_HAND);
        JsonObject o = new JsonObject();
        o.addProperty("result", resultName(r));
        o.addProperty("block", Observe.blockName(mc.level.getBlockState(pos)));
        o.addProperty("sleeping", p.isSleeping());
        return o;
    }

    /** The centre of the block's outline (a thin block like leaf litter or snow is aimed at low, where it is). */
    Vec3 aimPoint(BlockPos pos) {
        var shape = mc.level.getBlockState(pos).getShape(mc.level, pos);
        if (shape.isEmpty()) return Vec3.atCenterOf(pos);
        return shape.bounds().getCenter().add(pos.getX(), pos.getY(), pos.getZ());
    }

    /** Try the outline centre, then inset corners for partially obscured blocks. */
    HitResult aimForMining(BlockPos pos) {
        Vec3 centre = aimPoint(pos);
        HitResult first = aim(centre);
        if (hits(first, pos)) return first;
        var shape = mc.level.getBlockState(pos).getShape(mc.level, pos);
        if (shape.isEmpty()) return first;
        var bounds = shape.bounds();
        for (int i = 0; i < 8; i++) {
            HitResult hit = aim(centre.add(
                    ((i & 1) == 0 ? -.4 : .4) * bounds.getXsize(),
                    ((i & 2) == 0 ? -.4 : .4) * bounds.getYsize(),
                    ((i & 4) == 0 ? -.4 : .4) * bounds.getZsize()));
            if (hits(hit, pos)) return hit;
        }
        return aim(centre);
    }

    static boolean hits(HitResult hit, BlockPos pos) {
        return hit instanceof BlockHitResult bh && hit.getType() == HitResult.Type.BLOCK && bh.getBlockPos().equals(pos);
    }

    /** Point the crosshair at a block (nearest face) and check it really is on that block. */
    BlockHitResult aimAtBlock(LocalPlayer p, BlockPos pos) {
        Vec3 c = aimPoint(pos);
        Direction face = Direction.getApproximateNearest(p.getEyePosition().subtract(c));
        HitResult h = aim(c.add(face.getStepX() * 0.45, face.getStepY() * 0.45, face.getStepZ() * 0.45));
        if (h instanceof BlockHitResult bh && h.getType() == HitResult.Type.BLOCK && bh.getBlockPos().equals(pos)) return bh;
        h = aim(c);
        if (h instanceof BlockHitResult bh && h.getType() == HitResult.Type.BLOCK && bh.getBlockPos().equals(pos)) return bh;
        throw new ActionError("cannot get the crosshair on " + pos.toShortString() + "; it lands on " + describeHit(mc, h));
    }

    @Override public JsonObject use(String item) {
        LocalPlayer p = lp();
        if (item != null && !item.isEmpty()) selectItem(p, item);
        ItemStack held = p.getMainHandItem();
        lastAction = "use " + Observe.itemName(held);
        InteractionResult r = mc.gameMode.useItem(p, InteractionHand.MAIN_HAND);
        if (r.consumesAction()) p.swing(InteractionHand.MAIN_HAND);
        JsonObject o = new JsonObject();
        o.addProperty("result", resultName(r));
        if (p.isUsingItem()) {
            holdUse = true;
            setJob(p, new ClientUseJob());
            o.addProperty("using", true);
        }
        return o;
    }

    @Override public JsonObject equip(String item) {
        LocalPlayer p = lp();
        selectItem(p, item);
        JsonObject o = new JsonObject();
        o.addProperty("held", Observe.itemName(p.getMainHandItem()));
        return o;
    }

    /** The menu slot that shows inventory index i (works with or without a container open). */
    static Slot invSlot(LocalPlayer p, int i) {
        for (Slot s : p.containerMenu.slots) if (s.container == p.getInventory() && s.getContainerSlot() == i) return s;
        return null;
    }

    void click(LocalPlayer p, int slot, int button, ClickType type) {
        mc.gameMode.handleInventoryMouseClick(p.containerMenu.containerId, slot, button, type, p);
    }

    /** Hotbar key if it is on the hotbar; otherwise swap it into the hotbar like pressing a number key over it in the inventory. */
    void selectItem(LocalPlayer p, String item) {
        Inventory inv = p.getInventory();
        int slot = -1;
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            if (Names.itemMatches(inv.getItem(i), item)) { slot = i; break; }
        }
        if (slot < 0) throw new ActionError("no " + item + " in inventory");
        if (slot < 9) { inv.setSelectedSlot(slot); return; }
        int hb = inv.getSelectedSlot();
        for (int i = 0; i < 9; i++) if (inv.getItem(i).isEmpty()) { hb = i; break; }
        Slot s = invSlot(p, slot);
        if (s == null) throw new ActionError("cannot reach inventory slot " + slot + " from the open screen");
        click(p, s.index, hb, ClickType.SWAP);
        inv.setSelectedSlot(hb);
    }

    @Override public JsonObject craft(String item, int count) {
        LocalPlayer p = lp();
        lastAction = "craft " + count + " " + item;
        CraftJob j = CraftJob.create(this, p, item, Math.max(1, count));
        setJob(p, j);
        JsonObject o = new JsonObject();
        o.addProperty("crafting", item);
        o.addProperty("count", count);
        o.addProperty("needs_table", j.needsTable);
        o.addProperty("note", "crafting takes a few ticks (real clicks in the crafting screen); the job reports when done");
        return o;
    }

    @Override public JsonObject toss(String item, int count) {
        LocalPlayer p = lp();
        Inventory inv = p.getInventory();
        int left = count;
        for (int i = 0; i < Inventory.INVENTORY_SIZE && left > 0; i++) {
            ItemStack s = inv.getItem(i);
            if (!Names.itemMatches(s, item)) continue;
            Slot ms = invSlot(p, i);
            if (ms == null) continue;
            if (s.getCount() <= left) { left -= s.getCount(); click(p, ms.index, 1, ClickType.THROW); }
            else { while (left > 0 && !inv.getItem(i).isEmpty()) { click(p, ms.index, 0, ClickType.THROW); left--; } }
        }
        JsonObject o = new JsonObject();
        o.addProperty("dropped", count - left);
        return o;
    }

    @Override public JsonObject openContainer(int x, int y, int z) {
        LocalPlayer p = lp();
        BlockPos pos = new BlockPos(x, y, z);
        checkBlockReach(p, pos);
        if (p.containerMenu != p.inventoryMenu) p.closeContainer();
        BlockHitResult bh = aimAtBlock(p, pos);
        String block = Observe.blockName(mc.level.getBlockState(pos));
        lastAction = "open " + block;
        if (p.isShiftKeyDown()) input.sneak = false;
        InteractionResult r = mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, bh);
        if (r.consumesAction()) p.swing(InteractionHand.MAIN_HAND);
        openedAt = pos;
        setJob(p, new OpenJob(pos, block));
        JsonObject o = new JsonObject();
        o.addProperty("opening", block);
        return o;
    }

    @Override public JsonObject closeContainer() {
        LocalPlayer p = lp();
        boolean was = p.containerMenu != p.inventoryMenu;
        p.closeContainer();
        openedAt = null;
        JsonObject o = new JsonObject();
        o.addProperty("closed", was);
        return o;
    }

    AbstractContainerMenu requireMenu(LocalPlayer p) {
        if (p.containerMenu == p.inventoryMenu) throw new ActionError("no container open; call open_container first");
        return p.containerMenu;
    }

    static List<Slot> containerSlots(LocalPlayer p) {
        List<Slot> out = new ArrayList<>();
        for (Slot s : p.containerMenu.slots) if (s.container != p.getInventory()) out.add(s);
        return out;
    }

    static List<Slot> playerSlots(LocalPlayer p) {
        List<Slot> out = new ArrayList<>();
        for (Slot s : p.containerMenu.slots) if (s.container == p.getInventory() && s.getContainerSlot() < Inventory.INVENTORY_SIZE) out.add(s);
        return out;
    }

    @Override public JsonObject containerView() {
        LocalPlayer p = lp();
        AbstractContainerMenu m = requireMenu(p);
        JsonObject o = new JsonObject();
        o.addProperty("container", openedAt != null ? Observe.blockName(mc.level.getBlockState(openedAt)) : String.valueOf(BuiltInRegistries.MENU.getKey(m.getType())));
        List<Slot> cs = containerSlots(p);
        JsonArray slots = new JsonArray();
        for (int i = 0; i < cs.size(); i++) {
            ItemStack s = cs.get(i).getItem();
            if (s.isEmpty()) continue;
            JsonObject so = new JsonObject();
            so.addProperty("slot", i);
            so.addProperty("item", Observe.itemName(s));
            so.addProperty("count", s.getCount());
            slots.add(so);
        }
        o.add("slots", slots);
        o.addProperty("size", cs.size());
        if (m instanceof AbstractFurnaceMenu fm) {
            o.addProperty("furnace_slots", "0=input 1=fuel 2=output");
            o.addProperty("burning", fm.isLit());
            o.addProperty("smelt_progress", round(fm.getBurnProgress()));
        }
        return o;
    }

    /** Pick up from one slot and put n items into another (left click = all, right click = one), returning the rest. */
    int moveSome(LocalPlayer p, Slot from, Slot to, int n) {
        AbstractContainerMenu m = p.containerMenu;
        click(p, from.index, 0, ClickType.PICKUP);
        ItemStack carried = m.getCarried();
        if (carried.isEmpty()) return 0;
        int before = carried.getCount();
        if (n >= before) click(p, to.index, 0, ClickType.PICKUP);
        else for (int k = 0; k < n; k++) click(p, to.index, 1, ClickType.PICKUP);
        int moved = before - m.getCarried().getCount();
        if (!m.getCarried().isEmpty()) click(p, from.index, 0, ClickType.PICKUP);
        return moved;
    }

    static boolean fits(Slot s, ItemStack st) {
        if (!s.mayPlace(st)) return false;
        ItemStack t = s.getItem();
        return t.isEmpty() || (ItemStack.isSameItemSameComponents(t, st) && t.getCount() < t.getMaxStackSize());
    }

    @Override public JsonObject containerPut(String item, int count, int slot) {
        LocalPlayer p = lp();
        AbstractContainerMenu m = requireMenu(p);
        List<Slot> cs = containerSlots(p);
        if (slot >= cs.size()) throw new ActionError("this container has slots 0-" + (cs.size() - 1));
        if (slot < 0 && m instanceof AbstractFurnaceMenu) throw new ActionError("for a furnace, say which slot: 0 = input (what to smelt), 1 = fuel");
        int left = count;
        for (Slot src : playerSlots(p)) {
            if (left <= 0) break;
            if (!Names.itemMatches(src.getItem(), item)) continue;
            Slot to = slot >= 0 ? cs.get(slot) : null;
            if (to == null) for (Slot c : cs) if (fits(c, src.getItem())) { to = c; break; }
            if (to == null || !fits(to, src.getItem())) break;
            int n = slot < 0 && src.getItem().getCount() <= left ? src.getItem().getCount() : left;
            int moved = moveSome(p, src, to, n);
            left -= moved;
            if (moved == 0) break;
        }
        lastAction = "container_put " + item;
        JsonObject o = containerView();
        o.addProperty("moved", count - left);
        return o;
    }

    @Override public JsonObject containerTake(String item, int count, int slot) {
        LocalPlayer p = lp();
        requireMenu(p);
        List<Slot> cs = containerSlots(p);
        if (slot >= cs.size()) throw new ActionError("this container has slots 0-" + (cs.size() - 1));
        int left = count;
        for (int j = 0; j < cs.size() && left > 0; j++) {
            if (slot >= 0 && j != slot) continue;
            Slot src = cs.get(j);
            ItemStack st = src.getItem();
            if (st.isEmpty() || (!"*".equals(item) && !Names.itemMatches(st, item))) continue;
            if (st.getCount() <= left || !src.mayPlace(st)) {
                int before = st.getCount();
                click(p, src.index, 0, ClickType.QUICK_MOVE);
                int moved = before - src.getItem().getCount();
                left -= moved;
                if (moved == 0) break;
            } else {
                Slot to = null;
                for (Slot ps : playerSlots(p)) if (fits(ps, st)) { to = ps; break; }
                if (to == null) break;
                left -= moveSome(p, src, to, left);
            }
        }
        lastAction = "container_take " + item;
        JsonObject o = containerView();
        o.addProperty("moved", count - left);
        return o;
    }

    @Override protected void sendChat(String m) { lp().connection.sendChat(m); }

    @Override protected void sendCommand(String c) { lp().connection.sendCommand(c); }

    /** Several agents share one world clock; the server decides from what each of them wants. */
    @Override protected boolean timeShared() { return true; }
}
