package dev.minecp.citizen;

import dev.minecp.Ctx;
import dev.minecp.colony.Colony;
import dev.minecp.colony.Hut;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Item;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.UUID;

import static dev.minecp.Ctx.check;
import static dev.minecp.Ctx.equal;

/** What citizens eat, pick up and catch. */
public final class CitizenTests {
    private CitizenTests() {}

    private static final int MINUTE = 20 * 60;

    /** The mod's canEatLevel and getBestFoodForCitizen: what a citizen eats depends on its house and its last meals. */
    public static void food(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.await("a citizen to move in", 2 * MINUTE, () -> !c.colonists.isEmpty());
        t.sync(() -> {
            Colonist x = c.colonists.getFirst();
            x.home = t.place(c, Hut.Type.HOUSE, 10, 0);
            ItemStack apple = new ItemStack(Material.APPLE), bread = new ItemStack(Material.BREAD), beef = new ItemStack(Material.COOKED_BEEF);
            x.home.level = 2;
            check(Meal.may(x, null).test(apple), "level 2: any food");
            x.home.level = 4; // nutrition at least 5
            check(!Meal.may(x, null).test(apple) && Meal.may(x, null).test(bread), "level 4: bread (5), not an apple (4)");
            x.home.level = 5; // at least 6
            check(!Meal.may(x, null).test(bread) && Meal.may(x, null).test(beef), "level 5: cooked beef (8), not bread");

            check(Food.good(Material.BREAD) && !Food.good(Material.APPLE), "good food is made food");
            x.home.level = 1;
            diet(x, Material.BAKED_POTATO, Material.BREAD);
            Inventory inv = Bukkit.createInventory(null, 9);
            inv.addItem(bread.asQuantity(5), new ItemStack(Material.BAKED_POTATO, 5), new ItemStack(Material.COOKED_BEEF, 5));
            List<ItemStack> taken = Food.take(inv, 1, Meal.may(x, null), x.foodOrder());
            equal(Material.COOKED_BEEF, taken.getFirst().getType(), "good food not eaten lately comes first");
            inv.remove(Material.COOKED_BEEF);
            taken = Food.take(inv, 1, Meal.may(x, null), x.foodOrder());
            equal(Material.BAKED_POTATO, taken.getFirst().getType(), "then the one eaten longest ago");

            // leaving its own food for the restaurant's, at house level 3 (kinds needed 3, good meals 1)
            x.home.level = 3;
            diet(x, repeat(10, Material.BREAD));
            check(x.betterAtRestaurant(Material.BREAD), "one kind eaten lately: to the restaurant");
            diet(x, repeat(3, Material.BREAD, Material.BAKED_POTATO, Material.COOKED_BEEF, Material.COOKED_PORKCHOP));
            check(!x.betterAtRestaurant(Material.BREAD), "four kinds: it eats its bread");
            diet(x, repeat(10, Material.BREAD));
            check(!x.betterAtRestaurant(Material.COOKED_BEEF), "good food not eaten lately: eaten at once");
            x.home.level = 5; // good meals needed 3
            diet(x, repeat(10, Material.CARROT));
            check(x.betterAtRestaurant(Material.APPLE), "no good food lately and an apple: to the restaurant");
        });
    }

    private static void diet(Colonist x, Material... foods) {
        x.diet.clear();
        for (Material m : foods) x.ate(m);
    }

    /** {@code foods} in turn until there are {@code n}. */
    private static Material[] repeat(int n, Material... foods) {
        Material[] out = new Material[n];
        for (int i = 0; i < n; i++) out[i] = foods[i % foods.length];
        return out;
    }

    /** The mod's pickupItems: items lying within 2 blocks go into a citizen's inventory. */
    public static void pickUp(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.await("a citizen to be out", 2 * MINUTE, () -> !c.colonists.isEmpty() && c.colonists.getFirst().living() != null);
        Colonist x = c.colonists.getFirst();
        Item item = t.sync(() -> {
            x.talkTicks = 200; // stands still
            x.inventory(c.inventorySlots()).clear();
            Item i = x.location().getWorld().dropItem(x.location().add(1, 0, 0), new ItemStack(Material.EMERALD, 3));
            i.setVelocity(new org.bukkit.util.Vector());
            i.setPickupDelay(0);
            return t.spawned(i);
        });
        t.await("the citizen to pick the emeralds up", 100, () -> !item.isValid());
        t.sync(() -> check(x.inventory().contains(Material.EMERALD, 3), "the emeralds are in its inventory"));
    }

    /** The mod's diseases come from the original pack's colony/diseases, not the plugin's fallback. */
    public static void diseases(Ctx t) {
        t.sync(() -> {
            check(Disease.all() != Disease.DEFAULTS, "diseases read from a data pack");
            equal(List.of("influenza", "measles", "smallpox"), Disease.all().stream().map(d -> d.label).sorted().toList(), "the pack's diseases");
            equal(List.of(Material.CARROT, Material.POTATO), Disease.byId("minecolonies:influenza").cures, "influenza's cure");
        });
    }
}
