package dev.minecp.job;

import dev.minecp.citizen.Colonist;
import dev.minecp.colony.Colony;
import dev.minecp.colony.Hut;
import dev.minecp.colony.Settings;
import dev.minecp.logistics.Requests;
import dev.minecp.logistics.Warehouse;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.block.Block;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Carries items between the huts, as the mod's couriers do: what crafters made for a hut, straight from the crafter;
 * what huts want from the warehouse (materials for the builder, seeds and tools, the cook's food and fuel); and the
 * surplus in huts (logs, harvest, what the builder dug up) to the warehouse. Which comes next is the mod's choice
 * ({@link #choose}).
 */
public final class Courier extends Job {

    Job serving;          // the hut it is bringing to or fetching from, so couriers don't double up
    List<Want> wants = List.of(); // what it fetches for {@link #serving}; empty: it collects surplus
    private Requests.Request crafted; // when fetching what a crafter made for {@link #serving}: that request; null: the warehouse
    private boolean toWarehouse; // with a load: heading to the warehouse (surplus, or a delivery that no longer fit)

    public Courier(Hut hut, Colony colony) {
        super(hut, colony);
    }

    /** Not what it is delivering (the mod's courier and its current delivery). */
    @Override
    public boolean canEat(ItemStack item) {
        return wants.stream().noneMatch(w -> w.test().test(item));
    }

    /** All it carries is for others: tools and food it was asked to bring are delivered too. */
    @Override
    boolean keepsOwn() {
        return false;
    }

    /** Stacks it can carry per trip, as in the mod: 1, 2, 4, 8 for hut levels 1-4, any amount at level 5. */
    int maxStacks() {
        return hut.level >= Hut.MAX_LEVEL ? Integer.MAX_VALUE : 1 << Math.max(0, hut.level - 1);
    }

    /** Deliveries to one hut it takes on one trip (the mod's getMaxParallelDeliveries: 1 + adaptability / 5). */
    int maxDeliveries() {
        return 1 + skill(1) / 5;
    }

    @Override
    public List<Component> info(Colony c) {
        int m = maxStacks();
        List<Component> out = new java.util.ArrayList<>();
        if (task != null) out.add(Component.text(task, NamedTextColor.YELLOW));
        out.add(Component.text(hut.level == 0 ? "The courier starts once level 1 is built."
                : "Carries " + (m == Integer.MAX_VALUE ? "any amount" : "up to " + m + (m == 1 ? " stack" : " stacks"))
                + " per trip between the warehouse and the huts (more with each level), up to " + maxDeliveries()
                + " deliveries for one hut at once (more with adaptability).", NamedTextColor.GRAY));
        return out;
    }

    private String task; // what it is carrying where, for the hut menu (not note: that says why it is stuck)

    private boolean waitingForRoom; // with a load nowhere has room for

    /** The mod's DELIVERY and DUMPING can't be interrupted: it carries a load (ours: unless it waits for room for it). */
    @Override
    public boolean interruptible() {
        return !loaded() || waitingForRoom;
    }

    @Override
    public double hungerFactor() {
        return 1.2; // the mod's getSaturationFactor
    }

    @Override
    public void tick(Colonist w) {
        if (hut.level < 1) {
            w.setStatus("Courier: idle"); // the hut menu says it starts at level 1
            w.wander(hut.block.getLocation().toCenterLocation());
            return;
        }
        if (w.isMoving() || --cooldown > 0) return;
        Warehouse wh = colony.warehouse();
        if (serving != null && (!colony.jobs.contains(serving) || crafted != null && !loaded() && !colony.jobs.contains(crafted.crafter))) drop(); // loaded: the request lets go of its crafter once all is handed over

        if (loaded()) { // deliver what it carries
            // Where it goes: the hut it is for; else the warehouse; with neither (the hut is gone, no warehouse), its own hut.
            Job toJob = toWarehouse || serving == null ? null : serving;
            Block to = toJob != null ? toJob.hut.block : wh != null ? wh.hut.block : hut.block;
            if (!w.isBeside(to)) { w.setStatus("Courier: working"); w.goBeside(to); return; }
            Inventory into = toJob != null ? toJob.chest() : wh != null ? null : chest();
            List<ItemStack> load = unload();
            List<ItemStack> left = into == null && wh != null && toJob == null ? wh.store(load)
                    : into == null ? load : new ArrayList<>(into.addItem(load.toArray(ItemStack[]::new)).values());
            gather(left, w); // what didn't fit, back in its inventory
            act(w);
            experience(w, 1.5); // the mod's, for each delivery
            waitingForRoom = false;
            if (!left.isEmpty()) { // didn't fit
                if (toJob != null && wh != null) { toWarehouse = true; return; } // take it back to the warehouse
                // No warehouse to take it back to, or the warehouse is full: wait for room and try again.
                waitingForRoom = true;
                idle(w, "The " + (toJob != null ? toJob.hut.type.title : wh != null ? "warehouse" : hut.type.title) + "'s chest is full.", 60, to);
                return;
            }
            drop();
            cooldown = 10;
            return;
        }

        if (serving == null && wh != null && !wh.takesCourier(hut)) {
            idle(w, colony.fillsItself(wh.hut) ? "The level " + wh.hut.level + " Warehouse takes " + wh.maxCouriers() + " couriers: upgrade it for more."
                    : "Not one of the warehouse's couriers: assign it in the Warehouse's Couriers page.", 100, hut.block);
            return;
        }
        if (serving == null && !pickTask(wh)) {
            idle(w, wh == null ? "No Warehouse: until one is built (level 1 or higher), couriers only carry what crafters make." : null,
                    60, wh == null ? hut.block : wh.hut.block);
            return;
        }
        w.setStatus("Courier: working");
        if (!wants.isEmpty()) { // fetch it from the crafter that made it, or from the warehouse
            Block source = crafted != null ? crafted.crafter.hut.block : wh == null ? null : wh.hut.block;
            if (source == null) { drop(); return; }
            if (!w.isBeside(source)) { w.goBeside(source); return; }
            int stacks = Math.min(maxStacks(), freeSlots()); // only what fits in its inventory
            if (stacks <= 0) { idle(w, "Its inventory is full: open it from its menu and take something out.", 100, null); return; }
            List<ItemStack> got = new ArrayList<>();
            if (crafted != null) got.addAll(crafted.crafter.handOver(crafted, stacks));
            else for (Want x : wants) { // each delivery of the trip, as long as there is room
                int room = stacks - stacksIn(got);
                if (room <= 0) break;
                got.addAll(wh.take(x.test(), x.amount(), room, x.leave()));
            }
            gather(got, w);
            if (got.isEmpty()) drop(); // gone meanwhile
            act(w);
            cooldown = 10;
        } else { // collect surplus from the hut
            if (!w.isBeside(serving.hut.block)) { w.goBeside(serving.hut.block); return; }
            List<ItemStack> got = surplus(serving, Math.min(maxStacks(), freeSlots()));
            gather(got, w);
            picked(serving);
            if (got.isEmpty()) serving = null;
            toWarehouse = true;
            act(w);
            experience(w, 0.05); // the mod's, for each pickup
            cooldown = 10;
        }
    }

    /** Stacks a load fills, each kind of item in stacks of its own size. */
    private static int stacksIn(List<ItemStack> load) {
        java.util.Map<ItemStack, Integer> kinds = new java.util.HashMap<>();
        for (ItemStack i : load) kinds.merge(i.asOne(), i.getAmount(), Integer::sum);
        int n = 0;
        for (var e : kinds.entrySet()) n += Warehouse.stacks(e.getKey(), e.getValue());
        return n;
    }

    // The mod's choice of task (JobDeliveryman.getCurrentTask, getRequestPriority; AbstractDeliverymanRequestable, AbstractBuilding.createPickupRequest):
    private static final int MAX_AGING = 14;    // a task passed over gains 1 each time, up to this
    private static final int FORCED = 10;       // a pickup asked for now, and the stash's: MAX_BUILDING_PRIORITY
    private static final int NOT_DUE = 100, UNLOADED = 1000; // off a pickup before its day, a task whose hut isn't loaded
    private static final int ITEMS_PER_DAY = 16, STACK = 64; // a pickup is due (10 - priority) - its items / 16 days after it came up

    /** One thing it could do: for {@code request} (null: a pickup at {@code target}), from the crafter or the warehouse. */
    private record Task(Job target, Requests.Request request, boolean fromCrafter, Block source, int priority, int since, boolean due) {}

    /**
     * Picks the next task, as the mod's couriers do: each scores 1 + its priority (deliveries 13; a pickup its hut's
     * pickup priority, 10 when a player asked for it now or for the stash) + how far up the list it is (older first)
     * - the square root of the walk from where it fetches to where it delivers (blocks along x, y and z); 1000 less when
     * that hut's chunk isn't loaded and 100 less for a pickup before its day. Every older task it passes over gains 1,
     * up to 14. A warehouse delivery takes along other warehouse deliveries for the same hut, up to
     * {@link #maxDeliveries}. @return false if there is nothing to do.
     */
    boolean pickTask(Warehouse wh) {
        List<Task> tasks = tasks(wh);
        if (tasks.isEmpty()) return false;
        tasks.sort(Comparator.comparingInt(Task::since));
        int best = -1, bestScore = Integer.MIN_VALUE;
        for (int i = 0; i < tasks.size(); i++) {
            Task t = tasks.get(i);
            Block to = t.target.hut.block;
            int score = 1 + t.priority + (tasks.size() - i) - (int) Math.sqrt(manhattan(t.source, to))
                    - (to.getWorld().isChunkLoaded(to.getX() >> 4, to.getZ() >> 4) ? 0 : UNLOADED) - (t.due ? 0 : NOT_DUE);
            if (score > bestScore) { bestScore = score; best = i; }
        }
        Set<Object> aged = new HashSet<>(); // a request with two tasks (crafted and from the warehouse) ages once
        for (int i = 0; i < best; i++) if (aged.add(tasks.get(i).request != null ? tasks.get(i).request : tasks.get(i).target)) age(tasks.get(i));
        Task t = tasks.get(best);
        serving = t.target; toWarehouse = false; crafted = null;
        Requests.Request r = t.request;
        if (r == null) {
            wants = List.of();
            task = t.target instanceof Stash ? "Emptying the Stash into the warehouse." : "Taking what the " + t.target.hut.type.title + " doesn't need to the warehouse.";
        } else if (t.fromCrafter) {
            crafted = r;
            delivering(r);
            wants = List.of(new Want(r.label(), r.test(), r.amount()));
            task = "Bringing " + r.label() + " from the " + r.crafter.hut.type.title + " to the " + r.job.hut.type.title + ".";
        } else {
            List<Want> trip = new ArrayList<>();
            for (Task o : Stream.concat(Stream.of(t), tasks.stream()).toList()) { // the chosen one first, then the oldest
                if (trip.size() >= maxDeliveries()) break;
                if (o.request == null || o.fromCrafter || o.target != t.target || trip.stream().anyMatch(x -> x.label().equals(o.request.label()))) continue;
                int n = Requests.fromWarehouse(o.request);
                delivering(o.request);
                trip.add(new Want(o.request.label(), o.request.test(), n, n, o.request.leave()));
            }
            wants = List.copyOf(trip);
            task = "Bringing " + String.join(", ", wants.stream().map(Want::label).toList()) + " to the " + r.job.hut.type.title + ".";
        }
        return true;
    }

    /** What it could do now: what crafters made, the warehouse's part of each request, and the pickups (only with a warehouse). */
    private List<Task> tasks(Warehouse wh) {
        List<Task> tasks = new ArrayList<>();
        for (Requests.Request r : colony.requests.all()) {
            if (taken(r.job)) continue;
            if (craftedReady(r) && r.job != r.crafter) tasks.add(new Task(r.job, r, true, r.crafter.hut.block, r.priority, r.since, true)); // made for itself: already in its own chest
            if (wh != null && Requests.fromWarehouse(r) > 0 && wh.count(r.test(), r.leave()) > 0) tasks.add(new Task(r.job, r, false, wh.hut.block, r.priority, r.since, true));
        }
        if (wh == null) return tasks; // pickups go to the warehouse
        for (Job j : colony.jobs) {
            if (j instanceof Courier || taken(j)) continue;
            int surplus = surplusCount(j);
            if (surplus <= 0 && !j.pickupNow) { picked(j); continue; }
            boolean forced = j.pickupNow || j instanceof Stash;
            int priority = pickupPriority(j);
            if (!forced && priority <= 0) continue; // never
            if (j.pickupSince < 0) j.pickupSince = Bukkit.getCurrentTick();
            int items = j instanceof Stash ? STACK : surplus; // the mod's stash always asks for a stack
            j.pickupDay = Math.min(j.pickupDay, colony.day + Math.max(0, (FORCED - priority) - items / ITEMS_PER_DAY)); // more surplus: sooner, as the mod's
            tasks.add(new Task(j, null, false, wh.hut.block, forced ? FORCED : Math.min(MAX_AGING, priority + j.pickupAging), j.pickupSince,
                    colony.day >= j.pickupDay)); // forced: top priority, but the day still from the hut's priority, as the mod's
        }
        return tasks;
    }

    /** The mod makes a new request for each delivery: whatever is left of it later starts over, unaged, at the back. */
    private static void delivering(Requests.Request r) {
        r.priority = Requests.Request.DELIVERY_PRIORITY;
        r.since = Bukkit.getCurrentTick();
    }

    private static void age(Task t) {
        if (t.request != null) t.request.priority = Math.min(MAX_AGING, t.request.priority + 1);
        else t.target.pickupAging++;
    }

    /** A pickup is done (or there is none to do): it starts over the next time the hut has surplus. */
    private static void picked(Job j) {
        j.pickupNow = false;
        j.pickupSince = -1;
        j.pickupAging = 0;
        j.pickupDay = Integer.MAX_VALUE;
    }

    private static int manhattan(Block a, Block b) {
        return Math.abs(a.getX() - b.getX()) + Math.abs(a.getY() - b.getY()) + Math.abs(a.getZ() - b.getZ());
    }

    private static int pickupPriority(Job j) {
        return Settings.has(j.hut.type, Settings.PICKUP_PRIORITY) ? j.hut.number(Settings.PICKUP_PRIORITY) : Settings.DEFAULT_PICKUP;
    }

    /**
     * A player asks for a pickup now (the mod's ForcePickupMessage and createPickupRequest): a new pickup at the top
     * priority, due by the hut's own priority for a stack of items. @return false when one is open already (the mod's
     * "pickup already in progress"), which is then due today.
     */
    public static boolean pickupNow(Job j) {
        boolean open = j.pickupNow || j.pickupSince >= 0;
        for (Job o : j.colony.jobs) if (o instanceof Courier c && c.serving == j && c.wants.isEmpty()) open = true; // collecting there now
        if (open) { j.pickupDay = Math.min(j.pickupDay, j.colony.day); return false; }
        j.pickupNow = true;
        j.pickupDay = j.colony.day + Math.max(0, (FORCED - pickupPriority(j)) - STACK / ITEMS_PER_DAY);
        return true;
    }

    /** A crafter has something made for this request, ready for a courier to take to the hut. */
    private static boolean craftedReady(Requests.Request r) {
        return r.state == Requests.State.CRAFTING && r.crafter != null && r.crafter.ready(r.test()) > 0;
    }

    /** Forgets its task: nothing to fetch, nothing to deliver. */
    private void drop() {
        serving = null; wants = List.of(); crafted = null; toWarehouse = false; note = null; task = null;
    }

    /** How many items matching {@code test} it is carrying to {@code to} now, crafted or from the warehouse. */
    public int carrying(Job to, java.util.function.Predicate<ItemStack> test) {
        return serving != to || toWarehouse ? 0 : has(test);
    }

    /** Another courier is already on its way for this hut. */
    private boolean taken(Job j) {
        for (Job o : colony.jobs) if (o != this && o instanceof Courier c && c.serving == j) return true;
        return false;
    }

    /** How many items in its chest are beyond what it keeps. */
    private static int surplusCount(Job j) {
        Inventory chest = j.chest();
        if (chest == null) return 0;
        java.util.Map<ItemStack, Integer> seen = new java.util.HashMap<>(); // each kind of potion or MineCP item by itself
        int over = 0;
        for (ItemStack i : chest.getContents()) {
            if (i == null || i.isEmpty()) continue;
            ItemStack kind = PostBox.orderable(i);
            int before = seen.getOrDefault(kind, 0), total = before + i.getAmount(), keep = j.keptHere(i);
            seen.put(kind, total);
            over += Math.max(0, total - Math.max(keep, before));
        }
        return over;
    }

    /** Takes from the hut chest everything beyond what the hut keeps, as much as fits in {@code maxStacks} stacks. */
    private static List<ItemStack> surplus(Job j, int maxStacks) {
        List<ItemStack> taken = new ArrayList<>();
        Inventory chest = j.chest();
        if (chest == null) return taken;
        java.util.Map<ItemStack, Integer> kept = new java.util.HashMap<>(); // as surplusCount
        for (int slot = 0; slot < chest.getSize(); slot++) {
            ItemStack i = chest.getItem(slot);
            if (i == null || i.isEmpty()) continue;
            ItemStack kind = PostBox.orderable(i);
            int keep = j.keptHere(i), already = kept.getOrDefault(kind, 0);
            int stays = (int) Math.min(i.getAmount(), Math.max(0L, (long) keep - already));
            kept.put(kind, already + stays);
            int n = Math.min(Warehouse.room(taken, i, maxStacks), i.getAmount() - stays);
            if (n <= 0) continue;
            taken.add(i.asQuantity(n));
            i.subtract(n);
            chest.setItem(slot, i.isEmpty() ? null : i);
        }
        return taken;
    }

}
