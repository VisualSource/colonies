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

    /**
     * A crafter's order saved for a hut whose chunk isn't loaded waits for it across refreshes and saves, and keeps
     * pointing at the same huts when an earlier hut is removed (their places in the list shift).
     */
    static void savedOrderWaits(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.sync(() -> {
            Hut gone = t.place(c, Hut.Type.HOUSE, 10, 0);
            org.bukkit.block.Block far = t.world.getBlockAt(t.origin.getBlockX() + 4000, t.origin.getBlockY(), t.origin.getBlockZ()); // not loaded
            check(!t.world.isChunkLoaded(far.getX() >> 4, far.getZ() >> 4), "the far hut's chunk isn't loaded");
            Hut farHut = c.addHut(Hut.Type.COOK, far);
            Hut sawmill = t.place(c, Hut.Type.SAWMILL, -10, 0);
            var yaml = new org.bukkit.configuration.file.YamlConfiguration();
            dev.minecp.colony.ColonyStore.save(c, yaml);
            yaml.set("requests.0.hut", c.huts.indexOf(farHut));
            yaml.set("requests.0.label", "16 planks");
            yaml.set("requests.0.crafter", c.huts.indexOf(sawmill));
            yaml.set("requests.0.share", 16);

            Colony loaded = dev.minecp.colony.ColonyStore.load(c.id, yaml);
            check(loaded != null, "it loads");
            Hut farLoaded = loaded.hutAt(far), sawLoaded = loaded.hutAt(sawmill.block);
            loaded.removeHut(loaded.hutAt(gone.block)); // every later hut moves up one place
            for (int n = 0; n < 20; n++) loaded.requests.refresh(); // past the 16 refreshes the others get
            check(!t.world.isChunkLoaded(far.getX() >> 4, far.getZ() >> 4), "still not loaded");
            var again = new org.bukkit.configuration.file.YamlConfiguration();
            dev.minecp.colony.ColonyStore.save(loaded, again);
            check(again.isConfigurationSection("requests.0"), "the order is still saved: " + again.get("requests"));
            Ctx.equal(loaded.huts.indexOf(farLoaded), again.getInt("requests.0.hut"), "it is still the far hut's");
            Ctx.equal(loaded.huts.indexOf(sawLoaded), again.getInt("requests.0.crafter"), "it is still the sawmill's");
            return null;
        });
    }
}
