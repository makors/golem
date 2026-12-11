package dev.mca;

import carpet.patches.EntityPlayerMPFake;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * Test a script against spawned mobs before trusting it: a sealed, lit stone box far from the real world,
 * a separate test fake player with a given kit, and a report. Nothing here touches the main agent's
 * inventory or progress; the main agent is made invulnerable while the arena runs (the world has to run too).
 */
public final class Arena {
    static final int X = 30000, Y = 150, Z = 30000, R = 8, H = 6;

    private Arena() {}

    static void build(ServerLevel level) {
        for (int x = -R; x <= R; x++)
            for (int z = -R; z <= R; z++)
                for (int y = 0; y <= H; y++) {
                    BlockPos p = new BlockPos(X + x, Y + y, Z + z);
                    boolean edge = Math.abs(x) == R || Math.abs(z) == R || y == 0 || y == H;
                    if (!edge) level.setBlockAndUpdate(p, Blocks.AIR.defaultBlockState());
                    else if (y == H && (x % 3 == 0) && (z % 3 == 0)) level.setBlockAndUpdate(p, Blocks.GLOWSTONE.defaultBlockState());
                    else level.setBlockAndUpdate(p, Blocks.STONE_BRICKS.defaultBlockState());
                }
    }

    public static JsonElement run(Bridge bridge, MinecraftServer server, EventLog mainEvents, JsonObject b) throws Exception {
        String source = Bridge.s(b, "source", "");
        String name = Bridge.s(b, "name", "arena_test");
        int maxTicks = (int) Math.min(Bridge.d(b, "max_seconds", 60), 300) * 20;
        String testName = McaMod.MAIN.length() > 11 ? "ArenaTest" : McaMod.MAIN + "_test";
        Bot test = McaMod.bot(testName);
        test.controlsTime = false;
        List<Entity> spawned = new ArrayList<>();
        boolean[] wasFrozen = new boolean[1];

        bridge.onServer(() -> {
            ServerLevel level = server.overworld();
            level.getChunk(X >> 4, Z >> 4);
            build(level);
            ServerPlayer p = test.player();
            if (p == null) {
                EntityPlayerMPFake.createFake(testName, server, new Vec3(X + 0.5, Y + 1, Z + 0.5), 0, 0, level.dimension(), GameType.SURVIVAL, false);
            }
            return null;
        });
        // createFake finishes on a later tick
        for (int i = 0; i < 100 && bridge.onServer(() -> test.player() == null); i++) Thread.sleep(50);
        if (bridge.onServer(() -> test.player() == null)) {
            // world frozen? fake player login needs ticks
            bridge.onServer(() -> { server.tickRateManager().stepGameIfPaused(5); return null; });
            for (int i = 0; i < 100 && bridge.onServer(() -> test.player() == null); i++) Thread.sleep(50);
        }
        long since = test.events.last();
        bridge.onServer(() -> {
            ServerLevel level = server.overworld();
            ServerPlayer p = test.player();
            if (p == null) throw new Bot.ActionError("could not spawn the arena test player");
            if (p.isDeadOrDying()) p = test.respawn() == null ? test.player() : test.player();
            p = test.player();
            p.teleportTo(level, X + 0.5, Y + 1, Z + 0.5, java.util.Set.of(), 0, 0, true);
            p.getInventory().clearContent();
            p.setHealth(p.getMaxHealth());
            p.getFoodData().setFoodLevel(20);
            p.getFoodData().setSaturation(5);
            p.clearFire();
            p.removeAllEffects();
            if (b.has("kit")) for (JsonElement k : b.getAsJsonArray("kit")) {
                String[] parts = k.getAsString().trim().split("\\s+x");
                int n = parts.length > 1 ? Integer.parseInt(parts[1].trim()) : 1;
                ItemStack st = new ItemStack(Names.item(parts[0].trim()), n);
                if (!p.getInventory().add(st)) p.drop(st, false);
            }
            // clear leftovers from earlier runs
            for (Entity e : level.getEntities((Entity) null, new net.minecraft.world.phys.AABB(X - R, Y, Z - R, X + R, Y + H, Z + R), e -> !(e instanceof ServerPlayer))) e.discard();
            int k = 0;
            JsonArray mobs = b.has("mobs") ? b.getAsJsonArray("mobs") : new JsonArray();
            for (JsonElement m : mobs) {
                JsonObject mo = m.getAsJsonObject();
                EntityType<?> type = EntityType.byString(Bridge.s(mo, "type", "zombie").contains(":") ? Bridge.s(mo, "type", "zombie") : "minecraft:" + Bridge.s(mo, "type", "zombie"))
                        .orElseThrow(() -> new Bot.ActionError("unknown mob type " + mo));
                for (int c = 0; c < Math.min(Bridge.i(mo, "count", 1), 8); c++) {
                    double ang = (k++) * 2.4;
                    BlockPos at = new BlockPos(X + (int) Math.round(Math.cos(ang) * 6), Y + 1, Z + (int) Math.round(Math.sin(ang) * 6));
                    Entity e = type.spawn(level, at, EntitySpawnReason.COMMAND);
                    if (e != null) spawned.add(e);
                }
            }
            ServerPlayer main = McaMod.bot(McaMod.MAIN).player();
            if (main != null) main.setInvulnerable(true);
            wasFrozen[0] = server.tickRateManager().isFrozen();
            server.tickRateManager().setFrozen(false);
            test.startScript(name, source, Bridge.i(b, "budget", 20000));
            return null;
        });

        int waited = 0;
        String outcome = "timeout";
        while (waited < maxTicks) {
            Thread.sleep(250);
            waited += 5;
            boolean running = bridge.onServer(() -> test.script != null);
            boolean dead = bridge.onServer(() -> test.player() == null || test.player().isDeadOrDying());
            if (dead) { outcome = "died"; break; }
            if (!running) { outcome = "script_ended"; break; }
        }
        final String out = outcome;
        final double secs = waited / 20.0;
        return bridge.onServer(() -> {
            JsonObject r = new JsonObject();
            r.addProperty("outcome", out);
            ServerPlayer p = test.player();
            if (test.script != null) test.endScript("timeout", "arena time limit reached");
            int alive = 0;
            JsonArray mobs = new JsonArray();
            for (Entity e : spawned) {
                JsonObject m = new JsonObject();
                m.addProperty("type", Observe.typeName(e));
                m.addProperty("alive", e.isAlive());
                if (e instanceof LivingEntity le) m.addProperty("health", Observe.r(le.getHealth()));
                if (e.isAlive()) alive++;
                mobs.add(m);
            }
            r.addProperty("mobs_killed", spawned.size() - alive);
            r.addProperty("mobs_total", spawned.size());
            r.add("mobs", mobs);
            if (p != null) {
                r.addProperty("health_left", Observe.r(p.getHealth()));
                r.addProperty("alive", !p.isDeadOrDying());
            }
            JsonArray ev;
            try { ev = test.events.since(since, 0); } catch (InterruptedException e) { ev = new JsonArray(); }
            r.add("events", ev);
            r.addProperty("seconds", secs);
            for (Entity e : spawned) if (e.isAlive()) e.discard();
            if (p != null) {
                if (p.isDeadOrDying()) test.respawn();
                ServerPlayer tp = test.player();
                if (tp instanceof EntityPlayerMPFake f) f.kill(Component.literal("arena done"));
            }
            McaMod.forget(testName);
            ServerPlayer main = McaMod.bot(McaMod.MAIN).player();
            if (main != null) main.setInvulnerable(false);
            server.tickRateManager().setFrozen(wasFrozen[0]);
            McaMod.bot(McaMod.MAIN).applyTime();
            return r;
        });
    }
}
