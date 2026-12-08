package dev.minecp.build;

import dev.minecp.MineCP;
import dev.minecp.citizen.Colonist;
import dev.minecp.colony.Colony;
import dev.minecp.colony.Hut;
import dev.minecp.job.Builder;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * What Build Goggles show of a colony's builds (the mod's ColonyBlueprintRenderer, its BuildGoggles rule), the mod's
 * numbers unless noted: every work order within 50 blocks (buildgogglerange) of the wearer, waiting or being built, as a
 * see-through ghost of its blocks still to place and a blue box around it (a removal: the box only); a hut not built yet
 * and not ordered only marks its hut block. Sneaking shows each hut block in red and the builder working on it in green.
 * Only the wearer sees them. The colony is the one whose land the wearer stands on, else the one with a hut nearest them.
 * Drawn with {@link Ghosts}, as the build tool's preview is.
 */
public final class Goggles implements Listener {
    static final int RANGE = 50;          // the mod's buildgogglerange default
    static final double RESCAN = 12.5;     // the mod's CACHE_RESET_RANGE: what is shown is worked out again after moving this far
    private static final long REFRESH = 100; // ours: also every 5 seconds, so blocks placed meanwhile drop out of the ghost
    // ours: ghost blocks drawn for one wearer at most (each is an entity to the client; the mod renders on its own),
    // the nearest ones first, so a crowded view leaves out the farthest blocks
    private static final int MAX_GHOSTS = 6000;
    private static final int HAMMER_AROUND = 8;     // the mod's: a hammer shows builds whose box grown by 8 holds its holder
    private static final long HAMMER_REFRESH = 20;  // ours: what a hammer shows is worked out each second

    /** One build to show: its order, whether only its box shows, its hut block (null for a build without a hut), its builder. */
    private record Site(String key, BuildOrder order, boolean boxOnly, Block anchor, Colonist builder) {}

    private static final class Drawn {
        final Map<Block, BlockDisplay> ghosts = new HashMap<>();
        List<BlockDisplay> box = List.of();
    }

    private static final class View {
        World world;
        Location at;
        long refreshed;
        boolean sneaking;
        boolean hammer; // shown for an Assistant Hammer held, not goggles worn
        List<Site> sites = List.of();
        final Map<String, Drawn> drawn = new HashMap<>();
        final List<BlockDisplay> anchors = new ArrayList<>(), builders = new ArrayList<>(); // shown while sneaking
    }

    private final MineCP plugin;
    private final Map<UUID, View> views = new HashMap<>();
    private final Map<String, BuildOrder> waiting = new HashMap<>(); // orders of queued work, by key, read once while queued

    public Goggles(MineCP plugin) {
        this.plugin = plugin;
    }

    /** Twice a second: what each wearer sees, worked out again after a move, every 5 seconds, or when they (un)sneak. */
    public void tick() {
        long now = plugin.getServer().getCurrentTick();
        Set<String> used = new HashSet<>();
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            View v = views.get(p.getUniqueId());
            boolean goggles = plugin.items.isGoggles(p.getInventory().getHelmet());
            boolean hammer = !goggles && Hammers.tier(p.getInventory().getItemInMainHand()) != null;
            if (!goggles && !hammer) {
                if (v != null) remove(p.getUniqueId());
                continue;
            }
            Location at = p.getLocation();
            if (v != null && (v.world != at.getWorld() || v.hammer != hammer)) { remove(p.getUniqueId()); v = null; }
            if (v == null) views.put(p.getUniqueId(), v = new View());
            boolean due = v.at == null || v.at.distanceSquared(at) >= RESCAN * RESCAN || now - v.refreshed >= REFRESH
                    || hammer && now - v.refreshed >= HAMMER_REFRESH; // its builds show only near them: a step in or out shows soon
            if (due) {
                v.world = at.getWorld();
                v.at = at;
                v.refreshed = now;
                v.hammer = hammer;
                v.sites = hammer ? hammerSites(at, used) : sites(at, used);
                draw(p, v);
            } else for (Site s : v.sites) used.add(s.key);
            if (due || p.isSneaking() != v.sneaking) marks(v.anchors, p, p.isSneaking() ? anchors(v) : List.of());
            if (due || p.isSneaking() || v.sneaking) marks(v.builders, p, p.isSneaking() ? builders(v) : List.of()); // builders move: their marks follow
            v.sneaking = p.isSneaking();
        }
        waiting.keySet().retainAll(used);
    }

    /**
     * What an Assistant Hammer's holder sees (the mod's ColonyBlueprintRenderer): only builds a builder has started,
     * while the holder is within their box grown by 8.
     */
    private List<Site> hammerSites(Location at, Set<String> used) {
        Colony c = colonyNear(at);
        if (c == null) return List.of();
        List<Site> out = new ArrayList<>();
        for (Builder b : c.builders()) {
            if (b.order == null || !b.order.around(at.getBlock(), HAMMER_AROUND)) continue;
            Hut h = b.work != null ? b.work.hut() : null;
            out.add(site(c, b, h));
        }
        for (Site s : out) used.add(s.key);
        return out;
    }

    /** A builder's build, with its hut block {@code h} (null for a build without a hut). */
    private static Site site(Colony c, Builder b, Hut h) {
        boolean remove = b.work != null && b.work.remove();
        return new Site(key(b.order) + (remove ? "/remove" : ""), b.order, remove, h != null ? h.block : null, c.worker(b));
    }

    /** The builds within range of {@code at} in the colony there. */
    private List<Site> sites(Location at, Set<String> used) {
        Colony c = colonyNear(at);
        if (c == null) return List.of();
        List<Site> out = new ArrayList<>();
        Set<Hut> ordered = new HashSet<>();
        for (Builder b : c.builders()) {
            if (b.order == null) continue;
            Hut h = b.work != null ? b.work.hut() : null;
            if (h != null) ordered.add(h);
            if (!near(h != null ? h.block.getLocation() : b.order.origin, at)) continue;
            out.add(site(c, b, h));
        }
        for (Hut.WorkOrder w : c.workOrders) {
            ordered.add(w.hut());
            if (!near(w.hut().block.getLocation(), at)) continue;
            String key = "hut/" + w.hut().block + "/" + w.level() + "/" + w.remove();
            BuildOrder o = waiting.computeIfAbsent(key, k -> c.orderFor(w));
            if (o != null) out.add(new Site(key, o, w.remove(), w.hut().block, null));
        }
        for (Colony.Decoration d : c.decorations) {
            if (!near(d.origin(), at)) continue;
            String key = "build/" + d.structure() + "/" + d.origin() + "/" + d.rotation() + "/" + d.mirror();
            BuildOrder o = waiting.computeIfAbsent(key, k -> BuildOrder.create(d.structure(), d.origin(), d.rotation(), d.mirror(), null));
            if (o != null) out.add(new Site(key, o, false, null, null));
        }
        // the mod's: an unbuilt hut with nothing ordered shows its hut block only, to find lost huts
        for (Hut h : c.huts)
            if (h.level == 0 && !ordered.contains(h) && h.type.path != null && near(h.block.getLocation(), at))
                out.add(new Site("anchor/" + h.block, null, true, h.block, null));
        for (Site s : out) used.add(s.key);
        return out;
    }

    private static boolean near(Location l, Location at) {
        return l.getWorld() == at.getWorld() && l.distanceSquared(at) < RANGE * RANGE;
    }

    private static String key(BuildOrder o) {
        return "order/" + o.structure + "/" + o.origin + "/" + o.rotation + "/" + o.mirror;
    }

    /** The colony whose land {@code at} is on, else the one with a hut nearest it within range (the mod's nearest colony). */
    private Colony colonyNear(Location at) {
        Colony c = plugin.claims.colonyAt(at);
        if (c != null) return c;
        double best = (double) RANGE * RANGE;
        for (Colony other : plugin.allColonies())
            for (Hut h : other.huts) {
                Location l = h.block.getLocation();
                if (l.getWorld() == at.getWorld() && l.distanceSquared(at) < best) { best = l.distanceSquared(at); c = other; }
            }
        return c;
    }

    /** Ghosts and boxes: kept where still shown, added where new, removed where gone or placed. */
    private void draw(Player p, View v) {
        Set<String> keep = new HashSet<>();
        Map<String, List<BuildOrder.Step>> steps = new HashMap<>();
        for (Site s : v.sites) if (s.order != null && !s.boxOnly) steps.put(s.key, Ghosts.visible(s.order, true));
        Set<Block> shown = nearest(steps.values(), v.at);
        for (Site s : v.sites) {
            if (s.order == null) continue;
            keep.add(s.key);
            Drawn d = v.drawn.computeIfAbsent(s.key, k -> new Drawn());
            if (d.box.isEmpty()) d.box = show(p, Ghosts.box(s.order));
            Set<Block> want = new HashSet<>();
            for (BuildOrder.Step st : steps.getOrDefault(s.key, List.of())) {
                if (!shown.contains(st.block())) continue;
                want.add(st.block());
                if (!d.ghosts.containsKey(st.block())) d.ghosts.put(st.block(), show(p, Ghosts.ghost(st.block(), st.data())));
            }
            d.ghosts.entrySet().removeIf(e -> { if (want.contains(e.getKey())) return false; e.getValue().remove(); return true; });
        }
        v.drawn.entrySet().removeIf(e -> { if (keep.contains(e.getKey())) return false; clear(e.getValue()); return true; });
    }

    /** The blocks to ghost: every site's, or the nearest {@link #MAX_GHOSTS} of them to the wearer. */
    private static Set<Block> nearest(Collection<List<BuildOrder.Step>> sites, Location at) {
        List<Block> all = new ArrayList<>();
        for (List<BuildOrder.Step> steps : sites) for (BuildOrder.Step st : steps) all.add(st.block());
        if (all.size() > MAX_GHOSTS) {
            all.sort(java.util.Comparator.comparingDouble(b -> b.getLocation().distanceSquared(at)));
            all = all.subList(0, MAX_GHOSTS);
        }
        return new HashSet<>(all);
    }

    /** While sneaking (the mod's): each hut block in red ... */
    private static List<List<BlockDisplay>> anchors(View v) {
        List<List<BlockDisplay>> out = new ArrayList<>();
        for (Site s : v.sites) if (s.anchor != null) out.add(Ghosts.cube(s.anchor, Material.RED_CONCRETE));
        return out;
    }

    /** ... and each builder at work in green. */
    private static List<List<BlockDisplay>> builders(View v) {
        List<List<BlockDisplay>> out = new ArrayList<>();
        for (Site s : v.sites) if (s.builder != null) out.add(Ghosts.cube(s.builder.location().getBlock(), Material.LIME_CONCRETE));
        return out;
    }

    /** Replaces the marks in {@code into} with {@code now}, shown to {@code p}. */
    private void marks(List<BlockDisplay> into, Player p, List<List<BlockDisplay>> now) {
        into.forEach(org.bukkit.entity.Entity::remove);
        into.clear();
        for (List<BlockDisplay> ds : now) into.addAll(show(p, ds));
    }

    private BlockDisplay show(Player p, BlockDisplay d) {
        p.showEntity(plugin, d);
        return d;
    }

    private List<BlockDisplay> show(Player p, List<BlockDisplay> ds) {
        for (BlockDisplay d : ds) p.showEntity(plugin, d);
        return ds;
    }

    private static void clear(Drawn d) {
        d.ghosts.values().forEach(org.bukkit.entity.Entity::remove);
        d.box.forEach(org.bukkit.entity.Entity::remove);
    }

    private void remove(UUID player) {
        View v = views.remove(player);
        if (v == null) return;
        v.drawn.values().forEach(Goggles::clear);
        v.anchors.forEach(org.bukkit.entity.Entity::remove);
        v.builders.forEach(org.bukkit.entity.Entity::remove);
    }

    public void endAll() {
        for (UUID id : List.copyOf(views.keySet())) remove(id);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        remove(e.getPlayer().getUniqueId());
    }
}
