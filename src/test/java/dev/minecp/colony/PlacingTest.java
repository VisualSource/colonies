package dev.minecp.colony;

import org.bukkit.block.structure.StructureRotation;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** A Town Hall's placing kept on its block until it founds a colony. */
class PlacingTest {
    @Test
    void savedAndReadBack() {
        var tool = new Hut.Placing(StructureRotation.CLOCKWISE_90, true, "fundamentals/alttownhall", "cavern", 2);
        assertEquals(tool, Hut.Placing.fromSaved(tool.saved()));
        var hand = Hut.Placing.byHand(0);
        assertEquals(hand, Hut.Placing.fromSaved(hand.saved()), "by hand: no turn, version or style");
        assertNull(Hut.Placing.fromSaved("cavern;NONE;false"), "too few fields");
        assertNull(Hut.Placing.fromSaved("cavern;SIDEWAYS;false;;0"), "not a rotation");
    }
}
