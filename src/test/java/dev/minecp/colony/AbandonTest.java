package dev.minecp.colony;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Abandoning a colony (the mod's setOwnerAbandoned): no owner, the old one an officer, the colony's id unchanged. */
class AbandonTest {
    @Test
    void ownerStepsDownToOfficer() {
        UUID owner = UUID.randomUUID();
        Colony c = Colony.withTownHall(owner, "Test", null, 1);
        UUID id = c.id;
        assertNotEquals(owner, id, "a new colony's id isn't its owner's");
        assertTrue(c.ownedBy(owner));
        assertEquals(Rank.OWNER, c.permissions.rank(owner));
        c.abandon("Founder");
        assertNull(c.owner);
        assertFalse(c.ownedBy(owner));
        assertEquals(Rank.OFFICER, c.permissions.rank(owner));
        assertTrue(c.isManager(owner), "an officer still manages it");
        assertEquals(id, c.id);
        assertEquals("[abandoned]", c.ownerName());
        assertEquals("Founder", c.permissions.members().get(owner).name());
    }
}
