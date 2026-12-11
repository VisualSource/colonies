package dev.minecp;

import dev.minecp.colony.Colony;
import dev.minecp.colony.Hut;
import dev.minecp.colony.Rank;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.util.UUID;

import static dev.minecp.Ctx.check;
import static dev.minecp.Ctx.equal;

/** /colonies run by a player: who may use what, and what it changes. */
public final class CommandTests {
    private CommandTests() {}

    static void commands(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        Player p = t.sync(() -> t.player("Commander"));
        t.sync(() -> {
            String id = c.id.toString();
            p.getInventory().clear();
            p.setOp(false);
            run(p, "give builderhut");
            check(p.getInventory().isEmpty(), "give is for operators");
            run(p, "colony canSpawnRaiders " + id + " false");
            check(c.raidable, "so is canSpawnRaiders");
            run(p, "colony setAbandoned " + id);
            check(c.owner != null, "a stranger can't abandon a colony");

            p.setOp(true);
            check(p.hasPermission("minecp.admin"), "an operator has minecp.admin");
            try {
                run(p, "give builderhut");
                check(java.util.Arrays.stream(p.getInventory().getContents()).anyMatch(i -> i != null && t.plugin.items.hutType(i) == Hut.Type.BUILDER), "an operator gets the hut");
                run(p, "colony canSpawnRaiders " + id + " false");
                check(!c.raidable, "raiders off");
                int before = c.colonists.size();
                run(p, "citizens spawnNew " + id);
                equal(before + 1, c.colonists.size(), "a new citizen");
                run(p, "colony setAbandoned " + id);
                check(c.owner == null, "abandoned");
                equal(Rank.NEUTRAL, c.permissions.rank(p.getUniqueId()), "an operator who isn't a member stays out of it");
            } finally {
                p.setOp(false);
            }
        });
    }

    private static void run(Player p, String args) {
        check(Bukkit.dispatchCommand(p, "colonies " + args), "/colonies " + args + " runs");
    }
}
