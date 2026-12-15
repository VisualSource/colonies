package dev.minecp.colony;

import dev.minecp.citizen.Colonist;
import dev.minecp.citizen.Disease;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** A citizen saved as a grave keeps it (YAML) and loaded back, as the undertaker revives it, comes back the same. */
class CitizenCopyTest {
    private static final World WORLD = (World) Proxy.newProxyInstance(World.class.getClassLoader(), new Class<?>[]{World.class},
            (p, m, a) -> m.getName().equals("getName") ? "world" : null);

    @Test
    void roundTripKeepsEveryField() throws Exception {
        Location at = new Location(WORLD, 1, 64, 2);
        Colonist c = new Colonist(UUID.randomUUID(), "Ada Smith", 7, at);
        c.number = 3;
        c.saturation = 12.5;
        c.health = 9;
        c.ate(Material.BREAD);
        c.homelessDays = 1; c.joblessDays = 2; c.sleeplessDays = 3; c.hurtDays = 4; c.griefDays = 5; c.defendedDays = 6;
        c.disease = Disease.byId("minecolonies:influenza"); // no server: the built-in three
        c.immunity = 100;
        c.sickDays = 2;
        c.skills.roll(20);
        c.mourns.add(new dev.minecp.citizen.Family.Kin(java.util.UUID.randomUUID(), "Bob"));
        c.mourning = 1;
        c.leisureTime = 300;
        c.justAte = true;
        c.family.partner = UUID.randomUUID();
        c.family.children.add(UUID.randomUUID());
        c.family.siblings.add(UUID.randomUUID());
        c.family.parents[0] = new dev.minecp.citizen.Family.Kin(java.util.UUID.randomUUID(), "Cora Smith");

        var out = new YamlConfiguration();
        ColonyStore.saveCitizen(out, null, c);
        var in = new YamlConfiguration();
        in.loadFromString(out.saveToString());
        Colonist back = ColonyStore.loadCitizen(in, c.id.toString(), null, at);

        assertEquals(c.name, back.name);
        assertEquals(c.skin, back.skin);
        assertEquals(c.number, back.number);
        assertEquals(c.saturation, back.saturation);
        assertEquals(c.health, back.health);
        assertEquals(java.util.List.copyOf(c.diet), java.util.List.copyOf(back.diet));
        assertEquals(java.util.List.of(1, 2, 3, 4, 5, 6),
                java.util.List.of(back.homelessDays, back.joblessDays, back.sleeplessDays, back.hurtDays, back.griefDays, back.defendedDays));
        assertEquals(c.disease, back.disease);
        assertEquals(c.immunity, back.immunity);
        assertEquals(c.sickDays, back.sickDays);
        assertEquals(c.skills.save(), back.skills.save());
        assertEquals(c.mourns, back.mourns);
        assertEquals(c.mourning, back.mourning);
        assertEquals(c.leisureTime, back.leisureTime);
        assertTrue(back.justAte);
        assertEquals(c.family.partner, back.family.partner);
        assertEquals(c.family.children, back.family.children);
        assertEquals(c.family.siblings, back.family.siblings);
        assertArrayEquals(c.family.parents, back.family.parents);
    }

    @Test
    void savesBeforeNumbersLoadWithout() throws Exception {
        var in = new YamlConfiguration();
        in.loadFromString("name: Old Timer\nskin: 1\n");
        assertEquals(0, ColonyStore.loadCitizen(in, UUID.randomUUID().toString(), null, new Location(WORLD, 0, 0, 0)).number); // numbered by the colony after
    }
}
