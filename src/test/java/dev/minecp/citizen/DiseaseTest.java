package dev.minecp.citizen;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The mod's diseases: picked by rarity, read from its data pack format, cures read out. Runs without a server. */
class DiseaseTest {
    private static Disease named(String label) {
        return Disease.DEFAULTS.stream().filter(d -> d.label.equals(label)).findFirst().orElseThrow();
    }

    @Test
    void picksByRarity() {
        Map<String, Integer> seen = new HashMap<>();
        Random rnd = new Random(1);
        for (int i = 0; i < 111_000; i++) seen.merge(Disease.pick(Disease.DEFAULTS, rnd).label, 1, Integer::sum);
        // rarities 100 : 10 : 1
        assertTrue(seen.get("influenza") > 95_000, seen.toString());
        assertTrue(seen.get("measles") > 8_000 && seen.get("measles") < 12_000, seen.toString());
        assertTrue(seen.get("smallpox") > 600 && seen.get("smallpox") < 1_500, seen.toString());
    }

    @Test
    void readsTheModsFormat() {
        Disease d = Disease.parse("minecolonies:measles", """
                {"name": "com.minecolonies.coremod.diseases.measles", "rarity": 10,
                 "items": [{"item": "minecraft:poppy", "count": 3}, {"item": "minecraft:dandelion"}, {"item": "nosuchmod:herb"}]}""");
        assertEquals("measles", d.label);
        assertEquals(10, d.rarity);
        assertEquals(List.of(Material.POPPY, Material.DANDELION), d.cures); // counts read as 1, unknown items left out
        assertEquals("Black death", Disease.parse("x:plague", "{\"name\": \"Black death\", \"rarity\": 1, \"items\": [{\"item\": \"bread\"}]}").label);
        assertNull(Disease.parse("x:none", "{\"name\": \"none\", \"rarity\": 5, \"items\": []}"));
        assertNull(Disease.parse("x:zero", "{\"name\": \"zero\", \"rarity\": 0, \"items\": [{\"item\": \"minecraft:bread\"}]}"));
    }

    @Test
    void oldSavesStillLoad() {
        assertSame(named("influenza"), Disease.byId("INFLUENZA")); // saves before 1.4.0 kept the enum's name
        assertSame(named("measles"), Disease.byId("minecolonies:measles"));
        assertNull(Disease.byId("minecolonies:gone"));
    }

    @Test
    void curesReadOut() {
        assertEquals("a carrot and a potato", named("influenza").cureLabel());
        assertEquals("a poppy, a dandelion and a kelp", named("measles").cureLabel());
    }
}
