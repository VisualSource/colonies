package dev.minecp;

import dev.minecp.citizen.HuntCitizens;
import dev.minecp.colony.ClaimMap;
import dev.minecp.colony.Colony;
import dev.minecp.colony.Hut;
import dev.minecp.job.Guard;
import org.bukkit.Bukkit;
import org.bukkit.block.Block;
import org.bukkit.entity.Skeleton;

import java.util.List;
import java.util.UUID;

import static dev.minecp.Ctx.check;

/** The MineColonies server config options (config.yml's colonies:, gameplay: and citizens:), each set as the config would. */
public final class ConfigTests {
    private ConfigTests() {}

    /** colonies.min/max-distance-from-spawn and other-dimensions: why a colony can't be founded there. */
    static void founding(Ctx t) {
        int min = ClaimMap.minFromSpawn, max = ClaimMap.maxFromSpawn;
        boolean other = ClaimMap.otherDimensions;
        try {
            t.sync(() -> {
                Block at = t.at(0, 0, 0);
                var spawn = at.getWorld().getSpawnLocation();
                int d = (int) Math.hypot(at.getX() - spawn.getBlockX(), at.getZ() - spawn.getBlockZ());
                check(d > 20, "the test spot is away from spawn: " + d);
                ClaimMap.maxFromSpawn = d + 1000; // later tests' spots lie past the 30000 default
                check(spawnOk(t, at), "the spawn rules allow it: " + t.plugin.claims.foundingProblem(at, List.of()));
                ClaimMap.minFromSpawn = d + 10;
                String near = t.plugin.claims.foundingProblem(at, List.of());
                check(near != null && near.startsWith("Too close to the world's spawn"), "nearer than the minimum: " + near);
                ClaimMap.minFromSpawn = min;
                ClaimMap.maxFromSpawn = d - 10;
                String far = t.plugin.claims.foundingProblem(at, List.of());
                check(far != null && far.startsWith("Too far from the world's spawn"), "farther than the maximum: " + far);
                ClaimMap.maxFromSpawn = d + 1000;
                var nether = Bukkit.getWorlds().stream().filter(w -> w.getEnvironment() == org.bukkit.World.Environment.NETHER).findFirst().orElse(null);
                check(nether != null, "the test server has a nether");
                Block there = nether.getBlockAt(at.getX(), 64, at.getZ());
                check(t.plugin.claims.foundingProblem(there, List.of()) == null, "other dimensions allowed by default");
                ClaimMap.otherDimensions = false;
                String dim = t.plugin.claims.foundingProblem(there, List.of());
                check(dim != null && dim.contains("overworld"), "only the overworld: " + dim);
                check(spawnOk(t, at), "the overworld still");
            });
        } finally {
            ClaimMap.minFromSpawn = min;
            ClaimMap.maxFromSpawn = max;
            ClaimMap.otherDimensions = other;
        }
    }

    /** No spawn or dimension rule against it (other tests' colonies may claim near it: those are checked after). */
    private static boolean spawnOk(Ctx t, Block at) {
        String p = t.plugin.claims.foundingProblem(at, List.of());
        return p == null || !p.contains("spawn") && !p.contains("overworld");
    }

    /**
     * gameplay.guard-health-multiplier and mobs-attack-citizens, and citizens.always-show-names: a guard's health scaled,
     * no hunting goal for a hostile mob, and citizens' name tags shown only when looked at.
     */
    static void citizens(Ctx t) {
        boolean names = dev.minecp.citizen.Colonist.nameAlwaysShown;
        try {
            dev.minecp.citizen.Colonist.nameAlwaysShown = false;
            Colony c = t.found(UUID.randomUUID());
            t.await("a citizen to be out", 2 * 20 * 60, () -> !c.colonists.isEmpty() && c.colonists.getFirst().living() != null);
            t.sync(() -> {
                check(!c.colonists.getFirst().living().isCustomNameVisible(), "its name only when looked at");

                Hut tower = t.place(c, Hut.Type.GUARD_TOWER, 12, 0);
                tower.level = 1;
                Guard g = (Guard) c.jobAt(tower);
                double plain = g.maxHealth();
                Guard.healthMultiplier = 2.5;
                check(Math.abs(g.maxHealth() - plain * 2.5) < 1e-9, "health x 2.5: " + plain + " -> " + g.maxHealth());

                HuntCitizens.enabled = false;
                Skeleton s = t.spawned(t.origin.getWorld().spawn(t.origin.clone().add(6, 1, 6), Skeleton.class));
                check(Bukkit.getMobGoals().getAllGoals(s).stream().noneMatch(goal -> goal.getKey().getNamespacedKey().getKey().equals("hunt_citizens")),
                        "no hunting citizens when mobs-attack-citizens is off");
            });
        } finally {
            dev.minecp.citizen.Colonist.nameAlwaysShown = names;
            Guard.healthMultiplier = 1;
            HuntCitizens.enabled = true;
        }
    }
}
