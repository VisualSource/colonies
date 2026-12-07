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
        c.disease = Disease.values()[0];
        c.immunity = 100;
        c.sickDays = 2;
        c.skills.roll(20);
        c.mourns.add("Bob");
        c.mourning = 1;
        c.leisureTime = 300;
        c.justAte = true;
        c.partner = UUID.randomUUID();
        c.children.add(UUID.randomUUID());
        c.siblings.add(UUID.randomUUID());
        c.parents[0] = "Cora Smith";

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
        assertEquals(c.partner, back.partner);
        assertEquals(c.children, back.children);
        assertEquals(c.siblings, back.siblings);
        assertArrayEquals(c.parents, back.parents);
    }

    @Test
    void savesBeforeNumbersLoadWithout() throws Exception {
        var in = new YamlConfiguration();
        in.loadFromString("name: Old Timer\nskin: 1\n");
        assertEquals(0, ColonyStore.loadCitizen(in, UUID.randomUUID().toString(), null, new Location(WORLD, 0, 0, 0)).number); // numbered by the colony after
    }

    @Test
    void familyIsRelatedAndTheDeadAreForgotten() {
        Location at = new Location(WORLD, 0, 64, 0);
        Colonist mum = new Colonist(UUID.randomUUID(), "Cora Smith", 0, at), kid = new Colonist(UUID.randomUUID(), "Ivy Smith", 0, at),
                other = new Colonist(UUID.randomUUID(), "Nell Brown", 0, at);
        mum.children.add(kid.id);
        kid.parents[0] = mum.name;
        assertTrue(mum.relatedTo(kid), "a child");
        assertTrue(kid.relatedTo(mum), "a parent, by name");
        assertFalse(mum.relatedTo(other));
        mum.partner = other.id;
        assertTrue(mum.relatedTo(other), "a partner");
        mum.forget(other.id);
        mum.forget(kid.id);
        assertNull(mum.partner);
        assertFalse(mum.relatedTo(kid));
        assertTrue(kid.relatedTo(mum), "parents stay, as the mod's");
    }
}
