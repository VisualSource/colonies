package dev.minecp.citizen;

import org.bukkit.Location;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ColonistTest {
    @Test
    void randomLooksKeepSexAndArms() {
        int players = 0;
        for (Colonist.Skin k : Colonist.EXTRA_SKINS) // the built-in player skins; slim and wide, both sexes
            for (int i = 0; i < 200; i++) {
                Colonist c = Colonist.random("Test", k.female(), new Location(null, 0, 0, 0));
                assertEquals(k.female(), c.female());
                if (c.texture == null) continue;
                players++;
                Colonist.Skin worn = Colonist.EXTRA_SKINS.stream().filter(s -> s.texture().equals(c.texture)).findFirst().orElseThrow();
                assertEquals(k.female(), worn.female());
                assertEquals(worn.slim(), c.skin >= Colonist.SKINS.length);
            }
        assertTrue(players > 0);
    }
}
