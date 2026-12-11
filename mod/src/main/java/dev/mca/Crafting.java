package dev.mca;

import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.NonNullList;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.item.crafting.display.RecipeDisplay;
import net.minecraft.world.item.crafting.display.SlotDisplay;
import net.minecraft.world.level.block.Blocks;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Crafting with the same rules as the crafting grid: real recipes, real ingredients from the inventory,
 * 3x3 recipes need a crafting table within reach. It skips the UI clicks, nothing else.
 */
public final class Crafting {
    private Crafting() {}

    record Plan(CraftingRecipe recipe, int w, int h, List<Optional<Ingredient>> slots, int yield) {}

    public static JsonObject craft(ServerPlayer p, String itemName, int count) {
        Item target = Names.item(itemName);
        List<Plan> plans = plansFor(p, target);
        if (plans.isEmpty()) throw new Bot.ActionError("no crafting recipe makes " + itemName + " (smelting is done in a furnace)");
        boolean table = tableNearby(p);
        int made = 0;
        String lastProblem = null;
        while (made < count) {
            boolean progressed = false;
            for (Plan plan : plans) {
                if ((plan.w > 2 || plan.h > 2) && !table) { lastProblem = "needs a crafting_table within reach (3x3 recipe)"; continue; }
                ItemStack out = tryCraftOnce(p, plan);
                if (out == null) { lastProblem = "missing ingredients: " + describe(plan); continue; }
                made += out.getCount();
                progressed = true;
                break;
            }
            if (!progressed) break;
        }
        if (made == 0) throw new Bot.ActionError("cannot craft " + itemName + ": " + lastProblem);
        JsonObject o = new JsonObject();
        o.addProperty("crafted", made);
        o.addProperty("item", itemName);
        if (made < count) o.addProperty("note", "stopped early: " + lastProblem);
        o.add("inventory", Observe.inventory(p).get("items"));
        return o;
    }

    static boolean tableNearby(ServerPlayer p) {
        BlockPos c = p.blockPosition();
        for (BlockPos b : BlockPos.betweenClosed(c.offset(-5, -5, -5), c.offset(5, 5, 5))) {
            if (p.level().getBlockState(b).is(Blocks.CRAFTING_TABLE) && p.isWithinBlockInteractionRange(b, 0)) return true;
        }
        return false;
    }

    static List<Plan> plansFor(ServerPlayer p, Item target) {
        List<Plan> out = new ArrayList<>();
        for (RecipeHolder<?> holder : p.level().getServer().getRecipeManager().getRecipes()) {
            if (!(holder.value() instanceof CraftingRecipe cr) || cr.isSpecial()) continue;
            if (!produces(cr, target)) continue;
            if (cr instanceof ShapedRecipe sr) {
                out.add(new Plan(cr, sr.getWidth(), sr.getHeight(), sr.getIngredients(), 1));
            } else if (cr instanceof ShapelessRecipe sl) {
                List<Ingredient> ings = sl.placementInfo().ingredients();
                int dim = ings.size() <= 4 ? 2 : 3;
                List<Optional<Ingredient>> slots = new ArrayList<>();
                for (Ingredient i : ings) slots.add(Optional.of(i));
                while (slots.size() < dim * dim) slots.add(Optional.empty());
                out.add(new Plan(cr, dim, dim, slots, 1));
            }
        }
        return out;
    }

    static boolean produces(CraftingRecipe cr, Item target) {
        for (RecipeDisplay d : cr.display()) {
            SlotDisplay r = d.result();
            if (r instanceof SlotDisplay.ItemSlotDisplay isd && isd.item().value() == target) return true;
            if (r instanceof SlotDisplay.ItemStackSlotDisplay ssd && ssd.stack().is(target)) return true;
        }
        return false;
    }

    /** Builds the grid from the inventory, checks the recipe matches, consumes and gives the result. */
    static ItemStack tryCraftOnce(ServerPlayer p, Plan plan) {
        Inventory inv = p.getInventory();
        int[] avail = new int[Inventory.INVENTORY_SIZE];
        for (int i = 0; i < avail.length; i++) {
            ItemStack s = inv.getItem(i);
            avail[i] = Inventory.isUsableForCrafting(s) ? s.getCount() : 0;
        }
        List<ItemStack> grid = new ArrayList<>();
        int[] take = new int[avail.length];
        for (Optional<Ingredient> slot : plan.slots) {
            if (slot.isEmpty()) { grid.add(ItemStack.EMPTY); continue; }
            int found = -1;
            for (int i = 0; i < avail.length; i++) {
                if (avail[i] > 0 && slot.get().test(inv.getItem(i))) { found = i; break; }
            }
            if (found < 0) return null;
            avail[found]--;
            take[found]++;
            grid.add(inv.getItem(found).copyWithCount(1));
        }
        CraftingInput input = CraftingInput.of(plan.w, plan.h, grid);
        if (!plan.recipe.matches(input, p.level())) return null;
        ItemStack result = plan.recipe.assemble(input, p.level().registryAccess());
        if (result.isEmpty()) return null;
        NonNullList<ItemStack> remaining = plan.recipe.getRemainingItems(input);
        for (int i = 0; i < take.length; i++) if (take[i] > 0) inv.getItem(i).shrink(take[i]);
        for (ItemStack r : remaining) if (!r.isEmpty() && !inv.add(r)) p.drop(r, false);
        ItemStack give = result.copy();
        if (!inv.add(give)) p.drop(give, false);
        result.onCraftedBy(p, result.getCount());
        return result;
    }

    static String describe(Plan plan) {
        Map<String, Integer> need = new LinkedHashMap<>();
        for (Optional<Ingredient> s : plan.slots) {
            if (s.isEmpty()) continue;
            String opts = s.get().items().limit(3).map(Holder::getRegisteredName)
                    .map(n -> n.replace("minecraft:", "")).collect(Collectors.joining("|"));
            need.merge(opts, 1, Integer::sum);
        }
        return need.entrySet().stream().map(e -> e.getValue() + " " + e.getKey()).collect(Collectors.joining(", "));
    }
}
