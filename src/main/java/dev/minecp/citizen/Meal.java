package dev.minecp.citizen;

import dev.minecp.colony.Colony;
import dev.minecp.colony.Hut;
import dev.minecp.job.Cook;
import dev.minecp.job.Job;
import dev.minecp.research.Effects;

import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * A hungry citizen getting a meal, as in the mod: food from its work hut's chest, else its house chest, else it
 * waits at the restaurant (Cook's Hut) for the cook to serve it. Then it eats until full.
 */
public final class Meal {
    private static final int WAIT_TICKS = 20 * 60 * 2; // the mod's citizens wait 2 minutes to be served
    private static final int BITE_TICKS = 8;            // ours
    private static final int BITES = 5;                 // the mod's time to eat one item

    private enum State { FIND, TO_CHEST, TO_RESTAURANT, WAITING, EAT }

    public final Colonist colonist;
    private State state = State.FIND;
    private Block source;        // chest it takes food from
    private Colony colony;       // as last ticked: a hut's storage spans its racks
    private Cook restaurant;     // cook it waits for
    private final List<ItemStack> food = new ArrayList<>();
    private int timer;
    private Block seat;          // its seat at the restaurant while it waits and eats there, or null
    private static final int SIT_REACH = 3, AVERAGE_SATURATION = 10; // the mod's walkToPos range and AVERAGE_SATURATION
    public String why;                  // set when it found no food

    public Meal(Colonist colonist) {
        this.colonist = colonist;
    }

    private boolean fromOwn; // eating from its own inventory: leftovers go back there
    private boolean ateSome;

    public boolean isWaiting() {
        return state == State.WAITING;
    }

    /** The cook hands over food. */
    public void serve(List<ItemStack> items) {
        food.addAll(items);
        state = State.EAT;
        timer = 0;
    }

    /** How much plain food value it needs to be full: less once research makes meals fill more. */
    public double hunger(Colony colony) {
        return (Food.MAX_SATURATION - colonist.saturation) / fills(colony);
    }

    /** What a point of food value is worth to a citizen of this colony (the mod's getFoodValue research bonus). */
    public static double fills(Colony colony) {
        return 1 + colony.research.effect(Effects.SATURATION);
    }

    private static final int FED_COOLDOWN = 100;       // the mod's interactionCooldown after a player's food
    private static final int COOKIE_SPEED_TICKS = 300; // the mod's: speed for 15 s

    /**
     * A player right-clicks a citizen with food (the mod's eatFoodInteraction): a grown-up eats it at once, a child only
     * a cookie, which makes it run faster for 15 s (childFoodInteraction). Not a sick one (it shows its menu, as the mod's).
     * @return true if the food was offered, so no menu opens.
     */
    public static boolean fedBy(org.bukkit.entity.Player p, Colony colony, Colonist c, ItemStack held) {
        org.bukkit.Material m = held.getType();
        if (!m.isEdible() || m == org.bukkit.Material.GOLDEN_APPLE || c.disease != null) return false;
        if (c.interactCooldown > 0) { p.sendMessage(net.kyori.adventure.text.Component.text(c.name + " can't take that now.", net.kyori.adventure.text.format.NamedTextColor.RED)); return true; }
        var at = c.location();
        if (c.child && m != org.bukkit.Material.COOKIE) { // ours: refused; the mod throws the item out of your hand
            at.getWorld().playSound(at, Sound.ENTITY_VILLAGER_NO, SoundCategory.NEUTRAL, 1, 1);
            p.sendMessage(net.kyori.adventure.text.Component.text(c.name + " only wants a cookie.", net.kyori.adventure.text.format.NamedTextColor.RED));
            return true;
        }
        ItemStack one = held.asOne();
        if (c.child) c.speedUp(COOKIE_SPEED_TICKS);
        else {
            c.saturation = Math.min(Food.MAX_SATURATION, c.saturation + Food.nutrition(one) * fills(colony));
            c.ate(m);
        }
        at.getWorld().playSound(at, Sound.ENTITY_GENERIC_EAT, SoundCategory.NEUTRAL, 1.5f, 1);
        if (p.getGameMode() != org.bukkit.GameMode.CREATIVE) {
            held.subtract();
            ItemStack left = Food.remainder(one); // the bowl to the player, as the mod's consumeFood
            if (left != null) p.getInventory().addItem(left).values().forEach(o -> p.getWorld().dropItemNaturally(p.getLocation(), o));
        }
        c.interactCooldown = FED_COOLDOWN;
        return true;
    }

    private static final int BOOK_XP = 50, TOY_COOLDOWN = 20 * 60 * 5, GLOW_TICKS = 20 * 60 * 3; // the mod's

    /**
     * The mod's other hand-given items: a book teaches a child (50 Intelligence experience), a cactus pricks the citizen
     * (it backs 5 blocks away from you), glowstone dust makes it glow for 3 minutes. Each takes one, then the citizen
     * takes nothing for 5 minutes (3 after glowstone). Not for a sick citizen. @return false for any other item.
     */
    public static boolean givenBy(org.bukkit.entity.Player p, Colonist c, ItemStack held) {
        org.bukkit.Material m = held.getType();
        boolean book = m == org.bukkit.Material.BOOK && c.child;
        if (!book && m != org.bukkit.Material.CACTUS && m != org.bukkit.Material.GLOWSTONE_DUST || c.disease != null) return false;
        var at = c.location();
        if (c.interactCooldown > 0) {
            at.getWorld().playSound(at, Sound.ENTITY_VILLAGER_NO, SoundCategory.NEUTRAL, 0.5f, 1);
            p.sendMessage(net.kyori.adventure.text.Component.text(c.name + " can't take that now.", net.kyori.adventure.text.format.NamedTextColor.RED));
            return true;
        }
        if (book) c.learn(Skills.Skill.INTELLIGENCE, BOOK_XP);
        else if (m == org.bukkit.Material.CACTUS) {
            p.sendMessage(c.name + ": Oh, is that for me... Ouch!");
            c.flee(p.getLocation(), 5);
        } else c.living().addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.GLOWING, GLOW_TICKS, 0));
        if (p.getGameMode() != org.bukkit.GameMode.CREATIVE) held.subtract();
        c.interactCooldown = m == org.bukkit.Material.GLOWSTONE_DUST ? GLOW_TICKS : TOY_COOLDOWN;
        return true;
    }

    /** What its job lets it eat (the mod's canEat): not the planter's crops. */
    public static java.util.function.Predicate<ItemStack> may(Job job) {
        return job == null ? i -> true : job::canEat;
    }

    /** What {@code c} eats: what its job lets it, and food good enough for its house's level (the mod's canEat with canEatLevel). */
    public static java.util.function.Predicate<ItemStack> may(Colonist c, Job job) {
        int level = c.home == null ? 0 : c.home.level;
        return may(job).and(i -> Food.forLevel(i, level));
    }

    /**
     * The mod's getBestFoodForCitizen: with a restaurant and a full food history, it leaves its own food for the
     * restaurant's when eating it would keep its variety or good food at a complaint.
     */
    private boolean betterAtRestaurant(Colony colony, ItemStack best) {
        Colonist c = colonist;
        if (colony.restaurant() == null || c.diet.size() < Colonist.DIET_SIZE) return false;
        int level = c.home == null ? 0 : c.home.level;
        return c.dietScore(best.getType()) >= 0 && Math.max(1, c.dietKinds()) <= level
                || !Food.good(best.getType()) && c.goodMeals() <= Math.max(0, level - 2);
    }

    /** @return true when the meal is over: eaten, or no food could be had ({@link #why} says why). */
    public boolean tick(Colony colony, Job job) {
        this.colony = colony;
        Colonist c = colonist;
        switch (state) {
            case FIND -> {
                Inventory own = c.inventory();
                ItemStack best = Food.best(own, may(c, job), c.foodOrder());
                if (best != null && betterAtRestaurant(colony, best)) { // the mod's hasFood lines
                    c.chat.notice(c.child ? "Ew! I don't want to eat that!" : "Can I have better food please?", Chat.Priority.IMPORTANT);
                    best = null;
                } else if (best == null && own != null && java.util.Arrays.stream(own.getContents()).anyMatch(i -> i != null && Food.cooked().containsKey(i.getType())))
                    c.chat.notice("The food I have is too raw to eat!", Chat.Priority.PENDING);
                else if (best != null) { // its own food first, as the mod's citizens eat from their inventory
                    fromOwn = true;
                    food.addAll(Food.take(own, hunger(colony), may(c, job), c.foodOrder()));
                    c.setStatus("Eating");
                    state = State.EAT;
                    timer = 0;
                    return false;
                }
                for (Block chest : new Block[]{job == null ? null : job.hut.block, c.home == null ? null : c.home.block}) {
                    if (chest != null && Food.best(inventory(chest), may(c, job), c.foodOrder()) != null) {
                        source = chest;
                        c.setStatus("Eating");
                        c.goBeside(chest);
                        state = State.TO_CHEST;
                        return false;
                    }
                }
                restaurant = colony.restaurant();
                if (restaurant == null) {
                    why = "No food in its hut or house chest, and no restaurant with a cook.";
                    return true;
                }
                c.setStatus("Hungry: going to eat");
                c.goBeside(restaurant.hut.block);
                state = State.TO_RESTAURANT;
            }
            case TO_CHEST -> {
                if (c.isMoving()) return false;
                if (!c.isBeside(source)) { c.goBeside(source); return false; }
                Inventory inv = inventory(source);
                if (inv != null) food.addAll(Food.take(inv, hunger(colony), may(c, job), c.foodOrder()));
                if (food.isEmpty()) { state = State.FIND; return false; } // someone took it first
                state = State.EAT;
                timer = 0;
            }
            case TO_RESTAURANT -> {
                if (c.isMoving()) return false;
                if (!c.isBeside(restaurant.hut.block)) { c.goBeside(restaurant.hut.block); return false; }
                c.setStatus("Hungry: waiting for food");
                restaurant.waiting.add(this);
                state = State.WAITING;
                timer = 0;
                seat = freeSeat(colony);
            }
            case WAITING -> {
                if (!colony.jobs.contains(restaurant)) {
                    restaurant.waiting.remove(this);
                    why = "The restaurant it was waiting at is gone.";
                    return finish();
                }
                if (c.saturation >= AVERAGE_SATURATION) { // fed by other means meanwhile: done, as the mod's
                    restaurant.waiting.remove(this);
                    c.justAte = true;
                    return finish();
                }
                if (seat != null && c.seat() == null && !c.isMoving()) { // the mod's customers sit while they wait
                    if (seat.getType().isOccluding()) seat = null;
                    else if (c.location().distance(seat.getLocation().toCenterLocation()) <= SIT_REACH) c.sitOn(seat);
                    else if (c.walkBeside(seat) == null) seat = null;
                }
                boolean guardAtNight = job instanceof dev.minecp.job.Guard && !c.location().getWorld().isDayTime(); // guards don't wait at night
                if (++timer > WAIT_TICKS || guardAtNight) { // not served in time: it takes food from the restaurant itself (the mod's getFoodYourself)
                    restaurant.waiting.remove(this);
                    food.addAll(Food.take(colony.storage(restaurant.hut), hunger(colony), may(c, job), c.foodOrder()));
                    if (food.isEmpty()) {
                        why = "Waited at the restaurant, but it had no food.";
                        return true;
                    }
                    c.setStatus("Eating");
                    state = State.EAT;
                    timer = 0;
                }
            }
            case EAT -> {
                if (food.isEmpty() || c.saturation >= Food.MAX_SATURATION) {
                    if (ateSome) c.justAte = true; // the mod's: no other meal until its saturation drops
                    return finish();
                }
                ItemStack next = food.getFirst();
                c.hold(next);
                if (++timer % BITE_TICKS != 0) return false;
                c.swing();
                c.location().getWorld().playSound(c.location(), Sound.ENTITY_GENERIC_EAT, SoundCategory.NEUTRAL, 0.6f, 1);
                if (timer < BITE_TICKS * BITES) return false;
                timer = 0;
                c.saturation = Math.min(Food.MAX_SATURATION, c.saturation + Food.nutrition(next) * fills(colony));
                colony.milestones.ate();
                c.ate(next.getType());
                ateSome = true;
                ItemStack left = Food.remainder(next); // the bowl back, as the mod's consumeFood
                if (left != null) for (ItemStack over : c.inventory().addItem(left).values()) c.location().getWorld().dropItemNaturally(c.location(), over);
                if (next.getAmount() > 1) next.subtract();
                else food.removeFirst();
            }
        }
        return false;
    }

    /** Done eating: leftovers go back where the food came from (or the restaurant). */
    private boolean finish() {
        colonist.hold(null);
        if (seat != null && colonist.seat() == seat) colonist.standUp();
        seat = null;
        Block back = source != null ? source : restaurant != null ? restaurant.hut.block : null;
        Inventory inv = fromOwn ? colonist.inventory() : back == null ? null : inventory(back);
        if (back == null) back = colonist.location().getBlock(); // where what doesn't fit is dropped
        if (inv != null) for (ItemStack over : inv.addItem(food.toArray(ItemStack[]::new)).values())
            back.getWorld().dropItemNaturally(back.getLocation().toCenterLocation(), over);
        food.clear();
        return true;
    }

    /** A meal cut short (the citizen despawned or the colony stops): leftovers are put back. */
    public void abandon() {
        if (restaurant != null) restaurant.waiting.remove(this);
        finish();
    }

    /** A seat of the restaurant nobody sits on or is heading for, at random; null with none. */
    private Block freeSeat(Colony colony) {
        List<Block> free = new ArrayList<>(restaurant.seats());
        for (Colonist o : colony.colonists) free.remove(o.seat());
        for (Meal m : restaurant.waiting) free.remove(m.seat);
        return free.isEmpty() ? null : free.get(java.util.concurrent.ThreadLocalRandom.current().nextInt(free.size()));
    }

    /** A hut's storage (its chest and racks, as the mod's eat task reads the whole building); any other chest as it is. */
    private Inventory inventory(Block b) {
        Hut h = colony == null ? null : colony.hutAt(b);
        if (h != null && h.block.equals(b)) return colony.storage(h);
        return b.getState(false) instanceof Container ct ? ct.getInventory() : null;
    }
}
