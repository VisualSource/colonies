package dev.minecp.colony;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Abandoning a colony and changing its owner (the mod's setOwnerAbandoned, setOwner and fully abandoned colonies). */
class AbandonTest {
    private final UUID owner = UUID.randomUUID(), stranger = UUID.randomUUID();
    private final Colony c = Colony.withTownHall(owner, "Test", null, 1);

    @Test
    void abandonedKeepsItsIdAndDropsTheOwner() {
        UUID id = c.id;
        assertNotEquals(owner, id, "a new colony's id isn't its owner's");
        assertTrue(c.ownedBy(owner));
        c.abandon(null, null);
        assertNull(c.owner);
        assertFalse(c.ownedBy(owner));
        assertEquals(Rank.NEUTRAL, c.permissions.rank(owner), "the old owner keeps no rank");
        assertEquals(id, c.id);
        assertEquals("[abandoned]", c.ownerName());
    }

    @Test
    void whoAbandonsStaysAnOfficer() {
        c.abandon(owner, "Founder");
        assertEquals(Rank.OFFICER, c.permissions.rank(owner));
        assertFalse(c.permissions.fullyAbandoned());
    }

    @Test
    void fullyAbandonedOpensToEveryoneButManaging() {
        assertFalse(c.permissions.has(Rank.NEUTRAL, Action.BREAK_BLOCKS));
        c.abandon(null, null);
        assertTrue(c.permissions.fullyAbandoned(), "no owner, no officer");
        assertTrue(c.permissions.has(Rank.NEUTRAL, Action.BREAK_BLOCKS));
        assertTrue(c.permissions.has(Rank.HOSTILE, Action.OPEN_CONTAINER), "any rank, as the mod's");
        // every action is decided: a new one fails here until someone chooses whether strangers get it
        var opened = java.util.EnumSet.noneOf(Action.class);
        for (Action a : Action.values()) if (c.permissions.has(Rank.NEUTRAL, a)) opened.add(a);
        assertEquals(java.util.EnumSet.complementOf(java.util.EnumSet.of(Action.EDIT_PERMISSIONS, Action.MANAGE_HUTS,
                Action.TELEPORT_TO_COLONY, Action.RALLY_GUARDS, Action.RECEIVE_MESSAGES)), opened);
        assertFalse(c.permissions.has(Rank.NEUTRAL, Action.RECEIVE_MESSAGES), "its messages don't go to the whole server");
        c.permissions.setRank(stranger, "Helper", Rank.OFFICER);
        assertFalse(c.permissions.fullyAbandoned(), "an officer takes care of it");
        assertFalse(c.permissions.has(Rank.NEUTRAL, Action.BREAK_BLOCKS));
    }

    @Test
    void newOwner() {
        c.permissions.setRank(stranger, "Helper", Rank.OFFICER);
        c.setOwner(stranger);
        assertTrue(c.ownedBy(stranger));
        assertEquals(Rank.OWNER, c.permissions.rank(stranger));
        assertFalse(c.permissions.members().containsKey(stranger), "the owner isn't on the member list");
        assertEquals(Rank.NEUTRAL, c.permissions.rank(owner), "the old owner keeps no rank");
        c.abandon(null, null);
        c.setOwner(owner);
        assertFalse(c.permissions.fullyAbandoned(), "owned again");
    }
}
