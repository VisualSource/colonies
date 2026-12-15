package dev.minecp;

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
        Config before = Config.current;
        try {
            t.sync(() -> {
                Block at = t.at(0, 0, 0);
                var spawn = at.getWorld().getSpawnLocation();
                int d = (int) Math.hypot(at.getX() - spawn.getBlockX(), at.getZ() - spawn.getBlockZ());
                check(d > 20, "the test spot is away from spawn: " + d);
                Config.current = spawn(true, 0, d + 1000); // later tests' spots lie past the 30000 default
                check(spawnOk(t, at), "the spawn rules allow it: " + t.plugin.claims.foundingProblem(at, List.of()));
                Config.current = spawn(true, d + 10, d + 1000);
                String near = t.plugin.claims.foundingProblem(at, List.of());
                check(near != null && near.startsWith("Too close to the world's spawn"), "nearer than the minimum: " + near);
                Config.current = spawn(true, 0, d - 10);
                String far = t.plugin.claims.foundingProblem(at, List.of());
                check(far != null && far.startsWith("Too far from the world's spawn"), "farther than the maximum: " + far);
                Config.current = spawn(true, 0, d + 1000);
                var nether = Bukkit.getWorlds().stream().filter(w -> w.getEnvironment() == org.bukkit.World.Environment.NETHER).findFirst().orElse(null);
                check(nether != null, "the test server has a nether");
                Block there = nether.getBlockAt(at.getX(), 64, at.getZ());
                check(t.plugin.claims.foundingProblem(there, List.of()) == null, "other dimensions allowed by default");
                Config.current = spawn(false, 0, d + 1000);
                String dim = t.plugin.claims.foundingProblem(there, List.of());
                check(dim != null && dim.contains("overworld"), "only the overworld: " + dim);
                check(spawnOk(t, at), "the overworld still");
            });
        } finally {
            Config.current = before;
        }
    }

    /**
     * The config in use with these colonies.other-dimensions and spawn distances, past their limits if need be: the test
     * spot can be farther from spawn than min-distance-from-spawn's 1000.
     */
    private static Config spawn(boolean otherDimensions, int min, int max) {
        Config c = Config.current;
        return new Config(c.claims(), c.chunkLoading(), c.protection(), c.pvp(), c.luckyOreChance(), c.raids(), c.research(),
                new Config.Colonies(otherDimensions, c.colonies().infinite(), min, max), c.gameplay(), c.citizens());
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
        Config before = Config.current;
        try {
            Config.current = Config.with("citizens:\n  always-show-names: false");
            Colony c = t.found(UUID.randomUUID());
            t.await("a citizen to be out", 2 * 20 * 60, () -> !c.colonists.isEmpty() && c.colonists.getFirst().living() != null);
            t.sync(() -> {
                check(!c.colonists.getFirst().living().isCustomNameVisible(), "its name only when looked at");

                Hut tower = t.place(c, Hut.Type.GUARD_TOWER, 12, 0);
                tower.level = 1;
                Guard g = (Guard) c.jobAt(tower);
                double plain = g.maxHealth();
                Config.current = Config.with("citizens:\n  always-show-names: false\ngameplay:\n  guard-health-multiplier: 2.5\n  mobs-attack-citizens: false");
                check(Math.abs(g.maxHealth() - plain * 2.5) < 1e-9, "health x 2.5: " + plain + " -> " + g.maxHealth());

                Skeleton s = t.spawned(t.origin.getWorld().spawn(t.origin.clone().add(6, 1, 6), Skeleton.class));
                check(Bukkit.getMobGoals().getAllGoals(s).stream().noneMatch(goal -> goal.getKey().getNamespacedKey().getKey().equals("hunt_citizens")),
                        "no hunting citizens when mobs-attack-citizens is off");
            });
        } finally {
            Config.current = before;
        }
    }
}
