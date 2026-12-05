package dev.minecp.job;

import dev.minecp.citizen.Colonist;
import dev.minecp.citizen.Food;
import dev.minecp.citizen.Meal;
import dev.minecp.colony.Colony;
import dev.minecp.colony.Hut;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.Furnace;
import org.bukkit.inventory.FurnaceInventory;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * The restaurant: the cook serves citizens waiting at the Cook's Hut with food from its chest, and keeps the
 * furnaces and smokers in its building cooking the raw food in the chest, with fuel from the chest.
 */
public final class Cook extends Job {

    public final Deque<Meal> waiting = new ArrayDeque<>(); // citizens at the restaurant, first come first served
    private final List<ItemStack> serving = new ArrayList<>(); // food it carries to the next customer
    private List<Block> furnaces = List.of();
    public final java.util.Set<Material> fuel = Furnaces.startingFuel(); // what it burns (the mod's fuel list); saved

    public Cook(Hut hut, Colony colony) {
        super(hut, colony);
    }

    private static final int STOCK = 32; // ours: food and raw food it keeps on hand


    @Override
    public boolean worksInRain() {
        return true; // the mod's cook works indoors
    }

    @Override
    public List<Want> wants() {
        List<Want> wants = new ArrayList<>();
        if (hut.level < 1) return wants;
        // Ask once below half, for a full stock, so couriers come with a load rather than a few at a time.
        int meals = inChest(Food::isMeal), raw = inChest(i -> Food.cooked().containsKey(i.getType()));
        if (meals < STOCK / 2) wants.add(new Want("food", Food::isMeal, STOCK - meals, 1)); // the mod's Food request: minimum 1
        if (raw < STOCK / 2) wants.add(new Want("raw food to cook", i -> Food.cooked().containsKey(i.getType()), STOCK - raw, 1)); // ours
        if (!furnaces.isEmpty() && !fuel.isEmpty() && inChest(this::isFuel) + has(this::isFuel) == 0) // the mod's: out of fuel (chest and worker), a stack a furnace, minimum 1
            wants.add(new Want("fuel", this::isFuel, Furnaces.FUEL_PER_FURNACE * furnaces.size(), 1));
        return wants;
    }

    /** Food and raw food stay, and a stack of fuel a hut level (the mod's FurnaceUserModule); anything else goes to the warehouse. */
    @Override
    int keep(ItemStack item) {
        if (isFuel(item)) return Furnaces.FUEL_PER_FURNACE * hut.level;
        return Food.isMeal(item) || Food.cooked().containsKey(item.getType()) ? Integer.MAX_VALUE : 0;
    }

    @Override
    public List<Component> info(Colony c) {
        List<Component> lines = new ArrayList<>();
        lines.add(Component.text(hut.level == 0 ? "The restaurant opens once level 1 is built."
                : "Hungry citizens without food in their hut or house come here to be served. Put food in this chest, "
                + "or raw food and fuel: the cook cooks it in the furnaces and smokers nearby.", NamedTextColor.GRAY));
        if (!waiting.isEmpty()) lines.add(Component.text("Waiting to be served: " + waiting.size()));
        return lines;
    }

    @Override
    public void tick(Colonist w) {
        if (hut.level < 1) {
            w.setStatus("Cook: idle"); // the hut menu says it starts at level 1
            w.wander(hut.block.getLocation().toCenterLocation());
            return;
        }
        if (w.isMoving() || --cooldown > 0) return;
        Inventory chest = chest();
        if (chest == null) return;
        waiting.removeIf(m -> !m.isWaiting());

        if (!waiting.isEmpty()) { // serving comes first
            Meal next = waiting.peek();
            if (serving.isEmpty()) {
                if (!atHut(w)) { w.setStatus("Cook: working"); goToHut(w); return; }
                serving.addAll(Food.take(chest, next.hunger(colony), dev.minecp.citizen.Meal.may(colony.jobOf(next.colonist)))); // what that worker may eat
                if (serving.isEmpty()) note = "No food to serve: put food in the chest, or raw food and fuel to cook.";
            }
            if (!serving.isEmpty()) {
                w.setStatus("Cook: working");
                Block at = next.colonist.location().getBlock();
                if (w.location().distance(next.colonist.location()) > 3) { w.goBeside(at); return; }
                waiting.poll();
                next.serve(new ArrayList<>(serving));
                serving.clear();
                act(w);
                experience(w, 2); // the mod's BASE_XP_GAIN for each meal served
                cooldown = 10;
                return;
            }
        }

        furnaces = Furnaces.in(colony, hut, Material.FURNACE, Material.SMOKER);
        if (furnaces.isEmpty()) { idle(w, "No furnace or smoker near the hut to cook with.", 40, hut.block); return; }
        if (Furnaces.tend(this, w, furnaces, chest, () -> Furnaces.first(chest, i -> Food.cooked().containsKey(i.getType())), this::isFuel, Integer.MAX_VALUE)) return;
        // an empty fuel list: tend above still takes out what is done, it just adds no fuel
        idle(w, fuel.isEmpty() ? Furnaces.NO_FUEL : Furnaces.stuck(furnaces, chest) ? "The hut chest is full." : waiting.isEmpty() ? null : note, 40, hut.block);
    }

    /** Its worker speeds its furnaces up: its adaptability (main skill) / 10 x 2 ticks a second (the mod's AbstractEntityAIUsesFurnace). */
    @Override
    public void everySecond() {
        if (colony.worker(this) != null) Furnaces.speedUp(furnaces, skill(0) / 10 * Furnaces.SPEED_UP_PER_10);
    }

    /** What it burns: anything that burns, if its fuel list has it. */
    private boolean isFuel(ItemStack i) {
        return fuel.contains(i.getType()) && Furnaces.burns(i);
    }

    @Override
    public void save(org.bukkit.configuration.ConfigurationSection s, Colony c) {
        super.save(s, c);
        Furnaces.saveFuel(s, fuel);
    }

    @Override
    public void load(org.bukkit.configuration.ConfigurationSection s, Colony c) {
        super.load(s, c);
        Furnaces.loadFuel(s, fuel);
    }

    /** Food it was carrying goes back to the chest when the job ends. */
    @Override
    public void dropCarried() {
        stow();
    }

    @Override
    public List<ItemStack> takeCarried() {
        List<ItemStack> all = super.takeCarried();
        all.addAll(serving);
        serving.clear();
        return all;
    }

    /** Food on its way to a customer goes back in the chest (it isn't saved); what doesn't fit drops at the hut. */
    @Override
    public void stow() {
        Inventory chest = chest();
        var at = hut.block.getLocation().toCenterLocation();
        for (ItemStack i : serving)
            for (ItemStack over : chest == null ? List.of(i) : chest.addItem(i).values()) at.getWorld().dropItemNaturally(at, over);
        serving.clear();
    }
}
