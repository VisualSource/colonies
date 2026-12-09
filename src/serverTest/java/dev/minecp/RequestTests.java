package dev.minecp;

import dev.minecp.colony.Colony;
import dev.minecp.colony.Hut;
import dev.minecp.job.PostBox;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.UUID;

import static dev.minecp.Ctx.check;

/** Filling and cancelling requests from the request screens. */
final class RequestTests {
    private RequestTests() {}

    /**
     * Give takes what the player carries, but not what it wears, into the hut's chest, up to the amount asked for; Cancel
     * drops a postbox order (the mod's fulfil and cancel buttons).
     */
    static void giveAndCancel(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.sync(() -> {
            Hut box = t.place(c, Hut.Type.POST_BOX, 10, 0);
            PostBox pb = (PostBox) c.jobAt(box);
            pb.order(new ItemStack(Material.OAK_LOG), 10, false);
            c.requests.refresh();
            var r = c.requests.of(pb).getFirst();
            check(r.amount() == 10, "the order asks for 10, got " + r.amount());

            Player p = t.player("giver");
            p.setGameMode(GameMode.SURVIVAL);
            p.getInventory().clear();
            p.getInventory().setItemInOffHand(new ItemStack(Material.OAK_LOG, 5)); // not given: held in the off hand
            p.getInventory().addItem(new ItemStack(Material.OAK_LOG, 6), new ItemStack(Material.STONE, 3));
            check(dev.minecp.logistics.Requests.canGive(p, r), "a player with logs can give");
            String why = c.requests.give(r, p);
            check(why == null, "given, got " + why);
            check(!p.getInventory().contains(Material.OAK_LOG) && p.getInventory().getItemInOffHand().getAmount() == 5, "the six carried logs are gone, the off hand's kept");
            check(c.storage(box).contains(Material.OAK_LOG, 6), "the logs are in the postbox");
            var after = c.requests.of(pb);
            check(after.size() == 1 && after.getFirst().amount() == 4, "4 still asked for, got " + after.stream().map(x -> x.amount()).toList());
            check(!dev.minecp.logistics.Requests.canGive(p, after.getFirst()), "nothing more to give");

            var chest = c.storage(box); // a full chest: what doesn't fit goes back to the player
            pb.order(new ItemStack(Material.OAK_BOAT), 3, false); // boats don't stack: one free slot takes one
            c.requests.refresh();
            var boats = c.requests.of(pb).stream().filter(x -> x.label().contains("boat")).findFirst().orElseThrow();
            for (int i = 0; i < chest.getSize(); i++) if (chest.getItem(i) == null) chest.setItem(i, new ItemStack(Material.STONE, 64));
            chest.setItem(chest.first(Material.STONE), null);
            p.getInventory().addItem(new ItemStack(Material.OAK_BOAT), new ItemStack(Material.OAK_BOAT), new ItemStack(Material.OAK_BOAT));
            why = c.requests.give(boats, p);
            check(why != null && why.contains("took 1"), "one fits, got " + why);
            check(chest.contains(Material.OAK_BOAT, 1) && p.getInventory().all(Material.OAK_BOAT).size() == 2, "the two that didn't fit are back with the player");
            pb.orders.removeIf(o -> o.item.getType() == Material.OAK_BOAT);
            c.requests.refresh();

            c.requests.cancel(c.requests.of(pb).getFirst());
            check(pb.orders.isEmpty() && c.requests.of(pb).isEmpty(), "the cancelled order is gone");
            p.getInventory().setItemInOffHand(null);
            return null;
        });
    }
}
