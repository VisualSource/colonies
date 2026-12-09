package dev.minecp.colony;

import dev.minecp.citizen.Colonist;

import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Children at play (the mod's EntityAICitizenChild), its numbers: a child with nothing else to do is checked every
 * 200 ticks; once its wait is over, 1 time in 10 it visits a random hut for 3 minutes, else 1 time in 10 it follows
 * the first player or citizen within 10 blocks for 30 to 60 s, then runs back to where it started. After either it
 * waits 3 to 5 minutes. Not saved: a restart starts the waits over.
 */
final class Play {
    private static final int CHECK = 200, FOLLOW_RANGE = 10, VISIT = 3 * 60 * 20;

    private static final class State {
        int timer, check;
        Entity follow;
        Location start;
        Hut visit;
    }

    private final Colony colony;
    private final Map<UUID, State> states = new HashMap<>();

    Play(Colony colony) {
        this.colony = colony;
    }

    /** One tick of a playing child. @return false while it has nothing on: it idles as usual. */
    boolean tick(Colonist c) {
        State s = states.computeIfAbsent(c.id, k -> new State());
        var rnd = ThreadLocalRandom.current();
        if (s.follow != null) {
            if ((s.timer -= 1) <= 0 || !s.follow.isValid() || s.follow.getWorld() != c.location().getWorld()) {
                c.walk(s.start); // runs back to where it started
                s.follow = null;
                s.timer = wait(rnd);
                return true;
            }
            if (++s.check % 20 == 0 && c.location().distance(s.follow.getLocation()) > 2) c.walk(s.follow.getLocation());
            c.setStatus("Playing");
            return true;
        }
        if (s.visit != null) {
            if ((s.timer -= 1) <= 0 || !colony.huts.contains(s.visit)) { s.visit = null; s.timer = wait(rnd); return false; }
            if (!c.isMoving() && !c.isBeside(s.visit.block) && ++s.check % 120 == 0) c.goBeside(s.visit.block); // path cut short: again
            c.setStatus("Visiting a hut");
            return true;
        }
        if (++s.check % CHECK != 0) return false;
        s.timer -= CHECK;
        if (s.timer > 0) return false;
        if (rnd.nextInt(10) == 0 && !colony.huts.isEmpty()) {
            List<Hut> huts = colony.huts;
            s.visit = huts.get(rnd.nextInt(huts.size()));
            s.timer = VISIT;
            c.goBeside(s.visit.block);
            return true;
        }
        if (rnd.nextInt(10) == 0) {
            Location at = c.location();
            for (Entity e : at.getWorld().getNearbyEntities(at, FOLLOW_RANGE, 1, FOLLOW_RANGE)) {
                boolean citizen = e instanceof Mannequin && colony.colonistOf(e) != null && colony.colonistOf(e) != c;
                if (!citizen && !(e instanceof Player p && p.getGameMode() != org.bukkit.GameMode.SPECTATOR)) continue;
                s.follow = e;
                s.start = at.clone();
                s.timer = rnd.nextInt(30 * 20) + 30 * 20;
                return true;
            }
        }
        return false;
    }

    private static int wait(ThreadLocalRandom rnd) {
        return rnd.nextInt(2 * 60 * 20) + 3 * 60 * 20;
    }

    /** Forgets children who grew up or left. */
    void forget() {
        states.keySet().removeIf(id -> colony.colonists.stream().noneMatch(c -> c.id.equals(id) && c.child));
    }
}
