package dev.minecp.colony;

import dev.minecp.Ctx;
import dev.minecp.citizen.Colonist;
import dev.minecp.citizen.Disease;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.util.UUID;

import static dev.minecp.Ctx.check;
import static dev.minecp.Ctx.equal;

/** Diseases: getting well with the cures, and catching one from the sick (the mod's numbers, in Sickness). */
public final class SicknessTests {
    private SicknessTests() {}

    private static final int MINUTE = 20 * 60;

    /** A sick citizen holding one of each cure uses them up over a minute and is well, then immune for a while. */
    public static void cure(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.await("a citizen to be out", 2 * MINUTE, () -> !c.colonists.isEmpty() && c.colonists.getFirst().living() != null);
        Colonist x = c.colonists.getFirst();
        Disease flu = t.sync(() -> {
            Disease d = Disease.byId("minecolonies:influenza");
            x.disease = d;
            x.saturation = 20; // not off to eat instead
            for (Material m : d.cures) x.inventory().addItem(new ItemStack(m, 2));
            return d;
        });
        t.await("it to use its cures and get well", 3 * MINUTE, () -> x.disease == null);
        t.sync(() -> {
            for (Material m : flu.cures) equal(1, x.inventory().all(m).values().stream().mapToInt(ItemStack::getAmount).sum(), "one " + m + " used up");
            check(x.immunity > 0, "immune for a while");
        });
    }

    /** A sick citizen passes it on to one it bumps into, once the colony has more than its starting citizens. */
    public static void spread(Ctx t) {
        dev.minecp.Config before = dev.minecp.Config.current;
        try {
            Colony c = t.found(UUID.randomUUID());
            t.await("two citizens to be out", 3 * MINUTE, () -> c.colonists.stream().filter(x -> x.living() != null).count() >= 2);
            Colonist[] two = t.sync(() -> {
                dev.minecp.Config.current = dev.minecp.Config.with("citizens:\n  initial-amount: 1"); // two citizens are more than the starting ones
                var out = c.colonists.stream().filter(x -> x.living() != null).limit(2).toArray(Colonist[]::new);
                for (Colonist x : out) {
                    x.talkTicks = 10 * MINUTE; // both stand still
                    x.immunity = 0;
                    x.saturation = 20;
                    x.teleportTo(t.at(3, 0, 3));
                }
                out[0].disease = Disease.byId("minecolonies:influenza");
                return out;
            });
            // 1 in 100 each tick they touch, checked every 3 s: about 45% a check
            t.await("the other to catch it", MINUTE, () -> two[1].disease != null, () -> {
                if (two[1].location().distance(two[0].location()) > 0.3) two[1].teleportTo(two[0].location().getBlock());
            });
            t.sync(() -> equal(two[0].disease, two[1].disease, "the same disease"));
        } finally {
            dev.minecp.Config.current = before;
        }
    }
}
