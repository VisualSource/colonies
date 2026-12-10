package dev.minecp.colony;

import dev.minecp.Ctx;

import java.util.UUID;

import static dev.minecp.Ctx.check;
import static dev.minecp.Ctx.equal;

/** Hiring mercenaries at the Town Hall (the mod's spawnMercenariesInColony). */
public final class MercenaryTests {
    private MercenaryTests() {}

    /** Only once it is built; a tenth of the citizens + 3 and a leader; not again for 40 minutes. */
    public static void hire(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        try {
            t.sync(() -> {
                Hut hall = c.townHall();
                hall.level = 0;
                equal("The Town Hall must be built first.", c.mercenaries.hire(), "not before it is built");
                hall.level = 1;
                int expected = c.colonists.size() / 10 + 3 + 1;
                check(c.mercenaries.hire() == null, "hired");
                long band = hall.block.getWorld().getEntities().stream().filter(Mercenaries::is).count();
                equal((long) expected, band, "a tenth of the citizens + 3, and their leader");
                String again = c.mercenaries.hire();
                check(again != null && again.startsWith("Mercenaries can be hired again in 40 minutes"), "40 minutes between hires: " + again);
                check(c.mercenaries.hiredAt != 0, "the hire is kept for the save");
            });
        } finally {
            t.sync(() -> c.mercenaries.despawn());
        }
    }
}
