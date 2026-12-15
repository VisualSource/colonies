package dev.minecp.colony;

import dev.minecp.Config;
import dev.minecp.build.BuildOrder;
import dev.minecp.citizen.Colonist;
import dev.minecp.citizen.Skills;

import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.ItemAttributeModifiers;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import com.destroystokyo.paper.entity.ai.VanillaGoal;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.CreatureSpawner;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.block.structure.Mirror;
import org.bukkit.block.structure.StructureRotation;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.AbstractSkeleton;
import org.bukkit.entity.Bogged;
import org.bukkit.entity.Drowned;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Husk;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Skeleton;
import org.bukkit.entity.Stray;
import org.bukkit.entity.Zombie;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.BlockVector;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Raids on a colony (the mod's RaidManager, HordeRaidEvent and its ship raids), with the mod's numbers unless a comment
 * says otherwise. A raid is decided one nightfall ahead and arrives at the next; its size follows the colony's "raid
 * level" (citizens, their skills, building levels and research). From each spawn point a horde comes over land, or, on
 * water, a ship (pirates, norsemen, or a sunken ship of drowned pirates) with spawners on board. Raiders are vanilla mobs
 * in plain armor (see {@link Culture}): a land horde camps by campfires for a while, then they march on the colony's huts
 * and attack citizens and players on the way. Citizens hide at home and guards fight. A boss bar shows how it goes.
 */
public final class Raids {
    private static final int ALERT_RANGE = 75;        // the mod's: the 4 nearest guards this near the hut raiders marched on go there
    private static final int MIN_LEVEL = 75;          // MIN_REQUIRED_RAIDLEVEL
    private static final int BIG_HORDE = 20;          // one spawn point per 20 raiders
    private static final int UPDATE = 500;            // the mod's raid events update on the colony tick
    private static final int DESPAWN_TICKS = 36_000;  // TICKS_TO_DESPAWN: 30 minutes
    private static final int SPAWN_SHIELD = 40;       // the mod's invulTime: ticks a new raider can't be hurt
    private static final int NIGHTS = 3;              // a horde gives up after 3 more nightfalls
    private static final int SIGHT = 16;              // the raiders' target search, ±16 across (ours: ±3 up and down)
    private static final int IGNORE_BIOME = 2;        // IGNORE_BIOME_CHANCE: of 100, a culture regardless of the biome
    private static final int ENV_COOLDOWN = 30;       // ENV_DAMAGE_COOLDOWN: ticks between hits from no living attacker
    private static final double MAX_SCALED = 7, HP_PER_DAMAGE = 0.03; // MAX_SCALED_DAMAGE, HP_PERCENT_PER_DMG
    private static final int THORNS_OVER = 30, THORNS_CHANCE = 5;     // MIN_THORNS_DAMAGE, THORNS_CHANCE
    public static final String TAG = "minecp_raider";
    private static final org.bukkit.HeightMap GROUND = org.bukkit.HeightMap.MOTION_BLOCKING_NO_LEAVES; // ours: raiders and campfires not on treetops

    /** What each kind of raider is in one culture: a vanilla mob, its weapon, the plain armor shown, and the mod's stat changes. */
    record Spec(Class<? extends Mob> mob, Material weapon, Material offhand, Material[] armor, double health,
                java.util.function.DoubleUnaryOperator armorPoints, double damage, Object[] drops) {}

    private static Material[] set(String prefix, int pieces) { // helmet, chestplate, leggings, boots: the first {@code pieces}
        String[] slots = {"_HELMET", "_CHESTPLATE", "_LEGGINGS", "_BOOTS"};
        Material[] out = new Material[pieces];
        for (int i = 0; i < pieces; i++) out[i] = Material.valueOf(prefix + slots[i]);
        return out;
    }

    private static final java.util.function.DoubleUnaryOperator D1 = d -> d; // the mod's armor: the difficulty modifier
    private static final Object TOME = "ancient tome"; // in a drop table: the Enchanter's ancient tome
    // in a drop table: the mod's own raider items (raiderItem)
    private static final Object CHIEF_SWORD = "chief sword", PHARAOH_SCEPTER = "pharaoh scepter", SPEAR = "spear", FIRE_ARROW = "fire arrow",
            SCIMITAR = "iron scimitar";
    /** The mod's two pirate armor sets (its own items), as helmet, chestplate, leggings, boots: ours tagged leather. */
    private static final String[][] PIRATE_SETS = {{"pirate_hat", "pirate_top", "pirate_leggins", "pirate_boots"}, {"pirate_cap", "pirate_chest", "pirate_legs", "pirate_shoes"}};
    private static final Object[] PIRATE_CHIEF_DROPS = {145, PIRATE_SETS[0][0], 5, PIRATE_SETS[0][2], 5, PIRATE_SETS[0][3], 5, PIRATE_SETS[0][1], 5,
            PIRATE_SETS[1][0], 5, PIRATE_SETS[1][2], 5, PIRATE_SETS[1][3], 5, PIRATE_SETS[1][1], 5, SCIMITAR, 25, TOME, 30};

    /**
     * The mod's cultures. Ours: vanilla mobs stand in for its raider models (zombies, frostbites, husks and drowned for melee,
     * skeletons, bogged and strays for archers), with plain armor; the armor is for looks (its own points don't count)
     * and the raider's armor is the mod's number. Drops are the mod's loot tables, with vanilla items for its own and the
     * Enchanter's ancient tome; the Norse chief rolls twice, as in the mod. Drowned pirates have no archers (as the mod's).
     */
    enum Culture {
        BARBARIANS("Barbarians", "barbarian_raid",
                new Spec(Zombie.class, Material.STONE_AXE, null, set("LEATHER", 2), 1, D1, 0,
                        new Object[]{97, Material.DIAMOND_AXE, 1, Material.GOLDEN_AXE, 2, Material.IRON_AXE, 5, Material.STONE_AXE, 6, TOME, 3}),
                new Spec(Skeleton.class, Material.BOW, null, set("LEATHER", 2), 1, D1, 0, new Object[]{95, Material.BOW, 10, TOME, 5}),
                new Spec(Zombie.class, Material.IRON_SWORD, null, set("CHAINMAIL", 4), 1.5, d -> 2 * d, 1, // the mod's chief sword and chainmail
                        new Object[]{121, Material.DIAMOND_SWORD, 5, Material.GOLDEN_SWORD, 5, Material.IRON_SWORD, 10, CHIEF_SWORD, 1, Material.STONE_SWORD, 20, TOME, 30})),
        MUMMIES("Mummies", "egyptian_raid",
                new Spec(Husk.class, null, null, new Material[0], 1, D1, 0, new Object[]{95, TOME, 15}),
                new Spec(Skeleton.class, Material.BOW, null, new Material[0], 1, D1, 0, new Object[]{95, Material.BOW, 10, TOME, 5}),
                new Spec(Skeleton.class, Material.BOW, null, set("GOLDEN", 2), 4.5, d -> 2 * d, 1, // the pharaoh's fire-arrow scepter: a Flame bow
                        new Object[]{113, PHARAOH_SCEPTER, 3, Material.ARROW, 20, FIRE_ARROW, 10, TOME, 30})),
        AMAZONS("Amazons", "amazon_raid",
                new Spec(Zombie.class, Material.STONE_SPEAR, null, set("LEATHER", 2), 1, D1, 0, new Object[]{100, SPEAR, 15, TOME, 5}),
                new Spec(Bogged.class, Material.BOW, null, set("LEATHER", 1), 1, D1, 0, new Object[]{100, Material.BOW, 15, TOME, 5}),
                new Spec(Bogged.class, Material.BOW, null, set("LEATHER", 4), 1.5, d -> 4 * d, 1, new Object[]{190, Material.BOW, 80, TOME, 30})),
        NORSEMEN("Norsemen", "norsemen_raid",
                new Spec(org.bukkit.entity.Frostbite.class, Material.STONE_AXE, Material.SHIELD, set("IRON", 2), 1 / 1.25, d -> 15, 0, // the shieldmaiden: a frostbite, melee like the mod's (no ice balls)
                        new Object[]{95, Material.SHIELD, 10, TOME, 5}),
                new Spec(Stray.class, Material.BOW, null, set("CHAINMAIL", 1), 1 / 1.25, D1, 0, new Object[]{95, Material.BOW, 10, TOME, 5}),
                new Spec(Zombie.class, Material.STONE_AXE, null, set("IRON", 4), 1, d -> 2 * d + 15, 1,
                        new Object[]{125, Material.LEATHER, 15, Material.DIAMOND_AXE, 10, TOME, 50})),
        PIRATES("Pirates", "pirate_raid", // a scimitar each (ours: an iron sword); the captain in a pirate set
                new Spec(Zombie.class, Material.IRON_SWORD, null, new Material[0], 1, D1, 0, new Object[]{90, SCIMITAR, 6, TOME, 4}),
                new Spec(Skeleton.class, Material.BOW, null, new Material[0], 1, D1, 0, new Object[]{95, Material.BOW, 10, TOME, 5}),
                new Spec(Zombie.class, Material.IRON_SWORD, null, set("LEATHER", 4), 1.3, d -> -1, 2, PIRATE_CHIEF_DROPS)), // the mod's armor -1: none
        DROWNED("Drowned Pirates", "drowned_pirate_raid",
                new Spec(Drowned.class, Material.IRON_SWORD, null, new Material[0], 1.5, d -> 0.25, 0, new Object[]{90, SCIMITAR, 6, TOME, 4}),
                null,
                new Spec(Drowned.class, Material.IRON_SWORD, null, set("LEATHER", 4), 2, d -> -1, 0, PIRATE_CHIEF_DROPS));

        final String title, id; // id: the mod's raid event type, for the raid command
        final Spec melee, archer, chief;
        final boolean ships; // asked for by the raid command, it may come by ship (norsemen, pirates, drowned pirates)

        Culture(String title, String id, Spec melee, Spec archer, Spec chief) {
            this.title = title;
            this.id = id;
            this.melee = melee;
            this.archer = archer;
            this.chief = chief;
            this.ships = id.equals("norsemen_raid") || id.contains("pirate");
        }

        /** The mod's swim speed factors (each culture's SWIM_BONUS). */
        double swim() {
            return switch (this) {
                case BARBARIANS -> 2.0;
                case AMAZONS -> 1.9;
                case MUMMIES -> 1.7;
                case DROWNED -> 3.0;
                case NORSEMEN, PIRATES -> 2.3;
            };
        }
    }

    /** The mod's raid ships (ShipSize, its ship raid events): which blueprint, whose crew, how deep the water must be. */
    private enum Ship {
        NORSE("norsemen_ship", Culture.NORSEMEN, 3), SUNK("sunk_ship", Culture.DROWNED, 13), PIRATE("pirate_ship", Culture.PIRATES, 3);

        final String name;
        final Culture crew;
        final int depth; // canPlaceShipAt's neededDepth; the sunken ship's DEPTH_REQ

        Ship(String name, Culture crew, int depth) {
            this.name = name;
            this.crew = crew;
            this.depth = depth;
        }

        /** Its blueprint for so many raiders (ShipSize.getShipForRaiderAmount): small up to 5, medium under 18, else big. */
        String structure(int amount) {
            return Hut.Type.FALLBACK_STYLE + "/decorations/ships/" + (amount <= 5 ? "small_" : amount < 18 ? "medium_" : "big_") + name;
        }

        /** A landing party (ShipSize): normal, archer and boss raiders. */
        static int[] wave(int amount) {
            return amount <= 5 ? new int[]{2, 0, 0} : amount < 18 ? new int[]{1, 1, 1} : new int[]{2, 2, 1};
        }
    }

    private static final int GROUND_LEVELS = 4; // every raid ship's "groundlevel" tag: its keel is 3 below the water's surface
    // the mod's spawners: vanilla's defaults but for the player range (SPAWNER_DISTANCE)
    private static final int SPAWNER_RANGE = 30, SPAWN_COUNT = 4, MAX_NEARBY = 6, SPAWN_SPREAD = 4, MIN_DELAY = 200, MAX_DELAY = 800;

    /** A ship standing where a raid placed it, with its spawners, until it sails off (the mod's AbstractShipRaidEvent). */
    private static final class Docked {
        final Ship kind;
        final int amount;
        final Location target; // on the water's surface, where it was placed
        final org.bukkit.structure.Structure backup; // what stood there before (the mod's terrain backup)
        final Location corner;
        final Map<Block, Spec> spawners = new LinkedHashMap<>(); // a spec of null: the sunken ship's archer spawners, which spawn nothing
        final Map<Block, Integer> delays = new HashMap<>();
        int maxSpawners, deaths;
        Docked(Ship kind, int amount, Location target, org.bukkit.structure.Structure backup, Location corner) {
            this.kind = kind; this.amount = amount; this.target = target; this.backup = backup; this.corner = corner;
        }
    }

    /** One group of raiders from one spawn point (the mod's HordeRaidEvent, or a ship raid event). */
    private static final class Horde {
        final Culture culture;
        final Docked ship; // null for a land horde
        final List<Mob> raiders = new ArrayList<>();
        final Map<Mob, Spec> specs = new HashMap<>();
        final List<Block> campfires = new ArrayList<>();
        int initial, killed, camp; // killed: died, not just unloaded; camp: updates left camping by the fires
        final Location landed; // where it spawned
        final List<Location> waypoints = new ArrayList<>(); // along the spawn path, from the colony's end out (the mod's wayPoints); saved
        final List<Respawn> respawns = new ArrayList<>(); // raiders unloaded or lost to a restart, to come back (the mod's respawns)
        Horde(Culture culture, Docked ship, Location landed) { this.culture = culture; this.ship = ship; this.landed = landed; }
    }

    /** A raider to spawn again, of this kind, where it was last. */
    private record Respawn(Spec spec, Location at) {}

    private static String role(Culture c, Spec s) {
        return s == c.chief ? "chief" : s == c.archer ? "archer" : "melee";
    }

    private static Spec spec(Culture c, String role) {
        return switch (role) {
            case "chief" -> c.chief;
            case "archer" -> c.archer != null ? c.archer : c.melee;
            default -> c.melee;
        };
    }

    /** A raider's stuck handler (the mod's PathingStuckHandler): where it was, its stuck level and timers. Not saved. */
    private static final class Stuck {
        Location last;
        Hut goal;                     // its prevDestination: the global timer runs while this stays the same
        int global;                   // ticks marching on the same goal
        int level = START_LEVEL;      // stuckLevel
        int delay = FIRST_DELAY;      // ticks to its next unstuck action
        int moving;                   // checks in a row it got somewhere (the mod's progressed nodes)
        int pause;                    // ticks it walks off on its own before marching again (the mod's pause ticks)
        BlockFace away = BlockFace.EAST; // the way it walks off next, turning clockwise each time
        Stuck(Location last) { this.last = last; }
    }

    // The mod's PathingStuckHandler numbers, as raiders set it up (AbstractEntityMinecoloniesRaider).
    private static final int START_LEVEL = -5, FIRST_DELAY = 5 * 20, MIN_COMPLETE = 120 * 20, MIN_COMPLETE_DIST = 10,
            TICKS_PER_BLOCK_STUCK = 200, TICKS_PER_BLOCK_WALKED = 7, BREAK_RANGE = 6;
    private static final double AT_GOAL = 3, SKIP_WALK_OFF = 0.20, STUCK_DAMAGE = 0.4;
    private static final BlockFace[] SIDES = {BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST};

    private final Colony colony;
    private final List<Horde> hordes = new ArrayList<>();
    private final List<Docked> docked = new ArrayList<>(); // ships of a raid that ended, until the next nightfall
    private final Map<Mob, Stuck> stuck = new HashMap<>();
    private final Map<Mob, Integer> envHit = new HashMap<>(); // the tick of each raider's last hit from no living attacker
    private BossBar bar;
    private int nightsLeft, lost, startedAt, ticks, picks;
    private double raidModifier; // the difficulty modifier the raiders were made with
    private boolean fewWarned, escaped; // escaped: a horde timed out rather than being beaten

    private enum End { BEATEN, LEFT, DEFEAT }
    private Hut target; // the hut the raiders' picks give, changed after max(6, raiders / 3) picks
    private final Map<Mob, Hut> goals = new HashMap<>();       // the hut each raider marches on
    private final Map<Mob, Integer> goalSince = new HashMap<>(); // and since when
    private final Map<Mob, Integer> roamUntil = new HashMap<>(); // reached its hut: walking about it until then
    private final Map<Mob, Integer> campWalkAt = new HashMap<>(); // camping: its next walk about the fires
    private static final int RETARGET = 4800; // the mod's: a raider picks again every 240 s
    // Saved between raids:
    int nightsSince, raidDifficulty = 7, extraNights;
    public boolean raidTonight; // set by /colonies colony raid tonight too
    private Culture tonightType; // the raid command's type for tonight's raid, else null: by biome
    private int tonightAmount;   // and its amount, else 0: the mod's size
    boolean adaptPending;
    int lastLost, lastMax;
    /** Past raids (the mod's RaidHistory), oldest first. Saved. */
    private final List<Past> history = new ArrayList<>();

    /** One past raid: when (game time), how many raiders, their kinds and where they came from, how many died, citizens lost, difficulty. */
    record Past(long time, int amount, String spawns, int dead, int lost, double difficulty) {
        String save() { return time + ";" + amount + ";" + dead + ";" + lost + ";" + difficulty + ";" + spawns; }
        static Past load(String s) {
            String[] p = s.split(";", 6);
            if (p.length != 6) return null;
            try { return new Past(Long.parseLong(p[0]), Integer.parseInt(p[1]), p[5], Integer.parseInt(p[2]), Integer.parseInt(p[3]), Double.parseDouble(p[4])); }
            catch (NumberFormatException e) { return null; }
        }
    }

    /** The current raid's entry, with so many raiders dead and citizens lost. */
    private void record(int dead, int lost) {
        if (history.isEmpty()) return;
        Past p = history.getLast();
        history.set(history.size() - 1, new Past(p.time, p.amount, p.spawns, dead, lost, p.difficulty));
    }

    Raids(Colony colony) {
        this.colony = colony;
    }

    public boolean underway() {
        return !hordes.isEmpty();
    }

    private static final int PASS_THROUGH_TICKS = 20 * 20; // RaidManager.setPassThroughRaid: 20 s
    private long passingUntil = Long.MIN_VALUE;            // not saved, as the mod's

    /** Its own raid, or another colony's raiders crossing its land in the last 20 s (the mod's isRaided): its citizens hide. */
    public boolean raided() {
        return underway() || colony.world() != null && colony.world().getGameTime() <= passingUntil;
    }

    /** Spies are out (a barracks paid for them this raid): every raider glows (the mod's areSpiesEnabled). Not saved, as the raid. */
    boolean spies;
    private static final int SPIES_GOLD = 5; // BuildingBarracks.SPIES_GOLD_COST

    /**
     * Each colony tick (the mod's BuildingBarracks.onColonyTick): during a raid, the first barracks whose chest holds 5
     * gold ingots pays them for spies; after it, they are called off.
     */
    void hireSpies() {
        if (!underway()) { spies = false; return; }
        if (spies) return;
        ItemStack gold = new ItemStack(Material.GOLD_INGOT);
        for (Hut b : colony.huts) {
            var inv = b.type == Hut.Type.BARRACKS ? colony.storage(b) : null; // its chest and racks, as the mod's building
            if (inv == null || !inv.containsAtLeast(gold, SPIES_GOLD)) continue;
            inv.removeItem(gold.asQuantity(SPIES_GOLD));
            spies = true;
            colony.tell("Spies paid from the Barracks mark every raider."); // ours: the mod says nothing
            return;
        }
    }

    /** Whether a player may hire spies now (the mod's WindowsBarracksSpies: during a raid, not yet hired). */
    public boolean spiesForHire() {
        return underway() && !spies;
    }

    /** A player pays 5 gold ingots from their inventory for spies (the mod's HireSpiesMessage). @return why not, or null. */
    public String hireSpies(Player p) {
        if (!spiesForHire()) return "Spies can be hired only during a raid, once.";
        ItemStack gold = new ItemStack(Material.GOLD_INGOT);
        if (!p.getInventory().containsAtLeast(gold, SPIES_GOLD)) return "Hiring spies takes " + SPIES_GOLD + " gold ingots.";
        p.getInventory().removeItem(gold.asQuantity(SPIES_GOLD));
        spies = true;
        colony.tell("Spies hired by " + p.getName() + " mark every raider.");
        return null;
    }

    // ---- when -----------------------------------------------------------------------------------------------------

    /**
     * Nightfall (the mod's onNightFall): ships of a raid that ended sail off; after a raid the difficulty adapts to how
     * many citizens were lost; a raid on its way counts down its nights; a raid decided last night arrives; else tonight
     * decides about the next.
     */
    void nightfall() {
        if (adaptPending) adapt();
        if (underway()) {
            nightsSince = 0;
            if (--nightsLeft <= 0) { finish(End.LEFT); sailOff(); }
            return;
        }
        sailOff();
        nightsSince++;
        if (raidTonight) { // kept until a raid starts or the colony is found too small for it, as in the mod (RaidSpawnResult.TOO_SMALL)
            if (canRaid() && (level() < MIN_LEVEL || start(false, tonightAmount, tonightType) == null)) { raidTonight = false; tonightType = null; tonightAmount = 0; }
            return;
        }
        var rnd = ThreadLocalRandom.current();
        int average = Config.current.raids().averageNights(), minimum = Config.current.raids().minimumNights();
        if (nightsSince < minimum + extraNights) return;
        raidTonight = nightsSince > average + 2 || average <= minimum || rnd.nextInt(average - minimum) == 0;
    }

    /** More than 15% lost makes the next raids easier and later; under 5% makes them harder (1 to 14). */
    private void adapt() {
        adaptPending = false;
        double lostPct = (double) lastLost / Math.max(1, lastMax);
        if (lostPct > 0.15) {
            raidDifficulty -= (int) (lostPct / 0.15);
            extraNights = Math.max(extraNights, (int) Math.ceil(Config.current.raids().averageNights() * 0.4));
        } else if (lostPct < 0.05) raidDifficulty++;
        raidDifficulty = Math.clamp(raidDifficulty, 1, 14);
    }

    /** Raids on, not peaceful, and the owner or an officer online (the mod's canRaid). */
    private boolean canRaid() {
        if (!Config.current.raids().enabled() || !colony.raidable || colony.world().getDifficulty() == Difficulty.PEACEFUL) return false;
        for (Player p : Bukkit.getOnlinePlayers()) {
            Rank r = colony.permissions.rank(p.getUniqueId());
            if (r == Rank.OWNER || r == Rank.OFFICER) return true;
        }
        return false;
    }

    /**
     * The mod's getColonyRaidLevel: each adult citizen 5 plus its skill levels together / 100, each built hut 5 + level²
     * / 5, each finished research 3, times how full the colony's beds are.
     */
    int level() {
        int l = 0;
        for (Colonist c : colony.colonists) {
            if (c.child) continue;
            int skills = 0;
            for (Skills.Skill s : Skills.Skill.values()) skills += c.skills.level(s);
            l += 5 + skills / 100;
        }
        for (Hut h : colony.huts) if (h.type.isBuilding() && h.level > 0) l += 5 + h.level * h.level / 5;
        l += colony.research.completed() * 3;
        return (int) (l * Math.min(1.0, (double) colony.colonists.size() / colony.capacity()));
    }

    private double modifier() {
        World w = colony.world();
        return (raidDifficulty / 10.0 + 0.2) * (Config.current.raids().difficulty() / 5.0) * (w.getDifficulty().ordinal() / 2.0);
    }

    // ---- start ----------------------------------------------------------------------------------------------------

    /** The mod's raid types the raid command takes. */
    public static List<String> types() {
        return java.util.Arrays.stream(Culture.values()).map(c -> c.id).toList();
    }

    /** The raid command: a raid now, of a type ({@link #types}, null: by biome) and size (0: the mod's). @return why not, or null. */
    public String start(int amount, String type) {
        Culture culture = culture(type);
        if (type != null && culture == null) return "No raid type " + type + ". Try one of " + String.join(", ", types()) + ".";
        return start(true, amount, culture);
    }

    /** The raid command's "tonight": the next nightfall's raid, with its type and size kept until it starts, as the mod's setRaidNextNight. */
    public String raidTonight(int amount, String type) {
        Culture culture = culture(type);
        if (type != null && culture == null) return "No raid type " + type + ". Try one of " + String.join(", ", types()) + ".";
        raidTonight = true;
        tonightType = culture;
        tonightAmount = amount;
        return null;
    }

    private static Culture culture(String type) {
        for (Culture c : Culture.values()) if (c.id.equals(type)) return c;
        return null;
    }

    /**
     * Starts a raid now, of {@code culture} (null: by biome). {@code amount} 0: the mod's size, 1 + level / 60 ×
     * modifier × (1 + 5% per member online) × 0.85 to 1.15, at most the configured maximum + 1 (and at the maximum the
     * raiders are that much stronger: the mod's spawnCountAdjustedDifficulty). @return why not, or null when it started.
     */
    private String start(boolean forced, int amount, Culture culture) {
        if (underway()) return "A raid is already under way.";
        int level = level();
        if (!forced && level < MIN_LEVEL) return "The colony is too small to be raided (raid level " + level + " of " + MIN_LEVEL + ").";
        double d = modifier();
        if (amount <= 0) {
            long members = Bukkit.getOnlinePlayers().stream().filter(p -> colony.permissions.isMember(p.getUniqueId())).count();
            amount = 1 + Math.min(Config.current.raids().maxRaiders(), (int) (level / 60.0 * d * (1 + 0.05 * members) * ThreadLocalRandom.current().nextDouble(0.85, 1.15)));
            if (amount >= Config.current.raids().maxRaiders()) d *= (double) amount / Config.current.raids().maxRaiders();
        }
        amount = Math.min(amount, Config.current.raids().maxRaiders() + 1); // ours: a typed amount is capped too, the mod's own size can be one over
        Location centre = centre();
        if (centre == null) return "None of the colony's buildings are loaded.";
        int points = Math.max(1, amount / BIG_HORDE);
        int each = (int) Math.ceil((double) amount / points); // the mod splits by the points it asked for
        List<Block> spots = new ArrayList<>();
        for (int i = 0; i < points; i++) {
            Block at = spawnPoint(centre, each, culture == null || culture.ships);
            if (at != null) spots.add(at);
        }
        if (spots.isEmpty()) return "No place to spawn raiders was found around the colony.";
        raidModifier = d;
        List<String> where = new ArrayList<>();
        for (Block at : spots) {
            Horde h = horde(at, each, culture, centre, level, d);
            if (h == null) continue; // a sunken ship that didn't fit: the mod's NO_SPAWN_POINT
            hordes.add(h);
            where.add((h.ship != null ? h.ship.kind.name : h.culture.id) + "@" + at.getX() + "," + at.getY() + "," + at.getZ());
        }
        if (hordes.isEmpty()) return "No place to spawn raiders was found around the colony.";
        nightsLeft = NIGHTS;
        nightsSince = 0;
        extraNights = 0;
        startedAt = Bukkit.getCurrentTick();
        lost = 0;
        fewWarned = false;
        escaped = false;
        Horde first = hordes.getFirst();
        Location from = first.landed;
        String dir = makeBar();
        int count = hordes.stream().mapToInt(h -> h.raiders.size()).sum();
        history.add(new Past(from.getWorld().getGameTime(), amount, String.join(" ", where), 0, 0, Math.round(d * 100) / 100.0));
        Colony.log.info(colony.where() + ": raid started, " + count + " " + first.culture.title + (first.ship != null ? " by ship" : "")
                + " from the " + dir.toLowerCase() + " (raid level " + level + ").");
        colony.tell(first.culture.title + (first.ship != null ? "' ship has been" : " have been") + " spotted " + dir.toLowerCase() + " of " + colony.name
                + "! The citizens run for shelter.");
        if (hordes.stream().anyMatch(h -> h.ship == null)) // the illagers' raid horn (ours: the mod plays its own alert); not for ships, as the mod's
            for (Player p : Bukkit.getOnlinePlayers())
                if (p.getWorld().equals(from.getWorld()) && colony.permissions.isMember(p.getUniqueId())) {
                    // within 16 blocks: the horn's sounds.json volume (0.01) times 64 leaves it a 16-block reach, silent at its edge
                    var toward = from.toVector().subtract(p.getLocation().toVector()).normalize().multiply(8);
                    p.playSound(p.getLocation().add(toward), Sound.EVENT_RAID_HORN, SoundCategory.HOSTILE, 64, 1);
                }
        return null;
    }

    /** The raid's boss bar, named for its first horde and where it came from. @return that direction. */
    private String makeBar() {
        Horde first = hordes.getFirst();
        String dir = direction(colony.hall().getLocation(), first.landed);
        bar = BossBar.bossBar(Component.text(first.culture.title + " - " + dir), 1, BossBar.Color.RED, BossBar.Overlay.NOTCHED_10);
        // the mod's screen effects: darkness for mummies and pirates on land and drowned pirates, fog for norsemen and amazons
        if (first.culture == Culture.MUMMIES || first.culture == Culture.DROWNED || first.culture == Culture.PIRATES && first.ship == null)
            bar.addFlag(BossBar.Flag.DARKEN_SCREEN);
        if (first.culture == Culture.NORSEMEN || first.culture == Culture.AMAZONS) bar.addFlag(BossBar.Flag.CREATE_WORLD_FOG);
        return dir;
    }

    /**
     * What comes from one spawn point (the mod's raiderEvent): on water, a drowned raid is likely (deep water, or 1 in
     * 5); then a Norse ship (taiga, or 2 in 100), a sunken ship (ocean), a pirate ship, if the water there takes one;
     * else a horde over land: mummies (desert, or 1 in 100), amazons (jungle, or 1 in 100), norsemen (taiga, or 1 in
     * 100), pirates only when asked for, else barbarians two times in three and norsemen otherwise. Null: none fits.
     */
    private Horde horde(Block at, int amount, Culture forced, Location centre, int level, double d) {
        var rnd = ThreadLocalRandom.current();
        Culture type = forced;
        if (Config.current.raids().skyRaiders() && at.getType().isAir() && at.getRelative(BlockFace.DOWN).getType().isAir()) type = Culture.PIRATES; // the mod's: pirates come by air
        else if ((type == null || type == Culture.DROWNED) && water(at) && water(at.getRelative(BlockFace.DOWN))
                && (water(at.getRelative(BlockFace.UP)) || rnd.nextInt(100) <= 20)) {
            type = Culture.DROWNED;
            for (int i = 0; i < Ship.SUNK.depth && at.getRelative(BlockFace.UP).isLiquid(); i++) at = at.getRelative(BlockFace.UP);
        }
        var path = spawnPath(at);
        StructureRotation rotation = StructureRotation.values()[rnd.nextInt(4)];
        String biome = centre.getWorld().getBiome(centre).getKey().getKey();
        int roll = rnd.nextInt(100);
        Ship ship = null;
        Block placed = null;
        if ((type == null && (biome.contains("taiga") || roll < IGNORE_BIOME) || type == Culture.NORSEMEN) && (placed = fits(Ship.NORSE, at, amount, rotation)) != null) ship = Ship.NORSE;
        else if ((type == null && biome.contains("ocean") || type == Culture.DROWNED) && (placed = fits(Ship.SUNK, at, amount, rotation)) != null) ship = Ship.SUNK;
        else {
            if (type == Culture.DROWNED && forced == null) type = null; // ours: rolled drowned where a sunken ship doesn't fit (the mod loses the spawn point)
            if (type == null || type == Culture.PIRATES) // ours: the other turns too, where the one rolled doesn't fit (the spawn search took any of two)
                for (int turn = 0; turn < 4 && ship == null; turn++) {
                    StructureRotation r = StructureRotation.values()[(rotation.ordinal() + turn) % 4];
                    if ((placed = fits(Ship.PIRATE, at, amount, r)) != null) { ship = Ship.PIRATE; rotation = r; }
                }
        }
        if (ship != null) {
            Horde h = sail(ship, placed, amount, rotation, centre, level, d);
            h.waypoints.addAll(waypoints(path.blocks(), SHIP_WAYPOINTS));
            return h;
        }
        Culture land;
        if (type == null && (biome.contains("desert") || roll == 3) || type == Culture.MUMMIES) land = Culture.MUMMIES;
        else if (type == null && (biome.contains("jungle") || roll == 5) || type == Culture.AMAZONS) land = Culture.AMAZONS;
        else if (type == null && (biome.contains("taiga") || roll == 7) || type == Culture.NORSEMEN) land = Culture.NORSEMEN;
        else if (type == Culture.PIRATES) land = Culture.PIRATES; // the mod's pirate ground raid
        else if (type == null) land = rnd.nextDouble() > 0.33 ? Culture.BARBARIANS : Culture.NORSEMEN;
        else if (type == Culture.BARBARIANS) land = Culture.BARBARIANS;
        else return null;
        Location l;
        if (path.reached()) l = path.blocks().getLast().getLocation().add(0.5, 0, 0.5); // the mod's: the path's end, when it got there
        else {
            Block ground = at.getWorld().getHighestBlockAt(at.getX(), at.getZ(), GROUND);
            if (ground.isLiquid() || ground.getType().isAir()) return null; // ours: no horde in the water, or the void
            l = ground.getRelative(BlockFace.UP).getLocation().add(0.5, 0, 0.5);
        }
        Horde h = new Horde(land, null, l);
        h.waypoints.addAll(waypoints(path.blocks(), HORDE_WAYPOINTS));
        spawn(h, l, amount, level, d);
        camp(h, l, centre);
        return h;
    }

    private static final int HORDE_WAYPOINTS = 20, SHIP_WAYPOINTS = 30; // the mod's WAYPOINT_SPACING, blocks (Manhattan) apart

    /**
     * The mod's createSpawnPath: a path from the built hut nearest the spawn point out toward it (Route.outward), which
     * ends where a raid may spawn (spawnEnd). Empty with no built hut, or none it can start at.
     */
    private dev.minecp.citizen.Route.Outward spawnPath(Block at) {
        Hut from = null;
        double best = Double.MAX_VALUE;
        for (Hut h : colony.huts) {
            if (h.level < 1 || h.block.getWorld() != at.getWorld()) continue;
            double dist = h.block.getLocation().distanceSquared(at.getLocation());
            if (dist < best) { best = dist; from = h; }
        }
        if (from == null) return new dev.minecp.citizen.Route.Outward(List.of(), false);
        Block start = from.block;
        return dev.minecp.citizen.Route.outward(start, at, spawnEnd(start, at));
    }

    /**
     * The mod's isAtDestination for it: 50 blocks or more from where it started, within 50 of the spawn point, a valid
     * spawn point (clear), on ground (not swimming).
     */
    private java.util.function.Predicate<Block> spawnEnd(Block start, Block at) {
        return b -> b.getLocation().distanceSquared(start.getLocation()) >= 50 * 50 && b.getLocation().distanceSquared(at.getLocation()) < 50 * 50
                && !water(b) && !water(b.getRelative(BlockFace.DOWN)) && clear(b.getWorld(), b.getX(), b.getZ());
    }

    /** The mod's createWaypoints: each point of the path more than {@code spacing} (Manhattan) from the last one taken, with air at the feet and head. */
    static List<Location> waypoints(List<Block> path, int spacing) {
        List<Location> out = new ArrayList<>();
        Block last = null;
        for (Block b : path)
            if ((last == null || manhattan(last.getLocation(), b.getLocation()) > spacing) && b.isEmpty() && b.getRelative(BlockFace.UP).isEmpty()) {
                out.add(b.getLocation().add(0.5, 0, 0.5));
                last = b;
            }
        return out;
    }

    /**
     * The mod's chooseWaypointFor: the waypoint nearest the raider and more than 5 from it, or the one found before it
     * when that one is nearer the target; the target itself (null here) when it's no nearer the target than the raider.
     */
    static Location chooseWaypoint(List<Location> waypoints, Location from, Location target) {
        Location closest = target, second = target;
        for (Location wp : waypoints) {
            int d = manhattan(wp, from);
            if (d > 5 && d < manhattan(closest, from)) { second = closest; closest = wp; }
        }
        if (manhattan(second, target) < manhattan(closest, target)) closest = second;
        return closest == target || manhattan(closest, target) >= manhattan(from, target) ? null : closest;
    }

    private static int manhattan(Location a, Location b) {
        return Math.abs(a.getBlockX() - b.getBlockX()) + Math.abs(a.getBlockY() - b.getBlockY()) + Math.abs(a.getBlockZ() - b.getBlockZ());
    }

    /** Water a raider can swim through (the mod's isWater): water, or a waterlogged block that doesn't block movement. */
    private static boolean water(Block b) {
        return b.getType() == Material.WATER || !b.getType().isSolid() && b.getBlockData() instanceof Waterlogged w && w.isWaterlogged();
    }

    private static final Map<String, BlockVector> ANCHORS = new HashMap<>();
    private static final Map<String, int[]> FOOTPRINTS = new HashMap<>(); // by structure and turn: x and z from its anchor, as BuildOrder.footprint

    /** Where the ship's anchor goes so that its keel is 3 below {@code surface}, or null. */
    private static Block anchorFor(String structure, Block surface) {
        BlockVector a = ANCHORS.computeIfAbsent(structure, BuildOrder::anchorOf);
        return a == null ? null : surface.getRelative(0, a.getBlockY() - (GROUND_LEVELS - 1), 0);
    }

    /** The ship's footprint with its anchor at {@code anchor} (minX, maxX + 1, minZ, maxZ + 1), or null; worked out once per ship and turn. */
    private static int[] footprint(String structure, StructureRotation rotation, Block anchor) {
        int[] rel = FOOTPRINTS.computeIfAbsent(structure + "/" + rotation, k -> {
            BuildOrder o = BuildOrder.create(structure, anchor.getLocation(), rotation, false, anchor);
            if (o == null) return null;
            int[] fp = o.footprint();
            return new int[]{fp[0] - anchor.getX(), fp[1] - anchor.getX(), fp[2] - anchor.getZ(), fp[3] - anchor.getZ()};
        });
        return rel == null ? null : new int[]{rel[0] + anchor.getX(), rel[1] + anchor.getX(), rel[2] + anchor.getZ(), rel[3] + anchor.getZ()};
    }

    /**
     * Whether the ship fits on the water at {@code at}, or one lower (the mod's canSpawnShipAt): of its footprint at that
     * height, 85% liquid, ice or water with nothing solid in the 5 blocks above, and liquid for its depth straight down.
     * @return the surface it fits at, or null.
     */
    private Block fits(Ship ship, Block at, int amount, StructureRotation rotation) {
        for (Block surface : List.of(at, at.getRelative(BlockFace.DOWN))) {
            Block anchor = anchorFor(ship.structure(amount), surface);
            int[] fp = anchor == null ? null : footprint(ship.structure(amount), rotation, anchor);
            if (fp == null) return null; // the original style's pack isn't installed
            if (onShip(fp)) continue; // ours: not into a ship already there, whose backup would put the wrong blocks back
            int ok = 0, all = 0;
            for (int x = fp[0]; x < fp[1]; x++) for (int z = fp[2]; z < fp[3]; z++) {
                all++;
                Block b = surface.getWorld().getBlockAt(x, surface.getY(), z);
                if (!(b.isLiquid() || Tag.ICE.isTagged(b.getType()) || water(b) || Config.current.raids().skyRaiders() && b.getType().isAir())) continue;
                boolean open = true;
                for (int up = 1; up <= 5 && open; up++) open = !b.getRelative(0, up, 0).getType().isSolid();
                if (open) ok++;
            }
            if (ok < 0.85 * all) continue;
            boolean deep = true;
            // ours: with sky raiders, open air for the depth too (the mod still asks for liquid, so its air ship never fits)
            for (int i = 0; i < ship.depth && deep; i++) { Block b = surface.getRelative(0, -i, 0); deep = b.isLiquid() || Config.current.raids().skyRaiders() && b.getType().isAir(); }
            if (deep) return surface;
        }
        return null;
    }

    /** Whether footprint {@code fp} (minX, maxX+1, minZ, maxZ+1) overlaps a ship still standing. */
    private boolean onShip(int[] fp) {
        List<Docked> ships = new ArrayList<>(docked);
        for (Horde h : hordes) if (h.ship != null) ships.add(h.ship);
        for (Docked s : ships) {
            int x0 = s.corner.getBlockX(), z0 = s.corner.getBlockZ();
            var size = s.backup.getSize();
            if (fp[0] < x0 + size.getBlockX() && fp[1] > x0 && fp[2] < z0 + size.getBlockZ() && fp[3] > z0) return true;
        }
        return false;
    }

    /**
     * Places the ship (the mod's spawnTemporaryStructure: what stood there is kept, and comes back when it sails off) and
     * turns its tagged gold blocks into spawners (the mod's CreativeRaiderStructureHandler); a first landing party
     * comes at once (ours: the mod's comes on its first update).
     */
    private Horde sail(Ship ship, Block surface, int amount, StructureRotation rotation, Location centre, int level, double d) {
        String structure = ship.structure(amount);
        if (ship == Ship.SUNK) while (surface.isLiquid() && surface.getY() > surface.getWorld().getMinHeight()) surface = surface.getRelative(BlockFace.DOWN); // to the sea floor
        Block anchor = anchorFor(structure, surface);
        BuildOrder o = BuildOrder.create(structure, anchor.getLocation(), rotation, false, anchor);
        int[] fp = o.footprint();
        int y0 = Integer.MAX_VALUE, y1 = Integer.MIN_VALUE;
        for (BuildOrder.Step s : o.steps) { y0 = Math.min(y0, s.block().getY()); y1 = Math.max(y1, s.block().getY()); }
        World w = surface.getWorld();
        Location corner = new Location(w, fp[0], y0, fp[2]);
        var backup = Bukkit.getStructureManager().createStructure();
        backup.fill(corner, new BlockVector(fp[1] - fp[0], y1 - y0 + 1, fp[3] - fp[2]), false);
        o.paste();
        Docked dock = new Docked(ship, amount, surface.getLocation().add(0.5, 1, 0.5), backup, corner);
        keep(dock);
        o.workSpots.forEach((b, tag) -> {
            if (b.getType() != Material.GOLD_BLOCK || !List.of("normal", "archer", "boss").contains(tag)) return;
            // the archer spawners of drowned pirates, who have no archers, spawn nothing, as the mod's
            Spec s = tag.equals("normal") ? ship.crew.melee : tag.equals("archer") ? ship.crew.archer : ship.crew.chief;
            b.setType(Material.SPAWNER);
            if (b.getState() instanceof CreatureSpawner cs) { cs.setRequiredPlayerRange(0); cs.update(); } // ours spawn them (tick), not vanilla
            dock.spawners.put(b, s);
            dock.delays.put(b, 20); // vanilla's first spawn delay
        });
        dock.maxSpawners = dock.spawners.size();
        Horde h = new Horde(ship.crew, dock, dock.target);
        land(h, centre, level, d);
        h.initial = Math.max(1, h.raiders.size());
        return h;
    }

    /** The middle of the colony's loaded built huts, or null. */
    private Location centre() {
        double x = 0, y = 0, z = 0;
        int n = 0;
        World w = colony.world();
        for (Hut h : colony.huts) {
            Block b = h.block;
            if (h.level < 1 || !w.isChunkLoaded(b.getX() >> 4, b.getZ() >> 4)) continue;
            x += b.getX(); y += b.getY(); z += b.getZ(); n++;
        }
        return n == 0 ? null : new Location(w, x / n, y / n, z / n);
    }

    /**
     * The mod's spawn search: a random direction, from the hut farthest out that way, 48 blocks a step (up to 10, only
     * into loaded chunks), each step valid when no other colony owns it and every built hut is 35 + a bonus per level away
     * (guard tower 7, town hall 8, houses and taverns 4, others 2); the third valid step, else the last. Up to 8 directions.
     * On land, the block above the ground; on water, its surface. Ours: water counts only where a pirate ship fits and the
     * raid may come by ship, lava never.
     */
    private Block spawnPoint(Location centre, int amount, boolean ships) {
        var rnd = ThreadLocalRandom.current();
        World w = centre.getWorld();
        for (int attempt = 0; attempt < 8; attempt++) {
            double angle = rnd.nextDouble(Math.PI * 2), dx = Math.cos(angle), dz = Math.sin(angle);
            Hut from = null;
            double best = Double.MAX_VALUE;
            for (Hut h : colony.huts) {
                if (h.level < 1) continue;
                double along = (h.block.getX() - centre.getX()) * dx + (h.block.getZ() - centre.getZ()) * dz;
                if (-along < best) { best = -along; from = h; }
            }
            if (from == null) return null;
            Block found = null;
            int valid = 0;
            for (int step = 1; step <= 10; step++) {
                int x = (int) (from.block.getX() + dx * 48 * step), z = (int) (from.block.getZ() + dz * 48 * step);
                if (!w.isChunkLoaded(x >> 4, z >> 4) || !w.getWorldBorder().isInside(new Location(w, x, 0, z))) break;
                if (!clear(w, x, z)) continue;
                Block floor = w.getHighestBlockAt(x, z, GROUND);
                if (floor.getType().isAir()) { // no ground: the mod's sky raiders, at the colony's height in 2 blocks of air
                    Block air = w.getBlockAt(x, centre.getBlockY(), z);
                    if (!Config.current.raids().skyRaiders() || !air.getType().isAir() || !air.getRelative(BlockFace.UP).getType().isAir()) continue;
                    found = air;
                    if (++valid >= 3) break;
                    continue;
                }
                if (floor.getType() == Material.LAVA) continue;
                if (floor.isLiquid() && (!ships || fits(Ship.PIRATE, floor, amount, StructureRotation.NONE) == null
                        && fits(Ship.PIRATE, floor, amount, StructureRotation.CLOCKWISE_90) == null)) continue;
                found = floor.isLiquid() ? floor : floor.getRelative(BlockFace.UP);
                if (++valid >= 3) break;
            }
            if (found != null) return found;
        }
        return null;
    }

    private boolean clear(World w, int x, int z) {
        Colony owner = colony.claimMap == null ? null : colony.claimMap.colonyAt(w, x >> 4, z >> 4); // the plugin sets it
        if (owner != null && owner != colony) return false;
        for (Hut h : colony.huts) {
            if (h.level < 1) continue;
            int bonus = switch (h.type) {
                case GUARD_TOWER -> 7;
                case TOWN_HALL -> 8;
                case HOUSE, TAVERN -> 4;
                default -> 2;
            };
            if (Math.abs(h.block.getX() - x) + Math.abs(h.block.getZ() - z) < 35 + bonus * h.level) return false;
        }
        return true;
    }

    /** "North", "South-west"...: which way {@code to} lies from {@code from}. */
    private static String direction(Location from, Location to) {
        String[] names = {"East", "South-east", "South", "South-west", "West", "North-west", "North", "North-east"};
        double angle = Math.toDegrees(Math.atan2(to.getZ() - from.getZ(), to.getX() - from.getX())); // +z is south
        return names[Math.floorMod(Math.round(angle / 45), 8)];
    }

    /** A tenth chiefs and three tenths archers (at least one of each), the rest melee, in a 6-wide grid. */
    private void spawn(Horde h, Location at, int n, int level, double d) {
        int chiefs = Math.max(1, (int) (0.1 * n)), archers = Math.max(1, (int) (0.3 * n)), melee = Math.max(0, n - chiefs - archers);
        List<Spec> kinds = new ArrayList<>();
        for (int i = 0; i < chiefs; i++) kinds.add(h.culture.chief);
        for (int i = 0; i < archers; i++) kinds.add(h.culture.archer != null ? h.culture.archer : h.culture.melee);
        for (int i = 0; i < melee; i++) kinds.add(h.culture.melee);
        for (int i = 0; i < kinds.size(); i++) {
            Block floor = at.getWorld().getHighestBlockAt(at.getBlockX() + i % 6 * 2 - 5, at.getBlockZ() + i / 6 * 2, GROUND);
            add(h, kinds.get(i), floor.getRelative(BlockFace.UP).getLocation().add(0.5, 0, 0.5), level, d);
        }
        h.initial = h.raiders.size();
    }

    private void add(Horde h, Spec s, Location at, int level, double d) {
        Mob m = raider(h.culture, s, at, level, d);
        h.raiders.add(m);
        h.specs.put(m, s);
    }

    /** One raider with the mod's stats (RaiderMobUtils.setMobAttributes and each raider's own changes). */
    private static Mob raider(Culture c, Spec s, Location at, int level, double d) {
        Mob raider = at.getWorld().spawn(at, s.mob(), m -> {
            m.addScoreboardTag(TAG);
            m.setInvulnerable(true); // the mod's 2 s after spawning, against suffocating and crowding (tick)
            m.setPersistent(false); // not saved with the world: the raid saves where they are and spawns them again (respawn)
            m.setPersistenceRequired(true); // no natural despawning far from players (the mod: 30 minutes)
            m.setCanPickupItems(false);
            if (m instanceof Zombie z) {
                z.setAdult();
                z.setShouldBurnInDay(false);
                z.setCanBreakDoors(Config.current.raids().breakDoors() && at.getWorld().getDifficulty().ordinal() >= Difficulty.NORMAL.ordinal()); // the mod: Normal and up
            }
            if (m instanceof AbstractSkeleton sk) sk.setShouldBurnInDay(false);
            m.setRemainingAir(m.getMaximumAir());
            set(m, Attribute.MAX_HEALTH, Math.max(10, 10 + 0.025 * level) * d * s.health());
            m.setHealth(m.getAttribute(Attribute.MAX_HEALTH).getValue());
            set(m, Attribute.ATTACK_DAMAGE, 2 + d * Math.min(level / 400, 3) + s.damage());
            set(m, Attribute.ARMOR, Math.max(0, s.armorPoints().applyAsDouble(d)));
            set(m, Attribute.MOVEMENT_SPEED, d >= 2.4 ? 0.30 : 0.25);
            set(m, Attribute.FOLLOW_RANGE, 70);
            EntityEquipment e = m.getEquipment();
            EquipmentSlot[] slots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
            String[] pirate = PIRATE_SETS[ThreadLocalRandom.current().nextInt(2)]; // a captain's set, 1 or 2 at random
            for (int i = 0; i < s.armor().length; i++) { // the mod's barbarian chief wears real chainmail, which adds its armor; the rest is for looks
                ItemStack piece = captain(s) ? raiderItem(s.armor()[i], pirate[i], title(pirate[i])) : new ItemStack(s.armor()[i]);
                e.setItem(slots[i], s == Culture.BARBARIANS.chief ? piece : looks(piece));
            }
            if (s.weapon() != null) {
                ItemStack weapon = weaponOf(s);
                e.setItemInMainHand(weapon.getType() == Material.BOW ? weapon : looks(weapon)); // a bow's damage is its arrows'
            }
            if (s.offhand() != null) e.setItemInOffHand(looks(new ItemStack(s.offhand())));
            for (EquipmentSlot slot : List.of(EquipmentSlot.HAND, EquipmentSlot.OFF_HAND, EquipmentSlot.HEAD, EquipmentSlot.CHEST,
                    EquipmentSlot.LEGS, EquipmentSlot.FEET)) e.setDropChance(slot, 0); // drops: Raids.died
            // shortcut: the mod's navigator multiplies its speed in water; ours maps that factor onto vanilla's water efficiency (2 -> 0.5, 3 -> 1), tune if raiders swim too fast or slow
            set(m, Attribute.WATER_MOVEMENT_EFFICIENCY, Math.min(1, (c.swim() - 1) / 2));
        });
        // its fight is ours (fight): vanilla's attack goals and its own search go; being hit still turns it on the attacker.
        // Named by Paper's constants, so a renamed goal breaks the build; a new one fails the raid fight server test.
        var goals = Bukkit.getMobGoals();
        org.bukkit.entity.Monster r = (org.bukkit.entity.Monster) raider; // every raider kind is a Monster
        goals.removeGoal(r, VanillaGoal.MELEE_ATTACK);
        goals.removeGoal(r, VanillaGoal.RANGED_BOW_ATTACK);
        goals.removeGoal(r, VanillaGoal.NEAREST_ATTACKABLE);
        if (r instanceof Zombie z) { goals.removeGoal(z, VanillaGoal.ZOMBIE_ATTACK); goals.removeGoal(z, VanillaGoal.ZOMBIE_ATTACK_TURTLE_EGG); }
        if (r instanceof org.bukkit.entity.Frostbite f) { // its ice balls and its own melee: the shieldmaiden fights as the others do
            goals.removeGoal(f, VanillaGoal.RANGED_ZOMBIE_RANGED_ATTACK);
            goals.removeGoal(f, VanillaGoal.ZOMBIE_RANGED_ZOMBIE_MELEE_ATTACK);
            goals.removeGoal(f, VanillaGoal.RANGED_ATTACK);
        }
        if (r instanceof Drowned dr) { goals.removeGoal(dr, VanillaGoal.DROWNED_ATTACK); goals.removeGoal(dr, VanillaGoal.DROWNED_TRIDENT_ATTACK); }
        return raider;
    }

    /** Worn or held for looks only: its own armor and damage don't count (the raider's stats are the mod's). */
    private static ItemStack looks(ItemStack item) {
        item.setData(DataComponentTypes.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.itemAttributes().build());
        return item;
    }

    private static void set(LivingEntity e, Attribute a, double value) {
        var attr = e.getAttribute(a);
        if (attr != null) attr.setBaseValue(value);
    }

    /** Campfires, one per 5 raiders, 3 to 7 blocks out; it camps 3 updates, 6 within 100 blocks of the colony's centre. */
    private void camp(Horde h, Location at, Location centre) {
        var rnd = ThreadLocalRandom.current();
        for (int i = 0; i < Math.max(1, h.initial / 5); i++) {
            int dx = rnd.nextInt(3, 8) * (rnd.nextBoolean() ? 1 : -1), dz = rnd.nextInt(3, 8) * (rnd.nextBoolean() ? 1 : -1);
            Block floor = at.getWorld().getHighestBlockAt(at.getBlockX() + dx, at.getBlockZ() + dz, GROUND);
            Block spot = floor.getRelative(BlockFace.UP);
            if (!floor.getType().isSolid() || !spot.isEmpty()) continue;
            spot.setType(Material.CAMPFIRE);
            h.campfires.add(spot);
        }
        h.camp = at.distance(centre) <= 100 ? 6 : 3;
    }

    // ---- ships ----------------------------------------------------------------------------------------------------

    /**
     * A landing party from the ship (the mod's onUpdate: when fewer than two raiders a spawner are about): its ShipSize's
     * normal, archer and boss raiders, ashore toward the colony (ours: the first dry ground on the way, else the deck).
     */
    private void land(Horde h, Location centre, int level, double d) {
        Docked s = h.ship;
        Location at = s.target.clone();
        boolean ashore = false;
        Vector toward = centre.toVector().subtract(at.toVector()).setY(0);
        if (toward.lengthSquared() > 0) {
            toward.normalize();
            for (int i = 4; i <= 200; i += 4) { // ours: up to 200 blocks out, a look every 4
                Location l = s.target.clone().add(toward.clone().multiply(i));
                if (!l.getWorld().isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4)) break;
                Block floor = l.getWorld().getHighestBlockAt(l, GROUND);
                if (floor.isLiquid() || floor.getType() == Material.GOLD_BLOCK || floor.getType() == Material.SPAWNER) continue;
                if (Math.abs(floor.getX() - s.target.getX()) + Math.abs(floor.getZ() - s.target.getZ()) < 24) continue; // ours: still the ship (the big one is 42 long)
                at = floor.getRelative(BlockFace.UP).getLocation().add(0.5, 0, 0.5);
                ashore = true;
                break;
            }
        }
        if (!ashore && !s.spawners.isEmpty()) at = s.spawners.keySet().iterator().next().getRelative(BlockFace.UP).getLocation().add(0.5, 0, 0.5);
        int[] wave = Ship.wave(s.amount);
        Culture c = h.culture;
        int cap = s.spawners.size() * 2 + 10; // the mod's: never more raiders than this
        for (int i = 0; i < wave[0] && h.raiders.size() < cap; i++) add(h, c.melee, at, level, d);
        if (c.archer != null) for (int i = 0; i < wave[1] && h.raiders.size() < cap; i++) add(h, c.archer, at, level, d);
        for (int i = 0; i < wave[2] && h.raiders.size() < cap; i++) add(h, c.chief, at, level, d);
    }

    /**
     * The ship's spawners, as vanilla's with the mod's player range: each, with a player within 30 blocks, spawns up to 4
     * of its raiders within 4 blocks every 10 to 40 s while fewer than 6 of them are near; never more raiders than two a
     * spawner plus 10 (the mod's cap). A spawner broken by a player is gone.
     */
    private void spawners(Horde h) {
        Docked s = h.ship;
        var rnd = ThreadLocalRandom.current();
        int level = level();
        for (var it = s.spawners.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            Block b = e.getKey();
            if (b.getWorld().isChunkLoaded(b.getX() >> 4, b.getZ() >> 4) && b.getType() != Material.SPAWNER) { it.remove(); continue; }
            int delay = s.delays.merge(b, -20, Integer::sum);
            if (delay > 0 || e.getValue() == null) continue;
            Location c = b.getLocation().toCenterLocation();
            if (c.getNearbyPlayers(SPAWNER_RANGE).isEmpty()) continue;
            s.delays.put(b, rnd.nextInt(MIN_DELAY, MAX_DELAY));
            long near = h.raiders.stream().filter(m -> m.getLocation().distanceSquared(c) < 81).count(); // ours: within 9, for vanilla's box around it
            for (int i = 0; i < SPAWN_COUNT && near < MAX_NEARBY && h.raiders.size() < s.spawners.size() * 2 + 10; i++) {
                Block at = b.getRelative(rnd.nextInt(-SPAWN_SPREAD, SPAWN_SPREAD + 1), rnd.nextInt(-1, 2), rnd.nextInt(-SPAWN_SPREAD, SPAWN_SPREAD + 1));
                if (!at.isPassable() || !at.getRelative(BlockFace.UP).isPassable() || at.getRelative(BlockFace.DOWN).isPassable() && !at.isLiquid()) continue;
                add(h, e.getValue(), at.getLocation().add(0.5, 0, 0.5), level, raidModifier);
                near++;
            }
        }
    }

    /** What stood where the ship lies comes back (the mod's loadBackupForEvent): the ship sails off. */
    private void restore(Docked s) {
        for (Block b : s.spawners.keySet()) if (b.getType() == Material.SPAWNER) b.setType(Material.AIR);
        s.backup.place(s.corner, false, StructureRotation.NONE, Mirror.NONE, 0, 1f, new java.util.Random());
        backupFile(s.corner).delete();
    }

    /**
     * The backup of what a ship covers, also on disk (the mod's structure backups): after a crash it is put back when the
     * colony loads. Named for where it goes: plugins/Colonies/ships/(owner)/(world);(x);(y);(z).nbt.
     */
    private java.io.File backupFile(Location corner) {
        java.io.File dir = new java.io.File(org.bukkit.plugin.java.JavaPlugin.getPlugin(dev.minecp.MineCP.class).getDataFolder(), "ships/" + colony.id);
        return new java.io.File(dir, corner.getWorld().getName() + ";" + corner.getBlockX() + ";" + corner.getBlockY() + ";" + corner.getBlockZ() + ".nbt");
    }

    private void keep(Docked s) {
        java.io.File f = backupFile(s.corner);
        try {
            f.getParentFile().mkdirs();
            Bukkit.getStructureManager().saveStructure(f, s.backup);
        } catch (java.io.IOException e) {
            Colony.log.warning(colony.where() + ": couldn't keep what the raid ship covers on disk: " + e.getMessage());
        }
    }

    /** Ships left in the world by a crash sail off: what they cover comes back from the backups on disk. */
    private void restoreLeftovers() {
        java.io.File[] files = new java.io.File(org.bukkit.plugin.java.JavaPlugin.getPlugin(dev.minecp.MineCP.class).getDataFolder(), "ships/" + colony.id).listFiles();
        if (files == null) return;
        for (java.io.File f : files) {
            String[] p = f.getName().replace(".nbt", "").split(";");
            World w = p.length == 4 ? Bukkit.getWorld(p[0]) : null;
            if (w == null) continue;
            try {
                Bukkit.getStructureManager().loadStructure(f).place(new Location(w, Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3])),
                        false, StructureRotation.NONE, Mirror.NONE, 0, 1f, new java.util.Random());
                f.delete();
                Colony.log.info(colony.where() + ": a raid ship left by a crash sailed off.");
            } catch (java.io.IOException | NumberFormatException e) {
                Colony.log.warning(colony.where() + ": couldn't put back what a raid ship covered (" + f.getName() + "): " + e.getMessage());
            }
        }
    }

    /** At nightfall, ships of a raid that ended sail off. */
    private void sailOff() {
        if (docked.isEmpty()) return;
        for (Docked s : docked) restore(s);
        docked.clear();
        colony.tell("The raiders' ship sails off.");
    }

    // ---- during ---------------------------------------------------------------------------------------------------

    /** Every tick from the colony: steering, spawners and the boss bar once a second; camping, landings and glowing every update. */
    void tick() {
        if (hordes.isEmpty()) return;
        ticks++;
        for (Horde h : hordes) for (Mob m : h.raiders) if (m.isMarkedInvulnerable() && m.getTicksLived() >= SPAWN_SHIELD) m.setInvulnerable(false);
        if (ticks % FIGHT_TICKS == 0) for (Horde h : List.copyOf(hordes)) for (Mob m : List.copyOf(h.raiders)) fight(h, m); // copies: a kill can end the raid, clearing these
        if (ticks % UPDATE == 0) {
            Location centre = centre();
            for (Horde h : hordes) {
                respawn(h);
                if (h.camp > 0) h.camp--;
                if (h.ship != null && centre != null && !h.ship.spawners.isEmpty() && h.raiders.size() < h.ship.spawners.size() * 2) land(h, centre, level(), raidModifier);
                // the mod's: under 15% of the horde left; ours: at least the last one, or a horde under 10 never glows and must all die
                boolean glow = spies || (h.ship != null ? h.ship.spawners.isEmpty() : h.raiders.size() < Math.max(2, Math.round(0.15 * h.initial)));
                if (glow) h.raiders.forEach(m -> m.setGlowing(true));
            }
        }
        if (ticks % 20 != 0) return;
        boolean timedOut = Bukkit.getCurrentTick() - startedAt > DESPAWN_TICKS;
        float progress = 0;
        int alive = 0;
        for (Horde h : List.copyOf(hordes)) {
            for (Mob m : List.copyOf(h.raiders)) {
                if (m.isValid() && !m.isDead()) continue;
                h.raiders.remove(m);
                Spec spec = h.specs.remove(m);
                if (!m.isDead() && spec != null) h.respawns.add(new Respawn(spec, m.getLocation())); // unloaded: back later, as the mod's
            }
            if (h.ship != null) spawners(h);
            int standing = h.initial - h.killed; // unloaded raiders still count: walking away isn't a win
            boolean beaten = h.ship != null ? h.ship.spawners.isEmpty() && h.raiders.isEmpty() // the mod's: every spawner and raider gone
                    : standing < Math.floor(0.1 * h.initial) || standing <= 0; // the mod's win: under a tenth left
            if (timedOut || beaten || h.ship == null && h.raiders.isEmpty() && h.respawns.isEmpty()) {
                if (!beaten) escaped = true;
                end(h);
                continue;
            }
            for (Mob m : h.raiders) {
                steer(h, m);
                label(h, m);
                passThrough(m);
            }
            alive += h.raiders.size();
            progress += h.ship != null ? (float) h.ship.spawners.size() / Math.max(1, h.ship.maxSpawners) : (float) (h.raiders.size() + h.respawns.size()) / Math.max(1, h.initial);
        }
        if (hordes.isEmpty()) { finish(escaped ? End.LEFT : End.BEATEN); return; }
        bar.progress(Math.clamp(progress / hordes.size(), 0, 1));
        for (Player p : Bukkit.getOnlinePlayers()) { // shown while in the colony's land
            Location l = p.getLocation();
            if (l.getWorld().equals(colony.world()) && colony.claims().contains(Claims.key(l.getBlockX() >> 4, l.getBlockZ() >> 4)))
                p.showBossBar(bar);
            else p.hideBossBar(bar);
        }
        if (alive <= 5 && !fewWarned && hordes.stream().allMatch(h -> h.ship == null)) {
            fewWarned = true;
            colony.tell("Only " + alive + " raiders left!");
        }
    }

    // A raider's fight (the mod's RaiderMeleeAI, RaiderRangedAI, AttackMoveAI and RaiderConstants):
    private static final int FIGHT_TICKS = 5, MOVE_TICKS = 10;       // AttackMoveAI: tries to attack every 5 ticks, moves every 10
    private static final int MELEE_CHASE = 64, ARCHER_CHASE = 80;     // MAX_MELEE/ARCHER_RAIDER_PERSECUTION_DISTANCE
    private static final int GIVE_UP_UNSEEN = 20 * 60;                // STOP_PERSECUTION_AFTER: a minute out of sight
    private static final int PATH_TRIES = 5;                          // more routes not found than that and it gives up
    private static final double REACH = 2.5, EXTENDED_REACH = 0.4, EXTENDED_REACH_DIFFICULTY = 1.9;
    private static final int MELEE_DELAY = 30;
    private static final double CHASE_SPEED = 1.2, BONUS_SPEED = 1.2, BONUS_SPEED_DIFFICULTY = 2.3;
    private static final double ARCHER_RANGE = 20, ARCHER_SPEED = 1.1, PIERCE_DIFFICULTY = 3;
    private static final int ARCHER_DELAY = 60, FLYER_DELAY = 10, FLYING_CHECKS = 5, FLYER_FIRE_TICKS = 200;
    private static final double FLYER_DAMAGE = 10, AIM_HIGHER = 0.18, INACCURACY = 10;

    /** Each raider's fight: when it last saw its target, when it may attack next, routes tried, checks its target spent flying. */
    private static final class Fight { long seen, next; int paths, flying; LivingEntity target; }
    private final Map<Mob, Fight> fights = new java.util.WeakHashMap<>();

    /**
     * Every 5 ticks, a raider with a target (steer's search, or what hit it) fights it: within reach and in sight it
     * strikes (melee: 2.5 blocks, 2.9 from difficulty 1.9, every 1.5 s) or shoots (20 blocks x the difficulty, at least
     * 40, every 3 s; arrows pierce two from difficulty 3; at something flying for 6 checks it shoots burning arrows of 10
     * every 0.5 s, in range or not); otherwise it closes in, at 1.2 (1.44 from difficulty 2.3; archers 1.1). It gives
     * up a target over 64 blocks off (archers 80), a minute out of sight, or after 6 routes not found.
     */
    private void fight(Horde h, Mob m) {
        LivingEntity t = m.getTarget();
        Spec s = h.specs.get(m);
        if (t == null || s == null) { fights.remove(m); return; }
        boolean archer = s.weapon() == Material.BOW;
        Location at = m.getLocation(), there = t.getLocation();
        if (!t.isValid() || t.isDead() || at.getWorld() != there.getWorld() || at.distance(there) > (archer ? ARCHER_CHASE : MELEE_CHASE)) { giveUp(m); return; }
        Fight f = fights.computeIfAbsent(m, k -> new Fight());
        long now = m.getWorld().getGameTime();
        if (f.target != t) { f.target = t; f.seen = now; f.paths = 0; f.flying = 0; }
        boolean sees = m.hasLineOfSight(t);
        if (sees) f.seen = now;
        else if (now - f.seen > GIVE_UP_UNSEEN) { giveUp(m); return; }
        if (now >= f.next) f.flying = flying(t) ? f.flying + 1 : 0; // the mod counts only on checks off cooldown
        double reach = archer ? ARCHER_RANGE * Math.max(raidModifier, 2) : raidModifier < EXTENDED_REACH_DIFFICULTY ? REACH : REACH + EXTENDED_REACH;
        boolean inReach = at.distance(there) <= reach;
        if (sees && inReach) m.getPathfinder().stopPathfinding();
        if (sees && (inReach || archer && f.flying > FLYING_CHECKS) && now >= f.next) {
            f.paths = 0;
            m.lookAt(t);
            if (archer) shoot(m, t, f.flying > FLYING_CHECKS);
            else {
                m.attack(t);
                m.swingMainHand();
                m.getWorld().playSound(at, Sound.ENTITY_PLAYER_ATTACK_SWEEP, SoundCategory.HOSTILE, 1, 1);
            }
            f.next = now + (!archer ? MELEE_DELAY : f.flying > FLYING_CHECKS ? FLYER_DELAY : ARCHER_DELAY);
            return;
        }
        if (ticks % MOVE_TICKS != 0 || sees && inReach || m.getPathfinder().hasPath()) return;
        // ours: only routes not found count (the mod's count of every route, which lowers threat, would drop a chase that works)
        if (!m.getPathfinder().moveTo(t, archer ? ARCHER_SPEED : raidModifier < BONUS_SPEED_DIFFICULTY ? CHASE_SPEED : CHASE_SPEED * BONUS_SPEED)
                && ++f.paths > PATH_TRIES) giveUp(m);
    }

    private static final int ROAM_TICKS = 20 * 30, ROAM_WALK_TICKS = 80, CAMP_WALK_TICKS = 1000, ABOUT_CAMP = 10; // RaiderWalkAI
    private static final double ROAM_LEAVE = 0.25, ROAM_SPEED = 0.7;

    /**
     * At the hut it marched on, a raider walks about inside the building's bounds for 30 s (the mod's RaiderWalkAI: a
     * new spot every 4 s; once at one, 1 in 4 it leaves early); then it picks the next hut. @return true while roaming.
     */
    private boolean roam(Mob m, Hut goal) {
        Integer until = roamUntil.get(m);
        if (until == null) return false;
        int now = Bukkit.getCurrentTick();
        boolean walkDue = now % ROAM_WALK_TICKS < 20 && !m.getPathfinder().hasPath(); // steer runs every second
        if (now > until || walkDue && ThreadLocalRandom.current().nextDouble() < ROAM_LEAVE) {
            roamUntil.remove(m);
            goals.remove(m);
            return true;
        }
        if (!walkDue) return true;
        int[] box = goal.builtBox;
        var rnd = ThreadLocalRandom.current();
        Block b = goal.block;
        int x = box != null ? rnd.nextInt(box[0], box[1]) : b.getX() + rnd.nextInt(-5, 6), z = box != null ? rnd.nextInt(box[2], box[3]) : b.getZ() + rnd.nextInt(-5, 6);
        m.getPathfinder().moveTo(new Location(b.getWorld(), x + 0.5, b.getY(), z + 0.5), ROAM_SPEED); // shortcut: the hut block's floor only, never upper storeys; pick a floor per spot if raiders should climb
        return true;
    }

    /** Camping: now and then (up to 50 s apart, at random) a raider walks to a spot within 10 blocks of one of its horde's fires (the mod's walkToCampFire). */
    private void campWalk(Horde h, Mob m) {
        int now = Bukkit.getCurrentTick();
        if (h.campfires.isEmpty() || now < campWalkAt.getOrDefault(m, 0)) return;
        var rnd = ThreadLocalRandom.current();
        campWalkAt.put(m, now + rnd.nextInt(CAMP_WALK_TICKS));
        Block fire = h.campfires.get(rnd.nextInt(h.campfires.size()));
        Location spot = ground(fire.getLocation().add(rnd.nextInt(-ABOUT_CAMP, ABOUT_CAMP + 1), 0, rnd.nextInt(-ABOUT_CAMP, ABOUT_CAMP + 1)));
        if (spot != null) m.getPathfinder().moveTo(spot, ROAM_SPEED);
    }

    private void giveUp(Mob m) {
        m.setTarget(null);
        fights.remove(m);
    }

    /** The mod's EntityUtils.isFlying: off the ground, not falling, with air 2 blocks below. */
    private static boolean flying(LivingEntity t) {
        return !t.isOnGround() && t.getFallDistance() <= 0.1 && t.getLocation().getBlock().getRelative(0, -2, 0).isEmpty();
    }

    /** An arrow of the raider's attack damage (a stray's slows and a bogged's poisons, as vanilla's); burning and of 10 at a flyer. */
    private void shoot(Mob m, LivingEntity t, boolean atFlyer) {
        var a = m.launchProjectile(org.bukkit.entity.Arrow.class);
        dev.minecp.job.Guard.aim(a, t, AIM_HIGHER, INACCURACY);
        a.setDamage(m.getAttribute(Attribute.ATTACK_DAMAGE).getValue());
        a.setPickupStatus(org.bukkit.entity.AbstractArrow.PickupStatus.DISALLOWED);
        ItemStack bow = m.getEquipment().getItemInMainHand();
        if (bow.containsEnchantment(Enchantment.FLAME)) a.setFireTicks(100); // the pharaoh's scepter
        if (m instanceof Stray) a.addCustomEffect(new PotionEffect(PotionEffectType.SLOWNESS, 600, 0), true);
        if (m instanceof Bogged) a.addCustomEffect(new PotionEffect(PotionEffectType.POISON, 100, 0), true);
        if (raidModifier > PIERCE_DIFFICULTY) a.setPierceLevel(2);
        if (atFlyer) { a.setFireTicks(FLYER_FIRE_TICKS); a.setDamage(FLYER_DAMAGE); } // the mod's also ignores a player's armor: ours doesn't
        m.swingMainHand();
        m.getWorld().playSound(m.getLocation(), Sound.ENTITY_SKELETON_SHOOT, SoundCategory.HOSTILE, 1, (float) (1 / (ThreadLocalRandom.current().nextDouble() * 0.4 + 0.8)));
    }

    /** A raider on another colony's land has that colony hide (the mod's onEnterChunk; ours checks each second, not on entering a chunk). */
    private void passThrough(Mob m) {
        Location l = m.getLocation();
        Colony other = colony.claimMap == null ? null : colony.claimMap.colonyAt(l.getWorld(), l.getBlockX() >> 4, l.getBlockZ() >> 4);
        if (other != null && other != colony) other.raids.passingUntil = l.getWorld().getGameTime() + PASS_THROUGH_TICKS;
    }

    /** Ours: the culture and health over each raider, telling it from vanilla armored mobs (the mod's raiders have their own models). */
    private static void label(Horde h, Mob m) {
        double max = m.getAttribute(Attribute.MAX_HEALTH).getValue();
        m.customName(Component.text(h.culture.title + " ", NamedTextColor.RED)
                .append(Component.text((int) Math.ceil(m.getHealth()) + "/" + (int) Math.ceil(max) + " \u2764", NamedTextColor.WHITE)));
        m.setCustomNameVisible(true);
    }

    /**
     * Each update, raiders waiting to come back spawn where they were last, else where the horde landed, once that spot is
     * loaded (the mod's: a loaded spot from there toward the colony); until then they wait, up to the raid's 30 minutes.
     */
    private void respawn(Horde h) {
        for (Respawn r : List.copyOf(h.respawns)) {
            Location at = loaded(r.at()) ? r.at() : loaded(h.landed) ? h.landed : null;
            if (at == null) continue;
            Block floor = at.getWorld().getHighestBlockAt(at, GROUND);
            add(h, r.spec(), floor.getRelative(BlockFace.UP).getLocation().add(0.5, 0, 0.5), level(), raidModifier);
            h.respawns.remove(r);
        }
    }

    private static boolean loaded(Location l) {
        return l.getWorld() != null && l.getWorld().isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4);
    }

    /** A horde is done: its raiders and campfires go; its ship stays until the next nightfall, as the mod's. */
    private void end(Horde h) {
        h.raiders.forEach(Entity::remove);
        h.raiders.clear();
        removeCamp(h);
        if (h.ship != null) docked.add(h.ship);
        hordes.remove(h);
    }

    /**
     * A raider without a target looks for a citizen or player within sight; else, done camping, it marches on the shared
     * target hut by its horde's waypoints (chooseWaypoint), in steps of up to 32 blocks (ours: vanilla paths reach about
     * that far). As in the mod, a waypoint over 50 blocks (Manhattan) from the colony's end of the path is walked at 1.8,
     * else 1.1; a horde without waypoints (no path found, or a raid saved before them) heads straight for the hut, at 1.8
     * for a step over 50 from where it landed (ours). A barbarian chief speeds up those around it now and then; one stuck on its march tries
     * its way out (see unstick).
     */
    private void steer(Horde h, Mob m) {
        dev.minecp.citizen.Nms.keepActive(m, 40);
        if (h.specs.get(m) == Culture.BARBARIANS.chief) aura(m);
        LivingEntity t = m.getTarget();
        if (t == null || !t.isValid() || t.isDead()) {
            t = nearestTarget(m);
            if (t != null) m.setTarget(t);
        }
        if (t == null && h.camp > 0) { stuck.remove(m); campWalk(h, m); return; }
        Hut goal = t != null ? null : goal(m);
        if (goal != null && roam(m, goal)) return;
        if (goal != null && breakGate(m)) return;
        if (unstick(m, goal)) return; // walking off on its own for a while
        if (goal == null || m.getPathfinder().hasPath()) return;
        Location at = m.getLocation(), there = goal.block.getLocation().toCenterLocation();
        double dist = at.distance(there);
        if (dist < 5) { roamUntil.put(m, Bukkit.getCurrentTick() + ROAM_TICKS); return; } // reached: it roams the hut a while (roam)
        Location wp = h.waypoints.isEmpty() ? null : chooseWaypoint(h.waypoints, at, there), to = wp != null ? wp : there;
        double toDist = at.distance(to);
        Location step = toDist <= 32 ? to : at.clone().add(to.toVector().subtract(at.toVector()).normalize().multiply(32));
        if (toDist > 32) { Location ground = ground(step); step = ground != null ? ground : to; }
        // the mod's: 1.8 toward a waypoint over 50 from the colony's end of the path, else 1.1; without waypoints (ours), a step over 50 from where it landed
        boolean far = wp != null ? manhattan(wp, h.waypoints.getFirst()) > 50 : h.waypoints.isEmpty() && dist > 32 && manhattan(step, h.landed) > 50;
        m.getPathfinder().moveTo(step, far ? 1.8 : 1.1);
    }

    /**
     * The barbarian chief's aura (the mod's chief sword): with the raid's difficulty modifier over 2, about every 30 s
     * (the mod: every 120 of its steps, each 1 to 20 ticks at random, about 5.6 on average), Speed II for 3 s on every raider within 7 blocks across and
     * 3 up or down that hasn't Speed. Ours: the box is even all round (the mod's grows one way only).
     */
    private void aura(Mob chief) {
        if (raidModifier <= 2.0 || ThreadLocalRandom.current().nextInt(30) != 0) return;
        for (Entity e : chief.getNearbyEntities(7, 3, 7))
            if (e instanceof Mob m && isRaider(m) && !m.hasPotionEffect(PotionEffectType.SPEED))
                m.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 60, 1));
    }

    /**
     * The mod's PathingStuckHandler for raiders, checked once a second (the mod: every 10 ticks): getting nowhere (under a
     * block a second; ours, as vanilla's path isn't the mod's) on its march, each action waits on the one before. First it
     * skips ahead a step on its path (5 tries, 1.5 s apart), then searches again (10 s), then goes up a level a try
     * (2.5 s apart; 1 in 6 drops back 2, not under 1): at level 1, and 1 in 5 tries at any level, it walks 20-40 blocks off
     * in a direction turning each time; at 3-5 it puts ladders up where it stands (half the time) or a leaf bridge under it;
     * at 6-8 it breaks a block in its way (with raids.break-blocks); at 9 comes the complete-stuck action. That also comes
     * once it has marched on the same hut for 2 minutes and 10 s a block of the way left (at least 10 blocks): 40% of its
     * health, and the first blocks toward its goal within 6 broken. Getting somewhere 5 checks running starts it over.
     * Never a hut block, a decoration controller, a container (ours), or what can't be broken. No drops, as the mod's.
     * @return whether it is walking off on its own (its march waits).
     */
    private boolean unstick(Mob m, Hut goal) {
        Stuck st = stuck.computeIfAbsent(m, k -> new Stuck(m.getLocation()));
        Location here = m.getLocation();
        if (goal == null) { stuck.remove(m); return false; } // fighting or camping: the mod's no destination
        if (st.pause > 0) st.pause -= 20;
        if (goal != st.goal) { st.goal = goal; st.global = 0; reset(st); }
        else if ((st.global += 20) > MIN_COMPLETE) {
            int dist = Math.max(MIN_COMPLETE_DIST, Math.abs(goal.block.getX() - here.getBlockX()) + Math.abs(goal.block.getY() - here.getBlockY()) + Math.abs(goal.block.getZ() - here.getBlockZ()));
            if (st.global > TICKS_PER_BLOCK_STUCK * dist) { completeStuck(m, st, goal); return false; }
        }
        if (here.distance(goal.block.getLocation().toCenterLocation()) < AT_GOAL) { st.global = 0; reset(st); return false; }
        st.delay -= 20;
        boolean moved = here.getWorld() == st.last.getWorld() && here.distanceSquared(st.last) >= 1;
        st.last = here;
        if (moved) {
            st.delay = Math.max(st.delay, 100);
            if (++st.moving > 5) reset(st);
            return st.pause > 0;
        }
        st.moving = 0;
        if (st.delay > 0) return st.pause > 0;
        st.delay = 50;
        var rnd = ThreadLocalRandom.current();
        var path = m.getPathfinder().getCurrentPath();
        if (st.level < 0) { // skip ahead a step, hoping the other way gets it loose
            if (path != null && path.getNextPointIndex() < path.getPoints().size() - 1) {
                m.getPathfinder().moveTo(path.getPoints().get(path.getNextPointIndex() + 1), 1.1);
                st.delay = 30;
                st.level++;
            } else st.level = 0;
            return false;
        }
        if (st.level == 0) { // search again
            st.level++;
            st.delay = 200;
            m.getPathfinder().stopPathfinding();
            return false;
        }
        int last = st.level++;
        if (st.level > 1 && rnd.nextInt(6) == 0) st.level = Math.max(1, st.level - 2);
        if (rnd.nextDouble() < SKIP_WALK_OFF || last == 1) { // walk off somewhere else for a while
            int range = 20 + rnd.nextInt(20);
            Location to = here.clone().add(st.away.getDirection().multiply(range));
            st.away = switch (st.away) { case EAST -> BlockFace.SOUTH; case SOUTH -> BlockFace.WEST; case WEST -> BlockFace.NORTH; default -> BlockFace.EAST; };
            Location ground = ground(to);
            if (ground == null) return false; // unloaded (reading it would load the chunk) or no ground near its height: the next try goes another way
            m.getPathfinder().moveTo(ground, 1.0);
            st.pause = range * TICKS_PER_BLOCK_WALKED;
            st.delay = (int) (range * TICKS_PER_BLOCK_WALKED * 1.5);
            return true;
        }
        BlockFace ahead = facing(here, goal);
        Block feet = here.getBlock();
        if (last >= 3 && last <= 5) {
            if (rnd.nextBoolean()) { // raiders place ladders and build leaf bridges
                st.delay = 200;
                Block b = feet;
                while (b.getType() == Material.LADDER) b = b.getRelative(BlockFace.UP);
                for (int i = 0; i < 3; i++) ladder(b.getRelative(0, i, 0));
            } else {
                st.delay = 100;
                BlockFace back = ahead.getOppositeFace();
                for (BlockFace f : SIDES) {
                    if (f == back) continue;
                    for (int i = 1; i <= (f == ahead ? 3 : 1); i++) {
                        Block under = feet.getRelative(BlockFace.DOWN).getRelative(f, i);
                        if (!under.isEmpty()) break;
                        under.setType(Material.ACACIA_LEAVES); // not persistent: it decays later, as the mod's
                    }
                }
            }
        }
        if (last >= 6 && last <= 8 && Config.current.raids().breakBlocks()) {
            st.delay = 200;
            if (breakAhead(feet, ahead) && m.getHealth() >= m.getAttribute(Attribute.MAX_HEALTH).getValue() / 3) m.damage(Math.max(0.5, m.getHealth() / 20));
        }
        if (last == 9) completeStuck(m, st, goal);
        return false;
    }

    /**
     * A spot to stand near {@code at}'s height: the highest one from 8 above to 8 below (not the top of the world, which
     * under the Nether's roof or a cave's is the roof). Null in an unloaded chunk (it isn't loaded to read it) or with none.
     */
    private static Location ground(Location at) {
        if (!at.isChunkLoaded()) return null;
        Block b = at.getBlock();
        for (int dy = 8; dy >= -8; dy--) {
            Block feet = b.getRelative(0, dy, 0);
            if (feet.getRelative(BlockFace.DOWN).getType().isSolid() && feet.isPassable() && feet.getRelative(BlockFace.UP).isPassable())
                return feet.getLocation().add(0.5, 0, 0.5);
        }
        return null;
    }

    /** The mod's resetStuckTimers. */
    private static void reset(Stuck st) {
        st.delay = FIRST_DELAY;
        st.moving = 0;
        st.level = START_LEVEL;
    }

    /** The mod's completeStuckAction for raiders: 40% of its health, and the first blocks toward its goal within 6. */
    private void completeStuck(Mob m, Stuck st, Hut goal) {
        m.damage(m.getAttribute(Attribute.MAX_HEALTH).getValue() * STUCK_DAMAGE);
        Block feet = m.getLocation().getBlock();
        BlockFace ahead = facing(m.getLocation(), goal);
        for (int i = 1; i <= BREAK_RANGE && Config.current.raids().breakBlocks(); i++) {
            Block b = feet.getRelative(ahead, i);
            if (!b.isEmpty() || !b.getRelative(BlockFace.UP).isEmpty()) { breakAhead(feet.getRelative(ahead, i - 1), ahead); break; }
        }
        m.getPathfinder().stopPathfinding();
        st.global = 0;
        reset(st);
    }

    /** The way toward the goal, across. */
    private static BlockFace facing(Location here, Hut goal) {
        Vector toward = goal.block.getLocation().toCenterLocation().toVector().subtract(here.toVector()).setY(0);
        return toward.lengthSquared() == 0 ? BlockFace.NORTH
                : Math.abs(toward.getX()) > Math.abs(toward.getZ()) ? (toward.getX() > 0 ? BlockFace.EAST : BlockFace.WEST) : (toward.getZ() > 0 ? BlockFace.SOUTH : BlockFace.NORTH);
    }

    /**
     * The mod's breakBlocksAhead: the first that isn't air of the block at {@code start}, 3 above it, ahead at head height,
     * and ahead at its feet; broken if it may be. @return whether one was found.
     */
    private boolean breakAhead(Block start, BlockFace ahead) {
        for (Block b : List.of(start, start.getRelative(0, 3, 0), start.getRelative(BlockFace.UP).getRelative(ahead), start.getRelative(ahead))) {
            if (b.isEmpty()) continue;
            if (breakable(b)) b.setType(Material.AIR);
            return true;
        }
        return false;
    }

    /** The mod's tryPlaceLadderAt: a ladder against the first solid side, where it may go (breaking a block only with raids.break-blocks). */
    private void ladder(Block b) {
        if (b.getType() == Material.LADDER || !(b.isEmpty() || b.isReplaceable() || Config.current.raids().breakBlocks() && breakable(b))) return;
        for (BlockFace f : SIDES) {
            org.bukkit.block.data.type.Ladder l = (org.bukkit.block.data.type.Ladder) Material.LADDER.createBlockData();
            l.setFacing(f.getOppositeFace());
            if (b.getRelative(f).getType().isSolid() && l.isSupported(b)) { b.setBlockData(l); return; }
        }
    }

    private boolean breakable(Block b) {
        Material t = b.getType();
        return !t.isAir() && !b.isLiquid() && t.isSolid() && t.getHardness() >= 0 && t != Material.BEDROCK && dev.minecp.Gates.kind(b) == null
                && !(b.getState(false) instanceof org.bukkit.block.Container) && colony.hutAt(b) == null && !dev.minecp.build.DecorationController.is(b);
    }

    private final Map<Mob, Double> breaking = new HashMap<>(); // each raider's progress on the gate before it, in ticks
    private static final int GATE_BREAK = 240; // vanilla's door break time, which the mod's gates keep

    /**
     * A marching raider at a closed gate breaks it (the mod's EntityAIBreakDoor, raidersbreakdoors, Normal and up): the
     * gate's hardness is 1 + each of its blocks' (iron 10, wood 7) together; it gets on with it one tick in max(1,
     * hardness / (1 + raiders within 5 / ((5 + Sturdy Gates) / 2))), and the whole gate goes after 240 such ticks. Each
     * of those ticks, as often, up to the 4 nearest guards within 100 are called to 3 blocks inside it. Ours: a raider
     * within a block of a gate block is at it; once a second it gets on by 20 ticks' worth on average.
     * @return whether it is at a gate (it doesn't walk on meanwhile).
     */
    private boolean breakGate(Mob m) {
        Block feet = m.getLocation().getBlock(), gateBlock = null;
        for (int x = -1; x <= 1 && gateBlock == null; x++) for (int y = 0; y <= 1 && gateBlock == null; y++) for (int z = -1; z <= 1 && gateBlock == null; z++)
            if (dev.minecp.Gates.closed(feet.getRelative(x, y, z))) gateBlock = feet.getRelative(x, y, z);
        if (gateBlock == null) { breaking.remove(m); return false; }
        if (!Config.current.raids().breakDoors() || m.getWorld().getDifficulty().ordinal() < Difficulty.NORMAL.ordinal()) return false;
        m.getPathfinder().stopPathfinding();
        m.lookAt(gateBlock.getLocation().toCenterLocation());
        double hardness = 1 + dev.minecp.Gates.hardness(dev.minecp.Gates.gate(gateBlock));
        long near = m.getNearbyEntities(5, 5, 5).stream().filter(this::isRaider).count() + 1;
        double perNear = (5 + colony.research.effect(dev.minecp.research.Effects.ENHANCED_GATES)) / 2;
        int chance = (int) Math.max(1, hardness / (1 + near / perNear));
        double done = breaking.merge(m, 20.0 / chance, Double::sum);
        m.swingMainHand();
        if (ThreadLocalRandom.current().nextDouble() < 20.0 / chance) { // the guards nearest are called to just inside it
            Location c = centre(), centre = c != null ? c : colony.hall().getLocation();
            Vector in = centre.toVector().subtract(gateBlock.getLocation().toCenterLocation().toVector()).setY(0);
            Location to = gateBlock.getLocation().toCenterLocation().add(in.lengthSquared() > 0 ? in.normalize().multiply(3) : in);
            dev.minecp.job.Guard.alert(colony, to.getBlock(), 100);
        }
        for (Player p : gateBlock.getLocation().getNearbyPlayers(32)) p.sendBlockDamage(gateBlock.getLocation(), (float) Math.min(1, done / GATE_BREAK), m.getEntityId());
        if (done >= GATE_BREAK) {
            for (Player p : gateBlock.getLocation().getNearbyPlayers(32)) p.sendBlockDamage(gateBlock.getLocation(), 0, m.getEntityId());
            gateBlock.getWorld().playSound(gateBlock.getLocation(), Sound.ENTITY_ZOMBIE_BREAK_WOODEN_DOOR, SoundCategory.HOSTILE, 1, 1);
            dev.minecp.Gates.remove(gateBlock);
            breaking.remove(m);
        }
        return true;
    }

    public boolean isRaider(Entity e) {
        for (Horde h : hordes) if (h.raiders.contains(e)) return true;
        return false;
    }

    /** On to another hut: guards are sent to this one (the mod alerts them whenever it picks the next). */
    private void leaveTarget() {
        if (target != null) dev.minecp.job.Guard.alert(colony, target.block, ALERT_RANGE);
        target = null;
    }

    /** The hut a raider marches on: picked when it has none (or that hut is gone) and again every 240 s. */
    private Hut goal(Mob m) {
        Hut g = goals.get(m);
        int now = Bukkit.getCurrentTick();
        if (g == null || !colony.huts.contains(g) || now - goalSince.getOrDefault(m, now) > RETARGET) {
            g = target();
            if (g == null) goals.remove(m); else goals.put(m, g);
            goalSince.put(m, now);
        }
        return g;
    }

    /** A pick (the mod's getRandomBuilding): the same hut for max(6, raiders / 3) picks, then another. */
    private Hut target() {
        int raiders = hordes.stream().mapToInt(h -> h.raiders.size()).sum();
        if (target == null || !colony.huts.contains(target) || ++picks > Math.max(6, raiders / 3)) {
            leaveTarget();
            List<Hut> built = colony.huts.stream().filter(x -> x.level >= 1).toList();
            target = built.isEmpty() ? null : built.get(ThreadLocalRandom.current().nextInt(built.size()));
            picks = 0;
        }
        return target;
    }

    private LivingEntity nearestTarget(Mob m) {
        LivingEntity best = null;
        double bestD = Double.MAX_VALUE;
        for (Entity e : m.getNearbyEntities(SIGHT, 3, SIGHT)) {
            LivingEntity l = null;
            if (e instanceof Player p && p.getGameMode() != GameMode.CREATIVE && p.getGameMode() != GameMode.SPECTATOR) l = p;
            else if (e instanceof org.bukkit.entity.Mannequin && colony.colonistOf(e) != null) l = (LivingEntity) e;
            // the mod's raider_targets tag: villagers, iron golems, mercenaries and citizens
            else if ((e instanceof org.bukkit.entity.Villager || e instanceof org.bukkit.entity.IronGolem || Mercenaries.is(e)) && !((LivingEntity) e).isInvisible()) l = (LivingEntity) e;
            if (l == null || !m.hasLineOfSight(l)) continue;
            double d = l.getLocation().distanceSquared(m.getLocation());
            if (d < bestD) { bestD = d; best = l; }
        }
        return best;
    }

    private static Enchantment bane;

    /** Raider's Bane (the mod's raider_damage_enchant), from the plugin's own data pack; null without it. */
    private static Enchantment bane() {
        if (bane == null) bane = RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT).get(Key.key(dev.minecp.MineCP.NAMESPACE, "raiders_bane"));
        return bane;
    }

    /**
     * A raider is hurt (the mod's AbstractEntityMinecoloniesRaider.hurt). With no living attacker (falling, fire,
     * drowning...): nothing while its horde camps, then at most a hit every 1.5 s, and none that would leave it under
     * 20% to 60% of its health (the difficulty modifier / 10 + 0.2). A living attacker ends its horde's camp; a player's
     * hit over 30 comes back half as thorns 1 time in 5, and up to 7 of a player's damage counts as 3% of the raider's
     * health each (20% more a level of Raider's Bane on the weapon).
     */
    public void hurt(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Mob m)) return;
        Horde h = null;
        for (Horde x : hordes) if (x.specs.containsKey(m)) h = x;
        if (h == null) return;
        Entity attacker = e instanceof EntityDamageByEntityEvent by
                ? (by.getDamager() instanceof Projectile p && p.getShooter() instanceof Entity s ? s : by.getDamager()) : null;
        if (!(attacker instanceof LivingEntity)) {
            if (e.getCause() == EntityDamageEvent.DamageCause.KILL || e.getCause() == EntityDamageEvent.DamageCause.VOID) return; // /kill and the void always do
            int now = Bukkit.getCurrentTick();
            double max = m.getAttribute(Attribute.MAX_HEALTH).getValue();
            if (h.camp > 0 || now - envHit.getOrDefault(m, -ENV_COOLDOWN) < ENV_COOLDOWN
                    || (m.getHealth() - e.getDamage()) / max < Math.min(raidModifier / 10 + 0.2, 0.6)) { e.setCancelled(true); return; }
            envHit.put(m, now);
            return;
        }
        h.camp = 0;
        if (!(attacker instanceof Player p)) return;
        double damage = e.getDamage();
        if (damage > THORNS_OVER && ThreadLocalRandom.current().nextInt(THORNS_CHANCE) == 0)
            p.damage(damage * 0.5, DamageSource.builder(DamageType.THORNS).withCausingEntity(m).withDirectEntity(m).build());
        Enchantment b = bane();
        int level = b == null ? 0 : p.getInventory().getItemInMainHand().getEnchantmentLevel(b);
        double scaled = Math.min(damage, MAX_SCALED);
        e.setDamage(Math.max(damage, damage - scaled + scaled * HP_PER_DAMAGE * m.getAttribute(Attribute.MAX_HEALTH).getValue() * (1 + level / 5.0)));
    }

    /**
     * A raider died: the mod's loot table instead of vanilla's, and 5 experience. Loot-table weapons come undamaged, as
     * the mod's (its tables have no damage function). The pharaoh's arrows come 1 to 16, plus 1 to 32 a Looting level.
     * On a ship raid, every so many deaths (twice its raiders / its spawners) take a spawner with them, as the mod's.
     */
    public void died(org.bukkit.event.entity.EntityDeathEvent e) {
        for (Horde h : hordes) {
            Spec s = h.specs.get(e.getEntity());
            if (s == null) continue;
            h.killed++;
            if (!history.isEmpty()) record(history.getLast().dead() + 1, lost);
            if (h.ship != null && h.ship.maxSpawners > 0 && ++h.ship.deaths > h.ship.amount * 2 / h.ship.maxSpawners && !h.ship.spawners.isEmpty()) {
                Block first = h.ship.spawners.keySet().iterator().next();
                h.ship.spawners.remove(first);
                if (first.getType() == Material.SPAWNER) first.setType(Material.AIR);
                h.ship.deaths = 0;
            }
            e.getDrops().clear();
            e.setDroppedExp(5);
            var rnd = ThreadLocalRandom.current();
            Player killer = e.getEntity().getKiller();
            int looting = killer == null ? 0 : killer.getInventory().getItemInMainHand().getEnchantmentLevel(Enchantment.LOOTING);
            Object[] d = s.drops();
            for (int rolls = s == Culture.NORSEMEN.chief ? 2 : 1; rolls > 0; rolls--) {
                int roll = rnd.nextInt((int) d[0]);
                for (int i = 1; i < d.length; i += 2) {
                    if ((roll -= (int) d[i + 1]) >= 0) continue;
                    ItemStack drop = drop(d[i]);
                    if (drop.getType() == Material.ARROW) drop.setAmount(Math.min(64, rnd.nextInt(1, 17) + looting * rnd.nextInt(1, 33)));
                    e.getDrops().add(drop);
                    break;
                }
            }
            if (killer != null) for (ItemStack m : equipped(s)) // vanilla: only when a player killed it
                if (rnd.nextFloat() - looting * 0.01f < EQUIPMENT_DROP_CHANCE) e.getDrops().add(worn(m));
            return;
        }
    }

    private static final float EQUIPMENT_DROP_CHANCE = 0.085f; // vanilla's for equipment a mob is given; the mod doesn't change it

    /**
     * What the mod equips a raider with, which drops as a vanilla mob's equipment does: the weapon (the chief's sword,
     * the spearman's spear, the pirates' scimitar; not the pharaoh's scepter, which the mod's own loot gives), and the
     * barbarian chief's chainmail. The rest of what ours wear is only for looks and never drops.
     */
    private static List<ItemStack> equipped(Spec s) {
        List<ItemStack> out = new ArrayList<>();
        if (s.weapon() != null && s != Culture.MUMMIES.chief) out.add(weaponOf(s));
        if (s == Culture.BARBARIANS.chief) for (Material m : s.armor()) out.add(new ItemStack(m));
        return out;
    }

    // ---- the mod's raider items: vanilla ones with a tag (the optional resource pack shows the mod's models) -------

    private static final org.bukkit.NamespacedKey RAIDER_ITEM = new org.bukkit.NamespacedKey(dev.minecp.MineCP.NAMESPACE, "raider_item");

    /** A loot table entry as an item: a vanilla item, the ancient tome, or one of the mod's raider items. */
    private static ItemStack drop(Object o) {
        if (o == TOME) return dev.minecp.job.Enchanter.ancientTome();
        if (o == CHIEF_SWORD) return raiderItem(Material.IRON_SWORD, "chief_sword", "Chief Sword");
        if (o == PHARAOH_SCEPTER) return pharaohScepter();
        if (o == SPEAR) return raiderItem(Material.STONE_SPEAR, "spear", "Spear");
        if (o == FIRE_ARROW) return raiderItem(Material.ARROW, "fire_arrow", "Fire Arrow");
        if (o == SCIMITAR) return raiderItem(Material.IRON_SWORD, "iron_scimitar", "Iron Scimitar");
        if (o instanceof String piece) return raiderItem(pirateMaterial(piece), piece, title(piece)); // a piece of pirate armor
        return new ItemStack((Material) o);
    }

    /** A pirate armor piece's stand-in: leather of its slot. */
    private static Material pirateMaterial(String piece) {
        for (String[] set : PIRATE_SETS) for (int i = 0; i < 4; i++) if (set[i].equals(piece)) return Culture.PIRATES.chief.armor()[i];
        return Material.LEATHER_HELMET;
    }

    /** "pirate_leggins" -> "Pirate Leggins". */
    private static String title(String id) {
        StringBuilder out = new StringBuilder();
        for (String w : id.split("_")) out.append(out.isEmpty() ? "" : " ").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        return out.toString();
    }

    /** What a raider holds: the mod's own weapon where it has one (ours: a vanilla item with its model), else the vanilla one. */
    private static ItemStack weaponOf(Spec s) {
        if (s == Culture.BARBARIANS.chief) return drop(CHIEF_SWORD);
        if (s == Culture.MUMMIES.chief) return pharaohScepter();
        if (s == Culture.AMAZONS.melee) return drop(SPEAR);
        if (s == Culture.PIRATES.melee || s == Culture.DROWNED.melee || captain(s)) return drop(SCIMITAR);
        return new ItemStack(s.weapon());
    }

    /** A pirate or drowned pirate captain: a scimitar and a pirate set. */
    private static boolean captain(Spec s) {
        return s == Culture.PIRATES.chief || s == Culture.DROWNED.chief;
    }

    /** The pharaoh's scepter: a bow with Flame (its shots set fire, as the mod's fire-arrow scepter). */
    private static ItemStack pharaohScepter() {
        ItemStack bow = raiderItem(Material.BOW, "pharaoh_scepter", "Pharaoh Scepter");
        bow.addEnchantment(Enchantment.FLAME, 1);
        return bow;
    }

    private static ItemStack raiderItem(Material m, String id, String name) {
        ItemStack item = new ItemStack(m);
        item.editMeta(meta -> {
            meta.itemName(Component.text(name));
            meta.getPersistentDataContainer().set(RAIDER_ITEM, org.bukkit.persistence.PersistentDataType.STRING, id);
        });
        dev.minecp.Items.model(item, id);
        return item;
    }

    /** Whether it is the mod's fire arrow. */
    public static boolean isFireArrow(ItemStack item) {
        return item != null && "fire_arrow".equals(item.getPersistentDataContainer().get(RAIDER_ITEM, org.bukkit.persistence.PersistentDataType.STRING));
    }

    /** A dropped piece of equipment, worn down as vanilla's: max durability less a random 1 to (max - 3) left. */
    private static ItemStack worn(ItemStack item) {
        Material m = item.getType();
        int max = m.getMaxDurability();
        if (max > 0) {
            var rnd = ThreadLocalRandom.current();
            item.setData(DataComponentTypes.DAMAGE, max - rnd.nextInt(1 + rnd.nextInt(Math.max(max - 3, 1))));
        }
        return item;
    }

    /** A citizen died during a raid: a guard counts 1, anyone else 2; over half the colony's beds is a defeat. */
    void lost(boolean guard) {
        if (!underway()) return;
        lost += guard ? 1 : 2;
        if (!history.isEmpty()) record(history.getLast().dead(), lost);
        if ((double) lost / colony.capacity() > 0.5) finish(End.DEFEAT);
    }

    // ---- end ------------------------------------------------------------------------------------------------------

    /**
     * Every horde is beaten, the colony lost, or the raiders left (timed out or gave up after their nights):
     * what is left of them goes and the colony hears how it went. As the mod's onRaidEventFinished, a raid the raiders
     * left ends as a beaten one: the difficulty changes at the next nightfall, and with nobody lost everyone is happier.
     */
    private void finish(End end) {
        Colony.log.info(colony.where() + ": raid ended, " + end.name().toLowerCase() + "; " + lost + " citizens lost.");
        for (Horde h : List.copyOf(hordes)) end(h);
        forgetRaiders();
        if (bar != null) Bukkit.getOnlinePlayers().forEach(p -> p.hideBossBar(bar));
        bar = null;
        target = null;
        lastLost = lost;
        lastMax = colony.capacity();
        adaptPending = true;
        if (end == End.DEFEAT) {
            extraNights = Config.current.raids().averageNights() * 2;
            colony.tell("Defeat! The raiders did what they came for, and will be back another day.");
            return;
        }
        colony.tell(end == End.LEFT ? "The raiders around " + colony.name + " have left." : "The raid on " + colony.name + " is over: the raiders are beaten!");
        if (lost == 0) colony.happiness.defended();
        for (Player p : Bukkit.getOnlinePlayers()) // ours: the mod plays its own victory sound
            if (colony.permissions.isMember(p.getUniqueId())) p.playSound(p, Sound.UI_TOAST_CHALLENGE_COMPLETE, SoundCategory.HOSTILE, 1, 1);
    }

    /** What was kept about each raider goes with the raid (only one raid runs at a time). */
    private void forgetRaiders() {
        stuck.clear();
        envHit.clear();
        goals.clear();
        goalSince.clear();
        breaking.clear();
        roamUntil.clear();
        campWalkAt.clear();
        fights.clear();
    }

    private static void removeCamp(Horde h) {
        for (Block b : h.campfires) if (b.getType() == Material.CAMPFIRE) b.setType(Material.AIR);
        h.campfires.clear();
    }

    /** The plugin stops: raiders and campfires go (the raid was saved first), and ships sail off at once. */
    void despawn() {
        for (Horde h : List.copyOf(hordes)) end(h);
        forgetRaiders();
        for (Docked s : docked) restore(s);
        docked.clear();
        if (bar != null) Bukkit.getOnlinePlayers().forEach(p -> p.hideBossBar(bar));
        bar = null;
    }

    // ---- history (the mod's RaidHistory) --------------------------------------------------------------------------

    /** The last raid as "N hours ago: ...", or null if there was none. */
    public String lastRaid() {
        return history.isEmpty() ? null : describe(history.getLast());
    }

    /**
     * Where the last raid's raiders spawned, seen from {@code from} (the mod's barracks list): quite close (under 50
     * blocks, counted across and along), quite far (under 100) or really far, and which way.
     */
    public List<String> lastSpawns(Location from) {
        List<String> out = new ArrayList<>();
        if (history.isEmpty()) return out;
        for (String s : history.getLast().spawns.split(" ")) {
            String[] kind = s.split("@");
            String[] xyz = kind.length > 1 ? kind[1].split(",") : new String[0];
            if (xyz.length < 3) continue;
            try {
                Location at = new Location(from.getWorld(), Integer.parseInt(xyz[0]), Integer.parseInt(xyz[1]), Integer.parseInt(xyz[2]));
                long d = Math.abs(at.getBlockX() - from.getBlockX()) + Math.abs(at.getBlockZ() - from.getBlockZ());
                out.add((d < 50 ? "Quite close in the " : d < 100 ? "Quite far in the " : "Really far in the ") + direction(from, at));
            } catch (NumberFormatException e) { /* a damaged entry: skipped */ }
        }
        return out;
    }

    /** Every past raid, newest first. */
    public List<String> history() {
        List<String> out = new ArrayList<>();
        for (int i = history.size() - 1; i >= 0; i--) out.add(describe(history.get(i)));
        return out;
    }

    private String describe(Past p) {
        long hours = (colony.world().getGameTime() - p.time) / 72_000; // the mod's: an hour is 72000 ticks
        StringBuilder from = new StringBuilder();
        for (String s : p.spawns.split(" ")) {
            if (s.isEmpty()) continue;
            String[] kind = s.split("@");
            from.append(from.isEmpty() ? "" : ", ").append(kind[0].replace("_raid", "").replace('_', ' ')).append(" at ").append(kind.length > 1 ? kind[1].replace(',', ' ') : "?");
        }
        return hours + " hours ago: " + p.amount + " raiders (" + from + "), " + p.dead + " killed, " + p.lost + " citizen losses, difficulty " + p.difficulty;
    }

    void save(ConfigurationSection s) {
        s.set("nights-since", nightsSince);
        s.set("difficulty", raidDifficulty);
        s.set("extra-nights", extraNights);
        s.set("tonight", raidTonight);
        if (tonightType != null) s.set("tonight-type", tonightType.id);
        if (tonightAmount > 0) s.set("tonight-amount", tonightAmount);
        if (adaptPending) s.set("last-lost", List.of(lastLost, lastMax));
        if (!history.isEmpty()) s.set("history", history.stream().map(Past::save).toList());
        if (underway()) saveRaid(s.createSection("raid"));
    }

    /**
     * The raid under way (the mod saves its raid events and the world its raiders): each horde's kind, landing spot, size,
     * deaths and camping left, and where each raider is, to spawn again on load. Ours: a ship's raiders come back as a
     * horde on land (the ship sails off at shutdown), and campfires don't come back.
     */
    private void saveRaid(ConfigurationSection s) {
        s.set("nights-left", nightsLeft);
        s.set("lost", lost);
        s.set("elapsed", Bukkit.getCurrentTick() - startedAt);
        s.set("modifier", raidModifier);
        s.set("few-warned", fewWarned);
        s.set("spies", spies);
        int i = 0;
        for (Horde h : hordes) {
            var hs = s.createSection("hordes." + i++);
            hs.set("culture", h.culture.id);
            ColonyStore.putLocation(hs, "landed", h.landed);
            List<Respawn> all = new ArrayList<>(h.respawns);
            // unloaded since the last check too: still standing, so it must come back
            for (Mob m : h.raiders) if (!m.isDead()) all.add(new Respawn(h.specs.get(m), m.getLocation()));
            // a ship's initial counts only its first landing; its later ones died or are in all, so this is the size it had
            hs.set("initial", h.ship != null ? h.killed + all.size() : h.initial);
            hs.set("killed", h.killed);
            hs.set("camp", h.camp);
            hs.set("waypoints", h.waypoints.stream().map(l -> l.getBlockX() + " " + l.getBlockY() + " " + l.getBlockZ()).toList());
            int j = 0;
            for (Respawn r : all) {
                hs.set("raiders." + j + ".kind", role(h.culture, r.spec()));
                ColonyStore.putLocation(hs, "raiders." + j++ + ".at", r.at());
            }
        }
    }

    private void loadRaid(ConfigurationSection s) {
        var all = s.getConfigurationSection("hordes");
        if (all == null) return;
        for (String k : all.getKeys(false)) {
            var hs = all.getConfigurationSection(k);
            Culture c = culture(hs.getString("culture"));
            Location landed = ColonyStore.getLocation(hs, "landed");
            if (c == null || landed == null) continue;
            Horde h = new Horde(c, null, landed);
            h.initial = hs.getInt("initial");
            h.killed = hs.getInt("killed");
            h.camp = hs.getInt("camp");
            for (String wp : hs.getStringList("waypoints")) { // none in a save from before 1.4.0: it marches as it did
                String[] xyz = wp.split(" ");
                h.waypoints.add(new Location(landed.getWorld(), Integer.parseInt(xyz[0]) + 0.5, Integer.parseInt(xyz[1]), Integer.parseInt(xyz[2]) + 0.5));
            }
            var rs = hs.getConfigurationSection("raiders");
            if (rs != null) for (String r : rs.getKeys(false)) {
                Location at = ColonyStore.getLocation(rs, r + ".at");
                h.respawns.add(new Respawn(spec(c, rs.getString(r + ".kind", "melee")), at != null ? at : landed));
            }
            hordes.add(h);
        }
        if (hordes.isEmpty()) return;
        nightsLeft = s.getInt("nights-left", NIGHTS);
        lost = s.getInt("lost");
        startedAt = Bukkit.getCurrentTick() - s.getInt("elapsed");
        raidModifier = s.getDouble("modifier", 1);
        fewWarned = s.getBoolean("few-warned");
        spies = s.getBoolean("spies");
        escaped = false;
        makeBar();
    }

    void load(ConfigurationSection s) {
        nightsSince = s.getInt("nights-since");
        raidDifficulty = s.getInt("difficulty", 7);
        extraNights = s.getInt("extra-nights");
        raidTonight = s.getBoolean("tonight");
        tonightType = culture(s.getString("tonight-type"));
        tonightAmount = s.getInt("tonight-amount");
        List<Integer> last = s.getIntegerList("last-lost");
        if (last.size() == 2) { adaptPending = true; lastLost = last.get(0); lastMax = last.get(1); }
        for (String p : s.getStringList("history")) { Past x = Past.load(p); if (x != null) history.add(x); }
        restoreLeftovers();
        if (s.isConfigurationSection("raid")) loadRaid(s.getConfigurationSection("raid"));
    }
}
