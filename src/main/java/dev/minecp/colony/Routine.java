package dev.minecp.colony;

import dev.minecp.Config;
import dev.minecp.citizen.Chat;
import dev.minecp.citizen.Colonist;
import dev.minecp.citizen.Food;
import dev.minecp.citizen.Meal;
import dev.minecp.job.Job;
import dev.minecp.job.Miner;
import dev.minecp.research.Effects;

import org.bukkit.Location;
import org.bukkit.block.Block;

import java.util.Comparator;
import java.util.List;

/** A colony's day and night and its citizens' hunger (the mod's CitizenAI, EntityAISleep and CitizenSleepHandler). */
final class Routine {
    static final int NIGHT = 12600;                  // day time from which beds can be used
    static final int FOOD_RETRY_TICKS = 20 * 60 * 5; // after finding no food, look again in 5 minutes (the mod's wait)
    private static final double TICKS_PER_BLOCK = 6; // the mod's estimate of walking time home
    private static final double Y_WEIGHT = 1.5;      // climbing counts for more
    private static final int HUNGER_TICKS = 20 * 60; // saturation drops once a minute (as in the mod)
    private static final double FAR_HOME = 160;      // CitizenSleepHandler.MAX_NO_COMPLAIN_DISTANCE: work to home

    private final Colony colony;
    private boolean isDay = true, started;
    private boolean allAsleep; // told tonight that everyone is in bed (the mod's areCitizensSleeping)

    Routine(Colony colony) {
        this.colony = colony;
    }

    /**
     * Counts a new colony day each morning (when mourning starts and ends), and a happiness day at nightfall, as in the
     * mod. Called every tick with the world's day time. Ours: every citizen wakes at the same moment.
     */
    void clock(long time) {
        boolean dayTime = time <= NIGHT;
        if (!started) { started = true; isDay = dayTime; } // a server started at night hasn't just seen nightfall
        if (dayTime && !isDay) {
            colony.day++;
            for (Colonist c : colony.colonists) { // the mod's onWakeUp: a day of mourning ends, and one begins for deaths since
                c.mourns.subList(0, c.mourning).clear();
                c.mourning = c.mourns.size();
            }
        }
        if (!dayTime && isDay) {
            colony.happiness.dayEnd();
            colony.raids.nightfall();
            allAsleep = false;
        }
        isDay = dayTime;
    }

    /** Whether it is day by the colony's clock (the mod's isDay), as of the last tick. */
    boolean isDay() {
        return isDay;
    }

    /** The house it sleeps in, or for the homeless the town hall, else the colony's center (the mod: a tavern, else the town hall, else the center). */
    Block homeOf(Colonist c) {
        return c.home != null ? c.home.block : colony.hall();
    }

    /** Whether it must leave now to be home by nightfall (later with research), judging by how far it is (the mod's rule). */
    boolean shouldGoSleep(Colonist c, Job job, long time) {
        if (job != null && !job.sleepsAtNight()) return false;
        Location at = c.location(), home = homeOf(c).getLocation();
        double extra = 0;
        if (job instanceof Miner && job.hut.block.getY() - 20 > at.getBlockY()) { // down the mine: first the way up
            Location hut = job.hut.block.getLocation();
            extra = Colonist.flat(at, hut) + Math.abs(at.getY() - hut.getY()) * 3;
            at = hut;
        }
        double dx = home.getX() - at.getX(), dz = home.getZ() - at.getZ(), dy = (home.getY() - at.getY()) * Y_WEIGHT;
        double needed = (Math.sqrt(dx * dx + dy * dy + dz * dz) + extra) * TICKS_PER_BLOCK;
        double workLonger = colony.research.effect(Effects.WORK_LONGER) * 1000; // research: 1000 ticks (an hour) a level, as the mod's CitizenSleepHandler
        if (NIGHT + workLonger - time - needed > 0) return false;
        // the mod's complaint, as it sets off: a home more than 160 blocks from its work
        if (job != null && home.getWorld() == job.hut.block.getWorld() && home.distance(job.hut.block.getLocation()) > FAR_HOME)
            c.chat.notice("I have to walk a long way home from work every day. It would be nice if I could live somewhere closer.",
                    Chat.Priority.IMPORTANT);
        return true;
    }

    /**
     * Going to sleep, 1 time in 10 (the mod's onGoSleep, NO_GUARD_COMPLAIN_CHANCE): no guard building near its work or
     * home, outside peaceful worlds, it says so.
     */
    private void unguarded(Colonist c) {
        if (java.util.concurrent.ThreadLocalRandom.current().nextInt(10) != 0 || colony.world().getDifficulty() == org.bukkit.Difficulty.PEACEFUL) return;
        dev.minecp.job.Job job = colony.jobOf(c);
        if (job != null && !colony.guardNear(job.hut))
            c.chat.raise("There are no Guard or Barrack Towers near my workplace, so I don't feel safe there!", dev.minecp.citizen.Chat.Priority.CHITCHAT,
                    () -> colony.jobOf(c) != null && !colony.guardNear(colony.jobOf(c).hut));
        if (c.home != null && !colony.guardNear(c.home))
            c.chat.raise("There are no Guard or Barrack Towers near my home, so I don't feel safe there!", dev.minecp.citizen.Chat.Priority.CHITCHAT,
                    () -> c.home != null && !colony.guardNear(c.home));
    }

    /** Walks home and lies down in its bed; the homeless just wait at the town hall. */
    void goToBed(Colonist c) {
        c.setStatus("Sleeping");
        if (c.bed() != null || c.isMoving()) return;
        Block bed = bedOf(c);
        if (bed == null) {
            Block hall = homeOf(c);
            if (c.location().distance(hall.getLocation()) > 16) c.goBeside(hall); // the mod's "home" range
            return;
        }
        if (c.isBeside(bed)) { c.sleepIn(bed); asleep(); unguarded(c); }
        else c.goBeside(bed);
    }

    /** Tells the colony once a night when every citizen but its guards is in bed (the mod's onCitizenSleep). */
    private void asleep() {
        if (allAsleep) return;
        for (Colonist o : colony.colonists) if (o.bed() == null && !(colony.jobOf(o) instanceof dev.minecp.job.Guard)) return;
        allAsleep = true;
        colony.tell("All citizens are tucked into bed.");
    }

    /**
     * The bed of a house resident: the house's beds nearest its hut block first, one per resident in the order they
     * moved in (the mod assigns registered beds the same way). Only a free head half counts.
     */
    private Block bedOf(Colonist c) {
        if (c.home == null) return null;
        Hut house = c.home;
        List<Block> beds = colony.bedsIn(house); // its blueprint's, still beds
        beds.sort(Comparator.comparingDouble(b -> b.getLocation().distanceSquared(house.block.getLocation())));
        int index = colony.residents(house).indexOf(c);
        return index < beds.size() ? beds.get(index) : null;
    }

    /**
     * Saturation drops once a minute in daytime, at the mod's rate: more for citizens of better houses, times the
     * job's factor, plus up to half again for the work done that minute (actions and walking), half for children.
     * Hungry citizens go to eat; starving ones are slow.
     */
    void hunger(Colonist c, Job job) {
        if (++c.hungerTicks >= HUNGER_TICKS) {
            c.hungerTicks = 0;
            if (c.location().getWorld().isDayTime()) {
                double drop = switch (c.home == null ? 0 : c.home.level) {
                    case 1 -> 0.6; case 2 -> 0.725; case 3 -> 1.0; case 4 -> 1.2; case 5 -> 1.5; default -> 0.3;
                };
                if (job != null) drop *= job.hungerFactor();
                drop += Math.min(drop / 2, c.takeEffort()); // its work since the last drop, at most half again (the mod's)
                if (c.child) drop /= 2;                     // the mod's children eat half as much
                drop *= Config.current.gameplay().foodModifier();
                c.saturation = Math.max(0, c.saturation - drop);
                if (drop > 0) c.justAte = false; // the mod's decreaseSaturation
            }
        }
        c.setStarving(c.saturation <= 0);
        if (c.meal == null && !c.justAte && wantsMeal(c, job) && --c.foodRetry <= 0) c.meal = new Meal(c);
    }

    static final double RESTAURANT_LIMIT = 2.5; // EntityAIEatTask.RESTAURANT_LIMIT
    private static final double SEEK_DOCTOR_HEALTH = 6; // CitizenDiseaseHandler.SEEK_DOCTOR_HEALTH

    /**
     * The mod's shouldEat: at 2.5 saturation or less, or under 6 when its health is under 6 too. The cook (it eats at its
     * work) goes 1 time in 200 a check, once a second here.
     */
    private static boolean wantsMeal(Colonist c, Job job) {
        if (c.saturation >= Food.MAX_SATURATION) return false;
        if (job instanceof dev.minecp.job.Cook && (c.hungerTicks % 20 != 0 || java.util.concurrent.ThreadLocalRandom.current().nextInt(200) > 0)) return false;
        return c.saturation <= RESTAURANT_LIMIT || c.saturation < Food.LOW_SATURATION && c.health < SEEK_DOCTOR_HEALTH;
    }
}
