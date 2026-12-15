package dev.minecp.job;

import dev.minecp.citizen.Colonist;
import dev.minecp.colony.Settings;
import dev.minecp.colony.Colony;
import dev.minecp.colony.Hut;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.HeightMap;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.SoundCategory;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.Leaves;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Cuts natural trees near the Lumberjack's Hut (logs; their leaves too with its Defoliate setting, else they fall on
 * their own), replants them with saplings, picks up what lies around (the mod's gathering) and brings it to the hut chest.
 * A tree is wood (the mod's tree tag: logs and stems, mangrove roots, mushroom stems) standing on solid ground other
 * than cobblestone, with at least {@link #MIN_LEAVES} naturally grown leaves, mushroom caps or wart blocks, so the logs
 * in buildings are left alone. Mushrooms and nether trees always lose their caps, which never decay (the mod's).
 * Between trees it is a crafter, as the mod's: it strips logs and makes wood from them, never taught.
 */
public final class Lumberjack extends Crafter {
    // Ours, not the mod's (its tree detection works differently):
    private static final int MIN_LEAVES = 4;
    public static int maxTreeLogs = 400; // the mod's maxTreeSize (config): more connected logs than this is a build, not a tree
    private static final int MAX_LEAVES = 600;
    private static final int LEAF_REACH = 4;      // how far past the trunk a leaf still counts as this tree's
    private static final int LEAVES_PER_SWING = 4;
    private static final int CANOPY_DEPTH = 16;   // ours: how far below a column's top it looks through caps for a trunk
    private static final int NETHER_ABOVE = 24, NETHER_BELOW = 24; // ours: under the Nether's roof, the heights it searches around the hut
    private static final int SETTLE = 8;          // ticks for leaves' distance to update after the last log (vanilla's max distance 7, +1)

    private enum State { FIND, TO_TREE, CHOP, TO_HUT, REFETCH, SAPLINGS, REPLANT, GATHER }
    private static final int PICKUP_ACROSS = 5, PICKUP_UP = 2; // the mod's lumberjack's RANGE_HORIZONTAL_PICKUP and RANGE_VERTICAL_PICKUP
    private List<org.bukkit.entity.Item> pickups; // what lies around the last tree, nearest first as it goes

    private State state = State.FIND;
    /** Saplings of the trees it leaves standing (the mod's itemlist_sapling); saved. */
    final java.util.Set<Material> noCut = java.util.EnumSet.noneOf(Material.class);
    private int tripActions;          // the mod's actionsDone: a block cut, a tree down, a sapling planted; home after 32
    private static final int DUMP_AFTER = 32; // the mod's lumberjack MAX_BLOCKS_MINED
    private Block base;           // lowest log of the tree being cut
    private Material logType;     // its wood, for the sapling
    private Material capType;     // a mushroom's cap, for which mushroom to plant
    private List<Block> logs = List.of(); // the tree, farthest from its base first
    private Block resume;         // a tree to go back to first: its walk was cut short (night, rain) or the server restarted mid-tree
    private List<Block> leaves = List.of(); // its natural leaves, cleared after the logs for their saplings
    private int next;             // index into logs, then into leaves
    private boolean onLeaves;
    private final java.util.Map<Block, Long> unreachable = new java.util.HashMap<>(); // a tree it couldn't walk to -> game time it tries it again
    private static final long RETRY_UNREACHABLE = 20 * 60 * 5; // ours: each is skipped 5 minutes (a failed search is a big one)

    /** Night or rain: a walk to the tree cut short is started again afterwards, not taken for an unreachable tree. */
    @Override
    public boolean leaveWork(Colonist w) {
        if (state == State.TO_TREE) { resume = base; state = State.FIND; }
        return true;
    }

    private void skip(Block tree) {
        unreachable.put(tree, tree.getWorld().getGameTime() + RETRY_UNREACHABLE);
    }

    public Lumberjack(Hut hut, Colony colony) {
        super(hut, colony, r -> false, "stripped logs, wood and stripped wood", Kind.OWN);
        for (org.bukkit.inventory.Recipe r : Strip.ALL) learn(r, 1, Tool.AXE); // with an axe (the mod's required tool)
    }

    /**
     * The mod's crafterrecipes/lumberjack: a log makes a stripped log, wood or stripped wood, a stem a stripped stem,
     * hyphae or stripped hyphae, and a bamboo block a stripped one, each one for one, with an axe.
     */
    private static final class Strip { // made on first use: the server's tags aren't there when unit tests load this class
        static final List<org.bukkit.inventory.Recipe> ALL = strips();
    }

    private static List<org.bukkit.inventory.Recipe> strips() {
        List<org.bukkit.inventory.Recipe> out = new ArrayList<>();
        List<Material> inputs = new ArrayList<>(Tag.LOGS.getValues());
        inputs.sort(Comparator.comparing(Material::name));
        inputs.add(Material.BAMBOO_BLOCK);
        for (Material in : inputs) {
            String n = in.name();
            if (n.startsWith("STRIPPED_")) continue;
            List<String> made = n.endsWith("_LOG") ? List.of("STRIPPED_" + n, n.replace("_LOG", "_WOOD"), "STRIPPED_" + n.replace("_LOG", "_WOOD"))
                    : n.endsWith("_STEM") ? List.of("STRIPPED_" + n, n.replace("_STEM", "_HYPHAE"), "STRIPPED_" + n.replace("_STEM", "_HYPHAE"))
                    : in == Material.BAMBOO_BLOCK ? List.of("STRIPPED_BAMBOO_BLOCK") : List.of();
            for (String m : made) {
                Material result = Material.getMaterial(m);
                if (result != null && result.isItem()) out.add(own("lumberjack_" + m.toLowerCase(), result, 1, java.util.Map.of(in, 1)));
            }
        }
        return out;
    }

    /** A tree's wood (the mod's tree tag): logs and stems, mangrove roots, mushroom stems. */
    static boolean isWood(Material m) {
        return Tag.LOGS.isTagged(m) || m == Material.MANGROVE_ROOTS || m == Material.MUSHROOM_STEM;
    }

    /** What grows on mushrooms and nether trees in place of leaves: caps, wart blocks and shroomlights (the mod's). */
    static boolean isCap(Material m) {
        return m == Material.BROWN_MUSHROOM_BLOCK || m == Material.RED_MUSHROOM_BLOCK || Tag.WART_BLOCKS.isTagged(m) || m == Material.SHROOMLIGHT;
    }

    /** A naturally grown leaf, or a cap. */
    static boolean isCanopy(Block b) {
        return b.getBlockData() instanceof Leaves l ? !l.isPersistent() : isCap(b.getType());
    }

    /** A mushroom or nether tree: its caps never decay, so it always clears them (the mod's netherTree). */
    private boolean capped() {
        return logType == Material.MUSHROOM_STEM || logType == Material.CRIMSON_STEM || logType == Material.WARPED_STEM;
    }

    @Override
    public double hungerFactor() {
        return 1.2;
    }

    @Override
    public List<Want> wants() {
        List<Want> wants = new ArrayList<>(super.wants()); // a crafter's ingredients
        wantTool(wants, Tool.AXE);
        wantTool(wants, leafTool());
        return wants;
    }

    /** Its tools and a stack of each sapling of a tree it cuts stay (the mod's keepX); the wood and apples go to the warehouse. */
    @Override
    int keep(org.bukkit.inventory.ItemStack item) {
        if (fits(Tool.AXE, item, null) || fits(leafTool(), item, null)) return Integer.MAX_VALUE;
        return Math.max(super.keep(item), isSapling(item.getType()) && !noCut.contains(item.getType()) ? 64 : 0);
    }

    /** What it plants: saplings, the propagule, fungi and mushrooms. */
    static boolean isSapling(Material m) {
        return Tag.SAPLINGS.isTagged(m) || m == Material.MANGROVE_PROPAGULE || m == Material.CRIMSON_FUNGUS || m == Material.WARPED_FUNGUS
                || m == Material.BROWN_MUSHROOM || m == Material.RED_MUSHROOM;
    }

    @Override
    public List<Component> info(Colony c) {
        if (hut.level == 0) return List.of(Component.text("The lumberjack starts once level 1 is built.", NamedTextColor.GRAY));
        List<Component> lines = new ArrayList<>();
        lines.add(Component.text(restricted() ? "Cuts natural trees in its zone (" + zoneA.getX() + " " + zoneA.getY() + " " + zoneA.getZ() + " to "
                        + zoneB.getX() + " " + zoneB.getY() + " " + zoneB.getZ() + ") and replants them."
                : "Cuts natural trees, mushrooms and nether trees within " + radius() + " blocks and replants them.", NamedTextColor.GRAY));
        lines.addAll(super.info(c)); // what it crafts between trees
        return lines;
    }

    @Override
    boolean listsBuiltIn() {
        return false; // its long list of every log's recipes
    }

    /** What it takes leaves with: shears with its use-shears setting, else a hoe (the mod's prepareForWoodcutting). */
    private Tool leafTool() {
        return useShears() ? Tool.SHEARS : Tool.HOE;
    }

    /** Its search's reach from the hut: the mod's 50, 5 more after each search that finds nothing, up to 155 (never back down, as the mod's; not saved). */
    int radius() {
        return SEARCH_RANGE + searchIncrement;
    }

    private static final int SEARCH_RANGE = 50, SEARCH_INCREMENT = 5, SEARCH_LIMIT = 150, WAIT_BEFORE_SEARCH = 400;
    private int searchIncrement;
    private boolean gatherZone; // out of trees in its zone: after the wait, it picks up saplings lying there (the mod's gathering2)

    // ---- its zone (the mod's restricted area, set with the Forest Tool) -------------------------------------------

    /** The largest zone: 2 × 50³ (the mod's 2 × SEARCH_RANGE³, its corners' plain differences multiplied). */
    public static final int MAX_ZONE = 2 * 50 * 50 * 50;
    /** Ours: the most columns a zone covers (100 × 100): its tree search reads each one. */
    public static final int MAX_COLUMNS = 100 * 100;
    private Block zoneA, zoneB; // its corners (saved)

    /** The zone's corners, or null. */
    public Block zoneA() { return zoneA; }
    public Block zoneB() { return zoneB; }

    /** Sets its zone and turns its "only in the zone" setting on (the mod's setRestrictedArea). */
    public void zone(Block a, Block b) {
        zoneA = a;
        zoneB = b;
        hut.set(dev.minecp.colony.Settings.RESTRICT, "true");
    }

    /** Its zone's size as the mod counts it: the corners' differences multiplied (a flat zone counts 0). */
    public static long volume(Block a, Block b) {
        return volume(Math.abs(a.getX() - b.getX()), Math.abs(a.getY() - b.getY()), Math.abs(a.getZ() - b.getZ()));
    }

    static long volume(int dx, int dy, int dz) {
        return (long) dx * dy * dz;
    }

    /**
     * The columns a zone covers, which its tree search walks: ours, at most {@link #MAX_COLUMNS}, so a flat zone (0 by
     * the mod's count) can't spread across the world and one search stays as cheap as its usual range.
     */
    public static long columns(Block a, Block b) {
        return columns(Math.abs(a.getX() - b.getX()), Math.abs(a.getZ() - b.getZ()));
    }

    static long columns(int dx, int dz) {
        return (dx + 1L) * (dz + 1L);
    }

    /** Whether a zone may be set: within the mod's volume and our column limit. */
    public static boolean zoneFits(Block a, Block b) {
        return volume(a, b) <= MAX_ZONE && columns(a, b) <= MAX_COLUMNS;
    }

    /** It cuts only in its zone: the setting is on and both corners are set. */
    private boolean restricted() {
        return zoneA != null && zoneB != null && zoneA.getWorld() == hut.block.getWorld() && hut.on(dev.minecp.colony.Settings.RESTRICT)
                && zoneFits(zoneA, zoneB);
    }

    /** Within the zone, a block of slack all round (the mod's isInArea). */
    private boolean inZone(Block b) {
        return b.getX() >= Math.min(zoneA.getX(), zoneB.getX()) - 1 && b.getX() <= Math.max(zoneA.getX(), zoneB.getX()) + 1
                && b.getY() >= Math.min(zoneA.getY(), zoneB.getY()) - 1 && b.getY() <= Math.max(zoneA.getY(), zoneB.getY()) + 1
                && b.getZ() >= Math.min(zoneA.getZ(), zoneB.getZ()) - 1 && b.getZ() <= Math.max(zoneA.getZ(), zoneB.getZ()) + 1;
    }


    /** Between trees it crafts what's asked of it first (the mod's crafting AI), else looks for the next tree; mid-tree it works on. */
    @Override
    public void tick(Colonist w) {
        if (hut.level < 1 || state == State.FIND) { super.tick(w); return; }
        if (w.isMoving() || --cooldown > 0) return;
        work(w);
    }

    @Override
    boolean otherWork(Colonist w, org.bukkit.inventory.Inventory chest) {
        work(w);
        return true;
    }

    private void work(Colonist w) {
        switch (state) {
            case FIND -> {
                if (loaded() && (tripActions >= DUMP_AFTER || bagFull())) { state = State.TO_HUT; return; }
                if (gatherZone && restricted()) { // the mod's gathering2: saplings, mushrooms and fungi in its zone, 5 across and 2 up or down more
                    gatherZone = false;
                    var box = org.bukkit.util.BoundingBox.of(zoneA, zoneB).expand(PICKUP_ACROSS, PICKUP_UP, PICKUP_ACROSS);
                    pickups = new ArrayList<>(hut.block.getWorld().getNearbyEntities(box, e -> e instanceof org.bukkit.entity.Item i && isSapling(i.getItemStack().getType()))
                            .stream().map(e -> (org.bukkit.entity.Item) e).toList());
                    if (!pickups.isEmpty()) { state = State.GATHER; return; }
                    pickups = null;
                }
                if (!w.onGround()) return; // vanilla can't plan a walk mid-air; that is not an unreachable tree
                if (!getTools(w)) return;
                Boolean found = findTree();
                if (found == null) return; // still searching: the search is spread over ticks
                if (!found) {
                    if (!restricted() && SEARCH_RANGE + searchIncrement <= SEARCH_LIMIT) { searchIncrement += SEARCH_INCREMENT; cooldown = 20; return; } // the mod's: a wider search
                    long now = hut.block.getWorld().getGameTime();
                    unreachable.values().removeIf(t -> t <= now); // skipped trees get another go once their time is up
                    note = !unreachable.isEmpty() ? "No tree it can walk to right now (" + unreachable.size() + " out of reach)."
                            : restricted() ? "No natural trees in its zone." : "No natural trees within " + radius() + " blocks.";
                    w.setStatus("Lumberjack: idle");
                    w.wander(hut.block.getLocation().toCenterLocation());
                    cooldown = WAIT_BEFORE_SEARCH;
                    gatherZone = restricted();
                    return;
                }
                if (w.walkBeside(base) == null) {
                    skip(base);
                    cooldown = 20;
                    return;
                }
                note = null;
                w.setStatus("Lumberjack: working");
                state = State.TO_TREE;
            }
            case TO_TREE -> {
                if (w.location().distance(base.getLocation().toCenterLocation()) > 4) { // the walk didn't get there
                    skip(base);
                    state = State.FIND;
                    return;
                }
                w.setStatus("Lumberjack: working");
                state = State.CHOP;
            }
            case CHOP -> {
                if (!hasTool(onLeaves ? leafTool() : Tool.AXE, null)) { state = State.REFETCH; return; } // it broke
                if (w.location().distance(base.getLocation().toCenterLocation()) > 6) { w.goBeside(base); return; } // back from a meal
                if (!onLeaves) {
                    while (next < logs.size() && !isWood(logs.get(next).getType())) next++; // gone already
                    if (next < logs.size()) {
                        Block log = logs.get(next++);
                        int ticks = breakTicks(log, Tool.AXE, skill(0)); // the mod's mining time, with its strength
                        chop(log, Tool.AXE, w);
                        act(w);
                        cooldown = Math.max(1, ticks);
                        return;
                    }
                    onLeaves = true;
                    next = 0;
                    if (!hut.on(Settings.DEFOLIATE) && !capped()) leaves = List.of(); // the mod's: the leaves are left to fall on their own
                    cooldown = SETTLE; // vanilla spreads the logs' loss through the leaves one block a tick
                    return;
                }
                int cleared = 0, ticks = 0;
                while (next < leaves.size() && cleared < LEAVES_PER_SWING) {
                    Block leaf = leaves.get(next++);
                    if (!isCanopy(leaf)) continue; // decayed or gone already
                    // ours: a neighbouring tree's log still holds it; clearing it would leave that tree a bare trunk it never cuts
                    if (leaf.getBlockData() instanceof Leaves l && l.getDistance() < l.getMaximumDistance()) continue;
                    ticks += breakTicks(leaf, leafTool(), skill(0)); // each leaf's mining time
                    chop(leaf, leafTool(), w);
                    cleared++;
                }
                if (cleared > 0) {
                    act(w);
                    cooldown = Math.max(1, ticks);
                    return;
                }
                w.setStatus("Lumberjack: working");
                experience(w, 1); // the mod's XP_PER_TREE, once a tree is down
                tripActions++;
                // none dropped: from the hut chest (the mod's checkAndTransferFromHut); not at all with replanting off
                state = !hut.on(Settings.REPLANT) || replant() ? State.GATHER : State.SAPLINGS;
                pickups = null;
            }
            case SAPLINGS -> {
                if (!atHut(w)) { goToHut(w); return; }
                dropOff(); // the wood first
                Material sapling = sapling();
                int got = sapling == null ? 0 : fetch(sapling, bareSpotBlocks().size());
                if (got == 0) { // note says which sapling; the tree's spot stays bare
                    note = "No " + (sapling == null ? "sapling" : name(sapling)) + " in the hut chest to replant the last tree.";
                    state = State.FIND;
                    return;
                }
                state = State.REPLANT;
            }
            case REPLANT -> {
                if (w.location().distance(base.getLocation().toCenterLocation()) > 4) { w.goBeside(base); return; }
                replant();
                tripActions++;
                act(w);
                state = State.GATHER; // what it didn't plant goes back after
                pickups = null;
            }
            case GATHER -> { // the mod's gathering: everything lying within 5 across and 2 up or down of the tree, nearest first
                if (pickups == null) pickups = new ArrayList<>(base.getWorld().getNearbyEntitiesByType(org.bukkit.entity.Item.class,
                        base.getLocation().toCenterLocation(), PICKUP_ACROSS, PICKUP_UP, PICKUP_ACROSS));
                pickups.removeIf(i -> !i.isValid());
                if (pickups.isEmpty() || bagFull()) { pickups = null; state = tripActions >= DUMP_AFTER || bagFull() ? State.TO_HUT : State.FIND; return; }
                org.bukkit.entity.Item item = pickups.stream().min(Comparator.comparingDouble(i -> i.getLocation().distanceSquared(w.location()))).get();
                if (!w.isBeside(item.getLocation().getBlock())) { w.goBeside(item.getLocation().getBlock()); return; } // the walk's own arrival test
                gather(List.of(item.getItemStack()), w);
                item.remove();
                pickups.remove(item);
            }
            case TO_HUT -> {
                if (!atHut(w)) { goToHut(w); return; }
                if (!dropOff()) {
                    note = "The hut chest is full.";
                    w.setStatus("Lumberjack: idle");
                    cooldown = 100;
                    return;
                }
                w.setStatus("Lumberjack: working");
                state = State.FIND;
            }
            case REFETCH -> { // a tool broke mid-tree: get another, then finish the same tree
                if (atHut(w)) dropOff();
                if (!getTools(w)) return;
                state = w.walkBeside(base) == null ? State.FIND : State.TO_TREE;
            }
        }
    }

    /** Makes sure it holds an axe (logs) and a hoe or shears (leaves), taking them from the hut chest. @return true if so. */
    private boolean getTools(Colonist w) {
        Tool[] tools = {Tool.AXE, leafTool()};
        if (hasTool(tools[0], null) && hasTool(tools[1], null)) return true;
        if (!atHut(w)) { goToHut(w); return false; }
        for (Tool t : tools) if (!hasTool(t, null)) fetchTool(t, null);
        List<String> missing = new ArrayList<>();
        for (Tool t : tools) if (!hasTool(t, null)) missing.add(toolLabel(t));
        if (missing.isEmpty()) return true;
        note = "Needs " + String.join(" and ", missing) + " in the hut chest.";
        w.setStatus("Lumberjack: idle");
        cooldown = 100;
        return false;
    }

    /** Hands in what it carries; all of it in starts the count to the next trip home again. */
    private boolean dropOff() {
        if (!deliver()) return false;
        tripActions = 0;
        return true;
    }

    /** Breaks a log or leaf block with the tool, keeping its drops (leaves roll their usual saplings, sticks, apples). */
    private void chop(Block block, Tool tool, Colonist w) {
        tripActions++;
        java.util.Collection<org.bukkit.inventory.ItemStack> drops = breakWith(tool, block, w);
        if (Tag.WART_BLOCKS.isTagged(block.getType()) && java.util.concurrent.ThreadLocalRandom.current().nextInt(100) > 95) // the mod's increaseBlockDrops: 4%, its fungus in place of the block
            drops = List.of(new org.bukkit.inventory.ItemStack(block.getType() == Material.WARPED_WART_BLOCK ? Material.WARPED_FUNGUS : Material.CRIMSON_FUNGUS));
        gather(drops, w);
        var data = block.getBlockData();
        var sounds = data.getSoundGroup();
        block.getWorld().playSound(block.getLocation(), sounds.getBreakSound(), SoundCategory.BLOCKS, sounds.getVolume(), sounds.getPitch());
        block.getWorld().spawnParticle(Particle.BLOCK, block.getLocation().toCenterLocation(), 10, 0.3, 0.3, 0.3, data);
        block.setType(Material.AIR); // with physics: the leaves around learn the log is gone and decay, as when a player cuts it
    }

    /**
     * Plants the saplings it carries on every spot the trunk stood on soil (2x2 trees need 4). @return false if a spot
     * stayed bare for want of a sapling.
     */
    private boolean replant() {
        Material sapling = sapling();
        if (sapling == null) return true;
        boolean fungus = sapling == Material.CRIMSON_FUNGUS || sapling == Material.WARPED_FUNGUS;
        if (fungus) for (Block b : logs) // the mod's placeSaplings: netherrack under a fungus becomes its nylium, and it tends that fungus
            if (b.getY() == base.getY() && b.isEmpty() && b.getRelative(0, -1, 0).getType() == Material.NETHERRACK) {
                b.getRelative(0, -1, 0).setType(sapling == Material.WARPED_FUNGUS ? Material.WARPED_NYLIUM : Material.CRIMSON_NYLIUM);
                tended.add(b);
            }
        boolean all = true;
        for (Block log : bareSpotBlocks()) {
            if (use(sapling, 1) == 0) { all = false; break; }
            log.setType(sapling);
            if (sapling == Material.RED_MUSHROOM || sapling == Material.BROWN_MUSHROOM) tended.add(log);
        }
        return all;
    }

    // the mod's netherTrees: the mushrooms and fungi it planted, which vanilla grows only with bone meal; saved
    private final Set<Block> tended = new java.util.LinkedHashSet<>();
    private int tendIn = TEND_TICKS;
    private static final int TEND_TICKS = 500, FUNGI_MODIFIER = 10; // the mod's colony tick and FUNGI_MODIFIER

    /**
     * The mod's bonemealFungi, each colony tick while it has a worker: down its planted mushrooms and fungi, each tried
     * with chance (10 + ceil(strength × 0.9))%; the first that grows ends it. One that is gone is forgotten.
     */
    @Override
    public void everySecond() {
        super.everySecond();
        if ((tendIn -= 20) > 0) return;
        tendIn = TEND_TICKS;
        if (worker == null) return;
        int threshold = FUNGI_MODIFIER + (int) Math.ceil(skill(0) * (1 - FUNGI_MODIFIER / 100.0));
        var rnd = java.util.concurrent.ThreadLocalRandom.current();
        for (var it = tended.iterator(); it.hasNext(); ) {
            Block b = it.next();
            if (!b.getWorld().isChunkLoaded(b.getX() >> 4, b.getZ() >> 4)) continue;
            Material m = b.getType();
            if (m != Material.RED_MUSHROOM && m != Material.BROWN_MUSHROOM && m != Material.CRIMSON_FUNGUS && m != Material.WARPED_FUNGUS) { it.remove(); continue; }
            if (rnd.nextInt(100) < threshold && b.applyBoneMeal(org.bukkit.block.BlockFace.UP) && b.getType() != m) return;
        }
    }

    /** Where the trunk stood (the mod's stumps: its lowest wood), now empty, on ground its sapling grows on. */
    private List<Block> bareSpotBlocks() {
        Material sapling = sapling();
        if (sapling == null) return List.of();
        var data = sapling.createBlockData();
        return logs.stream().filter(b -> b.getY() == base.getY() && b.isEmpty() && data.isSupported(b)).toList();
    }

    /** What grows the tree again: its sapling, fungus or mushroom; null if none. */
    private Material sapling() {
        return saplingOf(logType, capType);
    }

    /** The sapling, propagule, fungus or mushroom a tree of this wood (and cap) grows from. */
    private static Material saplingOf(Material logType, Material capType) {
        if (logType == null) return null;
        return switch (logType) {
            case MANGROVE_LOG, MANGROVE_ROOTS -> Material.MANGROVE_PROPAGULE;
            case CRIMSON_STEM -> Material.CRIMSON_FUNGUS;
            case WARPED_STEM -> Material.WARPED_FUNGUS;
            case MUSHROOM_STEM -> capType == Material.RED_MUSHROOM_BLOCK ? Material.RED_MUSHROOM : Material.BROWN_MUSHROOM;
            default -> logType.name().endsWith("_LOG") ? Material.getMaterial(logType.name().replace("_LOG", "_SAPLING")) : null;
        };
    }

    /** The mod's LUMBERJACK_CHOP_TREE and INVENTORY_FULL can't be interrupted. */
    @Override
    public boolean interruptible() {
        return state != State.CHOP && !unloading(state == State.TO_HUT, chest());
    }

    private static final int SCAN_COLUMNS = 1024; // ours: columns searched a tick (in the Nether each reads up to 48 blocks)
    private int[] scanBounds; // the search under way: its box, its next column and the bases found so far; not saved
    private int scanAt;
    private final Set<Block> scanBases = new LinkedHashSet<>();

    /** Picks the nearest natural tree in range that is not known to be unreachable. @return null while still searching. */
    private Boolean findTree() {
        Block hutBlock = hut.block;
        var world = hutBlock.getWorld();
        boolean zone = restricted(); // the mod: only trees in its zone, wherever that is; else within its range
        int r = radius();
        int x0 = zone ? Math.min(zoneA.getX(), zoneB.getX()) : hutBlock.getX() - r, x1 = zone ? Math.max(zoneA.getX(), zoneB.getX()) : hutBlock.getX() + r;
        int z0 = zone ? Math.min(zoneA.getZ(), zoneB.getZ()) : hutBlock.getZ() - r, z1 = zone ? Math.max(zoneA.getZ(), zoneB.getZ()) : hutBlock.getZ() + r;
        Block back = resume;
        resume = null;
        List<Block> again = back != null && isWood(back.getType()) ? tree(back, colony) : null;
        if (again != null) { pick(back, again); return true; }
        int[] bounds = {x0, x1, z0, z1};
        if (!java.util.Arrays.equals(bounds, scanBounds)) { scanBounds = bounds; scanAt = 0; scanBases.clear(); } // a new search, or its range changed
        Set<Block> bases = scanBases;
        int width = z1 - z0 + 1, columns = (x1 - x0 + 1) * width, end = Math.min(columns, scanAt + SCAN_COLUMNS);
        for (; scanAt < end; scanAt++) {
            int x = x0 + scanAt / width, z = z0 + scanAt % width;
            if (!world.isChunkLoaded(x >> 4, z >> 4)) continue; // the mod's: trees in loaded chunks only
            Block b = trunk(world, x, z, hutBlock.getY());
            if (b == null) continue;
            while (isWood(b.getRelative(0, -1, 0).getType())) b = b.getRelative(0, -1, 0);
            Material under = b.getRelative(0, -1, 0).getType();
            // the mod's: on solid ground, not cobblestone
            if (under.isSolid() && under != Material.COBBLESTONE && !unreachable.containsKey(b) && (!zone || inZone(b))) bases.add(b);
        }
        if (scanAt < columns) return null;
        scanBounds = null; // done: the next search starts afresh
        List<Block> sorted = new ArrayList<>(bases);
        sorted.removeIf(b -> !isWood(b.getType()) || unreachable.containsKey(b)); // changed while the search went on
        sorted.sort(Comparator.comparingDouble(b -> b.getLocation().distanceSquared(hutBlock.getLocation())));
        for (Block b : sorted) {
            List<Block> tree = tree(b, colony);
            if (tree == null || !noCut.isEmpty() && noCut.contains(saplingOf(b.getType(), b.getType() == Material.MUSHROOM_STEM ? capOf(leavesOf(tree)) : null))) continue; // the mod's supposedToCut; only a stem needs its cap (leavesOf reads a wide box)
            pick(b, tree);
            return true;
        }
        return false;
    }

    private void pick(Block b, List<Block> tree) {
        base = b;
        logs = tree;
        leaves = leavesOf(tree);
        next = 0;
        onLeaves = false;
        logType = b.getType();
        capType = capOf(leaves);
    }

    private static Material capOf(List<Block> leaves) {
        return leaves.stream().map(Block::getType).filter(m -> m == Material.RED_MUSHROOM_BLOCK || m == Material.BROWN_MUSHROOM_BLOCK).findFirst().orElse(null);
    }

    /**
     * The top wood block of a trunk in this column, or null. In the open: the top block ignoring leaves, or below the
     * caps of a mushroom or nether tree. Under the Nether's roof: the first wood from a little above the hut down.
     */
    private static Block trunk(org.bukkit.World world, int x, int z, int hutY) {
        Block top = world.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
        boolean nether = world.getEnvironment() == org.bukkit.World.Environment.NETHER;
        int from = nether ? Math.min(top.getY(), hutY + NETHER_ABOVE) : top.getY();
        int to = Math.max(world.getMinHeight(), nether ? hutY - NETHER_BELOW : from - CANOPY_DEPTH);
        for (int y = from; y >= to; y--) {
            Block b = world.getBlockAt(x, y, z);
            Material m = b.getType();
            if (isWood(m)) return b;
            if (!nether && !isCanopy(b) && !b.isPassable()) return null; // the ground: no trunk here
        }
        return null;
    }

    /**
     * Natural leaves and caps connected to the tree's wood, within a few blocks of it. A cap nearer another tree's wood
     * than to this one's is that tree's (ours: leaves are judged as they decay when cleared, caps never decay).
     */
    private static List<Block> leavesOf(List<Block> logs) {
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, lowY = Integer.MAX_VALUE;
        for (Block l : logs) {
            minX = Math.min(minX, l.getX()); maxX = Math.max(maxX, l.getX());
            minZ = Math.min(minZ, l.getZ()); maxZ = Math.max(maxZ, l.getZ());
            maxY = Math.max(maxY, l.getY()); lowY = Math.min(lowY, l.getY());
        }
        Set<Block> seen = new LinkedHashSet<>();
        ArrayDeque<Block> todo = new ArrayDeque<>();
        for (Block l : logs) around(l, todo);
        while (!todo.isEmpty() && seen.size() < MAX_LEAVES) {
            Block b = todo.poll();
            if (seen.contains(b) || !isCanopy(b)) continue;
            if (b.getX() < minX - LEAF_REACH || b.getX() > maxX + LEAF_REACH || b.getZ() < minZ - LEAF_REACH
                    || b.getZ() > maxZ + LEAF_REACH || b.getY() < lowY || b.getY() > maxY + LEAF_REACH) continue;
            seen.add(b);
            around(b, todo);
        }
        Set<Block> own = new HashSet<>(logs);
        List<Block> foreign = new ArrayList<>();
        var w = logs.getFirst().getWorld();
        for (int x = minX - LEAF_REACH * 2; x <= maxX + LEAF_REACH * 2; x++)
            for (int z = minZ - LEAF_REACH * 2; z <= maxZ + LEAF_REACH * 2; z++)
                for (int y = lowY; y <= maxY + LEAF_REACH; y++) {
                    Block b = w.getBlockAt(x, y, z);
                    if (isWood(b.getType()) && !own.contains(b)) foreign.add(b);
                }
        List<Block> list = new ArrayList<>();
        for (Block b : seen) if (b.getBlockData() instanceof Leaves || reach(b, logs) <= reach(b, foreign)) list.add(b);
        list.sort(Comparator.comparingInt(Block::getY).reversed()); // top down, like a player clearing a canopy
        return list;
    }

    /** The 26 blocks around {@code b}: a red mushroom's sides touch its top only at the edges. */
    private static void around(Block b, ArrayDeque<Block> into) {
        for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++)
            if (dx != 0 || dy != 0 || dz != 0) into.add(b.getRelative(dx, dy, dz));
    }

    /** How far {@code b} is from the nearest of {@code wood}, counted as the larger of its three distances. */
    private static int reach(Block b, List<Block> wood) {
        int best = Integer.MAX_VALUE;
        for (Block l : wood) best = Math.min(best, Math.max(Math.abs(l.getX() - b.getX()), Math.max(Math.abs(l.getY() - b.getY()), Math.abs(l.getZ() - b.getZ()))));
        return best;
    }

    /**
     * The connected wood from {@code base}, farthest first, or null if it isn't a natural tree. The mod's order (Tree's
     * woodBlocks, sorted by distance and taken from the far end): the base goes last, so a tree left half cut is still found.
     * Logs inside one of {@code colony}'s buildings are neither taken nor followed (the mod's addAndSearch), so a tree
     * against a hut's log beams leaves the hut standing.
     */
    static List<Block> tree(Block base, Colony colony) {
        Set<Block> seen = new LinkedHashSet<>();
        ArrayDeque<Block> todo = new ArrayDeque<>(List.of(base));
        int leaves = 0;
        Set<Block> leafSeen = new HashSet<>();
        while (!todo.isEmpty()) {
            Block b = todo.poll();
            if (seen.contains(b) || colony != null && colony.inBuilding(b.getLocation())) continue;
            seen.add(b);
            if (seen.size() > maxTreeLogs) return null;
            for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
                Block n = b.getRelative(dx, dy, dz);
                if (isWood(n.getType())) { if (!seen.contains(n)) todo.add(n); }
                else if (isCanopy(n) && leafSeen.add(n)) leaves++;
            }
        }
        if (leaves < MIN_LEAVES) return null;
        List<Block> list = new ArrayList<>(seen);
        list.sort(Comparator.comparingDouble((Block l) -> l.getLocation().distanceSquared(base.getLocation())).reversed());
        return list;
    }

    @Override
    public void save(org.bukkit.configuration.ConfigurationSection s, Colony c) {
        super.save(s, c);
        if (zoneA != null && zoneB != null) {
            dev.minecp.colony.ColonyStore.putLocation(s, "zone-a", zoneA.getLocation());
            dev.minecp.colony.ColonyStore.putLocation(s, "zone-b", zoneB.getLocation());
        }
        Block tree = resume != null ? resume : state == State.TO_TREE || state == State.CHOP || state == State.REFETCH ? base : null;
        if (tree != null) dev.minecp.colony.ColonyStore.putLocation(s, "tree", tree.getLocation()); // the mod's job saves its tree too
        s.set("no-cut", noCut.stream().map(Enum::name).toList());
        s.set("tended", tended.stream().map(b -> b.getX() + " " + b.getY() + " " + b.getZ()).toList());
    }

    @Override
    public void load(org.bukkit.configuration.ConfigurationSection s, Colony c) {
        super.load(s, c);
        var a = dev.minecp.colony.ColonyStore.getLocation(s, "zone-a");
        var b = dev.minecp.colony.ColonyStore.getLocation(s, "zone-b");
        if (a != null && b != null) { zoneA = a.getBlock(); zoneB = b.getBlock(); }
        var tree = dev.minecp.colony.ColonyStore.getLocation(s, "tree"); // older saves have none
        if (tree != null) resume = tree.getBlock();
        for (String m : s.getStringList("no-cut")) { Material mat = Material.matchMaterial(m); if (mat != null) noCut.add(mat); } // older saves: none
        for (String p : s.getStringList("tended")) { // older saves: none
            String[] xyz = p.split(" ");
            tended.add(hut.block.getWorld().getBlockAt(Integer.parseInt(xyz[0]), Integer.parseInt(xyz[1]), Integer.parseInt(xyz[2])));
        }
    }

    @Override
    public List<ItemList> lists() {
        List<ItemList> lists = new ArrayList<>(super.lists()); // a crafter's fuel and ore lists first, if it has them
        lists.add(new ItemList("Sapling list (" + noCut.size() + " not cut)", "trees not cut", // the mod's itemlist_sapling
                "Trees it leaves standing, by their sapling (or fungus, mushroom or propagule). It cuts every other kind, and keeps no saplings of these.",
                noCut, i -> isSapling(i.getType()), Job::name, "isn't something a tree grows from."));
        return lists;
    }
}
