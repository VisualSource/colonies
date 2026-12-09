package dev.minecp.logistics;

import dev.minecp.colony.Colony;
import dev.minecp.colony.Hut;

import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * The colony's store: the warehouse hut chest and the storage racks around it, as in the mod (plain chests and
 * barrels don't count).
 */
public final class Warehouse {
    public final Hut hut;
    private final Colony colony;

    public Warehouse(Hut hut, Colony colony) {
        this.hut = hut;
        this.colony = colony;
    }

    public static final int COURIERS_PER_LEVEL = 2; // the mod's CourierAssignmentModule
    public static final int MAX_UPGRADES = 3; // the mod's MAX_STORAGE_UPGRADE: 1 emerald block each, at the warehouse's top level
    private static final int RACK_SLOTS = 27, ROW = 9; // a rack's slots; what each upgrade adds to every rack in the mod

    /**
     * How many racks players may add inside the building: the mod's storage upgrades give every rack of the building
     * a row of 9 slots more, which vanilla chests can't do, so each upgrade allows that much room as racks of 27 instead.
     */
    public int racksAllowed() {
        int built = (int) hut.placed().stream().filter(dev.minecp.build.BuildOrder.Step::rack).count();
        return hut.storageUpgrades * ((built * ROW + RACK_SLOTS - 1) / RACK_SLOTS);
    }

    /**
     * A player placed a rack inside the building, not on one of the blueprint's spots: it goes on the list, and counts
     * while it is among the first {@link #racksAllowed} there (so racks placed before an upgrade count after it).
     * @return whether it counts now; null when it isn't the warehouse's (outside the building).
     */
    public Boolean addRack(Block b) {
        if (!colony.inBuilding(hut, b)) return null;
        if (hut.placed().stream().anyMatch(s -> s.rack() && s.block().equals(b))) return true; // a blueprint rack put back
        hut.addedRacks.removeIf(r -> !Rack.is(r) || !colony.inBuilding(hut, r) || r.equals(b));
        hut.addedRacks.add(b);
        return hut.addedRacks.size() <= racksAllowed();
    }

    /** The racks players placed that count now: still racks, inside the building, the first {@link #racksAllowed}. */
    public List<Block> addedRacks() {
        return hut.addedRacks.stream().filter(r -> Rack.is(r) && colony.inBuilding(hut, r)).limit(racksAllowed()).toList();
    }

    public int racksCounted() {
        return addedRacks().size();
    }

    /** How many couriers work from it. */
    public int maxCouriers() {
        return hut.level * COURIERS_PER_LEVEL;
    }

    /** Couriers on its list with a worker, up to its number: those working from here. */
    public int couriersWorking() {
        return (int) Math.min(maxCouriers(), colony.warehouseCouriers.stream().filter(this::staffed).count());
    }

    /**
     * Whether this Courier's Hut works from here, putting it on the list first while there is room and the warehouse
     * fills itself (its hiring mode; the mod's CourierAssignmentModule). Gone huts leave the list; a hut on it with no
     * worker yet takes no place. Past the warehouse's number (after a downgrade) it waits.
     */
    public boolean takesCourier(Hut courier) {
        List<Hut> list = colony.warehouseCouriers;
        list.removeIf(h -> !colony.huts.contains(h) || !(colony.jobAt(h) instanceof dev.minecp.job.Courier));
        if (!list.contains(courier) && couriersWorking() < maxCouriers() && colony.fillsItself(hut)) list.add(courier);
        int at = list.indexOf(courier);
        return at >= 0 && list.subList(0, at).stream().filter(this::staffed).count() < maxCouriers();
    }

    private boolean staffed(Hut h) {
        return colony.jobAt(h) instanceof dev.minecp.job.Job j && j.worker != null;
    }

    /** The storage blocks, the hut chest first, then the racks inside its building (Colony.racks, as every hut's). */
    public List<Block> containers() {
        List<Block> found = new ArrayList<>();
        found.add(hut.block);
        found.addAll(colony.racks(hut));
        return found;
    }


    private List<Inventory> inventories() {
        List<Inventory> invs = new ArrayList<>();
        for (Block b : containers()) {
            // Each half of a double chest on its own: Paper's double inventory is a new object every time, so it can't be matched.
            if (b.getState(false) instanceof org.bukkit.block.Chest c) invs.add(c.getBlockInventory());
            else if (b.getState(false) instanceof Container c) invs.add(c.getInventory());
        }
        return invs;
    }

    private List<ItemStack> held; // while held: its contents, read once for many counts

    /** Reads its contents once, for the counts that follow until {@link #release} (nothing may be taken or stored meanwhile). */
    void hold() {
        held = null;
        held = items();
    }

    void release() {
        held = null;
    }

    private List<ItemStack> items() {
        if (held != null) return held;
        List<ItemStack> out = new ArrayList<>();
        for (Inventory inv : inventories()) for (ItemStack i : inv.getContents()) if (i != null && !i.isEmpty()) out.add(i);
        return out;
    }

    public int count(Predicate<ItemStack> test) {
        int n = 0;
        for (ItemStack i : items()) if (test.test(i)) n += i.getAmount();
        return n;
    }

    /** The same, with {@code leave} of each kind of item kept back (the mod's leftOver). */
    public int count(Predicate<ItemStack> test, int leave) {
        if (leave <= 0) return count(test);
        int n = 0;
        for (int of : kinds(test).values()) n += free(of, leave);
        return n;
    }

    /** How many of an item it has {@code of} may go with {@code leave} kept back. */
    static int free(int of, int leave) {
        return Math.max(0, of - leave);
    }

    /** How many of each kind of item matching {@code test} it holds. */
    private java.util.Map<org.bukkit.Material, Integer> kinds(Predicate<ItemStack> test) {
        java.util.Map<org.bukkit.Material, Integer> found = new java.util.EnumMap<>(org.bukkit.Material.class);
        for (ItemStack i : items()) if (test.test(i)) found.merge(i.getType(), i.getAmount(), Integer::sum);
        return found;
    }

    /** Takes as {@link #take(Predicate, int, int)}, leaving {@code leave} of each kind of item. */
    public List<ItemStack> take(Predicate<ItemStack> test, int amount, int maxStacks, int leave) {
        if (leave <= 0) return take(test, amount, maxStacks);
        List<ItemStack> taken = new ArrayList<>();
        for (var e : kinds(test).entrySet()) {
            int left = Math.min(amount, free(e.getValue(), leave));
            for (Inventory inv : inventories()) {
                if (left <= 0) break;
                int n = take(inv, i -> i.getType() == e.getKey() && test.test(i), left, maxStacks, taken);
                left -= n;
                amount -= n;
            }
        }
        return taken;
    }

    /** Takes up to {@code amount} items matching {@code test}, as many as fit in {@code maxStacks} stacks. */
    public List<ItemStack> take(Predicate<ItemStack> test, int amount, int maxStacks) {
        List<ItemStack> taken = new ArrayList<>();
        for (Inventory inv : inventories()) amount -= take(inv, test, amount, maxStacks, taken);
        return taken;
    }

    /**
     * Moves up to {@code amount} items matching {@code test} out of {@code inv} into {@code taken}, without the load
     * going over {@code maxStacks} stacks. @return how many it took.
     */
    public static int take(Inventory inv, Predicate<ItemStack> test, int amount, int maxStacks, List<ItemStack> taken) {
        int took = 0;
        for (int slot = 0; slot < inv.getSize() && took < amount; slot++) {
            ItemStack i = inv.getItem(slot);
            if (i == null || i.isEmpty() || !test.test(i)) continue;
            int n = Math.min(Math.min(amount - took, i.getAmount()), room(taken, i, maxStacks));
            if (n <= 0) continue;
            taken.add(i.asQuantity(n));
            took += n;
            i.subtract(n);
            inv.setItem(slot, i.isEmpty() ? null : i);
        }
        return took;
    }

    /**
     * How many more of {@code item} fit in {@code load} without it going over {@code maxStacks} stacks
     * (each kind of item fills stacks of its own size: 64 planks or one hoe is a stack).
     */
    public static int room(List<ItemStack> load, ItemStack item, int maxStacks) {
        if (maxStacks == Integer.MAX_VALUE) return Integer.MAX_VALUE;
        int same = 0;
        java.util.Map<ItemStack, Integer> kinds = new java.util.HashMap<>();
        for (ItemStack l : load)
            if (l.isSimilar(item)) same += l.getAmount();
            else kinds.merge(l.asOne(), l.getAmount(), Integer::sum);
        List<Kind> others = kinds.entrySet().stream().map(e -> new Kind(e.getValue(), e.getKey().getMaxStackSize())).toList();
        return room(others, same, item.getMaxStackSize(), maxStacks);
    }

    /** How many of one kind of item a load holds, and that item's stack size. */
    record Kind(int amount, int stackSize) {}

    /** The arithmetic of {@link #room}, without items (unit tested). */
    static int room(List<Kind> others, int same, int stackSize, int maxStacks) {
        int used = 0;
        for (Kind o : others) used += (o.amount() + o.stackSize() - 1) / o.stackSize(); // each kind fills whole stacks of its own size
        return Math.max(0, (maxStacks - used) * stackSize - same);
    }

    private static final long FULL_NOTICE_TICKS = 20 * 60 * 5; // the mod's TICKS_FIVE_MIN between "warehouse full" messages
    private long lastFullNotice = Long.MIN_VALUE / 2;

    /** Stores items; when some don't fit, the colony is told, at most every 5 minutes (the mod's dumpInventoryIntoWareHouse). @return what didn't fit. */
    public List<ItemStack> store(List<ItemStack> items) {
        List<ItemStack> left = new ArrayList<>(items);
        for (Inventory inv : inventories()) {
            if (left.isEmpty()) break;
            left = new ArrayList<>(inv.addItem(left.toArray(ItemStack[]::new)).values());
        }
        long now = hut.block.getWorld().getGameTime();
        if (!left.isEmpty() && now - lastFullNotice > FULL_NOTICE_TICKS) {
            lastFullNotice = now;
            colony.tell("The warehouse is full: couriers can't store what they carry. "
                    + (hut.level < Hut.MAX_LEVEL ? "Upgrade it, or make room in its racks." : "Make room in its racks."));
        }
        return left;
    }

    public static final int SORT_LEVEL = 3; // the mod's DEFAULT_REQUIRED_SORT_LEVEL

    /**
     * The mod's sort (SortingUtils): its chests' items merged into full stacks, grouped by creative tab and ordered by
     * item, then by damage. A group starts at the next chest when what is left still fits there (the mod's rule: when
     * the jump wastes no more than its chests are emptied on average, or the rest would fill under a quarter).
     * Nothing is lost: should something not fit (it can't), it goes back in where there is room, else drops at the hut.
     */
    public void sort() {
        List<Inventory> invs = inventories();
        java.util.Map<ItemStack, Integer> amounts = new java.util.LinkedHashMap<>();
        int total = 0;
        for (Inventory inv : invs) {
            total += inv.getSize();
            for (ItemStack i : inv.getContents()) if (i != null && !i.isEmpty()) amounts.merge(i.asOne(), i.getAmount(), Integer::sum);
        }
        List<java.util.Map.Entry<ItemStack, Integer>> order = new ArrayList<>(amounts.entrySet());
        order.sort(java.util.Comparator.comparingInt((java.util.Map.Entry<ItemStack, Integer> e) -> dev.minecp.citizen.Nms.creativeOrder(e.getKey().getType()))
                .thenComparingInt(e -> e.getKey().getItemMeta() instanceof org.bukkit.inventory.meta.Damageable d ? d.getDamage() : 0));
        int required = 0;
        java.util.Map<Integer, Integer> perTab = new java.util.HashMap<>();
        for (var e : order) {
            int n = stacks(e);
            required += n;
            perTab.merge(tab(e.getKey()), n, Integer::sum);
        }
        ItemStack[][] layout = new ItemStack[invs.size()][];
        for (int i = 0; i < invs.size(); i++) layout[i] = new ItemStack[invs.get(i).getSize()];
        List<ItemStack> over = new ArrayList<>();
        int slot = 0, all = required;
        for (var e : order) {
            int left = e.getValue(), max = e.getKey().getMaxStackSize(), end = 0;
            while (left > 0) {
                int n = Math.min(left, max);
                left -= n;
                if (slot >= total) { over.add(e.getKey().asQuantity(n)); continue; }
                int at = slot++, inv = 0;
                while (at >= layout[inv].length) at -= layout[inv++].length;
                layout[inv][at] = e.getKey().asQuantity(n);
                end = slot - at + layout[inv].length - 1; // the slot after this chest's last
                required--;
            }
            int tab = tab(e.getKey());
            if (perTab.merge(tab, -stacks(e), Integer::sum) <= 0 && required > 0 && total - end >= required) {
                double usage = (double) total / (all - required), jump = (double) (total - end) / required;
                if (jump <= usage || jump > 4) slot = Math.max(slot, end);
            }
        }
        for (int i = 0; i < invs.size(); i++) invs.get(i).setContents(layout[i]);
        for (ItemStack i : store(over)) hut.block.getWorld().dropItemNaturally(hut.block.getLocation().add(0.5, 1, 0.5), i);
    }

    private static int stacks(java.util.Map.Entry<ItemStack, Integer> e) {
        return stacks(e.getKey(), e.getValue());
    }

    /** How many stacks this many of an item fill. */
    public static int stacks(ItemStack kind, int count) {
        return (count + kind.getMaxStackSize() - 1) / kind.getMaxStackSize();
    }

    /** Its creative tab's place (the mod's creative tab key), which groups items for the sort. */
    private static int tab(ItemStack i) {
        return dev.minecp.citizen.Nms.creativeOrder(i.getType()) / 100000;
    }

    /** Slots used and in all, for the menu. */
    public record Slots(int used, int total) {}

    public Slots slots() {
        int used = 0, total = 0;
        for (Inventory inv : inventories()) for (ItemStack i : inv.getContents()) { total++; if (i != null && !i.isEmpty()) used++; }
        return new Slots(used, total);
    }
}
