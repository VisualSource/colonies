package dev.minecp.citizen;

import io.papermc.paper.datacomponent.DataComponentTypes;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.inventory.CookingRecipe;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/** What citizens eat, and what the cook cooks. */
public final class Food {
    public static final double MAX_SATURATION = 20;
    public static final double LOW_SATURATION = 6; // the mod's LOW_SATURATION: "hungry"; a meal starts lower (Routine.wantsMeal)

    /** Edible, but citizens won't eat it: harmful, or too precious to eat as a meal. */
    private static final Set<Material> NEVER = EnumSet.of(Material.ROTTEN_FLESH, Material.SPIDER_EYE, Material.POISONOUS_POTATO,
            Material.PUFFERFISH, Material.CHORUS_FRUIT, Material.SUSPICIOUS_STEW, Material.GOLDEN_APPLE,
            Material.ENCHANTED_GOLDEN_APPLE, Material.HONEY_BOTTLE);
    private static Map<Material, Material> cooked; // raw food -> what a furnace makes of it

    private Food() {}

    /** Raw food a furnace turns into food, mapped to the result (built from the server's furnace recipes). */
    public static Map<Material, Material> cooked() {
        if (cooked == null) {
            cooked = new EnumMap<>(Material.class);
            Bukkit.recipeIterator().forEachRemaining(r -> {
                if (!(r instanceof CookingRecipe<?> c) || !c.getResult().getType().isEdible()) return;
                for (Material m : Material.values())
                    if (m.isItem() && !m.isLegacy() && m.isEdible() && c.getInputChoice().test(new ItemStack(m))) cooked.put(m, c.getResult().getType());
            });
        }
        return cooked;
    }

    /** The test of a request for any food (the mod's Food request), one instance so crafters can tell it apart. */
    public static final java.util.function.Predicate<ItemStack> ANY_MEAL = Food::isMeal;

    /** Food a citizen eats as it is: good food that isn't waiting to be cooked (raw meat, potatoes). */
    public static boolean isMeal(ItemStack item) {
        if (item == null || item.isEmpty()) return false;
        Material m = item.getType();
        return m.isEdible() && !NEVER.contains(m) && !cooked().containsKey(m) && nutrition(item) > 0;
    }

    /** What eating one leaves (a stew's bowl, a honey bottle's glass bottle: its use remainder), or null. */
    public static ItemStack remainder(ItemStack item) {
        var r = item.getData(DataComponentTypes.USE_REMAINDER);
        return r == null || r.transformInto().isEmpty() ? null : r.transformInto().clone();
    }

    public static int nutrition(ItemStack item) {
        var food = item.getData(DataComponentTypes.FOOD);
        return food == null ? 0 : food.nutrition();
    }

    private static final Map<Material, Boolean> GOOD = new java.util.concurrent.ConcurrentHashMap<>();

    /** Good food (the mod's quality food, its own dishes; ours: anything made by a recipe, cooked or crafted, like bread). */
    public static boolean good(Material food) {
        return GOOD.computeIfAbsent(food, m -> !Bukkit.getRecipesFor(new ItemStack(m)).isEmpty());
    }

    /** Food good enough for a citizen in a house of this level (the mod's canEatLevel): from level 3, nutrition at least the level + 1. */
    public static boolean forLevel(ItemStack item, int houseLevel) {
        return houseLevel < 3 || nutrition(item) >= houseLevel + 1;
    }

    /** The meal {@code may} allows in {@code inv} that comes first in {@code order}, or null. */
    static ItemStack best(Inventory inv, java.util.function.Predicate<ItemStack> may, java.util.Comparator<ItemStack> order) {
        if (inv == null) return null;
        ItemStack best = null;
        for (ItemStack i : inv.getContents()) if (isMeal(i) && may.test(i) && (best == null || order.compare(i, best) < 0)) best = i;
        return best;
    }

    /** Takes meals {@code may} allows (a worker's canEat) from {@code inv}, worth at least {@code need} nutrition (fewer if there isn't that much). */
    public static java.util.List<ItemStack> take(Inventory inv, double need, java.util.function.Predicate<ItemStack> may) {
        return take(inv, need, may, (a, b) -> 0);
    }

    /** As {@link #take(Inventory, double, java.util.function.Predicate)}, taking first what comes first in {@code order}. */
    public static java.util.List<ItemStack> take(Inventory inv, double need, java.util.function.Predicate<ItemStack> may, java.util.Comparator<ItemStack> order) {
        java.util.List<ItemStack> taken = new java.util.ArrayList<>();
        java.util.List<Integer> slots = java.util.stream.IntStream.range(0, inv.getSize())
                .filter(s -> isMeal(inv.getItem(s)) && may.test(inv.getItem(s))).boxed()
                .sorted(java.util.Comparator.comparing(inv::getItem, order)).toList();
        for (int slot : slots) {
            if (need <= 0) break;
            ItemStack i = inv.getItem(slot);
            int per = nutrition(i), n = Math.min(i.getAmount(), (int) Math.ceil(need / per));
            taken.add(i.asQuantity(n));
            need -= (double) n * per;
            i.subtract(n);
            inv.setItem(slot, i.isEmpty() ? null : i);
        }
        return taken;
    }
}
