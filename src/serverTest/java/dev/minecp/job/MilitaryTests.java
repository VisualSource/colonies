package dev.minecp.job;

import dev.minecp.Ctx;
import dev.minecp.citizen.Colonist;
import dev.minecp.colony.Colony;
import dev.minecp.colony.Hut;
import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Skeleton;
import org.bukkit.entity.Zombie;

import java.util.UUID;

import static dev.minecp.Ctx.check;

/** Guards and hostile mobs around citizens. */
public final class MilitaryTests {
    private MilitaryTests() {}

    private static final int MINUTE = 20 * 60;

    /**
     * A hurt citizen calls the guards (the mod's callForHelp): a guard 45 blocks from the hurt one doesn't come for a hurt
     * guard's 30-block call, but does for a citizen's 300; within 5 s a second call does nothing.
     */
    public static void callForHelp(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.await("a citizen out", 2 * MINUTE, () -> !c.colonists.isEmpty() && c.colonists.getFirst().living() != null);
        Guard g = t.sync(() -> {
            Hut tower = t.place(c, Hut.Type.GUARD_TOWER, 4, 0);
            tower.level = 1;
            Guard j = (Guard) c.jobsAt(tower).getFirst();
            if (c.worker(j) == null) c.hire(j, c.colonists.getFirst());
            return j;
        });
        t.await("the guard to be out", MINUTE, () -> c.worker(g) != null && c.worker(g).living() != null);
        t.sync(() -> {
            Colonist guard = c.worker(g), victim = new Colonist(UUID.randomUUID(), "Victim", 0, guard.location().add(45, 0, 0)); // the call needs no body
            Zombie z = t.spawned(guard.location().getWorld().spawn(guard.location().add(47, 0, 0), Zombie.class, m -> m.setAI(false)));
            Guard.callForHelp(c, victim, z, Guard.GUARD_HELP_RANGE);
            check(g.target() == null, "a 30-block call doesn't reach a guard 45 off");
            Guard.callForHelp(c, victim, z, Guard.HELP_RANGE);
            check(g.target() == null, "within 5 s a second call does nothing");
            victim.helpCalledAt -= 100;
            Guard.callForHelp(c, victim, z, Guard.HELP_RANGE);
            check(g.target() == z, "a citizen's call has the guard attack, got " + g.target());
            return null;
        });
    }

    /** Every hostile mob goes after citizens (the mod's mobattackcitizens): a skeleton, which vanilla never sets on villagers, targets a citizen's legs. */
    public static void huntCitizens(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.await("a citizen to be out", 2 * MINUTE, () -> !c.colonists.isEmpty() && c.colonists.getFirst().living() != null);
        Colonist x = c.colonists.getFirst();
        Skeleton s = t.sync(() -> {
            x.talkTicks = 20 * 60; // stands still
            return t.spawned(x.location().getWorld().spawn(x.location().add(4, 0, 0), Skeleton.class, m -> {
                m.setShouldBurnInDay(false);
                m.setRemoveWhenFarAway(false);
            }));
        });
        t.sync(() -> check(Bukkit.getMobGoals().getAllGoals(s).stream().anyMatch(goal -> goal.getKey().getNamespacedKey().getKey().equals("hunt_citizens")), "the skeleton has the goal"));
        t.await("the skeleton to target the citizen", 200, () -> {
            Entity target = s.getTarget();
            return target != null && target.getScoreboardTags().contains(Colonist.LEGS_TAG);
        });
    }
}
