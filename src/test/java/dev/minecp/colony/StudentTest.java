package dev.minecp.colony;

import dev.minecp.citizen.Colonist;
import dev.minecp.citizen.Skills.Skill;
import dev.minecp.job.Student;
import org.bukkit.Location;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** A study raises intelligence with its chance in 100 (the mod's tryLevelUpIntelligence; 1.4.0 fixed it succeeding on a miss). */
class StudentTest {
    private final Colony colony = Colony.withTownHall(UUID.randomUUID(), "Test", null, 1);

    /** How many of {@code tries} studies with this chance gave experience, intelligence kept at 1 so the cap never stops it. */
    private int gains(double chance, int tries) {
        Colonist c = new Colonist(UUID.randomUUID(), "Bob", 0, new Location(null, 0, 0, 0));
        colony.colonists.add(c);
        c.defendedDays = 1; // homeless and jobless in a test: a won raid lifts it over 1, so it may learn
        assertTrue((int) colony.happiness.of(c) * 9 > 1, "happy enough to learn: " + colony.happiness.of(c));
        int n = 0;
        for (int i = 0; i < tries; i++) {
            c.skills.load(List.of("INTELLIGENCE:1:0"));
            Student.tryIntelligence(colony, c, chance);
            if (c.skills.level(Skill.INTELLIGENCE) > 1 || c.skills.progress(Skill.INTELLIGENCE) > 0) n++;
        }
        return n;
    }

    @Test
    void chanceInAHundred() {
        assertEquals(0, gains(0, 1000), "never at 0");
        assertEquals(1000, gains(100, 1000), "always at 100");
        int base = gains(Student.BASE_CHANCE, 40_000); // about 5000
        assertTrue(base > 4600 && base < 5400, "12.5 in 100 with nothing to study: " + base);
        int paper = gains(40, 10_000); // about 4000
        assertTrue(paper > 3700 && paper < 4300, "paper's 40: " + paper);
    }
}
