package dev.minecp.colony;

import dev.minecp.Config;
import dev.minecp.citizen.Chat;
import dev.minecp.citizen.Colonist;
import dev.minecp.job.Cook;
import dev.minecp.job.Job;
import dev.minecp.job.Teacher;
import dev.minecp.logistics.Requests;
import dev.minecp.research.Effects;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;

import java.util.List;

/**
 * The Citizen AI (GLOSSARY.md): each tick, a citizen's upkeep, then the one state it is in, chosen by {@link #decide}
 * in a fixed priority order (the mod's citizen AI), then that state's tick.
 */
final class CitizenAI {

    /** The citizen states, in priority order (the mod's CitizenAIState where they match; the rest are ours). */
    enum State {
        FLEE, TALK, SENT, PATIENT, SHELTER, SLEEP, SICK, EATING, MOURN, RAIN, LEISURE, WORK, SCHOOL, PLAY, IDLE;

        /** A state chosen after the bed check gets the citizen up, if it was in bed. */
        boolean wakes() {
            return ordinal() > SLEEP.ordinal();
        }
    }

    /** This tick's state, and whether its pending meal is dropped (its food back, out of the restaurant's queue). */
    record Choice(State state, boolean dropMeal) {}

    /**
     * What {@link #decide} asks about a citizen, each only once the order gets to it: some checks act as well (an afraid
     * citizen runs, one setting off for bed may complain of the walk), so they run exactly as often as the order needs.
     */
    interface Facts {
        boolean fleeing();          // running from a hit or a monster it sees
        boolean talking();          // a player clicked it a moment ago
        boolean sent();             // walking where a command sent it
        boolean patientInBed();     // sick in a hospital bed (before a raid or the night, as the mod)
        boolean shelters();         // a raid, and its job shelters
        boolean lateEvening();      // from late evening to dawn
        boolean inBed();            // already went to bed
        boolean wantsSleep();       // must leave now to be home by nightfall
        boolean sick();             // sick or hurt, and a patient (Sickness.needsCare)
        boolean hasMeal();          // a meal is pending
        boolean busy();             // a job it can't leave just now (the mod's canAIBeInterrupted)
        boolean mourning();
        boolean rainedOff();        // a job, rain, and the job doesn't work in it
        boolean freeTime();         // a job, free time left, and the job lets it go
        boolean hasJob();
        boolean school();           // a child with a school
        boolean child();
    }

    /** The order: the first state that applies (the mod's, with ours slotted in where its tasks would run). */
    static Choice decide(Facts f) {
        if (f.fleeing()) return new Choice(State.FLEE, false);
        if (f.talking()) return new Choice(State.TALK, false);
        if (f.sent()) return new Choice(State.SENT, false);
        if (f.patientInBed()) return new Choice(State.PATIENT, false);
        if (f.shelters()) return new Choice(State.SHELTER, f.hasMeal() && !f.inBed());
        if (f.lateEvening() && (f.inBed() || f.wantsSleep())) return new Choice(State.SLEEP, f.hasMeal() && !f.inBed());
        if (f.sick()) return new Choice(State.SICK, f.hasMeal());
        boolean drop = false; // eating comes before work, but not while its job can't be left: then the meal is dropped
        if (f.hasMeal()) {
            if (!f.busy()) return new Choice(State.EATING, false);
            drop = true;
        }
        if (f.mourning()) return new Choice(State.MOURN, drop);
        if (f.rainedOff()) return new Choice(State.RAIN, drop);
        if (f.freeTime()) return new Choice(State.LEISURE, drop);
        if (f.hasJob()) return new Choice(State.WORK, drop);
        if (f.school()) return new Choice(State.SCHOOL, drop);
        return new Choice(f.child() ? State.PLAY : State.IDLE, drop);
    }

    private static final int HORSE_PARKING = 40; // DININGHALL_HORSE_PARKING_RANGE

    private final Colony colony;
    private final Live live = new Live();
    private int tick;
    private long time;
    private boolean raining;
    private double walking;

    CitizenAI(Colony colony) {
        this.colony = colony;
    }

    /** Every citizen's tick, at {@code time} of day (0..23999), on the colony's {@code colonyTick}. */
    void tick(int colonyTick, long time) {
        tick = colonyTick;
        this.time = time;
        raining = !Config.current.gameplay().alwaysWorkInRain() && colony.world().hasStorm() && colony.research.effect(Effects.WORK_IN_RAIN) == 0; // research: everyone works in it
        walking = 1 + colony.research.effect(Effects.WALKING);
        boolean vines = colony.research.effect(Effects.VINES) > 0, rails = colony.research.effect(Effects.RAILS) > 0;
        int air = colony.research.effect(Effects.MORE_AIR) > 0 ? 600 : 300; // the mod's Fresh Air
        for (Colonist c : List.copyOf(colony.colonists)) { // a citizen may die during its tick
            Job job = colony.jobOf(c);
            if (tick % 20 == 0) chat(c, job);
            if (job != null && job.away()) { c.despawn(); continue; }
            if (!c.tick()) continue;
            if (job != null && job.arrived(c)) continue;
            c.pace = walking + (job == null ? 0 : job.walkBonus()); // for its next tick's walk; working sets its job's pace below
            c.climbsVines = vines;
            c.ridesRails = rails;
            c.waypoints = colony.waypoints;
            if (tick % 20 == 0) c.maxAir(air);
            if (tick % 20 == 0) { // the mod's gatherXp, every 20 ticks: the jobless take orbs too, but learn nothing from them
                double xp = c.gatherOrbs();
                if (xp > 0 && job != null) job.absorb(c, xp);
                c.pickUpItems(colony.inventorySlots()); // the mod's pickupItems, in the same 20-tick update
            }
            colony.routine.hunger(c, job);
            if (tick % Leisure.UPDATE == 0) colony.leisure.update(c);
            colony.health.heal(c);
            if (c.fleeTicks > 0) c.fleeTicks--;
            live.c = c;
            live.job = job;
            live.school = null;
            Choice choice = decide(live);
            if (choice.dropMeal()) { c.meal.abandon(); c.meal = null; }
            if (choice.state().wakes() && c.bedtime) { c.bedtime = false; c.wake(); }
            run(c, job, choice.state());
        }
    }

    private void run(Colonist c, Job job, State state) {
        switch (state) {
            case FLEE -> c.setStatus("Fleeing");
            case TALK -> c.talkTicks--; // a player clicked it: it stands still for a moment
            case SENT -> { // the walk command (the mod's: within 4 blocks or 3 minutes, then it stands 5 s)
                Location at = c.location();
                if (at.getWorld() == c.sentTo.getWorld() && at.distance(c.sentTo) > 4 && at.getWorld().getGameTime() < c.sentUntil) {
                    // nowhere a route gets closer: the walk ends rather than searching again every tick
                    if (!c.isMoving() && !c.walk(c.sentTo) && !c.approach(c.sentTo, Double.MAX_VALUE)) c.sentUntil = 0;
                    c.setStatus("Sent by a command");
                    return;
                }
                c.sentTo = null;
                c.talkTicks = 100;
            }
            case PATIENT, SICK -> colony.sickness.careFor(c, job);
            case SHELTER, SLEEP -> {
                if (state == State.SHELTER) // the mod: citizens shelter at home during a raid
                    c.chat.raise("Help! The colony is being raided. I am running for shelter.", Chat.Priority.IMPORTANT, colony.raids::raided);
                c.bedtime = true;
                c.leisureTime = 0; // the mod's setAsleep
                if (job == null || job.leaveWork(c)) colony.routine.goToBed(c);
                if (c.bed() != null && Bukkit.getCurrentTick() % 30 == 0) // the mod's sleeping particle every 30 ticks; ours: a vanilla cloud puff
                    c.location().getWorld().spawnParticle(org.bukkit.Particle.CLOUD, c.location().add(0, 1, 0), 1, 0, 0, 0, 0);
            }
            case EATING -> {
                if (c.mount() != null && ridesToEat(c)) c.keepRiding(); // cavalry ride to the restaurant, getting off near it
                if (c.meal.tick(colony, job)) {
                    c.hungerNote = c.meal.why;
                    if (c.meal.why != null) c.foodRetry = Routine.FOOD_RETRY_TICKS;
                    c.meal = null;
                }
            }
            case MOURN -> { // the mod's EntityAIMournCitizen: no work today; near the grave if the undertaker buried them
                c.setStatus("Mourning");
                if (!c.mourns.isEmpty()) c.chat.raise("I'm still processing " + c.mourns.getFirst().name() + "s death, I can't work today.", Chat.Priority.IMPORTANT, () -> c.mourning > 0);
                if (job == null || job.leaveWork(c)) c.wander(mournPlace(c));
            }
            case RAIN -> { // the mod's workers stay in out of the rain
                c.setStatus("Rain: off work");
                if (job.leaveWork(c)) colony.leisure.idle(c, colony.routine.homeOf(c).getLocation().toCenterLocation(), tick);
            }
            case LEISURE -> { // the mod's: free time, unless busy
                if (job.leaveWork(c)) colony.leisure.idle(c, colony.routine.homeOf(c).getLocation().toCenterLocation(), tick);
            }
            case WORK -> {
                c.pace = (walking + job.walkBonus()) * job.pace(); // only while working: an undertaker runs to a grave, not to bed or a meal
                job.tick(c);
            }
            case SCHOOL -> live.school.pupilTick(c);
            case PLAY, IDLE -> {
                if (state == State.PLAY && colony.play.tick(c)) return;
                c.setStatus(c.child ? "Playing" : "Unemployed");
                colony.leisure.idle(c, (c.home != null ? c.home.block : colony.hall()).getLocation().toCenterLocation(), tick);
            }
        }
    }

    /** The real Facts: the citizen being ticked, asked of it and of the colony. */
    private final class Live implements Facts {
        Colonist c;
        Job job;
        Teacher school; // found by school(), for SCHOOL's tick

        @Override public boolean fleeing() {
            boolean afraid = c.afraidChecks >= 0 && (tick % 5 != 0 || colony.health.afraid(c)); // checked every 5 ticks, while it flees too
            return c.fleeTicks > 0 || afraid;
        }
        @Override public boolean talking() { return c.talkTicks > 0; }
        @Override public boolean sent() { return c.sentTo != null; }
        @Override public boolean patientInBed() { return colony.sickness.inHospital(c) && colony.sickness.needsCare(c, job); }
        @Override public boolean shelters() { return colony.raids.raided() && (job == null || job.sheltersInRaid()); }
        @Override public boolean lateEvening() { return time > Routine.NIGHT - 2000; }
        @Override public boolean inBed() { return c.bedtime; }
        @Override public boolean wantsSleep() { return colony.routine.shouldGoSleep(c, job, time); }
        @Override public boolean sick() { return (c.disease != null || colony.sickness.hurt(c, job)) && colony.sickness.needsCare(c, job); }
        @Override public boolean hasMeal() { return c.meal != null; }
        @Override public boolean busy() { return job != null && !job.interruptible(); }
        @Override public boolean mourning() { return c.mourning > 0; }
        @Override public boolean rainedOff() { return job != null && raining && !job.worksInRain(); }
        @Override public boolean freeTime() { return job != null && c.leisureTime > 0 && job.interruptible() && job.takesLeisure(); }
        @Override public boolean hasJob() { return job != null; }
        @Override public boolean school() { return c.child && (school = Teacher.schoolOf(colony, c)) != null; }
        @Override public boolean child() { return c.child; }
    }

    /**
     * What it has to say to players (the mod's interactions), checked once a second: why its work is stuck (the mod's
     * blocking lines, from the job's note; not a rest, when it is only done for now), and each thing its hut waits on a
     * player for (the mod's player resolver line, "pending" as its async requests). Then its own lines and head icon.
     */
    private void chat(Colonist c, Job job) {
        if (job != null) {
            String note = job.note;
            c.chat.raise(note, Chat.Priority.BLOCKING, () -> note != null && colony.jobOf(c) == job && note.equals(job.note) && !note.equals(job.rest));
            for (Requests.Request r : colony.requests.of(job)) {
                String label = r.label();
                c.chat.request("It would make my job much easier if I had " + label + ".",
                        () -> colony.jobOf(c) == job && colony.requests.of(job).stream().anyMatch(o -> o.state == Requests.State.WAITING && o.label().equals(label)));
            }
        }
        if (c.disease != null) { // the mod's EntityAISickTask lines, blocking
            var d = c.disease;
            String cure = c.disease.label + " and need to be cured with " + d.cureLabel() + "!";
            c.chat.raise("I have " + cure + " Please build a Hospital (or give me the items directly).", Chat.Priority.BLOCKING,
                    () -> c.disease == d && colony.sickness.hospital(c) == null);
            c.chat.raise("I'm waiting to be cured of " + cure, Chat.Priority.BLOCKING, () -> c.disease == d && colony.sickness.hospital(c) != null);
        }
        colony.happiness.complain(c);
        c.heard(colony.world().getGameTime());
    }

    /**
     * A mounted citizen going to eat stays on its horse until it is within 40 blocks of the restaurant, counted along each
     * axis (the mod's DININGHALL_HORSE_PARKING_RANGE, a Manhattan distance); without a restaurant it gets off where it is.
     */
    private boolean ridesToEat(Colonist c) {
        Cook r = colony.restaurant();
        if (r == null) return false;
        Location at = c.location();
        Block to = r.hut.block;
        return at.getWorld() == to.getWorld()
                && Math.abs(at.getBlockX() - to.getX()) + Math.abs(at.getBlockY() - to.getY()) + Math.abs(at.getBlockZ() - to.getZ()) > HORSE_PARKING;
    }

    /** A named grave of someone it mourns, else the town hall (the mod also stares at other citizens half the time). */
    private Location mournPlace(Colonist c) {
        for (Job j : colony.jobs) if (j instanceof dev.minecp.job.Undertaker u)
            for (var dead : c.mourns) {
                Block grave = u.restingPlace(dead.name()); // shortcut: the undertaker keeps names only, so of two buried with one name either grave will do
                if (grave != null) return grave.getLocation().toCenterLocation();
            }
        return colony.hall().getLocation().toCenterLocation();
    }
}
