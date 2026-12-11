package dev.mca.client;

import com.google.gson.JsonObject;
import dev.mca.Bot;
import dev.mca.Job;
import dev.mca.Names;
import dev.mca.Observe;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.recipebook.RecipeCollection;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.StackedItemContents;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.display.*;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Crafting the way a player does it: open the crafting table (or use the 2x2 grid in the inventory),
 * click the recipe in the recipe book so the server fills the grid, then shift-click the result.
 * Only recipes the player has unlocked are in the recipe book (they unlock when you first get an ingredient).
 */
final class CraftJob implements Job {
    final String itemName;
    final Item target;
    final int want;
    final boolean needsTable;
    final RecipeDisplayEntry entry;
    final BlockPos table;
    final int startCount;
    private int phase, wait, ticks, rounds;
    private String problem;

    private CraftJob(String itemName, Item target, int want, RecipeDisplayEntry entry, boolean needsTable, BlockPos table, int startCount) {
        this.itemName = itemName;
        this.target = target;
        this.want = want;
        this.entry = entry;
        this.needsTable = needsTable;
        this.table = table;
        this.startCount = startCount;
    }

    record Candidate(RecipeDisplayEntry entry, boolean big) {}

    static int count(LocalPlayer p, Item item) {
        int n = 0;
        for (int i = 0; i < 36; i++) { ItemStack s = p.getInventory().getItem(i); if (s.is(item)) n += s.getCount(); }
        return n;
    }

    static StackedItemContents contents(LocalPlayer p) {
        StackedItemContents sc = new StackedItemContents();
        p.getInventory().fillStackedContents(sc);
        return sc;
    }

    static String needs(RecipeDisplayEntry e) {
        Map<String, Integer> need = new LinkedHashMap<>();
        for (Ingredient i : e.craftingRequirements().orElse(List.of())) {
            String opts = i.items().limit(3).map(Holder::getRegisteredName).map(n -> n.replace("minecraft:", "")).collect(Collectors.joining("|"));
            need.merge(opts, 1, Integer::sum);
        }
        return need.entrySet().stream().map(x -> x.getValue() + " " + x.getKey()).collect(Collectors.joining(", "));
    }

    static CraftJob create(ClientBot bot, LocalPlayer p, String itemName, int count) {
        Minecraft mc = bot.mc;
        Item target = Names.item(itemName);
        var ctx = SlotDisplayContext.fromLevel(mc.level);
        List<Candidate> cands = new ArrayList<>();
        for (RecipeCollection c : p.getRecipeBook().getCollections()) {
            for (RecipeDisplayEntry e : c.getRecipes()) {
                boolean big;
                if (e.display() instanceof ShapedCraftingRecipeDisplay s) big = s.width() > 2 || s.height() > 2;
                else if (e.display() instanceof ShapelessCraftingRecipeDisplay s) big = s.ingredients().size() > 4;
                else continue;
                boolean makes = false;
                for (ItemStack r : e.resultItems(ctx)) if (r.is(target)) { makes = true; break; }
                if (makes) cands.add(new Candidate(e, big));
            }
        }
        if (cands.isEmpty()) throw new Bot.ActionError("no unlocked crafting recipe makes " + itemName
                + " (recipes unlock when you first pick up an ingredient; smelting is done in a furnace)");
        StackedItemContents sc = contents(p);
        BlockPos table = findTable(p);
        Candidate pick = null;
        for (Candidate c : cands) if (c.entry.canCraft(sc) && (!c.big || table != null)) { pick = c; break; }
        if (pick == null) {
            Candidate c = cands.get(0);
            if (c.entry.canCraft(sc) && c.big) throw new Bot.ActionError(itemName + " is a 3x3 recipe: stand within reach of a crafting_table (and see it)");
            throw new Bot.ActionError("cannot craft " + itemName + ": missing ingredients (needs " + needs(c.entry) + ")");
        }
        return new CraftJob(itemName, target, count, pick.entry, pick.big, pick.big ? table : null, count(p, target));
    }

    static BlockPos findTable(LocalPlayer p) {
        BlockPos c = p.blockPosition();
        BlockPos best = null;
        double bd = Double.MAX_VALUE;
        for (BlockPos b : BlockPos.betweenClosed(c.offset(-5, -5, -5), c.offset(5, 5, 5))) {
            if (!p.level().getBlockState(b).is(Blocks.CRAFTING_TABLE) || !p.isWithinBlockInteractionRange(b, 0) || !Bot.seesBlock(p, b)) continue;
            double d = b.distSqr(c);
            if (d < bd) { bd = d; best = b.immutable(); }
        }
        return best;
    }

    public String kind() { return "craft"; }

    public String describe() { return "crafting " + itemName + " (" + made() + "/" + want + ")"; }

    private LocalPlayer lp;

    private int made() { return lp == null ? 0 : count(lp, target) - startCount; }

    private Outcome finish(ClientBot bot, boolean ok, String why) {
        if (lp.containerMenu != lp.inventoryMenu || !needsTable) lp.closeContainer(); // also returns 2x2 grid leftovers
        JsonObject d = new JsonObject();
        d.addProperty("crafted", made());
        d.addProperty("item", itemName);
        d.add("inventory", Observe.inventory(lp).get("items"));
        return new Outcome(ok, why, d);
    }

    public Outcome tick(Bot b, Player pl) {
        ClientBot bot = (ClientBot) b;
        lp = (LocalPlayer) pl;
        Minecraft mc = bot.mc;
        if (++ticks > 400) return finish(bot, made() > 0, "timed out after " + made() + " " + itemName);
        switch (phase) {
            case 0 -> { // open the right grid
                if (needsTable) {
                    if (!(lp.containerMenu instanceof CraftingMenu)) {
                        if (lp.containerMenu != lp.inventoryMenu) lp.closeContainer();
                        BlockHitResult bh = bot.aimAtBlock(lp, table);
                        mc.gameMode.useItemOn(lp, net.minecraft.world.InteractionHand.MAIN_HAND, bh);
                        lp.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
                    }
                    phase = 1;
                    wait = 0;
                } else {
                    if (lp.containerMenu != lp.inventoryMenu) lp.closeContainer();
                    phase = 2;
                }
            }
            case 1 -> {
                if (lp.containerMenu instanceof CraftingMenu) phase = 2;
                else if (++wait > 40) return finish(bot, false, "the crafting table did not open");
            }
            case 2 -> { // click the recipe in the recipe book
                if (made() >= want) return finish(bot, true, "crafted " + made() + " " + itemName);
                if (!entry.canCraft(contents(lp))) {
                    if (made() > 0) return finish(bot, true, "crafted " + made() + " " + itemName + " (ran out of ingredients)");
                    return finish(bot, false, "missing ingredients (needs " + needs(entry) + ")");
                }
                AbstractContainerMenu m = lp.containerMenu;
                mc.gameMode.handlePlaceRecipe(m.containerId, entry.id(), false);
                phase = 3;
                wait = 0;
            }
            case 3 -> { // wait for the server to fill the grid, then shift-click the result
                AbstractContainerMenu m = lp.containerMenu;
                ItemStack result = m.getSlot(0).getItem();
                if (!result.isEmpty() && result.is(target)) {
                    mc.gameMode.handleInventoryMouseClick(m.containerId, 0, 0, ClickType.QUICK_MOVE, lp);
                    rounds++;
                    phase = 4;
                    wait = 0;
                } else if (++wait > 20) {
                    problem = "the grid did not produce " + itemName;
                    return finish(bot, made() > 0, problem);
                }
            }
            case 4 -> { if (++wait >= 2) phase = 2; } // let the inventory update
            default -> {}
        }
        return null;
    }

    public void cancel(Bot b, Player p) {
        LocalPlayer l = (LocalPlayer) p;
        if (l.containerMenu != l.inventoryMenu) l.closeContainer();
    }
}
