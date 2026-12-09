package dev.minecp.job;

import dev.minecp.Ctx;
import dev.minecp.colony.Colony;
import dev.minecp.colony.Hut;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.RecipeChoice;

import java.util.Map;
import java.util.UUID;

import static dev.minecp.Ctx.check;
import static dev.minecp.Ctx.equal;

/** Huts' minimum stock, the restaurant menu and crafters improving their recipes. */
public final class CraftingTests {
    private CraftingTests() {}

    private static final int MINUTE = 20 * 60;

    /** The mod's MinimumStockModule on a worker's hut: 5 items a level, asked for a stack at a time, kept, and saved. */
    public static void minimumStock(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.sync(() -> {
            Hut hut = t.place(c, Hut.Type.BUILDER, 10, 0);
            hut.level = 1;
            Job b = c.jobAt(hut);
            check(b.keepsStock(), "a builder's hut has a minimum stock");
            equal(5, b.mostStocked(), "5 items at level 1");
            Material[] items = {Material.TORCH, Material.OAK_LOG, Material.STONE, Material.GLASS, Material.LADDER};
            for (Material m : items) check(b.keepStocked(new ItemStack(m), 2), "keeps " + m);
            check(!b.keepStocked(new ItemStack(Material.DIRT), 1), "a sixth is refused at level 1");
            check(b.keepStocked(new ItemStack(Material.TORCH), 3), "a known item may still change");
            var torches = b.requests().stream().filter(w -> w.label().equals("torch (stock)")).findFirst().orElse(null);
            check(torches != null && torches.amount() == 64 && torches.min() == 1, "a stack of torches asked for, minimum 1: " + torches);
            check(b.keptHere(new ItemStack(Material.TORCH)) >= 3 * 64, "3 stacks of torches kept from couriers");

            MemoryConfiguration saved = new MemoryConfiguration();
            b.save(saved, c);
            Job loaded = new Builder(hut, c);
            loaded.load(saved, c);
            equal(5, loaded.stock.size(), "the stock is saved");
            check(!c.jobAt(t.place(c, Hut.Type.COOK, 20, 0)).keepsStock(), "the Cook's Hut has its menu instead");
        });
    }

    /** The mod's RestaurantMenuModule: the cook asks for, keeps, cooks and serves only the foods on its menu. */
    public static void menu(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.sync(() -> {
            Hut hut = t.place(c, Hut.Type.COOK, 10, 0);
            hut.level = 2;
            Cook cook = (Cook) c.jobAt(hut);
            equal(10, cook.mostFoods(), "5 foods a level");
            check(cook.wants().stream().noneMatch(w -> !w.label().equals("fuel")), "an empty menu asks for no food");
            cook.menu.add(Material.COOKED_BEEF);
            var beef = cook.wants().stream().filter(w -> w.label().equals("cooked beef")).findFirst().orElse(null);
            check(beef != null && beef.amount() == 64 && beef.min() == 1, "a stack of cooked beef: " + beef);
            check(cook.wants().stream().anyMatch(w -> w.label().equals("beef to cook")), "and raw beef to cook it from");
            equal(128, cook.keep(new ItemStack(Material.COOKED_BEEF)), "a stack a hut level of it is kept");
            equal(0, cook.keep(new ItemStack(Material.BREAD)), "food off the menu goes to the warehouse");
            check(cook.onMenu(new ItemStack(Material.COOKED_BEEF)) && !cook.onMenu(new ItemStack(Material.BREAD)), "only the menu is served");

            MemoryConfiguration saved = new MemoryConfiguration();
            cook.save(saved, c);
            Cook loaded = new Cook(hut, c);
            loaded.load(saved, c);
            check(loaded.menu.contains(Material.COOKED_BEEF), "the menu is saved");

            // a restaurant saved before 1.4.0: no menu, bread in its chest
            Cook old = new Cook(hut, c);
            old.load(new MemoryConfiguration(), c);
            check(old.chest() != null, "the Cook's Hut has a chest");
            old.chest().clear();
            old.chest().addItem(new ItemStack(Material.BREAD, 10));
            equal(Integer.MAX_VALUE, old.keep(new ItemStack(Material.BREAD)), "until it has its menu, couriers leave its food");
            MemoryConfiguration early = new MemoryConfiguration();
            old.save(early, c);
            check(!early.contains("menu"), "saved before its menu is made, it is still an old save");
            old.everySecond();
            check(old.menu.contains(Material.BREAD), "its menu starts with the bread in its chest, cook or not: " + old.menu);
            check(old.chest().contains(Material.BREAD, 10), "and the bread is still there");
            MemoryConfiguration after = new MemoryConfiguration();
            old.save(after, c);
            check(after.getStringList("menu").contains("BREAD"), "then its menu is saved");
            old.chest().clear();
        });
    }

    /** The mod's improveRecipe: each reducible ingredient used more than once takes one fewer; some products never improve. */
    public static void improve(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.await("a citizen to move in", 2 * MINUTE, () -> !c.colonists.isEmpty());
        t.sync(() -> {
            Hut hut = t.place(c, Hut.Type.SAWMILL, 10, 0);
            hut.level = 1;
            Crafter saw = (Crafter) c.jobAt(hut);
            var w = c.colonists.getFirst();
            Recipe stairs = Bukkit.getRecipe(NamespacedKey.minecraft("oak_stairs"));
            equal(6, planks(saw.amounts(stairs)), "oak stairs take 6 planks");
            saw.improve(stairs, w);
            equal(5, planks(saw.amounts(stairs)), "improved: 5");
            saw.improve(stairs, w);
            equal(4, planks(saw.amounts(stairs)), "again: 4");

            Recipe block = Bukkit.getRecipe(NamespacedKey.minecraft("iron_block"));
            saw.improve(block, w);
            equal(9, saw.amounts(block).values().iterator().next(), "an iron block is never improved");

            MemoryConfiguration saved = new MemoryConfiguration();
            saw.save(saved, c);
            Crafter loaded = new Crafter(hut, c, CraftRules.SAWMILL, "wood");
            loaded.load(saved, c);
            equal(4, planks(loaded.amounts(stairs)), "the improvement is saved");

            Crafter dyer = (Crafter) c.jobAt(t.place(c, Hut.Type.DYER, 20, 0));
            Recipe wool = Bukkit.getRecipe(NamespacedKey.minecraft("white_wool_from_string"));
            dyer.improve(wool, w);
            equal(4, dyer.amounts(wool).values().iterator().next(), "the dyer never improves");
        });
    }

    private static int planks(Map<RecipeChoice, Integer> amounts) {
        return amounts.entrySet().stream().filter(e -> e.getKey().test(new ItemStack(Material.OAK_PLANKS))).mapToInt(Map.Entry::getValue).sum();
    }
}
