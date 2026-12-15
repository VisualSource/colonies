package dev.minecp.colony;

import dev.minecp.Config;
import org.bukkit.Difficulty;
import org.bukkit.configuration.ConfigurationSection;

import java.util.List;
import java.util.random.RandomGenerator;

/**
 * When a colony's next raid comes and how hard it is (the mod's RaidManager: onNightFall, raidDifficulty and the nights
 * between raids). Whether the colony can be raided at all, and the raid itself, are {@link Raids}'.
 */
final class RaidSchedule {
    static final int START_DIFFICULTY = 7, MIN_DIFFICULTY = 1, MAX_DIFFICULTY = 14; // the mod's
    private static final double MANY_LOST = 0.15, FEW_LOST = 0.05; // the mod's share of the colony lost

    private int nightsSince, difficulty = START_DIFFICULTY, extraNights;
    private boolean tonight;      // a raid comes at the next nightfall (decided, or the raid command's)
    private Raids.Culture type;   // the raid command's type for it, else null: by biome
    private int amount;           // and its size, else 0: the mod's
    private boolean adaptPending; // a raid ended: adapt at the next nightfall to how many were lost
    private int lastLost, lastMax;

    /**
     * Nightfall: after a raid the difficulty first adapts to how many citizens were lost. With a raid {@code underway}
     * the nights since stay 0. Else a night passes: no raid before the minimum (plus any extra) nights, a sure one past
     * the average + 2, else 1 in (average − minimum).
     * @return a raid is due tonight (decided last nightfall or by the command): it stays due until {@link #clear}ed
     */
    boolean nightfall(boolean underway, Config.Raids cfg, RandomGenerator rnd) {
        if (adaptPending) adapt(cfg);
        if (underway) {
            nightsSince = 0;
            return false;
        }
        nightsSince++;
        if (tonight) return true;
        int average = cfg.averageNights(), minimum = cfg.minimumNights();
        if (nightsSince < minimum + extraNights) return false;
        tonight = nightsSince > average + 2 || average <= minimum || rnd.nextInt(average - minimum) == 0;
        return false;
    }

    /** More than 15% lost makes the next raids easier and later; under 5% makes them harder (1 to 14). */
    private void adapt(Config.Raids cfg) {
        adaptPending = false;
        double lost = (double) lastLost / Math.max(1, lastMax);
        if (lost > MANY_LOST) {
            difficulty -= (int) (lost / MANY_LOST);
            extraNights = Math.max(extraNights, (int) Math.ceil(cfg.averageNights() * 0.4));
        } else if (lost < FEW_LOST) difficulty++;
        difficulty = Math.clamp(difficulty, MIN_DIFFICULTY, MAX_DIFFICULTY);
    }

    /** The raid command's "tonight": the next nightfall's raid, of this type (null: by biome) and size (0: the mod's). */
    void plan(Raids.Culture type, int amount) {
        tonight = true;
        this.type = type;
        this.amount = amount;
    }

    Raids.Culture type() {
        return type;
    }

    int amount() {
        return amount;
    }

    /** Tonight's raid started, or the colony is too small for it. */
    void clear() {
        tonight = false;
        type = null;
        amount = 0;
    }

    /** A raid started: the nights count from here. */
    void started() {
        nightsSince = 0;
        extraNights = 0;
    }

    /** A raid ended with {@code lost} of {@code capacity} citizens lost; a defeat waits twice the average before the next. */
    void ended(int lost, int capacity, boolean defeat, Config.Raids cfg) {
        lastLost = lost;
        lastMax = capacity;
        adaptPending = true;
        if (defeat) extraNights = cfg.averageNights() * 2;
    }

    /** How strong raiders are: the colony's difficulty, config.yml's raids.difficulty and the world's (none on peaceful). */
    double modifier(Config.Raids cfg, Difficulty world) {
        return (difficulty / 10.0 + 0.2) * (cfg.difficulty() / 5.0) * (world.ordinal() / 2.0);
    }

    int difficulty() {
        return difficulty;
    }

    void save(ConfigurationSection s) {
        s.set("nights-since", nightsSince);
        s.set("difficulty", difficulty);
        s.set("extra-nights", extraNights);
        s.set("tonight", tonight);
        if (type != null) s.set("tonight-type", type.id);
        if (amount > 0) s.set("tonight-amount", amount);
        if (adaptPending) s.set("last-lost", List.of(lastLost, lastMax));
    }

    void load(ConfigurationSection s) {
        nightsSince = s.getInt("nights-since");
        difficulty = s.getInt("difficulty", START_DIFFICULTY);
        extraNights = s.getInt("extra-nights");
        tonight = s.getBoolean("tonight");
        type = Raids.culture(s.getString("tonight-type"));
        amount = s.getInt("tonight-amount");
        List<Integer> last = s.getIntegerList("last-lost");
        if (last.size() == 2) { adaptPending = true; lastLost = last.get(0); lastMax = last.get(1); }
    }
}
