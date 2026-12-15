package dev.minecp.citizen;

import dev.minecp.Config;
import dev.minecp.colony.Hut;

import io.papermc.paper.datacomponent.item.ResolvableProfile;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.data.Openable;
import org.bukkit.block.data.type.Door;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Display;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Pose;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.entity.WanderingTrader;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.profile.PlayerTextures.SkinModel;
import org.bukkit.util.BoundingBox;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * A colony citizen: a visible Mannequin body that copies the position of a hidden "legs" mob every tick.
 * The legs mob is moved along our own routes ({@link Route}) by steering its MoveControl ({@link Nms}).
 * Entities are not saved by the world; they are spawned from colony data whenever the chunk is loaded.
 */
public final class Colonist {
    // Ours, not the mod's:
    private static final double WALK_SPEED = 0.45; // multiplier on the legs mob's movement speed
    private static final double TRADER_HEIGHT = 1.95; // vanilla's, which the legs are scaled down from
    private static final double STEP_DISTANCE = 1.6; // blocks walked per footstep sound
    private static final int WANDER_RADIUS = 12;
    private static final int CLIMB_TICKS = 100;     // a ladder climb taking longer than this, plus 10 a block, has failed
    private static final double CLIMB_SPEED = 0.4;  // MoveControl speed on and off ladders
    private static final int ASHORE_TICKS = 40, ASHORE_RANGE = 16; // ours: 2 s in deep water, then set on dry land within 16 blocks
    private static final int STUCK_TICKS = 60; // ours (not checked against the mod): 3 seconds without moving half a block while walking
    private static final BlockFace[] SIDES = {BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST};
    /** Vanilla default skins, shipped with every client, so no resource pack or skin lookups are needed. */
    static final String[] SKINS = {"alex", "ari", "efe", "makena", "noor", "kai", "steve", "sunny", "zuri"};
    private static final int FEMALE_SKINS = 5; // the first five above
    public static final String LEGS_TAG = "minecp_legs";

    /** A skin index: which default character, and wide or slim arms (index >= SKINS.length means slim). */
    static int randomSkin(boolean female) {
        var rnd = ThreadLocalRandom.current();
        int character = female ? rnd.nextInt(FEMALE_SKINS) : rnd.nextInt(FEMALE_SKINS, SKINS.length);
        return character + (rnd.nextBoolean() ? SKINS.length : 0);
    }

    /** A player skin from the config: its textures.minecraft.net hash, arms, and whether it's a woman's. */
    public record Skin(String texture, boolean slim, boolean female) {}
    /** Player skins from config.yml's citizens.skins (none are built in). */
    public static final List<Skin> EXTRA_SKINS = new ArrayList<>();

    /**
     * A new citizen or visitor with a random look: a default character or, as likely each, one of the config's skins.
     * One with a player skin also gets a default skin of the same sex and arms, so female() and the arms still work.
     */
    public static Colonist random(String name, boolean female, Location at) {
        var rnd = ThreadLocalRandom.current();
        List<Skin> extra = EXTRA_SKINS.stream().filter(k -> k.female == female).toList();
        int defaults = female ? FEMALE_SKINS : SKINS.length - FEMALE_SKINS;
        int pick = rnd.nextInt(defaults + extra.size());
        if (pick < defaults) return new Colonist(UUID.randomUUID(), name, randomSkin(female), at);
        Skin k = extra.get(pick - defaults);
        Colonist c = new Colonist(UUID.randomUUID(), name, randomSkin(female) % SKINS.length + (k.slim ? SKINS.length : 0), at);
        c.texture = k.texture;
        return c;
    }

    public final UUID id;
    public final String name;
    public final int skin;
    public String texture; // a config skin's textures.minecraft.net hash (saved), worn instead of the default {@code skin}; or null
    public int number; // its number in commands, kept while it lives (the mod's citizen id); 0 until it joins a colony

    public boolean female() {
        return skin % SKINS.length < FEMALE_SKINS;
    }
    public Hut home; // the house the colonist lives in, or null
    public final Skills skills = new Skills(); // saved with the colony
    public boolean child;   // a child: no job, half size, until it grows up (Colony)
    public int childTime;   // a child's time towards growing up (the mod's aiActiveTime)
    // Happiness (Colony's Happiness), saved: the last foods eaten, and days counted by each time-based factor.
    public final java.util.Deque<Material> diet = new java.util.ArrayDeque<>();
    public int homelessDays, joblessDays, sleeplessDays, hurtDays, griefDays, defendedDays;
    public static final int DIET_SIZE = 10; // the mod's FOOD_QUEUE_SIZE
    // Mourning (the mod's CitizenMournHandler), saved: who died that it mourns, and how many of them (the first) today.
    public final List<Family.Kin> mourns = new ArrayList<>();
    public int mourning;
    public final Family family = new Family(); // saved

    /** Remembers a food it ate: the last {@link #DIET_SIZE} count towards happiness. */
    public void ate(Material food) {
        diet.addLast(food);
        if (diet.size() > DIET_SIZE) diet.removeFirst();
    }

    /** Kinds of food among its last meals (the mod's food diversity). */
    public int dietKinds() {
        return new java.util.HashSet<>(diet).size();
    }

    /** Good food among its last meals (the mod's food quality). */
    public int goodMeals() {
        return (int) diet.stream().filter(Food::good).count();
    }

    /**
     * The mod's food score (getBestFoodForCitizen), lower eaten first: where the food last came among its last meals
     * (-1 if not there), doubled unless it is good food. {@link Integer#MIN_VALUE} for the mod's early picks, taken at
     * once: food not eaten lately that is good, or any once its good meals are over twice what its house asks, and good
     * food once its kinds are over twice its house level.
     */
    int dietScore(Material food) {
        int last = -1, i = 0;
        for (Material m : diet) { if (m == food) last = i; i++; }
        boolean good = Food.good(food);
        int score = good ? last : last * 2, level = homeLevel();
        if (score < 0 && (good || goodMeals() > 2 * Math.max(0, level - 2)) || good && Math.max(1, dietKinds()) > 2 * level)
            return Integer.MIN_VALUE;
        return score;
    }

    /**
     * The mod's getBestFoodForCitizen, with a restaurant to go to: after 10 meals it leaves {@code best}, the food it
     * would eat first, for the restaurant's when that was eaten lately and its kinds are at most its house level, or
     * it isn't good food and its good meals are at most the level − 2. Never for the mod's early picks.
     */
    boolean betterAtRestaurant(Material best) {
        int score = dietScore(best), level = homeLevel();
        if (diet.size() < DIET_SIZE || score == Integer.MIN_VALUE) return false;
        return score >= 0 && Math.max(1, dietKinds()) <= level || !Food.good(best) && goodMeals() <= Math.max(0, level - 2);
    }

    /** The order it picks food in: the least recently eaten first. */
    public java.util.Comparator<ItemStack> foodOrder() {
        return java.util.Comparator.comparingInt(i -> dietScore(i.getType()));
    }

    /** Its inventory, at least {@code size} slots (27, more with research): grown, it keeps what it held. */
    public Inventory inventory(int size) {
        if (inventory == null || inventory.getSize() < size) {
            Inventory bigger = Bukkit.createInventory(null, size, Component.text(name));
            if (inventory != null) {
                inventory.close(); // a player with the old one open would put things where they'd be lost
                bigger.setContents(java.util.Arrays.copyOf(inventory.getContents(), size));
            }
            inventory = bigger;
        }
        return inventory;
    }

    /** Everything in its inventory, which is left empty (closed for anyone looking, so nothing is taken twice). */
    public List<ItemStack> takeInventory() {
        List<ItemStack> out = new ArrayList<>();
        if (inventory == null) return out;
        inventory.close();
        for (ItemStack i : inventory.getContents()) if (i != null && !i.isEmpty()) out.add(i);
        inventory.clear();
        return out;
    }

    /** Its inventory as it is, or null if it never had one. */
    public Inventory inventory() {
        return inventory;
    }

    /**
     * Its saved fields (dev.minecp.colony.Keys), in a colony's save or a grave's copy. With no {@code colony} it keeps no
     * chat and can have no home. Its name, skin and place are also read before, by ColonyStore, to make it.
     */
    public void keys(dev.minecp.colony.Keys io, dev.minecp.colony.Colony colony) {
        boolean reading = io.reading();
        io.string("name", name);
        number = io.integer("number", number, 0); // 0 in saves before numbers: given one on load
        io.integer("skin", skin);
        texture = io.string("texture", texture, null); // none in older saves: a default skin
        if (!reading) dev.minecp.colony.ColonyStore.putLocation(io.section(), "location", location()); // read before, to make it
        io.hut("home", home, h -> home = h);
        saturation = io.decimal("saturation", saturation);
        health = io.decimal("health", health);
        int grown = io.integer("child-time", child ? childTime : -1, -1);
        if (reading && grown >= 0) {
            setChild(true);
            childTime = grown;
        }
        for (String food : io.strings("diet", diet.stream().map(Material::name).toList(), false))
            if (reading && Material.matchMaterial(food) instanceof Material m) ate(m);
        List<Integer> days = io.integers("mood-days", List.of(homelessDays, joblessDays, sleeplessDays, hurtDays, griefDays, defendedDays));
        if (reading && days.size() == 6) {
            homelessDays = days.get(0);
            joblessDays = days.get(1);
            sleeplessDays = days.get(2);
            hurtDays = days.get(3);
            griefDays = days.get(4);
            defendedDays = days.get(5);
        }
        String sick = io.string("disease", disease == null ? null : disease.id, null);
        if (reading && sick != null) disease = Disease.byId(sick); // a disease no data pack has any more: well again, as the mod's
        immunity = io.integer("immunity", immunity);
        sickDays = io.integer("sick-days", sickDays);
        idleDays = io.integer("idle-days", idleDays, 0); // absent before 1.4.0: 0
        List<String> learnt = io.strings("skills", reading ? List.of() : skills.save(), false);
        if (reading) skills.load(learnt);
        List<String> lines = io.strings("chat", reading || colony == null ? List.of() : chat.save(colony.world().getGameTime()), true);
        if (reading) chat.load(lines); // absent before 1.4.0
        int size = io.integer("inventory-size", inventory == null ? 0 : inventory.getSize(), 0);
        if (size > 0) {
            List<String> items = new ArrayList<>();
            if (!reading) for (int i = 0; i < size; i++) {
                ItemStack it = inventory.getItem(i);
                if (it != null && !it.isEmpty()) items.add(i + ":" + java.util.Base64.getEncoder().encodeToString(it.serializeAsBytes()));
            }
            items = io.strings("inventory", items, false);
            if (reading) {
                Inventory inv = inventory(size);
                for (String it : items) {
                    int colon = it.indexOf(':');
                    inv.setItem(Integer.parseInt(it.substring(0, colon)), ItemStack.deserializeBytes(java.util.Base64.getDecoder().decode(it.substring(colon + 1))));
                }
            }
        }
        List<String> mourned = io.strings("mourns", mourns.stream().map(Family.Kin::save).toList(), true);
        if (reading) for (String m : mourned) mourns.add(Family.Kin.load(m));
        if (reading) family.load(io.section());
        else family.save(io.section());
        mourning = io.integer("mourning", mourning, 0);
        if (reading) mourning = Math.min(mourning, mourns.size());
        leisureTime = io.integer("leisure", leisureTime, 0);
        justAte = io.bool("just-ate", justAte, false);
    }

    /** Makes it a child (half size) or grown. */
    public void setChild(boolean child) {
        this.child = child;
        if (body != null) scale(body);
    }

    private void scale(Mannequin m) {
        var a = m.getAttribute(org.bukkit.attribute.Attribute.SCALE);
        if (a != null) a.setBaseValue(child ? 0.5 : 1); // ours: the legs stay full size, so paths need no change
    }
    public double saturation = Food.MAX_SATURATION; // hunger: 0 starving .. 20 full; saved with the colony
    public static final double MAX_HEALTH = 20;      // the mod's BASE_MAX_HEALTH
    public double health = MAX_HEALTH;               // saved with the colony
    public double pace = 1;                          // walking speed multiplier (research, a running undertaker); the colony sets it each tick
    public boolean climbsVines;                      // vines are ladders to it (research); the colony sets it each tick
    public boolean ridesRails;                       // rides minecarts along rails on its routes (research); set the same way
    private static final int MIN_RAILS = 8;          // the mod's minimumRailsToPath default: fewer rails on a route are walked
    private static final double CART_SPEED = 0.4;    // vanilla's top speed on rails, which the cart is pushed to (the mod's push)
    static final String CART_TAG = "minecp_cart";
    private boolean railRoute;                       // this route has enough rails to ride
    private org.bukkit.entity.minecart.RideableMinecart cart; // the one it rides, or null
    public java.util.Collection<Block> waypoints = List.of(); // its colony's waypoints, for long walks; the colony sets it each tick
    public int leisureTime;                          // ticks of free time left (the mod's leisureTime, Leisure); saved
    public long helpCalledAt = Long.MIN_VALUE / 2; // game time it last called the guards for help
    public int hurtTicks;   // ticks since a mob or player last hurt it are still counted down: no healing meanwhile
    public int fleeTicks;   // running away: no work until it runs out
    public int afraidChecks = -1;  // after a hit: checks since it last saw a monster near (the mod's FLEE state); -1: not afraid
    public Location afraidFrom;    // where it was when it started fleeing: it walks back there once safe
    public int healTicks;
    public Meal meal;              // while it is getting something to eat
    public String hungerNote;      // why its last meal failed, for the menus
    public int foodRetry, hungerTicks;
    // Sickness (colony.Sickness): saved with the colony but for the cure under way
    public Disease disease;        // null when well
    public int immunity;           // ticks it can't fall sick again
    public int sickDays;           // nightfalls it has been sick, for happiness
    public int idleDays;           // nightfalls it has been stuck at its job without a tool it needs, for happiness
    public int cureTicks;          // applying its cure (not saved)
    public int interactCooldown;   // after a player's golden apple, poison or food (not saved)
    // the mod's justAte: it had a meal and its saturation hasn't dropped since, so it doesn't go for another. Saved.
    public boolean justAte;
    /** Its own inventory (the mod's citizen inventory), which players open from its menu: cures and gifts. Saved. */
    private Inventory inventory;
    private Location last; // where the colonist is, kept while despawned
    private Mannequin body;
    /** What it has to say to players (the mod's interactions). */
    public final Chat chat = new Chat();
    private Chat.Priority head;                     // what its head icon shows, or null for none (heard())
    private static final double ICON_HEIGHT = 0.9;  // ours: above its name and status line
    private TextDisplay icon;
    private Chat.Priority iconShows;
    private WanderingTrader legs;
    private Location target; // wander destination
    private Block bed;       // head of the bed it is asleep in
    private Block seat;      // the seat it sits on (a stair, or a tagged spot), or null
    private org.bukkit.entity.ItemDisplay chair; // what the body rides while seated (the mod's SittingEntity)
    public boolean bedtime;         // on its way to bed or asleep (the mod keeps a citizen in its sleep state once there)
    private String status = "Unemployed";
    private int wait = 0;
    private Climb climb;            // on a ladder
    private Location approachTo;   // approach(): the target it is closing in on, its best distance so far, and
    private double approachBest;   // how many partial paths since then got it no closer
    private int approachFails;
    // the route being followed, where it is on it, and what it was searched for (to search again).
    private List<Route.Step> route;
    private int routeAt, climbResume = -1;
    private int[] routeTo;
    private Route.Goal routeGoal;
    private Location routeFrom;
    private int routeIdle, replans, deepTicks;
    public final Stats stats = new Stats(); // movement counters for /colonies movement; not saved
    public Location sentTo; // the walk command's target, until it gets there or sentUntil (game time) passes; not saved
    public long sentUntil;

    /** How often moving went wrong, to compare movement systems. */
    public static final class Stats {
        public int teleports, stuck, searches;
        public long searchNanos;
    }
    private double walked = 0;
    private final List<Block> opened = new ArrayList<>(); // doors it opened, to close behind it

    public Colonist(UUID id, String name, int skin, Location at) {
        this.id = id;
        this.name = name;
        this.skin = skin;
        this.last = at.clone();
    }

    public Location location() {
        return last.clone();
    }

    /** The steps it still has to walk, for the trackPath command; empty when it isn't walking a route. */
    public List<Location> path() {
        List<Location> out = new ArrayList<>();
        if (route != null) for (int i = routeAt; i < route.size(); i++) {
            Route.Step s = route.get(i);
            out.add(new Location(last.getWorld(), s.x() + 0.5, s.h(), s.z() + 0.5));
        }
        return out;
    }

    /** One server tick: keeps the entities spawned and the body on the legs, with its head icon. @return false while despawned. */
    public boolean tick() {
        boolean live = step();
        if (live) headIcon();
        return live;
    }

    /**
     * The mod's interaction icon over its head (RenderBipedCitizen, CitizenDataView.getStatusIcon): none while nothing is
     * to be said, red for a blocking or important line, else yellow. Ours: a "!" text display stands in for its pictures.
     */
    private void headIcon() {
        if (head == null) {
            if (icon != null) { icon.remove(); icon = null; }
            return;
        }
        if (icon == null || !icon.isValid()) {
            icon = body.getWorld().spawn(body.getLocation(), TextDisplay.class, d -> {
                d.setPersistent(false);
                d.setBillboard(Display.Billboard.CENTER);
                d.setBackgroundColor(org.bukkit.Color.fromARGB(0, 0, 0, 0));
                d.setShadowed(true);
                d.setTransformation(new org.bukkit.util.Transformation(new org.joml.Vector3f(0, (float) ICON_HEIGHT, 0),
                        new org.joml.AxisAngle4f(), new org.joml.Vector3f(1, 1, 1), new org.joml.AxisAngle4f()));
            });
            iconShows = null;
        }
        if (!body.getPassengers().contains(icon)) body.addPassenger(icon); // it rides the body: the client keeps it over its head (respawns drop it)
        if (head != iconShows) {
            iconShows = head;
            boolean red = head.compareTo(Chat.Priority.IMPORTANT) >= 0;
            icon.text(Component.text("!", red ? NamedTextColor.RED : NamedTextColor.YELLOW, TextDecoration.BOLD));
        }
    }

    /**
     * Raises its own line, why its last meal failed while it is hungry (the mod's NO_RESTAURANT, blocking), drops lines
     * whose cause is gone and sets its head icon. The colony calls it once a second (ours: the mod checks its lines in its
     * citizen data tick), and the chat dialog after each answer.
     */
    public void heard(long now) {
        String why = hungerNote;
        chat.raise(why, Chat.Priority.BLOCKING, () -> why != null && why.equals(hungerNote) && saturation < Food.LOW_SATURATION);
        chat.check(now);
        head = chat.top(now);
    }

    private boolean step() {
        if (legs == null || !body.isValid() || !legs.isValid()) {
            despawn();
            if (!entitiesTicking(last)) return false;
            spawn();
        }
        if (mount != null) { // on horseback: the horse is its legs, its own legs wait under it
            if (!mount.isValid() || mount.isDead() || --rideKeep < 0 || !mount.getPassengers().contains(body)) { dismount(); return true; }
            Location at = mount.getLocation();
            legs.teleport(at);
            last = at;
            doors(at); // fence gates on the way, opened and closed behind
            if (route != null) followTick(at);
            return true;
        }
        if (bed != null) { // lying still: keep the body on the bed (respawning resets its pose)
            if (body.getPose() != Pose.SLEEPING) lieDown();
            return true;
        }
        if (seat != null) { // seated: the body rides the chair (respawning or a chunk reload drops it)
            if (chair == null || !chair.isValid() || !chair.getPassengers().contains(body)) sitDown();
            return true;
        }
        Location to = legs.getLocation();
        if (deepWater(to)) { // ours: it can't swim (the mod's citizens do), so it floats up as vanilla's mobs do and is set ashore
            Nms.jump(legs);
            if (++deepTicks >= ASHORE_TICKS) { deepTicks = 0; ashore(to.getBlock()); }
        } else if (legs.isOnGround()) deepTicks = 0; // not while bobbing at the surface
        Location from = body.getLocation();
        if (route == null && climb == null && talkTicks <= 0) lookAround(to); // its head only: the legs keep their way
        else lookAt = null;
        body.teleport(to);
        last = to;
        if (from.getWorld() == to.getWorld()) { // a teleport isn't walking (ours: more than 2 blocks in a tick)
            double step = Math.hypot(to.getX() - from.getX(), to.getZ() - from.getZ());
            if (step < 2 && cart == null && (walkedForHunger += step) >= WALK_ACTION) { walkedForHunger -= WALK_ACTION; workedLittle(); }
        }
        if (cart != null && route == null) leaveCart();
        if (cart == null) footsteps(from, to);
        doors(to);
        if (climb != null) climbTick(to);
        else if (route != null) followTick(to);
        return true;
    }

    /**
     * Each tick: steer toward the next step of the route (vanilla's MoveControl jumps up steps by
     * itself), hand ladders to the climb, and when it stops getting anywhere search again, then teleport ahead.
     */
    private void followTick(Location at) {
        if (climbResume >= 0) { routeAt = climbResume; climbResume = -1; }
        // Past the steps it has reached (the mod's rule: within half a block across and a block up or down).
        double near = mount != null ? Math.max(0.5, mount.getWidth() / 2) : 0.5; // ours: a horse is wider, and less exact
        while (routeAt < route.size()) {
            Route.Step s = route.get(routeAt);
            if (s.ladder() || Math.abs(at.getX() - s.x() - 0.5) >= near || Math.abs(at.getZ() - s.z() - 0.5) >= near
                    || Math.abs(at.getY() - s.h()) >= 1) break;
            routeAt++;
            replans = 0; // getting somewhere
        }
        if (routeAt >= route.size()) { route = null; leaveCart(); Nms.halt(mover()); if (mount == null) makeRoom(at); return; }
        Route.Step s = route.get(routeAt);
        if (mount != null && ladderAhead()) { dismount(); return; } // the mod's: off the horse before a ladder, on foot from here
        // The mod's rails: a cart from the first rail of a long enough run, pushed along it, gone where the route leaves it.
        if (cart != null && (!s.rail() || !cart.isValid() || !cart.getPassengers().contains(legs))) leaveCart();
        if (cart == null && railRoute && s.rail() && Route.rail(at.getWorld(), at.getBlockX(), at.getBlockY(), at.getBlockZ())) board(at);
        if (s.ladder()) { // the whole run up or down this ladder, then the step off it
            int j = routeAt;
            while (j + 1 < route.size() && route.get(j + 1).ladder() && route.get(j + 1).x() == s.x() && route.get(j + 1).z() == s.z()) j++;
            int exit = Math.min(j + 1, route.size() - 1);
            Route.Step off = route.get(exit);
            World w = at.getWorld();
            climbResume = exit + 1;
            startClimb(w.getBlockAt(s.x(), s.y(), s.z()), w.getBlockAt(off.x(), off.y(), off.z()));
            return;
        }
        if (routeIdle % 10 == 0 && !Route.standable(at.getWorld(), s)) { // the world changed (a miner digs its own floor)
            stats.stuck++;
            if (++replans > 2) { route = null; replans = 0; return; } // still blocked: let the job decide again
            replan();
            return;
        }
        if (cart != null) {
            var toward = new org.bukkit.util.Vector(s.x() + 0.5 - at.getX(), 0, s.z() + 0.5 - at.getZ());
            if (toward.lengthSquared() > 1e-4) cart.setVelocity(toward.normalize().multiply(CART_SPEED).setY(cart.getVelocity().getY())); // the rail turns it
        } else Nms.drive(mover(), s.x() + 0.5, s.h(), s.z() + 0.5, mount != null ? HORSE_SPEED : WALK_SPEED * pace);
        // Progress counts across the ground only: hopping in place at a step it can't get up (a beam overhead) would
        // otherwise look like moving, and it would never search again or teleport.
        if (routeFrom == null || Math.hypot(at.getX() - routeFrom.getX(), at.getZ() - routeFrom.getZ()) > 0.5) { routeFrom = at; routeIdle = 0; return; }
        if (++routeIdle <= STUCK_TICKS) return;
        // Stuck, as the mod's stuck handler goes: search again first, then teleport a few steps ahead on the route.
        stats.stuck++;
        routeIdle = 0;
        routeFrom = null;
        leaveCart();
        if (++replans <= 1) { replan(); return; }
        replans = 0;
        int ahead = Math.min(routeAt + 5, route.size() - 1);
        Route.Step t = route.get(ahead);
        warp(new Location(at.getWorld(), t.x() + 0.5, t.h(), t.z() + 0.5));
        routeAt = ahead;
    }

    /** What walks its route: the horse it rides, else its legs. */
    private org.bukkit.entity.Mob mover() {
        return mount != null ? mount : legs;
    }

    /** A ladder within the mod's 8 steps ahead (CLIMB_LOOKAHEAD_NODES), which a horse can't climb. */
    private boolean ladderAhead() {
        for (int i = routeAt; i < Math.min(route.size(), routeAt + 9); i++) if (route.get(i).ladder()) return true;
        return false;
    }

    /** searches from here. Null if it stands nowhere a route can start. */
    private Route.Result plan(int gx, int gy, int gz, Route.Goal goal) {
        Location at = legs.getLocation();
        long t = System.nanoTime();
        Route.Result r = Route.find(at.getWorld(), at.getBlockX(), at.getBlockY(), at.getBlockZ(), gx, gy, gz, goal,
                climbsVines && mount == null, ridesRails && mount == null, mount != null); // the mod's horse climbs no vines, rides no carts
        stats.searches++;
        stats.searchNanos += System.nanoTime() - t;
        return r;
    }

    /** Into a minecart on the rail it stands on (the mod's MinecoloniesMinecart: nobody else can use, push or break it). */
    private void board(Location at) {
        Block b = at.getBlock();
        boolean up = b.getBlockData() instanceof org.bukkit.block.data.Rail r && r.getShape().name().startsWith("ASCENDING");
        cart = at.getWorld().spawn(b.getLocation().add(0.5, up ? 0.5625 : 0.0625, 0.5), org.bukkit.entity.minecart.RideableMinecart.class, m -> {
            m.setPersistent(false);
            m.setInvulnerable(true); // no minecart item to break it into
            m.addScoreboardTag(CART_TAG);
        });
        cart.addPassenger(legs);
    }

    private void leaveCart() {
        if (cart == null) return;
        if (legs != null) cart.removePassenger(legs);
        cart.remove();
        cart = null;
    }

    private void follow(Route.Result r, int gx, int gy, int gz, Route.Goal goal) {
        leaveCart();
        standUp();
        climb = null;
        climbResume = -1;
        route = r.steps().isEmpty() ? null : new ArrayList<>(r.steps());
        railRoute = r.steps().stream().filter(Route.Step::rail).count() >= MIN_RAILS;
        routeAt = 0;
        routeTo = new int[]{gx, gy, gz};
        routeGoal = goal;
        routeFrom = null;
        routeIdle = 0;
    }

    /**
     * Arrived where another citizen stands: walks on to the nearest free spot its goal also takes, if there is one
     * (ours: the legs don't collide, so vanilla's push that keeps the mod's citizens apart never comes).
     */
    private void makeRoom(Location at) {
        if (routeGoal == null || !crowded(at.getBlock(), true)) return;
        Route.Goal goal = routeGoal, free = (x, y, z) -> goal.accepts(x, y, z) && !crowded(at.getWorld().getBlockAt(x, y, z), false);
        Route.Result r = plan(routeTo[0], routeTo[1], routeTo[2], free);
        if (r != null && r.reached() && !r.steps().isEmpty()) follow(r, routeTo[0], routeTo[1], routeTo[2], goal);
    }

    /**
     * Another citizen's legs stand in {@code b}; {@code yields}: only one it gives way to, one that has finished its walk
     * (it was there first, or arrived earlier this tick), so of two arriving together only the second moves.
     */
    private boolean crowded(Block b, boolean yields) {
        return !b.getWorld().getNearbyEntities(b.getLocation().add(0.5, 0.5, 0.5), 0.5, 1, 0.5,
                e -> e != legs && e.getScoreboardTags().contains(LEGS_TAG) && e.getLocation().getBlock().equals(b)
                        && (!yields || BY_LEGS.get(e.getUniqueId()) instanceof Colonist o && o.route == null)).isEmpty();
    }

    private static final java.util.Map<UUID, Colonist> BY_LEGS = new java.util.HashMap<>(); // spawned citizens by their legs

    private void replan() {
        Route.Result r = plan(routeTo[0], routeTo[1], routeTo[2], routeGoal);
        int keep = replans;
        if (r == null || r.steps().isEmpty()) { route = null; return; }
        follow(r, routeTo[0], routeTo[1], routeTo[2], routeGoal);
        replans = keep;
    }

    /** Where walkBeside may stop for {@code b}: up to 2 out, 2 below to 1 above, not in its own column. */
    /** How far apart across the ground, as the mod's getDistance2D: along x plus along z. */
    public static int flat(Location a, Location b) {
        return Math.abs(a.getBlockX() - b.getBlockX()) + Math.abs(a.getBlockZ() - b.getBlockZ());
    }

    private static Route.Goal besideGoal(Block b) {
        int bx = b.getX(), by = b.getY(), bz = b.getZ();
        return (x, y, z) -> Math.abs(x - bx) <= 2 && Math.abs(z - bz) <= 2 && y - by >= -2 && y - by <= 1 && !(x == bx && z == bz);
    }

    /** The same, from where the block can be seen: not reaching it through a wall (ours; the mod's paths mostly end inside on their own). */
    private static Route.Goal seeingGoal(Block b) {
        Route.Goal beside = besideGoal(b);
        org.bukkit.World w = b.getWorld();
        return (x, y, z) -> beside.accepts(x, y, z) && (sees(w, x + 0.5, y + 0.5, z + 0.5, b) || sees(w, x + 0.5, y + 1.5, z + 0.5, b));
    }

    /** {@link #isBeside}, and it can see the block from there: not on the far side of a wall. */
    public boolean seesBeside(Block b) {
        Block at = last.getBlock();
        return at.getWorld() == b.getWorld() && seeingGoal(b).accepts(at.getX(), at.getY(), at.getZ()); // the walking goal's own test
    }

    /** Whether the line from a point (its feet or its eyes) to the middle of {@code b} crosses nothing opaque before reaching it. */
    static boolean sees(org.bukkit.World w, double sx, double sy, double sz, Block b) {
        double dx = b.getX() + 0.5 - sx, dy = b.getY() + 0.5 - sy, dz = b.getZ() + 0.5 - sz;
        int n = (int) Math.ceil(Math.sqrt(dx * dx + dy * dy + dz * dz) * 4); // a sample every quarter block
        int fromX = (int) Math.floor(sx), fromY = (int) Math.floor(sy), fromZ = (int) Math.floor(sz);
        for (int i = 1; i < n; i++) {
            int x = (int) Math.floor(sx + dx * i / n), y = (int) Math.floor(sy + dy * i / n), z = (int) Math.floor(sz + dz * i / n);
            if (x == b.getX() && y == b.getY() && z == b.getZ()) return true;
            if (x == fromX && y == fromY && z == fromZ) continue; // where it stands
            if (w.getBlockAt(x, y, z).getType().isOccluding()) return false;
        }
        return true;
    }

    /** A ladder climb in progress : up or down the column at {@code col} to stand on {@code to}. */
    private record Climb(Block col, Block to, boolean up, int[] ticks) {}

    /** Climbs or slides along a ladder with vanilla physics, then steps off onto {@code to}. */
    private void startClimb(Block col, Block to) {
        climb = new Climb(col, to, to.getY() > legs.getLocation().getBlockY(), new int[1]);
    }

    private void climbTick(Location at) {
        Climb c = climb;
        double cx = c.col().getX() + 0.5, cz = c.col().getZ() + 0.5, tx = c.to().getX() + 0.5, tz = c.to().getZ() + 0.5;
        // Centred: off-centre, the 0.6-wide body overlaps the floor beside the hole and bumps its head on it.
        boolean inShaft = Math.abs(at.getX() - cx) < 0.15 && Math.abs(at.getZ() - cz) < 0.15;
        boolean level = c.up() ? at.getY() >= c.to().getY() : at.getY() <= c.to().getY() + 0.05;
        if (level && Math.abs(at.getX() - tx) < 0.4 && Math.abs(at.getZ() - tz) < 0.4) {
            climb = null; // off the ladder on the other floor
            return;
        }
        if (++c.ticks()[0] > CLIMB_TICKS + 10 * Math.abs(c.to().getY() - c.col().getY())) { // vanilla climbs 4 a second // physics let it down (open top, no wall): finish as before
            climb = null;
            teleportTo(c.to());
            return;
        }
        if (level && c.up()) Nms.drive(legs, tx, c.to().getY(), tz, CLIMB_SPEED); // step off onto the floor
        else if (level) { // step off the bottom without MoveControl, which would hop on the ladder
            Nms.halt(legs);
            legs.setVelocity(new org.bukkit.util.Vector(Math.clamp((tx - at.getX()) * 0.3, -0.15, 0.15),
                    legs.getVelocity().getY(), Math.clamp((tz - at.getZ()) * 0.3, -0.15, 0.15)));
        }
        else if (!c.up() && at.getBlockX() == c.col().getX() && at.getBlockZ() == c.col().getZ()) {
            // Sliding down: no steering (MoveControl jumps a mob standing in a ladder block), just keep it centred.
            Nms.halt(legs);
            legs.setVelocity(new org.bukkit.util.Vector((cx - at.getX()) * 0.3, -0.15, (cz - at.getZ()) * 0.3));
        }
        else if (c.up() && at.getY() >= c.to().getY() - 1) { // at the top: over the floor edge, even if it bobs
            Nms.drive(legs, tx, c.to().getY(), tz, CLIMB_SPEED);
            Nms.jump(legs);
        }
        else if (!inShaft) Nms.drive(legs, cx, c.up() ? at.getY() : c.to().getY(), cz, CLIMB_SPEED); // into the shaft
        else if (c.up()) { // pushing into the ladder's wall and jumping both make vanilla lift it 0.2 a tick (vines: jump)
            BlockFace wall = at.getBlock().getBlockData() instanceof org.bukkit.block.data.type.Ladder l ? l.getFacing().getOppositeFace() : null;
            Nms.drive(legs, cx + (wall == null ? 0 : wall.getModX() * 0.8), at.getY() + 1,
                    cz + (wall == null ? 0 : wall.getModZ() * 0.8), CLIMB_SPEED);
            Nms.jump(legs);
        }
    }

    private static final int PRIMARY_SHARE = 10, SECONDARY_SHARE = 5; // % of the experience its complementary and adverse skills get or lose

    /**
     * Experience from its work (the mod's CitizenExperienceHandler.addExperience): times 1 + (its work building's level
     * + its home's) / 10, plus its Intelligence level in %, times 1 + research's; none while starving. The job's
     * primary skill gets it all, the secondary half; the primary's complementary skill gets 10% and its adverse one
     * loses 10%, the secondary's 5%. A skill that levels up shows it with a sound and sparkles.
     */
    public void gainExperience(double xp, Skills.Skill primary, Skills.Skill secondary, int workLevel, double research) {
        if (saturation <= 0) return;
        int homeLevel = homeLevel(), homeMax = homeMax();
        double local = xp * (1 + (workLevel + homeLevel) / 10.0);
        local += local * skills.level(Skills.Skill.INTELLIGENCE) / 100.0;
        local *= 1 + research;
        boolean up = skills.add(primary, local, homeLevel, homeMax);
        if (primary.complementary() != null) up |= skills.add(primary.complementary(), local * PRIMARY_SHARE / 100, homeLevel, homeMax);
        if (primary.adverse() != null) skills.remove(primary.adverse(), local * PRIMARY_SHARE / 100);
        up |= skills.add(secondary, local / 2, homeLevel, homeMax);
        if (secondary.complementary() != null) up |= skills.add(secondary.complementary(), local * SECONDARY_SHARE / 100, homeLevel, homeMax);
        if (secondary.adverse() != null) skills.remove(secondary.adverse(), local * SECONDARY_SHARE / 100);
        if (up) levelUp();
    }

    private static final int MAX_XP_PULLS = 5; // MAX_XP_PICKUP_ATTEMPTS
    // gatherXp: it looks 2 blocks out, 4 while pulling or 1 time in 5; orbs from 5 ticks old; pulled by (1 - distance / 8)² x 0.1
    private static final int ORB_REACH = 2, ORB_REACH_PULLING = 4, ORB_WIDE_PERCENT = 20, ORB_MIN_AGE = 5;
    private static final double PULL_RANGE = 8, PULL = 0.1;
    private int xpPulls;                       // the mod's counterMovedXp
    public long lastPlayerHit = -1000;         // game tick a player last hurt it (the mod's recentlyHit)
    private long hurtAt = -1000;               // game tick of the last hit that counted, and how much it was
    private double hurtBy;

    /**
     * What a hit of {@code damage} takes off now, with vanilla's hurt cooldown (the mod's citizens are vanilla mobs): for
     * 10 ticks after a hit only a bigger one counts, by the difference; a cooldown-bypassing type (starving) always counts.
     * Ours: we cancel every hit to keep our own health, so vanilla never starts its cooldown and a cactus or fire would hit every tick.
     */
    public double afterCooldown(double damage, org.bukkit.damage.DamageType type) {
        long now = location().getWorld().getGameTime();
        if (org.bukkit.tag.DamageTypeTags.BYPASSES_COOLDOWN.isTagged(type)) return damage;
        if (now - hurtAt < 10) {
            if (damage <= hurtBy) return 0;
            double more = damage - hurtBy;
            hurtBy = damage;
            return more;
        }
        hurtAt = now;
        hurtBy = damage;
        return damage;
    }

    /**
     * Picks up items lying within 2 blocks of its block (1 up or down), as much as fits in its inventory (the mod's
     * pickupItems, every 20 ticks), its inventory {@code slots} big; not items still too fresh to pick up, nor those mobs may not take.
     */
    public void pickUpItems(int slots) {
        if (body == null || !body.isValid()) return;
        Inventory inventory = inventory(slots);
        org.bukkit.block.Block b = body.getLocation().getBlock();
        var box = new org.bukkit.util.BoundingBox(b.getX() - 2, b.getY() - 1, b.getZ() - 2, b.getX() + 3, b.getY() + 2, b.getZ() + 3);
        for (var e : b.getWorld().getNearbyEntities(box, e -> e instanceof org.bukkit.entity.Item)) {
            var item = (org.bukkit.entity.Item) e;
            if (!item.isValid() || item.getPickupDelay() > 0 || !item.canMobPickup()) continue;
            ItemStack stack = item.getItemStack();
            var left = inventory.addItem(stack.clone()).values();
            int stays = left.isEmpty() ? 0 : left.iterator().next().getAmount();
            if (stays == stack.getAmount()) continue;
            var rnd = java.util.concurrent.ThreadLocalRandom.current(); // the mod's sound: DEFAULT_VOLUME, its pitch spread
            b.getWorld().playSound(body.getLocation(), org.bukkit.Sound.ENTITY_ITEM_PICKUP, org.bukkit.SoundCategory.AMBIENT, 0.2f, (float) ((rnd.nextGaussian() * 0.7 + 1) * 2));
            body.playPickupItemAnimation(item, stack.getAmount() - stays);
            if (stays == 0) item.remove();
            else item.setItemStack(stack.asQuantity(stays));
        }
    }

    /**
     * Experience orbs near it (the mod's gatherXp, once a second): within 2 blocks (4 while it is pulling some, or 1 time
     * in 5), orbs at least 5 ticks old; one within a block, or after 5 pulls, is absorbed; the others are pulled towards
     * it. @return the experience absorbed.
     */
    public double gatherOrbs() {
        if (body == null || !body.isValid()) return 0;
        Location at = body.getLocation().add(0, body.getHeight() / 2, 0);
        int grow = xpPulls > 0 || java.util.concurrent.ThreadLocalRandom.current().nextInt(100) < ORB_WIDE_PERCENT ? ORB_REACH_PULLING : ORB_REACH;
        double got = 0;
        boolean pulled = false;
        for (var e : at.getWorld().getNearbyEntities(body.getBoundingBox().expand(grow), e -> e instanceof org.bukkit.entity.ExperienceOrb)) {
            var orb = (org.bukkit.entity.ExperienceOrb) e;
            if (orb.getTicksLived() < ORB_MIN_AGE) continue;
            org.bukkit.util.Vector to = at.toVector().subtract(orb.getLocation().toVector());
            double d = to.lengthSquared();
            if (d < 1 || xpPulls > MAX_XP_PULLS) {
                got += orb.getExperience();
                orb.remove();
                boolean gaveUp = xpPulls > MAX_XP_PULLS;
                xpPulls = 0;
                if (gaveUp) return got;
                continue;
            }
            double pull = 1 - Math.sqrt(d) / PULL_RANGE;
            orb.setVelocity(orb.getVelocity().add(to.normalize().multiply(pull * pull * PULL)));
            pulled = true;
            xpPulls++;
        }
        if (!pulled) xpPulls = 0;
        return got;
    }

    /** Its experience towards next levels, dropped as orbs where it died (the mod's dropExperience). */
    public void dropExperience(Location where) {
        int left = (int) skills.total();
        while (left > 0) {
            int orb = orbSize(left);
            left -= orb;
            where.getWorld().spawn(where, org.bukkit.entity.ExperienceOrb.class, o -> o.setExperience(orb));
        }
    }

    /** Vanilla's orb sizes (ExperienceOrb.getExperienceValue): the largest that fits. */
    private static int orbSize(int xp) {
        for (int size : new int[]{2477, 1237, 617, 307, 149, 73, 37, 17, 7, 3}) if (xp >= size) return size;
        return 1;
    }

    /** Experience straight into one skill (a lesson, a study), within its home's limit; a level up shows. */
    public void learn(Skills.Skill s, double xp) {
        if (skills.add(s, xp, homeLevel(), homeMax())) levelUp();
    }

    /** Its house's level, 0 when homeless (the mod's getBuildingLevelEquivalent). */
    int homeLevel() {
        return home == null ? 0 : home.level;
    }

    /** Its home's top level (homeless: the mod's MAX_BUILDING_LEVEL), for the skill limit. */
    private int homeMax() {
        return home == null ? Hut.MAX_LEVEL : home.type.maxLevel();
    }

    /** The mod's levelUp: its success sound and happy villager sparkles. */
    private void levelUp() {
        if (body == null || !body.isValid()) return;
        Location at = body.getLocation();
        at.getWorld().playSound(at, Sound.ENTITY_PLAYER_LEVELUP, SoundCategory.NEUTRAL, 0.5f, 1.5f);
        at.getWorld().spawnParticle(org.bukkit.Particle.HAPPY_VILLAGER, at.clone().add(0, 1, 0), 5, 0.3, 0.5, 0.3);
    }

    public String status() {
        return status;
    }

    public void setStatus(String status) {
        if (status.equals(this.status)) return;
        this.status = status;
        if (body != null) body.setDescription(statusLine());
    }

    /** Its status, green while it is sick (ours: the mod's sick icon). */
    private Component statusLine() {
        return Component.text(status, disease != null ? NamedTextColor.GREEN : null);
    }

    /** Shows {@code item} (null: nothing) in the colonist's main hand. */
    public void hold(ItemStack item) {
        if (body != null) body.getEquipment().setItemInMainHand(item);
    }

    public LivingEntity living() {
        return body;
    }

    private net.kyori.adventure.text.format.NamedTextColor colour = net.kyori.adventure.text.format.NamedTextColor.WHITE; // its colony's (Colony.colour)

    /**
     * The scoreboard team bodies of a colony colour are on: no pushing, and the colour on their name tags and glow
     * (the mod's getTeamColor and getDisplayName). Made on first use; white keeps the team from before colours.
     */
    private static org.bukkit.scoreboard.Team team(net.kyori.adventure.text.format.NamedTextColor colour) {
        var board = Bukkit.getScoreboardManager().getMainScoreboard();
        String name = colour == net.kyori.adventure.text.format.NamedTextColor.WHITE ? "minecp_citizens" : "minecp_citizens_" + colour;
        var team = board.getTeam(name);
        if (team == null) {
            team = board.registerNewTeam(name);
            team.setOption(org.bukkit.scoreboard.Team.Option.COLLISION_RULE, org.bukkit.scoreboard.Team.OptionStatus.NEVER);
            team.color(colour);
        }
        return team;
    }

    /** Its colony's colour, on its name tag (a team holds an entity once: it leaves the old one). */
    public void colour(net.kyori.adventure.text.format.NamedTextColor c) {
        colour = c;
        if (body != null) team(c).addEntity(body);
    }

    /**
     * What vanilla does when {@code from} hits it, as the hit itself is cancelled: an arrow is used up, as one hitting
     * a player (a trident bounces off and keeps its loyalty); a mob, player or projectile knocks it back (strength 0.4,
     * away from it). Lightning, explosions and falling blocks give no hit knockback, as in vanilla.
     */
    public void hitBy(org.bukkit.entity.Entity from) {
        if (from instanceof org.bukkit.entity.AbstractArrow arrow && !(arrow instanceof org.bukkit.entity.Trident)) arrow.remove();
        if (from instanceof LivingEntity || from instanceof org.bukkit.entity.Projectile) knockback(from);
    }

    private void knockback(org.bukkit.entity.Entity from) {
        if (legs == null || bed != null || seat != null || climb != null) return; // not out of bed, off a seat or off a ladder
        Location at = legs.getLocation(), src = from.getLocation();
        double dx = src.getX() - at.getX(), dz = src.getZ() - at.getZ();
        if (dx * dx + dz * dz < 1.0E-4) { dx = Math.random() - Math.random(); dz = Math.random() - Math.random(); } // as vanilla
        legs.knockback(0.4, dx, dz);
    }

    public boolean onGround() {
        return legs.isOnGround();
    }

    public void stopWalking() {
        climb = null;
        route = null;
        if (mount != null && mount.isValid()) Nms.halt(mount);
        leaveCart(); // beds, seats and horses return before step()'s own check
    }

    /** Ticks left standing still facing a player who clicked it; its colony skips its work and walks meanwhile. */
    public int talkTicks;

    /**
     * A player clicked it: it stops and faces them for 3 seconds (the mod's mobInteract: work delayed 3 s, navigation
     * stopped, looking at the player). Not halfway up a ladder, nor while it runs from danger.
     */
    public void talkTo(org.bukkit.entity.Player p) {
        if (fleeTicks > 0 || climb != null || legs == null) return;
        stopWalking();
        Nms.halt(legs);
        face(p.getLocation());
        talkTicks = 60;
    }

    /** Turns towards {@code to} where it stands. */
    public void face(Location to) {
        if (legs == null) return;
        Location look = legs.getLocation();
        look.setDirection(to.toVector().subtract(look.toVector()));
        legs.setRotation(look.getYaw(), 0);
    }

    private org.bukkit.entity.Entity lookAt; // what it watches while standing about, or null
    private int lookTicks;

    /**
     * Standing about it watches what is near (the mod's look goals): each tick 1 in 5 the nearest player within 3 blocks,
     * else 1 in 50 the nearest citizen within 5, else 1 in 50 the nearest creature within 6 (3 up or down), for 40 to 80 ticks.
     */
    private void lookAround(Location at) {
        if (lookAt != null && (--lookTicks <= 0 || !lookAt.isValid() || lookAt.getWorld() != at.getWorld())) lookAt = null;
        if (lookAt == null) {
            var rnd = java.util.concurrent.ThreadLocalRandom.current();
            if (rnd.nextFloat() < 0.2f) // players from the world's list: cheaper than an entity search, 1 tick in 5 for each idle citizen
                for (var p : at.getWorld().getPlayers())
                    if (p.getGameMode() != org.bukkit.GameMode.SPECTATOR && p.getLocation().distanceSquared(at) <= 9
                            && (lookAt == null || p.getLocation().distanceSquared(at) < lookAt.getLocation().distanceSquared(at))) lookAt = p;
            if (lookAt == null && rnd.nextFloat() < 0.02f) lookAt = nearest(at, 5, e -> e instanceof org.bukkit.entity.Mannequin);
            if (lookAt == null && rnd.nextFloat() < 0.02f) lookAt = nearest(at, 6, e -> true);
            if (lookAt == null) return;
            lookTicks = rnd.nextInt(40, 80);
        }
        Location eye = at.clone().add(0, body.getEyeHeight(), 0);
        Location target = lookAt instanceof org.bukkit.entity.LivingEntity l ? l.getEyeLocation() : lookAt.getLocation();
        at.setDirection(target.toVector().subtract(eye.toVector()));
    }

    private org.bukkit.entity.Entity nearest(Location at, double range, java.util.function.Predicate<org.bukkit.entity.Entity> kind) {
        org.bukkit.entity.Entity best = null;
        double bestD = range * range;
        for (var e : at.getWorld().getNearbyEntities(at, range, 3, range)) {
            if (e == body || e == legs || e == chair || !(e instanceof org.bukkit.entity.LivingEntity l) || l.isInvisible() || !kind.test(e)) continue;
            double d = e.getLocation().distanceSquared(at);
            if (d <= bestD) { bestD = d; best = e; }
        }
        return best;
    }

    public boolean isMoving() {
        return climb != null || route != null;
    }

    // ---- on horseback (a cavalry guard: the horse is its legs, steered along a horse's route, as the mod's mounted pathing) ----
    private static final double HORSE_SPEED = 1.0; // the speed vanilla's moveTo gave it before

    private org.bukkit.entity.AbstractHorse mount;
    private int rideKeep; // ticks it stays mounted unless its job keeps it riding

    /** Gets on {@code horse}, which then carries it wherever it walks. @return false if it can't (not spawned, or the horse is taken). */
    public boolean ride(org.bukkit.entity.AbstractHorse horse) {
        if (body == null || seat != null || bed != null || !horse.getPassengers().isEmpty()) return false;
        stopWalking();
        if (!horse.addPassenger(body)) return false;
        mount = horse;
        rideKeep = 2;
        return true;
    }

    /** Its job wants it to stay mounted this tick; any tick it doesn't (a meal, bed, a healer, fleeing), it gets off. */
    public void keepRiding() {
        rideKeep = 2;
    }

    /** The horse it rides, or null. */
    public org.bukkit.entity.AbstractHorse mount() {
        return mount;
    }

    /** Gets off where the horse stands; the horse stays there. */
    private void dismount() {
        if (mount == null) return;
        org.bukkit.entity.AbstractHorse h = mount;
        mount = null;
        dev.minecp.job.CavalryHorse.dismounted(h);
        if (body != null) h.removePassenger(body);
        if (h.isValid()) { h.getPathfinder().stopPathfinding(); Nms.halt(h); }
        if (legs != null) legs.teleport(h.isValid() ? h.getLocation() : last);
    }

    /**
     * On horseback, walking anywhere is riding there: to within a block of it (ours: a horse is too wide to end on
     * the exact block), or as close as a route gets, as vanilla's moveTo went before.
     */
    private boolean rideTo(Location to) {
        Block b = to.getBlock();
        int bx = b.getX(), by = b.getY(), bz = b.getZ();
        Route.Goal goal = (x, y, z) -> Math.abs(x - bx) <= 1 && Math.abs(y - by) <= 1 && Math.abs(z - bz) <= 1;
        Route.Result r = plan(bx, by, bz, goal);
        if (r == null || r.steps().isEmpty()) return false;
        follow(r, bx, by, bz, goal);
        return true;
    }

    /**
     * Walks as close to {@code to} as any path leads, if that ends within {@code within} blocks of it.
     * @return false if no path gets that close, or it already stands at the closest point.
     */
    public boolean approach(Location to, double within) {
        if (mount != null) return rideTo(to);
        // Partial paths can take turns ending in two dead ends near the target (a ledge and the pocket beside it),
        // each one far enough from the other to pass the check below: give up once they stop getting it closer.
        double now = legs.getLocation().distance(to);
        if (!to.equals(approachTo)) { approachTo = to.clone(); approachBest = now; approachFails = 0; }
        else if (now < approachBest - 0.5) { approachBest = now; approachFails = 0; }
        else if (++approachFails >= 3) return false;
        Block b = to.getBlock();
        Route.Goal goal = besideGoal(b);
        Route.Result r = plan(b.getX(), b.getY(), b.getZ(), goal);
        if (r == null || r.steps().isEmpty()) return false; // nowhere to start, or already as close as it gets
        Route.Step end = r.steps().getLast();
        Location e = new Location(to.getWorld(), end.x() + 0.5, end.h(), end.z() + 0.5);
        if (e.distance(to) > within || e.distanceSquared(legs.getLocation()) < 1.5 * 1.5) return false;
        follow(r, b.getX(), b.getY(), b.getZ(), goal);
        return true;
    }

    /** Opens wooden doors and fence gates on the way, and closes them once through. */
    private void doors(Location at) {
        Block step1 = null, step2 = null; // the next two steps (the mod checks 2 ahead)
        if (route != null && routeAt < route.size()) {
            Route.Step s = route.get(routeAt);
            step1 = at.getWorld().getBlockAt(s.x(), s.y(), s.z());
            if (routeAt + 1 < route.size()) { s = route.get(routeAt + 1); step2 = at.getWorld().getBlockAt(s.x(), s.y(), s.z()); }
        }
        List<Block> near = new ArrayList<>(Arrays.asList(at.getBlock(), step1, step2));
        if (mount != null && step1 != null) // ours: a horse is wider than its way, so the gates beside it open too (Route.narrow)
            for (BlockFace f : new BlockFace[]{BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST})
                if (Tag.FENCE_GATES.isTagged(step1.getRelative(f).getType())) near.add(step1.getRelative(f));
        for (Block b : near) {
            if (b == null || !(b.getBlockData() instanceof Openable o) || o.isOpen() || !toggles(b)) continue;
            int bottomY = o instanceof Door d && d.getHalf() == Door.Half.TOP ? b.getY() - 1 : b.getY();
            if (Math.abs(at.getY() - bottomY) > 0.5) continue; // walking past above or below it: opening would drop it
            if (b.getLocation().toCenterLocation().distanceSquared(at) > 2.5 * 2.5) continue; // the mod opens within 2

            o.setOpen(true);
            b.setBlockData(o); // with physics, so a door's other half follows
            b.getWorld().playSound(b.getLocation(), o instanceof Door ? Sound.BLOCK_WOODEN_DOOR_OPEN : Sound.BLOCK_FENCE_GATE_OPEN, SoundCategory.BLOCKS, 1, 1);
            opened.add(b);
        }
        opened.removeIf(b -> {
            if (b.getLocation().toCenterLocation().distanceSquared(at) < 2 * 2 || overlaps(b)) return false;
            if (toggles(b) && b.getBlockData() instanceof Openable o && o.isOpen()) {
                o.setOpen(false);
                b.setBlockData(o);
                b.getWorld().playSound(b.getLocation(), o instanceof Door ? Sound.BLOCK_WOODEN_DOOR_CLOSE : Sound.BLOCK_FENCE_GATE_CLOSE, SoundCategory.BLOCKS, 1, 1);
            }
            return true;
        });
    }

    /** What citizens open and close on their way, as the mod's citizens do: wooden doors and fence gates. */
    private static boolean toggles(Block b) {
        return Tag.MOB_INTERACTABLE_DOORS.isTagged(b.getType()) || Tag.FENCE_GATES.isTagged(b.getType());
    }

    /** Whether {@code e} is this citizen's body or legs. */
    public boolean owns(org.bukkit.entity.Entity e) {
        return e != null && (e.equals(body) || e.equals(legs));
    }

    /** The hurt flash and sound a player would make. */
    public void showHurt() {
        if (body == null) return;
        body.playHurtAnimation(0);
        body.getWorld().playSound(body.getLocation(), Sound.ENTITY_PLAYER_HURT, SoundCategory.NEUTRAL, 1, 1);
    }

    /**
     * Runs {@code distance} blocks away from {@code from} (the mod: 15 from an attacker, 5 from a hurting block),
     * trying straight away first, then a little to either side.
     */
    public void flee(Location from, int distance) {
        Location at = legs.getLocation();
        org.bukkit.util.Vector away = at.toVector().subtract(from.toVector()).setY(0);
        if (away.lengthSquared() < 0.01) away = new org.bukkit.util.Vector(ThreadLocalRandom.current().nextDouble(-1, 1), 0, ThreadLocalRandom.current().nextDouble(-1, 1));
        away.normalize().multiply(distance);
        for (double turn : new double[]{0, 0.5, -0.5, 1, -1}) {
            Block b = at.clone().add(away.clone().rotateAroundY(turn)).getBlock();
            for (int dy = 4; dy >= -4; dy--) {
                Block s = b.getRelative(0, dy, 0);
                if (canStandIn(s) && walk(s.getLocation().add(0.5, 0, 0.5))) {
                    fleeTicks = distance * 10; // about the time it takes to get there
                    return;
                }
            }
        }
    }

    /** Whether the colonist's body is (partly) inside {@code b}; a mob is 0.6 wide, so it can overlap neighbours. */
    public boolean overlaps(Block b) {
        return legs.getBoundingBox().overlaps(BoundingBox.of(b));
    }

    /**
     * Teleports to the nearest free spot at least 1.5 blocks from {@code avoid} (e.g. a block about to be placed),
     * or with {@code avoid} null, to the nearest free spot other than where it stands. Climbs up if there is none.
     */
    public void hopAside(Block avoid) {
        Block here = legs.getLocation().getBlock(), best = null;
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) for (int dy = -1; dy <= 2; dy++) {
            Block b = here.getRelative(dx, dy, dz);
            if (!canStandIn(b) || (avoid == null ? b.equals(here)
                    : b.getLocation().distanceSquared(avoid.getLocation()) < 1.5 * 1.5)) continue;
            if (best == null || b.getLocation().distanceSquared(here.getLocation())
                    < best.getLocation().distanceSquared(here.getLocation())) best = b;
        }
        if (best == null) { climbOut(); return; }
        stopWalking();
        warp(best.getLocation().add(0.5, 0, 0.5));
    }

    /** Over its head in water, or swimming with no floor under it. */
    private boolean deepWater(Location at) {
        Block feet = at.getBlock();
        return body.getEyeLocation().getBlock().getType() == Material.WATER
                || feet.getType() == Material.WATER && feet.getRelative(BlockFace.DOWN).getType() == Material.WATER;
    }

    /** Onto the nearest dry spot within {@link #ASHORE_RANGE} blocks across (4 up, 2 down); stays afloat if none. */
    private void ashore(Block from) {
        Block best = null;
        double bestD = Double.MAX_VALUE;
        for (int dx = -ASHORE_RANGE; dx <= ASHORE_RANGE; dx++) for (int dz = -ASHORE_RANGE; dz <= ASHORE_RANGE; dz++) for (int dy = -2; dy <= 4; dy++) {
            Block b = from.getRelative(dx, dy, dz);
            if (b.getType() == Material.WATER || !canStandIn(b)) continue;
            double d = dx * dx + dy * dy + dz * dz;
            if (d < bestD) { bestD = d; best = b; }
        }
        if (best == null) return;
        stopWalking();
        warp(best.getLocation().add(0.5, 0, 0.5));
    }

    /** Moves straight up onto the first free spot in this column. */
    void climbOut() {
        Block b = legs.getLocation().getBlock();
        for (int dy = 1; dy <= 16; dy++) if (canStandIn(b.getRelative(0, dy, 0))) {
            stopWalking();
            warp(b.getRelative(0, dy, 0).getLocation().add(0.5, 0, 0.5));
            return;
        }
    }

    /** The head half of the bed it sleeps in, or null while awake. */
    public Block bed() {
        return bed;
    }

    /** Lies down in the bed whose head half is {@code head}. */
    public void sleepIn(Block head) {
        bed = head;
        sleeplessDays = 0; // the mod resets "slept tonight" when a citizen lies down in bed
        stopWalking();
        hold(null);
        lieDown();
    }

    private void lieDown() {
        Location at = bed.getLocation().add(0.5, 0.6875, 0.5); // where vanilla puts a sleeper: on the pillow block
        legs.teleport(at);
        body.teleport(at);
        body.setPose(Pose.SLEEPING, true);
        Nms.sleep(body, bed); // the client lays the body along the bed only if it knows it (yaw alone drifts)
        last = at;
    }

    /** The seat it sits on, or null. */
    public Block seat() {
        return seat;
    }

    /** Sits on {@code block} (a stair faces away from its back), as the mod's SittingEntity.sitDown. */
    public void sitOn(Block block) {
        stopWalking();
        seat = block;
        sitDown();
    }

    private void sitDown() {
        var data = seat.getBlockData();
        boolean half = data instanceof org.bukkit.block.data.type.Stairs
                || data instanceof org.bukkit.block.data.type.Slab sl && sl.getType() == org.bukkit.block.data.type.Slab.Type.BOTTOM;
        // A stair or slab seat is half a block up; an open spot (air, a carpet) is the floor; anything else, on its top (a dirt path's is just under a block).
        double top = half ? 0.5 : seat.isPassable() ? 0 : seat.getBoundingBox().getMaxY() - seat.getY();
        Location at = seat.getLocation().add(0.5, top, 0.5);
        if (seat.getBlockData() instanceof org.bukkit.block.data.type.Stairs s) at.setDirection(s.getFacing().getOppositeFace().getDirection());
        legs.teleport(at);
        Nms.halt(legs);
        if (chair == null || !chair.isValid()) chair = at.getWorld().spawn(at, org.bukkit.entity.ItemDisplay.class, d -> d.setPersistent(false));
        body.teleport(at);
        chair.addPassenger(body); // a rider's legs go forward: the client draws it sitting
        last = at;
    }

    /** Gets up from its seat, standing on it. */
    public void standUp() {
        if (seat == null) return;
        seat = null;
        if (chair != null) chair.remove(); // drops the body, which follows the legs again
        chair = null;
    }

    /** Gets up and steps out beside the bed. */
    public void wake() {
        if (bed == null) return;
        Block head = bed;
        bed = null;
        if (body == null) return;
        body.setPose(Pose.STANDING, false);
        Nms.wake(body);
        teleportNear(head);
    }

    /** How long it can stay under water, in ticks (vanilla's 300; 600 with Fresh Air, the mod's setMaxAir). */
    public void maxAir(int ticks) {
        if (legs != null && legs.getMaximumAir() != ticks) legs.setMaximumAir(ticks);
        if (body != null && body.getMaximumAir() != ticks) body.setMaximumAir(ticks);
    }

    /** The highlight scroll: its body glows and its legs run faster for {@code ticks} (glowing legs would outline the hidden mob). */
    public void highlight(int ticks) {
        if (body != null) body.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.GLOWING, ticks, 0));
        speedUp(ticks);
    }

    /** A child's cookie: its legs run faster for {@code ticks} (the mod's speed effect). */
    public void speedUp(int ticks) {
        if (legs != null) legs.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.SPEED, ticks, 0));
    }

    /** Teleports onto {@code spot} (a block it can stand in). */
    public void teleportTo(Block spot) {
        stopWalking();
        warp(spot.getLocation().add(0.5, 0, 0.5));
    }

    /** Teleports onto a free spot near {@code block}, for when nothing walkable leads there. */
    public void teleportNear(Block block) {
        if (mount != null) { // a horse needs open ground: a spot beside a hut block can be a stall it can't path out of
            Location open = horseSpotNear(block);
            if (open != null) { stopWalking(); warp(open); }
            return; // none: it stays where it is rather than end up shut in
        }
        List<Block> spots = spotsBeside(block);
        for (int dy = 2; spots.isEmpty() && dy <= 16; dy++) // nothing at reach height: look further up
            for (BlockFace f : SIDES) if (canStandIn(block.getRelative(f).getRelative(0, dy, 0))) spots.add(block.getRelative(f).getRelative(0, dy, 0));
        if (spots.isEmpty()) return;
        stopWalking();
        warp(spots.getFirst().getLocation().add(0.5, 0, 0.5));
    }

    /**
     * Ground near {@code target} with room for a horse (3 wide, 2 high, solid under the middle) and open sky above, so
     * outside any building: 2 to 12 blocks out, within 3 of its height, nearest first. Null if there is none.
     */
    private static Location horseSpotNear(Block target) {
        var world = target.getWorld();
        for (int r = 2; r <= 12; r++)
            for (int dx = -r; dx <= r; dx++) for (int dz = -r; dz <= r; dz++) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue; // this ring only
                Block feet = world.getHighestBlockAt(target.getX() + dx, target.getZ() + dz).getRelative(BlockFace.UP);
                if (Math.abs(feet.getY() - target.getY()) <= 3 && horseRoom(feet)) return feet.getLocation().add(0.5, 0, 0.5);
            }
        return null;
    }

    /** Room for a horse standing in {@code feet}: 3 wide, 2 high, solid under the middle (narrower, its head would be in a wall). */
    private static boolean horseRoom(Block feet) {
        if (!feet.getRelative(BlockFace.DOWN).getType().isSolid()) return false;
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) for (int y = 0; y <= 1; y++) {
            Block b = feet.getRelative(x, y, z);
            if (!b.isPassable() || b.isLiquid()) return false;
        }
        return true;
    }

    /** Whether it stands on a spot {@link #walkBeside} would walk to for {@code block} (up to 2 out, 2 below to 1 above). */
    public boolean isBeside(Block block) {
        Block at = last.getBlock();
        int dy = at.getY() - block.getY();
        return Math.abs(at.getX() - block.getX()) <= 2 && Math.abs(at.getZ() - block.getZ()) <= 2 && dy >= -2 && dy <= 1;
    }

    /**
     * Walks beside {@code block}. Paths only reach ~48 blocks, so farther away it walks as far toward it as a path
     * leads and goes on from there; it teleports only when no path gets it any closer.
     */
    public void goBeside(Block block) {
        Block via = legs == null || mount != null ? null : proxy(block);
        if (via != null && walk(via.getLocation().add(0.5, 0, 0.5))) return;
        if (walkBeside(block) != null) return;
        if (approach(block.getLocation().toCenterLocation(), Double.MAX_VALUE)) return;
        teleportNear(block);
    }

    private static final double DIRECT_PATH = 400; // MIN_RANGE_FOR_DIRECT_PATH, squared: nearer than 20 blocks it walks straight there
    private static final double NEXT_PROXY = 25;   // MIN_DISTANCE, squared: within 5 blocks of a waypoint it heads past it

    /** The waypoint to walk to first on the way to {@code target}, or null to walk straight there (the mod's walk-to proxy). */
    private Block proxy(Block target) {
        if (waypoints.isEmpty()) return null;
        org.bukkit.util.Vector best = proxy(waypoints.stream().filter(b -> b.getWorld().equals(target.getWorld())).map(Block::getLocation).map(Location::toVector).toList(),
                legs.getLocation().getBlock().getLocation().toVector(), target.getLocation().toVector());
        return best == null ? null : target.getWorld().getBlockAt(best.getBlockX(), best.getBlockY(), best.getBlockZ());
    }

    /**
     * The mod's getProxy, from where it stands: the waypoint that weighs least by (distance to it)² + 2 × distance on to the
     * target (both squared), among those more than 5 blocks off, nearer than the target, and leaving well under the way
     * there (× 1.5). Picked afresh at each waypoint, which gives the mod's chain, as each pick must close in on the target.
     */
    static org.bukkit.util.Vector proxy(List<org.bukkit.util.Vector> waypoints, org.bukkit.util.Vector from, org.bukkit.util.Vector target) {
        double toTarget = from.distanceSquared(target), weight = Double.MAX_VALUE;
        if (toTarget <= DIRECT_PATH) return null;
        org.bukkit.util.Vector best = null;
        for (org.bukkit.util.Vector p : waypoints) {
            double near = from.distanceSquared(p), on = p.distanceSquared(target), wt = near * near + on + on;
            if (wt < weight && on * 1.5 < toTarget && near > NEXT_PROXY && near < toTarget) { best = p; weight = wt; }
        }
        return best;
    }

    /** Starving citizens walk slowly, as in the mod. */
    public void setStarving(boolean starving) {
        if (legs == null || starving == legs.hasPotionEffect(PotionEffectType.SLOWNESS)) return;
        if (starving) legs.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, PotionEffect.INFINITE_DURATION, 1, false, false, false));
        else legs.removePotionEffect(PotionEffectType.SLOWNESS);
    }

    /** Free spots next to {@code block} to reach it from: level with it, or up to 2 below (it sits on a pillar) or 1 above. */
    private static List<Block> spotsBeside(Block block) {
        List<Block> spots = new ArrayList<>();
        // Up to 2 blocks out (a small oak's leaves hang at head height right beside the trunk), nearest first.
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) for (int dy : new int[]{0, -1, 1, -2}) {
            if (dx == 0 && dz == 0) continue;
            Block b = block.getRelative(dx, dy, dz);
            if (canStandIn(b)) spots.add(b);
        }
        spots.sort(Comparator.comparingDouble(b -> b.getLocation().distanceSquared(block.getLocation())));
        return spots;
    }

    public void swing() {
        body.swingMainHand();
    }

    // Hunger from work, as the mod's cachedActionSaturationDecrease: added to the next hunger drop, at most half of it.
    private static final double ACTION = 0.2, SMALL_ACTION = 0.02; // BIG_SATURATION_FACTOR, SATURATION_DECREASE_FACTOR
    // ACTIONS_EACH_BLOCKS_WALKED: a small action every 25 of vanilla's walk distance, which grows 0.6 a block: about 42 blocks
    private static final double WALK_ACTION = 25 / 0.6;
    private double workHunger, walkedForHunger;

    /** A work action: a block dug or placed, a craft, a catch (the mod's decreaseSaturationForAction). */
    public void worked() {
        workHunger += ACTION;
    }

    /** A small one: a crush, about 42 blocks walked (the mod's decreaseSaturationForContinuousAction). */
    public void workedLittle() {
        workHunger += SMALL_ACTION;
    }

    /** The work done since last asked, and starts counting again. */
    public double takeEffort() {
        double e = workHunger;
        workHunger = 0;
        return e;
    }

    public void wander(Location center) {
        if (target != null) {
            if (near(target) || !isMoving()) {
                target = null;
                wait = ThreadLocalRandom.current().nextInt(60, 200);
            }
            return;
        }
        if (--wait > 0) return;
        Location spot = randomStandSpot(center, WANDER_RADIUS);
        if (spot != null && walk(spot)) target = spot;
        else wait = 20;
    }

    /** Walks to a random spot up to {@code range} blocks from where it stands. @return false if none was reachable. */
    public boolean walkRandom(int range) {
        return walkRandom(location(), range);
    }

    /** The same from {@code center}. */
    public boolean walkRandom(Location center, int range) {
        Location spot = randomStandSpot(center, range);
        return spot != null && walk(spot);
    }

    /** A spot it can walk to {@code min} or a little more blocks off in a random direction, or null. */
    public Block farSpot(int min) {
        if (legs == null) return null;
        Location at = legs.getLocation();
        double angle = ThreadLocalRandom.current().nextDouble(2 * Math.PI);
        Route.Result r = plan(at.getBlockX() + (int) (Math.cos(angle) * min), at.getBlockY(), at.getBlockZ() + (int) (Math.sin(angle) * min),
                (x, y, z) -> Math.hypot(x + 0.5 - at.getX(), z + 0.5 - at.getZ()) >= min);
        if (r == null || !r.reached() || r.steps().isEmpty()) return null;
        Route.Step end = r.steps().getLast();
        return at.getWorld().getBlockAt(end.x(), end.y(), end.z());
    }

    private static Location randomStandSpot(Location center, int range) {
        var rnd = ThreadLocalRandom.current();
        Block base = center.getBlock().getRelative(rnd.nextInt(-range, range + 1), 4, rnd.nextInt(-range, range + 1));
        for (int dy = 0; dy <= 8; dy++) {
            Block b = base.getRelative(0, -dy, 0);
            if (canStandIn(b)) return b.getLocation().toCenterLocation();
        }
        return null;
    }

    /** Room to stand in {@code b}, on solid ground that isn't a fence, wall or gate (1.5 tall: no mob walks there). */
    public static boolean canStandIn(Block b) {
        Material below = b.getRelative(BlockFace.DOWN).getType();
        Block head = b.getRelative(BlockFace.UP);
        return b.isPassable() && head.isPassable() && !head.isLiquid() && below.isSolid() // wading, never under water
                && !Tag.FENCES.isTagged(below) && !Tag.WALLS.isTagged(below) && !Tag.FENCE_GATES.isTagged(below)
                && !Route.dangerous(below) && !Route.dangerous(b.getType()) && !Route.dangerous(head.getType()); // a campfire is solid, fire passable: never set down on or in them
    }

    /** Walks to exactly {@code to}. @return false if no full path leads there. */
    public boolean walk(Location to) {
        if (mount != null) return rideTo(to);
        Block b = to.getBlock();
        int bx = b.getX(), by = b.getY(), bz = b.getZ();
        Route.Goal goal = (x, y, z) -> x == bx && y == by && z == bz;
        Route.Result r = plan(bx, by, bz, goal);
        if (r == null || !r.reached() || r.steps().isEmpty()) return false; // no way there, or already there
        follow(r, bx, by, bz, goal);
        return true;
    }

    /**
     * Walks to the nearest reachable free spot within 2 blocks of {@code block} (e.g. a chest or a tree).
     * @return the spot it is walking to, or null if none can be reached.
     */
    public Location walkBeside(Block block) {
        if (mount != null) return rideTo(block.getLocation().toCenterLocation()) ? block.getLocation().toCenterLocation() : null;
        Route.Goal goal = besideGoal(block);
        Route.Result r = plan(block.getX(), block.getY(), block.getZ(), goal);
        if (r == null || !r.reached()) return null; // one failed search, as before, for a far or unreachable block
        Block stop = r.steps().isEmpty() ? legs.getLocation().getBlock() : block.getWorld().getBlockAt(r.steps().getLast().x(), r.steps().getLast().y(), r.steps().getLast().z());
        Route.Goal seeing = seeingGoal(block);
        if (!seeing.accepts(stop.getX(), stop.getY(), stop.getZ())) { // it would stand behind a wall: a spot it sees the block from, if one is in reach
            Route.Result better = plan(block.getX(), block.getY(), block.getZ(), seeing);
            if (better != null && better.reached()) { r = better; goal = seeing; }
        }
        follow(r, block.getX(), block.getY(), block.getZ(), goal);
        Route.Step end = r.steps().isEmpty() ? null : r.steps().getLast();
        return end == null ? legs.getLocation() : new Location(block.getWorld(), end.x() + 0.5, end.h(), end.z() + 0.5);
    }

    /** Teleports the legs while walking (not into bed): counted, it's what better movement should make rare. */
    private void warp(Location to) {
        if (legs == null) { last = to; return; } // despawned (its chunk unloaded): it spawns there
        if (mount != null && mount.isValid() && horseRoom(to.getBlock())) { // on horseback the horse goes too, where it fits: getting off there would leave it to run back for it
            stats.teleports++;
            mount.getPathfinder().stopPathfinding();
            mount.teleport(to); // its rider stays on: Paper keeps passengers on a teleport (the old RETAIN_PASSENGERS flag)
            legs.teleport(to);
            last = to;
            return;
        }
        dismount();
        leaveCart();
        standUp();
        stats.teleports++;
        legs.teleport(to);
    }

    private boolean near(Location to) {
        return legs.getLocation().distanceSquared(to) < 1.0; // within 1 block of the target spot
    }

    // Legs are silenced (no trader chatter) and teleported bodies make no steps, so play them ourselves.
    private void footsteps(Location from, Location to) {
        if (!legs.isOnGround()) return;
        double dx = to.getX() - from.getX(), dz = to.getZ() - from.getZ();
        walked += Math.sqrt(dx * dx + dz * dz);
        if (walked < STEP_DISTANCE) return;
        walked = 0;
        var ground = to.clone().subtract(0, 0.2, 0).getBlock();
        if (ground.isEmpty()) return;
        var sounds = ground.getBlockData().getSoundGroup();
        to.getWorld().playSound(to, sounds.getStepSound(), SoundCategory.NEUTRAL,
                sounds.getVolume() * 0.15f, sounds.getPitch());
    }

    private static boolean entitiesTicking(Location at) {
        var world = at.getWorld();
        int cx = at.getBlockX() >> 4, cz = at.getBlockZ() >> 4;
        return world.isChunkLoaded(cx, cz) && world.getChunkAt(cx, cz).getLoadLevel() == Chunk.LoadLevel.ENTITY_TICKING;
    }

    private void spawn() {
        var world = last.getWorld();
        // Wandering trader: player-sized, goal-based AI (removable), no burning, not removed on peaceful.
        legs = world.spawn(last, WanderingTrader.class, l -> {
            l.setVisibleByDefault(false);
            l.setSilent(true);
            l.setInvulnerable(false); // hits on it hurt the citizen (Colony.hurt); the hits themselves are cancelled
            l.setCollidable(false);
            l.setPersistent(false); // the colony file is the source of truth, not the world save
            l.setDespawnDelay(0);
            l.addScoreboardTag(LEGS_TAG);
            var scale = l.getAttribute(org.bukkit.attribute.Attribute.SCALE);
            if (scale != null) scale.setBaseValue(Route.HEIGHT / TRADER_HEIGHT);
        });
        BY_LEGS.put(legs.getUniqueId(), this);
        Bukkit.getMobGoals().removeAllGoals(legs);
        // Paper only fully ticks mobs within ~32 blocks of a player ("entity activation range"); farther
        // away the legs would freeze mid-walk. Any potion effect makes Paper keep an entity active.
        legs.addPotionEffect(new PotionEffect(PotionEffectType.WATER_BREATHING, PotionEffect.INFINITE_DURATION, 0,
                false, false, false));
        String skinName = SKINS[skin % SKINS.length];
        boolean slim = skin >= SKINS.length;
        body = world.spawn(last, Mannequin.class, m -> {
            m.customName(Component.text(name));
            m.setCustomNameVisible(Config.current.citizens().alwaysShowNames());
            m.setDescription(statusLine());
            if (texture != null) // unsigned, as heads use them: the client loads it from Mojang's texture server
                m.setProfile(ResolvableProfile.resolvableProfile().addProperty(new com.destroystokyo.paper.profile.ProfileProperty("textures",
                        java.util.Base64.getEncoder().encodeToString(("{\"textures\":{\"SKIN\":{\"url\":\"http://textures.minecraft.net/texture/" + texture
                                + "\"" + (slim ? ",\"metadata\":{\"model\":\"slim\"}" : "") + "}}}").getBytes(java.nio.charset.StandardCharsets.UTF_8))))
                        .skinPatch(p -> p.model(slim ? SkinModel.SLIM : SkinModel.CLASSIC)).build());
            else m.setProfile(ResolvableProfile.resolvableProfile().skinPatch(p -> p
                    .body(Key.key("entity/player/" + (slim ? "slim/" : "wide/") + skinName))
                    .model(slim ? SkinModel.SLIM : SkinModel.CLASSIC)).build());
            m.setInvulnerable(false);
            // Collidable, or arrows fly through it (Paper: a non-collidable entity can't be hit by projectiles); the
            // team keeps it from pushing or being pushed.
            m.setCollidable(true);
            m.setGravity(false); // position comes from the legs every tick
            m.setPersistent(false);
            scale(m);
        });
        team(colour).addEntity(body);
        target = null;
        wait = 20;
    }

    public void despawn() {
        dismount();
        leaveCart();
        for (Block b : opened) // doors and fence gates it opened
            if (toggles(b) && b.getBlockData() instanceof org.bukkit.block.data.Openable d && d.isOpen()) { d.setOpen(false); b.setBlockData(d); }
        opened.clear();
        if (body != null && bed != null) Nms.wake(body); // else the bed stays marked occupied
        if (chair != null) chair.remove();
        chair = null;
        if (icon != null) icon.remove();
        icon = null;
        if (body != null) { team(colour).removeEntity(body); body.remove(); }
        if (legs != null) { BY_LEGS.remove(legs.getUniqueId()); legs.remove(); }
        body = null;
        legs = null;
    }
}
