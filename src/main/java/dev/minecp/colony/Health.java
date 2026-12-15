package dev.minecp.colony;

import dev.minecp.citizen.Colonist;
import dev.minecp.citizen.Food;
import dev.minecp.job.Job;
import dev.minecp.research.Effects;

import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.inventory.ItemStack;

import java.util.List;

/** A colony's citizens' health and death (the mod's EntityCitizen hurt/die and checkHeal, GraveManager). */
public final class Health {
    private static final int HEAL_TICKS = 100;     // the mod's HEAL_CITIZENS_AFTER
    private static final double MAX_HIT = 0.2;     // a hit takes at most this share of max health, as in the mod
    private static final double MOUNT_SHARE = 0.2; // JobCavalry.MOUNT_DAMAGE_SPLIT

    private final Colony colony;

    Health(Colony colony) {
        this.colony = colony;
    }

    /** Every 5 seconds, unless a mob or player hurt it lately: more when well fed, as the mod's checkHeal. */
    void heal(Colonist c) {
        if (c.hurtTicks > 0) c.hurtTicks--;
        c.health = Math.min(c.health, max(c)); // a former knight loses its extra health
        if (++c.healTicks < HEAL_TICKS) return;
        c.healTicks = 0;
        if (c.health >= max(c) || c.hurtTicks > 0) return;
        double amount = c.saturation < Food.LOW_SATURATION ? c.saturation / Food.MAX_SATURATION / 2 : healing(c);
        // the mod's: the sick heal only while under a third of their health (the last heal can go a little past it)
        if (c.health < (c.disease != null ? max(c) / 3 : max(c))) c.health = Math.min(max(c), c.health + amount);
    }

    /** What a fed citizen heals at a time: 1, or 2 well fed. Research lowers the saturation that takes (a negative strength) and adds to both. */
    public double healing(Colonist c) {
        return (c.saturation >= Food.MAX_SATURATION + colony.research.effect(Effects.HEALING_SATURATION) ? 2 : 1) * (1 + colony.research.effect(Effects.REGENERATION));
    }

    /** Most health it can have: its job's (a knight has more), plus research's for every citizen. */
    public double max(Colonist c) {
        Job job = colony.jobOf(c);
        return (job != null ? job.maxHealth() : Colonist.MAX_HEALTH) + colony.research.effect(Effects.HEALTH);
    }

    private static final int RECENTLY_HIT = 100; // vanilla's recentlyHit: 100 ticks after a player's hit

    /** Damage to a citizen's body or legs: the hit itself is cancelled and the citizen's own health takes it. */
    public void hurt(Colonist c, EntityDamageEvent e) {
        e.setCancelled(true);
        var cause = e.getCause();
        if (cause == DamageCause.SUFFOCATION) { c.hopAside(null); return; } // the mod teleports it out
        Entity direct = e instanceof EntityDamageByEntityEvent by ? by.getDamager() : null, source = direct;
        if (source instanceof Projectile p && p.getShooter() instanceof Entity shooter) source = shooter;
        if (source != null && colony.colonistOf(source) != null) return;
        // A player's hit of more than 1 needs HURT_CITIZEN (the mod); attacking at all inside a colony: Protection.
        if (source instanceof Player p && e.getDamage() > 1 && !colony.permissions.has(p, Action.HURT_CITIZEN)) return;
        Job job = colony.jobOf(c);
        if (source instanceof Player p && (colony.raids.raided() // the mod's: not during a raid, nor the guards with that player
                || job instanceof dev.minecp.job.Guard && p.equals(job.hut.post.leader()))) return;
        Colony from = source instanceof org.bukkit.entity.Mannequin ? Attackers.colonyOf.apply(source) : null;
        if (from != null) colony.attackers.hurtBy(from);
        var type = e.getDamageSource().getDamageType();
        double hit = cause == DamageCause.VOID || cause == DamageCause.KILL ? e.getDamage() : c.afterCooldown(e.getDamage(), type); // also a blast reaching both body and legs counts once
        if (hit <= 0) return;
        double capped = Math.min(hit, max(c) * MAX_HIT); // the mod caps the hit first; the job's research, shield and armor act on that
        if (c.mount() != null && cause != DamageCause.VOID && cause != DamageCause.KILL) { // on horseback: the horse takes a fifth (the mod's MOUNT_DAMAGE_SPLIT)
            if (source != null) c.mount().damage(capped * MOUNT_SHARE, source); else c.mount().damage(capped * MOUNT_SHARE);
            capped *= 1 - MOUNT_SHARE;
        }
        double damage = cause == DamageCause.VOID || cause == DamageCause.KILL ? c.health
                : job != null ? job.reaching(capped, type, source, c) : capped;
        if (damage <= 0) return;
        c.health -= damage;
        c.showHurt();
        if (direct != null) c.hitBy(direct);
        if (source instanceof Player) c.lastPlayerHit = c.location().getWorld().getGameTime();
        if (!Job.fireOrLightning(type)) colony.happiness.hurt(c); // the mod's damage modifier skips fire (lava, magma, campfires too) and lightning
        if (c.health <= 0) { die(c, cause, source); return; }
        c.wake(); // vanilla wakes any sleeper that is hurt; it flees first, then goes back to bed
        if (job != null && job.fightsBack(source)) { // a knight doesn't run
            if (source instanceof LivingEntity l) { c.hurtTicks = HEAL_TICKS; dev.minecp.job.Guard.callForHelp(colony, c, l, dev.minecp.job.Guard.GUARD_HELP_RANGE); }
            return;
        }
        if (source instanceof LivingEntity l) {
            c.hurtTicks = HEAL_TICKS;
            dev.minecp.job.Guard.callForHelp(colony, c, l, job instanceof dev.minecp.job.Guard ? dev.minecp.job.Guard.GUARD_HELP_RANGE : dev.minecp.job.Guard.HELP_RANGE);
            if (c.afraidChecks < 0) c.afraidFrom = c.location(); // the mod's FLEE state: it keeps watching for monsters
            c.afraidChecks = 0;
            c.flee(source.getLocation(), 15);
        } else if (cause != DamageCause.FALL && c.fleeTicks == 0) c.flee(c.location(), 5);
    }

    private static final int AFRAID_CHECKS = 20 * 10 / 5;   // EntityAICitizenAvoidEntity.CHECKS_BEFORE_SAFE: 10 s of checks every 5 ticks
    private static final int AVOID_RANGE = 5, AVOID_HEIGHT = 3; // DISTANCE_OF_ENTITY_AVOID; its search box is 3 up and down

    /**
     * Every 5 ticks after a hit (the mod's EntityAICitizenAvoidEntity): a monster it can see within 5 blocks sends it
     * running again, 5 blocks and 7, 15 or 20 more the more hurt it is; 10 s without one and it walks back to where it
     * started. @return whether it is still afraid (no work meanwhile, as the mod's FLEE state).
     */
    boolean afraid(Colonist c) {
        if (c.afraidChecks < 0) return false;
        if (++c.afraidChecks > AFRAID_CHECKS) {
            c.afraidChecks = -1;
            if (c.afraidFrom != null) c.walk(c.afraidFrom);
            c.afraidFrom = null;
            return false;
        }
        for (Entity e : c.living().getNearbyEntities(AVOID_RANGE, AVOID_HEIGHT, AVOID_RANGE)) {
            if (!(e instanceof org.bukkit.entity.Monster m) || m.isDead() || !c.living().hasLineOfSight(m)) continue;
            c.afraidChecks = 0;
            dev.minecp.job.Guard.callForHelp(colony, c, m, dev.minecp.job.Guard.HELP_RANGE); // the mod's avoid AI calls again for each monster it runs from
            if (!c.isMoving()) c.flee(m.getLocation(), AVOID_RANGE + runFurther(c));
            break;
        }
        return true;
    }

    /** The mod's getMoveAwayDist: 7 near full health (within 4), 15 from half, else 20. */
    private int runFurther(Colonist c) {
        return c.health >= max(c) - 4 ? 7 : c.health >= max(c) / 2 ? 15 : 20;
    }

    /** Killed on a trip to the Nether (the mod's): what it carried is gone, and there is no grave. */
    public void lostInNether(Colonist c) {
        die(c, null, "died in the Nether", false);
    }

    /** The kill command: dies as from any other cause, with a grave (the mod kills it with the console's damage). */
    public void kill(Colonist c) {
        die(c, null, "was killed by a command", true);
    }

    void die(Colonist c, DamageCause cause, Entity source) {
        die(c, source, deathCause(cause, source), true);
    }

    /** The mod's death: a message to the owner, a grave with what it carried, and its job and home freed. */
    private void die(Colonist c, Entity source, String how, boolean grave) {
        Job job = colony.jobOf(c);
        if (c.meal != null) { c.meal.abandon(); c.meal = null; }
        List<ItemStack> items = new java.util.ArrayList<>(job != null ? job.takeCarried() : List.of());
        items.addAll(c.takeInventory()); // its own inventory too
        var copy = new org.bukkit.configuration.file.YamlConfiguration(); // the mod's grave keeps the citizen's data
        ColonyStore.saveCitizen(copy, colony, c);
        colony.sickness.forget(c);
        if (job != null) colony.releaseWork(job); // a builder's build, for another builder
        Location at = c.location();
        // the mod's dropExperience: killed with a player's hit in the last 5 s (its recentlyHit), with mob loot on
        if ((source instanceof Player || at.getWorld().getGameTime() - c.lastPlayerHit <= RECENTLY_HIT)
                && Boolean.TRUE.equals(at.getWorld().getGameRuleValue(org.bukkit.GameRules.MOB_DROPS))) c.dropExperience(at);
        c.despawn();
        colony.colonists.remove(c);
        colony.reindexWorkers();
        colony.assignJobs();
        boolean guard = job instanceof dev.minecp.job.Guard;
        if (!guard) colony.happiness.died();
        colony.raids.lost(guard);
        String mourn = guard || !mourn(c) ? "" : " Close family and friends will mourn " + c.name + " tomorrow out of respect.";
        for (Colonist o : colony.colonists) o.family.forget(c.id); // ours: a guard too (the mod forgets only those it mourns)
        at.getWorld().playSound(at, Sound.ENTITY_PLAYER_DEATH, SoundCategory.NEUTRAL, 1, 1);
        at.getWorld().spawnParticle(Particle.POOF, at.clone().add(0, 1, 0), 20, 0.3, 0.6, 0.3, 0.02);
        colony.event("Citizen " + how, c.name, at.getBlock()); // the mod's death event: its cause, said of "Citizen"
        Block spot = Grave.spot(at.getBlock());
        String where = " at " + at.getBlockX() + " " + at.getBlockY() + " " + at.getBlockZ();
        Colony.log.info(colony.where() + ": " + c.name + (job != null ? " (" + job.hut.type.worker + ")" : "") + " " + how + where + ".");
        if (!grave) {
            colony.tell(c.name + " " + how + ". What they carried is lost." + mourn);
            return;
        }
        if (spot == null) {
            items.forEach(i -> at.getWorld().dropItemNaturally(at, i));
            colony.tell(c.name + " " + how + where + ". No grave could be made there." + mourn);
            return;
        }
        spot.setType(Grave.BLOCK);
        Grave g = new Grave(spot, c.name, job != null ? job.hut.type.worker : null, c.skin, items);
        g.who = c.id;
        g.citizen = copy.saveToString();
        g.timer += (int) (colony.research.effect(Effects.GRAVE_DECAY) * 60 * 20); // research: minutes more before it decays
        colony.graves.add(g);
        colony.tell(c.name + " " + how + where + ". Their grave is at "
                + spot.getX() + " " + spot.getY() + " " + spot.getZ() + "." + mourn);
    }

    /**
     * Its family and those who shared its home will mourn it from their next morning (the mod's updateCitizenMourn; guards
     * and undertakers don't mourn). @return whether anyone will.
     */
    private boolean mourn(Colonist dead) {
        boolean any = false;
        for (Colonist c : colony.colonists) {
            Job job = colony.jobOf(c);
            if (!(dead.home != null && c.home == dead.home || c.family.relatedTo(dead)) || job instanceof dev.minecp.job.Guard || job instanceof dev.minecp.job.Undertaker) continue;
            c.mourns.add(dev.minecp.citizen.Family.Kin.of(dead));
            any = true;
        }
        return any;
    }

    private static String deathCause(DamageCause cause, Entity source) {
        if (source != null) return "was killed by " + (source instanceof Player p ? p.getName()
                : source.getScoreboardTags().contains(Raids.TAG) ? "a raider" : source.getName()); // a raider's name tag shows its health
        return switch (cause) {
            case FALL -> "fell to their death";
            case DROWNING -> "drowned";
            case LAVA -> "died in lava";
            case FIRE, FIRE_TICK, CAMPFIRE, HOT_FLOOR -> "burned to death";
            case STARVATION -> "starved";
            case VOID -> "fell out of the world";
            default -> "died";
        };
    }
}
