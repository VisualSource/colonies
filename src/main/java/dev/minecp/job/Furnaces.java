package dev.minecp.job;

import dev.minecp.citizen.Colonist;
import dev.minecp.colony.Colony;
import dev.minecp.colony.Hut;

import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.Furnace;
import org.bukkit.inventory.FurnaceInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** The furnaces in a hut's building, tended by its worker: the cook's furnaces and smokers, the smelters' furnaces. */
public final class Furnaces {
    static final int FUEL_PER_FURNACE = 64; // the mod's fuel and ore requests: STACKSIZE a furnace
    private static final int LOAD = 16;   // ours: input or fuel put in a furnace at a time

    private Furnaces() {}

    /** A furnace user's fuel list as it starts: coal and charcoal (the mod's ITEMLIST_FUEL); players add or take off the rest. */
    static java.util.Set<Material> startingFuel() {
        return EnumSet.of(Material.COAL, Material.CHARCOAL);
    }

    static void saveFuel(org.bukkit.configuration.ConfigurationSection s, java.util.Set<Material> fuel) {
        s.set("fuel", fuel.stream().map(Enum::name).toList());
    }

    static void loadFuel(org.bukkit.configuration.ConfigurationSection s, java.util.Set<Material> fuel) {
        if (!s.isList("fuel")) return; // never saved: the starting list
        fuel.clear();
        for (String m : s.getStringList("fuel")) { Material mat = Material.matchMaterial(m); if (mat != null) fuel.add(mat); }
    }

    static final String NO_FUEL = "Its fuel list is empty: add a fuel under Fuel list in the hut menu."; // the mod's FURNACE_USER_NO_FUEL

    /** Anything that burns in a furnace and isn't food (lava buckets would leave an empty bucket in the furnace): what a fuel list may hold. */
    public static boolean burns(ItemStack i) {
        Material m = i.getType();
        return m.isFuel() && !m.isEdible() && m != Material.LAVA_BUCKET
                && !dev.minecp.Items.ours(i); // not our sticks (Build Tool, scepters)
    }

    /**
     * The hut building's blocks of these types (its furnaces and smokers): where its blueprint has them, still there
     * (the mod's FurnaceUserModule registers its furnaces as they are built; a player's furnace doesn't count). None
     * before level 1.
     */
    static List<Block> in(Colony colony, Hut hut, Material... types) {
        var wanted = EnumSet.noneOf(Material.class);
        wanted.addAll(List.of(types));
        List<Block> found = new ArrayList<>();
        for (var s : hut.placed()) if (wanted.contains(s.data().getMaterial()) && s.block().getType() == s.data().getMaterial()) found.add(s.block());
        return found;
    }

    /**
     * One step at the first furnace that needs it: what it made goes into the chest (what doesn't fit stays), an empty
     * furnace gets {@code input} (null: nothing to put in, at most {@link #LOAD} of it), and one with something to
     * burn and no fuel gets fuel from the chest; but no more than {@code maxBusy} furnaces smelt at once (the mod's
     * getMaxUsableFurnaces). Walks there first. @return false if no furnace needed anything.
     */
    static boolean tend(Job job, Colonist w, List<Block> furnaces, Inventory chest, Supplier<ItemStack> input, Predicate<ItemStack> fuel, int maxBusy) {
        int busy = 0;
        for (Block b : furnaces) if (b.getState(false) instanceof Furnace f && !empty(f.getInventory().getSmelting())) busy++;
        for (Block b : furnaces) {
            if (!(b.getState(false) instanceof Furnace f)) continue;
            FurnaceInventory inv = f.getInventory();
            boolean collect = !empty(inv.getResult()) && fits(chest, inv.getResult());
            ItemStack in = empty(inv.getSmelting()) && busy < maxBusy ? input.get() : null;
            boolean burning = !empty(inv.getSmelting()) || in != null;
            ItemStack fuelItem = burning && empty(inv.getFuel()) && f.getBurnTime() <= 0 ? first(chest, fuel) : null;
            if (!collect && in == null && fuelItem == null) continue;
            w.setStatus(job.hut.type.worker + ": working");
            if (w.location().distance(b.getLocation().toCenterLocation()) > 4) { w.goBeside(b); return true; }
            if (collect) {
                var left = chest.addItem(inv.getResult()).values();
                inv.setResult(left.isEmpty() ? null : left.iterator().next());
                job.experience(w, job instanceof Crafter ? CRAFTER_XP : COOK_XP);
            }
            if (in != null) inv.setSmelting(take(chest, in));
            if (fuelItem != null) inv.setFuel(take(chest, fuelItem));
            job.note = null;
            job.act(w);
            job.cooldown = 20;
            return true;
        }
        return false;
    }

    /**
     * Its worker's skill speeds up the lit furnaces: {@code ticks} more of cooking and burning each second (the mod's
     * accelerateFurnaces). Ours: a furnace stops one tick short of done, so vanilla finishes the item.
     */
    static void speedUp(List<Block> furnaces, int ticks) {
        if (ticks <= 0) return;
        for (Block b : furnaces) {
            if (!b.getWorld().isChunkLoaded(b.getX() >> 4, b.getZ() >> 4) || !(b.getState(false) instanceof Furnace f)) continue;
            if (f.getBurnTime() <= 0 || empty(f.getInventory().getSmelting())) continue;
            f.setCookTime((short) Math.min(f.getCookTime() + ticks, Math.max(f.getCookTime(), f.getCookTimeTotal() - 1)));
            f.setBurnTime((short) Math.max(1, f.getBurnTime() - ticks));
        }
    }

    // the mod's BASE_XP_GAIN for taking out what a furnace made: its smelters' 5 (EntityAIWorkSmelter,
    // AbstractEntityAIRequestSmelter), the cook's 2 (AbstractEntityAIUsesFurnace)
    private static final double CRAFTER_XP = 5, COOK_XP = 2;
    static final int SPEED_UP_PER_10 = 2; // accelerateFurnaces: 2 extra ticks a second per 10 skill levels

    static boolean empty(ItemStack i) {
        return i == null || i.isEmpty();
    }

    /** Whether the chest takes at least one of {@code item}. */
    static boolean fits(Inventory chest, ItemStack item) {
        for (ItemStack i : chest.getStorageContents()) if (empty(i) || i.isSimilar(item) && i.getAmount() < i.getMaxStackSize()) return true;
        return false;
    }

    /** Whether one of the furnaces holds something it made that the chest has no room for. */
    static boolean stuck(List<Block> furnaces, Inventory chest) {
        for (Block b : furnaces)
            if (b.getState(false) instanceof Furnace f && !empty(f.getInventory().getResult()) && !fits(chest, f.getInventory().getResult())) return true;
        return false;
    }

    static ItemStack first(Inventory chest, Predicate<ItemStack> test) {
        for (ItemStack i : chest.getContents()) if (!empty(i) && test.test(i)) return i;
        return null;
    }

    /** Takes up to {@link #LOAD} of {@code like} (no more than its amount) out of the chest. */
    private static ItemStack take(Inventory chest, ItemStack like) {
        ItemStack want = like.asQuantity(Math.min(LOAD, like.getAmount()));
        int left = chest.removeItem(want.clone()).values().stream().mapToInt(ItemStack::getAmount).sum();
        return want.asQuantity(want.getAmount() - left);
    }
}
