package dev.minecp.job;

import dev.minecp.citizen.Colonist;
import dev.minecp.colony.Colony;
import dev.minecp.colony.Hut;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Block;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The University's researcher (the mod's EntityAIWorkResearcher): it walks to a random bookshelf in its building and
 * studies there, once a minute (STUDY_DELAY 1200 ticks). The research itself moves on each colony tick while the
 * University has its researcher ({@link dev.minecp.research.Studies#colonyTick}), as in the mod.
 */
public final class Researcher extends Job {

    /** The mod's researcher works in the rain (its worker module's canWorkingDuringRain). */
    @Override
    public boolean worksInRain() {
        return true;
    }
    static final int STUDY_DELAY = 1200;
    // The mod's offline catch-up (JobResearch.processOfflineTime): from University level 3, after more than an hour away.
    private static final int OFFLINE_LEVEL = 3;
    private static final long OFFLINE_MIN_MS = 60L * 60 * 1000;   // ONE_HOUR_IN_MILLIS
    private static final int MANA_PER_LEVEL = 4 * 60 * 60 / 100;  // MANA_PER_SECOND: seconds of mana a Mana level holds (4 h at 99)
    private static final int TICKRATE_PER_SECOND = 500 / 20;      // MAX_TICKRATE / TICKS_SECOND: the units mana is kept in

    private Block shelf;
    private int studying;
    private int mana; // studies left that move a research one more step (the mod's currentMana); saved

    public Researcher(Hut hut, Colony colony) {
        super(hut, colony);
    }

    @Override
    public List<Component> info(Colony c) {
        var on = c.research.inProgress();
        int here = c.research.researchers(hut);
        return List.of(Component.text(hut.level == 0 ? "The researcher starts once level 1 is built."
                : on.isEmpty() ? "Nothing to study: start a research." : here + " researcher" + (here == 1 ? "" : "s") + " here, each moving one research on ("
                + hut.level + " at this level)." + (mana > 0 ? " Catching up for the time the server was down: " + mana + " studies speed a research up." : ""),
                NamedTextColor.GRAY));
    }

    @Override
    public void tick(Colonist w) {
        if (hut.level < 1) {
            w.setStatus("Researcher: idle");
            w.wander(hut.block.getLocation().toCenterLocation());
            return;
        }
        if (w.isMoving() || --cooldown > 0) return;
        if (shelf == null) shelf = randomShelf();
        if (!w.seesBeside(shelf) && studying < STUDY_DELAY / 20) { // the mod gives up walking after STUDY_DELAY and studies where it is
            w.setStatus("Researcher: working");
            w.goBeside(shelf);
            studying++;
            cooldown = 20;
            return;
        }
        w.setStatus("Researcher: studying");
        w.swing();
        shelf.getWorld().playSound(shelf.getLocation().toCenterLocation(), Sound.ITEM_BOOK_PAGE_TURN, 0.25f, 1.5f);
        experience(w, 2); // the mod's XP_PER_STUDYPOS
        if (mana > 0 && colony.research.stepRandom()) mana--; // the mod's: one extra step of a random research in progress
        shelf = null;
        studying = 0;
        cooldown = STUDY_DELAY;
    }

    /**
     * The server was down {@code awayMs} (the mod: the colony wasn't loaded): after more than an hour, at a University of
     * level 3 or more, it stores (seconds / 100) × its Knowledge, on top of what it had, up to 144 seconds a Mana level,
     * as the mod's processOfflineTime (its units of 25 kept). Ours: only downtime counts, as our colonies tick whenever
     * the server runs.
     */
    /** @return whether it caught up (the mod then tells the colony's players, once a University). */
    public boolean offline(long awayMs, Colonist w) {
        if (awayMs <= OFFLINE_MIN_MS || hut.level < OFFLINE_LEVEL) return false;
        mana = mana(mana, awayMs, w.skills.level(dev.minecp.citizen.Skills.Skill.MANA), w.skills.level(dev.minecp.citizen.Skills.Skill.KNOWLEDGE));
        return true;
    }

    /** The mod's sum: what it had and what the time away gives, capped by its Mana level. */
    static int mana(int had, long awayMs, int manaLevel, int knowledge) {
        long max = (long) MANA_PER_LEVEL * manaLevel;
        long gained = (awayMs / 1000 / 100) * knowledge;
        return (int) (Math.min(gained + (long) had * TICKRATE_PER_SECOND, max) / TICKRATE_PER_SECOND);
    }

    @Override
    public void save(org.bukkit.configuration.ConfigurationSection s, Colony c) {
        super.save(s, c);
        if (mana > 0) s.set("mana", mana);
    }

    @Override
    public void load(org.bukkit.configuration.ConfigurationSection s, Colony c) {
        super.load(s, c);
        mana = s.getInt("mana");
    }

    /** A bookshelf of its building (its blueprint's, still there; the mod registers them as built), or the hut block if it has none (the mod's getRandomBookShelf). */
    private Block randomShelf() {
        List<Block> shelves = new ArrayList<>();
        for (var s : hut.placed()) if (s.data().getMaterial() == Material.BOOKSHELF && s.block().getType() == Material.BOOKSHELF) shelves.add(s.block());
        return shelves.isEmpty() ? hut.block : shelves.get(ThreadLocalRandom.current().nextInt(shelves.size()));
    }
}
