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

    /**
     * Vanilla's hurt cooldown, as the mod's citizens have: standing in fire for 2 s costs a few points, not a hit each tick
     * (which would kill it at once), and a second hit in the same tick counts only by what it adds.
     */
    public static void hurtCooldown(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.await("a citizen to be out", 2 * 20 * 60, () -> !c.colonists.isEmpty() && c.colonists.getFirst().living() != null);
        Colonist x = c.colonists.getFirst();
        t.sync(() -> {
            var cactus = io.papermc.paper.registry.RegistryAccess.registryAccess().getRegistry(io.papermc.paper.registry.RegistryKey.DAMAGE_TYPE)
                    .get(org.bukkit.NamespacedKey.minecraft("cactus"));
            check(x.afterCooldown(1, cactus) == 1, "a first hit counts");
            check(x.afterCooldown(1, cactus) == 0, "the same again in the cooldown doesn't");
            check(x.afterCooldown(3, cactus) == 2, "a bigger one counts by the difference");
            x.talkTicks = 20 * 60; // stands still
            x.health = 20;
            x.teleportTo(t.at(6, 0, 6));
            t.at(6, 0, 6).setType(Material.FIRE, false);
        });
        t.ticks(40);
        t.sync(() -> {
            t.at(6, 0, 6).setType(Material.AIR);
            check(c.colonists.contains(x) && x.health > 8, "alive after 2 s in fire, health " + x.health);
        });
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

    /** The mod's diseases come from the plugin's own pack's colony/diseases, not the code's fallback. */
    public static void diseases(Ctx t) {
        t.sync(() -> {
            check(Disease.all() != Disease.DEFAULTS, "diseases read from a data pack");
            equal(List.of("influenza", "measles", "smallpox"), Disease.all().stream().map(d -> d.label).sorted().toList(), "the pack's diseases");
            equal(List.of(Material.CARROT, Material.POTATO), Disease.byId("minecolonies:influenza").cures, "influenza's cure");
        });
    }

    /** A house as the builder leaves it: the hut placed and its level 1 building pasted, beds and all. */
    private static Hut builtHouse(Ctx t, Colony c, int dx, int dz) {
        Hut house = t.place(c, Hut.Type.HOUSE, dx, dz);
        house.level = 1;
        var o = house.built();
        check(o != null, "the house's building is in the data pack");
        o.paste();
        house.block.setType(Hut.Type.HOUSE.block); // its hut block, whatever the blueprint has there
        return house;
    }

    /** The bed heads its blueprint has, as the colony counts them. */
    private static List<org.bukkit.block.Block> beds(Hut h) {
        return h.placed().stream().filter(st -> org.bukkit.Tag.BEDS.isTagged(st.data().getMaterial())).map(st -> st.block()).toList();
    }

    /** Night and morning (the mod's sleep handler): at nightfall a citizen walks home and lies in its bed; at dawn it gets up. */
    public static void night(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.await("a citizen to move in", 2 * MINUTE, () -> !c.colonists.isEmpty());
        Colonist x = t.sync(() -> {
            Colonist first = c.colonists.getFirst();
            first.home = builtHouse(t, c, 24, 0);
            check(!beds(first.home).isEmpty(), "the house has beds");
            t.world.setTime(13000); // night: beds can be used
            return first;
        });
        t.await("the citizen to go to bed", 2 * MINUTE, () -> x.bed() != null, () -> {
            if (org.bukkit.Bukkit.getCurrentTick() % 200 < 10) t.plugin.getLogger().info("night: " + x.status() + " at " + x.location());
        });
        t.sync(() -> {
            check(beds(x.home).contains(x.bed()), "in its own house's bed");
            t.world.setTime(1000); // morning
            return null;
        });
        t.await("the citizen to get up", MINUTE, () -> x.bed() == null);
    }

    /**
     * A death (the mod's onDeath and grave): the citizen is gone, the event log has it, and a grave holds what it carried;
     * then the Graveyard's undertaker digs the grave up and takes the items to its hut.
     */
    public static void grave(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.await("two citizens to move in", 4 * MINUTE, () -> c.colonists.size() >= 2);
        Hut yard = t.sync(() -> {
            Colonist dying = c.colonists.getLast();
            dying.inventory(c.inventorySlots()).addItem(new ItemStack(Material.DIAMOND, 3));
            int before = c.colonists.size();
            c.health.kill(dying);
            equal(before - 1, c.colonists.size(), "one citizen fewer");
            equal(dying.name, c.events.peekLast().who(), "the death is logged");
            equal(1, c.graves.size(), "a grave");
            check(c.graves.getFirst().items.contains(Material.DIAMOND, 3), "holding what it carried");

            Hut g = t.place(c, Hut.Type.GRAVEYARD, 0, 24);
            g.level = 1;
            var o = g.built();
            check(o != null, "the graveyard's building is in the data pack");
            o.paste();
            g.block.setType(Hut.Type.GRAVEYARD.block);
            c.storage(g).addItem(new ItemStack(Material.STONE_SHOVEL)); // stone at most at hut level 1
            Colonist digger = c.colonists.getFirst();
            for (Skills.Skill s : Skills.Skill.values()) digger.skills.shift(s, 98); // quick work: strength empties, mana brings back
            c.hire(c.jobsAt(g).getFirst(), digger);
            return g;
        });
        t.await("the undertaker to dig up the grave and bring the diamonds", 4 * MINUTE,
                () -> c.graves.isEmpty() && c.storage(yard).contains(Material.DIAMOND, 3)); // brought back or buried, what it held comes in
    }

    /** The "!" rides the body, over its head, through walking and teleports. */
    public static void headIcon(Ctx t) {
        Colonist c = t.sync(() -> {
            Colonist n = new Colonist(UUID.randomUUID(), "Talker", 0, t.at(0, 0, 0).getLocation().add(0.5, 0, 0.5));
            n.tick();
            n.chat.notice("hello", Chat.Priority.IMPORTANT);
            n.heard(t.world.getGameTime());
            n.tick();
            return n;
        });
        java.util.function.Supplier<String> where = () -> {
            var body = (org.bukkit.entity.Mannequin) t.world.getNearbyEntities(c.location(), 1, 3, 1, e -> e instanceof org.bukkit.entity.Mannequin).iterator().next();
            var icons = body.getPassengers().stream().filter(e -> e instanceof org.bukkit.entity.TextDisplay).toList();
            check(icons.size() == 1, "one icon riding the body (" + body.getPassengers() + ")");
            double above = icons.getFirst().getLocation().getY() - body.getLocation().getY();
            check(above > 1.5 && above < 2.2, "it rides over its head (" + above + ")");
            return body.getLocation().toVector().toString();
        };
        t.sync(where::get);
        var end = t.sync(() -> t.at(8, 0, 0).getLocation().add(0.5, 0, 0.5));
        check(t.sync(() -> c.walk(end)), "a way there");
        for (int i = 0; i < 200 && t.sync(() -> c.location().distance(end) > 1); i++) { t.sync(c::tick); t.ticks(1); }
        t.sync(() -> { check(c.location().distance(end) <= 1, "it walked with the icon on (" + c.location().toVector() + ")"); where.get(); });
        t.sync(() -> { c.teleportTo(t.at(0, 0, 4)); c.tick(); });
        t.ticks(1);
        t.sync(() -> {
            check(c.location().getBlock().equals(t.at(0, 0, 4)), "teleported with the icon on (" + c.location().toVector() + ")");
            check(where.get().equals(c.location().toVector().toString()), "the body went too");
            c.chat.answer("hello", Chat.Answer.OKAY, t.world.getGameTime());
            c.heard(t.world.getGameTime());
            c.tick();
            check(t.world.getNearbyEntities(c.location(), 2, 4, 2, e -> e instanceof org.bukkit.entity.TextDisplay).isEmpty(), "answered: the icon is gone");
            c.despawn();
        });
    }
}
