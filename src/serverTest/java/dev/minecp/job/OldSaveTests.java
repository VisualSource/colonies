package dev.minecp.job;

import dev.minecp.Ctx;
import dev.minecp.citizen.Colonist;
import dev.minecp.citizen.Disease;
import dev.minecp.colony.Action;
import dev.minecp.colony.Colony;
import dev.minecp.colony.ColonyStore;
import dev.minecp.colony.Hut;
import dev.minecp.colony.Rank;
import org.bukkit.Material;
import org.bukkit.block.Chest;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.UUID;

import static dev.minecp.Ctx.check;
import static dev.minecp.Ctx.equal;

/** A colony saved by 1.3.0 loads into 1.4.0: each thing 1.4.0 saves differently is converted (the release notes' list). */
public final class OldSaveTests {
    private OldSaveTests() {}

    public static void v130(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.await("a citizen to move in", 2 * 20 * 60, () -> !c.colonists.isEmpty());
        t.sync(() -> {
            Hut cook = t.place(c, Hut.Type.COOK, 10, 0);
            Hut plantation = t.place(c, Hut.Type.PLANTATION, -10, 0);
            cook.level = plantation.level = 1;
            Colony.PlantField cane = new Colony.PlantField(t.at(-12, 0, 4), Plantation.Kind.SUGAR_CANE, List.of(t.at(-12, 0, 5))); // a field without plots isn't loaded
            Colony.PlantField cactus = new Colony.PlantField(t.at(-8, 0, 4), Plantation.Kind.CACTUS, List.of(t.at(-8, 0, 5)));
            c.plantFields.add(cane);
            c.plantFields.add(cactus);
            Colonist sick = c.colonists.getFirst();
            sick.disease = Disease.byId("minecolonies:influenza");
            check(sick.disease != null, "influenza is in the data pack");

            YamlConfiguration yaml = new YamlConfiguration();
            ColonyStore.save(c, yaml);
            // What 1.3.0 wrote instead (git show v1.3.0:src/main/java/dev/minecp/colony/ColonyStore.java and the jobs' save):
            for (String k : yaml.getKeys(true)) if (k.startsWith("jobs") && (k.endsWith(".menu") || k.endsWith(".assigned"))) yaml.set(k, null); // no restaurant menu, no assigned fields
            for (String k : List.of("permissions.ranks-known", "events", "colour", "claims-held", "last-online", "warehouse-couriers")) yaml.set(k, null);
            yaml.set("citizens." + sick.id + ".disease", "INFLUENZA"); // the enum name
            yaml.set("huts." + c.huts.indexOf(plantation) + ".settings.grow_cactus", "false"); // a kind switched off
            check(yaml.getKeys(true).stream().noneMatch(k -> k.endsWith(".menu") || k.endsWith(".assigned")), "the jobs' new keys are gone");

            Colony loaded = ColonyStore.load(c.id, YamlConfiguration.loadConfiguration(new java.io.StringReader(yaml.saveToString())));
            check(loaded != null, "the 1.3.0 save loads");

            equal(sick.disease, loaded.colonists.stream().filter(x -> x.id.equals(sick.id)).findFirst().orElseThrow().disease, "a disease saved by its enum name");

            Plantation p = (Plantation) loaded.jobAt(loaded.hutByIndex(c.huts.indexOf(plantation)));
            check(p.manual(), "a kind switched off makes it manual");
            YamlConfiguration again = new YamlConfiguration(); // saved before it ever works (its chunk unloaded): the assignment is kept
            ColonyStore.save(loaded, again);
            check(again.getKeys(true).stream().filter(k -> k.startsWith("jobs") && k.endsWith(".assigned")).anyMatch(k -> again.getStringList(k).size() == 1),
                    "the converted assignment is saved at once");
            List<Colony.PlantField> fields = p.fields();
            check(fields.stream().anyMatch(f -> f.kind() == Plantation.Kind.SUGAR_CANE) && fields.stream().noneMatch(f -> f.kind() == Plantation.Kind.CACTUS),
                    "it keeps the kinds left on, and only them: " + fields);

            Cook restaurant = (Cook) loaded.jobAt(loaded.hutByIndex(c.huts.indexOf(cook)));
            check(restaurant.menu.isEmpty(), "no menu in the save");
            ((Chest) cook.block.getState()).getBlockInventory().addItem(new ItemStack(Material.COOKED_BEEF, 8));
            restaurant.everySecond();
            check(restaurant.menu.contains(Material.COOKED_BEEF), "its menu is what its chest serves: " + restaurant.menu);

            for (Rank r : Rank.values()) if (r != Rank.OWNER)
                equal(c.permissions.has(r, Action.MAP_BORDER), loaded.permissions.has(r, Action.MAP_BORDER), r + ": the map actions start at their defaults");
            check(loaded.events.isEmpty(), "no event log");
            return null;
        });
    }
}
