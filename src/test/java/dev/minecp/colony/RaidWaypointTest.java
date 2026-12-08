package dev.minecp.colony;

import org.bukkit.Location;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The mod's chooseWaypointFor: raiders walk in along their horde's waypoints, which run from the colony out. */
class RaidWaypointTest {
    private static Location at(int x) {
        return new Location(null, x + 0.5, 64, 0.5);
    }

    // a path from the colony (x = 0) out to where the raiders landed (x = 100), a waypoint every 21
    private final List<Location> waypoints = List.of(at(0), at(21), at(42), at(63), at(84));
    private final Location target = at(-10);

    @Test
    void fromTheLandingTheNextButOneTowardTheColony() {
        assertEquals(at(63), Raids.chooseWaypoint(waypoints, at(100), target));
    }

    @Test
    void skipsOneWithin5() {
        assertEquals(at(42), Raids.chooseWaypoint(waypoints, at(66), target));
    }

    @Test
    void nearTheColonyStraightForTheTarget() {
        assertNull(Raids.chooseWaypoint(waypoints, at(10), target));
        assertNull(Raids.chooseWaypoint(List.of(), at(100), target));
    }
}
