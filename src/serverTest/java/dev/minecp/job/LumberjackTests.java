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
        int max = Lumberjack.maxTreeLogs;
        try {
            t.sync(() -> {
                Block base = t.at(5, 0, 5);
                for (int y = 0; y < 6; y++) base.getRelative(0, y, 0).setType(Material.OAK_LOG);
                for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                    Block leaf = base.getRelative(dx, 6, dz);
                    leaf.setType(Material.OAK_LEAVES);
                    if (leaf.getBlockData() instanceof Leaves l) { l.setPersistent(false); leaf.setBlockData(l, false); }
                }
                var tree = Lumberjack.tree(base);
                check(tree != null && tree.size() == 6, "6 logs under natural leaves make a tree: " + tree);
                Lumberjack.maxTreeLogs = 5;
                check(Lumberjack.tree(base) == null, "not with a limit of 5");
            });
        } finally {
            Lumberjack.maxTreeLogs = max;
        }
    }
}
