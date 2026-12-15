package dev.minecp;

import dev.minecp.colony.Colony;
import dev.minecp.colony.ColonyStore;
import dev.minecp.colony.Raids;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.block.Block;

import java.util.List;
import java.util.UUID;

import static dev.minecp.Ctx.check;

/** Raids that need a world. */
final class RaidTests {
    private RaidTests() {}

    private static final int R = 160; // past the chunks the colony keeps loaded, where raids may spawn

    /**
     * A land raid on flat ground lands at the end of its spawn path, 50 blocks or more from the hut it started at, with
     * waypoints along it, which a save and load keep.
     */
    static void land(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.sync(() -> {
            c.townHall().level = 1; // raids come from built huts
            String why = c.raids.start(5, "barbarian_raid");
            check(why == null, "a raid started: " + why);
            YamlConfiguration yaml = new YamlConfiguration();
            ColonyStore.save(c, yaml);
            var horde = yaml.getConfigurationSection("raids.raid.hordes.0");
            check(horde != null, "the raid is saved");
            Location landed = ColonyStore.getLocation(horde, "landed");
            double out = landed.getBlock().getLocation().distance(c.townHall().block.getLocation()); // blocks, as the path's rule: landed is the block's centre
            check(out >= 50, "it landed at the path's end, 50 or more out: " + out);
            List<String> waypoints = horde.getStringList("waypoints");
            check(!waypoints.isEmpty(), "waypoints along the path");
            YamlConfiguration again = new YamlConfiguration();
            ColonyStore.save(ColonyStore.load(c.id, yaml), again);
            check(waypoints.equals(again.getStringList("raids.raid.hordes.0.waypoints")), "the same waypoints after a save and load: " + waypoints + " / " + again.getStringList("raids.raid.hordes.0.waypoints"));
            return null;
        });
    }

    /** Sky raiders (raids.sky-raiders): over the void, a pirate ship comes hanging in the air. */
    static void sky(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        Config before = Config.current;
        try {
            String why = t.sync(() -> {
                c.townHall().level = 1; // raids come from built huts
                // whole chunks: reading a block loads its chunk, and a raid may spawn in any loaded one
                int ox = t.origin.getBlockX(), oz = t.origin.getBlockZ(), x0 = (ox - R) & ~15, z0 = (oz - R) & ~15;
                for (int x = x0; x < ((ox + R) | 15) + 1; x++) for (int z = z0; z < ((oz + R) | 15) + 1; z++) {
                    int dx = x - ox, dz = z - oz;
                    if (dx * dx + dz * dz <= 12 * 12) continue; // an island with the town hall on it
                    for (int dy = -4; dy < 0; dy++) { Block b = t.at(dx, dy, dz); if (!b.isEmpty()) b.setType(Material.AIR, false); }
                }
                Config.current = Config.with("raids:\n  sky-raiders: false");
                check(c.raids.start(5, null) != null, "without sky raiders, no raid over the void: " + c.raids.lastRaid() + " origin " + t.origin);
                Config.current = Config.with("raids:\n  sky-raiders: true");
                return c.raids.start(5, null);
            });
            check(why == null, "a sky raid started: " + why);
            t.sync(() -> {
                String last = c.raids.lastRaid();
                check(last != null && last.toLowerCase().contains("pirate"), "pirates came: " + last);
                long ship = 0;
                for (int dx = -R; dx <= R; dx++) for (int dz = -R; dz <= R; dz++) {
                    if (dx * dx + dz * dz <= 12 * 12) continue;
                    for (int dy = -8; dy <= 12; dy++) if (!t.at(dx, dy, dz).isEmpty()) ship++;
                }
                check(ship > 50, "a ship in the air (" + ship + " blocks)");
                return null;
            });
        } finally {
            Config.current = before;
        }
    }

    /** One of the colony's raiders that vanilla would make a zombie: a melee one. */
    private static org.bukkit.entity.Mob melee(Ctx t, Colony c) {
        return t.world.getEntitiesByClass(org.bukkit.entity.Zombie.class).stream().filter(c.raids::isRaider).findFirst().orElseThrow();
    }

    /**
     * Raiders fight as the mod's: vanilla's attack and search goals are gone (being hit still counts), and a melee raider
     * beside its target strikes it.
     */
    static void fight(Ctx t) {
        fight(t, "barbarian_raid", org.bukkit.entity.Zombie.class);
    }

    /** The Norse shieldmaiden is a frostbite (26.4) that fights as the other raiders: its ice balls are gone. */
    static void norseFight(Ctx t) {
        fight(t, "norsemen_raid", org.bukkit.entity.Frostbite.class);
    }

    private static void fight(Ctx t, String type, Class<? extends org.bukkit.entity.Mob> kind) {
        Colony c = t.found(UUID.randomUUID());
        org.bukkit.entity.Villager v = t.sync(() -> {
            c.townHall().level = 1; // raids come from built huts
            String why = c.raids.start(5, type);
            check(why == null, "a raid started: " + why);
            org.bukkit.entity.Mob m = t.world.getEntitiesByClass(kind).stream().filter(c.raids::isRaider).findFirst().orElseThrow();
            for (var goal : org.bukkit.Bukkit.getMobGoals().getAllGoals(m)) {
                String k = goal.getKey().getNamespacedKey().getKey();
                check(!k.contains("attack") || k.contains("hurt_by"), "no vanilla attack goal left: " + k);
            }
            m.teleport(t.at(10, 0, 10).getLocation().add(0.5, 0, 0.5));
            org.bukkit.entity.Villager x = t.spawned(t.world.spawn(t.at(11, 0, 10).getLocation().add(0.5, 0, 0.5), org.bukkit.entity.Villager.class, e -> e.setAI(false)));
            m.setTarget(x);
            return x;
        });
        t.await("the raider to strike the villager", 100, () -> v.getHealth() < v.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue());
    }

    /** A raider on another colony's land has that colony's citizens hide for 20 s (the mod's pass-through raid), without a raid of its own. */
    static void passThrough(Ctx t) {
        Colony a = t.found(UUID.randomUUID());
        Block hall = t.sync(() -> t.at(0, 0, 400)); // well past a's claims
        Colony b = t.sync(() -> {
            hall.getChunk().setForceLoaded(true);
            hall.setType(dev.minecp.colony.Hut.Type.TOWN_HALL.block);
            return t.plugin.found(UUID.randomUUID(), "Neighbour", hall, dev.minecp.colony.Hut.Placing.byHand(0));
        });
        try {
            t.sync(() -> {
                a.townHall().level = 1;
                String why = a.raids.start(5, "barbarian_raid");
                check(why == null, "a raid started: " + why);
                check(!b.raids.raided(), "the neighbour isn't raided yet");
                melee(t, a).teleport(hall.getLocation().add(3.5, 0, 0.5));
                return null;
            });
            t.await("the neighbour to hide", 60, b.raids::raided);
            t.sync(() -> check(!b.raids.underway(), "no raid of its own"));
        } finally {
            t.sync(() -> {
                t.plugin.delete(b, "server test", false);
                hall.getChunk().setForceLoaded(false);
                return null;
            });
        }
    }
}
