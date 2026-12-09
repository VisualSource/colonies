package dev.minecp.citizen;

import com.destroystokyo.paper.entity.ai.Goal;
import com.destroystokyo.paper.entity.ai.GoalKey;
import com.destroystokyo.paper.entity.ai.GoalType;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Enderman;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;

import java.util.EnumSet;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Every hostile mob goes after citizens and mercenaries, not just the mobs that hunt villagers (the mod's
 * {@code mobattackcitizens}, on by default: {@code EventHandler.onEntityAdded} gives each a target goal for each, with
 * priorities 6 and 7). Ours goes after a citizen's legs, which take its hits. As in vanilla's target goal, it looks
 * about one tick in 10, across its follow range and 4 blocks up or down, for the nearest one it can see.
 */
public final class HuntCitizens implements Goal<Mob> {
    private static final GoalKey<Mob> KEY = GoalKey.of(Mob.class, NamespacedKey.fromString("minecp:hunt_citizens"));
    private static final int PRIORITY = 6, CHANCE = 10, HEIGHT = 4;

    private final Mob mob;
    private LivingEntity target;

    public static boolean enabled = true; // the mod's mobAttackCitizens (config)

    private HuntCitizens(Mob mob) {
        this.mob = mob;
    }

    /**
     * A mob entering a world. Not the mod's blacklist (endermen; its llamas aren't hostile), and not raiders or mercenaries: they pick
     * their own targets.
     */
    public static void add(Entity e) {
        if (!enabled || !(e instanceof Mob m) || !(e instanceof Enemy) || e instanceof Enderman
                || e.getScoreboardTags().contains(dev.minecp.colony.Raids.TAG) || dev.minecp.colony.Mercenaries.is(e)) return;
        if (Bukkit.getMobGoals().hasGoal(m, KEY)) return;
        Bukkit.getMobGoals().addGoal(m, PRIORITY, new HuntCitizens(m));
    }

    @Override
    public boolean shouldActivate() {
        if (mob.getTarget() != null || ThreadLocalRandom.current().nextInt(CHANCE) != 0) return false;
        double range = range(), best = Double.MAX_VALUE;
        target = null;
        for (Entity e : mob.getNearbyEntities(range, HEIGHT, range)) {
            if (!(e instanceof LivingEntity l) || l.isDead() || !(e.getScoreboardTags().contains(Colonist.LEGS_TAG) || dev.minecp.colony.Mercenaries.is(e)) || !mob.hasLineOfSight(e)) continue;
            double d = e.getLocation().distanceSquared(mob.getLocation());
            if (d < best) { best = d; target = l; }
        }
        return target != null;
    }

    @Override
    public boolean shouldStayActive() {
        return target != null && target.isValid() && !target.isDead() && mob.getTarget() == target
                && target.getWorld() == mob.getWorld() && target.getLocation().distance(mob.getLocation()) <= range();
    }

    @Override
    public void start() {
        mob.setTarget(target);
    }

    @Override
    public void stop() {
        if (mob.getTarget() == target) mob.setTarget(null);
        target = null;
    }

    private double range() {
        var a = mob.getAttribute(Attribute.FOLLOW_RANGE);
        return a == null ? 16 : a.getValue();
    }

    @Override
    public GoalKey<Mob> getKey() {
        return KEY;
    }

    @Override
    public EnumSet<GoalType> getTypes() {
        return EnumSet.of(GoalType.TARGET);
    }
}
