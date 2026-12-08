package dev.minecp.citizen;

import dev.minecp.Ctx;
import org.bukkit.Material;
import org.bukkit.block.Block;

import java.util.List;

import static dev.minecp.Ctx.check;

/** The raiders' spawn path (Route.outward): from a hut out toward where they land, the way they then walk in. */
public final class RaidPathTests {
    private RaidPathTests() {}

    public static void outward(Ctx t) {
        t.sync(() -> {
            for (int z = -30; z <= 30; z++) for (int y = 0; y < 3; y++) if (z != 12) t.at(20, y, z).setType(Material.STONE_BRICKS); // a wall with one gap
            Block from = t.at(0, 0, 0), toward = t.at(55, 0, 0);
            Route.Outward out = Route.outward(from, toward, b -> b.getX() >= toward.getX() - 5);
            List<Block> path = out.blocks();
            check(out.reached(), "a path that got there");
            check(path.getLast().getX() >= toward.getX() - 5, "it got out there: " + path.getLast());
            check(path.stream().anyMatch(b -> b.getX() == t.at(20, 0, 0).getX() && b.getZ() == t.at(0, 0, 12).getZ()), "through the gap");
            return null;
        });
    }
}
