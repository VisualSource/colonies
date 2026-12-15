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
 * The restaurant: the cook serves citizens waiting at the Cook's Hut with the foods on its menu (the mod's
 * RestaurantMenuModule), and keeps the furnaces and smokers in its building cooking raw food for them, with fuel
 * from the chest.
 */
public final class Cook extends Job {

    public final Deque<Meal> waiting = new ArrayDeque<>(); // citizens at the restaurant, first come first served
    private final List<ItemStack> serving = new ArrayList<>(); // food it carries to the next customer
    private List<Block> furnaces = List.of();
    final java.util.Set<Material> fuel = Furnaces.startingFuel(); // what it burns (the mod's fuel list); saved
    /** The foods it serves and keeps (the mod's menu); players choose them. Saved. */
    final java.util.Set<Material> menu = new java.util.LinkedHashSet<>();
    private boolean menuFromChest; // a restaurant from before 1.4.0, which had no menu: it starts with the foods in its chest
    private static final int FOODS_PER_LEVEL = 5; // the mod's STOCK_PER_LEVEL

    public Cook(Hut hut, Colony colony) {
        super(hut, colony);
    }

    private static final int LEVEL_TO_FEED_PLAYER = 10, SATURATION_TO_SERVE = 16; // the mod's: a player under food level 10 gets level x 16 nutrition

    private List<Block> seats = List.of(), outdoor = List.of();
    private int seatsLevel = -1;

    /** Where customers sit (its blueprint's sit, sit_in and sit_out tags, the mod's getNextSittingPosition); not those outside in the rain. */
    public List<Block> seats() {
        if (seatsLevel != hut.level) {
            var o = hut.built();
            seats = o == null ? List.of() : List.copyOf(o.seats);
            outdoor = o == null ? List.of() : List.copyOf(o.spots.getOrDefault("sit_out", List.of()));
            seatsLevel = hut.level;
        }
        if (outdoor.isEmpty() || !hut.block.getWorld().hasStorm()) return seats;
        return seats.stream().filter(b -> !outdoor.contains(b)).toList();
    }

    /** Most foods on its menu: 5 a hut level. */
    int mostFoods() {
        return hut.level * FOODS_PER_LEVEL;
    }

    /** Food on its menu: what it serves, keeps and cooks. */
    public boolean onMenu(ItemStack i) {
        return i != null && menu.contains(i.getType()) && Food.isMeal(i);
    }

    /** What its furnaces make {@code food} from (the mod's first smelting recipe by result), or null. */
    private static Material raw(Material food) {
        for (var e : Food.cooked().entrySet()) if (e.getValue() == food) return e.getKey();
        return null;
    }

    /** Raw food for something on its menu. */
    private boolean rawForMenu(ItemStack i) {
        Material cooked = i == null ? null : Food.cooked().get(i.getType());
        return cooked != null && menu.contains(cooked);
    }

    /**
     * A player in the restaurant who may manage huts, under food level 10, with room and no food on them, while the
     * chest has food (the mod's checkForImportantJobs).
     */
    private org.bukkit.entity.Player hungryPlayer() {
        if (inChest(this::onMenu) == 0) return null;
        for (var p : hut.block.getWorld().getPlayers())
            if (p.getFoodLevel() < LEVEL_TO_FEED_PLAYER && colony.permissions.has(p, dev.minecp.colony.Action.MANAGE_HUTS)
                    && colony.inBuilding(hut, p.getLocation()) && p.getInventory().firstEmpty() >= 0
                    && java.util.Arrays.stream(p.getInventory().getStorageContents()).noneMatch(Food::isMeal))
                return p;
        return null;
    }


    @Override
    public boolean worksInRain() {
        return true; // the mod's cook works indoors
    }

    @Override
    public List<Want> wants() {
        List<Want> wants = new ArrayList<>();
        if (hut.level < 1) return wants;
        for (Material m : menu) { // the mod's menu requests: a stack a hut level of each, and of what it is cooked from, up to a stack at a time, minimum 1
            Material raw = raw(m);
            int max = m.getMaxStackSize(), target = max * hut.level;
            int missing = target - inChest(i -> i.getType() == m) - (raw == null ? 0 : inChest(i -> i.getType() == raw));
            if (missing <= (colony.research.effect(dev.minecp.research.Effects.MIN_ORDER) > 0 ? max / 4 : 0)) continue;
            int n = Math.min(max, missing);
            wants.add(new Want(name(m), i -> i.getType() == m && Food.isMeal(i), n, 1));
            if (raw != null) wants.add(new Want(name(raw) + " to cook", i -> i.getType() == raw, Math.min(raw.getMaxStackSize(), n), 1));
        }
        if (!furnaces.isEmpty() && !fuel.isEmpty() && inChest(this::isFuel) + has(this::isFuel) == 0) // the mod's: out of fuel (chest and worker), a stack a furnace, minimum 1
            wants.add(new Want("fuel", this::isFuel, Furnaces.FUEL_PER_FURNACE * furnaces.size(), 1));
        return wants;
    }

    /** The mod's reachedMaxToKeep: no more cooking once it holds over (level squared) x 9 food fit for its own level - 1. */
    private boolean fullOfFood() {
        return inChest(i -> Food.isMeal(i) && Food.forLevel(i, hut.level - 1)) > hut.level * hut.level * 9;
    }

    /**
     * A stack a hut level of each food on its menu and its raw food (the mod's), and of fuel (FurnaceUserModule); anything
     * else goes to the warehouse. An old restaurant not yet given its menu keeps all its food, as before 1.4.0.
     */
    @Override
    int keep(ItemStack item) {
        if (isFuel(item)) return Furnaces.FUEL_PER_FURNACE * hut.level;
        if (menuFromChest) return Food.isMeal(item) || Food.cooked().containsKey(item.getType()) ? Integer.MAX_VALUE : 0;
        return onMenu(item) || rawForMenu(item) ? item.getMaxStackSize() * hut.level : 0;
    }

    @Override
    public List<Component> info(Colony c) {
        List<Component> lines = new ArrayList<>();
        lines.add(Component.text(hut.level == 0 ? "The restaurant opens once level 1 is built."
                : "Hungry citizens without food in their hut or house come here to be served the foods on its menu (Menu). "
                + "It asks for a stack a hut level of each, or the raw food and fuel to cook them in the furnaces and smokers nearby.", NamedTextColor.GRAY));
        if (hut.level >= 1 && menu.isEmpty()) lines.add(Component.text("Choose the foods it serves (Menu).", NamedTextColor.YELLOW));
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
        w.chat.raise("Please add some food options to the menu so I can start serving food to the citizens!", dev.minecp.citizen.Chat.Priority.BLOCKING,
                () -> menu.isEmpty() && hut.level >= 1 && colony.jobs.contains(this)); // the mod's FURNACE_USER_NO_FOOD
        if (w.isMoving() || --cooldown > 0) return;
        Inventory chest = chest();
        if (chest == null) return;
        waiting.removeIf(m -> !m.isWaiting());

        org.bukkit.entity.Player player = hungryPlayer(); // the mod's cook serves players first
        if (player != null) {
            w.setStatus("Cook: working");
            if (w.location().distance(player.getLocation()) > 3) { w.goBeside(player.getLocation().getBlock()); return; }
            List<ItemStack> food = Food.take(chest, hut.level * SATURATION_TO_SERVE, this::onMenu, (a, b) -> 0);
            player.getInventory().addItem(food.toArray(ItemStack[]::new)).values()
                    .forEach(i -> player.getWorld().dropItemNaturally(player.getLocation(), i));
            player.sendMessage(Component.text(w.name + ": Here Governor, take this food!", NamedTextColor.GREEN));
            act(w);
            cooldown = 10;
            return;
        }

        if (!waiting.isEmpty()) { // serving comes first
            Meal next = waiting.peek();
            if (serving.isEmpty()) {
                if (!atHut(w)) { w.setStatus("Cook: working"); goToHut(w); return; }
                serving.addAll(Food.take(chest, next.hunger(colony), Meal.may(next.colonist, colony.jobOf(next.colonist)).and(this::onMenu), next.colonist.foodOrder())); // what it may eat from the menu, least recently eaten first
                if (serving.isEmpty()) { // nothing it may eat: on to the next guest (the mod's poll); this one takes food itself once its wait is up
                    note = menu.isEmpty() ? "Nothing on its menu to serve." : "No food from its menu this guest may eat: it waits for more, or raw food and fuel to cook.";
                    waiting.poll();
                    return;
                }
            }
            if (!serving.isEmpty()) {
                w.setStatus("Cook: working");
                Block at = next.colonist.location().getBlock();
                if (w.location().distance(next.colonist.location()) > 3) { w.goBeside(at); return; }
                waiting.poll();
                Hut home = next.colonist.home;
                if (home != null && home.level > hut.level + 1) // the mod's POOR_RESTAURANT_INTERACTION
                    w.chat.notice("My dining hall needs an upgrade to meet the expectations of my guests. It currently falls short of their standards!", dev.minecp.citizen.Chat.Priority.IMPORTANT);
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
        if (Furnaces.tend(this, w, furnaces, chest, () -> fullOfFood() ? null : Furnaces.first(chest, this::rawForMenu), this::isFuel, Integer.MAX_VALUE)) return;
        // an empty fuel list: tend above still takes out what is done, it just adds no fuel
        idle(w, fuel.isEmpty() ? Furnaces.NO_FUEL : Furnaces.stuck(furnaces, chest) ? "The hut chest is full." : waiting.isEmpty() ? null : note, 40, hut.block);
    }

    /** Its worker speeds its furnaces up: its adaptability (main skill) / 10 x 2 ticks a second (the mod's AbstractEntityAIUsesFurnace). */
    @Override
    public void everySecond() {
        fillMenuFromChest();
        if (colony.worker(this) != null) Furnaces.speedUp(furnaces, skill(0) / 10 * Furnaces.SPEED_UP_PER_10);
    }

    /** What it burns: anything that burns, if its fuel list has it. */
    private boolean isFuel(ItemStack i) {
        return fuel.contains(i.getType()) && Furnaces.burns(i);
    }

    /**
     * Ours: a restaurant from before 1.4.0, which had no menu, gets the foods in its chest (up to its limit) once it is
     * built and its chest is loaded, whether or not it has a cook, so it keeps serving them.
     */
    private void fillMenuFromChest() {
        if (!menuFromChest || hut.level < 1 || !hut.block.getWorld().isChunkLoaded(hut.block.getX() >> 4, hut.block.getZ() >> 4)) return;
        Inventory chest = chest();
        if (chest == null) return;
        for (ItemStack i : chest.getContents()) if (Food.isMeal(i) && menu.size() < mostFoods()) menu.add(i.getType());
        menuFromChest = false;
    }

    @Override
    public void save(org.bukkit.configuration.ConfigurationSection s, Colony c) {
        super.save(s, c);
        Furnaces.saveFuel(s, fuel);
        if (!menuFromChest) s.set("menu", menu.stream().map(Material::name).toList()); // not yet converted: still an old save
    }

    @Override
    public void load(org.bukkit.configuration.ConfigurationSection s, Colony c) {
        super.load(s, c);
        Furnaces.loadFuel(s, fuel);
        for (String m : s.getStringList("menu")) { Material food = Material.matchMaterial(m); if (food != null) menu.add(food); }
        menuFromChest = !s.contains("menu"); // saved before 1.4.0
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

    @Override
    public List<ItemList> lists() {
        return List.of(fuelList(fuel), new ItemList("Menu (" + menu.size() + " of " + mostFoods() + ")", "menu",
                "The foods it serves and keeps: a stack a hut level of each, or what they are cooked from. Citizens only eat what their house level allows "
                        + "(from level 3, food worth at least the level + 1), so a menu with better food serves better houses.", menu,
                i -> Food.isMeal(new ItemStack(i.getType())) && Food.forLevel(new ItemStack(i.getType()), hut.level - 1)
                        && menu.size() < mostFoods(), // the mod offers food for its level - 1
                Job::name, "can't be added: it isn't food citizens eat, it is too poor for this level (from level 4, worth at least the level), or the menu is full."));
    }
}
