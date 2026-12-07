package dev.minecp.citizen;

import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WaypointProxyTest {
    private static final Vector HOME = new Vector(0, 64, 0), FAR = new Vector(100, 64, 0);

    @Test
    void nearTargetsAreWalkedStraight() {
        assertNull(Colonist.proxy(List.of(new Vector(10, 64, 0)), HOME, new Vector(19, 64, 0)));
    }

    @Test
    void picksAWaypointOnTheWayAndSkipsOnesBehindOrBeside() {
        Vector behind = new Vector(-30, 64, 0), beside = new Vector(3, 64, 0), ahead = new Vector(40, 64, 0);
        assertEquals(ahead, Colonist.proxy(List.of(behind, beside, ahead), HOME, FAR));
    }

    @Test
    void followingTheChainEndsAtTheTarget() {
        List<Vector> points = List.of(new Vector(30, 64, 0), new Vector(60, 64, 0), new Vector(90, 64, 0));
        assertEquals(points.get(0), Colonist.proxy(points, HOME, FAR)); // the nearer hop weighs less (distance squared twice)
        assertEquals(points.get(1), Colonist.proxy(points, points.get(0), FAR));
        assertEquals(points.get(2), Colonist.proxy(points, points.get(1), FAR));
        assertNull(Colonist.proxy(points, points.get(2), FAR)); // within 20 blocks: straight there
    }
}
