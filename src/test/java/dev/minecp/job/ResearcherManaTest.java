package dev.minecp.job;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The researcher's offline catch-up, by the mod's JobResearch.processOfflineTime. */
class ResearcherManaTest {
    private static final long HOUR = 60L * 60 * 1000;

    @Test
    void timeAwayFillsByKnowledgeUpToMana() {
        // 2 h away = 7200 s: 72 x knowledge 10 = 720, in units of 25: 28; the cap at mana 50 is 7200, so it doesn't bind
        assertEquals(28, Researcher.mana(0, 2 * HOUR, 50, 10));
        // a long time away stops at mana 10 x 144 = 1440: 57 units
        assertEquals(57, Researcher.mana(0, 100 * HOUR, 10, 99));
        // what it had counts toward the cap
        assertEquals(57, Researcher.mana(50, 2 * HOUR, 10, 10));
        assertEquals(0, Researcher.mana(0, 2 * HOUR, 0, 10), "no Mana skill: nothing");
    }
}
