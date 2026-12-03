package dev.minecp.colony;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Colony names as typed: trimmed, cut as each dialog cuts them, empty as none. */
class ColonyNameTest {
    @Test
    void typedNames() {
        assertEquals("Oakvale", Colony.typedName("  Oakvale ", 25, 24));
        assertEquals("a".repeat(25), Colony.typedName("a".repeat(25), 25, 24));
        assertEquals("a".repeat(24), Colony.typedName("a".repeat(26), 25, 24), "renaming: longer than 25 is cut to 24, as the mod's");
        assertEquals("a".repeat(32), Colony.typedName("a".repeat(40), 32, 32), "founding: cut to the field's 32");
        assertNull(Colony.typedName("   ", 25, 24));
        assertNull(Colony.typedName(null, 25, 24));
    }
}
