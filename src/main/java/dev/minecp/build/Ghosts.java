package dev.minecp.build;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Previews drawn with block displays, for the build tool ({@link Placement}) and the Build Goggles ({@link Goggles}):
 * ghost blocks at 90% size and line boxes (the mod draws see-through blueprints and line boxes with its own renderer).
 * All are hidden until shown to a player, and never saved.
 */
final class Ghosts {
    static final float SCALE = 0.9f; // a bit smaller than real blocks, so it reads as a preview
    private static final float LINE = 0.08f, MARK = 0.04f; // the mod's box line widths, in blocks here
    private static final BlockFace[] FACES = {BlockFace.UP, BlockFace.DOWN, BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST};

    private Ghosts() {}

    /**
     * The order's blocks worth drawing: not air or foundation filler, not walled in on all sides by its own solid blocks
     * (they can't be seen), and with {@code remaining} only those not in place yet (a real block hides its ghost anyway).
     */
    static List<BuildOrder.Step> visible(BuildOrder o, boolean remaining) {
        Set<Block> solid = new HashSet<>();
        for (BuildOrder.Step st : o.steps) if (!st.isClear() && !st.fill() && st.data().getMaterial().isOccluding()) solid.add(st.block());
        List<BuildOrder.Step> out = new ArrayList<>();
        for (BuildOrder.Step st : o.steps) {
            if (st.isClear() || st.fill() || remaining && st.done()) continue;
            for (BlockFace f : FACES) if (!solid.contains(st.block().getRelative(f))) { out.add(st); break; }
        }
        return out;
    }

    /** A building's blue box, and with {@code ghosts} ghosts of its blocks still to place. */
    static List<BlockDisplay> of(BuildOrder o, boolean ghosts) {
        List<BlockDisplay> out = new ArrayList<>();
        if (ghosts) for (BuildOrder.Step st : visible(o, true)) out.add(ghost(st.block(), st.data()));
        out.addAll(box(o));
        return out;
    }

    /** One ghost block. */
    static BlockDisplay ghost(Block b, BlockData data) {
        return display(b.getLocation(), data, new Vector3f((1 - SCALE) / 2), new Vector3f(SCALE), 0, 0);
    }

    /** The blocks the order covers: x0, y0, z0, x1, y1, z1, all inclusive. */
    static int[] bounds(BuildOrder o) {
        int y0 = Integer.MAX_VALUE, y1 = Integer.MIN_VALUE;
        for (BuildOrder.Step st : o.steps) { y0 = Math.min(y0, st.block().getY()); y1 = Math.max(y1, st.block().getY()); }
        return new int[]{o.minX, y0, o.minZ, o.maxX, y1, o.maxZ};
    }

    /** A blue line box around everything the order covers (the mod's blueprint box). */
    static List<BlockDisplay> box(BuildOrder o) {
        int[] b = bounds(o);
        return lines(new Location(o.origin.getWorld(), b[0], b[1], b[2]), b[3] + 1 - b[0], b[4] + 1 - b[1], b[5] + 1 - b[2], Material.BLUE_CONCRETE, LINE);
    }

    /** A thin line box around one block (the mod's anchor and builder marks). */
    static List<BlockDisplay> cube(Block b, Material colour) {
        return lines(b.getLocation(), 1, 1, 1, colour, MARK);
    }

    /** The 12 edges of a box from {@code min}, sized dx by dy by dz, all spawned at {@code min}. */
    private static List<BlockDisplay> lines(Location min, float dx, float dy, float dz, Material colour, float thick) {
        float h = thick / 2;
        float[][] edges = { // offset x, y, z, then size x, y, z
                {0, -h, -h, dx, thick, thick}, {0, dy - h, -h, dx, thick, thick}, {0, -h, dz - h, dx, thick, thick}, {0, dy - h, dz - h, dx, thick, thick},
                {-h, 0, -h, thick, dy, thick}, {dx - h, 0, -h, thick, dy, thick}, {-h, 0, dz - h, thick, dy, thick}, {dx - h, 0, dz - h, thick, dy, thick},
                {-h, -h, 0, thick, thick, dz}, {dx - h, -h, 0, thick, thick, dz}, {-h, dy - h, 0, thick, thick, dz}, {dx - h, dy - h, 0, thick, thick, dz}};
        BlockData data = colour.createBlockData();
        List<BlockDisplay> out = new ArrayList<>();
        // the client skips a display whose box is off screen: give each edge the whole box's size, or a long edge vanishes
        for (float[] e : edges)
            out.add(display(min, data, new Vector3f(e[0], e[1], e[2]), new Vector3f(e[3], e[4], e[5]), 2 * Math.max(dx, dz) + 1, dy + 1));
        return out;
    }

    /** A full-bright block display, hidden until shown, not saved; a cull size of 0 keeps the default. */
    private static BlockDisplay display(Location at, BlockData data, Vector3f offset, Vector3f size, float cullWidth, float cullHeight) {
        return at.getWorld().spawn(at, BlockDisplay.class, d -> {
            d.setBlock(data);
            d.setTransformation(new Transformation(offset, new AxisAngle4f(), size, new AxisAngle4f()));
            d.setBrightness(new Display.Brightness(15, 15)); // readable at night
            if (cullWidth > 0) { d.setDisplayWidth(cullWidth); d.setDisplayHeight(cullHeight); }
            d.setVisibleByDefault(false);
            d.setPersistent(false);
        });
    }
}
