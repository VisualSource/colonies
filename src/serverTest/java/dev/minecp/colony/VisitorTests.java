package dev.minecp.colony;

import dev.minecp.Ctx;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.UUID;

import static dev.minecp.Ctx.check;
import static dev.minecp.Ctx.equal;

/** The tavern's visitors (the mod's numbers, in Visitors). */
public final class VisitorTests {
    private VisitorTests() {}

    /** A built tavern gets a visitor once its first countdown runs out; paying what it asks recruits it (or it runs off with it, 3 in 100). */
    public static void recruit(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        Player p = t.sync(() -> t.player("Recruiter"));
        t.sync(() -> {
            Hut tavern = t.place(c, Hut.Type.TAVERN, 12, 0);
            tavern.level = 1;
            Hut house = t.place(c, Hut.Type.HOUSE, -12, 0);
            house.level = 5; // room for the visitor whatever moved in already
            c.visitors.colonyTick(9_999);
            check(c.visitors.list.isEmpty(), "no visitor before the 10000 ticks are up");
            c.visitors.colonyTick(1);
            equal(1, c.visitors.list.size(), "a visitor at 10000 ticks");
            var v = c.visitors.list.getFirst();
            check(v.tavern == tavern && v.count > 0, "it asks for something: " + v.count + " " + v.item);

            p.setGameMode(GameMode.SURVIVAL);
            p.getInventory().clear();
            if (v.count > 1) p.getInventory().addItem(new ItemStack(v.item, v.count - 1));
            check(c.visitors.recruit(p, v).startsWith("You need"), "not with one too few");
            check(c.visitors.list.contains(v), "it stays");
            p.getInventory().addItem(new ItemStack(v.item, 2));
            int before = c.colonists.size();
            String said = c.visitors.recruit(p, v);
            check(said.endsWith("joined " + c.name + ".") || said.endsWith("ran off!"), "joined or ran off: " + said);
            equal(1, p.getInventory().all(v.item).values().stream().mapToInt(ItemStack::getAmount).sum(), "the price taken, one left");
            check(!c.visitors.list.contains(v), "no longer a visitor");
            if (said.endsWith("joined " + c.name + ".")) check(c.colonists.size() == before + 1 && c.colonists.contains(v.colonist), "a citizen now");
            return null;
        });
    }
}
