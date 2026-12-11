package dev.mca;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/** Matches items and blocks by name ("oak_log", "minecraft:oak_log") or tag ("#logs"). */
public final class Names {
    private Names() {}

    static Identifier id(String name) {
        Identifier i = Identifier.tryParse(name.toLowerCase().trim());
        if (i == null) throw new Bot.ActionError("bad name: " + name);
        return i;
    }

    public static boolean itemMatches(ItemStack s, String name) {
        if (s.isEmpty() || name == null) return false;
        if (name.equals("*")) return true;
        if (name.startsWith("#")) return s.is(TagKey.create(Registries.ITEM, id(name.substring(1))));
        return BuiltInRegistries.ITEM.getKey(s.getItem()).equals(id(name));
    }

    public static boolean blockMatches(BlockState s, String name) {
        if (name.startsWith("#")) return s.is(TagKey.create(Registries.BLOCK, id(name.substring(1))));
        return BuiltInRegistries.BLOCK.getKey(s.getBlock()).equals(id(name));
    }

    public static Item item(String name) {
        Identifier i = id(name);
        if (!BuiltInRegistries.ITEM.containsKey(i)) throw new Bot.ActionError("unknown item: " + name);
        return BuiltInRegistries.ITEM.getValue(i);
    }

    public static boolean isBlock(String name) {
        return name.startsWith("#") || BuiltInRegistries.BLOCK.containsKey(id(name));
    }

    public static Block block(String name) {
        return BuiltInRegistries.BLOCK.getValue(id(name));
    }
}
