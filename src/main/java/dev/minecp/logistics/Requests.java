package dev.minecp.logistics;

import dev.minecp.colony.Colony;
import dev.minecp.job.Courier;
import dev.minecp.job.Crafter;
import dev.minecp.job.Job;
import dev.minecp.job.PostBox;

import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

/**
 * The colony's open requests (the mod's request system): what each hut wants ({@link Job#wants()}) and who will fill
 * it, worked out again each second. As the mod's resolvers: the warehouse takes a request once it has at least the
 * request's minimum (a courier brings what it has); if that isn't all of it, or it has less than the minimum, a crafter
 * that knows a recipe makes the rest (the mod's child request); else the request waits for a player to put it in the
 * hut's chest. A request a crafter took stays with it until its share is made and handed over, across restarts too.
 */
public final class Requests {
    public enum State {
        WAREHOUSE("in the warehouse: a courier will bring it"),
        CRAFTING("being crafted"),
        DELIVERING("on its way"),
        WAITING("nobody can make it: put it in the hut's chest");

        private final String text;

        State(String text) {
            this.text = text;
        }
    }

    /** One thing one hut is waiting for. */
    public static final class Request {
        public final Job job;
        private Job.Want want;
        public State state = State.WAITING;
        public Crafter crafter;   // set while CRAFTING
        public int crafterShare;  // what the crafter still owes: what the warehouse couldn't send when it took the request
        public int inTransit;     // what couriers are carrying to the hut for it now
        /** For couriers' choice (the mod's delivery priority, 13, aged up to 14 each time a newer task goes first). */
        public static final int DELIVERY_PRIORITY = 13; // the mod's DEFAULT_DELIVERY_PRIORITY
        public int priority = DELIVERY_PRIORITY;
        /** When it was first asked for (server tick): older tasks go first. Not saved. */
        public int since;

        Request(Job job, Job.Want want) {
            this.job = job;
            this.want = want;
        }

        public String label() {
            return want.label();
        }

        public Predicate<ItemStack> test() {
            return want.test();
        }

        /** How many the hut still wants (not counting what is on its way). */
        public int amount() {
            return want.amount();
        }

        /** How many of each item the warehouse keeps back from it. */
        public int leave() {
            return want.leave();
        }

        private int min() {
            return Math.min(want.min(), want.amount());
        }

        /** "being crafted at the Sawmill". */
        public String stateText() {
            return state == State.CRAFTING && crafter != null ? "being crafted at the " + crafter.hut.type.title : state.text;
        }
    }

    /** A crafter's request kept over a restart: requester hut, label, crafter hut (indexes into the colony's huts). */
    private record Saved(dev.minecp.colony.Hut job, String label, dev.minecp.colony.Hut crafter, int share) {} // huts, not their places in the list, which shift when one is removed

    private static final int MAX_CHAIN = 16; // the longest chain of crafters asking crafters waited for when restoring saved requests

    private final Colony colony;
    private List<Request> all = List.of();
    private final List<Saved> saved = new ArrayList<>(); // from the save file, until the requests come back
    private int restoring; // refreshes left to match them: a crafter asks for ingredients only once its own tasks are back

    public Requests(Colony colony) {
        this.colony = colony;
    }

    public List<Request> all() {
        return all;
    }

    public List<Request> of(Job job) {
        return all.stream().filter(r -> r.job == job).toList();
    }

    /** Reads every hut's wants again and decides who fills each. */
    public void refresh() {
        Map<Key, Request> old = new HashMap<>();
        for (Request r : all) old.put(new Key(r.job, r.label()), r);
        Map<Crafter, List<Request>> before = new IdentityHashMap<>(); // last second's tasks, for the cycle check
        for (Job j : colony.jobs) if (j instanceof Crafter c) before.put(c, List.copyOf(c.tasks));
        List<Request> now = new ArrayList<>();
        for (Job j : colony.jobs) {
            if (j instanceof Courier) continue; // couriers want nothing of their own
            org.bukkit.block.Block hb = j.hut.block;
            if (!hb.getWorld().isChunkLoaded(hb.getX() >> 4, hb.getZ() >> 4)) {
                // its hut's chunk isn't loaded: what it asks for can't have changed, and reading its chest would load the chunk (every second)
                for (var it = old.values().iterator(); it.hasNext(); ) { Request r = it.next(); if (r.job == j) { now.add(r); it.remove(); } }
                continue;
            }
            for (Job.Want w : j.requests()) {
                if (w.amount() <= 0) continue;
                Request r = old.remove(new Key(j, w.label()));
                if (r == null) { restore(r = new Request(j, w)); r.since = org.bukkit.Bukkit.getCurrentTick(); }
                r.want = w;
                r.inTransit = 0;
                for (Job o : colony.jobs) if (o instanceof Courier c) r.inTransit += c.carrying(j, r.test());
                now.add(r);
            }
        }
        if (--restoring <= 0) saved.removeIf(sv -> { // matched by now, or filled meanwhile; an unloaded hut's waits until it asks again
            var h = sv.job;
            return !colony.huts.contains(h) || h.block.getWorld().isChunkLoaded(h.block.getX() >> 4, h.block.getZ() >> 4);
        });
        Warehouse wh = colony.warehouse();
        for (Job j : colony.jobs) if (j instanceof Crafter c) c.tasks.clear();
        if (wh != null) wh.hold(); // every request below counts its stock: read the racks once
        try {
            for (Request r : now) {
                if (r.crafter == null || r.crafterShare <= 0 || !colony.jobs.contains(r.crafter) || !canCraft(r.crafter, r, before)) {
                    r.crafter = null;
                    r.crafterShare = 0;
                    int need = r.amount() - r.inTransit;
                    if (need <= 0) { r.state = State.DELIVERING; continue; } // all of it is being carried there
                    int stock = wh == null ? 0 : wh.count(r.test(), r.leave());
                    int fromWarehouse = stock >= Math.min(r.min(), need) ? Math.min(stock, need) : 0; // below the minimum it doesn't take it
                    Crafter c = fromWarehouse >= need ? null : crafterFor(r, before);
                    if (c != null) { r.crafter = c; r.crafterShare = need - fromWarehouse; }
                    else { r.state = fromWarehouse > 0 ? State.WAREHOUSE : State.WAITING; continue; }
                }
                r.state = State.CRAFTING;
                r.crafter.tasks.add(r);
            }
        } finally {
            if (wh != null) wh.release();
        }
        all = List.copyOf(now);
    }

    /** Whether {@code p} can fill some of {@code r}: in creative mode, or carrying a matching item (not worn or in the off hand). */
    public static boolean canGive(Player p, Request r) {
        if (p.getGameMode() == GameMode.CREATIVE) return true;
        for (ItemStack i : p.getInventory().getStorageContents()) if (i != null && !i.isEmpty() && r.test().test(i)) return true;
        return false;
    }

    /**
     * The mod's fulfil button (RequestWindowCitizen, TransferItemsToCitizenRequestMessage): up to the amount asked for and not on its way, from
     * the player's inventory but not what it wears or holds in its off hand, or in creative mode made from nothing. Ours:
     * into the hut's chest, where our requests are filled (the mod's: into the citizen's inventory). What doesn't fit goes
     * back. Then, as the mod's overruled request, whoever was filling it stops (its hut asks again for any rest).
     * @return why nothing was given, or null.
     */
    public String give(Request r, Player p) {
        if (!all.contains(r)) return "That request is already filled.";
        Inventory chest = colony.storage(r.job.hut);
        if (chest == null) return "The hut has no chest.";
        int want = r.amount() - r.inTransit; // ours: couriers already carrying some still bring it (the mod's cancels them)
        if (want <= 0) return "A courier is already bringing all of it.";
        List<ItemStack> taken = new ArrayList<>();
        int left = want;
        if (p.getGameMode() == GameMode.CREATIVE) {
            Material example = null;
            for (Material m : Material.values()) if (!m.isLegacy() && m.isItem() && !m.isAir() && r.test().test(new ItemStack(m))) { example = m; break; }
            if (example == null) return "No plain item fills that: put one in the hut's chest.";
            for (; left > 0; left -= Math.min(left, example.getMaxStackSize())) taken.add(new ItemStack(example, Math.min(left, example.getMaxStackSize())));
        } else {
            ItemStack[] slots = p.getInventory().getStorageContents();
            for (int i = 0; i < slots.length && left > 0; i++) {
                ItemStack it = slots[i];
                if (it == null || it.isEmpty() || !r.test().test(it)) continue;
                int n = Math.min(left, it.getAmount());
                ItemStack part = it.clone();
                part.setAmount(n);
                taken.add(part);
                it.setAmount(it.getAmount() - n);
                left -= n;
            }
            p.getInventory().setStorageContents(slots);
            if (taken.isEmpty()) return "You don't carry any " + r.label() + ".";
        }
        int offered = want - left;
        var back = chest.addItem(taken.toArray(ItemStack[]::new)).values();
        int given = offered - back.stream().mapToInt(ItemStack::getAmount).sum();
        if (p.getGameMode() != GameMode.CREATIVE) // what didn't fit goes back, or to the ground beside a full inventory
            for (ItemStack i : p.getInventory().addItem(back.toArray(ItemStack[]::new)).values()) p.getWorld().dropItem(p.getLocation(), i);
        if (given == 0) return "The hut's chest is full.";
        reset(r);
        if (given == offered) return null;
        return "The hut's chest is full: it took " + given + (p.getGameMode() == GameMode.CREATIVE ? "." : ", the rest is back with you.");
    }

    /**
     * The mod's cancel button (UpdateRequestStateMessage, CANCELLED): whoever was filling it stops, and its hut asks again
     * if it still needs it, as the mod's workers do. A postbox order is gone for good.
     */
    public void cancel(Request r) {
        if (r.job instanceof PostBox pb)
            pb.orders.stream().filter(o -> PostBox.label(o.item).equals(r.label())).findFirst().ifPresent(pb::cancel);
        reset(r);
    }

    /** Whoever was filling it stops; it is worked out again now. */
    private void reset(Request r) {
        r.crafter = null;
        r.crafterShare = 0;
        refresh();
    }

    /** What a courier should fetch from the warehouse for {@code r}: the part a crafter isn't making and that isn't on its way. */
    public static int fromWarehouse(Request r) {
        return switch (r.state) {
            case WAREHOUSE -> Math.max(0, r.amount() - r.inTransit);
            case CRAFTING -> Math.max(0, r.amount() - r.crafterShare - r.inTransit);
            case DELIVERING, WAITING -> 0;
        };
    }

    /** The nearest crafter that can make it (the mod's getSuitabilityMetric: distance to the hut asking). */
    private Crafter crafterFor(Request r, Map<Crafter, List<Request>> tasks) {
        Crafter best = null;
        double bestD = Double.MAX_VALUE;
        var at = r.job.hut.block.getLocation();
        for (Job j : colony.jobs) {
            if (!(j instanceof Crafter c) || !canCraft(c, r, tasks)) continue;
            var there = c.hut.block.getLocation();
            double d = there.getWorld() == at.getWorld() ? there.distanceSquared(at) : Double.MAX_VALUE / 2;
            if (best == null || d < bestD) { best = c; bestD = d; }
        }
        return best;
    }

    /**
     * A built crafter with a worker and a recipe for it that doesn't, through any chain of crafters, need what it makes.
     * A crafter may make its own ingredients, as the mod's (the Sawmill: planks for the stairs it was asked for; the
     * Glassblower: glass for its panes). Never its own fuel: a smelter's fuel excludes what its recipes make.
     */
    private boolean canCraft(Crafter c, Request r, Map<Crafter, List<Request>> tasks) {
        if (c.hut.level < 1 || colony.worker(c) == null) return false;
        if (r.job == c && Job.isStock(r)) return false; // the mod's MinimumStack: never filled by its own building
        Recipe recipe = c.recipeFor(r.test());
        return recipe != null && !Crafter.uses(recipe, r.test()) && !cycle(t -> Crafter.uses(recipe, t.test()), r, tasks, Requests::feeds, new java.util.HashSet<>());
    }

    /**
     * Whether making {@code r} would use up ({@code usesUp}) something a crafter further up the chain is making
     * (the mod's createsCraftingCycle): r asks for an ingredient of a crafter's task, that task may be an ingredient of
     * another crafter's, and so on. Each request is looked at once: a crafter's own ingredient request is among its
     * own tasks, and following it again would go round forever. So are the other links of a chain it makes itself
     * (awkward, then swiftness, then splash potions): only the tasks r {@code feeds} count, or all if it feeds none (fuel).
     */
    static boolean cycle(Predicate<Request> usesUp, Request r, Map<Crafter, List<Request>> tasks, BiPredicate<Request, Request> feeds, java.util.Set<Request> seen) {
        if (!seen.add(r) || !(r.job instanceof Crafter up)) return false;
        List<Request> others = tasks.getOrDefault(up, List.of()).stream().filter(t -> t != r).toList();
        List<Request> fed = others.stream().filter(t -> feeds.test(r, t)).toList();
        for (Request parent : fed.isEmpty() ? others : fed) if (usesUp.test(parent) || cycle(usesUp, parent, tasks, feeds, seen)) return true;
        return false;
    }

    /** Whether {@code r} is an ingredient of {@code task}, one of the same crafter's. */
    private static boolean feeds(Request r, Request task) {
        Recipe recipe = ((Crafter) r.job).recipeFor(task.test());
        return recipe != null && Crafter.uses(recipe, r.test());
    }

    private void restore(Request r) {
        for (Saved s : saved) {
            if (s.job != r.job.hut || !s.label.equals(r.label())) continue;
            if (colony.huts.contains(s.crafter) && colony.jobAt(s.crafter) instanceof Crafter c) { r.crafter = c; r.crafterShare = s.share; }
            saved.remove(s);
            return;
        }
    }

    public void save(ConfigurationSection s) {
        int i = 0;
        for (Request r : all) {
            if (r.state != State.CRAFTING || r.crafter == null) continue;
            var rs = s.createSection(String.valueOf(i++));
            rs.set("hut", colony.huts.indexOf(r.job.hut));
            rs.set("label", r.label());
            rs.set("crafter", colony.huts.indexOf(r.crafter.hut));
            rs.set("share", r.crafterShare);
        }
        for (Saved sv : saved) { // not back yet (its hut unloaded): kept
            if (!colony.huts.contains(sv.job) || !colony.huts.contains(sv.crafter)) continue;
            var rs = s.createSection(String.valueOf(i++));
            rs.set("hut", colony.huts.indexOf(sv.job));
            rs.set("label", sv.label);
            rs.set("crafter", colony.huts.indexOf(sv.crafter));
            rs.set("share", sv.share);
        }
    }

    public void load(ConfigurationSection s) {
        for (String k : s.getKeys(false)) {
            var rs = s.getConfigurationSection(k);
            var job = colony.hutByIndex(rs.getInt("hut", -1));
            var crafter = colony.hutByIndex(rs.getInt("crafter", -1));
            if (job != null && crafter != null) saved.add(new Saved(job, rs.getString("label", ""), crafter, rs.getInt("share")));
        }
        restoring = MAX_CHAIN; // one link of a chain of crafters comes back per refresh
    }

    private record Key(Job job, String label) {} // jobs compare by identity
}
