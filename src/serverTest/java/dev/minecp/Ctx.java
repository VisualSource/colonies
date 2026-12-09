package dev.minecp;

import dev.minecp.colony.Colony;
import dev.minecp.colony.Hut;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

/**
 * What a scenario works with. It runs on the test thread: touch the world only inside {@link #sync}, and wait in game
 * ticks with {@link #ticks(int)} or {@link #await}. Each scenario gets its own spot, far from the others, with the
 * chunks around it kept loaded and ticking; what it makes through here is removed afterwards.
 */
public final class Ctx {
    private static final int SPACING = 4096; // blocks between scenarios: more than any colony's claims reach
    private static final int RADIUS = 4;     // chunks kept loaded around the spot

    public final ServerTests plugin;
    public final World world = Bukkit.getWorlds().getFirst();
    /** The spot: on the ground (the first air block above the flat world's surface). */
    public final Location origin;
    private final List<Colony> colonies = new ArrayList<>();
    private final List<Entity> entities = new ArrayList<>();
    private final List<Chunk> loaded = new ArrayList<>();
    private int startTick;

    Ctx(ServerTests plugin, int index) {
        this.plugin = plugin;
        this.origin = new Location(world, index * SPACING + 8, 0, 8);
    }

    void prepare() {
        sync(() -> {
            world.setStorm(false); // rain idles citizens: a long run would time out waiting for them
            world.setClearWeatherDuration(Integer.MAX_VALUE);
            world.setTime(1000); // morning: citizens go home at night, and a long run reaches it
            int cx = origin.getBlockX() >> 4, cz = origin.getBlockZ() >> 4;
            for (int x = cx - RADIUS; x <= cx + RADIUS; x++)
                for (int z = cz - RADIUS; z <= cz + RADIUS; z++) {
                    Chunk c = world.getChunkAt(x, z);
                    c.setForceLoaded(true); // force-loaded chunks tick their entities with nobody online
                    loaded.add(c);
                }
            origin.setY(world.getHighestBlockYAt(origin) + 1);
            startTick = Bukkit.getCurrentTick();
        });
    }

    void cleanUp() {
        sync(() -> {
            for (Colony c : colonies) plugin.delete(c, "server test", false); // buildings stay: each scenario has its own spot
            entities.forEach(Entity::remove);
            loaded.forEach(c -> c.setForceLoaded(false));
        });
    }

    int ticks() {
        return Bukkit.getCurrentTick() - startTick;
    }

    /** The block at this offset from the spot. */
    public Block at(int dx, int dy, int dz) {
        return origin.clone().add(dx, dy, dz).getBlock();
    }

    /** Runs this on the main thread and returns its result. */
    public <V> V sync(Callable<V> task) {
        if (Bukkit.isPrimaryThread()) throw new IllegalStateException("sync() from the main thread");
        Throwable[] failed = new Throwable[1];
        V result;
        try { // Bukkit's future only catches Exceptions: a failed check (an AssertionError) would be lost, so it is caught here
            result = Bukkit.getScheduler().callSyncMethod(plugin, () -> {
                try {
                    return task.call();
                } catch (Throwable e) {
                    failed[0] = e;
                    return null;
                }
            }).get(5, TimeUnit.MINUTES);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        if (failed[0] instanceof RuntimeException r) throw r;
        if (failed[0] instanceof Error er) throw er;
        if (failed[0] != null) throw new RuntimeException(failed[0]);
        return result;
    }

    public void sync(Runnable task) {
        sync(() -> {
            task.run();
            return null;
        });
    }

    /** Waits this many game ticks. */
    public void ticks(int n) {
        CountDownLatch done = new CountDownLatch(1);
        Bukkit.getScheduler().runTaskLater(plugin, done::countDown, Math.max(1, n));
        try {
            if (!done.await(10, TimeUnit.MINUTES)) throw new AssertionError("the server stopped ticking");
        } catch (InterruptedException e) {
            throw new RuntimeException(e);
        }
    }

    /** Waits until {@code done} holds (checked on the main thread every 10 ticks); fails after {@code timeout} ticks. */
    public void await(String what, int timeout, BooleanSupplier done) {
        await(what, timeout, done, () -> {});
    }

    /** As {@link #await(String, int, BooleanSupplier)}, running {@code meanwhile} on the main thread at each check. */
    public void await(String what, int timeout, BooleanSupplier done, Runnable meanwhile) {
        int until = Bukkit.getCurrentTick() + timeout;
        while (!sync(() -> {
            meanwhile.run();
            return done.getAsBoolean();
        })) {
            if (Bukkit.getCurrentTick() > until) throw new AssertionError("timed out after " + timeout + " ticks waiting for " + what);
            ticks(10);
        }
    }

    public static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }

    public static void equal(Object expected, Object actual, String what) {
        if (!java.util.Objects.equals(expected, actual)) throw new AssertionError(what + ": expected " + expected + ", got " + actual);
    }

    /** Keeps track of an entity the scenario spawned, to remove it afterwards. */
    public <E extends Entity> E spawned(E e) {
        entities.add(e);
        return e;
    }

    /** Founds a colony on a Town Hall at the spot, owned by {@code owner}, as a player founding one by hand does. */
    public Colony found(UUID owner) {
        return sync(() -> {
            Block hall = at(0, 0, 0);
            hall.setType(Hut.Type.TOWN_HALL.block);
            Colony c = plugin.found(owner, "Test " + owner.toString().substring(0, 4), hall, Hut.Placing.byHand(0));
            colonies.add(c);
            return c;
        });
    }

    /** A hut placed by hand at this offset from the spot (main thread). */
    public Hut place(Colony c, Hut.Type type, int dx, int dz) {
        Block b = at(dx, 0, dz);
        b.setType(type.block);
        Hut hut = c.addHut(type, b);
        c.place(hut, Hut.Placing.byHand(0));
        return hut;
    }

    /** A fake player standing at the spot (main thread): see {@link FakePlayer}. */
    public Player player(String name) {
        return FakePlayer.create(name, origin);
    }
}
