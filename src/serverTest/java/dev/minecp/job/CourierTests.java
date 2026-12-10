package dev.minecp.job;

import dev.minecp.Ctx;
import dev.minecp.citizen.Colonist;
import dev.minecp.colony.Colony;
import dev.minecp.colony.Hut;
import dev.minecp.colony.Settings;
import dev.minecp.logistics.Warehouse;
import org.bukkit.Material;
import org.bukkit.block.Container;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.UUID;

import static dev.minecp.Ctx.check;
import static dev.minecp.Ctx.equal;

/** Couriers' choice of task and the warehouse's sorting. */
public final class CourierTests {
    private CourierTests() {}

    private static final int MINUTE = 20 * 60;

    private static Inventory chest(Hut h) {
        return ((Container) h.block.getState(false)).getInventory();
    }

    /**
     * The mod's task choice: of two huts with surplus, the one with the higher pickup priority first; "pick up now" puts
     * a hut first, once; a courier with adaptability 10 takes two deliveries for one hut on one trip.
     */
    public static void choice(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.await("a citizen to move in", 2 * MINUTE, () -> !c.colonists.isEmpty());
        t.sync(() -> {
            Hut store = t.place(c, Hut.Type.WAREHOUSE, 8, 0);
            store.level = 1;
            Hut ch = t.place(c, Hut.Type.COURIER, -8, 0);
            ch.level = 1;
            Courier k = (Courier) c.jobsAt(ch).getFirst();
            Hut a = t.place(c, Hut.Type.LUMBERJACK, 8, 8), b = t.place(c, Hut.Type.LUMBERJACK, 8, -8); // as far from the warehouse
            Job ja = c.jobsAt(a).getFirst(), jb = c.jobsAt(b).getFirst();
            chest(a).addItem(new ItemStack(Material.COBBLESTONE, 64));
            chest(b).addItem(new ItemStack(Material.COBBLESTONE, 64));
            a.set(Settings.PICKUP_PRIORITY, "10");
            b.set(Settings.PICKUP_PRIORITY, "1");
            Warehouse wh = c.warehouse();
            check(wh != null, "a warehouse");
            check(k.pickTask(wh) && k.serving == ja, "the priority 10 hut first, got " + (k.serving == null ? null : k.serving.hut.type));
            k.serving = null;
            a.set(Settings.PICKUP_PRIORITY, "3");
            ja.pickupDay = Integer.MAX_VALUE; // its pickup not due yet (priority 10 made it due today)
            check(!Courier.pickupNow(jb), "a pickup is open already: refused, as the mod's");
            check(k.pickTask(wh) && k.serving == jb, "but due today: that hut first");
            k.serving = null;
            chest(a).clear();
            chest(b).clear();
            check(!k.pickTask(wh), "nothing left to do");
            check(Courier.pickupNow(jb), "no pickup open: pick up now is taken");
            check(!Courier.pickupNow(jb), "a second time: already asked for");
            jb.pickupNow = false;

            Colonist x = c.colonists.getFirst();
            c.hire(k, x);
            setLevel(x, dev.minecp.citizen.Skills.Skill.ADAPTABILITY, 10);
            check(k.maxDeliveries() == 3, "1 + adaptability / 5 deliveries a trip, got " + k.maxDeliveries());
            Hut post = t.place(c, Hut.Type.POST_BOX, 16, 0);
            PostBox pb = (PostBox) c.jobsAt(post).getFirst();
            pb.order(new ItemStack(Material.STONE), 10, true);
            pb.order(new ItemStack(Material.OAK_PLANKS), 10, true);
            chest(store).addItem(new ItemStack(Material.STONE, 20), new ItemStack(Material.OAK_PLANKS, 20));
            c.requests.refresh();
            check(k.pickTask(wh) && k.serving == pb, "a delivery to the postbox, got " + (k.serving == null ? null : k.serving.hut.type));
            equal(2, k.wants.size(), "both of its deliveries on one trip: " + k.wants);
            return null;
        });
    }

    /**
     * The whole delivery: a postbox order the warehouse has the stock for is carried there by the colony's courier, and
     * the request is gone once it is in the postbox's chest.
     */
    public static void delivery(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.await("a citizen to move in", 2 * MINUTE, () -> !c.colonists.isEmpty());
        Hut post = t.sync(() -> {
            Hut store = t.place(c, Hut.Type.WAREHOUSE, 8, 0);
            store.level = 1;
            chest(store).addItem(new ItemStack(Material.STONE, 32));
            Hut ch = t.place(c, Hut.Type.COURIER, -8, 0);
            ch.level = 1;
            c.hire(c.jobsAt(ch).getFirst(), c.colonists.getFirst());
            Hut box = t.place(c, Hut.Type.POST_BOX, 16, 6);
            ((PostBox) c.jobsAt(box).getFirst()).order(new ItemStack(Material.STONE), 10, false);
            c.requests.refresh();
            equal(1, c.requests.of(c.jobsAt(box).getFirst()).size(), "the order is a request");
            return box;
        });
        t.await("the courier to bring the stone", 3 * MINUTE, () -> chest(post).contains(Material.STONE, 10));
        t.sync(() -> {
            c.requests.refresh();
            check(c.requests.of(c.jobsAt(post).getFirst()).isEmpty(), "the request is filled");
            check(!chest(c.huts.stream().filter(h -> h.type == Hut.Type.WAREHOUSE).findFirst().orElseThrow()).contains(Material.STONE, 23), "it came out of the warehouse");
            return null;
        });
    }

    /**
     * The warehouse's courier list: with manual hiring nobody joins on their own; a hut on the list with no worker takes
     * no place; the list is saved, and a save from before it (1.3) puts every courier with a worker on it.
     */
    public static void list(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.await("a citizen to move in", 2 * MINUTE, () -> !c.colonists.isEmpty());
        t.sync(() -> {
            Hut store = t.place(c, Hut.Type.WAREHOUSE, 8, 0);
            store.level = 1; // 2 couriers
            store.hiring = Settings.Hiring.MANUAL;
            Hut empty = t.place(c, Hut.Type.COURIER, -8, 0), staffed = t.place(c, Hut.Type.COURIER, -8, 8), third = t.place(c, Hut.Type.COURIER, -8, -8);
            empty.level = staffed.level = third.level = 1;
            c.hire(c.jobsAt(staffed).getFirst(), c.colonists.getFirst());
            c.jobsAt(third).getFirst().worker = UUID.randomUUID(); // test only: a second worker without waiting for another citizen
            Warehouse wh = c.warehouse();
            check(!wh.takesCourier(staffed), "manual: it doesn't join on its own");
            c.warehouseCouriers.addAll(java.util.List.of(empty, staffed, third));
            check(wh.takesCourier(staffed) && wh.takesCourier(third), "the hut with nobody takes no place");
            equal(2, wh.couriersWorking(), "couriers working");

            org.bukkit.configuration.file.YamlConfiguration yaml = new org.bukkit.configuration.file.YamlConfiguration();
            dev.minecp.colony.ColonyStore.save(c, yaml);
            Colony loaded = dev.minecp.colony.ColonyStore.load(c.id, yaml);
            equal(java.util.List.of(c.huts.indexOf(empty), c.huts.indexOf(staffed), c.huts.indexOf(third)),
                    loaded.warehouseCouriers.stream().map(loaded.huts::indexOf).toList(), "the list after loading");
            yaml.set("warehouse-couriers", null); // a save from before the list
            Colony old = dev.minecp.colony.ColonyStore.load(c.id, yaml);
            var huts = old.warehouseCouriers.stream().map(old.huts::indexOf).toList();
            check(huts.contains(c.huts.indexOf(staffed)) && !huts.contains(c.huts.indexOf(empty)), "an old save: the couriers with a worker, got " + huts);
            return null;
        });
    }

    /**
     * Storage upgrades, with racks placed as a player does: without one a rack placed inside the warehouse isn't
     * storage; an upgrade lets the mod's room (a row of 9 in every blueprint rack) count as racks of 27, those placed
     * before it too; no more than that; one outside isn't the warehouse's; saved.
     */
    public static void storage(Ctx t) {
        org.bukkit.entity.Player owner = t.sync(() -> t.player("Storekeeper"));
        Colony c = t.found(owner.getUniqueId());
        t.sync(() -> {
            Hut store = t.place(c, Hut.Type.WAREHOUSE, 8, 0);
            store.level = Hut.MAX_LEVEL;
            Warehouse wh = c.warehouse();
            long built = store.placed().stream().filter(dev.minecp.build.BuildOrder.Step::rack).count();
            check(built > 0, "the level 5 warehouse has racks");
            int allowed = (int) ((built * 9 + 26) / 27);
            int[] box = c.footprint(store);
            java.util.List<org.bukkit.block.Block> spots = new java.util.ArrayList<>();
            for (int y = box[4]; y < box[5] && spots.size() <= allowed; y += 2) // apart, so no two make a double chest
                for (int x = box[0]; x < box[1] && spots.size() <= allowed; x += 2) for (int z = box[2]; z < box[3] && spots.size() <= allowed; z += 2) {
                    var b = t.world.getBlockAt(x, y, z);
                    if (store.placed().stream().noneMatch(st -> st.block().equals(b)) && !b.equals(store.block)) spots.add(b);
                }
            placeRack(owner, spots.getFirst());
            check(!c.racks(store).contains(spots.getFirst()), "without upgrades a placed rack isn't storage");
            store.storageUpgrades = 1;
            equal(allowed, wh.racksAllowed(), "a row of 9 in each of " + built + " racks, as racks of 27");
            check(c.racks(store).contains(spots.getFirst()), "the rack placed before the upgrade counts after it");
            for (var b : spots.subList(1, spots.size())) placeRack(owner, b);
            equal(allowed, wh.racksCounted(), "racks counted");
            check(!c.racks(store).contains(spots.getLast()), "one more is past the upgrade's room");
            var outside = t.world.getBlockAt(box[1] + 3, box[4] + 1, box[2]);
            placeRack(owner, outside);
            check(!store.addedRacks.contains(outside), "outside the building: not the warehouse's");

            org.bukkit.configuration.file.YamlConfiguration yaml = new org.bukkit.configuration.file.YamlConfiguration();
            dev.minecp.colony.ColonyStore.save(c, yaml);
            Colony loaded = dev.minecp.colony.ColonyStore.load(c.id, yaml);
            Hut again = loaded.huts.get(c.huts.indexOf(store));
            equal(1, again.storageUpgrades, "upgrades after loading");
            equal(store.addedRacks.size(), again.addedRacks.size(), "placed racks after loading");
            for (var b : spots) b.setType(Material.AIR);
            outside.setType(Material.AIR);
            return null;
        });
    }

    /** A player places a rack: the block set, then the place event our listeners handle. */
    private static void placeRack(org.bukkit.entity.Player p, org.bukkit.block.Block b) {
        var was = b.getState();
        b.setType(Material.CHEST);
        var e = new org.bukkit.event.block.BlockPlaceEvent(b, was, b.getRelative(org.bukkit.block.BlockFace.DOWN), dev.minecp.logistics.Rack.item(), p, true,
                org.bukkit.inventory.EquipmentSlot.HAND);
        org.bukkit.Bukkit.getPluginManager().callEvent(e);
        check(!e.isCancelled(), "the colony's owner may place a rack at " + b);
    }

    /** Test only: a citizen's skill level (Skills has no setter). */
    private static void setLevel(Colonist x, dev.minecp.citizen.Skills.Skill s, int level) {
        try {
            var f = dev.minecp.citizen.Skills.class.getDeclaredField("level");
            f.setAccessible(true);
            @SuppressWarnings("unchecked") var m = (java.util.Map<dev.minecp.citizen.Skills.Skill, Integer>) f.get(x.skills);
            m.put(s, level);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    /** The mod's sort: the same items merged into full stacks, building blocks before food, nothing lost; only from level 3. */
    public static void sort(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.sync(() -> {
            Hut store = t.place(c, Hut.Type.WAREHOUSE, 8, 0);
            store.level = Warehouse.SORT_LEVEL;
            Inventory inv = chest(store);
            inv.setItem(0, new ItemStack(Material.BREAD, 5));
            inv.setItem(3, new ItemStack(Material.COBBLESTONE, 10));
            inv.setItem(7, new ItemStack(Material.BREAD, 7));
            inv.setItem(12, new ItemStack(Material.COBBLESTONE, 60));
            c.warehouse().sort();
            equal(new ItemStack(Material.COBBLESTONE, 64), inv.getItem(0), "a full stack of cobblestone first");
            equal(new ItemStack(Material.COBBLESTONE, 6), inv.getItem(1), "then the rest of it");
            equal(new ItemStack(Material.BREAD, 12), inv.getItem(2), "then the bread, merged");
            check(inv.getItem(3) == null, "nothing after");
            return null;
        });
    }
}
