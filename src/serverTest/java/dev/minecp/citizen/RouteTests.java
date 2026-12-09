package dev.minecp.citizen;

import dev.minecp.Ctx;
import org.bukkit.Material;

import java.util.concurrent.CompletableFuture;

import static dev.minecp.Ctx.check;

/** A sign link's way search (Route.connects), run on another thread over copies of the chunks. */
public final class RouteTests {
    private RouteTests() {}

    public static void connects(Ctx t) {
        check(Boolean.TRUE.equals(await(t, t.sync(() -> Route.connects(t.at(0, 0, 0), t.at(20, 0, 0), 20_000)))), "a way over open ground");
        t.sync(() -> { // a closed box around the goal
            for (int x = 26; x <= 34; x++) for (int z = -4; z <= 4; z++) for (int y = 0; y < 3; y++)
                if (Math.abs(x - 30) == 4 || Math.abs(z) == 4) t.at(x, y, z).setType(Material.STONE);
        });
        check(Boolean.FALSE.equals(await(t, t.sync(() -> Route.connects(t.at(0, 0, 0), t.at(30, 0, 0), 20_000)))), "no way into a closed box");
        t.sync(() -> t.at(30, 0, -4).setType(Material.AIR)); // a door-sized gap in the box
        t.sync(() -> t.at(30, 1, -4).setType(Material.AIR));
        check(Boolean.TRUE.equals(await(t, t.sync(() -> Route.connects(t.at(0, 0, 0), t.at(30, 0, 0), 20_000)))), "a way in through a gap");
    }

    /** Ticks until the search is done (10 s at most): it may need the main thread for a block state it hasn't met. */
    private static Boolean await(Ctx t, CompletableFuture<Boolean> search) {
        long until = System.nanoTime() + 10_000_000_000L; // real time: the test server sprints its ticks
        while (!search.isDone() && System.nanoTime() < until) t.ticks(1);
        check(search.isDone(), "the search finished within 10 s");
        return search.join();
    }
}
