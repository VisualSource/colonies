package dev.minecp.citizen;

import dev.minecp.Ctx;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.data.Openable;
import org.bukkit.block.data.type.Door;
import org.bukkit.entity.Horse;

import java.util.UUID;

import static dev.minecp.Ctx.check;

/** Cavalry: a citizen on horseback follows a horse's route, through fence gates but never doors (the mod's mounted pathing), and only where a horse fits. */
public final class RidingTests {
    private RidingTests() {}

    public static void gate(Ctx t) {
        // a wall across the way with an oak door straight ahead and a double fence gate off to the side (a horse needs 2 wide)
        Colonist c = t.sync(() -> {
            for (int z = -12; z <= 24; z++) for (int y = 0; y < 3; y++) t.at(10, y, z).setType(Material.STONE_BRICKS);
            t.at(10, 0, 6).setType(Material.AIR);
            t.at(10, 1, 6).setType(Material.AIR);
            Door lower = (Door) Material.OAK_DOOR.createBlockData();
            lower.setHalf(org.bukkit.block.data.Bisected.Half.BOTTOM);
            Door upper = (Door) lower.clone();
            upper.setHalf(org.bukkit.block.data.Bisected.Half.TOP);
            t.at(10, 0, 6).setBlockData(lower, false);
            t.at(10, 1, 6).setBlockData(upper, false);
            for (int z = 1; z <= 2; z++) {
                t.at(10, 0, z).setType(Material.OAK_FENCE_GATE);
                t.at(10, 1, z).setType(Material.AIR);
                t.at(10, 2, z).setType(Material.AIR);
            }
            Colonist n = new Colonist(UUID.randomUUID(), "Rider", 0, t.at(0, 0, 6).getLocation().add(0.5, 0, 0.5));
            n.tick(); // spawns it
            Horse h = t.spawned(t.world.spawn(t.at(0, 0, 6).getLocation().add(0.5, 0, 0.5), Horse.class, x -> x.setTamed(true)));
            check(n.ride(h), "it got on the horse");
            return n;
        });
        Location end = t.sync(() -> t.at(20, 0, 6).getLocation().add(0.5, 0, 0.5));
        check(t.sync(() -> c.walk(end)), "a horse's route past the wall");
        boolean arrived = false, doorOpened = false;
        int ticks = 0;
        for (; ticks < 600 && !arrived; ticks++) {
            boolean[] now = t.sync(() -> {
                c.keepRiding();
                c.tick();
                return new boolean[]{c.location().distance(end) < 2, ((Openable) t.at(10, 0, 6).getBlockData()).isOpen()};
            });
            arrived = now[0];
            doorOpened |= now[1];
            t.ticks(1);
        }
        boolean done = arrived, opened = doorOpened;
        int took = ticks;
        t.sync(() -> {
            check(done, "it rode past the wall (" + took + " ticks, at " + c.location().toVector() + ")");
            check(c.mount() != null, "still on the horse");
            check(!opened, "it never used the door");
            check(c.stats.teleports == 0, "it rode there, no teleport (" + c.stats.teleports + ", stuck " + c.stats.stuck + ")");
            c.despawn();
        });
    }

    public static void narrowTeleport(Ctx t) {
        // a one-wide gap between two walls: room for a citizen, not for a horse
        Horse[] horse = new Horse[1];
        Colonist c = t.sync(() -> {
            for (int z = 4; z <= 8; z++) for (int y = 0; y < 3; y++) { t.at(9, y, z).setType(Material.STONE_BRICKS); t.at(11, y, z).setType(Material.STONE_BRICKS); }
            Colonist n = new Colonist(UUID.randomUUID(), "Rider", 0, t.at(0, 0, 6).getLocation().add(0.5, 0, 0.5));
            n.tick();
            horse[0] = t.spawned(t.world.spawn(t.at(0, 0, 6).getLocation().add(0.5, 0, 0.5), Horse.class, x -> x.setTamed(true)));
            check(n.ride(horse[0]), "it got on the horse");
            n.teleportTo(t.at(10, 0, 6));
            return n;
        });
        for (int i = 0; i < 20; i++) { t.sync(c::tick); t.ticks(1); }
        t.sync(() -> {
            Horse h = horse[0];
            check(c.mount() == null, "off the horse: it went on foot");
            check(c.location().getBlock().equals(t.at(10, 0, 6)), "the rider is in the gap (" + c.location().toVector() + ", gap " + t.at(10, 0, 6).getLocation().toVector() + ")");
            check(h.getLocation().distance(t.at(0, 0, 6).getLocation().add(0.5, 0, 0.5)) < 1.5, "the horse stayed where it had room (" + h.getLocation().toVector() + ")");
            check(h.getHealth() == h.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue(), "and isn't hurt (" + h.getHealth() + ")");
            c.despawn();
        });
    }
}
