package dev.minecp.colony;

import dev.minecp.citizen.Colonist;
import dev.minecp.job.Job;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** A colony in its save file, and back. Each job saves its own state (Job.save). */
public final class ColonyStore {
    private ColonyStore() {}

    /**
     * The save format's version, written first in every save: raise it with each change to the format, and upgrade the
     * older ones at the top of load ({@code if (version < 2) ...}). 0: saved before versions (up to 1.4.0), upgraded by
     * the conversions marked "before 1.4.0".
     */
    static final int VERSION = 1;

    /** A job's section: its hut's index, and which of the hut's jobs it is (a barracks tower has several). */
    private static String jobKey(Colony colony, Job j) {
        return "jobs." + colony.hutIndex(j.hut) + "_" + colony.jobsAt(j.hut).indexOf(j);
    }

    public static void save(Colony colony, ConfigurationSection s) {
        s.set("save-version", VERSION);
        // what the colony is made from, read by load before the rest
        s.set("name", colony.name);
        if (colony.owner != null) s.set("owner", colony.owner.toString());
        else s.set("abandoned", true);
        putLocation(s, "center", colony.center.getLocation());
        for (int i = 0; i < colony.huts.size(); i++) colony.huts.get(i).keys(Keys.writer(s.createSection("huts." + i), colony));
        keys(Keys.writer(s, colony), colony);
        if (colony.claimMap != null) s.set("claims-held", colony.claimMap.heldBy(colony)); // owners of contested chunks, kept across restarts
        s.set("last-online", System.currentTimeMillis()); // for the researchers' catch-up after downtime
    }

    /**
     * The colony's own fields and sections after its huts (Keys), in the order loading needs: citizens, research and
     * plantation fields before the jobs, which read them; requests after the jobs, which take them.
     */
    private static void keys(Keys io, Colony colony) {
        ConfigurationSection s = io.section();
        boolean reading = io.reading();
        io.map("hall-settings", colony.hallSettings);
        colony.style = io.string("style", colony.style);
        if (reading) for (Hut h : colony.huts) {
            if (h.style == null) h.style = h.builtStyle != null ? h.builtStyle : colony.style; // saved before huts kept the style they were placed in
            if (h.level >= 1 && h.builtStyle == null) h.builtStyle = colony.style; // saved before huts kept their style: the colony's
        }
        List<Integer> maps = io.integers("maps", List.of(colony.mapIds[0], colony.mapIds[1]));
        if (reading) for (int i = 0; i < Math.min(maps.size(), colony.mapIds.length); i++) colony.mapIds[i] = maps.get(i);
        io.section("flag", colony.flag::save, colony.flag::load);
        colony.day = io.integer("day", colony.day);
        String colour = io.string("colour", colony.colour.toString(), "white"); // none before 1.4.0: white, the mod's
        if (reading) colony.colour = java.util.Objects.requireNonNullElse(net.kyori.adventure.text.format.NamedTextColor.NAMES.value(colour),
                net.kyori.adventure.text.format.NamedTextColor.WHITE); // applied to the citizens once they are all in (load)
        if (reading) {
            for (var e : s.getMapList("events")) // none before 1.4.0
                if (spotAt(String.valueOf(e.get("at"))) instanceof org.bukkit.block.Block b)
                    colony.events.add(new Colony.Event(((Number) e.get("day")).intValue(), String.valueOf(e.get("what")), String.valueOf(e.get("who")), b));
        } else s.set("events", colony.events.stream().map(e -> { // in this order (Map.of's changes from run to run)
            var m = new java.util.LinkedHashMap<String, Object>();
            m.put("day", e.day());
            m.put("what", e.what());
            m.put("who", e.who());
            m.put("at", spot(e.at()));
            return m;
        }).toList());
        io.huts("warehouse-couriers", colony.warehouseCouriers);
        if (reading) io.done(colony); // the huts are all in: no need to wait
        colony.founded = io.number("founded", colony.founded);
        colony.raidable = io.bool("raidable", colony.raidable, true);
        io.section("permissions", colony.permissions::save, colony.permissions::load);

        if (reading) {
            var graves = s.getConfigurationSection("graves");
            if (graves != null) for (String i : graves.getKeys(false))
                if (Grave.read(graves.getConfigurationSection(i)) instanceof Grave g) colony.graves.add(g);
        } else for (int i = 0; i < colony.graves.size(); i++) colony.graves.get(i).keys(Keys.writer(s.createSection("graves." + i), colony));

        if (reading) {
            var citizens = s.getConfigurationSection("citizens");
            if (citizens != null) for (String id : citizens.getKeys(false))
                colony.colonists.add(loadCitizen(citizens.getConfigurationSection(id), id, colony, null));
            for (Colonist c : colony.colonists) if (c.number == 0) c.number = colony.freeNumber(); // saved before numbers: list order, as before
        } else for (Colonist c : colony.colonists) saveCitizen(s.createSection("citizens." + c.id), colony, c);
        colony.childPool = io.integer("child-pool", colony.childPool);

        if (reading) {
            var orders = s.getConfigurationSection("work-orders");
            if (orders != null) for (String i : orders.getKeys(false)) {
                Hut h = colony.hutByIndex(orders.getInt(i + ".hut", -1));
                if (h == null) continue;
                var w = new Hut.WorkOrder(h, orders.getInt(i + ".level"), orders.getBoolean(i + ".remove"));
                colony.workOrders.add(w);
                Hut to = colony.hutByIndex(orders.getInt(i + ".claimed-by", -1));
                if (to != null) colony.claimed.put(w, to);
            }
        } else for (int i = 0; i < colony.workOrders.size(); i++) {
            s.set("work-orders." + i + ".hut", colony.hutIndex(colony.workOrders.get(i).hut()));
            s.set("work-orders." + i + ".level", colony.workOrders.get(i).level());
            if (colony.workOrders.get(i).remove()) s.set("work-orders." + i + ".remove", true);
            Hut to = colony.claimed.get(colony.workOrders.get(i));
            if (to != null) s.set("work-orders." + i + ".claimed-by", colony.hutIndex(to));
        }
        if (reading) {
            var decos = s.getConfigurationSection("decorations");
            if (decos != null) for (String i : decos.getKeys(false)) {
                var d = getDecoration(decos.getConfigurationSection(i));
                if (d == null) continue;
                colony.decorations.add(d);
                Hut to = colony.hutByIndex(decos.getInt(i + ".claimed-by", -1));
                if (to != null) colony.claimed.put(d, to);
            }
        } else for (int i = 0; i < colony.decorations.size(); i++) {
            putDecoration(s.createSection("decorations." + i), colony.decorations.get(i));
            Hut to = colony.claimed.get(colony.decorations.get(i));
            if (to != null) s.set("decorations." + i + ".claimed-by", colony.hutIndex(to));
        }

        // Plantation fields before jobs: a plantation from before 1.4.0 assigns them on load.
        if (reading) {
            var pf = s.getConfigurationSection("plant-fields");
            if (pf != null) for (String i : pf.getKeys(false)) {
                List<org.bukkit.block.Block> plots = new ArrayList<>();
                for (String p : pf.getStringList(i + ".plots")) if (spotAt(p) instanceof org.bukkit.block.Block b) plots.add(b);
                if (spotAt(pf.getString(i + ".block", "")) instanceof org.bukkit.block.Block b && !plots.isEmpty())
                    colony.plantFields.add(new Colony.PlantField(b, dev.minecp.job.Plantation.Kind.valueOf(pf.getString(i + ".kind")), List.copyOf(plots),
                            pf.isConfigurationSection(i + ".built") ? getDecoration(pf.getConfigurationSection(i + ".built")) : null)); // none before 1.4.0
            }
        } else for (int i = 0; i < colony.plantFields.size(); i++) {
            Colony.PlantField f = colony.plantFields.get(i);
            s.set("plant-fields." + i + ".block", spot(f.block()));
            s.set("plant-fields." + i + ".kind", f.kind().name());
            s.set("plant-fields." + i + ".plots", f.plots().stream().map(ColonyStore::spot).toList());
            if (f.built() != null) putDecoration(s.createSection("plant-fields." + i + ".built"), f.built());
        }
        // Research before jobs: a job's load can read it (the builder's mode).
        io.section("research", colony.research::save, colony.research::load);
        if (reading) {
            for (Hut h : colony.huts) colony.addJob(h);
            for (Job j : colony.jobs) {
                var js = s.getConfigurationSection(jobKey(colony, j));
                if (js != null) j.load(js, colony);
            }
        } else for (Job j : colony.jobs) j.save(s.createSection(jobKey(colony, j)), colony);
        io.section("requests", colony.requests::save, colony.requests::load); // crafters keep the requests they took
        io.section("visitors", colony.visitors::save, colony.visitors::load);
        colony.attackers.away = io.integer("away", colony.attackers.away, 0);
        io.section("raids", colony.raids::save, colony.raids::load);
        colony.mercenaries.hiredAt = io.number("mercenaries-hired", colony.mercenaries.hiredAt, 0);
        io.materials("free-blocks", colony.freeBlocks);
        io.spots("free-positions", colony.freePositions, false);
        io.spots("waypoints", colony.waypoints, false);
        io.spots("leisure-sites", colony.leisure.sites, true);
        io.longs("claims-added", colony.claimsAdded, true);
        io.longs("claims-removed", colony.claimsRemoved, true);
        io.section("connections", colony.connections::save, colony.connections::load);
    }

    /** A citizen's own state; also a grave's copy of it, for the undertaker to bring back (the mod's grave keeps its data). */
    static void saveCitizen(ConfigurationSection cs, Colony colony, Colonist c) {
        c.keys(Keys.writer(cs, colony), colony);
    }

    /** A citizen as saved, at {@code at} (null: where it was saved). */
    static Colonist loadCitizen(ConfigurationSection cs, String id, Colony colony, Location at) {
        if (at == null) at = getLocation(cs, "location");
        if (at == null) at = colony.hall().getLocation().toCenterLocation();
        Colonist c = new Colonist(UUID.fromString(id), cs.getString("name"), cs.getInt("skin"), at);
        Keys io = Keys.reader(cs);
        c.keys(io, colony);
        if (colony != null) io.done(colony);
        return c;
    }

    /**
     * {@code colonyId}: the colony's (its file's name). Files saved before owners could change have no owner, center or
     * hall settings: the owner is the id, the center its town hall, saved first.
     * @return null if the colony's world is not loaded.
     */
    public static Colony load(UUID colonyId, ConfigurationSection s) {
        int version = s.getInt("save-version");
        if (version > VERSION) // an older plugin would save it again without what it doesn't know: left as it is (Saves)
            throw new IllegalStateException("saved in format " + version + ", newer than this version of the plugin knows (" + VERSION + "); update the plugin");
        var hutSections = s.getConfigurationSection("huts");
        if (hutSections == null) hutSections = s.createSection("huts"); // none left: its town hall broken, say
        List<Hut> huts = new ArrayList<>();
        List<Keys> hutKeys = new ArrayList<>(); // their references to other huts, set once all are read
        for (String i : hutSections.getKeys(false)) {
            var hs = hutSections.getConfigurationSection(i);
            Location at = getLocation(hs, "block");
            if (at == null) return null;
            Hut h = new Hut(Hut.Type.valueOf(hs.getString("type")), at.getBlock(), hs.getInt("level"));
            Keys io = Keys.reader(hs);
            h.keys(io);
            hutKeys.add(io);
            huts.add(h);
        }
        Location center = s.isConfigurationSection("center") ? getLocation(s, "center")
                : huts.isEmpty() ? null : huts.getFirst().block.getLocation();
        if (center == null) return null;
        UUID owner = s.getBoolean("abandoned") ? null : s.isString("owner") ? UUID.fromString(s.getString("owner")) : colonyId;
        Colony colony = new Colony(colonyId, owner, s.getString("name"), center.getBlock());
        colony.huts.addAll(huts); // the town hall first, as saved
        for (Keys io : hutKeys) io.done(colony); // a barracks tower's barracks
        Keys io = Keys.reader(s);
        keys(io, colony);
        io.done(colony);
        colony.heldOnLoad.addAll(s.getLongList("claims-held")); // absent before 1.4.0: contested chunks go by founding date once
        colony.colour(colony.colour);
        colony.assignHomes();
        colony.assignJobs();
        colony.reindexWorkers(); // the jobs' workers are read after the citizens
        if (!s.contains("warehouse-couriers")) // none before 1.4.0: every courier with a worker keeps working from the warehouse
            for (Job j : colony.jobs) if (j instanceof dev.minecp.job.Courier && j.worker != null) colony.warehouseCouriers.add(j.hut);
        long last = s.getLong("last-online"); // absent before 1.4.0: no catch-up the first time
        if (last > 0) for (var j : colony.jobs)
            if (j instanceof dev.minecp.job.Researcher r && colony.worker(r) instanceof dev.minecp.citizen.Colonist w && r.offline(System.currentTimeMillis() - last, w))
                colony.welcomeBack = "During your absence, your Researchers used the time to do some extra work. This will speed up their current research a bit!"; // the mod's
        return colony;
    }



    /** A block as "world;x;y;z", for saves and items. */
    public static String spot(org.bukkit.block.Block b) {
        return b.getWorld().getName() + ";" + b.getX() + ";" + b.getY() + ";" + b.getZ();
    }

    /** The block of a {@link #spot}, or null: missing, its world not loaded, or not a spot at all. */
    public static org.bukkit.block.Block spotAt(String s) {
        String[] p = s == null ? new String[0] : s.split(";");
        World w = p.length == 4 ? Bukkit.getWorld(p[0]) : null;
        try {
            return w == null ? null : w.getBlockAt(Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3]));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // Plain fields, not Bukkit's Location serialization: that one drops the value at file load when the world is missing.
    public static void putLocation(ConfigurationSection s, String key, Location l) {
        var ls = s.createSection(key);
        ls.set("world", l.getWorld().getName());
        ls.set("x", l.getX());
        ls.set("y", l.getY());
        ls.set("z", l.getZ());
    }

    public static Location getLocation(ConfigurationSection s, String key) {
        var ls = s.getConfigurationSection(key);
        World world = ls == null ? null : Bukkit.getWorld(ls.getString("world", ""));
        return world == null ? null : new Location(world, ls.getDouble("x"), ls.getDouble("y"), ls.getDouble("z"));
    }

    public static void putDecoration(ConfigurationSection s, Colony.Decoration d) {
        s.set("structure", d.structure());
        s.set("name", d.name());
        putLocation(s, "origin", d.origin());
        s.set("rotation", d.rotation().name());
        s.set("mirror", d.mirror());
    }

    public static Colony.Decoration getDecoration(ConfigurationSection s) {
        var at = getLocation(s, "origin");
        return at == null ? null : new Colony.Decoration(s.getString("structure"), s.getString("name", "build"), at,
                org.bukkit.block.structure.StructureRotation.valueOf(s.getString("rotation", "NONE")), s.getBoolean("mirror"));
    }
}
