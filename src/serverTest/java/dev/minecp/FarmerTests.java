package dev.minecp;

import dev.minecp.colony.Colony;
import dev.minecp.colony.Hut;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.Ageable;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static dev.minecp.Ctx.check;

/** The farmer on its fields. */
final class FarmerTests {
    private FarmerTests() {}

    private static final int MINUTE = 20 * 60;

    /**
     * A farmer with no potatoes left to plant still harvests its ripe ones (a report: it planted them but never harvested;
     * it waited at the planting stage for potatoes, which get eaten, where the mod's moves on).
     */
    static void potatoes(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.await("a citizen to move in", 2 * MINUTE, () -> !c.colonists.isEmpty());
        List<Block> crops = t.sync(() -> {
            Hut farm = t.place(c, Hut.Type.FARMER, 10, 0);
            farm.level = 1;
            Hut field = t.place(c, Hut.Type.FIELD, 10, 10);
            field.seed = Material.POTATO;
            java.util.Arrays.fill(field.extent, 1);
            t.at(12, -1, 10).setType(Material.WATER); // keeps the farmland wet: dry and empty, it turns back to dirt
            List<Block> out = new ArrayList<>();
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                t.at(10 + dx, -1, 10 + dz).setType(Material.FARMLAND);
                Block crop = t.at(10 + dx, 0, 10 + dz);
                if (dz == 1) continue; // empty plots to plant, with no potatoes anywhere
                Ageable ripe = (Ageable) Material.POTATOES.createBlockData();
                ripe.setAge(ripe.getMaximumAge());
                crop.setBlockData(ripe, false);
                out.add(crop);
            }
            field.stage = 1; // planting
            c.day++; // a new colony day: each field gets its day's work
            return out;
        });
        t.await("a farmer to be hired", 2 * MINUTE, () -> c.jobs.stream().anyMatch(j -> j instanceof dev.minecp.job.Farmer && j.worker != null));
        t.await("the ripe potatoes to be harvested", 3 * MINUTE, () -> crops.stream().noneMatch(b ->
                b.getType() == Material.POTATOES && ((Ageable) b.getBlockData()).getAge() == ((Ageable) b.getBlockData()).getMaximumAge()),
                () -> {
                    var w = c.jobs.stream().filter(j -> j instanceof dev.minecp.job.Farmer && j.worker != null).findFirst();
                    w.ifPresent(j -> { var col = c.worker(j); if (col != null && org.bukkit.Bukkit.getCurrentTick() % 200 < 10) t.plugin.getLogger().info("farmer: " + col.status()); });
                });
    }

    /**
     * Who works which field (the mod's FarmerFieldsModule): an automatic farmer takes free fields with a crop chosen, one
     * per hut level; one in manual mode only those assigned to it, and takes them first.
     */
    static void fieldClaims(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.sync(() -> {
            Hut farm = t.place(c, Hut.Type.FARMER, 10, 0);
            farm.level = 2;
            Hut potatoes = t.place(c, Hut.Type.FIELD, 10, 10), bare = t.place(c, Hut.Type.FIELD, 20, 10), wheat = t.place(c, Hut.Type.FIELD, 30, 10);
            potatoes.seed = Material.POTATO;
            wheat.seed = Material.WHEAT_SEEDS;
            var farmer = (dev.minecp.job.Farmer) c.jobAt(farm);
            check(c.fieldsOf(farmer).equals(List.of(potatoes, wheat)), "automatic: the fields with a crop, got " + c.fieldsOf(farmer));
            check(c.farmerOf(bare) == null, "a field with no crop is free");

            farm.set(dev.minecp.colony.Settings.WORK_MODE, dev.minecp.colony.Settings.MANUAL);
            check(c.fieldsOf(farmer).isEmpty(), "manual: nothing assigned yet");
            check("no crop chosen".equals(farmer.assignProblem(bare)), "a field with no crop can't be assigned, got " + farmer.assignProblem(bare));
            check(farmer.assignProblem(wheat) == null, "the wheat field can be assigned");
            farmer.toggle(wheat);
            check(c.fieldsOf(farmer).equals(List.of(wheat)), "manual: the assigned field, got " + c.fieldsOf(farmer));

            Hut other = t.place(c, Hut.Type.FARMER, 40, 0);
            other.level = 2;
            var second = c.jobAt(other);
            check(c.fieldsOf(second).equals(List.of(potatoes)), "an automatic farmer takes what the manual one left, got " + c.fieldsOf(second));
            check("worked by another farmer".equals(farmer.assignProblem(potatoes)), "a field another farmer works can't be assigned");
            farmer.toggle(wheat);
            check(c.fieldsOf(second).equals(List.of(potatoes, wheat)), "freed, it goes back to the automatic farmer, got " + c.fieldsOf(second));

            farmer.toggle(potatoes);
            c.removeHut(potatoes);
            check(!farmer.assigned(potatoes), "a removed field is no longer assigned");
            return null;
        });
    }
}
