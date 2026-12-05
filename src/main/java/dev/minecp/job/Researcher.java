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

    private Block shelf;
    private int studying;

    public Researcher(Hut hut, Colony colony) {
        super(hut, colony);
    }

    @Override
    public List<Component> info(Colony c) {
        var on = c.research.inProgress();
        int here = c.research.researchers(hut);
        return List.of(Component.text(hut.level == 0 ? "The researcher starts once level 1 is built."
                : on.isEmpty() ? "Nothing to study: start a research." : here + " researcher" + (here == 1 ? "" : "s") + " here, each moving one research on ("
                + hut.level + " at this level).", NamedTextColor.GRAY));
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
        shelf = null;
        studying = 0;
        cooldown = STUDY_DELAY;
    }

    /** A bookshelf of its building (its blueprint's, still there; the mod registers them as built), or the hut block if it has none (the mod's getRandomBookShelf). */
    private Block randomShelf() {
        List<Block> shelves = new ArrayList<>();
        for (var s : hut.placed()) if (s.data().getMaterial() == Material.BOOKSHELF && s.block().getType() == Material.BOOKSHELF) shelves.add(s.block());
        return shelves.isEmpty() ? hut.block : shelves.get(ThreadLocalRandom.current().nextInt(shelves.size()));
    }
}
