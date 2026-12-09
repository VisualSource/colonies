package dev.minecp.citizen;

import org.bukkit.Bukkit;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Openable;
import org.bukkit.block.data.type.Door;
import org.bukkit.block.data.type.Gate;
import org.bukkit.block.data.type.TrapDoor;
import org.bukkit.util.BoundingBox;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Our own route search for citizens (new movement), written from the mod's pathfinding rules
 * (docs/research/citizen-movement-system.md): A* over block positions with ladders, drops, doors and wading,
 * on the main thread with live block reads, like vanilla's search; a sign link's search runs on another thread over
 * copies of its chunks, as the mod's path jobs do.
 */
public final class Route {
    /** A place to stand on the route: block position of the feet, the height the feet are at, and how it is used. */
    record Step(int x, int y, int z, double h, boolean ladder, boolean door, boolean rail) {}

    /** What a search found: the steps from start to end (start excluded), and whether the end is the goal. */
    record Result(List<Step> steps, boolean reached) {}

    /** Where a search may end. */
    interface Goal {
        boolean accepts(int x, int y, int z);
    }

    // Costs from the mod's PathingOptions defaults (dropCost is |dy|^3; swimCost 4 a step in water, swimCostEnter 24 for
    // the step into it); onPath is 1/2 here, the mod's 1/6 with an adaptive heuristic we don't have. Diagonals are ours:
    // the mod searches the 4 straight ways and smooths the path after.
    private static final double JUMP = 2, TOGGLE = 2, SWIM = 4, SWIM_ENTER = 24, ON_PATH = 0.5, DIAGONAL = Math.sqrt(2);
    private static final int MAX_DROP = 10;           // the mod scans 2..10 blocks down for a floor
    private static final double MAX_JUMP = 1.25;      // vanilla jump height (the mod allows < 1.3)
    private static final double STEP_UP = 0.6;        // what the legs step up without jumping
    private static final int MAX_NODES = 8000;        // the mod's MAX_NODES
    private static final double HEURISTIC = 2;
    private static final double ON_RAIL = 0.1; // the mod's onRailCost
    // A cavalry horse's route (the mod's CavalryHorseEntity pathing options and configureMountedPathing): no doors,
    // fence gates yes, jumps cost 1, and turns cost 0.3 (CAVALRY_CORNER_PENALTY): half that for a slight one, double to turn back.
    private static final double TURN = 0.3, HORSE_JUMP = 1;
    private static final Set<Material> VINE = EnumSet.of(Material.VINE, Material.WEEPING_VINES, Material.WEEPING_VINES_PLANT,
            Material.TWISTING_VINES, Material.TWISTING_VINES_PLANT, Material.CAVE_VINES, Material.CAVE_VINES_PLANT);
    private static final Info OPEN = new Info(true, 0, false, false, false, false, false, false, false); // passed through, as air
    static final double HEIGHT = 1.8; // the legs' (the mod's CITIZEN_HEIGHT)
    /** Where a search may start, nearest first: the feet block, a block up or down, then the 8 around at each height. */
    private static final int[][] START_OFFSETS;
    static {
        List<int[]> o = new ArrayList<>();
        for (int dy : new int[]{0, 1, -1}) o.add(new int[]{0, dy, 0});
        for (int dy : new int[]{0, 1, -1}) for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++)
            if (dx != 0 || dz != 0) o.add(new int[]{dx, dy, dz});
        START_OFFSETS = o.toArray(new int[0][]);
    }

    private static final Set<Material> DANGER = EnumSet.of(Material.FIRE, Material.SOUL_FIRE, Material.LAVA,
            Material.MAGMA_BLOCK, Material.CAMPFIRE, Material.SOUL_CAMPFIRE, Material.SWEET_BERRY_BUSH,
            Material.POWDER_SNOW, Material.CACTUS, Material.WITHER_ROSE, Material.LAVA_CAULDRON);

    /** Hurts what stands in or on it: no route goes there, and nothing is put there (Colonist.canStandIn). */
    public static boolean dangerous(Material m) {
        return DANGER.contains(m);
    }

    /**
     * How a block state can be used, worked out once per state from its collision shape. {@code panel}: the side of
     * its block a door or open trapdoor's thin panel stands on (a door as it is when open: wooden ones are opened on
     * the way); null for anything else. The body passes along a panel, never across it.
     */
    private record Info(boolean body, double top, boolean floor, boolean partial, boolean danger, boolean climb,
                        boolean door, boolean water, boolean onPath, BlockFace panel) {
        Info(boolean body, double top, boolean floor, boolean partial, boolean danger, boolean climb, boolean door, boolean water, boolean onPath) {
            this(body, top, floor, partial, danger, climb, door, water, onPath, null);
        }
    }

    private static final Map<BlockData, Info> INFO = new ConcurrentHashMap<>(); // filled on the main thread, read on any
    private static final Info UNLOADED = new Info(false, 0, false, false, true, false, false, false, false);

    /**
     * What one search reads the world through, and its rules: the live world (main thread), or copies of some of its
     * chunks (any thread; outside them is unloaded). Each position is read once (a search asks about most blocks several times).
     */
    private static final class View {
        final World world;
        final Map<Long, ChunkSnapshot> chunks; // null: the live world
        final int minY, maxY;
        final Map<Long, Info> seen = new HashMap<>();
        boolean swims;   // whether this search may swim: citizens don't
        boolean vines;   // whether it may climb vines: with the colony's research (the mod's canClimbVines)
        boolean rails;   // whether it rides rails: with the colony's research (the mod's canPathOnRails)
        boolean mounted; // a cavalry horse's route

        View(World world, Map<Long, ChunkSnapshot> chunks) {
            this.world = world;
            this.chunks = chunks;
            this.minY = world.getMinHeight();
            this.maxY = world.getMaxHeight();
        }

        /** The block there, or null where it can't be read: outside the world's height, an unloaded chunk, outside the copies. */
        BlockData data(int x, int y, int z) {
            if (y < minY || y >= maxY) return null;
            if (chunks == null) return world.isChunkLoaded(x >> 4, z >> 4) ? world.getBlockData(x, y, z) : null;
            ChunkSnapshot c = chunks.get(chunkKey(x >> 4, z >> 4));
            return c == null ? null : c.getBlockData(x & 15, y, z & 15);
        }

        Material type(int x, int y, int z) {
            BlockData d = data(x, y, z);
            return d == null ? Material.AIR : d.getMaterial();
        }
    }

    private static long chunkKey(int cx, int cz) {
        return (long) cx << 32 | (cz & 0xFFFFFFFFL);
    }

    private static Info info(View w, int x, int y, int z) {
        long k = key(x, y, z);
        Info i = w.seen.get(k);
        if (i != null) return i;
        BlockData d = w.data(x, y, z);
        if (d == null) i = UNLOADED; // nothing to stand on
        else {
            i = INFO.get(d);
            if (i == null) i = classified(d, w.world, x, y, z);
            if (i.climb && !w.vines && VINE.contains(d.getMaterial())) i = OPEN;
        }
        w.seen.put(k, i);
        return i;
    }

    /** A block state met for the first time: its collision shape is read on the main thread (another thread waits a tick for it). */
    private static Info classified(BlockData d, World world, int x, int y, int z) {
        if (Bukkit.isPrimaryThread()) return INFO.computeIfAbsent(d, k -> classify(k, world, x, y, z));
        try {
            return Bukkit.getScheduler().callSyncMethod(org.bukkit.plugin.java.JavaPlugin.getProvidingPlugin(Route.class),
                    () -> INFO.computeIfAbsent(d, k -> classify(k, world, x, y, z))).get(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", e);
        } catch (Exception e) { // lagging or stopping: no answer is not "nothing to stand on"
            throw new IllegalStateException("the main thread didn't classify " + d.getAsString(), e);
        }
    }

    private static Info classify(BlockData d, World w, int x, int y, int z) {
        Material m = d.getMaterial();
        boolean danger = DANGER.contains(m), climb = Tag.CLIMBABLE.isTagged(m) && m != Material.SCAFFOLDING;
        boolean onPath = m == Material.DIRT_PATH || Tag.PLANKS.isTagged(m) || Tag.WOODEN_SLABS.isTagged(m)
                || Tag.WOOL_CARPETS.isTagged(m) || m.name().endsWith("_CONCRETE") || m.name().contains("STONE_BRICK")
                || m.name().startsWith("POLISHED_") || m == Material.GRAVEL;
        if (m == Material.WATER) return new Info(true, 0, false, false, false, false, false, true, false);
        double top = 0, minX = 1, maxX = 0, minZ = 1, maxZ = 0;
        for (BoundingBox b : d.getCollisionShape(new org.bukkit.Location(w, x, y, z)).getBoundingBoxes()) {
            top = Math.max(top, b.getMaxY());
            minX = Math.min(minX, b.getMinX()); maxX = Math.max(maxX, b.getMaxX());
            minZ = Math.min(minZ, b.getMinZ()); maxZ = Math.max(maxZ, b.getMaxZ());
        }
        boolean wide = maxX - minX >= 0.85 && maxZ - minZ >= 0.85;
        // Doors, gates and trapdoors: open ones are walked through; closed wooden doors and gates too (Colonist opens them).
        if (d instanceof Door door) {
            boolean wooden = Tag.MOB_INTERACTABLE_DOORS.isTagged(m);
            return new Info(door.isOpen() || wooden, 0, false, false, false, false, !door.isOpen(), false, false, panelSide(d, w, x, y, z));
        }
        if (d instanceof Gate gate) return new Info(true, 0, false, false, false, false, !gate.isOpen(), false, false); // opened on the way
        if (d instanceof TrapDoor t && t.isOpen()) return new Info(true, 0, false, false, false, false, false, false, false, panelSide(d, w, x, y, z));
        if (climb) return new Info(true, 0, false, false, danger, true, false, false, false);
        boolean empty = top == 0;
        boolean fenceLike = top > 1.0;                                  // fences and walls: never stood on or walked through
        boolean partial = !empty && top <= 0.5 && wide && !fenceLike;   // slabs, carpets, snow: stood on inside their block
        boolean floor = !empty && top > 0.5 && !fenceLike && (wide || d instanceof Openable);
        return new Info(empty, top, floor, partial, danger, false, false, false, onPath);
    }

    /** The side a door's or trapdoor's panel stands on when open, from its open collision shape; null if it has no side panel. */
    private static BlockFace panelSide(BlockData d, World w, int x, int y, int z) {
        BlockData open = d.clone();
        ((Openable) open).setOpen(true);
        double minX = 1, maxX = 0, minZ = 1, maxZ = 0;
        for (BoundingBox b : open.getCollisionShape(new org.bukkit.Location(w, x, y, z)).getBoundingBoxes()) {
            minX = Math.min(minX, b.getMinX()); maxX = Math.max(maxX, b.getMaxX());
            minZ = Math.min(minZ, b.getMinZ()); maxZ = Math.max(maxZ, b.getMaxZ());
        }
        if (maxX - minX < 0.5) return minX < 0.01 ? BlockFace.WEST : BlockFace.EAST;
        if (maxZ - minZ < 0.5) return minZ < 0.01 ? BlockFace.NORTH : BlockFace.SOUTH;
        return null;
    }

    /**
     * Whether stepping from column (fx,fz) to the next one along (dx,dz) crosses a panel: one on the leaving side of
     * the blocks it leaves (feet {@code fy} up to {@code fTop}), or on the entering side of the blocks it enters (feet
     * {@code ty} and head).
     */
    private static boolean crossesPanel(View w, int fx, int fy, int fTop, int fz, int ty, int dx, int dz) {
        for (int y = fy; y <= fTop; y++) if (facing(info(w, fx, y, fz).panel, dx, dz)) return true;
        for (int y = ty; y <= ty + 1; y++) if (facing(info(w, fx + dx, y, fz + dz).panel, -dx, -dz)) return true;
        return false;
    }

    /** No door or trapdoor panel at the feet or head of a body standing at (x,y,z). */
    private static boolean noPanel(View w, int x, int y, int z) {
        return info(w, x, y, z).panel == null && info(w, x, y + 1, z).panel == null;
    }

    private static boolean facing(BlockFace side, int dx, int dz) {
        return side != null && side.getModX() == dx && side.getModZ() == dz;
    }

    /** Height the feet are at when standing at (x,y,z), or NaN if one can't stand there. */
    private static double stand(View w, int x, int y, int z) {
        Info feet = info(w, x, y, z), head = info(w, x, y + 1, z);
        if (feet.danger || head.danger || head.water) return Double.NaN;
        if (feet.climb) return head.body || head.climb ? y : Double.NaN;  // on a ladder
        if (!head.body) return Double.NaN;
        if (feet.body) {
            if (w.swims && feet.water) return y;
            Info below = info(w, x, y - 1, z);
            return below.floor && !below.danger ? y - 1 + below.top : Double.NaN;
        }
        if (feet.partial && (feet.top + HEIGHT <= 2 || info(w, x, y + 2, z).body)) return y + feet.top; // a slab raises the head into y+2, a carpet doesn't
        return Double.NaN;
    }

    private static final class Node implements Comparable<Node> {
        final int x, y, z;
        final double h;
        final boolean ladder;
        Node parent;
        double g, f;

        Node(int x, int y, int z, double h, boolean ladder) {
            this.x = x; this.y = y; this.z = z; this.h = h; this.ladder = ladder;
        }

        @Override public int compareTo(Node o) { return Double.compare(f, o.f); }
    }

    private static long key(int x, int y, int z) {
        return ((long) x & 0x3FFFFFF) << 38 | ((long) z & 0x3FFFFFF) << 12 | (y & 0xFFF);
    }

    /**
     * Searches from the stand spot at or next to (sx,sy,sz) toward (gx,gy,gz) until {@code goal} accepts a node.
     * @return null if the start can't be stood on; else the route to the goal, or (reached false) to the node closest to it
     */
    static Result find(World w, int sx, int sy, int sz, int gx, int gy, int gz, Goal goal, boolean climbsVines, boolean ridesRails, boolean onHorse) {
        int d = Math.abs(gx - sx) + Math.abs(gy - sy) + Math.abs(gz - sz);
        double r = Math.min(20, 3 + d / 20.0);
        int maxNodes = (int) Math.min(MAX_NODES, 300 + 16.0 * d + 2.0 * d * r * r); // the mod's node limit for a distance
        View v = new View(w, null);
        v.vines = climbsVines;
        v.rails = ridesRails;
        v.mounted = onHorse;
        return search(v, sx, sy, sz, gx, gy, gz, goal, maxNodes);
    }

    /**
     * Whether one can walk or swim from {@code from} to within 2 blocks of {@code to}, its height aside (the mod's
     * PathJobSignConnection). Call it on the main thread: it copies the loaded chunks around both (the box between them
     * and 2 chunks plus half their distance more, as the mod's path jobs read), then searches those copies on another thread.
     * It fails with an exception, not false, when it couldn't finish (the main thread didn't answer in time).
     * shortcut: the copies don't see blocks changed while it searches; fine for a search of a second or two.
     */
    public static CompletableFuture<Boolean> connects(Block from, Block to, int maxNodes) {
        World world = from.getWorld();
        Map<Long, ChunkSnapshot> chunks = new HashMap<>();
        int margin = 2 * 16 + (Math.abs(from.getX() - to.getX()) + Math.abs(from.getY() - to.getY()) + Math.abs(from.getZ() - to.getZ())) / 2;
        for (int cx = (Math.min(from.getX(), to.getX()) - margin) >> 4; cx <= (Math.max(from.getX(), to.getX()) + margin) >> 4; cx++)
            for (int cz = (Math.min(from.getZ(), to.getZ()) - margin) >> 4; cz <= (Math.max(from.getZ(), to.getZ()) + margin) >> 4; cz++)
                if (world.isChunkLoaded(cx, cz)) chunks.put(chunkKey(cx, cz), world.getChunkAt(cx, cz).getChunkSnapshot(false, false, false));
        View v = new View(world, chunks);
        v.swims = true;
        int sx = from.getX(), sy = from.getY(), sz = from.getZ(), gx = to.getX(), gy = to.getY(), gz = to.getZ();
        var plugin = org.bukkit.plugin.java.JavaPlugin.getProvidingPlugin(Route.class);
        return CompletableFuture.supplyAsync(() -> {
            Search s = start(v, sx, sy, sz, gx, gy, gz, (x, y, z) -> (x - gx) * (x - gx) + (z - gz) * (z - gz) <= 4);
            if (s == null) return false;
            s.run(maxNodes);
            return s.found != null;
        }, r -> Bukkit.getScheduler().runTaskAsynchronously(plugin, r));
    }

    /**
     * The mod's raider spawn path (PathJobRaiderPathing): from {@code from} out toward {@code toward}, swimming allowed, up
     * to the mod's 20000 nodes, until {@code end} accepts a spot. Ours: a citizen's walking rules (the mod's goes through
     * blocks at a cost of 30, and up walls where a ladder could go).
     * shortcut: runs on the main thread (once per raid spawn point); move it off-thread if raids start lagging the server.
     * @return the feet blocks, {@code from}'s end first, to the goal or else as near as it got (empty if {@code from} can't be stood at), and whether it got there
     */
    public static Outward outward(Block from, Block toward, java.util.function.Predicate<Block> end) {
        World w = from.getWorld();
        View v = new View(w, null);
        v.swims = true;
        Result r = search(v, from.getX(), from.getY(), from.getZ(), toward.getX(), toward.getY(), toward.getZ(),
                (x, y, z) -> end.test(w.getBlockAt(x, y, z)), 20000);
        return r == null ? new Outward(List.of(), false) : new Outward(r.steps.stream().map(st -> w.getBlockAt(st.x(), st.y(), st.z())).toList(), r.reached);
    }

    public record Outward(List<Block> blocks, boolean reached) {}

    private static Result search(View w, int sx, int sy, int sz, int gx, int gy, int gz, Goal goal, int maxNodes) {
        Search s = start(w, sx, sy, sz, gx, gy, gz, goal);
        if (s == null) return null;
        s.run(maxNodes);
        return s.result();
    }

    private static Search start(View w, int sx, int sy, int sz, int gx, int gy, int gz, Goal goal) {
        // Where it stands, or (inside a block: a new citizen at its hut block, a chest it was pushed into) the next spot.
        Node start = null;
        for (int[] d : START_OFFSETS) {
            int x = sx + d[0], y = sy + d[1], z = sz + d[2];
            double h = stand(w, x, y, z);
            if (!Double.isNaN(h)) { start = new Node(x, y, z, h, info(w, x, y, z).climb); break; }
        }
        if (start == null) return null;
        return new Search(w, start, gx, gy, gz, goal);
    }

    /** An A* search: its state, kept apart from other searches (one may run on another thread). */
    private static final class Search {
        final View w;
        final Node start;
        final int gx, gy, gz;
        final Goal goal;
        final Map<Long, Node> seen = new HashMap<>();
        final PriorityQueue<Node> open = new PriorityQueue<>();
        Node best, found;
        double bestH;

        Search(View w, Node start, int gx, int gy, int gz, Goal goal) {
            this.w = w; this.start = start; this.gx = gx; this.gy = gy; this.gz = gz; this.goal = goal;
            start.f = heuristic(start, gx, gy, gz);
            seen.put(key(start.x, start.y, start.z), start);
            open.add(start);
            best = start;
            bestH = start.f;
        }

        /** Visits up to {@code maxNodes} nodes, until it finds the goal or has nowhere left to go. */
        void run(int maxNodes) {
            int visited = 0;
            while (!open.isEmpty() && visited++ < maxNodes) {
                Node n = open.poll();
                if (seen.get(key(n.x, n.y, n.z)) != n) { visited--; continue; } // superseded by a cheaper way here
                if (goal.accepts(n.x, n.y, n.z) && !n.ladder) { found = n; break; } // never end hanging on a ladder
                double hn = heuristic(n, gx, gy, gz);
                if (hn < bestH && !n.ladder) { bestH = hn; best = n; }
                for (Node next : neighbours(w, n)) {
                    long k = key(next.x, next.y, next.z);
                    Node old = seen.get(k);
                    if (old != null && old.g <= next.g) continue;
                    next.parent = n;
                    next.f = next.g + heuristic(next, gx, gy, gz);
                    seen.put(k, next);
                    open.add(next);
                }
            }
        }

        Result result() {
            Node end = found != null ? found : best;
            List<Step> steps = new ArrayList<>();
            for (Node n = end; n != null && n != start; n = n.parent) {
                Info feet = info(w, n.x, n.y, n.z), head = info(w, n.x, n.y + 1, n.z);
                steps.addFirst(new Step(n.x, n.y, n.z, n.h, n.ladder, feet.door || head.door, w.rails && onRail(w, n.x, n.y, n.z)));
            }
            return new Result(steps, found != null);
        }
    }

    /** Distance left, weighted like the mod's starting heuristicMod of 2: far fewer nodes, routes a little less short. */
    private static double heuristic(Node n, int gx, int gy, int gz) {
        int dx = Math.abs(n.x - gx), dz = Math.abs(n.z - gz);
        return HEURISTIC * (Math.max(dx, dz) + (DIAGONAL - 1) * Math.min(dx, dz) + Math.abs(n.y - gy));
    }

    private static List<Node> neighbours(View w, Node n) {
        List<Node> out = new ArrayList<>(8);
        double walk = moveCost(w, n), here = w.rails && onRail(w, n.x, n.y, n.z) ? walk * ON_RAIL : walk; // diagonals walk: carts don't
        if (n.ladder) { // up and down the ladder
            for (int dy : new int[]{1, -1}) {
                int y = n.y + dy;
                if (info(w, n.x, y, n.z).climb && !Double.isNaN(stand(w, n.x, y, n.z))) add(w, out, n, n.x, y, n.z, y, true, 1);
                else if (dy < 0) { double h = stand(w, n.x, y, n.z); if (!Double.isNaN(h)) add(w, out, n, n.x, y, n.z, h, false, 1); }
            }
        }
        boolean[] clear = new boolean[4];
        int[][] sides = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}};
        for (int i = 0; i < 4; i++) {
            int x = n.x + sides[i][0], z = n.z + sides[i][1];
            int dx = sides[i][0], dz = sides[i][1];
            // Open for a corner cut: passable, and no door or trapdoor panel to clip.
            clear[i] = info(w, x, n.y, z).body && info(w, x, n.y + 1, z).body && noPanel(w, x, n.y, z);
            double h = stand(w, x, n.y, z); // level
            boolean jump = h - n.h > STEP_UP;
            int headTop = n.y + (jump ? 2 : 1); // the highest block its head passes through on the way out
            if (!Double.isNaN(h) && h - n.h <= MAX_JUMP && (!jump || roomToJump(w, n)) && !crossesPanel(w, n.x, n.y, headTop, n.z, n.y, dx, dz)) {
                add(w, out, n, x, n.y, z, h, info(w, x, n.y, z).climb, here + (h - n.h > STEP_UP ? jump(w) : 0) + toggle(w, x, n.y, z));
                continue;
            }
            h = stand(w, x, n.y + 1, z); // up a block
            if (!Double.isNaN(h) && h - n.h <= MAX_JUMP && roomToJump(w, n) && !crossesPanel(w, n.x, n.y, n.y + 2, n.z, n.y + 1, dx, dz)) {
                add(w, out, n, x, n.y + 1, z, h, info(w, x, n.y + 1, z).climb, here + (h - n.h > STEP_UP ? jump(w) : 0) + toggle(w, x, n.y + 1, z));
                continue;
            }
            if (!clear[i] || n.ladder || crossesPanel(w, n.x, n.y, n.y + 1, n.z, n.y, dx, dz)) continue; // the mod doesn't drop from ladders
            for (int k = 1; k <= MAX_DROP; k++) { // down: the column must be open all the way
                h = stand(w, x, n.y - k, z);
                if (!Double.isNaN(h)) { add(w, out, n, x, n.y - k, z, h, info(w, x, n.y - k, z).climb, here + k * k * k); break; }
                if (!info(w, x, n.y - k, z).body) break;
            }
        }
        for (int i = 0; i < 4; i++) { // diagonals on the level, where both sides are open (no cutting corners)
            int j = (i + 1) % 4;
            if (!clear[i] || !clear[j] || n.ladder || !noPanel(w, n.x, n.y, n.z)) continue;
            int x = n.x + sides[i][0] + sides[j][0], z = n.z + sides[i][1] + sides[j][1];
            double h = stand(w, x, n.y, z);
            if (!Double.isNaN(h) && Math.abs(h - n.h) <= STEP_UP && !info(w, x, n.y, z).climb && noPanel(w, x, n.y, z)) // doors have panels
                add(w, out, n, x, n.y, z, h, false, walk * DIAGONAL);
        }
        return out;
    }

    private static void add(View w, List<Node> out, Node from, int x, int y, int z, double h, boolean ladder, double cost) {
        if (w.mounted && (Tag.DOORS.isTagged(w.type(x, y, z)) || Tag.DOORS.isTagged(w.type(x, y + 1, z)))) return;
        if (w.mounted && narrow(w, from, x, y, z)) return;
        if (w.mounted) cost += turn(from, x, z);
        Node n = new Node(x, y, z, h, ladder);
        if (wet(w, x, y, z)) cost += wet(w, from.x, from.y, from.z) ? SWIM : SWIM_ENTER; // the mod's: water at the feet or head is swimming
        n.g = from.g + cost;
        out.add(n);
    }

    /**
     * Ours, for a horse (about 1.4 wide, the search's steps 1): a straight step with both sides shut at body height,
     * where it would stick. The mod's mounted pathing sizes its nodes to the horse instead. Fence gates at the side
     * count as open: a rider opens those beside its way too.
     */
    private static boolean narrow(View w, Node from, int x, int y, int z) {
        int dx = x - from.x, dz = z - from.z;
        if (Math.abs(dx) + Math.abs(dz) != 1) return false; // up or down a ladder, or a diagonal (its corners are already open)
        return shut(w, x - dz, y, z + dx) && shut(w, x + dz, y, z - dx);
    }

    private static boolean shut(View w, int x, int y, int z) {
        for (int i = 0; i < 2; i++) {
            Info b = info(w, x, y + i, z);
            if (!b.body || b.door && !Tag.FENCE_GATES.isTagged(w.type(x, y + i, z))) return true;
        }
        return false;
    }

    private static boolean wet(View w, int x, int y, int z) {
        return info(w, x, y, z).water || info(w, x, y + 1, z).water;
    }

    /** Base cost of a step from here: cheaper on path blocks. */
    private static double moveCost(View w, Node n) {
        Info floor = info(w, n.x, n.h > n.y ? n.y : n.y - 1, n.z);
        return floor.onPath ? ON_PATH : 1;
    }

    private static double jump(View w) {
        return w.mounted ? HORSE_JUMP : JUMP;
    }

    /** The mod's computeTurnPenalty: by how far the way turns from the step before. */
    private static double turn(Node from, int x, int z) {
        Node prev = from.parent;
        if (prev == null) return 0;
        int px = Integer.signum(from.x - prev.x), pz = Integer.signum(from.z - prev.z);
        int nx = Integer.signum(x - from.x), nz = Integer.signum(z - from.z);
        if (px == 0 && pz == 0 || nx == 0 && nz == 0 || px == nx && pz == nz) return 0; // up or down, or straight on
        int dot = px * nx + pz * nz;
        return dot == 1 ? TURN / 2 : dot == 0 ? TURN : TURN * 2;
    }

    /** A rail at the feet (rails have no collision, so the search stands in their block). */
    static boolean rail(World w, int x, int y, int z) {
        return w.isChunkLoaded(x >> 4, z >> 4) && Tag.RAILS.isTagged(w.getType(x, y, z));
    }

    private static boolean onRail(View w, int x, int y, int z) {
        return Tag.RAILS.isTagged(w.type(x, y, z));
    }

    private static double toggle(View w, int x, int y, int z) {
        return info(w, x, y, z).door || info(w, x, y + 1, z).door ? TOGGLE : 0;
    }

    /** Head room to jump: the block above the head must be open (a panel there is checked by {@link #crossesPanel}). */
    private static boolean roomToJump(View w, Node n) {
        Info above = info(w, n.x, n.y + 2, n.z);
        return above.body || above.climb;
    }

    /** Whether one can still stand at a step (blocks may have changed since the search). */
    static boolean standable(World w, Step s) {
        return !Double.isNaN(stand(new View(w, null), s.x(), s.y(), s.z())); // read now, not from an earlier check
    }
}
