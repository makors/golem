package dev.mca.client;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.ClientAsset;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.PlayerModelType;
import net.minecraft.world.entity.player.PlayerSkin;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Agent skins. Offline-mode players have no skins, so every body reads PNGs from a shared folder
 * (MCA_SKINS_DIR, one file per player: skins/Claude.png) and draws those players with them.
 */
public final class Skins {
    private static final Path DIR = Path.of(System.getenv().getOrDefault("MCA_SKINS_DIR", "run/skins"));
    private static final Map<String, Loaded> CACHE = new HashMap<>();

    private record Loaded(long mtime, PlayerSkin skin) {}

    private Skins() {}

    /** The skin for this player name, or null to keep the game's own. Render thread only. */
    public static PlayerSkin forName(String name) {
        Minecraft mc = Minecraft.getInstance();
        if (name == null || !mc.isSameThread()) return null;
        Path file = DIR.resolve(name + ".png");
        long mtime;
        try { mtime = Files.getLastModifiedTime(file).toMillis(); } catch (Exception e) { mtime = -1; }
        Loaded cached = CACHE.get(name);
        if (cached != null && cached.mtime == mtime) return cached.skin;
        PlayerSkin skin = null;
        if (mtime >= 0) {
            try (InputStream in = Files.newInputStream(file)) {
                NativeImage img = NativeImage.read(in);
                Identifier id = Identifier.fromNamespaceAndPath("mca", "skins/" + name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_.-]", "_") + "_" + mtime);
                mc.getTextureManager().register(id, new DynamicTexture(id::toString, img));
                skin = PlayerSkin.insecure(new ClientAsset.ResourceTexture(id, id), null, null, PlayerModelType.WIDE);
            } catch (Exception e) {
                System.err.println("[mca] could not load skin " + file + ": " + e);
            }
        }
        CACHE.put(name, new Loaded(mtime, skin));
        return skin;
    }
}
