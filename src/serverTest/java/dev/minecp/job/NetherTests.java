package dev.minecp.job;

import dev.minecp.Ctx;
import org.bukkit.Material;
import org.bukkit.entity.Mob;
import org.bukkit.entity.PigZombie;

import static dev.minecp.Ctx.check;

/** The nether worker's spoils: a mob's loot table rolled with no one's kill (Paper's LootContext keys). */
public final class NetherTests {
    private NetherTests() {}

    public static void loot(Ctx t) {
        t.sync(() -> {
            Mob mob = (Mob) t.world.createEntity(t.origin, PigZombie.class); // made, never spawned, as on a trip
            boolean flesh = false;
            for (int i = 0; i < 20 && !flesh; i++)
                flesh = NetherWorker.loot(mob, t.origin, 0).stream().anyMatch(s -> s.getType() == Material.ROTTEN_FLESH);
            check(flesh, "a zombified piglin's loot has rotten flesh");
        });
    }
}
