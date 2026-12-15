package dev.minecp.colony;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/**
 * Where a citizen died (the mod's grave block): holds what it carried. A stone brick wall stands in for the block;
 * it turns mossy when it decays after 10 minutes, and 10 minutes later drops what is left and is gone, as in the mod.
 * Players open it to take things out.
 */
public final class Grave implements InventoryHolder {
    static final int DECAY_TICKS = 20 * 60 * 10; // the mod's DEFAULT_DECAY_TIMER
    static final Material BLOCK = Material.STONE_BRICK_WALL, DECAYED_BLOCK = Material.MOSSY_STONE_BRICK_WALL;

    public final Block block;
    public final String name, job; // who lies here, for the undertaker's named grave
    final int skin;                // for a citizen the undertaker brings back
    public final Inventory items;
    String citizen;                // the citizen as saved (YAML), for the undertaker; null in graves from before v1.3.0
    java.util.UUID who;            // the citizen's id, which its mourners know; null in saves from before 1.4.0
    public boolean reserved;       // an undertaker is working on it (not saved: the undertaker saves its grave)
    int timer = DECAY_TICKS;
    boolean decayed;

    Grave(Block block, String name, String job, int skin, List<ItemStack> contents) {
        this.block = block;
        this.name = name;
        this.job = job;
        this.skin = skin;
        this.items = Bukkit.createInventory(this, 54, Component.text("Grave of " + name));
        for (ItemStack i : contents) for (ItemStack over : items.addItem(i).values())
            block.getWorld().dropItemNaturally(block.getLocation().toCenterLocation(), over);
    }

    /** Its saved fields (Keys). Its block, who lies here, skin and items are read by {@link #read}, to make it. */
    void keys(Keys io) {
        if (!io.reading()) {
            ColonyStore.putLocation(io.section(), "block", block.getLocation());
            io.string("name", name);
            io.string("job", job);
            io.integer("skin", skin);
        }
        timer = io.integer("timer", timer);
        decayed = io.bool("decayed", decayed);
        citizen = io.string("citizen", citizen, null); // none before v1.3.0
        String id = io.string("who", who == null ? null : who.toString(), null); // none in older saves
        if (io.reading()) who = id == null ? null : java.util.UUID.fromString(id);
        if (!io.reading()) io.section().set("items", java.util.Arrays.stream(items.getContents()).filter(java.util.Objects::nonNull).toList());
    }

    /** Whether {@code mourned} lies here: by id, or by name where an older save or grave has none. */
    boolean holds(dev.minecp.citizen.Family.Kin mourned) {
        return mourned.id() != null && who != null ? mourned.id().equals(who) : mourned.name().equals(name);
    }

    /** A grave as saved, or null if its world isn't loaded. */
    static Grave read(org.bukkit.configuration.ConfigurationSection gs) {
        Location at = ColonyStore.getLocation(gs, "block");
        if (at == null) return null;
        List<ItemStack> contents = new ArrayList<>();
        for (Object o : gs.getList("items", List.of())) if (o instanceof ItemStack it) contents.add(it);
        Grave g = new Grave(at.getBlock(), gs.getString("name"), gs.getString("job"), gs.getInt("skin"), contents);
        g.keys(Keys.reader(gs));
        return g;
    }

    @Override
    public @NotNull Inventory getInventory() {
        return items;
    }

    /**
     * Counts down by {@code ticks}. @return false once it has fully decayed: its items are dropped and the block is gone.
     */
    boolean decay(int ticks) {
        if ((timer -= ticks) > 0) return true;
        if (!decayed) {
            decayed = true;
            timer = DECAY_TICKS;
            if (block.getType() == BLOCK) block.setType(DECAYED_BLOCK);
            return true;
        }
        dropAll();
        if (block.getType() == BLOCK || block.getType() == DECAYED_BLOCK) block.setType(Material.AIR);
        return false;
    }

    boolean isLoaded() {
        return block.getWorld().isChunkLoaded(block.getX() >> 4, block.getZ() >> 4);
    }

    public void dropAll() {
        Location at = block.getLocation().toCenterLocation();
        for (ItemStack i : items.getContents()) if (i != null) at.getWorld().dropItemNaturally(at, i);
        items.clear();
        new ArrayList<>(items.getViewers()).forEach(org.bukkit.entity.HumanEntity::closeInventory);
    }

    /**
     * A spot for a grave near where it died, as the mod looks: the nearest air block on solid ground, within 10. In
     * water, with air within 10 above, within 16 around and 1 up or down (ours: from the surface, not the bottom where
     * it sank, so a drowned citizen gets a grave on the nearest shore). Null in lava or deeper water (the mod makes no
     * grave there).
     */
    static Block spot(Block died) {
        if (died.getType() == Material.LAVA) return null;
        if (died.getType() != Material.WATER) return nearest(died, 10, 10);
        for (int up = 1; up <= 10; up++) {
            Block above = died.getRelative(0, up, 0);
            if (above.getType().isAir()) return nearest(above, 16, 1);
        }
        return null;
    }

    private static Block nearest(Block from, int across, int upDown) {
        Block best = null;
        double bestD = Double.MAX_VALUE;
        for (int dx = -across; dx <= across; dx++) for (int dz = -across; dz <= across; dz++) for (int dy = -upDown; dy <= upDown; dy++) {
            Block b = from.getRelative(dx, dy, dz);
            if (!b.getType().isAir() || !b.getRelative(0, -1, 0).getType().isSolid()) continue;
            double d = dx * dx + dy * dy + dz * dz;
            if (d < bestD) { bestD = d; best = b; }
        }
        return best;
    }
}
