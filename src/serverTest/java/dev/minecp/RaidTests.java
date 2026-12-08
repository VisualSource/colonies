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
        boolean before = Raids.skyRaiders;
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
                Raids.skyRaiders = false;
                check(c.raids.start(5, null) != null, "without sky raiders, no raid over the void: " + c.raids.lastRaid() + " origin " + t.origin);
                Raids.skyRaiders = true;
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
            Raids.skyRaiders = before;
        }
    }
}
