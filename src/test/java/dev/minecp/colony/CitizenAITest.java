package dev.minecp.colony;

import dev.minecp.colony.CitizenAI.Choice;
import dev.minecp.colony.CitizenAI.Facts;
import dev.minecp.colony.CitizenAI.State;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** The Citizen AI's order: which state wins, when a pending meal is dropped, and that checks run only when reached. */
class CitizenAITest {
    private final List<String> asked = new ArrayList<>();

    /** Facts where only the named ones are true; each question asked is logged. */
    private Facts facts(String... trueOnes) {
        Set<String> yes = Set.of(trueOnes);
        return (Facts) Proxy.newProxyInstance(Facts.class.getClassLoader(), new Class<?>[]{Facts.class}, (p, m, a) -> {
            asked.add(m.getName());
            return yes.contains(m.getName());
        });
    }

    private State state(String... trueOnes) {
        return CitizenAI.decide(facts(trueOnes)).state();
    }

    @Test
    void eachStateBeatsTheNext() {
        assertEquals(State.FLEE, state("fleeing", "talking"));
        assertEquals(State.TALK, state("talking", "sent"));
        assertEquals(State.SENT, state("sent", "patientInBed"));
        assertEquals(State.PATIENT, state("patientInBed", "shelters"), "a hospital bed before a raid");
        assertEquals(State.SHELTER, state("shelters", "lateEvening", "wantsSleep"));
        assertEquals(State.SLEEP, state("lateEvening", "wantsSleep", "sick"), "the night before being sick");
        assertEquals(State.SICK, state("sick", "hasMeal"), "sick before eating");
        assertEquals(State.EATING, state("hasMeal", "mourning"));
        assertEquals(State.MOURN, state("mourning", "rainedOff"));
        assertEquals(State.RAIN, state("rainedOff", "freeTime"));
        assertEquals(State.LEISURE, state("freeTime", "hasJob"));
        assertEquals(State.WORK, state("hasJob", "school"));
        assertEquals(State.SCHOOL, state("school", "child"));
        assertEquals(State.PLAY, state("child"));
        assertEquals(State.IDLE, state());
    }

    @Test
    void bedtimeNeedsLateEvening() {
        assertEquals(State.SLEEP, state("lateEvening", "inBed"), "stays in bed till dawn");
        assertEquals(State.IDLE, state("inBed"), "up at dawn");
        assertEquals(State.IDLE, state("wantsSleep"));
    }

    @Test
    void mealDroppedGoingToBedButKeptInIt() {
        assertTrue(CitizenAI.decide(facts("lateEvening", "wantsSleep", "hasMeal")).dropMeal());
        assertFalse(CitizenAI.decide(facts("lateEvening", "inBed", "hasMeal")).dropMeal(), "paused till morning");
        assertTrue(CitizenAI.decide(facts("shelters", "hasMeal")).dropMeal());
        assertFalse(CitizenAI.decide(facts("shelters", "inBed", "hasMeal")).dropMeal());
    }

    @Test
    void mealDroppedForCare() {
        assertEquals(new Choice(State.SICK, true), CitizenAI.decide(facts("sick", "hasMeal")));
    }

    @Test
    void mealPausedBeforeTheBedCheck() {
        for (String s : List.of("fleeing", "talking", "sent", "patientInBed"))
            assertFalse(CitizenAI.decide(facts(s, "hasMeal")).dropMeal(), s);
    }

    @Test
    void busyJobDropsTheMealAndWorks() {
        assertEquals(new Choice(State.WORK, true), CitizenAI.decide(facts("hasMeal", "busy", "hasJob")));
        assertEquals(new Choice(State.MOURN, true), CitizenAI.decide(facts("hasMeal", "busy", "mourning")));
        assertEquals(new Choice(State.WORK, false), CitizenAI.decide(facts("busy", "hasJob")), "no meal, nothing to drop");
    }

    @Test
    void checksRunOnlyWhenReached() {
        CitizenAI.decide(facts("fleeing"));
        assertEquals(List.of("fleeing"), asked, "a fleeing citizen isn't asked about bed (its check may complain)");
        asked.clear();
        CitizenAI.decide(facts("shelters"));
        assertFalse(asked.contains("lateEvening") || asked.contains("wantsSleep"), "sheltering skips the bed check: " + asked);
        asked.clear();
        CitizenAI.decide(facts("lateEvening", "inBed"));
        assertFalse(asked.contains("wantsSleep"), "already in bed: " + asked);
    }
}
