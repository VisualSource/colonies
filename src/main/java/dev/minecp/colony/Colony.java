package dev.minecp.colony;

import dev.minecp.build.BuildOrder;
import dev.minecp.build.DecorationController;
import dev.minecp.build.Tape;
import dev.minecp.citizen.Chat;
import dev.minecp.citizen.Colonist;
import dev.minecp.job.Builder;
import dev.minecp.job.Cook;
import dev.minecp.job.Farmer;
import dev.minecp.job.Job;
import dev.minecp.logistics.Rack;
import dev.minecp.logistics.Requests;
import dev.minecp.logistics.Warehouse;
import dev.minecp.research.Effects;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.structure.StructureRotation;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * A player's colony: its huts (the town hall first), citizens, and the builder's queue of hut upgrades.
 * Rules: a builder builds only up to its own hut's level, as in the mod (no Town Hall cap); housing room is the beds of houses and taverns.
 * A new colony has nobody: the first {@link #startingCitizens} move in one by one at the town hall, as in the mod;
 * after them the colony grows only by children born in houses with room, and by recruiting the taverns' visitors.
 */
public final class Colony {
    public static int startingCitizens = 4; // the mod's initialCitizenAmount (config)
    private static final int CITIZEN_CAP = 25; // the mod's CITIZEN_LIMIT_DEFAULT: the most citizens before research
    public static int citizenMax = 250; // the mod's maxCitizenPerColony (config): research can't go past it
    public static double foodModifier = 1; // the mod's foodModifier (config): how fast citizens get hungry
    public static boolean alwaysWorkInRain; // the mod's workersAlwaysWorkInRain (config)
    // The mod's starting citizens (CitizenManager.onColonyTick): every colony tick (500 ticks) the countdown drops by
    // 500 plus 60 per town hall level; one moves in when it runs out, and it starts again at 60 s (first time: 30 s).
    private static final int COLONY_TICK = 500;
    private int moveIn = 30 * 20, colonyTick;
    // names for new citizens; the config's are added on enable
    public static final List<String> FEMALE = new ArrayList<>(List.of("Ada", "Cora", "Edda", "Greta", "Ivy", "Lena", "Nell", "Pia", "Rosa",
            "Tilda", "Vera", "Yara"));
    public static final List<String> MALE = new ArrayList<>(List.of("Bram", "Dell", "Finn", "Hal", "Jory", "Milo", "Otto", "Sven", "Ulric",
            "Wynn", "Kit", "Quill"));
    public static final List<String> LAST = new ArrayList<>(List.of("Ashdown", "Brook", "Carter", "Dale", "Fairweather", "Fletcher", "Hale",
            "Holt", "Miller", "Oakley", "Reed", "Thatcher", "Underhill", "Wells"));

    /**
     * Which colony this is, for good: its save file, and what its signs, scrolls, flags and alliances point at. A colony
     * founded before ownership could change has its founder's id.
     */
    public final UUID id;
    /** Its owner; null once abandoned (the mod's "[abandoned]" owner). Saved. */
    public UUID owner;
    public String name; // renamed from the town hall menu; saved
    public final List<Hut> huts = new ArrayList<>(); // the town hall first, when it has one
    public final List<Colonist> colonists = new ArrayList<>();
    public final List<Hut.WorkOrder> workOrders = new ArrayList<>(); // waiting for the builder, oldest first
    /** A build without a hut, queued with the build tool (the mod's decoration work order): which, where, turned how. */
    public record Decoration(String structure, String name, Location origin, StructureRotation rotation, boolean mirror) {}
    public final List<Decoration> decorations = new ArrayList<>(); // waiting for a builder, after the huts' work orders
    public final List<Job> jobs = new ArrayList<>(); // one per worker (a barracks tower has one a level)
    public final List<Grave> graves = new ArrayList<>(); // where citizens died, until dug up or decayed
    /** Blocks of these kinds, and these spots, anyone but the hostile may use (the mod's free blocks and positions; the permission tool). Saved. */
    public final java.util.Set<Material> freeBlocks = java.util.EnumSet.noneOf(Material.class);
    public final java.util.Set<Block> freePositions = new java.util.LinkedHashSet<>();
    /** Waypoints its builder built (the mod's colony waypoints): citizens walk by them on long walks (Colonist.goBeside). Saved. */
    public final java.util.Set<Block> waypoints = new java.util.LinkedHashSet<>();
    /**
     * Queued work orders and builds a player assigned to a Builder's Hut, by that hut (the mod's claimed work orders):
     * only its builder takes them. Saved with them.
     */
    public final Map<Object, Hut> claimed = new HashMap<>();

    /** The colony's builders, one per Builder's Hut (the mod allows any number), oldest hut first. */
    public List<Builder> builders() {
        List<Builder> out = new ArrayList<>();
        for (Job j : jobs) if (j instanceof Builder b) out.add(b);
        return out;
    }

    /** The builder of this Builder's Hut, or null. */
    public Builder builderAt(Hut h) {
        for (Job j : jobs) if (j instanceof Builder b && b.hut == h) return b;
        return null;
    }

    /** Its builder takes only work orders assigned to it (its hut's "manual" work order mode). */
    public static boolean manual(Builder b) {
        return Settings.MANUAL.equals(b.hut.setting(Settings.WORK_MODE));
    }

    /** The mod's completion suffix in manual mode, once nothing more is assigned to that builder. */
    private String nothingAssigned(Builder b) {
        return manual(b) && !claimed.containsValue(b.hut) ? " It has no more work orders assigned." : "";
    }

    /** The mod's WorkOrderBuilding.MAX_DISTANCE_SQ: a builder takes hut work at most 100 blocks from its own hut. */
    static final double BUILDER_RANGE_SQ = 100 * 100;

    /**
     * Whether a builder may take this work order (the mod's canBuild): a hut's work up to its own hut's level, unless
     * its hut is at the top level or it is its own hut, within 100 blocks of its hut; any build once its hut is built.
     */
    static boolean canTake(Builder b, Object order) {
        if (order instanceof Decoration) return b.hut.level > 0; // the mod's WorkOrderDecoration: no distance
        Hut.WorkOrder w = (Hut.WorkOrder) order;
        return levelAllows(b, w.hut(), w.level()) && near(b, w.hut());
    }

    private static boolean levelAllows(Builder b, Hut hut, int level) {
        return b.hut.level >= level || b.hut.level >= Hut.MAX_LEVEL || hut == b.hut;
    }

    private static boolean near(Builder b, Hut hut) {
        return b.hut.block.getWorld() == hut.block.getWorld() && b.hut.block.getLocation().distanceSquared(hut.block.getLocation()) <= BUILDER_RANGE_SQ;
    }
    /**
     * A plantation field (the mod's PlantationField): its field block (its building's hut block for its own plots), its
     * kind, its plots, and the build it came with, to repair it from its field block (null for a hut's own plots, and
     * for fields saved before 1.4.0).
     */
    public record PlantField(Block block, dev.minecp.job.Plantation.Kind kind, List<Block> plots, Decoration built) {
        public PlantField(Block block, dev.minecp.job.Plantation.Kind kind, List<Block> plots) {
            this(block, kind, plots, null);
        }
    }
    /** The colony's plantation fields, as they were built (one per kind on a field block). Saved. */
    public final List<PlantField> plantFields = new ArrayList<>();
    /** Chunks claimed and first chunks let go with the claim command, as {@link Claims#key} values. Saved. */
    final java.util.Set<Long> claimsAdded = new java.util.HashSet<>(), claimsRemoved = new java.util.HashSet<>();
    final java.util.Set<Long> heldOnLoad = new java.util.HashSet<>(); // chunks it owned when saved, until the claim map is first worked out

    /** Whether anyone but the hostile may right-click it here (the mod's isFreeToInteractWith). */
    public boolean freeToUse(Block b) {
        return freeBlocks.contains(b.getType()) || freePositions.contains(b);
    }
    public static final String DEFAULT_STYLE = "medievaloak";
    public final Flag flag = new Flag();
    public final int[] mapIds = {-1, -1}; // its near and far Colony Map's numbers (MapBorders), -1 until made
    public String style = DEFAULT_STYLE; // the default style (the mod's colony structure pack): the build tool opens in it, and huts placed by hand take it
    /** The style packs MineCP knows of (tools/convert_blueprints.py makes their data packs). */
    private static final String[] STYLES = {"medievaloak", "medievalspruce", "medievalbirch", "medievaldarkoak", "cavern", Hut.Type.FALLBACK_STYLE};

    /** The styles whose data pack is installed (it has a town hall). */
    /** The plugin's log (set when it starts), for what admins may need to look back on: founding, deaths, raids, builds. */
    public static java.util.logging.Logger log = java.util.logging.Logger.getLogger("Colonies");

    /** "Name (world x y z)" of the colony, for the log. */
    public String where() {
        Block b = center;
        return "'" + name + "' (" + b.getWorld().getName() + " " + b.getX() + " " + b.getY() + " " + b.getZ() + ")";
    }

    public static List<String> styles() {
        return java.util.Arrays.stream(STYLES).filter(s -> BuildOrder.exists(Hut.Type.TOWN_HALL.structure(s, 1))).toList();
    }
    // Children (the mod's EntityAICitizenChild): time towards growing up builds in a shared pool, 500 a colony tick
    // while there are children, emptied when there are none or it reaches 70000; each child takes 2000 from it at a time. From 4000 a child grows up with a 1 in 71 chance
    // each colony tick, and surely past 70000 (research makes both faster).
    private static final int CHILD_SHARE = 2000, CHILD_MIN = 4000, CHILD_MAX = 70_000, GROW_CHANCE = 70;
    int childPool; // saved
    public int day; // colony days passed (saved)
    /** The Courier's Huts whose couriers work from the warehouse, in the order they joined (the mod's CourierAssignmentModule); saved. */
    public final List<Hut> warehouseCouriers = new ArrayList<>();
    /** Its colour (the mod's team colour, set in the Town Hall): its citizens' name tags and glow, its border for members. White to start; saved. */
    public net.kyori.adventure.text.format.NamedTextColor colour = net.kyori.adventure.text.format.NamedTextColor.WHITE;

    public void colour(net.kyori.adventure.text.format.NamedTextColor c) {
        colour = c;
        for (Colonist x : colonists) x.colour(c);
    }

    /** One line of its event log (the mod's colony event descriptions): its colony day, what happened, to whom or what, where. */
    public record Event(int day, String what, String who, Block at) {}

    public static final int MAX_EVENTS = 100; // the mod's MAX_COLONY_EVENTS
    /** The last 100 builds, births, deaths, citizens grown up and new citizens, oldest first; saved (none before 1.4.0). */
    public final java.util.ArrayDeque<Event> events = new java.util.ArrayDeque<>();

    public void event(String what, String who, Block at) {
        if (events.size() >= MAX_EVENTS) events.poll();
        events.add(new Event(day, what, who, at));
    }
    public final Health health = new Health(this);
    public final Sickness sickness = new Sickness(this);

    /** A citizen's inventory slots: the mod's 27, more with research. */
    public int inventorySlots() {
        return 27 + (int) research.effect(dev.minecp.research.Effects.INVENTORY_SLOTS);
    }
    final Routine routine = new Routine(this);
    public final Permissions permissions;
    public final Requests requests = new Requests(this);
    public final Happiness happiness = new Happiness(this);
    public final Visitors visitors = new Visitors(this);
    public final Raids raids = new Raids(this);
    public final Mercenaries mercenaries = new Mercenaries(this);
    public final Leisure leisure = new Leisure(this);
    private final Play play = new Play(this);
    public final Connections connections = new Connections(this);
    public final Attackers attackers = new Attackers(this);
    public final dev.minecp.research.Studies research = new dev.minecp.research.Studies(this);
    public ClaimMap claimMap; // every colony's claims, set by the plugin: raids don't spawn on another colony's land
    public boolean raidable = true; // canSpawnRaiders: an admin can keep raids off one colony; saved
    public long founded; // when, in ms: where two colonies' buildings claim the same chunk, the older one keeps it
    public Runnable onClaimsChanged = () -> {}; // the plugin re-reads every colony's claims
    /** What the colony reports as it grows, for advancements; the plugin sets it. */
    public interface Milestones {
        default void queued(Hut.Type type, int level) {}
        default void built(Hut.Type type, int level) {}
        default void population(int citizens) {}
        default void guards(int guards) {}
        default void deepMine() {}
        default void maxFields() {}
        default void ate() {}
        default void taught(org.bukkit.Material result) {}
        default void buried() {}
        default void resurrected() {}
        default void totem() {}
    }

    public Milestones milestones = new Milestones() {};
    private java.util.Set<Long> claims;

    /**
     * Where it was founded (the mod's colony center): its first claims are around it, and it stays when the town hall
     * moves or is gone. Saved.
     */
    public final Block center;

    Colony(UUID id, UUID owner, String name, Block center) {
        this.id = id;
        this.owner = owner;
        this.name = name;
        this.center = center;
        this.permissions = new Permissions(owner);
    }

    /** A new colony, centred on its town hall at {@code level}. */
    static Colony withTownHall(UUID owner, String name, Block townHall, int level) {
        Colony colony = new Colony(UUID.randomUUID(), owner, name, townHall);
        colony.huts.add(new Hut(Hut.Type.TOWN_HALL, townHall, level));
        return colony;
    }

    public static Colony found(UUID owner, String name, Block townHall) {
        Colony colony = withTownHall(owner, name, townHall, 0);
        colony.founded = System.currentTimeMillis();
        return colony;
    }

    /** A colony name as typed: trimmed, cut to {@code cutTo} letters if longer than {@code longest}; null if empty. */
    public static String typedName(String typed, int longest, int cutTo) {
        String name = typed == null ? "" : typed.trim();
        if (name.length() > longest) name = name.substring(0, cutTo);
        return name.isEmpty() ? null : name;
    }

    /** Its owner's name, "[abandoned]" without one (the mod's). */
    public String ownerName() {
        if (owner == null) return "[abandoned]";
        String n = org.bukkit.Bukkit.getOfflinePlayer(owner).getName();
        return n == null ? "?" : n;
    }

    /** Whether this player owns it. */
    public boolean ownedBy(UUID player) {
        return player.equals(owner);
    }

    /**
     * It has no owner from now on (the mod's setOwnerAbandoned): the old one keeps no rank. {@code keep} (null: nobody)
     * stays as an officer: the owner abandoning from the founding dialog, or an owner or officer using setAbandoned, as the mod's.
     */
    public void abandon(UUID keep, String keepName) {
        owner = null;
        permissions.owner(null);
        if (keep != null) permissions.setRank(keep, keepName, Rank.OFFICER);
    }

    /** {@code player} owns it from now on (the mod's setOwner): the old owner keeps no rank, and the new one's old rank goes. */
    public void setOwner(UUID player) {
        permissions.setRank(player, "", Rank.NEUTRAL); // off the member list: the owner isn't on it
        owner = player;
        permissions.owner(player);
    }

    /** The chunks this colony claims, as {@link Claims#key} values in its town hall's world. */
    public java.util.Set<Long> claims() {
        if (claims == null) claims = Claims.of(this);
        return claims;
    }

    /**
     * The claim command (the mod's staticClaimInRange): the chunks within {@code range} of a chunk claimed or let go
     * by hand, in the town hall's world. Letting go only undoes direct claims (the first chunks and hand-made ones):
     * a building's own claims stay, as in the mod.
     */
    public void claimByHand(int chunkX, int chunkZ, int range, boolean add) {
        for (int x = chunkX - range; x <= chunkX + range; x++) for (int z = chunkZ - range; z <= chunkZ + range; z++) {
            long k = Claims.key(x, z);
            if (add) { claimsAdded.add(k); claimsRemoved.remove(k); }
            else { claimsAdded.remove(k); claimsRemoved.add(k); }
        }
        claimsChanged();
    }

    /** Huts or their levels changed: the claims are worked out again. */
    public void claimsChanged() {
        claims = null;
        onClaimsChanged.run();
    }

    /** The box the hut's building covers as built (minX, maxX+1, minZ, maxZ+1, minY, maxY+1: its blueprint's), or null before level 1. */
    public int[] footprint(Hut h) {
        if (!h.type.isBuilding() || h.level == 0) return null;
        String at = h.builtStyle + "/" + h.level; // as it stands: its level, in the style it was built in
        if (!at.equals(h.builtBoxOf)) {
            h.builtBox = BuildOrder.footprint(h.structure(h.builtStyle, h.level), h.block, h.rotation, h.mirror);
            h.builtBoxOf = at;
        }
        return h.builtBox;
    }

    /**
     * A hut's storage: its hut chest, and the storage racks of its building as one inventory with it (the mod's
     * building containers: its hut block's inventory spans them all; the hut chest fills first). The warehouse keeps
     * its racks itself (Warehouse). Null without a hut chest.
     */
    public org.bukkit.inventory.Inventory storage(Hut h) {
        if (!(h.block.getState(false) instanceof org.bukkit.block.Container c)) return null;
        org.bukkit.inventory.Inventory main = c.getInventory();
        if (h.type == Hut.Type.WAREHOUSE) return main;
        List<Block> racks = racks(h);
        if (racks.isEmpty()) return main;
        Set<Block> joined = new HashSet<>(); // a rack joined to the hut chest is in its double inventory already
        if (main instanceof org.bukkit.inventory.DoubleChestInventory d)
            for (var half : List.of(d.getLeftSide(), d.getRightSide())) if (half.getLocation() != null) joined.add(half.getLocation().getBlock());
        List<org.bukkit.inventory.Inventory> parts = new ArrayList<>();
        parts.add(main);
        // Each half of a double rack on its own, as the warehouse reads them.
        for (Block b : racks) if (!joined.contains(b) && b.getState(false) instanceof org.bukkit.block.Chest r) parts.add(r.getBlockInventory());
        return parts.size() == 1 ? main : new dev.minecp.logistics.HutStorage(parts);
    }

    /**
     * The storage racks of a hut's building: where its blueprint has one at its level now (the mod registers each as
     * its builder places it), that are still racks; one a player adds elsewhere doesn't count, as in the mod. So an
     * upgrade's racks count once it is built. The warehouse's too, and the racks players added with its storage
     * upgrades while they stay racks inside the building.
     */
    public List<Block> racks(Hut h) {
        List<Block> out = new ArrayList<>();
        for (BuildOrder.Step s : h.placed()) if (s.rack() && Rack.is(s.block())) out.add(s.block());
        Warehouse wh = warehouse();
        if (wh != null && wh.hut == h) for (Block b : wh.addedRacks()) if (!out.contains(b)) out.add(b);
        return out;
    }

    /** Whether a block is inside the hut's building as built (its blueprint's box). */
    public boolean inBuilding(Hut h, Block b) {
        int[] box = footprint(h);
        return box != null && b.getX() >= box[0] && b.getX() < box[1] && b.getZ() >= box[2] && b.getZ() < box[3] && b.getY() >= box[4] && b.getY() < box[5];
    }

    /** The beds (their heads) of a hut's building: where its blueprint has them (the mod's BedHandlingModule registers them as built), still beds. */
    List<Block> bedsIn(Hut h) {
        List<Block> found = new ArrayList<>();
        for (BuildOrder.Step s : h.placed())
            if (org.bukkit.Tag.BEDS.isTagged(s.data().getMaterial()) && s.block().getBlockData() instanceof org.bukkit.block.data.type.Bed bed
                    && bed.getPart() == org.bukkit.block.data.type.Bed.Part.HEAD) found.add(s.block());
        return found;
    }

    /** Its town hall, or null while it has none (broken or picked up; the mod's colony goes on without one). */
    public Hut townHall() {
        return !huts.isEmpty() && huts.getFirst().type == Hut.Type.TOWN_HALL ? huts.getFirst() : null;
    }

    /** The town hall's block, else the colony's center (the mod's: where it sends whom it has nowhere else to send). */
    public Block hall() {
        Hut th = townHall();
        return th != null ? th.block : center;
    }

    /** Its world. */
    public org.bukkit.World world() {
        return center.getWorld();
    }

    /** Whether {@code at} is inside one of its built buildings (the mod's isInBuilding: level 1 or more). */
    public boolean inBuilding(Location at) {
        for (Hut h : huts) {
            int[] box = footprint(h); // null below level 1; kept, so this reads no blocks
            if (box != null && Sickness.within(at, h, box)) return true;
        }
        return false;
    }

    /** Whether {@code at} is inside this built hut's building. */
    public boolean inBuilding(Hut h, Location at) {
        int[] box = footprint(h);
        return box != null && Sickness.within(at, h, box);
    }

    public Hut hutAt(Block block) {
        for (Hut h : huts) if (h.block.equals(block)) return h;
        return null;
    }

    private static final int WAYPOINT_CHECK = 100; // CHECK_WAYPOINT_EVERY

    /** One loaded waypoint at random: gone once something stands in it or the ground under it is (the mod's updateWayPoints). */
    private void checkWaypoint() {
        List<Block> loaded = waypoints.stream().filter(b -> b.getWorld().isChunkLoaded(b.getX() >> 4, b.getZ() >> 4)).toList();
        if (loaded.isEmpty()) return;
        Block b = loaded.get(ThreadLocalRandom.current().nextInt(loaded.size()));
        if (!b.isPassable() || b.getRelative(org.bukkit.block.BlockFace.DOWN).isEmpty()) waypoints.remove(b);
    }

    /** A gate spot of a built gatehouse picked at random (the mod's "gate" tag; the hut block if it has none), or null without one. */
    Block gate() {
        List<Hut> gates = huts.stream().filter(h -> h.type == Hut.Type.GATE_HOUSE && h.level >= 1).toList();
        if (gates.isEmpty()) return null;
        Hut h = gates.get(ThreadLocalRandom.current().nextInt(gates.size()));
        List<Block> spots = h.workSpots("gate");
        return spots.isEmpty() ? h.block : spots.get(ThreadLocalRandom.current().nextInt(spots.size()));
    }

    /** The highest level of the colony's mystical sites, 0 without one (the mod's getMysticalSiteMaxBuildingLevel). */
    public int mysticalLevel() {
        return huts.stream().filter(h -> h.type == Hut.Type.MYSTICAL_SITE).mapToInt(h -> h.level).max().orElse(0);
    }

    public Hut hut(Hut.Type type) {
        for (Hut h : huts) if (h.type == type) return h;
        return null;
    }

    /**
     * How many citizens the colony has beds for: houses, taverns and the guards and trainees who live at work, at least 1, at most {@link #CITIZEN_CAP} or what
     * research allows, never over {@link #citizenMax} (the mod's getMaxCitizens and maxCitizensFromResearch).
     */
    public int capacity() {
        int cap = (int) Math.min(citizenMax, Math.max(CITIZEN_CAP, research.effect(Effects.CITIZEN_CAP)));
        // a Locked home counts only who lives there now, as does a hut that houses its workers (the mod's calculateMaxCitizens)
        return Math.max(1, Math.min(cap, huts.stream().mapToInt(h -> h.type.housesWorkers() ? residents(h).size() : h.hiring == Settings.Hiring.LOCKED
                ? Math.min(residents(h).size(), h.type.rooms(h.level)) : h.type.rooms(h.level)).sum()));
    }

    /** Whether another citizen fits: born, or recruited from a tavern. */
    public boolean hasRoom() {
        return colonists.size() < capacity();
    }

    /**
     * A new citizen at {@code at}. As the mod: the first is either sex, then whichever is fewer (rounding towards
     * female); its skills rolled up to twice the colony's happiness, at least 5 for the starting citizens (initForNewCivilian).
     */
    private Colonist newCitizen(Location at) {
        return newCitizen(at, null, null);
    }

    /** As above, a child of {@code a} and {@code b} (either may be null): named after them (the mod's generateName). */
    private Colonist newCitizen(Location at, Colonist a, Colonist b) {
        long females = colonists.stream().filter(Colonist::female).count();
        boolean female = colonists.isEmpty() ? ThreadLocalRandom.current().nextBoolean() : females < colonists.size() / 2.0;
        Colonist c = Colonist.random(a == null && b == null ? uniqueName(female) : childName(female, a, b), female, at);
        int cap = (int) happiness.overall() * 2;
        c.skills.roll(colonists.size() < startingCitizens ? Math.max(5, cap) : cap);
        return c;
    }

    /** One of the starting citizens moves in at the town hall. */
    private void moveIn() {
        tell(spawnNew().name + " moved into " + name + ".");
    }

    /** A new citizen at the town hall, room or not (also the spawnNew command, the mod's spawnOrCreateCivilian). */
    public Colonist spawnNew() {
        Colonist c = newCitizen(hall().getLocation().toCenterLocation());
        join(c);
        event("Citizen Spawned", c.name, hall());
        return c;
    }

    /** The lowest citizen number no citizen has (the mod reuses a dead citizen's id the same way). */
    int freeNumber() {
        for (int n = 1; ; n++) {
            int k = n;
            if (colonists.stream().noneMatch(c -> c.number == k)) return n;
        }
    }

    /** {@code c} becomes a citizen (a starting citizen, a newborn, or a recruited visitor). */
    void join(Colonist c) {
        if (c.number == 0) c.number = freeNumber();
        c.colour(colour);
        colonists.add(c);
        reindexWorkers();
        c.setStatus("Unemployed");
        assignHomes();
        assignJobs();
        milestones.population(colonists.size());
    }

    /**
     * The mod's generateName with parents: a first name of its own and the last name of one parent at random (a made-up
     * one for a missing parent), again until no citizen has it.
     */
    private String childName(boolean female, Colonist a, Colonist b) {
        var rnd = ThreadLocalRandom.current();
        List<String> first = female ? FEMALE : MALE;
        for (int i = 0; i < 100; i++) {
            Colonist from = rnd.nextBoolean() ? a : b;
            String last = from == null ? LAST.get(rnd.nextInt(LAST.size())) : from.name.substring(from.name.indexOf(' ') + 1);
            String name = first.get(rnd.nextInt(first.size())) + " " + last;
            if (colonists.stream().noneMatch(c -> c.name.equals(name)) && visitors.list.stream().noneMatch(v -> v.colonist.name.equals(name))) return name;
        }
        return uniqueName(female); // every first name taken with both last names
    }

    String uniqueName(boolean female) {
        var rnd = ThreadLocalRandom.current();
        List<String> first = female ? FEMALE : MALE;
        while (true) { // at least 168 combinations per list; colonies are far smaller
            String name = first.get(rnd.nextInt(first.size())) + " " + LAST.get(rnd.nextInt(LAST.size()));
            if (colonists.stream().noneMatch(c -> c.name.equals(name)) && visitors.list.stream().noneMatch(v -> v.colonist.name.equals(name)))
                return name;
        }
    }

    private static final int CHILD_TRY_MIN = 20 * 60 * 5, CHILD_TRY_SPREAD = 20 * 60 * 10; // the mod's MIN_TIME_BEFORE_SPAWNTRY, CHILD_SPAWN_INTERVAL
    // The mod's childCreationTimer: the first try 5 to 15 minutes after the colony loads (not saved, as the mod's).
    private int childTimer = CHILD_TRY_MIN + ThreadLocalRandom.current().nextInt(CHILD_TRY_SPREAD);

    /**
     * The mod's ReproductionManager timer: after a try with room to spare the next is a colony tick later (its whole-number
     * division by the housing makes the wait 0), but after a try in a full colony 5 to 15 minutes; so a new bed in a full
     * colony gets its child when that wait runs out.
     */
    private void childTick(boolean moving) {
        if ((childTimer -= COLONY_TICK) > 0) return;
        childTimer = (CHILD_TRY_MIN + ThreadLocalRandom.current().nextInt(CHILD_TRY_SPREAD)) * (colonists.size() / Math.max(4, capacity()));
        if (moving) birth();
    }

    private static final int PARTNER_RANGE = 50; // the mod's: another home within 50 blocks across (x plus z) for a second parent

    /**
     * The mod's trySpawnChild: with room in the colony, at least 2 citizens, a man and a woman among them (not visitors)
     * and a house or tavern with a spare bed, a child is born there. Its first parent is a grown-up living there, if any;
     * the second that one's partner, else half the time a free grown-up of the same home not related to it, else one from
     * another home within 50 blocks; two parents become partners. It is named after them, takes their children as its
     * siblings, and its skills from them (a random citizen stands in for a missing parent).
     */
    private void birth() {
        if (!hasRoom() || colonists.size() < 2) return;
        if (colonists.stream().noneMatch(Colonist::female) || colonists.stream().allMatch(Colonist::female)) return;
        Hut house = spareBed();
        if (house == null) return;
        var rnd = ThreadLocalRandom.current();
        List<Colonist> here = residents(house).stream().filter(c -> !c.child).toList();
        Colonist first = here.isEmpty() ? null : here.get(rnd.nextInt(here.size())), second = null;
        if (first != null) {
            Colonist f = first;
            second = colonists.stream().filter(c -> c.id.equals(f.family.partner)).findFirst().orElse(null);
            if (second == null) {
                List<Colonist> free = here.stream().filter(c -> c.family.partner == null && !c.name.equals(f.name) && !c.family.relatedTo(f)).toList();
                if (!free.isEmpty() && rnd.nextBoolean()) second = free.get(rnd.nextInt(free.size()));
                else {
                    List<Hut> homes = huts.stream().filter(h -> h.type.isHome() && h != house && h.block.getWorld() == house.block.getWorld()
                            && Math.abs(h.block.getX() - house.block.getX()) + Math.abs(h.block.getZ() - house.block.getZ()) < PARTNER_RANGE).toList();
                    if (!homes.isEmpty()) {
                        List<Colonist> there = residents(homes.get(rnd.nextInt(homes.size()))).stream()
                                .filter(c -> !c.child && c.family.partner == null && !c.family.relatedTo(f)).toList();
                        if (!there.isEmpty()) second = there.get(rnd.nextInt(there.size()));
                    }
                }
            }
        }
        Colonist child = newCitizen(house.block.getLocation().toCenterLocation(), first, second);
        child.skills.inherit((int) happiness.overall(), (first != null ? first : colonists.get(rnd.nextInt(colonists.size()))).skills,
                (second != null ? second : colonists.get(rnd.nextInt(colonists.size()))).skills);
        dev.minecp.citizen.Family.born(child, first, second, colonists);
        child.setChild(true);
        child.home = house;
        join(child);
        event("Citizen Born", child.name, house.block);
        child.setStatus("Playing");
        if (colonists.stream().filter(c -> c.child).count() == 1) tell(child.name + " was born in " + name + "!"); // as the mod: only the first child
    }

    private Hut spareBed() {
        for (Hut h : huts) if (h.hiring != Settings.Hiring.LOCKED && residents(h).size() < h.type.rooms(h.level)) return h; // the mod skips Locked homes
        return null;
    }

    private static final int GROW_UP_NOTIFY_LIMIT = 10; // EntityAICitizenChild.GROW_UP_NOTIFY_LIMIT

    /** Children take their share of growing-up time, and some grow up. */
    private void growUp() {
        var rnd = ThreadLocalRandom.current();
        if (colonists.stream().anyMatch(c -> c.child) && childPool < CHILD_MAX) childPool += COLONY_TICK; // the mod's updateChildTime
        else childPool = 0;
        double growth = 1 + research.effect(Effects.GROWTH); // the mod divides both the odds and the time limit by it
        for (Colonist c : colonists) {
            if (!c.child) continue;
            if (childPool >= CHILD_SHARE) { childPool -= CHILD_SHARE; c.childTime += CHILD_SHARE; }
            if (c.childTime >= CHILD_MIN && (rnd.nextInt((int) (GROW_CHANCE / growth) + 1) == 0 || c.childTime > CHILD_MAX / growth)) {
                c.setChild(false);
                c.childTime = 0;
                event("Citizen Grew Up", c.name, c.location().getBlock());
                if (colonists.size() <= GROW_UP_NOTIFY_LIMIT) tell(c.name + " has grown up."); // the mod tells only small colonies
                assignJobs();
            }
        }
    }

    public List<Colonist> residents(Hut house) {
        return colonists.stream().filter(c -> c.home == house).toList();
    }

    /**
     * Gives homeless citizens a bed in a house or tavern with room (a level N house sleeps N, a tavern 4), in homes
     * that take residents on their own (the mod's LivingBuildingModule: auto housing, or its hiring mode). Guards and
     * trainees live at their hut instead, and lose that home with the job (the mod's WorkAtHomeBuildingModule).
     */
    void assignHomes() {
        for (Colonist c : colonists) { // first, so the beds they leave are free below
            if (livesAtWork(c)) {
                Job job = jobOf(c);
                if (c.home != null && c.home.type.isHome() && c.home.hiring != Settings.Hiring.LOCKED && !autoAssigns(c.home, Settings.AUTO_HIRING)) // the hiring switch, as the mod
                    tell(c.name + " now lives at work (" + job.hut.type.worker + "). The " + c.home.type.title + " at "
                            + c.home.block.getX() + " " + c.home.block.getY() + " " + c.home.block.getZ() + " has a bed free.");
                c.home = job.hut;
            } else if (c.home != null && c.home.type.housesWorkers()) c.home = null;
        }
        for (Colonist c : colonists) {
            if (c.home != null) continue;
            for (Hut h : huts) if (autoAssigns(h, Settings.AUTO_HOUSING) && residents(h).size() < h.type.rooms(h.level)) { c.home = h; break; }
        }
    }

    /** The colony's owner or an officer (the mod's colony managers). */
    public boolean isManager(java.util.UUID player) {
        Rank r = permissions.rank(player);
        return r == Rank.OWNER || r == Rank.OFFICER;
    }

    /** A Town Hall setting (Settings.of(TOWN_HALL)): the colony's, kept while it has no town hall. */
    public boolean setting(String key) {
        Hut th = townHall();
        if (th != null) return th.on(key);
        String v = hallSettings.get(key);
        return Boolean.parseBoolean(v != null ? v : Settings.initial(Hut.Type.TOWN_HALL, key));
    }

    /** The town hall's settings while it has none, for the next one; saved. */
    final java.util.Map<String, String> hallSettings = new java.util.HashMap<>();

    /** Whether the colony fills this hut or home itself, so players don't (the mod's canAutoHire and auto housing). */
    public boolean fillsItself(Hut h) {
        return autoAssigns(h, h.type.isHome() ? Settings.AUTO_HOUSING : Settings.AUTO_HIRING);
    }

    /** Whether the colony fills this hut itself: Automatic, or Default with the Town Hall's switch on (the mod's canAutoHire). */
    private boolean autoAssigns(Hut h, String townHallSwitch) {
        return h.hiring == Settings.Hiring.AUTO || h.hiring == Settings.Hiring.DEFAULT && setting(townHallSwitch);
    }

    /** Whether the hut can take a worker now (the mod's canAssignCitizens): built to level 1, or the Builder's Hut. */
    public boolean canHire(Job j) {
        if (j.hut.type == Hut.Type.MINER && jobsAt(j.hut).stream().anyMatch(o -> o != j && worker(o) != null)) return false; // a miner or a quarrier, not both
        return j.hut.type.worker != null && (j.hut.level >= 1 || j instanceof Builder);
    }

    /**
     * A player hires {@code c} for {@code j} (manual hiring): it leaves its old job, and the hut's worker before it
     * becomes jobless; then auto-hiring huts fill again.
     */
    public void hire(Job j, Colonist c) {
        Job old = jobOf(c);
        if (old != null) old.worker = null;
        j.worker = c.id;
        reindexWorkers();
        assignJobs();
    }

    /**
     * A builder died (the mod's clearWorkForCitizen, on a citizen's removal): its build goes back to the front of the
     * queue for any builder that may take it, and the work assigned to its hut is free again. The next builder passes
     * over what is already built, so it carries on where this one stopped. (Fired, it keeps its work, as in the mod:
     * whoever is hired there next carries on.)
     */
    void releaseWork(Job j) {
        if (!(j instanceof Builder b)) return;
        claimed.values().removeIf(h -> h == b.hut);
        Hut.WorkOrder w = b.work;
        Decoration d = b.decoration;
        if (w != null) workOrders.addFirst(w);
        else if (d != null) decorations.addFirst(d);
        b.cancel();
    }

    /** A player fires the hut's worker: jobless, and free for huts that hire on their own. */
    public void fire(Job j) {
        j.worker = null;
        reindexWorkers();
        assignJobs();
    }

    /** Whether its job gives it its home: guards and trainees. */
    public boolean livesAtWork(Colonist c) {
        Job job = jobOf(c);
        return job != null && job.hut.type.housesWorkers();
    }

    /** A player moves {@code c} into the home {@code h} (manual housing), if it has room. */
    public boolean moveInto(Hut h, Colonist c) {
        if (c.home == h || livesAtWork(c) || residents(h).size() >= h.type.rooms(h.level)) return false;
        c.home = h;
        assignHomes();
        return true;
    }

    /** A player moves {@code c} out of its home: homeless, until a home that takes residents on its own has room. */
    public void moveOut(Colonist c) {
        c.home = null;
        assignHomes();
    }

    /** After a hiring mode or the Town Hall's switches change: the huts and homes now filled automatically fill. */
    public void hiringChanged() {
        assignHomes();
        assignJobs();
    }

    public Hut addHut(Hut.Type type, Block block) {
        Hut hut = new Hut(type, block, 0);
        hut.style = style;
        if (type == Hut.Type.TOWN_HALL) { // a new town hall for a colony without one: first, with the colony's settings
            huts.addFirst(hut);
            hut.settings.putAll(hallSettings);
            hallSettings.clear();
        } else huts.add(hut);
        addJob(hut);
        assignJobs();
        claimsChanged();
        return hut;
    }

    /** Gives the hut as many jobs as its level allows (at least one), keeping those it has. */
    void addJob(Hut hut) {
        if (hut.type.job == null) return;
        // a Stable's stablemaster first, so its place among the hut's jobs (which keys their saves) never moves as cavalry are added
        if (hut.type == Hut.Type.STABLE && jobsAt(hut).stream().noneMatch(j -> j instanceof dev.minecp.job.Stablemaster))
            jobs.add(new dev.minecp.job.Stablemaster(hut, this));
        int own = (int) jobsAt(hut).stream().filter(j -> !(j instanceof dev.minecp.job.Stablemaster || j instanceof dev.minecp.job.Quarrier)).count();
        for (int n = own; n < Math.max(1, hut.type.workers(hut.level)); n++) {
            Job job = hut.type.job.apply(hut, this);
            if (job instanceof Builder b) wire(b);
            jobs.add(job);
        }
        // a Miner's Hut hires a miner or a quarrier (the mod's two work modules; one worker in all)
        if (hut.type == Hut.Type.MINER && jobsAt(hut).stream().noneMatch(j -> j instanceof dev.minecp.job.Quarrier))
            jobs.add(new dev.minecp.job.Quarrier(hut, this));
        reindexWorkers();
    }

    /** The colony's farm fields, oldest first. */
    public List<Hut> fields() {
        return huts.stream().filter(h -> h.type == Hut.Type.FIELD).toList();
    }

    /** This farmer's share of fieldClaims(). */
    public List<Hut> fieldsOf(Job farmer) {
        return fieldClaims().getOrDefault(farmer, List.of());
    }

    /**
     * Every farmer's fields (the mod's FarmerFieldsModule), one per hut level: farmers in manual mode first take those
     * assigned to them, then the rest claim free fields with a crop chosen (the mod's canAssignExtensionOverride), oldest first.
     */
    private Map<Job, List<Hut>> fieldClaims() {
        List<Hut> fields = fields();
        Set<Hut> taken = new HashSet<>();
        Map<Job, List<Hut>> out = new HashMap<>();
        for (boolean manualPass : new boolean[]{true, false})
            for (Job j : jobs) if (j instanceof Farmer f && f.manual() == manualPass) {
                List<Hut> mine = new ArrayList<>();
                for (Hut h : fields) {
                    if (mine.size() >= j.hut.level) break;
                    if (!taken.contains(h) && (manualPass ? f.assigned(h) : h.seed != null)) { mine.add(h); taken.add(h); }
                }
                out.put(j, mine);
            }
        return out;
    }

    /** The farmer job working this field, or null if no farmer has room for it. */
    public Job farmerOf(Hut field) {
        for (Job j : jobs) if (j instanceof Farmer && fieldsOf(j).contains(field)) return j;
        return null;
    }

    /** The hut's (first) job, or null. */
    public Job jobAt(Hut hut) {
        for (Job j : jobs) if (j.hut == hut) return j;
        return null;
    }

    /** Every job at the hut, in hiring order. */
    public List<Job> jobsAt(Hut hut) {
        return jobs.stream().filter(j -> j.hut == hut).toList();
    }

    public Job jobOf(Colonist c) {
        indexWorkers();
        return jobByWorker.get(c.id);
    }

    // Jobs by worker and citizens by id, asked many times a tick. Built again on the next lookup after reindexWorkers(),
    // which each tick calls, and so does every change in Colony to a job's worker, the jobs or the citizens.
    private final Map<UUID, Job> jobByWorker = new HashMap<>();
    private final Map<UUID, Colonist> colonistById = new HashMap<>();
    private boolean indexed;

    void reindexWorkers() {
        indexed = false;
    }

    private void indexWorkers() {
        if (indexed) return;
        indexed = true;
        jobByWorker.clear();
        colonistById.clear();
        for (Job j : jobs) if (j.worker != null) jobByWorker.putIfAbsent(j.worker, j); // the first, as the list order did
        for (Colonist c : colonists) colonistById.put(c.id, c);
    }

    /** The citizens who work at the hut, in hiring order. */
    public List<Colonist> workersAt(Hut hut) {
        return jobsAt(hut).stream().map(this::worker).filter(java.util.Objects::nonNull).toList();
    }

    public Colonist worker(Job j) {
        if (j.worker == null) return null;
        indexWorkers();
        return colonistById.get(j.worker);
    }

    /**
     * Gives jobless citizens the open jobs of built huts. As the mod (IBuilding.canAssignCitizens): a hut takes a worker
     * once level 1 is built; only the Builder's Hut hires at level 0, so its builder can build it. Guard huts take the
     * most skilled trainee of their kind first, if their setting says so (the mod's GuardBuildingModule).
     */
    void assignJobs() {
        boolean promoted = false;
        for (Job j : jobs) {
            if (worker(j) != null || !canHire(j) || !autoAssigns(j.hut, Settings.AUTO_HIRING)) continue;
            if (j instanceof dev.minecp.job.Guard g && !g.typeResearched()) continue; // the mod's: no auto-hiring without its research
            Job trainee = j instanceof dev.minecp.job.Guard g && Settings.has(g.hut.type, Settings.HIRE_TRAINEE) && g.hut.on(Settings.HIRE_TRAINEE) ? mostSkilled(g::trainedBy, g.skills()[0]) : null;
            if (trainee != null) {
                j.worker = trainee.worker;
                trainee.worker = null;
                reindexWorkers();
                promoted = true;
                continue;
            }
            j.worker = colonists.stream().filter(c -> !c.child && jobOf(c) == null).map(c -> c.id).findFirst().orElse(null);
            reindexWorkers();
        }
        if (promoted) assignJobs(); // the trainee's place is open; each pass fills a guard's, so this ends
        else assignHomes();
    }

    /** The filled job of this kind whose worker has the highest {@code skill}, or null. */
    Job mostSkilled(java.util.function.Predicate<Job> kind, dev.minecp.citizen.Skills.Skill skill) {
        return jobs.stream().filter(j -> kind.test(j) && worker(j) != null)
                .max(java.util.Comparator.comparingInt(j -> worker(j).skills.level(skill))).orElse(null);
    }

    public void removeHut(Hut hut) {
        workOrders.removeIf(w -> w.hut() == hut);
        for (Builder b : builders()) if (b.work != null && b.work.hut() == hut) b.cancel();
        claimed.values().removeIf(h -> h == hut); // its builder's assigned work is free for the others (the mod's unclaim)
        for (Job job : jobsAt(hut)) {
            job.dropCarried();
            jobs.remove(job);
            reindexWorkers();
            if (job instanceof Builder b && b.decoration != null) decorations.addFirst(b.decoration); // built by another builder
        }
        for (Hut tower : towers(hut)) { // the mod clears its towers' hut blocks
            removeHut(tower);
            if (tower.block.getState(false) instanceof org.bukkit.block.Container ct) { // ours: what is in them drops
                Location at = tower.block.getLocation().toCenterLocation();
                for (ItemStack i : ct.getInventory().getContents()) if (i != null) at.getWorld().dropItemNaturally(at, i);
                ct.getInventory().clear();
            }
            tower.block.setType(Material.AIR);
        }
        for (Colonist c : colonists) if (c.home == hut) c.home = null;
        if (hut.type == Hut.Type.FIELD) for (Job j : jobs) if (j instanceof Farmer f && f.assigned(hut)) f.toggle(hut); // a field later placed there isn't assigned
        if (hut.type == Hut.Type.TAVERN) visitors.tavernRemoved(hut);
        removeTape(hut);
        if (hut == townHall()) hallSettings.putAll(hut.settings); // they are the colony's: the next town hall takes them
        huts.remove(hut);
        if (hut.type == Hut.Type.GATE_HOUSE) connections.gateRemoved(hut.block);
        assignHomes();
        claimsChanged();
    }

    /** The builder tells the colony when an order is done, and never builds over a hut block. */
    private void wire(Builder b) {
        b.onFinish((done, order) -> {
            Decoration built = b.decoration;
            b.decoration = null;
            // A chest that already stood in a rack spot (kept rather than broken, so nothing in it is lost) becomes a rack.
            for (BuildOrder.Step s : order.steps) if (s.rack() && s.block().getType() == s.data().getMaterial()) Rack.tag(s.block());
            waypoints.addAll(order.waypoints); // the mod's: a builder's waypoint is registered, not left as a block
            order.gates.forEach((g, kind) -> { // the gates the building has: their blocks open together
                var k = dev.minecp.Gates.Kind.valueOf(kind);
                if (g.getType() == k.block) dev.minecp.Gates.register(g, k);
            });
            if (order.leisure && order.controller != null) leisure.sites.add(order.controller.block()); // the mod's leisure-tagged controller
            List<PlantField> planted = dev.minecp.job.Plantation.fieldsOf(order); // the mod's plantation field block, placed
            if (!planted.isEmpty()) {
                plantFields.removeIf(f -> order.plantFields.containsKey(f.block())); // built again
                for (PlantField f : planted) plantFields.add(new PlantField(f.block(), f.kind(), f.plots(), built));
                for (PlantField f : planted) leisure.sites.add(f.block()); // the mod's: the field block is a leisure site
                tell("A plantation field is ready for a planter.");
            }
            for (Block f : order.fields) // a field that came with the building (the farmer's scarecrow)
                if (hutAt(f) == null && f.getType() == Hut.Type.FIELD.block) {
                    addHut(Hut.Type.FIELD, f);
                    tell("A field came with the building: right-click its hay bale to choose a crop.");
                }
            if (done == null) {
                event("Building Built", built != null ? built.name() : order.structure.substring(order.structure.lastIndexOf('/') + 1), order.origin.getBlock());
                log.info(where() + ": the builder finished " + (built != null ? built.name() : order.structure) + ".");
                DecorationController.place(order);
                tell("Your builder finished " + (built != null ? "the " + built.name().toLowerCase() : "the build") + "." + nothingAssigned(b));
                return;
            }
            if (done.remove()) { // the hut stays, at its level (the mod's setDeconstructed)
                done.hut().deconstructed = true;
                event("Building Deconstructed", done.hut().title() + " " + done.hut().level, done.hut().block);
                log.info(where() + ": the builder took down the " + done.hut().type.title + ".");
                tell("Your builder took down the " + done.hut().type.title + ". Build it again from its menu, or pick it up there to place it elsewhere." + nothingAssigned(b));
                return;
            }
            boolean repaired = done.repair(), rebuilt = repaired && done.hut().deconstructed; // before the level changes: an upgrade's is its level once done
            done.hut().deconstructed = false; // built again, as the mod's setBuildingLevel
            done.hut().level = done.level();
            done.hut().builtStyle = order.structure.substring(0, order.structure.indexOf('/')); // the style it was built in, which may since have changed
            addJob(done.hut()); // a barracks tower takes another guard each level
            if (done.hut().type == Hut.Type.BARRACKS) addTowers(done.hut(), order);
            if (done.hut().type == Hut.Type.GATE_HOUSE && done.level() == 1) connections.gateBuilt(done.hut().block);
            assignHomes();
            assignJobs(); // a hut finished at level 1 hires now
            claimsChanged(); // a higher level claims more
            String what = rebuilt ? " is built again." : repaired ? " is repaired." : " is now level " + done.level() + ".";
            event(repaired && !rebuilt ? "Building Repaired" : done.level() == 1 || rebuilt ? "Building Built" : "Building Upgraded", done.hut().title() + " " + done.level(), done.hut().block); // the mod's work order kinds
            log.info(where() + ": " + done.hut().type.title + what);
            tell("Your " + done.hut().type.title + what + nothingAssigned(b));
            milestones.built(done.hut().type, done.level());
        });
        b.protect = block -> isHutBlock(block) || DecorationController.is(block); // the mod's IBuilderUndestroyable
    }

    /**
     * The towers that came with the barracks (its blueprint's barracks tower hut blocks: one more each level), as
     * huts turned and mirrored as the barracks and in its version (the mod's registerBlockPosition).
     */
    private void addTowers(Hut barracks, BuildOrder order) {
        for (var e : order.subHuts.entrySet()) {
            Block b = e.getKey();
            if (!e.getValue().equals(Hut.Type.BARRACKS_TOWER.modId()) || hutAt(b) != null || b.getType() != Hut.Type.BARRACKS_TOWER.block) continue;
            Hut tower = addHut(Hut.Type.BARRACKS_TOWER, b);
            tower.barracks = barracks;
            tower.style = barracks.style; // the mod's: a child building takes its parent's pack
            tower.rotation = order.rotation;
            tower.mirror = order.mirror;
            tower.blueprint = barracks.blueprint == null ? null : barracks.blueprint + "tower"; // altbarracks: altbarrackstower
            dev.minecp.ChestNames.name(b, tower.type.title);
        }
    }

    /**
     * A built guard building or barracks claims the chunks around this hut (the mod's hasGuardBuildingNear: the hut
     * inside a box of the guard building's claim radius in chunks, from its chunk's corner, up and down too).
     */
    boolean guardNear(Hut h) {
        if (h == null) return true;
        Block b = h.block;
        for (Hut g : huts) {
            if (g.level < 1 || !g.type.guards() && g.type != Hut.Type.BARRACKS || g.block.getWorld() != b.getWorld()) continue;
            int r = claimRadius(g) * 16, x = g.block.getX() & ~15, y = g.block.getY() & ~15, z = g.block.getZ() & ~15;
            if (b.getX() >= x - r && b.getX() <= x + r + 15 && b.getY() >= y - r && b.getY() <= y + r + 15 && b.getZ() >= z - r && b.getZ() <= z + r + 15) return true;
        }
        return false;
    }

    /** Chunks claimed around the hut's chunk: a barracks 3 once all its towers are level 4, else 2 (the mod's); others by type. */
    int claimRadius(Hut h) {
        if (h.type != Hut.Type.BARRACKS || h.level == 0) return h.type.claimRadius(h.level);
        return towers(h).stream().anyMatch(t -> t.level < 4) ? 2 : 3;
    }

    /** The Composter's Hut job whose building has this barrel, or null. */
    public dev.minecp.job.Composter barrelOwner(Block b) {
        if (b.getType() != Material.COMPOSTER) return null;
        for (Job j : jobs) if (j instanceof dev.minecp.job.Composter cp && cp.isBarrel(b)) return cp;
        return null;
    }

    /** A barracks' towers. */
    public List<Hut> towers(Hut barracks) {
        return huts.stream().filter(t -> t.barracks == barracks).toList();
    }

    private boolean isHutBlock(Block block) {
        return hutAt(block) != null;
    }

    /** The queued or in-progress upgrade of this hut, or null. */
    public Hut.WorkOrder upgradeOf(Hut hut) {
        for (Builder b : builders()) if (b.work != null && b.work.hut() == hut) return b.work;
        for (Hut.WorkOrder w : workOrders) if (w.hut() == hut) return w;
        return null;
    }

    /**
     * The mod puts construction tape around a building waiting for the builder; we put yellow bars along its footprint
     * at the hut block's floor while the hut is unbuilt or has an upgrade queued or under way. Called once a second.
     */
    public void tape() {
        boolean on = setting(Settings.TAPE);
        for (Hut h : huts) {
            if (!on) { removeTape(h); continue; }
            Hut.WorkOrder up = h.type.isBuilding() ? upgradeOf(h) : null;
            if (up == null && (h.level > 0 || !h.type.isBuilding())) { removeTape(h); continue; }
            int level = up != null ? up.level() : 1;
            if (h.footprintLevel != level) { // the structure is loaded once per level, not every second
                BuildOrder o = h.built(up != null && (up.repair() || up.remove()) ? h.builtStyle : h.style, level); // a repair's is the building as it stands
                if (o == null) continue;
                h.footprint = o.footprint();
                h.footprintLevel = level;
                removeTape(h); // the next level may be bigger
            }
            boolean ok = !h.tape.isEmpty();
            for (var d : h.tape) ok &= d.isValid(); // gone when its chunk unloaded
            var w = h.block.getWorld();
            int[] f = h.footprint; // spawning into an unloaded chunk would load it: wait until the corners are loaded
            if (ok || !w.isChunkLoaded(f[0] >> 4, f[2] >> 4) || !w.isChunkLoaded(f[0] >> 4, f[3] >> 4)
                    || !w.isChunkLoaded(f[1] >> 4, f[2] >> 4)) continue;
            removeTape(h);
            h.tape.addAll(Tape.around(w, f, h.block.getY() + 0.01, true));
        }
    }

    private static void removeTape(Hut h) {
        h.tape.forEach(org.bukkit.entity.Entity::remove);
        h.tape.clear();
    }

    /** Queues the hut's next level for a builder. @return why it can't, or null when queued. */
    public String requestUpgrade(Hut hut, ClaimMap claims) {
        int next = hut.level + 1;
        List<Builder> builders = builders();
        if (builders.isEmpty()) return "Place a Builder's Hut first: builders build every hut.";
        if (hut.level >= hut.type.maxLevel()) return "The " + hut.type.title + " is at the highest level.";
        if (upgradeOf(hut) != null) return "That upgrade is already queued.";
        // The mod's: refused if no builder could ever take it (its hut's level), or none is within 100 blocks.
        if (builders.stream().noneMatch(b -> levelAllows(b, hut, next)))
            return "A builder builds only up to its own hut's level: upgrade a Builder's Hut to level " + next + " first.";
        if (builders.stream().noneMatch(b -> near(b, hut)))
            return "No Builder's Hut is within 100 blocks of the " + hut.type.title + ".";
        if (hut.type == Hut.Type.BARRACKS_TOWER && (hut.barracks == null || next > hut.barracks.level)) // the mod's
            return "Upgrade the Barracks first: its towers go no higher than it.";
        if (!BuildOrder.exists(hut.structure(hut.style, next))) return "Structure " + hut.structure(hut.style, next) + " not found.";
        int[] box = hut.type.isBuilding() ? BuildOrder.footprint(hut.structure(hut.style, next), hut.block, hut.rotation, hut.mirror) : null;
        if (box != null) for (long k : Claims.chunks(box)) { // unclaimed land is fine: the building claims it, as in the mod
            Colony owner = claims.colonyAt(hut.block.getWorld(), Claims.x(k), Claims.z(k));
            if (owner != null && owner != this) return "Level " + next + " of the " + hut.type.title + " would reach into " + owner.name + ".";
        }
        workOrders.add(new Hut.WorkOrder(hut, next));
        milestones.queued(hut.type, next);
        return null;
    }

    /**
     * Queues building the hut's level again as it stands (the mod's requestRepair: a REPAIR work order at its level,
     * the builder placing only what is missing or wrong, in the style it was built in). As the mod's: a built hut with
     * no other work queued, a builder that may build that level, within 100 blocks. @return why it can't, or null when queued.
     */
    public String requestRepair(Hut hut) {
        List<Builder> builders = builders();
        if (builders.isEmpty()) return "Place a Builder's Hut first: builders repair every hut.";
        if (!hut.type.isBuilding() || hut.level == 0) return "Nothing is built there to repair.";
        // a taken-down hut is built again at its level the same way, in the style it stood in (or was placed in, moved)
        if (upgradeOf(hut) != null) return "Cancel its queued work first.";
        if (builders.stream().noneMatch(b -> levelAllows(b, hut, hut.level)))
            return "A builder builds only up to its own hut's level: upgrade a Builder's Hut to level " + hut.level + " first.";
        if (builders.stream().noneMatch(b -> near(b, hut))) return "No Builder's Hut is within 100 blocks of the " + hut.type.title + ".";
        if (!BuildOrder.exists(hut.structure(hut.builtStyle, hut.level))) return "Structure " + hut.structure(hut.builtStyle, hut.level) + " not found.";
        workOrders.add(new Hut.WorkOrder(hut, hut.level));
        return null;
    }

    /**
     * Queues taking the hut's building down (the mod's removal work order): the builder clears what is left of it but
     * the hut block, and the hut stays at its level, taken down. @return why it can't, or null when queued.
     */
    public String requestRemoval(Hut hut) {
        if (builders().isEmpty()) return "Place a Builder's Hut first: builders take buildings down too.";
        if (!hut.type.removable()) return "Break the hut block to remove the " + hut.type.title + ".";
        if (hut.level == 0) return "Nothing is built there: pick it up or break the hut block to remove it.";
        if (hut.deconstructed) return "It is taken down already: pick it up to move it.";
        if (upgradeOf(hut) != null) return "Cancel its queued work first.";
        workOrders.add(new Hut.WorkOrder(hut, hut.level, true));
        return null;
    }

    /**
     * Why {@code hut} can't be picked up (the mod's pickUp: a hut not built yet, or taken down, goes back to the player
     * as its item with its level), or null if it can.
     */
    public String pickUpProblem(Hut hut) {
        if (hut.barracks != null) return "A barracks tower goes with its barracks."; // the mod's: no pickup for a building with a parent
        if (hut.level > 0 && !hut.deconstructed) return "Remove the building first: only a hut not built yet, or taken down, can be picked up.";
        if (upgradeOf(hut) != null) return "Cancel its queued work first.";
        return null;
    }

    /** Gives a hut just placed what its placing chose (Hut.Placing): turn, mirror, version, style, a picked-up hut's level. */
    public void place(Hut hut, Hut.Placing how) {
        hut.place(how);
        if (how.level() > 0) placedTakenDown(hut, how.level());
    }

    /** A picked-up hut placed again: at its level, taken down, to be built there in the style it was placed in (the mod's). */
    private void placedTakenDown(Hut hut, int level) {
        hut.level = Math.min(level, hut.type.maxLevel());
        hut.deconstructed = true;
        hut.builtStyle = hut.style;
        addJob(hut); // as many workers as its level takes
        assignHomes();
        assignJobs();
        claimsChanged();
    }

    public void cancelUpgrade(Hut hut) {
        workOrders.removeIf(w -> w.hut() == hut);
        for (Builder b : builders()) if (b.work != null && b.work.hut() == hut) b.cancel();
    }

    String welcomeBack; // told once a member who gets colony messages is online (the researchers' catch-up); not saved

    /** A message to every online member allowed colony messages (the mod's RECEIVE_MESSAGES). */
    public void tell(String message) {
        for (Player p : Bukkit.getOnlinePlayers())
            if (permissions.has(permissions.rank(p.getUniqueId()), Action.RECEIVE_MESSAGES)) p.sendMessage(message);
    }

    public void tick() {
        reindexWorkers(); // a change made elsewhere is seen from the next tick on
        assignWork();
        if (++colonyTick % COLONY_TICK == 0) {
            if (welcomeBack != null && Bukkit.getOnlinePlayers().stream().anyMatch(p -> permissions.has(permissions.rank(p.getUniqueId()), Action.RECEIVE_MESSAGES))) {
                tell(welcomeBack); // ours: held until someone is there to read it (the mod tells whoever is online as the colony loads)
                welcomeBack = null;
            }
            boolean moving = setting(Settings.MOVE_IN); // off: no new citizens, children or visitors (the mod's MOVE_IN)
            // the mod's: nobody moves in without a town hall
            if (moving && townHall() != null && colonists.size() < startingCitizens && (moveIn -= COLONY_TICK + 60 * townHall().level) <= 0) { // also refills them if they die, as in the mod
                moveIn = 60 * 20;
                moveIn();
            }
            childTick(moving);
            growUp();
            visitors.colonyTick(COLONY_TICK);
            research.colonyTick();
            raids.hireSpies();
            for (Hut h : huts) if (h.post != null) h.post.colonyTick(this);
            // ours: counted each colony tick (the mod counts when a guard is hired)
            milestones.guards((int) jobs.stream().filter(j -> j instanceof dev.minecp.job.Guard && j.worker != null).count());
        }
        long time = world().getTime(); // 0..23999
        routine.clock(time);
        boolean raining = !alwaysWorkInRain && world().hasStorm() && research.effect(Effects.WORK_IN_RAIN) == 0; // research: everyone works in it
        if (colonyTick % 20 == 0) graves.removeIf(g -> g.isLoaded() && !g.decay(20)); // the mod's grave ticks only while loaded
        if (colonyTick % 20 == 0) requests.refresh(); // who fills what each hut is waiting for
        if (colonyTick % 20 == 0) for (Job j : jobs) j.everySecond();
        if (colonyTick % WAYPOINT_CHECK == 0) checkWaypoint();
        if (colonyTick % 20 == 0) for (Hut h : huts) if (h.post != null) h.post.checkFollow(this);
        if (colonyTick % 20 == 0) connections.tick();
        if (colonyTick % 20 == 0) attackers.everySecond();
        if (colonyTick % 20 == 0) visitors.everySecond();
        visitors.tick();
        raids.tick();
        mercenaries.tick();
        sickness.tick();
        double walking = 1 + research.effect(Effects.WALKING);
        boolean vines = research.effect(Effects.VINES) > 0, rails = research.effect(Effects.RAILS) > 0;
        int air = research.effect(Effects.MORE_AIR) > 0 ? 600 : 300; // the mod's Fresh Air
        for (Colonist c : List.copyOf(colonists)) { // a citizen may die during its tick
            Job job = jobOf(c);
            if (colonyTick % 20 == 0) chat(c, job);
            if (job != null && job.away()) { c.despawn(); continue; }
            if (!c.tick()) continue;
            if (job != null && job.arrived(c)) continue;
            c.pace = walking + (job == null ? 0 : job.walkBonus()); // for its next tick's walk; working sets its job's pace below
            c.climbsVines = vines;
            c.ridesRails = rails;
            c.waypoints = waypoints;
            if (colonyTick % 20 == 0) c.maxAir(air);
            if (colonyTick % 20 == 0) { // the mod's gatherXp, every 20 ticks: the jobless take orbs too, but learn nothing from them
                double xp = c.gatherOrbs();
                if (xp > 0 && job != null) job.absorb(c, xp);
                c.pickUpItems(inventorySlots()); // the mod's pickupItems, in the same 20-tick update
            }
            routine.hunger(c, job);
            if (colonyTick % Leisure.UPDATE == 0) leisure.update(c);
            health.heal(c);
            if (c.fleeTicks > 0) c.fleeTicks--;
            boolean afraid = c.afraidChecks >= 0 && (colonyTick % 5 != 0 || health.afraid(c)); // checked every 5 ticks
            if (c.fleeTicks > 0 || afraid) { c.setStatus("Fleeing"); continue; }
            if (c.talkTicks > 0) { c.talkTicks--; continue; } // a player clicked it: it stands still for a moment
            if (c.sentTo != null) { // the walk command (the mod's: within 4 blocks or 3 minutes, then it stands 5 s)
                Location at = c.location();
                if (at.getWorld() == c.sentTo.getWorld() && at.distance(c.sentTo) > 4 && at.getWorld().getGameTime() < c.sentUntil) {
                    // nowhere a route gets closer: the walk ends rather than searching again every tick
                    if (!c.isMoving() && !c.walk(c.sentTo) && !c.approach(c.sentTo, Double.MAX_VALUE)) c.sentUntil = 0;
                    c.setStatus("Sent by a command");
                    continue;
                }
                c.sentTo = null;
                c.talkTicks = 100;
                continue;
            }
            if (sickness.inHospital(c) && sickness.careFor(c, job)) continue; // in a hospital bed: before a raid or the night, as the mod
            boolean hide = raids.raided() && !(job instanceof dev.minecp.job.Guard); // the mod: citizens shelter at home during a raid
            if (hide) c.chat.raise("Help! The colony is being raided. I am running for shelter.", dev.minecp.citizen.Chat.Priority.IMPORTANT, raids::raided);
            if (hide || time > Routine.NIGHT - 2000 && (c.bedtime || routine.shouldGoSleep(c, job, time))) { // from late evening to dawn
                if (!c.bedtime && c.meal != null) { c.meal.abandon(); c.meal = null; }
                c.bedtime = true;
                c.leisureTime = 0; // the mod's setAsleep
                if (job == null || job.leaveWork(c)) routine.goToBed(c);
                if (c.bed() != null && Bukkit.getCurrentTick() % 30 == 0) // the mod's sleeping particle every 30 ticks; ours: a vanilla cloud puff
                    c.location().getWorld().spawnParticle(org.bukkit.Particle.CLOUD, c.location().add(0, 1, 0), 1, 0, 0, 0, 0);
                continue;
            }
            if (c.bedtime) { c.bedtime = false; c.wake(); }
            if ((c.disease != null || sickness.hurt(c, job)) && sickness.careFor(c, job)) { // sick or hurt: before meals and work, as the mod
                if (c.meal != null) { c.meal.abandon(); c.meal = null; } // its food back, out of the restaurant's queue
                continue;
            }
            if (c.meal != null && job != null && !job.interruptible()) { c.meal.abandon(); c.meal = null; } // not now (the mod's canAIBeInterrupted)
            if (c.meal != null) { // eating comes before work
                if (c.mount() != null && ridesToEat(c)) c.keepRiding(); // cavalry ride to the restaurant, getting off near it
                if (c.meal.tick(this, job)) {
                    c.hungerNote = c.meal.why;
                    if (c.meal.why != null) c.foodRetry = Routine.FOOD_RETRY_TICKS;
                    c.meal = null;
                }
                continue;
            }
            if (c.mourning > 0) { // the mod's EntityAIMournCitizen: no work today; near the grave if the undertaker buried them
                c.setStatus("Mourning");
                if (!c.mourns.isEmpty()) c.chat.raise("I'm still processing " + c.mourns.getFirst() + "s death, I can't work today.", dev.minecp.citizen.Chat.Priority.IMPORTANT, () -> c.mourning > 0);
                if (job == null || job.leaveWork(c)) c.wander(mournPlace(c));
                continue;
            }
            if (job != null && raining && !job.worksInRain()) { // the mod's workers stay in out of the rain
                c.setStatus("Rain: off work");
                if (job.leaveWork(c)) leisure.idle(c, routine.homeOf(c).getLocation().toCenterLocation(), colonyTick);
            } else if (job != null && c.leisureTime > 0 && job.interruptible() && !(job instanceof dev.minecp.job.Guard)) { // the mod's: free time, unless busy
                if (job.leaveWork(c)) leisure.idle(c, routine.homeOf(c).getLocation().toCenterLocation(), colonyTick);
            } else if (job != null) {
                c.pace = (walking + job.walkBonus()) * job.pace(); // only while working: an undertaker runs to a grave, not to bed or a meal
                job.tick(c);
            }
            else if (c.child && dev.minecp.job.Teacher.schoolOf(this, c) instanceof dev.minecp.job.Teacher school) school.pupilTick(c); // to school
            else if (!(c.child && play.tick(c))) {
                c.setStatus(c.child ? "Playing" : "Unemployed");
                leisure.idle(c, (c.home != null ? c.home.block : hall()).getLocation().toCenterLocation(), colonyTick);
            }
        }
        leisure.forget(colonyTick);
        if (colonyTick % 1200 == 0) play.forget();
    }

    /**
     * What it has to say to players (the mod's interactions), checked once a second: why its work is stuck (the mod's
     * blocking lines, from the job's note; not a rest, when it is only done for now), and each thing its hut waits on a
     * player for (the mod's player resolver line, "pending" as its async requests). Then its own lines and head icon.
     */
    private void chat(Colonist c, Job job) {
        if (job != null) {
            String note = job.note;
            c.chat.raise(note, Chat.Priority.BLOCKING, () -> note != null && jobOf(c) == job && note.equals(job.note) && !note.equals(job.rest));
            for (Requests.Request r : requests.of(job)) {
                String label = r.label();
                c.chat.raise("It would make my job much easier if I had " + label + ".", Chat.Priority.PENDING,
                        () -> jobOf(c) == job && requests.of(job).stream().anyMatch(o -> o.state == Requests.State.WAITING && o.label().equals(label)));
            }
        }
        if (c.disease != null) { // the mod's EntityAISickTask lines, blocking
            var d = c.disease;
            String cure = c.disease.label + " and need to be cured with " + d.cureLabel() + "!";
            c.chat.raise("I have " + cure + " Please build a Hospital (or give me the items directly).", Chat.Priority.BLOCKING,
                    () -> c.disease == d && sickness.hospital(c) == null);
            c.chat.raise("I'm waiting to be cured of " + cure, Chat.Priority.BLOCKING, () -> c.disease == d && sickness.hospital(c) != null);
        }
        happiness.complain(c);
        c.heard(world().getGameTime());
    }

    private Warehouse warehouse;

    /** The colony's built warehouse (level 1 or higher), or null. */
    public Warehouse warehouse() {
        for (Hut h : huts) if (h.type == Hut.Type.WAREHOUSE && h.level >= 1) {
            if (warehouse == null || warehouse.hut != h) warehouse = new Warehouse(h, this);
            return warehouse;
        }
        return null;
    }

    /**
     * A mounted citizen going to eat stays on its horse until it is within 40 blocks of the restaurant, counted along each
     * axis (the mod's DININGHALL_HORSE_PARKING_RANGE, a Manhattan distance); without a restaurant it gets off where it is.
     */
    private boolean ridesToEat(Colonist c) {
        Cook r = restaurant();
        if (r == null) return false;
        Location at = c.location();
        Block to = r.hut.block;
        return at.getWorld() == to.getWorld()
                && Math.abs(at.getBlockX() - to.getX()) + Math.abs(at.getBlockY() - to.getY()) + Math.abs(at.getBlockZ() - to.getZ()) > HORSE_PARKING;
    }

    private static final int HORSE_PARKING = 40; // DININGHALL_HORSE_PARKING_RANGE

    /** The data packs' diseases were read again: the sick get the new version of theirs (ours: one no pack has any more stays as it was). */
    public void diseasesReloaded() {
        for (Colonist x : colonists)
            if (x.disease != null) x.disease = java.util.Objects.requireNonNullElse(dev.minecp.citizen.Disease.byId(x.disease.id), x.disease);
    }

    /** A built Cook's Hut for hungry citizens: one with a cook first, else any (the mod's searchRestaurant); null if none. */
    public Cook restaurant() {
        Cook unstaffed = null;
        for (Job j : jobs) if (j instanceof Cook cook && cook.hut.level >= 1) {
            if (worker(cook) != null) return cook;
            if (unstaffed == null) unstaffed = cook;
        }
        return unstaffed;
    }

    /** Queues a build without a hut for a builder. @return why it can't, or null when queued. */
    public String queueDecoration(Decoration d) {
        if (builders().isEmpty()) return "Place a Builder's Hut first: builders build it.";
        decorations.add(d);
        return null;
    }

    /** The builder working on this build without a hut, or null. */
    public Builder buildingIt(Decoration d) {
        for (Builder b : builders()) if (d.equals(b.decoration)) return b;
        return null;
    }

    /** Cancels a build without a hut, queued or under way. */
    public void cancelDecoration(Decoration d) {
        decorations.remove(d);
        claimed.remove(d);
        Builder b = buildingIt(d);
        if (b != null) b.cancel();
    }

    /**
     * Hands out queued work (the mod's WorkManager.onColonyTick): hut work first, then builds, oldest first; one a player
     * assigned goes to its builder once that one is free, any other to the first free builder in automatic mode that may take it.
     */
    private void assignWork() {
        claimed.keySet().removeIf(o -> !workOrders.contains(o) && !decorations.contains(o)); // cancelled: not assigned any more
        List<Builder> free = new ArrayList<>();
        for (Builder b : builders()) if (b.order == null && worker(b) != null) free.add(b); // the mod's: a hut with its builder
        if (free.isEmpty()) return;
        List<Object> queue = new ArrayList<>(workOrders);
        queue.addAll(decorations);
        for (Object o : queue) {
            Hut to = claimed.get(o);
            Builder b = null;
            for (Builder f : free) if (to != null ? f.hut == to : !manual(f) && canTake(f, o)) { b = f; break; }
            if (b == null) continue;
            free.remove(b);
            claimed.remove(o);
            if (o instanceof Hut.WorkOrder w) startWorkOrder(b, w);
            else startDecoration(b, (Decoration) o);
            if (free.isEmpty()) return;
        }
    }

    private void startDecoration(Builder b, Decoration d) {
        decorations.remove(d);
        BuildOrder o = BuildOrder.create(d.structure(), d.origin(), d.rotation(), d.mirror(), null);
        if (o == null) { tell("Structure " + d.structure() + " not found; the " + d.name().toLowerCase() + " was skipped."); return; }
        b.start(o, null);
        b.decoration = d;
    }

    private void startWorkOrder(Builder b, Hut.WorkOrder w) {
        workOrders.remove(w);
        BuildOrder o = orderFor(w);
        if (o == null) tell("Structure " + structure(w) + " not found; the " + w.hut().type.title + "'s work was skipped.");
        else b.start(o, w);
    }

    /** What a work order builds (or takes down), or null if its structure is missing. */
    public BuildOrder orderFor(Hut.WorkOrder w) {
        // A hut building is anchored on its hut block, turned as chosen with the build tool (by hand: the block's facing).
        BuildOrder o = BuildOrder.create(structure(w), w.hut().block.getLocation(), w.hut().rotation, w.hut().mirror, w.hut().block);
        return o != null && w.remove() ? o.removal() : o; // the building at that level, as it stands (the builder never touches hut blocks)
    }

    /** An upgrade in the style the hut was placed in; a repair or a removal is of the building as it stands, in the style it was built in. */
    private static String structure(Hut.WorkOrder w) {
        return w.hut().structure(w.repair() || w.remove() ? w.hut().builtStyle : w.hut().style, w.level());
    }

    public void despawn() {
        for (Colonist c : colonists) if (c.meal != null) { c.meal.abandon(); c.meal = null; } // food back in its chest
        jobs.forEach(Job::stow);
        colonists.forEach(Colonist::despawn);
        visitors.despawn();
        raids.despawn();
        mercenaries.despawn();
        huts.forEach(Colony::removeTape);
    }

    public Hut hutByIndex(int i) {
        return i >= 0 && i < huts.size() ? huts.get(i) : null;
    }

    /** The citizen whose body or legs {@code e} is, or null. */
    public Colonist colonistOf(org.bukkit.entity.Entity e) {
        for (Colonist c : colonists) if (c.owns(e)) return c;
        return null;
    }

    /** A named grave of someone it mourns, else the town hall (the mod also stares at other citizens half the time). */
    private Location mournPlace(Colonist c) {
        for (Job j : jobs) if (j instanceof dev.minecp.job.Undertaker u)
            for (String dead : c.mourns) {
                Block grave = u.restingPlace(dead);
                if (grave != null) return grave.getLocation().toCenterLocation();
            }
        return hall().getLocation().toCenterLocation();
    }

    /** The undertaker brought {@code g}'s citizen back: a citizen again where the grave was, mourned no more. */
    public void revive(Grave g) {
        Colonist c = revived(g);
        for (Colonist o : colonists) { // no more mourning for them, today or tomorrow
            int i = o.mourns.indexOf(g.name);
            if (i < 0) continue;
            o.mourns.remove(i);
            if (i < o.mourning) o.mourning--;
        }
        join(c);
        tell(g.name + " was brought back to life by the undertaker!");
        milestones.resurrected();
    }

    /**
     * The grave's citizen as it died, its skills, happiness and the rest kept; as the mod's onResurrect, without its
     * job or home, at full health, and numbered anew. A grave from before graves kept citizens gives a new one.
     */
    private Colonist revived(Grave g) {
        Location at = g.block.getLocation().toCenterLocation();
        if (g.citizen != null) {
            var y = new org.bukkit.configuration.file.YamlConfiguration();
            try {
                y.loadFromString(g.citizen);
                Colonist c = ColonyStore.loadCitizen(y, UUID.randomUUID().toString(), this, at);
                c.home = null;
                c.number = 0;
                c.health = Colonist.MAX_HEALTH;
                return c;
            } catch (org.bukkit.configuration.InvalidConfigurationException e) {
                log.warning(where() + ": " + g.name + "'s grave has an unreadable citizen; bringing back a new one. " + e.getMessage());
            }
        }
        Colonist c = new Colonist(UUID.randomUUID(), g.name, g.skin, at);
        c.skills.roll((int) happiness.overall() * 2);
        return c;
    }

    public Grave graveAt(Block b) {
        for (Grave g : graves) if (g.block.equals(b)) return g;
        return null;
    }
}
