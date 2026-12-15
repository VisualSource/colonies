package dev.minecp.colony;

import dev.minecp.citizen.Colonist;
import dev.minecp.citizen.Disease;
import dev.minecp.citizen.Food;
import dev.minecp.job.Job;
import dev.minecp.research.Effects;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * A colony's sickness (the mod's CitizenDiseaseHandler, EntityAISickTask and the citizen's golden apple and poison
 * interactions), the mod's numbers unless noted. Citizens fall sick now and then once the colony has more than its
 * starting citizens, catch it from the sick they bump into, and get well by using one of each cure item from their own
 * inventory: players put them there, or the Hospital's healer does.
 */
public final class Sickness {
    static final int CHECK_TICKS = 60;              // the mod ticks citizen data every 3 s
    public static int diseaseModifier = 5;          // the mod's (config): the odds are 1 in this x DISEASE_FACTOR
    private static final int DISEASE_FACTOR = 100000 / 3;
    private static final int IMMUNITY = 20 * 60 * 90, VACCINE = 10; // IMMUNITY_TIME after a cure in a hospital bed, x10 with Vaccines
    private static final int COLLISION_COOLDOWN = 20 * 30; // after masks stopped it catching a disease (x2 with Vaccines)
    private static final double CATCH_CHANCE = 0.01;       // a bump into a sick citizen: 1 in 100 (the mod rolls each bump)
    private static final double BUMP_RANGE = 0.6;         // ours: bodies this close (horizontally) count as bumping
    private static final double SEEK_DOCTOR = 6;    // SEEK_DOCTOR_HEALTH: hurt this badly, it goes to a hospital
    private static final int CURE_STEPS = 60, STEP_TICKS = 20; // REQUIRED_TIME_TO_CURE, a step a second
    private static final int SELF_CURE = 60 * 60 * 2; // waiting at a hospital, 1 in this each second: it gets well by itself
    private static final double HOSPITAL_NEAR = 10; // MINIMUM_DISTANCE_TO_HOSPITAL
    private static final int APPLE_ODDS = 3;        // a golden apple cures 1 time in 3
    private static final int APPLE_COOLDOWN = 20 * 60 * 5, POISON_COOLDOWN = 20 * 20; // the mod's interactionCooldown after each
    private static final Set<Material> POISON = Set.of(Material.POISONOUS_POTATO, Material.CHICKEN, Material.SPIDER_EYE,
            Material.ROTTEN_FLESH); // the mod's poisonous_food tag

    private final Colony colony;
    private final java.util.Set<Colonist> seenHut = new java.util.HashSet<>(); // patients that went by their work hut first (the mod's GO_TO_HUT; not saved: after a restart they go by it again)
    private final Map<Colonist, Block> beds = new HashMap<>(); // patients in hospital beds (not saved: they lie down again)
    private int ticks;

    Sickness(Colony colony) {
        this.colony = colony;
    }

    // ---- falling sick ------------------------------------------------------------------------------------------

    private boolean canFallSick(Colonist c) {
        Job job = colony.jobOf(c);
        return c.disease == null && c.immunity <= 0 && colony.colonists.size() > Colony.startingCitizens && (job == null || job.diseaseModifier() > 0);
    }

    /** Its odds against others' 1: its job's, halved by a varied diet, up to 1.25x for a dull one (the mod's food handler). */
    private double modifier(Colonist c) {
        Job job = colony.jobOf(c);
        double base = job == null ? 1 : job.diseaseModifier();
        if (c.diet.size() < Colonist.DIET_SIZE || base == 0) return base;
        return base * 0.5 * Math.min(2.5, 5.0 / Math.max(1, new HashSet<>(c.diet).size()));
    }

    /**
     * Each tick: immunity runs down; every 3 s a citizen may fall sick, and the sick may pass it on to those they bump into.
     * Only citizens in the world (spawned): the mod's runs in each citizen entity's update, so nothing happens while the
     * colony is unloaded, as with nobody about for hours.
     */
    void tick() {
        for (Colonist c : colony.colonists) {
            if (c.living() == null) continue;
            if (c.immunity > 0) c.immunity--;
            if (c.interactCooldown > 0) c.interactCooldown--;
        }
        if (++ticks % CHECK_TICKS != 0) return;
        // the hurt who are above 6 again get up and go (the mod's checkForCure: back to IDLE)
        beds.entrySet().removeIf(e -> {
            Colonist c = e.getKey();
            if (c.disease != null || hurt(c, colony.jobOf(c))) return false;
            if (e.getValue().equals(c.bed())) c.wake(); // not from its own bed at home
            return true;
        });
        var rnd = ThreadLocalRandom.current();
        for (Colonist c : colony.colonists)
            if (c.living() != null && canFallSick(c) && rnd.nextInt(diseaseModifier * DISEASE_FACTOR) < modifier(c) * 10) fallSick(c, Disease.random());
        // ours: bumps are checked every 3 s, each with the chance of the 60 ticks of bumping the mod would roll
        double perCheck = 1 - Math.pow(1 - CATCH_CHANCE, CHECK_TICKS);
        for (Colonist sick : List.copyOf(colony.colonists)) {
            if (sick.disease == null || sick.living() == null) continue;
            for (Colonist other : colony.colonists) {
                if (other == sick || !canFallSick(other) || other.living() == null || !near(sick, other) || rnd.nextDouble() >= perCheck) continue;
                if (colony.research.effect(Effects.MASKS) > 0 && rnd.nextBoolean()) // masks: half the time it isn't caught
                    other.immunity = Math.max(other.immunity, COLLISION_COOLDOWN * (colony.research.effect(Effects.VACCINES) > 0 ? 2 : 1));
                else fallSick(other, sick.disease);
            }
        }
    }

    private static boolean near(Colonist a, Colonist b) {
        var x = a.location();
        var y = b.location();
        return x.getWorld() == y.getWorld() && Math.hypot(x.getX() - y.getX(), x.getZ() - y.getZ()) < BUMP_RANGE && Math.abs(x.getY() - y.getY()) < 1;
    }

    private void fallSick(Colonist c, Disease d) {
        c.disease = d;
        c.cureTicks = 0;
        Colony.log.info(colony.where() + ": " + c.name + " fell sick with " + d.label + ".");
    }

    // ---- being sick -------------------------------------------------------------------------------------------

    /** Hurt badly enough to see a healer: under 6 health, fed, not a guard (the mod's isHurt). */
    boolean hurt(Colonist c, Job job) {
        return !(job instanceof dev.minecp.job.Guard) && c.health < SEEK_DOCTOR && c.saturation > Food.LOW_SATURATION;
    }

    /** Lying in a hospital bed: that comes before a raid or the night, as in the mod. */
    boolean inHospital(Colonist c) {
        return c.disease != null && beds.containsKey(c) && c.bed() != null;
    }

    /**
     * Whether it is a patient this tick (sick, or hurt with a hospital to go to), so careFor runs instead of its day.
     * A hurt citizen with no hospital is no patient, and goes by its work hut again next time.
     */
    boolean needsCare(Colonist c, Job job) {
        // the mod's: a guard eats first and finishes what it's doing; others stop work at once
        if (job instanceof dev.minecp.job.Guard && (!job.interruptible() || c.meal != null)) return false;
        if (c.disease != null) return true;
        if (hospital(c) != null && hurt(c, job)) return true;
        seenHut.remove(c);
        return false;
    }

    /** Its tick as a patient (needsCare): instead of work, as the mod's sick task. */
    void careFor(Colonist c, Job job) {
        Hut hospital = hospital(c);
        if (c.disease == null) { // hurt: to a hospital bed, if there is a hospital, until it is above 6 (the mod's FIND_EMPTY_BED)
            c.setStatus("Hurt: at the hospital");
            if (byWorkHut(c, job)) rest(c, hospital);
            return;
        }
        c.setStatus("Sick: " + c.disease.label);
        if (hasCure(c)) { applyCure(c); return; }
        if (hospital == null) { // by its work hut first, then it wanders near it; its status and menu say what it needs (the mod's GO_TO_HUT, then NO_HOSPITAL)
            if (!byWorkHut(c, job)) return;
            Block near = job != null ? job.hut.block : c.home != null ? c.home.block : colony.hall();
            c.wander(near.getLocation().toCenterLocation());
            return;
        }
        if (byWorkHut(c, job) && rest(c, hospital)) selfCure(c); // waiting for the healer
    }

    /** The mod's GO_TO_HUT: a patient with a job goes by its work hut on the way to the hospital. @return true once it has. */
    private boolean byWorkHut(Colonist c, Job job) {
        if (job == null || seenHut.contains(c) || beds.containsKey(c)) return true;
        if (near(c, job.hut)) { seenHut.add(c); return true; }
        if (!c.isMoving()) c.goBeside(job.hut.block);
        return false;
    }

    /**
     * To a free bed of the hospital and into it (the mod's FIND_EMPTY_BED). @return true while it waits there: in bed,
     * or about the hospital with no bed free.
     */
    private boolean rest(Colonist c, Hut hospital) {
        Block bed = beds.get(c);
        if (bed != null && c.bed() != null) return true;
        if (c.isMoving()) return false;
        if (!near(c, hospital)) { c.goBeside(hospital.block); return false; }
        if (bed == null) bed = freeBed(hospital);
        if (bed == null) { c.wander(hospital.block.getLocation().toCenterLocation()); return true; } // no bed free: waits about
        beds.put(c, bed);
        if (c.isBeside(bed)) c.sleepIn(bed);
        else c.goBeside(bed);
        return false;
    }

    /** Waiting at a hospital: 1 in 7200 each second it gets well by itself, at full health (the mod's waitForCure). */
    private void selfCure(Colonist c) {
        // its own count of seconds, not cureTicks: a long wait mustn't count towards the minute of applying a cure
        if (ticks % STEP_TICKS != 0 || ThreadLocalRandom.current().nextInt(SELF_CURE) != 0) return;
        cure(c);
        c.health = colony.health.max(c);
    }

    private static boolean near(Colonist c, Hut h) {
        return c.location().getWorld() == h.block.getWorld() && c.location().distance(h.block.getLocation()) <= HOSPITAL_NEAR;
    }

    /** The nearest built Hospital, or null. */
    public Hut hospital(Colonist c) {
        Hut best = null;
        for (Hut h : colony.huts)
            if (h.type == Hut.Type.HOSPITAL && h.level >= 1 && h.block.getWorld() == c.location().getWorld()
                    && (best == null || h.block.getLocation().distanceSquared(c.location()) < best.block.getLocation().distanceSquared(c.location())))
                best = h;
        return best;
    }

    private Block freeBed(Hut hospital) {
        for (Block b : colony.bedsIn(hospital)) if (!beds.containsValue(b)) return b;
        return null;
    }

    /** The healer's patients: the sick inside this hospital's building or in its beds (the mod's). */
    public List<Colonist> patients(Hut hospital) {
        List<Colonist> out = new ArrayList<>();
        int[] box = colony.footprint(hospital); // minX, maxX+1, minZ, maxZ+1
        for (Colonist c : colony.colonists) {
            if (c.disease == null) continue;
            Block bed = beds.get(c);
            if (box != null && (within(c.location(), hospital, box) || bed != null && within(bed.getLocation(), hospital, box))) out.add(c);
        }
        return out;
    }

    static boolean inside(org.bukkit.Location at, Hut hut, int[] box) {
        return at.getWorld() == hut.block.getWorld()
                && at.getBlockX() >= box[0] && at.getBlockX() < box[1] && at.getBlockZ() >= box[2] && at.getBlockZ() < box[3];
    }

    /** Inside the building's whole box, its height too (the mod's isInBuilding: the blueprint's corners). */
    static boolean within(org.bukkit.Location at, Hut hut, int[] box) {
        return inside(at, hut, box) && at.getBlockY() >= box[4] && at.getBlockY() < box[5];
    }

    /** One of each cure item in its own inventory. */
    static boolean hasCure(Colonist c) {
        return c.disease != null && c.disease.curedBy(c.inventory());
    }

    /** A minute with a cure item in hand (the mod's applyCure), then it uses one of each up and is well. */
    private void applyCure(Colonist c) {
        if (++c.cureTicks % STEP_TICKS != 0) return;
        var cures = c.disease.cures;
        c.hold(new ItemStack(cures.get(ThreadLocalRandom.current().nextInt(cures.size()))));
        c.swing();
        var at = c.location();
        at.getWorld().playSound(at, Sound.BLOCK_NOTE_BLOCK_HARP, SoundCategory.NEUTRAL, 0.5f, 1);
        at.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, at.clone().add(0, 2, 0), 3, 0.3, 0.2, 0.3);
        if (c.cureTicks < CURE_STEPS * STEP_TICKS) return;
        for (Material m : c.disease.cures) c.inventory().removeItem(new ItemStack(m));
        c.hold(null);
        cure(c);
        c.health = colony.health.max(c);
    }

    /** Well again: immune for 90 minutes after a hospital bed (x10 with Vaccines), half that otherwise. */
    public void cure(Colonist c) {
        seenHut.remove(c);
        boolean inBed = beds.remove(c) != null && c.bed() != null;
        c.immunity = inBed ? IMMUNITY * (colony.research.effect(Effects.VACCINES) > 0 ? VACCINE : 1) : IMMUNITY / 2;
        if (inBed) c.wake();
        c.disease = null;
        c.cureTicks = 0;
        c.sickDays = 0;
        colony.tell(c.name + " is well again.");
    }

    /** It died or left: its hospital bed is free. */
    void forget(Colonist c) {
        seenHut.remove(c);
        beds.remove(c);
    }

    // ---- a player's hand -----------------------------------------------------------------------------------------

    /**
     * A player right-clicks a citizen with a golden apple (a sick one gets well 1 time in 3) or poisonous food (it falls
     * sick), as the mod's directPlayerInteraction. @return true if the item was used, so no menu opens.
     */
    public boolean interact(Player p, Colonist c, ItemStack held) {
        boolean apple = held.getType() == Material.GOLDEN_APPLE && c.disease != null, poison = POISON.contains(held.getType());
        if (!apple && !poison) return false;
        if (c.interactCooldown > 0) { p.sendMessage(Component.text(c.name + " can't take that now.", NamedTextColor.RED)); return true; }
        held.subtract(); // used up whether or not it works, as the mod's
        c.interactCooldown = apple ? APPLE_COOLDOWN : POISON_COOLDOWN;
        var at = c.location();
        if (apple) {
            if (ThreadLocalRandom.current().nextInt(APPLE_ODDS) == 0) {
                cure(c);
                at.getWorld().playSound(at, Sound.ENTITY_PLAYER_LEVELUP, SoundCategory.NEUTRAL, 1, 1);
                at.getWorld().spawnParticle(Particle.HAPPY_VILLAGER, at.clone().add(0, 1, 0), 10, 0.3, 0.5, 0.3);
            }
        } else if (canFallSick(c)) {
            fallSick(c, Disease.random());
            at.getWorld().playSound(at, Sound.ENTITY_VILLAGER_HURT, SoundCategory.NEUTRAL, 1, 1);
            p.sendMessage(Component.text(c.name + " ate it and fell sick.", NamedTextColor.RED));
        } else p.sendMessage(Component.text(c.name + " ate it, but didn't fall sick.", NamedTextColor.GRAY)); // immune, or a colony too small
        return true;
    }
}
