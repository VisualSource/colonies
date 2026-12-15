package dev.minecp.colony;

import dev.minecp.Config;
import org.bukkit.Difficulty;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.random.RandomGenerator;

import static org.junit.jupiter.api.Assertions.*;

/** The mod's raid schedule, night by night: its defaults of 14 nights on average, 10 at least. */
class RaidScheduleTest {
    private static final Config.Raids CFG = new Config.Raids(true, 5, 80, 14, 10, true, true, false);
    private static final RandomGenerator ALWAYS = () -> 0L;  // the 1 in (average − minimum) chance always comes up
    // and never does: nextInt() is 3, so nextInt(bound) is 3 & (bound - 1) or 1 % bound, never 0, and needs no second draw
    private static final RandomGenerator NEVER = () -> 3L << 32;

    /** How many nightfalls until a raid is due. */
    private static int firstDue(RaidSchedule s, Config.Raids cfg, RandomGenerator rnd) {
        for (int night = 1; night <= 200; night++) if (s.nightfall(false, cfg, rnd)) return night;
        return fail("no raid in 200 nights");
    }

    @Test
    void noRaidBeforeTheMinimumNights() {
        // decided at nightfall 10, the minimum, and due the next
        assertEquals(11, firstDue(new RaidSchedule(), CFG, ALWAYS));
    }

    @Test
    void aSureRaidPastTheAveragePlusTwo() {
        assertEquals(18, firstDue(new RaidSchedule(), CFG, NEVER)); // decided at 17 > 14 + 2
    }

    @Test
    void aGapThatIsNoPowerOfTwo() {
        assertEquals(19, firstDue(new RaidSchedule(), new Config.Raids(true, 5, 80, 15, 10, true, true, false), NEVER)); // decided at 18 > 15 + 2, due the next
    }

    @Test
    void everyNightPastTheMinimumWhenTheAverageIsNoMore() {
        assertEquals(11, firstDue(new RaidSchedule(), new Config.Raids(true, 5, 80, 10, 10, true, true, false), NEVER));
    }

    @Test
    void aDueRaidStaysDueUntilCleared() {
        RaidSchedule s = new RaidSchedule();
        firstDue(s, CFG, ALWAYS);
        assertTrue(s.nightfall(false, CFG, NEVER), "still due: the colony couldn't be raided");
        s.clear();
        assertFalse(s.nightfall(false, CFG, ALWAYS));
    }

    @Test
    void theCommandPlansTonight() {
        RaidSchedule s = new RaidSchedule();
        s.plan(null, 30);
        assertTrue(s.nightfall(false, CFG, NEVER));
        assertEquals(30, s.amount());
        s.clear();
        assertEquals(0, s.amount());
    }

    @Test
    void nightsDontCountDuringARaid() {
        RaidSchedule s = new RaidSchedule();
        for (int i = 0; i < 9; i++) s.nightfall(false, CFG, ALWAYS);
        assertFalse(s.nightfall(true, CFG, ALWAYS));
        assertEquals(11, firstDue(s, CFG, ALWAYS));
    }

    @Test
    void manyLostMakesRaidsEasierAndLater() {
        RaidSchedule s = new RaidSchedule();
        s.ended(5, 20, false, CFG); // 25%: down 1, and 40% of the average more nights
        assertEquals(RaidSchedule.START_DIFFICULTY, s.difficulty(), "adapts at the next nightfall");
        assertEquals(17, firstDue(s, CFG, ALWAYS)); // 10 + ceil(5.6) nights, due the next
        assertEquals(6, s.difficulty());
    }

    @Test
    void fewLostMakesRaidsHarderUpTo14() {
        RaidSchedule s = new RaidSchedule();
        for (int i = 0; i < 10; i++) {
            s.ended(0, 20, false, CFG);
            s.nightfall(false, CFG, NEVER);
        }
        assertEquals(RaidSchedule.MAX_DIFFICULTY, s.difficulty());
    }

    @Test
    void losingEveryoneGoesDownToOne() {
        RaidSchedule s = new RaidSchedule();
        s.ended(20, 20, false, CFG); // 100%: down 6
        s.nightfall(false, CFG, NEVER);
        assertEquals(1, s.difficulty());
        s.ended(20, 20, false, CFG);
        s.nightfall(false, CFG, NEVER);
        assertEquals(RaidSchedule.MIN_DIFFICULTY, s.difficulty());
    }

    @Test
    void aDefeatWaitsTwiceTheAverage() {
        RaidSchedule s = new RaidSchedule();
        s.ended(0, 20, true, CFG);
        assertEquals(39, firstDue(s, CFG, ALWAYS)); // 10 + 28, due the next
    }

    @Test
    void aStartedRaidCountsFromZero() {
        RaidSchedule s = new RaidSchedule();
        s.ended(0, 20, true, CFG);
        for (int i = 0; i < 5; i++) s.nightfall(false, CFG, ALWAYS);
        s.started();
        assertEquals(11, firstDue(s, CFG, ALWAYS));
    }

    @Test
    void theModifier() {
        RaidSchedule s = new RaidSchedule(); // difficulty 7: (0.7 + 0.2) x config 5 / 5 x world / 2
        assertEquals(0.9, s.modifier(CFG, Difficulty.NORMAL), 1e-9);
        assertEquals(1.35, s.modifier(CFG, Difficulty.HARD), 1e-9);
        assertEquals(0, s.modifier(CFG, Difficulty.PEACEFUL), 1e-9);
    }

    @Test
    void savedAndLoaded() {
        RaidSchedule s = new RaidSchedule();
        for (int i = 0; i < 4; i++) s.nightfall(false, CFG, NEVER);
        s.ended(5, 20, false, CFG);
        YamlConfiguration yaml = new YamlConfiguration();
        s.save(yaml);
        RaidSchedule back = new RaidSchedule();
        back.load(yaml);
        assertEquals(firstDue(s, CFG, ALWAYS), firstDue(back, CFG, ALWAYS));
        assertEquals(s.difficulty(), back.difficulty());
    }

    @Test
    void aPlannedRaidIsSavedAndLoaded() {
        RaidSchedule s = new RaidSchedule();
        s.plan(null, 30);
        YamlConfiguration yaml = new YamlConfiguration();
        s.save(yaml);
        RaidSchedule back = new RaidSchedule();
        back.load(yaml);
        assertEquals(30, back.amount());
        assertTrue(back.nightfall(false, CFG, NEVER), "due at the first nightfall");
    }
}
