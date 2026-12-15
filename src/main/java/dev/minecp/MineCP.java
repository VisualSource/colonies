package dev.minecp;

import dev.minecp.build.Hammers;
import dev.minecp.build.BuildOrder;
import dev.minecp.build.MapBorders;
import dev.minecp.build.Placement;
import dev.minecp.citizen.Colonist;
import dev.minecp.build.Border;
import dev.minecp.colony.Action;
import dev.minecp.colony.Attackers;
import dev.minecp.colony.ClaimMap;
import dev.minecp.colony.Claims;
import dev.minecp.colony.Colony;
import dev.minecp.colony.Grave;
import dev.minecp.colony.Hut;
import dev.minecp.job.Job;
import dev.minecp.logistics.Rack;
import dev.minecp.menu.Menus;
import dev.minecp.menu.Teaching;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.block.structure.StructureRotation;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** The plugin: colonies by owner, their ticks and saves, and the world events on their huts, graves and citizens. */
public class MineCP extends JavaPlugin implements Listener { // not final: the server tests (src/serverTest) extend it
    /**
     * The namespace of MineCP's tags, recipes, structures and advancements. Fixed, not the plugin's name ("Colonies"),
     * because the converted data packs, item tags and the resource pack are written with it.
     */
    public static final String NAMESPACE = "minecp";

    // Every colony is saved on this timer: citizens move and get hungry every tick, so a "changed" flag would always be set.
    private static final long AUTOSAVE_TICKS = 20 * 30;
    private final Map<UUID, Colony> colonies = new HashMap<>(); // by owner
    public final ClaimMap claims = new ClaimMap();
    private final Set<String> tickFailed = new HashSet<>(); // colony id, error and where it was thrown: each logged once
    private final Set<UUID> saveFailed = new HashSet<>();
    public final Items items = new Items(this);
    private final MapBorders mapBorders = new MapBorders(this);
    Saves saves;
    final Menus menus = new Menus(this);
    public final Teaching teaching = new Teaching(this);
    public final GuardTools guardTools = new GuardTools(this);
    public final Flags flags = new Flags(this);
    final Scrolls scrolls = new Scrolls(this);
    public final Scepters scepters = new Scepters(this);
    public final ColonySigns colonySigns = new ColonySigns(this);
    private final Placement placement = new Placement(this);
    private final Border border = new Border(this);
    private final Founding founding = new Founding(this);
    private final dev.minecp.build.Goggles goggles = new dev.minecp.build.Goggles(this);
    final Protection protection = new Protection(this);
    private final SlowBreaking slowBreaking = new SlowBreaking(this);
    private final ChunkLoading chunkLoading = new ChunkLoading(this);

    /** The config's names and skins, added to the built-in ones. */
    private void citizenLooks(org.bukkit.configuration.file.FileConfiguration cfg) {
        for (var list : java.util.Map.of("female", Colony.FEMALE, "male", Colony.MALE, "last", Colony.LAST).entrySet())
            for (String n : cfg.getStringList("citizens.names." + list.getKey()))
                if (!n.isBlank() && !list.getValue().contains(n.strip())) list.getValue().add(n.strip());
        for (var m : cfg.getMapList("citizens.skins")) {
            String texture = String.valueOf(m.get("texture")).strip(), arms = String.valueOf(m.get("arms")), sex = String.valueOf(m.get("sex"));
            texture = texture.substring(texture.lastIndexOf('/') + 1).toLowerCase(); // the whole link works too
            if (!texture.matches("[0-9a-f]{32,64}") || !arms.matches("slim|wide") || !sex.matches("female|male")) {
                getLogger().warning("citizens.skins: skipping " + m + " (needs texture: <hash>, arms: slim or wide, sex: female or male).");
                continue;
            }
            dev.minecp.citizen.Colonist.EXTRA_SKINS.add(new dev.minecp.citizen.Colonist.Skin(texture, arms.equals("slim"), sex.equals("female")));
        }
    }

    @Override
    public void onEnable() {
        Colony.log = getLogger();
        saveDefaultConfig();
        var cfg = getConfig();
        Claims.initialSize = cfg.getInt("claims.initial-size", Claims.initialSize);
        Claims.minDistance = cfg.getInt("claims.min-distance", Claims.minDistance);
        Claims.maxSize = cfg.getInt("claims.max-size", Claims.maxSize);
        protection.enabled = cfg.getBoolean("protection.enabled", true);
        chunkLoading.enabled = cfg.getBoolean("chunk-loading.enabled", true);
        chunkLoading.minutes = Math.clamp(cfg.getInt("chunk-loading.minutes", 20), 1, 1440);
        chunkLoading.strictness = Math.clamp(cfg.getInt("chunk-loading.strictness", 3), 1, 15);
        dev.minecp.colony.Attackers.pvp = cfg.getBoolean("pvp.enabled", false);
        dev.minecp.job.Miner.luckyChance = Math.clamp(cfg.getInt("miner.lucky-ore-chance", 1), 0, 100);
        dev.minecp.colony.Attackers.colonyOf = this::colonyOfCitizen;
        dev.minecp.colony.Raids.enabled = cfg.getBoolean("raids.enabled", true);
        dev.minecp.colony.Raids.breakDoors = cfg.getBoolean("raids.break-doors", true);
        dev.minecp.colony.Raids.breakBlocks = cfg.getBoolean("raids.break-blocks", true);
        dev.minecp.colony.Raids.skyRaiders = cfg.getBoolean("raids.sky-raiders", false);
        dev.minecp.colony.Raids.difficulty = Math.clamp(cfg.getInt("raids.difficulty", 5), 0, 10);
        dev.minecp.colony.Raids.maxRaiders = Math.clamp(cfg.getInt("raids.max-raiders", 80), 6, 400);
        dev.minecp.colony.Raids.averageNights = Math.clamp(cfg.getInt("raids.average-nights", 14), 1, 50);
        dev.minecp.colony.Raids.minimumNights = Math.clamp(cfg.getInt("raids.minimum-nights", 10), 1, 30);
        try {
            protection.explosions = Protection.Explosions.valueOf(cfg.getString("protection.explosions", "everything").toUpperCase());
        } catch (IllegalArgumentException e) {
            getLogger().warning("protection.explosions must be everything, entities, players or nothing; using everything.");
        }
        citizenLooks(cfg);
        // MineColonies' server config, its defaults and ranges.
        dev.minecp.job.Lumberjack.maxTreeLogs = Math.clamp(cfg.getInt("gameplay.max-tree-size", 400), 1, 1000);
        dev.minecp.colony.Colony.foodModifier = Math.clamp(cfg.getDouble("gameplay.food-modifier", 1), 0.1, 100);
        dev.minecp.colony.Colony.alwaysWorkInRain = cfg.getBoolean("gameplay.workers-always-work-in-rain", false);
        dev.minecp.job.Guard.damageMultiplier = Math.clamp(cfg.getDouble("gameplay.guard-damage-multiplier", 1), 0.1, 15);
        dev.minecp.job.Guard.healthMultiplier = Math.clamp(cfg.getDouble("gameplay.guard-health-multiplier", 1), 0.1, 5);
        dev.minecp.citizen.HuntCitizens.enabled = cfg.getBoolean("gameplay.mobs-attack-citizens", true);
        dev.minecp.build.Placement.infiniteSupplies = cfg.getBoolean("gameplay.infinite-supplies", false);
        dev.minecp.build.Placement.noRestrictions = cfg.getBoolean("gameplay.no-supply-placement-restrictions", false);
        dev.minecp.colony.ClaimMap.otherDimensions = cfg.getBoolean("colonies.other-dimensions", true);
        Founding.infiniteColonies = cfg.getBoolean("colonies.infinite", false);
        dev.minecp.colony.ClaimMap.minFromSpawn = Math.clamp(cfg.getInt("colonies.min-distance-from-spawn", 0), 0, 1000);
        dev.minecp.colony.ClaimMap.maxFromSpawn = Math.max(1000, cfg.getInt("colonies.max-distance-from-spawn", 30_000));
        dev.minecp.colony.Colony.startingCitizens = Math.clamp(cfg.getInt("citizens.initial-amount", 4), 1, 10);
        dev.minecp.colony.Colony.citizenMax = Math.clamp(cfg.getInt("citizens.max-per-colony", 250), 25, 500);
        dev.minecp.colony.Sickness.diseaseModifier = Math.clamp(cfg.getInt("citizens.disease-modifier", 5), 1, 100);
        dev.minecp.citizen.Colonist.nameAlwaysShown = cfg.getBoolean("citizens.always-show-names", true);
        dev.minecp.research.Studies.creativeCompletion = cfg.getBoolean("research.creative-completion", true);
        dev.minecp.research.Studies.resetCount = Math.max(0, cfg.getInt("research.reset-cost.amount", 1));
        String resetName = cfg.getString("research.reset-cost.item", "ancient_tome");
        Material resetItem = resetName.equals("ancient_tome") ? null : Material.matchMaterial(resetName);
        boolean ok = resetName.equals("ancient_tome") || resetItem != null && resetItem.isItem();
        dev.minecp.research.Studies.resetItem = ok ? resetItem : null;
        if (!ok) getLogger().warning("research.reset-cost.item isn't an item; using ancient_tome.");
        dev.minecp.research.Studies.clipboard = items::isClipboard;
        dev.minecp.colony.GuardPost.banner = (item, hut) -> items.rallying(item) && items.bannerHuts(item).contains(hut.block);
        Advancements.check(getLogger());
        items.addRecipes();
        saves = new Saves(new File(getDataFolder(), "colonies"), getLogger());
        saves.loadAll(colonies);
        colonies.values().forEach(this::hook);
        reindex();
        getServer().getPluginManager().registerEvents(this, this);
        for (org.bukkit.World w : getServer().getWorlds()) w.getEntities().forEach(dev.minecp.citizen.HuntCitizens::add); // loaded before us: no add-to-world event
        getServer().getPluginManager().registerEvents(protection, this);
        getServer().getPluginManager().registerEvents(items, this);
        getServer().getPluginManager().registerEvents(new ChestNames(this), this);
        getServer().getPluginManager().registerEvents(teaching, this);
        getServer().getPluginManager().registerEvents(new Gates(this), this);
        getServer().getPluginManager().registerEvents(guardTools, this);
        getServer().getPluginManager().registerEvents(flags, this);
        getServer().getPluginManager().registerEvents(scrolls, this);
        getServer().getPluginManager().registerEvents(scepters, this);
        getServer().getPluginManager().registerEvents(colonySigns, this);
        getServer().getPluginManager().registerEvents(new Decorations(this), this);
        getServer().getPluginManager().registerEvents(placement, this);
        getServer().getPluginManager().registerEvents(border, this);
        getServer().getPluginManager().registerEvents(founding, this);
        getServer().getPluginManager().registerEvents(goggles, this);
        getServer().getPluginManager().registerEvents(new Hammers(this), this);
        getServer().getPluginManager().registerEvents(mapBorders, this);
        getServer().getScheduler().runTaskTimer(this, border::tick, 10L, 10L);
        getServer().getScheduler().runTaskTimer(this, goggles::tick, 10L, 10L);
        getServer().getScheduler().runTaskTimer(this, scepters::tick, 10L, 10L);
        getServer().getScheduler().runTaskTimer(this, chunkLoading::tick, ChunkLoading.PERIOD, ChunkLoading.PERIOD);
        registerCommand("colonies", "Colonies commands.", new Commands(this));
        getServer().getScheduler().runTaskTimer(this, () -> colonies.values().forEach(c -> {
            try {
                c.tick();
            } catch (RuntimeException e) { // one colony's bug must not stop the others; each different error logged once, not every tick
                var at = e.getStackTrace().length > 0 ? e.getStackTrace()[0].toString() : "";
                if (tickFailed.add(c.id + " " + e.getClass().getName() + " " + at)) getLogger().log(java.util.logging.Level.SEVERE, "Colony " + c.name + " failed to tick", e);
            }
        }), 1L, 1L);
        getServer().getScheduler().runTaskTimer(this, () -> colonies.values().forEach(Colony::tape), 20L, 20L);
        getServer().getScheduler().runTaskTimer(this, this::saveAll, AUTOSAVE_TICKS, AUTOSAVE_TICKS);
        getServer().getScheduler().runTaskTimer(this, this::borderTitles, 10L, 10L);
        getServer().getScheduler().runTaskTimer(this, this::itemCounts, 40L, 40L); // the mod's decorators update every 40 ticks
        if (dev.minecp.colony.Attackers.pvp) getServer().getScheduler().runTaskTimer(this, this::guardsAbroad, 10L, 10L);
        getServer().getPluginManager().registerEvents(slowBreaking, this);
        getServer().getScheduler().runTaskTimer(this, slowBreaking::tick, 1L, 1L);
        startupReport();
    }

    /** What an admin checks first when something is off: what loaded, and whether the style data packs are there. */
    private void startupReport() {
        List<String> styles = Colony.styles();
        getLogger().info("Colonies " + getPluginMeta().getVersion() + ": " + colonies.size() + " colonies, "
                + colonies.values().stream().mapToInt(c -> c.colonists.size()).sum() + " citizens; styles installed: "
                + (styles.isEmpty() ? "none" : String.join(", ", styles)) + "; raids " + (dev.minecp.colony.Raids.enabled ? "on" : "off")
                + ", protection " + (protection.enabled ? "on" : "off") + ".");
        if (styles.isEmpty())
            getLogger().severe("No style data packs are installed (world/datapacks/minecp-<style>): no hut can be placed or built.");
        else if (!styles.contains(Colony.DEFAULT_STYLE))
            getLogger().warning("The default style " + Colony.DEFAULT_STYLE + " isn't installed: new colonies get it and can't build until they pick another.");
        for (Colony c : colonies.values())
            if (!styles.contains(c.style)) getLogger().warning("Colony " + c.where() + " uses the style " + c.style + ", which isn't installed.");
    }

    private final Map<java.util.UUID, Colony> standingIn = new java.util.HashMap<>(); // the colony each player was last in

    /**
     * Twice a second: a title for players who cross a colony's border, unless they are its owner or an officer, or
     * its Town Hall turned them off (the mod's ENTER_LEAVE_MESSAGES, which it sends as a chat message).
     */
    private void borderTitles() {
        standingIn.keySet().removeIf(id -> getServer().getPlayer(id) == null); // gone offline
        for (Player p : getServer().getOnlinePlayers()) {
            Colony now = claims.colonyAt(p.getLocation()), was = standingIn.get(p.getUniqueId());
            if (now == was) continue;
            standingIn.put(p.getUniqueId(), now);
            boolean leaving = shows(was, p), entering = shows(now, p);
            if (!leaving && !entering) continue;
            // one title: straight from one colony into another names both (the mod sends both messages)
            // the short line big, the colony's name (a player's, which can be long) in the smaller subtitle
            p.showTitle(net.kyori.adventure.title.Title.title(Component.text(entering ? "Entering colony" : "Leaving colony", NamedTextColor.GOLD),
                    Component.text(entering ? now.name + (leaving ? " (leaving " + was.name + ")" : "") : was.name)));
        }
    }

    /** Guards on another colony's land with the player they follow or rally to: an attack (the mod checks as they enter each chunk). */
    private void guardsAbroad() {
        for (Colony c : colonies.values()) for (Job j : c.jobs) {
            if (!(j instanceof dev.minecp.job.Guard)) continue;
            Colonist w = c.worker(j);
            Player leader = w == null || w.living() == null ? null : j.hut.post.leader();
            Colony at = leader == null ? null : claims.colonyAt(w.location());
            if (at != null && at != c) at.attackers.join(leader, w, c);
        }
    }

    /** The colony whose citizen's body or legs this is, or null (visitors aren't citizens). */
    Colony colonyOfCitizen(org.bukkit.entity.Entity e) {
        for (Colony c : colonies.values()) if (c.colonistOf(e) != null) return c;
        return null;
    }

    /** Whether {@code c} shows its border titles to {@code p}: switched on, and not one of its managers (the mod's). */
    private boolean shows(Colony c, Player p) {
        return c != null && colonies.containsValue(c) && c.setting(dev.minecp.colony.Settings.ENTER_LEAVE) && !c.isManager(p.getUniqueId());
    }

    @Override
    public void onDisable() {
        placement.endAll();
        border.endAll();
        goggles.endAll();
        flags.endAll();
        saveAll();
        saves.finish();
        colonies.values().forEach(Colony::despawn);
    }

    void saveAll() {
        for (Colony c : colonies.values()) {
            try {
                save(c);
            } catch (RuntimeException e) { // one colony's bug must not stop the others saving; logged once
                if (saveFailed.add(c.id)) getLogger().log(java.util.logging.Level.SEVERE, "Colony " + c.name + " failed to save", e);
            }
        }
    }

    public void save(Colony c) {
        if (colonies.get(c.id) != c) return; // disbanded while one of its menus was still open: don't bring its file back
        saves.save(c);
    }

    /** Every colony. */
    public java.util.Collection<Colony> allColonies() {
        return colonies.values();
    }

    /** The colony with this id (Colony.id), or null. */
    public Colony colony(UUID id) {
        return colonies.get(id);
    }

    /** How far {@code at} is from the colony's center across the ground. */
    static double groundDistance(Colony c, Location at) {
        return Math.hypot(c.center.getX() - at.getBlockX(), c.center.getZ() - at.getBlockZ());
    }

    /** The colony whose center is nearest across the ground in this world, or null (the mod's getClosestColony). */
    Colony closestColony(Location at) {
        Colony closest = null;
        double best = Double.MAX_VALUE;
        for (Colony c : colonies.values()) {
            if (c.world() != at.getWorld()) continue;
            double d = groundDistance(c, at);
            if (d < best) { best = d; closest = c; }
        }
        return closest;
    }

    /** The colony {@code p} owns, or null. */
    public Colony colonyOf(Player p) {
        for (Colony c : colonies.values()) if (c.ownedBy(p.getUniqueId())) return c;
        return null;
    }

    /** Any colony's claims changed: work out again which colony owns each chunk. */
    private void reindex() {
        claims.update(colonies.values());
    }

    /** The colony one of whose huts (town hall included) is this block. */
    public Colony colonyAt(Block block) {
        for (Colony c : colonies.values()) if (c.hutAt(block) != null) return c;
        return null;
    }

    /** What the plugin hears from a colony: claims changes and milestones. */
    private void hook(Colony c) {
        c.onClaimsChanged = this::reindex;
        c.claimMap = claims;
        c.connections.colonies = colonies::get;
        c.milestones = Advancements.forColony(c);
    }

    /**
     * The mod's "Pick up building": a hut not built yet, or taken down, goes into {@code p}'s inventory as its item,
     * keeping its level, to place elsewhere; what its chest held drops there, as when it is broken. @return why not, or null.
     */
    public String pickUp(Player p, Colony c, Hut hut) {
        String problem = c.pickUpProblem(hut);
        if (problem != null) return problem;
        if (!p.getInventory().addItem(items.hutItem(hut.type, hut.level)).isEmpty()) return "Your inventory is full."; // the mod's: nothing happens
        var at = hut.block.getLocation().toCenterLocation();
        for (ItemStack i : Job.takeContents(hut.block)) at.getWorld().dropItemNaturally(at, i);
        hut.block.setType(Material.AIR);
        c.removeHut(hut);
        save(c);
        return null;
    }

    public Colony graveColony(Block b) {
        for (Colony c : colonies.values()) if (c.graveAt(b) != null) return c;
        return null;
    }

    /**
     * The data packs were reloaded: diseases are read again (the mod's DiseasesListener), and the sick get the new
     * version of theirs, so they and the healer agree on its cure (ours: one no pack has any more stays as it was).
     */
    @EventHandler
    public void onResourcesReloaded(io.papermc.paper.event.server.ServerResourcesReloadedEvent e) {
        dev.minecp.citizen.Disease.reload();
        colonies.values().forEach(Colony::diseasesReloaded);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (e instanceof dev.minecp.build.Placement.Asked) return; // the build tool asking; it does the placing itself
        Hut.Type type = items.hutType(e.getItemInHand());
        if (type == null) return;
        Player p = e.getPlayer();
        Block at = e.getBlockPlaced();
        Colony c = claims.colonyAt(at.getLocation());
        String style = c == null ? Colony.DEFAULT_STYLE : c.style;
        int[] box = c != null && type.isBuilding() ? BuildOrder.footprint(type.structure(style, 1), at, null, false) : null; // a town hall's isn't checked
        String problem = placeProblem(p, type, at, box, false);
        if (problem != null) {
            e.setCancelled(true);
            p.sendMessage(Component.text(problem, NamedTextColor.RED));
        }
    }

    /** A hut or rack placed: registered last (MONITOR), once no plugin or protection has undone the placement. */
    @EventHandler(ignoreCancelled = true, priority = org.bukkit.event.EventPriority.MONITOR)
    public void onPlaced(BlockPlaceEvent e) {
        if (e instanceof dev.minecp.build.Placement.Asked || !e.canBuild()) return;
        if (Rack.is(e.getItemInHand())) { // item data doesn't carry over to the block
            Rack.tag(e.getBlockPlaced());
            Colony c = claims.colonyAt(e.getBlockPlaced().getLocation()); // colony land (colonyAt finds hut blocks only)
            dev.minecp.logistics.Warehouse wh = c == null ? null : c.warehouse();
            Boolean added = wh == null ? null : wh.addRack(e.getBlockPlaced());
            if (added == null) return;
            save(c);
            if (!added) e.getPlayer().sendMessage(Component.text("This rack isn't warehouse storage yet: each storage upgrade (1 emerald block, in the Warehouse menu at level 5) "
                    + "makes room for more, and racks already placed count as soon as there is room.", NamedTextColor.YELLOW));
            else if (wh.hut.addedRacks.contains(e.getBlockPlaced()))
                e.getPlayer().sendMessage(Component.text("Rack added to the warehouse's storage (" + wh.racksCounted() + " of " + wh.racksAllowed() + ")."));
            return;
        }
        Hut.Type type = items.hutType(e.getItemInHand());
        if (type != null) placed(e.getPlayer(), type, e.getBlockPlaced(), Hut.Placing.byHand(items.hutLevel(e.getItemInHand())));
    }

    /**
     * Why {@code p} can't put a {@code type} hut at {@code at}, or null if it can (the mod's rules). A town hall goes
     * anywhere outside a colony (Founding), or in one without; any other hut goes inside a colony's claimed chunks, its whole building too ({@code box}:
     * minX, maxX+1, minZ, maxZ+1, or null), and joins that colony. {@code tool}: placed with the build tool (MANAGE_HUTS),
     * else by hand (PLACE_HUTS).
     */
    public String placeProblem(Player p, Hut.Type type, Block at, int[] box, boolean tool) {
        Colony c = claims.colonyAt(at.getLocation());
        // Outside every colony a Town Hall is just its block until right-clicked, which founds the colony (Founding);
        // inside one, it becomes the town hall of a colony that has none (the mod's: one per colony).
        if (type == Hut.Type.TOWN_HALL && c == null) return null;
        if (c == null) return "Place it inside a colony's border: its claimed chunks (wear Build Goggles to see it).";
        if (!c.permissions.has(p, tool ? Action.MANAGE_HUTS : Action.PLACE_HUTS))
            return "You can't place huts in " + c.name + ".";
        if (type.unique && c.hut(type) != null) return c.name + " already has a " + type.title + ".";
        if (type == Hut.Type.NETHER_WORKER && at.getWorld().getEnvironment() == org.bukkit.World.Environment.NETHER) return "A Nether Mine can't be placed in the Nether."; // the mod breaks it
        String locked = c.research.lockReason(type); // the mod's research unlocks for some huts
        if (locked != null) return locked;
        if (box != null && !claims.ownsAll(c, at.getWorld(), box)) return "The " + type.title + "'s building would reach outside " + c.name + "'s border.";
        return null;
    }

    /**
     * Registers a hut block just put at {@code at}, by hand or with the build tool ({@code how}). Check
     * {@link #placeProblem} first. Outside every colony a Town Hall waits to be founded (Founding).
     */
    public void placed(Player p, Hut.Type type, Block at, Hut.Placing how) {
        Colony c = claims.colonyAt(at.getLocation()); // the colony whose land it is on, which may not be the placer's own
        if (type == Hut.Type.TOWN_HALL && c == null) { // founded when right-clicked (Founding), as the mod's
            founding.pending(at, how);
            p.sendMessage(Component.text("Town Hall placed. Right-click it to found your colony.", NamedTextColor.GREEN));
            return;
        }
        Hut hut = c.addHut(type, at);
        p.sendMessage(Component.text(switch (type) {
            case TOWN_HALL -> c.name + " has a Town Hall again. Right-click it to build it.";
            case FIELD -> "Field placed. Right-click it to choose the crop and the size of the field.";
            case POST_BOX -> "Postbox placed. Right-click it to order items from the warehouse.";
            case STASH -> "Stash placed. Couriers take what you put in it to the warehouse"
                    + (c.warehouse() == null ? ", once the colony has one (level 1 or higher)." : ".");
            default -> type.title + " placed. Right-click it to build it.";
        }, NamedTextColor.GREEN));
        if (type == Hut.Type.POST_BOX || type == Hut.Type.STASH) Advancements.award(p, Advancements.POST_AND_STASH, type == Hut.Type.POST_BOX ? "postbox" : "stash");
        ChestNames.name(at, type.title); // only chests take it: not the town hall's bell or a field's hay bale
        c.place(hut, how);
        save(c);
    }

    /**
     * Founds {@code p}'s colony on a Town Hall placed at {@code at} (Founding checked the rules): the Town Hall is its
     * first hut, turned, versioned and styled as it was placed; its style becomes the colony's, as the mod's.
     */
    void found(Player p, String name, Block at, Hut.Placing placed) {
        Colony c = found(p.getUniqueId(), name, at, placed);
        Advancements.award(p, "minecolonies/place_townhall");
        getLogger().info("Colony " + c.where() + " founded by " + p.getName() + ".");
        p.playSound(p.getLocation(), org.bukkit.Sound.BLOCK_CAMPFIRE_CRACKLE, 2.5f, 0.8f); // the mod's sound
        // the mod's dragon breath particles at the town hall; how many and how spread out are ours
        at.getWorld().spawnParticle(org.bukkit.Particle.DRAGON_BREATH, at.getLocation().toCenterLocation(), 30, 0.5, 0.5, 0.5, 0.02);
        p.sendMessage(Component.text(c.name + " founded! The first citizens will move in at the town hall over the next few minutes.", NamedTextColor.GREEN));
    }

    /** The part of founding that needs no player (the server tests found colonies with it too). */
    Colony found(UUID owner, String name, Block at, Hut.Placing placed) {
        Colony c = Colony.found(owner, name, at);
        colonies.put(c.id, c);
        hook(c);
        c.place(c.townHall(), placed);
        c.style = c.townHall().style; // its style becomes the colony's, as the mod's (by hand: the default)
        reindex();
        save(c);
        return c;
    }

    /**
     * Deletes a colony (the mod's deleteColony): its citizens go, and what they and its jobs carried and its graves held
     * drops; its hut blocks go, as the mod's, what their chests held dropping (ours: the mod's are just removed); with
     * {@code buildings}, its huts' buildings are taken down too (the mod's deconstruct), else they stand empty. Its land is free.
     */
    void delete(Colony c, String by, boolean buildings) {
        c.despawn(); // first: serving food and meals go back into their chests
        c.jobs.forEach(Job::dropCarried); // what jobs hold beyond their workers' inventories (a knight's armor, food on its way)
        for (var x : c.colonists) for (ItemStack i : x.takeInventory()) x.location().getWorld().dropItemNaturally(x.location(), i); // citizens' own
        c.graves.forEach(Grave::dropAll); // grave contents only live in the colony
        for (Hut h : List.copyOf(c.huts)) {
            if (buildings && h.level > 0 && !h.deconstructed && h.builtStyle != null) {
                BuildOrder standing = h.built();
                if (standing != null) for (BuildOrder.Step st : standing.removal().steps) {
                    var where = st.block().getLocation().toCenterLocation(); // a chest's or rack's items drop first, as the builder's
                    for (ItemStack i : Job.takeContents(st.block())) where.getWorld().dropItemNaturally(where, i);
                    st.block().setType(Material.AIR, false);
                }
            }
            var at = h.block.getLocation().toCenterLocation();
            for (ItemStack i : Job.takeContents(h.block)) at.getWorld().dropItemNaturally(at, i);
            h.block.setType(Material.AIR);
        }
        getLogger().info("Colony " + c.where() + " deleted by " + by + (buildings ? " with its buildings" : "") + " (" + c.colonists.size() + " citizens).");
        colonies.remove(c.id);
        for (Colony o : colonies.values()) o.connections.forget(c.id);
        saves.delete(c.id);
        reindex(); // its land is free
    }

    /** Colonists walk their fields; vanilla would let their jumps trample the farmland. */
    @EventHandler(ignoreCancelled = true)
    public void onTrample(org.bukkit.event.entity.EntityInteractEvent e) {
        if (e.getBlock().getType() == Material.FARMLAND && e.getEntity().getScoreboardTags().contains(Colonist.LEGS_TAG)) e.setCancelled(true);
    }

    /** Citizens don't go through portals (a Nether Mine's, on their way past). */
    @EventHandler(ignoreCancelled = true)
    public void onPortal(io.papermc.paper.event.entity.EntityPortalReadyEvent e) {
        if (e.getEntity() instanceof org.bukkit.entity.Mannequin || e.getEntity().getScoreboardTags().contains(Colonist.LEGS_TAG)) e.setCancelled(true);
    }

    /**
     * A rack drops as a Storage Rack, not a plain chest. Turning off its drops also stops its contents spilling, so
     * they are taken out and dropped here (emptied first, so nothing drops twice).
     */
    @EventHandler(ignoreCancelled = true, priority = org.bukkit.event.EventPriority.HIGH)
    public void onBreakRack(BlockBreakEvent e) {
        if (!Rack.is(e.getBlock()) || colonyAt(e.getBlock()) != null || !e.isDropItems()) return;
        e.setDropItems(false);
        Location at = e.getBlock().getLocation().toCenterLocation();
        for (ItemStack it : Job.takeContents(e.getBlock())) e.getBlock().getWorld().dropItemNaturally(at, it);
        if (e.getPlayer().getGameMode() != org.bukkit.GameMode.CREATIVE) e.getBlock().getWorld().dropItemNaturally(at, Rack.item());
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Colony c = colonyAt(e.getBlock());
        if (c == null) return;
        Player p = e.getPlayer();
        Hut hut = c.hutAt(e.getBlock());
        // BREAK_HUTS, as the mod's, the town hall too; and who attacks the colony in PvP mode may break its town hall.
        boolean may = protection.may(p, c, Action.BREAK_HUTS) || hut.type == Hut.Type.TOWN_HALL && c.attackers.attacking(p);
        if (!may) {
            e.setCancelled(true);
            protection.deny(p, c, Action.BREAK_HUTS);
            return;
        }
        e.setDropItems(false);
        var at = e.getBlock().getLocation();
        if (hut.type != Hut.Type.TOWN_HALL || !Attackers.pvp) { // the mod's: the colony goes on without it
            if (hut.block.getState(false) instanceof Container ct) { // drop contents ourselves, then empty it, so they can never drop twice
                for (ItemStack item : ct.getInventory().getContents()) if (item != null) at.getWorld().dropItemNaturally(at, item);
                ct.getInventory().clear();
            }
            c.removeHut(hut);
            save(c);
            at.getWorld().dropItemNaturally(at, items.hutItem(hut.type));
            p.sendMessage(Component.text(hut.type == Hut.Type.TOWN_HALL
                    ? "Town Hall removed. " + c.name + " goes on without one, but nobody moves in until a new Town Hall is placed in it."
                    : hut.type.title + " removed.", NamedTextColor.YELLOW));
            return;
        }
        // The mod's PvP mode: breaking the town hall ends the colony.
        c.tell(p.getName() + " broke the Town Hall: " + c.name + " is lost.");
        delete(c, p.getName(), false);
        at.getWorld().dropItemNaturally(at, items.hutItem(Hut.Type.TOWN_HALL));
        p.sendMessage(Component.text(c.name + " was destroyed.", NamedTextColor.YELLOW));
    }

    /** Right-click opens the colony menus; sneak + right-click keeps the normal action (open chest, ring bell). */
    @EventHandler
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND) return;
        if (items.isBuildTool(e.getItem()) || items.supplyKind(e.getItem()) != null) return; // the build tool and supplies (Placement)
        if (items.isGuardScepter(e.getItem()) || items.isRallyBanner(e.getItem())) return; // GuardTools
        if (Scrolls.kind(e.getItem()) != null || Scepters.kind(e.getItem()) != null) return; // Scrolls, Scepters
        Colony c = colonyAt(e.getClickedBlock());
        if (c == null) return;
        Player p = e.getPlayer();
        ItemStack held = e.getItem();
        if (items.isClipboard(held) || items.isResourceScroll(held)) { // binds it to this colony (the mod: any hut / the Builder's Hut)
            e.setCancelled(true);
            if (!mayAccess(p, c)) return;
            Hut hut = c.hutAt(e.getClickedBlock());
            if (items.isResourceScroll(held) && hut.type != Hut.Type.BUILDER) {
                p.sendMessage(Component.text("A resource scroll links only to a Builder's Hut.", NamedTextColor.RED));
                return;
            }
            items.bind(held, c, hut.block);
            p.sendMessage(Component.text(items.isClipboard(held) ? "Noting the requests of " + c.name + " on the clipboard."
                    : "Linked to the Builder's Hut of " + c.name + ".", NamedTextColor.GREEN));
            return;
        }
        if (items.isColonyMap(held)) {
            e.setCancelled(true);
            Integer last = mapClicks.put(p.getUniqueId(), getServer().getCurrentTick());
            if (last != null && getServer().getCurrentTick() - last <= MAP_CLICK_GAP) return; // still held down: one switch per click
            if (!mayAccess(p, c)) return;
            var map = mapBorders.next(c, held);
            p.getInventory().setItemInMainHand(items.colonyMap(c, map).asQuantity(held.getAmount()));
            save(c); // its maps' numbers
            p.sendMessage(Component.text("This is now a map of " + c.name + ", " + MapBorders.across(map) + " blocks across.", NamedTextColor.GREEN));
            return;
        }
        // The block's own use (a chest), which Protection checks: sneaking, and always for a stash, which opens as the mod's.
        if (p.isSneaking() || c.hutAt(e.getClickedBlock()).type == Hut.Type.STASH) return;
        e.setCancelled(true);
        Hut hut = c.hutAt(e.getClickedBlock());
        if (hut.type == Hut.Type.GATE_HOUSE && hut.level > 0 && !c.permissions.has(p, Action.ACCESS_HUTS)) { // the mod's: it shows everyone where it leads
            menus.travel(p, c, hut);
            return;
        }
        if (!mayAccess(p, c)) return;
        menus.hut(p, c, hut);
    }

    /** Ours: a held right-click repeats every 4 ticks, which would flip a Colony Map back and forth; the button must be let go first. */
    private static final int MAP_CLICK_GAP = 6;
    private final Map<UUID, Integer> mapClicks = new HashMap<>(); // each player's last right-click of a hut with a Colony Map, by server tick

    /** Hut menus, citizens and the clipboard and scroll need ACCESS_HUTS; says so if not. */
    private boolean mayAccess(Player p, Colony c) {
        if (c.permissions.has(p, Action.ACCESS_HUTS)) return true;
        protection.deny(p, c, Action.ACCESS_HUTS);
        return false;
    }

    /** A clipboard or resource scroll used anywhere but on a hut shows its list (on a hut it binds: onInteract). */
    @EventHandler
    public void onUseNote(PlayerInteractEvent e) {
        var a = e.getAction();
        if (e.getHand() != EquipmentSlot.HAND || !(a == org.bukkit.event.block.Action.RIGHT_CLICK_AIR
                || a == org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK && colonyAt(e.getClickedBlock()) == null)) return;
        ItemStack held = e.getItem();
        if (items.isColonyMap(held) && held.getType() != Material.FILLED_MAP) { // not a colony's yet
            if (e.getClickedBlock() == null || !Protection.interactable(e.getClickedBlock())) e.getPlayer().sendMessage(Component.text("Right-click a hut of a colony to map it first.", NamedTextColor.RED));
            return;
        }
        boolean clipboard = items.isClipboard(held);
        if (!clipboard && !items.isResourceScroll(held)) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        UUID owner = items.boundTo(held);
        Colony c = owner == null ? null : colonies.get(owner);
        if (c == null) {
            p.sendMessage(Component.text(clipboard ? "Right-click a hut of a colony to note its requests first."
                    : "Right-click a Builder's Hut to link the scroll first.", NamedTextColor.RED));
            return;
        }
        if (!mayAccess(p, c)) return;
        if (clipboard) menus.clipboard(p, c);
        else menus.resourceScroll(p, c, items.scrollHut(held));
    }

    /**
     * Each online player's clipboards and colony maps show their counts (the mod's decorators): a clipboard every request
     * waiting for a player (postbox stock too, whatever its toggle, as the mod's), a colony map the citizens with an important or blocking line.
     */
    private void itemCounts() {
        for (Player p : getServer().getOnlinePlayers()) {
            var inv = p.getInventory();
            for (int slot = 0; slot < inv.getSize(); slot++) {
                ItemStack i = inv.getItem(slot);
                if (i == null) continue;
                boolean changed;
                if (items.isClipboard(i)) {
                    Colony c = colony(items.boundTo(i));
                    changed = items.showCount(i, "Clipboard", c == null ? 0 : (int) c.requests.all().stream()
                            .filter(r -> r.state == dev.minecp.logistics.Requests.State.WAITING).count());
                } else if (items.isColonyMap(i) && i.getItemMeta() instanceof org.bukkit.inventory.meta.MapMeta mm && mm.hasMapId()) {
                    int id = mm.getMapId();
                    Colony c = colonies.values().stream().filter(o -> o.mapIds[0] == id || o.mapIds[1] == id).findFirst().orElse(null);
                    long now = p.getWorld().getGameTime();
                    changed = items.showCount(i, "Colony Map", c == null ? 0 : (int) c.colonists.stream()
                            .filter(x -> { var top = x.chat.top(now); return top != null && top.compareTo(dev.minecp.citizen.Chat.Priority.IMPORTANT) >= 0; }).count());
                } else continue;
                if (changed) inv.setItem(slot, i);
            }
        }
    }

    /** Right-click a citizen for its menu (the mod's citizen window), or a visitor to recruit it. */
    @EventHandler
    public void onClickCitizen(org.bukkit.event.player.PlayerInteractEntityEvent e) {
        for (Colony c : colonies.values()) {
            Colonist w = c.colonistOf(e.getRightClicked());
            var v = w == null ? c.visitors.of(e.getRightClicked()) : null;
            if (w == null && v == null) continue;
            e.setCancelled(true);
            if (e.getHand() != EquipmentSlot.HAND) return;
            Player p = e.getPlayer();
            if (!mayAccess(p, c)) return;
            // a golden apple or poisonous food is given instead of opening the menu (sneak to open it anyway), as the mod's
            if (w != null && !p.isSneaking() && c.sickness.interact(p, w, p.getInventory().getItemInMainHand())) return;
            // food is eaten at once (a child takes only a cookie), as the mod's; sneak to open the menu instead
            if (w != null && !p.isSneaking() && dev.minecp.citizen.Meal.fedBy(p, c, w, p.getInventory().getItemInMainHand())) return;
            if (w != null && !p.isSneaking() && dev.minecp.citizen.Meal.givenBy(p, w, p.getInventory().getItemInMainHand())) return;
            // a visitor eats what it's given and stays longer, as the mod's; sneak to open its window instead
            if (v != null && !p.isSneaking() && c.visitors.feed(p, v, p.getInventory().getItemInMainHand())) return;
            (w != null ? w : v.colonist).talkTo(p);
            if (w != null) menus.talk(p, c, w); // what it has to say first, then its menu
            else menus.visitor(p, c, v);
            return;
        }
    }

    /** Raiders and mercenaries stay in their world (the mod's changeDimension returns null for them). */
    @EventHandler(ignoreCancelled = true)
    public void onRaiderPortal(org.bukkit.event.entity.EntityPortalEvent e) {
        if (e.getEntity().getScoreboardTags().contains(dev.minecp.colony.Raids.TAG) || dev.minecp.colony.Mercenaries.is(e.getEntity())) e.setCancelled(true);
    }

    /** Raiders: the mod's drops; a hurt one ends its horde's camp; they never hurt each other, and zombies among them don't turn into drowned. */
    @EventHandler(ignoreCancelled = true)
    public void onRaiderDeath(org.bukkit.event.entity.EntityDeathEvent e) {
        if (e.getEntity().getScoreboardTags().contains(dev.minecp.colony.Raids.TAG)) colonies.values().forEach(c -> c.raids.died(e));
    }

    @EventHandler(ignoreCancelled = true, priority = org.bukkit.event.EventPriority.LOW)
    public void onRaiderHurt(org.bukkit.event.entity.EntityDamageEvent e) {
        if (!e.getEntity().getScoreboardTags().contains(dev.minecp.colony.Raids.TAG)) return;
        if (e instanceof org.bukkit.event.entity.EntityDamageByEntityEvent by) {
            var from = by.getDamager() instanceof org.bukkit.entity.Projectile pr && pr.getShooter() instanceof org.bukkit.entity.Entity s ? s : by.getDamager();
            if (from.getScoreboardTags().contains(dev.minecp.colony.Raids.TAG)) { e.setCancelled(true); return; }
        }
        colonies.values().forEach(c -> c.raids.hurt(e));
    }

    /**
     * Mercenaries pick their own targets (monsters, and whoever hurts them): vanilla's vindicator goals are cancelled,
     * and iron golems leave them be.
     */
    @EventHandler(ignoreCancelled = true)
    public void onMercenaryTarget(org.bukkit.event.entity.EntityTargetEvent e) {
        var reason = e.getReason();
        boolean own = reason == org.bukkit.event.entity.EntityTargetEvent.TargetReason.CUSTOM || reason == org.bukkit.event.entity.EntityTargetEvent.TargetReason.TARGET_ATTACKED_ENTITY
                || reason == org.bukkit.event.entity.EntityTargetEvent.TargetReason.FORGOT_TARGET || reason == org.bukkit.event.entity.EntityTargetEvent.TargetReason.TARGET_DIED;
        if (dev.minecp.colony.Mercenaries.is(e.getEntity()) && !own) e.setCancelled(true);
        else if (e.getEntity() instanceof org.bukkit.entity.IronGolem && dev.minecp.colony.Mercenaries.is(e.getTarget())
                && reason != org.bukkit.event.entity.EntityTargetEvent.TargetReason.TARGET_ATTACKED_ENTITY) e.setCancelled(true);
    }

    /** Hostile mobs go after citizens and mercenaries (the mod's mobattackcitizens); goals aren't saved, so each time one enters a world. */
    @EventHandler
    public void onEntityAdded(com.destroystokyo.paper.event.entity.EntityAddToWorldEvent e) {
        dev.minecp.citizen.HuntCitizens.add(e.getEntity());
    }

    @EventHandler(ignoreCancelled = true)
    public void onRaiderTransform(org.bukkit.event.entity.EntityTransformEvent e) {
        if (e.getEntity().getScoreboardTags().contains(dev.minecp.colony.Raids.TAG)) e.setCancelled(true);
    }

    /** A Composter's Hut's barrel, or null: which job it belongs to. */
    private dev.minecp.job.Composter barrelOf(org.bukkit.block.Block b) {
        if (b == null || b.getType() != Material.COMPOSTER) return null;
        for (Colony c : colonies.values()) { var cp = c.barrelOwner(b); if (cp != null) return cp; }
        return null;
    }

    /**
     * Right-clicking a composter's barrel works it as the mod's barrel, not as vanilla's composter (Protection may
     * refuse it first). Both hands' clicks are cancelled, so the off hand can't compost the vanilla way; the main hand's works it.
     */
    @EventHandler(priority = org.bukkit.event.EventPriority.NORMAL)
    public void onBarrel(PlayerInteractEvent e) {
        if (e.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK || e.useInteractedBlock() == org.bukkit.event.Event.Result.DENY) return;
        var composter = barrelOf(e.getClickedBlock());
        if (composter == null) return;
        e.setCancelled(true);
        if (e.getHand() != EquipmentSlot.HAND) return;
        var held = e.getPlayer().getInventory().getItemInMainHand();
        composter.use(e.getPlayer(), e.getClickedBlock(), e.getBlockFace(), e.getPlayer().getGameMode() == org.bukkit.GameMode.CREATIVE ? held.clone() : held);
    }

    /** Mistletoe in a vanilla composter: the mod gives it vanilla's 25% chance a level (the first always takes). */
    @EventHandler(priority = org.bukkit.event.EventPriority.NORMAL)
    public void onCompostMistletoe(PlayerInteractEvent e) {
        var b = e.getClickedBlock();
        if (e.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK || e.useInteractedBlock() == org.bukkit.event.Event.Result.DENY
                || b.getType() != Material.COMPOSTER || !dev.minecp.job.Alchemist.isMistletoe(e.getItem()) || barrelOf(b) != null
                || !(b.getBlockData() instanceof org.bukkit.block.data.Levelled l) || l.getLevel() >= 7) return;
        e.setCancelled(true);
        boolean grows = l.getLevel() == 0 || java.util.concurrent.ThreadLocalRandom.current().nextDouble() < 0.25;
        if (grows) {
            l.setLevel(l.getLevel() + 1);
            b.setBlockData(l); // at 7 vanilla readies it a second later
        }
        if (e.getPlayer().getGameMode() != org.bukkit.GameMode.CREATIVE) e.getItem().subtract();
        e.getPlayer().swingHand(e.getHand());
        b.getWorld().playSound(b.getLocation(), grows ? org.bukkit.Sound.BLOCK_COMPOSTER_FILL_SUCCESS : org.bukkit.Sound.BLOCK_COMPOSTER_FILL, org.bukkit.SoundCategory.BLOCKS, 1, 1);
        b.getWorld().spawnParticle(org.bukkit.Particle.COMPOSTER, b.getLocation().add(0.5, 0.6, 0.5), 10, 0.2, 0.2, 0.2);
    }

    /** Hoppers neither fill a composter's barrels nor take from them (they aren't vanilla's composters). */
    @EventHandler(ignoreCancelled = true)
    public void onBarrelHopper(org.bukkit.event.inventory.InventoryMoveItemEvent e) {
        for (var inv : List.of(e.getSource(), e.getDestination())) {
            var at = inv.getLocation();
            if (at != null && barrelOf(at.getBlock()) != null) { e.setCancelled(true); return; }
        }
    }

    /** A guard's arrows hit only whom its colony's guards fight: they fly on through citizens, other players, pets and other animals (ours). */
    @EventHandler(ignoreCancelled = true)
    public void onGuardArrow(org.bukkit.event.entity.ProjectileHitEvent e) {
        if (e.getHitEntity() == null || !e.getEntity().getScoreboardTags().contains(dev.minecp.job.Guard.GUARD_ARROW)) return;
        if (!guardsFight(e.getEntity(), e.getHitEntity())) e.setCancelled(true);
        else if (e.getEntity() instanceof org.bukkit.entity.AbstractArrow a && e.getHitEntity() instanceof org.bukkit.entity.LivingEntity hit)
            dev.minecp.job.Guard.arrowHit(this, a, hit);
    }

    /** Whether the colony of the guard who threw or shot this fights {@code hit}. */
    private boolean guardsFight(org.bukkit.entity.Projectile shot, org.bukkit.entity.Entity hit) {
        Colony c = hit instanceof org.bukkit.entity.Enemy || !(shot.getShooter() instanceof org.bukkit.entity.Entity by) ? null : colonyOfCitizen(by);
        return c == null ? hit instanceof org.bukkit.entity.Enemy : c.attackers.foe(hit);
    }

    /** A druid's potions: harmful ones touch only whom guards fight, helpful ones only the rest (the mod's DruidPotionEntity predicate). */
    @EventHandler(ignoreCancelled = true)
    public void onDruidPotion(org.bukkit.event.entity.PotionSplashEvent e) {
        var tags = e.getEntity().getScoreboardTags();
        boolean adverse = tags.contains(dev.minecp.job.Guard.ADVERSE_POTION);
        if (!adverse && !tags.contains(dev.minecp.job.Guard.SUPPORT_POTION)) return;
        for (var hit : e.getAffectedEntities())
            if (guardsFight(e.getEntity(), hit) != adverse) e.setIntensity(hit, 0);
    }

    /** The mod's fire arrow, shot from a bow or crossbow: the arrow burns, setting what it hits alight (ours: its burning time is a Flame bow's). */
    @EventHandler(ignoreCancelled = true)
    public void onShoot(org.bukkit.event.entity.EntityShootBowEvent e) {
        if (dev.minecp.colony.Raids.isFireArrow(e.getConsumable())) e.getProjectile().setFireTicks(100);
    }

    /** Hits on a cavalry horse: the mod's rules for it, with its colony's barding research (CavalryHorse.hurt). */
    @EventHandler(ignoreCancelled = true, priority = org.bukkit.event.EventPriority.LOW)
    public void onCavalryHorseHurt(org.bukkit.event.entity.EntityDamageEvent e) {
        if (!dev.minecp.job.CavalryHorse.is(e.getEntity())) return;
        var home = dev.minecp.job.CavalryHorse.home((org.bukkit.entity.AbstractHorse) e.getEntity());
        dev.minecp.job.CavalryHorse.hurt(e, home == null ? null : colonyAt(home));
    }

    /** A cavalry horse's death in the log: what killed it, where, what its head was in, and who rode it (for tracking down lost horses). */
    @EventHandler(priority = org.bukkit.event.EventPriority.MONITOR)
    public void onCavalryHorseDeath(org.bukkit.event.entity.EntityDeathEvent e) {
        if (!dev.minecp.job.CavalryHorse.is(e.getEntity())) return;
        var h = (org.bukkit.entity.AbstractHorse) e.getEntity();
        var home = dev.minecp.job.CavalryHorse.home(h);
        Colony c = home == null ? null : colonyAt(home);
        var last = h.getLastDamageCause();
        String cause = last == null ? "unknown" : last.getCause().name()
                + (last instanceof org.bukkit.event.entity.EntityDamageByEntityEvent by ? " by " + by.getDamager().getType().getKey().getKey() : "");
        Location at = h.getLocation();
        String rider = h.getPassengers().isEmpty() ? "none" : h.getPassengers().getFirst().getName();
        Colony.log.info((c == null ? "No colony" : c.where()) + ": cavalry horse died of " + cause + " at " + at.getBlockX() + " " + at.getBlockY() + " " + at.getBlockZ()
                + ", head in " + h.getEyeLocation().getBlock().getType().getKey().getKey() + ", rider " + rider);
    }

    /** Hits on a citizen's body or legs hurt the citizen instead (Colony.hurt). */
    @EventHandler(ignoreCancelled = true, priority = org.bukkit.event.EventPriority.LOW)
    public void onDamage(org.bukkit.event.entity.EntityDamageEvent e) {
        if (!(e.getEntity() instanceof org.bukkit.entity.Mannequin) && !e.getEntity().getScoreboardTags().contains(Colonist.LEGS_TAG)) return;
        for (Colony c : colonies.values()) {
            Colonist w = c.colonistOf(e.getEntity());
            if (w != null) { c.health.hurt(w, e); return; }
            var v = c.visitors.of(e.getEntity());
            if (v != null) { c.visitors.hurt(v, e); return; }
        }
    }

    /** Right-click a grave to take what is in it; breaking it drops everything. */
    @EventHandler(priority = org.bukkit.event.EventPriority.LOW)
    public void onGraveClick(PlayerInteractEvent e) {
        if (e.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND) return;
        Colony c = graveColony(e.getClickedBlock());
        if (c == null) return;
        e.setCancelled(true);
        Grave g = c.graveAt(e.getClickedBlock());
        if (!protection.may(e.getPlayer(), c, Action.OPEN_CONTAINER)) {
            protection.deny(e.getPlayer(), c, Action.OPEN_CONTAINER);
            return;
        }
        e.getPlayer().openInventory(g.items);
    }

    @EventHandler(ignoreCancelled = true)
    public void onGraveBreak(BlockBreakEvent e) {
        Colony c = graveColony(e.getBlock());
        if (c == null) return;
        if (!protection.may(e.getPlayer(), c, Action.BREAK_BLOCKS)) {
            e.setCancelled(true);
            protection.deny(e.getPlayer(), c, Action.BREAK_BLOCKS);
            return;
        }
        Grave g = c.graveAt(e.getBlock());
        e.setDropItems(false);
        g.dropAll();
        c.graves.remove(g);
    }
}
