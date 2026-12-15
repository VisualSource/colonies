package dev.minecp.colony;

import dev.minecp.Ctx;
import dev.minecp.citizen.Colonist;
import dev.minecp.citizen.Disease;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.structure.StructureRotation;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static dev.minecp.Ctx.check;
import static dev.minecp.Ctx.equal;

/**
 * A colony with every section ColonyStore writes saves exactly as golden-colony.yml, and loads back to the same save.
 * The file was written by the save code it guards: rewrite it on purpose with {@code ./gradlew serverTest -Pregolden}.
 */
public final class GoldenSaveTests {
    private GoldenSaveTests() {}

    private static final String GOLDEN = "golden-colony.yml";

    public static void golden(Ctx t) {
        t.sync(() -> {
            String first = saved(build(t)), again = saved(build(t));
            equal(first, again, "the same colony built twice saves the same (else the golden file can't be kept)");
            String regolden = System.getProperty("minecp.servertest.regolden", "");
            if (!regolden.isEmpty()) {
                Files.writeString(Path.of(regolden), first, StandardCharsets.UTF_8);
                return null;
            }
            String golden;
            try (InputStream in = GoldenSaveTests.class.getResourceAsStream("/" + GOLDEN)) {
                check(in != null, GOLDEN + " is missing: write it with ./gradlew serverTest -Pregolden");
                golden = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            equal(steady(golden), steady(first), "the save, against " + GOLDEN);
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.loadFromString(golden);
            Colony loaded = ColonyStore.load(UUID.fromString("00000000-0000-0000-0000-00000000c010"), yaml);
            check(loaded != null, "the golden save loads");
            equal(steady(golden), steady(saved(loaded)), "loaded and saved again");
            return null;
        });
    }

    /** Its save, but the time it was saved (the colony isn't in the claim map, so it holds no claims). */
    private static String saved(Colony c) throws IOException {
        YamlConfiguration yaml = new YamlConfiguration();
        ColonyStore.save(c, yaml);
        yaml.set("last-online", null);
        return yaml.saveToString();
    }

    /**
     * The save without what changes with the Minecraft version: an item's DataVersion, and an inventory's item bytes
     * (which carry it too). The format is the same across versions, so a Minecraft update shouldn't need -Pregolden.
     */
    private static String steady(String yaml) {
        return yaml.replace("\r\n", "\n") // a checkout may have turned the file's line ends into Windows ones
                .replaceAll("(?m)^(\\s*)DataVersion: \\d+$", "$1DataVersion: _")
                .replaceAll("(?m)^(\\s*- \\d+:)[A-Za-z0-9+/=]+$", "$1_");
    }

    private static UUID id(int n) {
        return UUID.fromString(String.format("00000000-0000-0000-0000-%012x", n));
    }

    /** Far from every other scenario's colony, at fixed places, every value fixed. */
    private static Colony build(Ctx t) {
        var w = t.world;
        int x = 9000, y = 4, z = 9000;
        Block hall = w.getBlockAt(x, y, z);
        Colony c = new Colony(id(0xc010), id(1), "Golden", hall);
        Hut townHall = new Hut(Hut.Type.TOWN_HALL, hall, 2);
        townHall.rotation = StructureRotation.CLOCKWISE_90;
        townHall.mirror = true;
        townHall.blueprint = "fundamentals/townhall2";
        townHall.customName = "Hall";
        townHall.builtStyle = "original";
        townHall.style = "original";
        townHall.hiring = Settings.Hiring.MANUAL;
        townHall.settings.put(Settings.AUTO_HIRING, "false");
        townHall.dugOut = true;
        c.huts.add(townHall);
        Hut builder = new Hut(Hut.Type.BUILDER, w.getBlockAt(x + 10, y, z), 1);
        builder.storageUpgrades = 2;
        builder.addedRacks.add(w.getBlockAt(x + 11, y, z));
        builder.deconstructed = true;
        c.huts.add(builder);
        Hut barracks = new Hut(Hut.Type.BARRACKS, w.getBlockAt(x - 10, y, z), 1);
        Hut tower = new Hut(Hut.Type.BARRACKS_TOWER, w.getBlockAt(x - 10, y, z + 10), 1);
        c.huts.add(tower); // before its barracks: a reference to a hut read later
        c.huts.add(barracks);
        for (Hut h : List.of(builder, barracks, tower)) h.builtStyle = "medievaloak"; // a built hut without it is an old save, converted on load
        tower.barracks = barracks;
        Hut field = new Hut(Hut.Type.FIELD, w.getBlockAt(x, y, z + 20), 0);
        field.seed = Material.WHEAT_SEEDS;
        field.extent[0] = 3;
        field.extent[2] = 4;
        field.stage = 2;
        field.workedDay = 7;
        c.huts.add(field);

        c.hallSettings.put(Settings.AUTO_HOUSING, "false");
        c.style = "original";
        c.mapIds[0] = 11;
        c.mapIds[1] = 12;
        c.day = 9;
        c.colour = net.kyori.adventure.text.format.NamedTextColor.RED;
        c.events.add(new Colony.Event(3, "moved in", "Ada Smith", hall));
        c.warehouseCouriers.add(builder);
        c.founded = 1_700_000_000_000L;
        c.raidable = false;
        c.permissions.setRank(id(2), "Friend", Rank.FRIEND);
        Grave bob = new Grave(w.getBlockAt(x + 3, y, z + 3), "Bob Smith", "Builder", 4, List.of(new ItemStack(Material.BREAD, 3)));
        bob.who = id(20);
        c.graves.add(bob);

        Location origin = new Location(w, x + 30, y, z + 30);
        Colony.Decoration deco = new Colony.Decoration("decorations/well", "Well", origin, StructureRotation.COUNTERCLOCKWISE_90, true);
        c.decorations.add(deco);
        c.claimed.put(deco, builder);
        Hut.WorkOrder order = new Hut.WorkOrder(barracks, 2, false);
        c.workOrders.add(order);
        c.claimed.put(order, builder);
        c.workOrders.add(new Hut.WorkOrder(field, 0, true));

        for (Hut h : c.huts) c.addJob(h);

        Colonist ada = new Colonist(id(10), "Ada Smith", 7, new Location(w, x + 1.5, y, z + 1.5));
        ada.number = 1;
        ada.texture = "abc123";
        ada.home = townHall;
        ada.saturation = 12.5;
        ada.health = 9;
        ada.ate(Material.BREAD);
        ada.homelessDays = 1; ada.joblessDays = 2; ada.sleeplessDays = 3; ada.hurtDays = 4; ada.griefDays = 5; ada.defendedDays = 6;
        ada.disease = Disease.byId("minecolonies:influenza");
        check(ada.disease != null, "influenza is in the data pack");
        ada.immunity = 100;
        ada.sickDays = 2;
        ada.idleDays = 1;
        ada.skills.load(List.of("ATHLETICS:5:10", "INTELLIGENCE:3:0"));
        ada.inventory(9).setItem(2, new ItemStack(Material.OAK_LOG, 5));
        ada.mourns.add(new dev.minecp.citizen.Family.Kin(id(20), "Bob Smith"));
        ada.mourning = 1;
        ada.family.partner = id(13);
        ada.family.siblings.add(id(12));
        ada.family.parents[0] = new dev.minecp.citizen.Family.Kin(id(21), "Cora Smith");
        ada.leisureTime = 300;
        ada.justAte = true;
        c.colonists.add(ada);
        Colonist kid = new Colonist(id(11), "Kit Smith", 2, new Location(w, x + 2.5, y, z + 2.5));
        kid.number = 2;
        kid.setChild(true);
        kid.childTime = 40;
        c.colonists.add(kid);

        c.childPool = 3;
        c.attackers.away = 120;
        c.mercenaries.hiredAt = 5000;
        c.freeBlocks.add(Material.STONE);
        c.freePositions.add(w.getBlockAt(x + 5, y, z + 5));
        c.waypoints.add(w.getBlockAt(x + 6, y, z + 6));
        Block plant = w.getBlockAt(x + 20, y, z - 20);
        c.plantFields.add(new Colony.PlantField(plant, dev.minecp.job.Plantation.Kind.SUGAR_CANE, List.of(w.getBlockAt(x + 21, y, z - 20)),
                new Colony.Decoration("fields/cane", "Cane field", new Location(w, x + 20, y, z - 20), StructureRotation.NONE, false)));
        c.leisure.sites.add(plant);
        c.claimsAdded.add(42L);
        c.claimsRemoved.add(43L);
        return c;
    }
}
