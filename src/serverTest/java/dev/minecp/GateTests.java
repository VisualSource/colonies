package dev.minecp;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.util.List;

import static dev.minecp.Ctx.check;
import static dev.minecp.Ctx.equal;

/** The mod's gates: one grid that opens and closes together, its top row staying (the spikes), and comes down whole. */
public final class GateTests {
    private GateTests() {}

    static void gate(Ctx t) {
        Player p = t.sync(() -> t.player("Gatekeeper"));
        t.sync(() -> {
            Block corner = t.at(4, 0, 4);
            for (int x = 0; x < 3; x++) for (int y = 0; y < 3; y++) {
                Block b = corner.getRelative(x, y, 0);
                b.setType(Gates.Kind.IRON.block);
                Gates.register(b, Gates.Kind.IRON);
            }
            Block middle = corner.getRelative(1, 1, 0);
            List<Block> gate = Gates.gate(middle);
            equal(9, gate.size(), "the whole 3 by 3 from any of its blocks");
            equal(90f, Gates.hardness(gate), "each iron block's 10, together");
            check(Gates.closed(middle), "closed");

            click(p, middle);
            for (Block b : gate) {
                boolean top = b.getY() == corner.getY() + 2;
                equal(top ? Gates.Kind.IRON.block : Material.STRUCTURE_VOID, b.getType(), "open, but the top row " + b);
            }
            check(!Gates.closed(middle) && Gates.kind(middle) == Gates.Kind.IRON, "still a gate block, open");
            click(p, corner.getRelative(2, 2, 0)); // a spike closes it too
            check(gate.stream().allMatch(Gates::closed), "closed again");

            equal(9, Gates.remove(corner), "taken down whole");
            check(gate.stream().allMatch(b -> b.getType() == Material.AIR && Gates.kind(b) == null), "nothing left");
        });
    }

    private static void click(Player p, Block b) {
        Bukkit.getPluginManager().callEvent(new PlayerInteractEvent(p, Action.RIGHT_CLICK_BLOCK, null, b, BlockFace.NORTH, EquipmentSlot.HAND));
    }
}
