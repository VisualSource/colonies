package dev.minecp.citizen;

import dev.minecp.Ctx;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.minecart.RideableMinecart;

import java.util.UUID;

import static dev.minecp.Ctx.check;

/** The Rails research: citizens ride minecarts along rails on their routes. */
public final class RailTests {
    private RailTests() {}

    public static void ride(Ctx t) {
        int length = 30;
        Colonist c = t.sync(() -> {
            for (int x = 0; x <= length; x++) t.at(x, 0, 6).setType(Material.RAIL);
            Colonist n = new Colonist(UUID.randomUUID(), "Rider", 0, t.at(0, 0, 6).getLocation().add(0.5, 0, 0.5));
            n.ridesRails = true;
            n.tick(); // spawns it
            return n;
        });
        Location end = t.sync(() -> t.at(length, 0, 6).getLocation().add(0.5, 0, 0.5));
        check(t.sync(() -> c.walk(end)), "a route along the rails");
        // sitting down partway (as for a meal) takes it out of the cart, and the cart goes
        boolean boarded = false;
        for (int i = 0; i < 100 && !boarded; i++) { boarded = t.sync(() -> { c.tick(); return t.world.getEntitiesByClass(RideableMinecart.class).stream().anyMatch(m -> m.getScoreboardTags().contains(Colonist.CART_TAG)); }); t.ticks(1); }
        check(boarded, "it got into a cart");
        t.sync(() -> c.sitOn(t.at(0, 0, 8)));
        for (int i = 0; i < 5; i++) { t.sync(c::tick); t.ticks(1); }
        t.sync(() -> check(t.world.getEntitiesByClass(RideableMinecart.class).stream().noneMatch(m -> m.getScoreboardTags().contains(Colonist.CART_TAG)),
                "no cart left behind after sitting down"));
        t.sync(() -> { c.standUp(); check(c.walk(end), "a route along the rails again"); });
        boolean rode = false, arrived = false;
        int ticks = 0;
        for (; ticks < 400 && !arrived; ticks++) { // the colony ticks its citizens every tick
            boolean[] now = t.sync(() -> {
                c.tick();
                return new boolean[]{!c.location().getWorld().getNearbyEntitiesByType(RideableMinecart.class, c.location(), 2,
                        m -> m.getScoreboardTags().contains(Colonist.CART_TAG) && !m.getPassengers().isEmpty()).isEmpty(),
                        c.location().distance(end) < 1.5};
            });
            rode |= now[0];
            arrived = now[1];
            t.ticks(1);
        }
        check(arrived, "it reached the end of the rails (" + ticks + " ticks)");
        check(rode, "it rode a cart on the way");
        check(ticks < length / 0.3, "faster than walking: " + ticks + " ticks for " + length + " blocks");
        for (int i = 0; i < 40; i++) { t.sync(c::tick); t.ticks(1); } // to the end of the route: off the cart
        t.sync(() -> {
            check(t.world.getEntitiesByClass(RideableMinecart.class).stream().noneMatch(m -> m.getScoreboardTags().contains(Colonist.CART_TAG)),
                    "no cart left behind");
            c.despawn();
        });
    }
}
