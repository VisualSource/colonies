package dev.minecp.job;

import dev.minecp.Ctx;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.Leaves;

import static dev.minecp.Ctx.check;

/** The lumberjack's idea of a tree. */
public final class LumberjackTests {
    private LumberjackTests() {}

    /** gameplay.max-tree-size: more connected logs than it is a build, not a tree (the mod's maxTreeSize). */
    public static void treeSize(Ctx t) {
        dev.minecp.Config before = dev.minecp.Config.current;
        try {
            t.sync(() -> {
                Block base = t.at(5, 0, 5);
                for (int y = 0; y < 6; y++) base.getRelative(0, y, 0).setType(Material.OAK_LOG);
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                    Block leaf = base.getRelative(dx, 6, dz);
                    leaf.setType(Material.OAK_LEAVES);
                    if (leaf.getBlockData() instanceof Leaves l) { l.setPersistent(false); leaf.setBlockData(l, false); }
                }
                var tree = Lumberjack.tree(base, null);
                check(tree != null && tree.size() == 6, "6 logs under natural leaves make a tree: " + tree);
                dev.minecp.Config.current = dev.minecp.Config.with("gameplay:\n  max-tree-size: 5");
                check(Lumberjack.tree(base, null) == null, "not with a limit of 5");
            });
        } finally {
            dev.minecp.Config.current = before;
        }
    }

    /** A tree against a hut's log is cut without it: logs inside the colony's buildings are neither taken nor followed (the mod's Tree). */
    public static void treeBesideHut(Ctx t) {
        dev.minecp.colony.Colony c = t.found(java.util.UUID.randomUUID());
        t.sync(() -> {
            dev.minecp.colony.Hut h = t.place(c, dev.minecp.colony.Hut.Type.HOUSE, 20, 0);
            h.level = 1;
            var o = h.built();
            check(o != null, "the house's building is in the data pack");
            o.paste();
            int[] box = c.footprint(h);
            check(box != null, "the house has a footprint");
            Block base = t.origin.getWorld().getBlockAt(box[1], t.origin.getBlockY(), box[2] + 1); // just outside its east side
            for (int y = 0; y < 5; y++) base.getRelative(0, y, 0).setType(Material.OAK_LOG);
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                Block leaf = base.getRelative(dx, 5, dz);
                if (!leaf.getType().isAir()) continue;
                leaf.setType(Material.OAK_LEAVES);
                if (leaf.getBlockData() instanceof Leaves l) { l.setPersistent(false); leaf.setBlockData(l, false); }
            }
            Block beam = base.getRelative(-1, 2, 0); // inside the house, touching the trunk
            beam.setType(Material.OAK_LOG);
            check(c.inBuilding(beam.getLocation()), "the beam is in the house");
            var all = Lumberjack.tree(base, null);
            check(all != null && all.contains(beam), "without the colony the beam is part of it");
            var mine = Lumberjack.tree(base, c);
            check(mine != null && !mine.contains(beam) && mine.size() == 5, "with it, the trunk alone: " + mine);
        });
    }
}
