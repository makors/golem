package dev.mca;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.Level;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

import java.util.*;

/** Text views of the world for the model: state, block maps, searches. Only what a player could see. */
public final class Observe {
    private Observe() {}

    public static String typeName(Entity e) { return BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath(); }

    public static String blockName(BlockState s) { return BuiltInRegistries.BLOCK.getKey(s.getBlock()).getPath(); }

    public static String itemName(ItemStack s) { return s.isEmpty() ? "empty" : BuiltInRegistries.ITEM.getKey(s.getItem()).getPath(); }

    static double r(double v) { return Math.round(v * 10) / 10.0; }

    public static JsonObject state(Bot bot, Player p) {
        Level level = p.level();
        JsonObject o = new JsonObject();
        JsonObject pos = new JsonObject();
        pos.addProperty("x", Math.round(p.getX() * 100) / 100.0);
        pos.addProperty("y", Math.round(p.getY() * 100) / 100.0);
        pos.addProperty("z", Math.round(p.getZ() * 100) / 100.0);
        o.add("pos", pos);
        o.addProperty("block_pos", p.blockPosition().toShortString());
        o.addProperty("facing", Direction.fromYRot(p.getYRot()).getName());
        o.addProperty("yaw", r(p.getYRot()));
        o.addProperty("pitch", r(p.getXRot()));
        o.addProperty("dimension", level.dimension().identifier().getPath());
        o.addProperty("alive", !p.isDeadOrDying());
        o.addProperty("health", r(p.getHealth()));
        o.addProperty("food", p.getFoodData().getFoodLevel());
        o.addProperty("saturation", r(p.getFoodData().getSaturationLevel()));
        if (p.getAirSupply() < p.getMaxAirSupply()) o.addProperty("air", p.getAirSupply());
        o.addProperty("xp_level", p.experienceLevel);
        o.addProperty("armor", p.getArmorValue());
        o.addProperty("on_ground", p.onGround());
        if (p.isInWater()) o.addProperty("in_water", true);
        if (p.isOnFire()) o.addProperty("on_fire", true);
        if (p.isSleeping()) o.addProperty("sleeping", true);
        o.addProperty("standing_on", blockName(level.getBlockState(p.blockPosition().below())));
        o.addProperty("light", level.getMaxLocalRawBrightness(p.blockPosition()));
        o.addProperty("sky_visible", level.canSeeSky(p.blockPosition()));
        long dayTime = level.getDayTime();
        JsonObject time = new JsonObject();
        time.addProperty("day", dayTime / 24000 + 1);
        time.addProperty("time_of_day", dayTime % 24000);
        long tod = dayTime % 24000;
        time.addProperty("phase", tod < 12000 ? "day" : tod < 13000 ? "dusk" : tod < 23000 ? "night" : "dawn");
        time.addProperty("ticks_until_night", tod < 13000 ? 13000 - tod : 0);
        time.addProperty("ticks_until_morning", tod >= 13000 && tod < 23000 ? 23000 - tod : 0);
        time.addProperty("raining", level.isRaining());
        o.add("time", time);
        o.addProperty("held", itemName(p.getMainHandItem()));
        o.addProperty("selected_slot", p.getInventory().getSelectedSlot());
        o.add("inventory", inventory(p));
        JsonObject armor = new JsonObject();
        for (EquipmentSlot s : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET, EquipmentSlot.OFFHAND}) {
            ItemStack st = p.getItemBySlot(s);
            if (!st.isEmpty()) armor.addProperty(s.getName(), itemName(st));
        }
        if (armor.size() > 0) o.add("equipment", armor);
        o.add("mobs", mobsJson(p, 16));
        o.add("nearby_blocks", nearbyBlocks(p, 10));
        JsonObject ch = bot.crosshair();
        if (ch != null) o.add("crosshair", ch);
        o.add("control", bot.control());
        return o;
    }

    public static JsonObject inventory(Player p) {
        Inventory inv = p.getInventory();
        JsonObject o = new JsonObject();
        JsonArray hotbar = new JsonArray();
        Map<String, Integer> totals = new TreeMap<>();
        int free = 0;
        for (int i = 0; i < Inventory.INVENTORY_SIZE; i++) {
            ItemStack s = inv.getItem(i);
            if (i < 9) hotbar.add(s.isEmpty() ? "" : itemName(s) + (s.getCount() > 1 ? " x" + s.getCount() : ""));
            if (s.isEmpty()) { free++; continue; }
            totals.merge(itemName(s), s.getCount(), Integer::sum);
        }
        JsonObject items = new JsonObject();
        totals.forEach(items::addProperty);
        o.add("items", items);
        o.add("hotbar", hotbar);
        o.addProperty("free_slots", free);
        return o;
    }

    public static List<Entity> mobs(Player p, double radius, boolean hostileOnly) {
        List<Entity> list = p.level().getEntities(p, p.getBoundingBox().inflate(radius),
                e -> e instanceof LivingEntity le && le.isAlive() && (!hostileOnly || e instanceof Enemy)
                        && e.distanceTo(p) <= radius);
        list.sort(Comparator.comparingDouble(e -> e.distanceTo(p)));
        return list;
    }

    public static JsonObject entityJson(Player p, Entity e) {
        JsonObject m = new JsonObject();
        m.addProperty("id", e.getId());
        m.addProperty("type", typeName(e));
        m.addProperty("hostile", e instanceof Enemy);
        m.addProperty("dist", r(e.distanceTo(p)));
        m.addProperty("x", r(e.getX()));
        m.addProperty("y", r(e.getY()));
        m.addProperty("z", r(e.getZ()));
        if (e instanceof LivingEntity le) m.addProperty("health", r(le.getHealth()));
        if (e instanceof ItemEntity ie) m.addProperty("item", itemName(ie.getItem()));
        m.addProperty("in_reach", p.isWithinEntityInteractionRange(e, 0));
        return m;
    }

    public static JsonArray mobsJson(Player p, double radius) {
        JsonArray a = new JsonArray();
        int n = 0;
        for (Entity e : mobs(p, radius, false)) {
            if (n++ >= 12) break;
            a.add(entityJson(p, e));
        }
        return a;
    }

    /** Dropped items nearby (things to pick up by walking over them). */
    public static JsonArray items(Player p, double radius) {
        JsonArray a = new JsonArray();
        List<Entity> list = p.level().getEntities(p, p.getBoundingBox().inflate(radius), e -> e instanceof ItemEntity);
        list.sort(Comparator.comparingDouble(e -> e.distanceTo(p)));
        for (Entity e : list.subList(0, Math.min(12, list.size()))) a.add(entityJson(p, e));
        return a;
    }

    static boolean exposed(Level level, BlockPos pos) {
        for (Direction d : Direction.values()) {
            BlockPos n = pos.relative(d);
            BlockState s = level.getBlockState(n);
            if (s.isAir() || !s.canOcclude()) return true;
        }
        return false;
    }

    /** One game-thread snapshot, with the same exposure rule as findBlocks. */
    public static JsonArray inspect(Player player, JsonArray points) {
        if (points == null || points.isEmpty() || points.size() > 256)
            throw new Bot.ActionError("provide 1 to 256 positions");
        Level level = player.level();
        JsonArray blocks = new JsonArray();
        for (var point : points) {
            JsonArray xyz = point.getAsJsonArray();
            BlockPos pos = new BlockPos(xyz.get(0).getAsInt(), xyz.get(1).getAsInt(), xyz.get(2).getAsInt());
            JsonObject block = new JsonObject();
            if (pos.distSqr(player.blockPosition()) > 32 * 32 || level.isOutsideBuildHeight(pos)
                    || !level.hasChunkAt(pos) || !exposed(level, pos)) {
                block.addProperty("unknown", true);
            } else {
                BlockState state = level.getBlockState(pos);
                block.addProperty("block", blockName(state));
                state.getValues().forEach((key, value) -> block.addProperty(key.getName(), value.toString()));
            }
            blocks.add(block);
        }
        return blocks;
    }

    /** For each visible block type within radius: count and nearest position. Hidden blocks are not listed. */
    public static JsonObject nearbyBlocks(Player p, int radius) {
        Level level = p.level();
        BlockPos c = p.blockPosition();
        Map<String, Integer> count = new HashMap<>();
        Map<String, BlockPos> nearest = new HashMap<>();
        Map<String, Double> nd = new HashMap<>();
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int dx = -radius; dx <= radius; dx++)
            for (int dy = -radius / 2; dy <= radius / 2; dy++)
                for (int dz = -radius; dz <= radius; dz++) {
                    m.set(c.getX() + dx, c.getY() + dy, c.getZ() + dz);
                    BlockState s = level.getBlockState(m);
                    if (s.isAir()) continue;
                    if (!exposed(level, m)) continue;
                    String n = blockName(s);
                    if (n.equals("grass_block") || n.equals("dirt") || n.equals("short_grass") || n.equals("tall_grass")) {
                        count.merge(n, 1, Integer::sum);
                    } else count.merge(n, 1, Integer::sum);
                    double d = m.distSqr(c);
                    if (d < nd.getOrDefault(n, Double.MAX_VALUE)) { nd.put(n, d); nearest.put(n, m.immutable()); }
                }
        List<String> names = new ArrayList<>(count.keySet());
        names.sort(Comparator.comparingDouble(nd::get));
        JsonObject o = new JsonObject();
        int k = 0;
        for (String n : names) {
            if (k++ >= 25) break;
            BlockPos b = nearest.get(n);
            o.addProperty(n, count.get(n) + " (nearest " + b.getX() + " " + b.getY() + " " + b.getZ() + ")");
        }
        return o;
    }

    /** Nearest visible blocks matching a name or #tag. */
    public static JsonArray findBlocks(Player p, String name, int radius, int max) {
        Level level = p.level();
        BlockPos c = p.blockPosition();
        radius = Math.min(radius, 32);
        List<BlockPos> found = new ArrayList<>();
        BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
        for (int dx = -radius; dx <= radius; dx++)
            for (int dy = -radius; dy <= radius; dy++)
                for (int dz = -radius; dz <= radius; dz++) {
                    m.set(c.getX() + dx, c.getY() + dy, c.getZ() + dz);
                    BlockState s = level.getBlockState(m);
                    if (s.isAir() || !Names.blockMatches(s, name)) continue;
                    if (!exposed(level, m)) continue;
                    found.add(m.immutable());
                }
        found.sort(Comparator.comparingDouble(b -> b.distSqr(c)));
        JsonArray a = new JsonArray();
        for (BlockPos b : found.subList(0, Math.min(max, found.size()))) {
            JsonObject o = new JsonObject();
            o.addProperty("x", b.getX());
            o.addProperty("y", b.getY());
            o.addProperty("z", b.getZ());
            o.addProperty("block", blockName(level.getBlockState(b)));
            o.addProperty("dist", r(Math.sqrt(b.distSqr(c))));
            a.add(o);
        }
        return a;
    }

    /**
     * Top-down slices around the player: one grid per y level (feet-1 .. feet+2).
     * North is up. '@' is the player, '.' is air, other blocks get a letter from the legend.
     */
    /** Same block, same letter, for the whole session (so maps from different calls compare at a glance). */
    static final Map<String, Character> LETTERS = new HashMap<>();

    public static JsonObject view(Player p, int radius) {
        Level level = p.level();
        radius = Math.max(2, Math.min(radius, 12));
        BlockPos c = p.blockPosition();
        Map<String, Character> legend = new LinkedHashMap<>();
        Map<String, Character> letters = LETTERS;
        String alphabet = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789";
        JsonObject o = new JsonObject();
        o.addProperty("origin", c.toShortString());
        o.addProperty("note", "north is up, east is right; rows are z from " + (c.getZ() - radius) + " to " + (c.getZ() + radius) + ", columns x from " + (c.getX() - radius) + " to " + (c.getX() + radius));
        JsonObject layers = new JsonObject();
        for (int dy = 2; dy >= -2; dy--) {
            StringBuilder sb = new StringBuilder();
            for (int dz = -radius; dz <= radius; dz++) {
                for (int dx = -radius; dx <= radius; dx++) {
                    BlockPos b = c.offset(dx, dy, dz);
                    if (dx == 0 && dz == 0 && (dy == 0 || dy == 1)) { sb.append('@'); continue; }
                    BlockState s = level.getBlockState(b);
                    if (s.isAir()) { sb.append('.'); continue; }
                    if (s.getFluidState().is(net.minecraft.tags.FluidTags.WATER) && s.getCollisionShape(level, b).isEmpty()) { sb.append('~'); continue; }
                    if (s.getFluidState().is(net.minecraft.tags.FluidTags.LAVA)) { sb.append('!'); continue; }
                    String n = blockName(s);
                    Character ch;
                    synchronized (letters) {
                        ch = letters.get(n);
                        if (ch == null) { ch = alphabet.charAt(Math.min(letters.size(), alphabet.length() - 1)); letters.put(n, ch); }
                    }
                    legend.put(n, ch);
                    sb.append(ch);
                }
                sb.append('\n');
            }
            String label = dy == 0 ? "y" + (c.getY()) + " (feet)" : dy == 1 ? "y" + (c.getY() + 1) + " (head)" : dy == -1 ? "y" + (c.getY() - 1) + " (floor)" : "y" + (c.getY() + dy);
            layers.addProperty(label, sb.toString());
        }
        o.add("layers", layers);
        JsonObject leg = new JsonObject();
        leg.addProperty(".", "air");
        leg.addProperty("~", "water");
        leg.addProperty("!", "lava");
        leg.addProperty("@", "you");
        legend.forEach((k, v) -> leg.addProperty(String.valueOf(v), k));
        o.add("legend", leg);
        o.add("mobs", mobsJson(p, radius + 4));
        return o;
    }
}
