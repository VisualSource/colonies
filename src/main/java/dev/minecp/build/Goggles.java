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
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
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
 * The shared drawing (ghost blocks, line boxes) is also the build tool's preview's ({@link Placement}).
 */
public final class Goggles implements Listener {
    static final int RANGE = 50;          // the mod's buildgogglerange default
    static final double RESCAN = 12.5;     // the mod's CACHE_RESET_RANGE: what is shown is worked out again after moving this far
    private static final long REFRESH = 100; // ours: also every 5 seconds, so blocks placed meanwhile drop out of the ghost
    // shortcut: ghost blocks drawn for one wearer at most; raise it if big colonies show builds cut short
    private static final int MAX_GHOSTS = 6000;
    static final float SCALE = 0.9f;       // a bit smaller than real blocks, so it reads as a preview
    private static final float LINE = 0.08f, MARK = 0.04f; // the mod's box line widths, in blocks here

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
            if (!plugin.items.isGoggles(p.getInventory().getHelmet())) {
                if (v != null) remove(p.getUniqueId());
                continue;
            }
            Location at = p.getLocation();
            if (v != null && v.world != at.getWorld()) { remove(p.getUniqueId()); v = null; }
            if (v == null) views.put(p.getUniqueId(), v = new View());
            boolean due = v.at == null || v.at.distanceSquared(at) >= RESCAN * RESCAN || now - v.refreshed >= REFRESH;
            if (due) {
                v.world = at.getWorld();
                v.at = at;
                v.refreshed = now;
                v.sites = sites(at, used);
                draw(p, v);
            } else for (Site s : v.sites) used.add(s.key);
            if (due || p.isSneaking() != v.sneaking) marks(v.anchors, p, p.isSneaking() ? anchors(v) : List.of());
            if (due || p.isSneaking() || v.sneaking) marks(v.builders, p, p.isSneaking() ? builders(v) : List.of()); // builders move: their marks follow
            v.sneaking = p.isSneaking();
        }
        waiting.keySet().retainAll(used);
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
            out.add(new Site(key(b.order) + (b.work != null && b.work.remove() ? "/remove" : ""), b.order,
                    b.work != null && b.work.remove(), h != null ? h.block : null, c.worker(b)));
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
        int budget = MAX_GHOSTS;
        for (Site s : v.sites) {
            if (s.order == null) continue;
            keep.add(s.key);
            Drawn d = v.drawn.computeIfAbsent(s.key, k -> new Drawn());
            if (d.box.isEmpty()) d.box = show(p, box(s.order, Material.BLUE_CONCRETE));
            Set<Block> want = new HashSet<>();
            if (!s.boxOnly)
                for (BuildOrder.Step st : visible(s.order, true)) {
                    if (budget-- <= 0) break;
                    want.add(st.block());
                    if (!d.ghosts.containsKey(st.block())) d.ghosts.put(st.block(), show(p, ghost(st.block(), st.data())));
                }
            d.ghosts.entrySet().removeIf(e -> { if (want.contains(e.getKey())) return false; e.getValue().remove(); return true; });
        }
        v.drawn.entrySet().removeIf(e -> { if (keep.contains(e.getKey())) return false; clear(e.getValue()); return true; });
    }

    /** While sneaking (the mod's): each hut block in red ... */
    private static List<List<BlockDisplay>> anchors(View v) {
        List<List<BlockDisplay>> out = new ArrayList<>();
        for (Site s : v.sites) if (s.anchor != null) out.add(cube(s.anchor, Material.RED_CONCRETE));
        return out;
    }

    /** ... and each builder at work in green. */
    private static List<List<BlockDisplay>> builders(View v) {
        List<List<BlockDisplay>> out = new ArrayList<>();
        for (Site s : v.sites) if (s.builder != null) out.add(cube(s.builder.location().getBlock(), Material.LIME_CONCRETE));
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

    // ---- drawing, shared with the build tool's preview ----

    private static final BlockFace[] FACES = {BlockFace.UP, BlockFace.DOWN, BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST};

    /**
     * The order's blocks worth drawing: not air or foundation filler, not walled in on all sides by its own solid blocks
     * (they can't be seen), and with {@code remaining} only those not in place yet (a real block hides its ghost anyway).
     */
    static List<BuildOrder.Step> visible(BuildOrder o, boolean remaining) {
        Set<Block> solid = new HashSet<>();
        for (BuildOrder.Step st : o.steps) if (!st.isClear() && !st.fill() && st.data().getMaterial().isOccluding()) solid.add(st.block());
        List<BuildOrder.Step> out = new ArrayList<>();
        for (BuildOrder.Step st : o.steps) {
            if (st.isClear() || st.fill() || remaining && st.done()) continue;
            for (BlockFace f : FACES) if (!solid.contains(st.block().getRelative(f))) { out.add(st); break; }
        }
        return out;
    }

    /** A ghost block, hidden until shown to a player, not saved. */
    static BlockDisplay ghost(Block b, BlockData data) {
        Transformation shrink = new Transformation(new Vector3f((1 - SCALE) / 2), new AxisAngle4f(), new Vector3f(SCALE), new AxisAngle4f());
        return b.getWorld().spawn(b.getLocation(), BlockDisplay.class, d -> {
            d.setBlock(data);
            d.setTransformation(shrink);
            d.setBrightness(new Display.Brightness(15, 15)); // readable at night
            d.setVisibleByDefault(false);
            d.setPersistent(false);
        });
    }

    /** The blocks the order covers: x0, y0, z0, x1, y1, z1, all inclusive. */
    static int[] bounds(BuildOrder o) {
        int y0 = Integer.MAX_VALUE, y1 = Integer.MIN_VALUE;
        for (BuildOrder.Step st : o.steps) { y0 = Math.min(y0, st.block().getY()); y1 = Math.max(y1, st.block().getY()); }
        return new int[]{o.minX, y0, o.minZ, o.maxX, y1, o.maxZ};
    }

    /** A line box around everything the order covers (the mod's blueprint box). */
    static List<BlockDisplay> box(BuildOrder o, Material colour) {
        int[] b = bounds(o);
        return lines(new Location(o.origin.getWorld(), b[0], b[1], b[2]), b[3] + 1 - b[0], b[4] + 1 - b[1], b[5] + 1 - b[2], colour, LINE);
    }

    private static List<BlockDisplay> cube(Block b, Material colour) {
        return lines(b.getLocation(), 1, 1, 1, colour, MARK);
    }

    /** The 12 edges of a box from {@code min}, sized dx by dy by dz, hidden until shown, all spawned at {@code min}. */
    static List<BlockDisplay> lines(Location min, float dx, float dy, float dz, Material colour, float thick) {
        float h = thick / 2;
        float[][] edges = { // offset x, y, z, then size x, y, z
                {0, -h, -h, dx, thick, thick}, {0, dy - h, -h, dx, thick, thick}, {0, -h, dz - h, dx, thick, thick}, {0, dy - h, dz - h, dx, thick, thick},
                {-h, 0, -h, thick, dy, thick}, {dx - h, 0, -h, thick, dy, thick}, {-h, 0, dz - h, thick, dy, thick}, {dx - h, 0, dz - h, thick, dy, thick},
                {-h, -h, 0, thick, thick, dz}, {dx - h, -h, 0, thick, thick, dz}, {-h, dy - h, 0, thick, thick, dz}, {dx - h, dy - h, 0, thick, thick, dz}};
        BlockData data = colour.createBlockData();
        List<BlockDisplay> out = new ArrayList<>();
        for (float[] e : edges)
            out.add(min.getWorld().spawn(min, BlockDisplay.class, d -> {
                d.setBlock(data);
                d.setTransformation(new Transformation(new Vector3f(e[0], e[1], e[2]), new AxisAngle4f(), new Vector3f(e[3], e[4], e[5]), new AxisAngle4f()));
                d.setBrightness(new Display.Brightness(15, 15));
                // the client skips a display whose box is off screen: give it the whole box's size, or a long edge vanishes
                d.setDisplayWidth(2 * Math.max(dx, dz) + 1);
                d.setDisplayHeight(dy + 1);
                d.setVisibleByDefault(false);
                d.setPersistent(false);
            }));
        return out;
    }
}
