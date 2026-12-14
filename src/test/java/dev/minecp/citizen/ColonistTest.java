package dev.minecp.citizen;

import org.bukkit.Location;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ColonistTest {
    @Test
    void randomLooksKeepSexAndArms() {
        // as config.yml's citizens.skins adds them (none are built in): slim and wide, both sexes
        var added = java.util.List.of(new Colonist.Skin("a".repeat(64), true, true), new Colonist.Skin("b".repeat(64), false, false));
        Colonist.EXTRA_SKINS.addAll(added);
        int players = 0;
        try {
            for (Colonist.Skin k : added)
                for (int i = 0; i < 200; i++) {
                    Colonist c = Colonist.random("Test", k.female(), new Location(null, 0, 0, 0));
                    assertEquals(k.female(), c.female());
                    if (c.texture == null) continue;
                    players++;
                    Colonist.Skin worn = Colonist.EXTRA_SKINS.stream().filter(s -> s.texture().equals(c.texture)).findFirst().orElseThrow();
                    assertEquals(k.female(), worn.female());
                    assertEquals(worn.slim(), c.skin >= Colonist.SKINS.length);
                }
        } finally {
            Colonist.EXTRA_SKINS.removeAll(added);
        }
        assertTrue(players > 0);
    }
}
