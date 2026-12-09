package dev.minecp.job;

import dev.minecp.Ctx;
import dev.minecp.colony.Colony;
import dev.minecp.colony.Hut;
import org.bukkit.configuration.MemoryConfiguration;

import java.util.UUID;

import static dev.minecp.Ctx.check;

/** The miner's mine levels. */
public final class MinerTests {
    private MinerTests() {}

    /**
     * The mod's MinerLevelManagementModule: the level chosen in its menu is worked, a level with no open tunnels sends it
     * a level up, and the chosen level and queued repairs survive a save.
     */
    public static void levels(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.sync(() -> {
            Hut hut = t.place(c, Hut.Type.MINER, 10, 0);
            hut.level = 2;
            Miner m = (Miner) c.jobAt(hut);
            m.levels.add(level(40, false)); // a tunnel left to dig
            m.levels.add(level(34, true));  // worked out
            m.levels.add(level(28, false));
            check(m.currentLevel() == 2, "the deepest level to start, got " + m.currentLevel());

            m.setLevel(1);
            check(m.currentLevel() == 1, "the chosen level, got " + m.currentLevel());
            check(m.workLevel() == m.levels.get(0) && m.currentLevel() == 0, "a worked-out level sends it up, got " + m.currentLevel());

            m.repairLevel(2);
            m.repairLevel(2);
            MemoryConfiguration saved = new MemoryConfiguration();
            m.save(saved, c);
            Miner loaded = new Miner(hut, c);
            loaded.load(saved, c);
            check(loaded.levels.size() == 3 && loaded.currentLevel() == 0, "the chosen level is saved, got " + loaded.currentLevel());
            var info = loaded.levelInfo();
            check(info.get(2).repairing() && !info.get(0).repairing() && info.get(0).current(), "the queued repair is saved, got " + info);

            Miner old = new Miner(hut, c); // a save from before 1.4.0: no chosen level
            saved.set("mine.current-level", null);
            old.load(saved, c);
            check(old.currentLevel() == 2, "an old save works the deepest level, got " + old.currentLevel());
            return null;
        });
    }

    private static Miner.Level level(int depth, boolean dug) {
        Miner.Level l = new Miner.Level(depth);
        l.add(new Miner.Node(0, 0, 0, 0, Miner.Style.SHAFT, true));
        l.add(new Miner.Node(7, 0, 0, 0, Miner.Style.TUNNEL, dug));
        return l;
    }
}
