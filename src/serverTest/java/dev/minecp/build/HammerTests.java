package dev.minecp.build;

import dev.minecp.ColonyTests;
import dev.minecp.Ctx;
import dev.minecp.colony.Colony;
import dev.minecp.colony.Hut;
import dev.minecp.colony.Rank;
import dev.minecp.job.Builder;
import org.bukkit.Bukkit;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;

import java.util.UUID;

import static dev.minecp.Ctx.check;

/** The Builder's Assistant Hammers: a player places a builder's next block from their own inventory. */
public final class HammerTests {
    private HammerTests() {}

    private static final int MINUTE = 20 * 60;

    public static void placesForBuilder(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.await("a citizen to move in", 2 * MINUTE, () -> !c.colonists.isEmpty());
        Hut hut = t.sync(() -> {
            Hut h = t.place(c, Hut.Type.BUILDER, 16, 0);
            check(c.requestUpgrade(h, t.plugin.claims) == null, "the build is queued");
            return h;
        });
        // its chest stocked as a player would, until the site is cleared and blocks go down
        t.await("the builder to start and finish clearing", 20 * MINUTE, () -> c.builders().stream().anyMatch(b -> b.order != null
                && b.order.next(b.protect) != null && !b.order.next(b.protect).isClear()), () -> ColonyTests.supply(c, hut));
        t.sync(() -> {
            Builder b = c.builders().stream().filter(x -> x.order != null).findFirst().orElseThrow();
            BuildOrder.Step s = b.order.upcoming().stream().filter(x -> !x.isClear() && x.item() != null && !x.done()
                    && (x.block().isEmpty() || x.block().isLiquid()) && !b.protect.test(x.block())).findFirst().orElseThrow();
            Player p = t.player("Helper");
            ItemStack hammer = Hammers.item(Hammers.Tier.GOLD);
            p.getInventory().setItemInMainHand(hammer);
            p.getInventory().addItem(s.item().asQuantity(2));
            click(p, s.block());
            check(!s.done(), "a stranger's hammer places nothing");
            c.permissions.setRank(p.getUniqueId(), p.getName(), Rank.OFFICER);
            p.getInventory().removeItem(s.item().asQuantity(2));
            click(p, s.block());
            check(!s.done(), "nothing is placed without the item");
            p.getInventory().addItem(s.item().asQuantity(2));
            p.setCooldown(hammer, 0);
            click(p, s.block());
            check(s.done(), "the hammer placed " + s.data().getMaterial() + " for the builder");
            check(p.getInventory().containsAtLeast(s.item(), 1) && !p.getInventory().containsAtLeast(s.item(), 2), "one item was used");
            check(((Damageable) p.getInventory().getItemInMainHand().getItemMeta()).getDamage() == 1, "the hammer wore by 1");
        });
    }

    /** Right-clicks the top of the block under {@code target} with the held item: the hammer's target is {@code target}. */
    private static void click(Player p, Block target) {
        Bukkit.getPluginManager().callEvent(new PlayerInteractEvent(p, Action.RIGHT_CLICK_BLOCK, p.getInventory().getItemInMainHand(),
                target.getRelative(BlockFace.DOWN), BlockFace.UP, EquipmentSlot.HAND));
    }
}
