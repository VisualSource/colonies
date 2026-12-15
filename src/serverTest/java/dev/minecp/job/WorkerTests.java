package dev.minecp.job;

import dev.minecp.Ctx;
import dev.minecp.citizen.Colonist;
import dev.minecp.citizen.Disease;
import dev.minecp.citizen.Skills;
import dev.minecp.colony.Colony;
import dev.minecp.colony.Hut;
import dev.minecp.colony.Settings;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.inventory.BrewingRecipe;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;

import java.util.Arrays;
import java.util.UUID;
import java.util.function.Predicate;

import static dev.minecp.Ctx.check;
import static dev.minecp.Ctx.equal;

/** Each worker makes its product: the job driven on a real server, from its hut chest's inputs to its output. */
public final class WorkerTests {
    private WorkerTests() {}

    private static final int MINUTE = 20 * 60;

    /** A colony with its starting citizens in. */
    private static Colony colony(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        t.await("2 citizens to move in", 4 * MINUTE, () -> c.colonists.size() >= 2);
        return c;
    }

    /** A hut at this level, its building pasted as the builder leaves it (main thread). */
    private static Hut built(Ctx t, Colony c, Hut.Type type, int dx, int dz, int level) {
        Hut h = t.place(c, type, dx, dz);
        h.level = level;
        var o = h.built();
        check(o != null, type + "'s building is in the data pack");
        o.paste();
        h.block.setType(type.block); // its hut block, whatever the blueprint has there
        return h;
    }

    /** Hires the first citizen, every skill at 99 for quick work (main thread). */
    private static <J extends Job> J hire(Colony c, Hut h) {
        @SuppressWarnings("unchecked") J j = (J) c.jobAt(h);
        Colonist w = c.colonists.getFirst();
        for (Skills.Skill s : Skills.Skill.values()) w.skills.shift(s, 98);
        c.hire(j, w);
        return j;
    }

    /** Every 10 s, the worker's status and the hut menu's lines, to the log. */
    private static void report(Ctx t, Colony c, Job j) {
        if (org.bukkit.Bukkit.getCurrentTick() % 200 >= 10) return;
        var w = c.worker(j);
        t.plugin.getLogger().info("[test] " + j.hut.type + ": " + (w == null ? "no worker" : w.status() + " at " + w.location().toVector()) + " note=" + j.note + " | "
                + j.info(c).stream().map(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()::serialize).toList());
    }

    private static int count(Inventory inv, Predicate<ItemStack> test) {
        return inv == null ? 0 : Arrays.stream(inv.getContents()).filter(i -> i != null && test.test(i)).mapToInt(ItemStack::getAmount).sum();
    }

    private static final Predicate<ItemStack> FISH = i -> switch (i.getType()) {
        case COD, SALMON, TROPICAL_FISH, PUFFERFISH -> true;
        default -> false;
    };

    /** The fisherman finds a pond (5 by 5, 2 deep) near its hut and catches fish in it with the rod from its chest. */
    public static void fisherman(Ctx t) {
        Colony c = colony(t);
        Job f = t.sync(() -> {
            for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) for (int dy = -2; dy <= -1; dy++)
                t.at(20 + dx, dy, dz).setType(Material.WATER);
            Hut h = t.place(c, Hut.Type.FISHERMAN, 10, 0);
            h.level = 1;
            Job j = hire(c, h);
            j.chest().addItem(new ItemStack(Material.FISHING_ROD));
            return j;
        });
        t.await("a fish caught", 5 * MINUTE, () -> count(f.bag(), FISH) + count(f.chest(), FISH) > 0);
    }

    /** The alchemist, taught the awkward potion, brews an order for 3 in its building's stands from water bottles, nether wart and blaze powder. */
    public static void alchemist(Ctx t) {
        Colony c = colony(t);
        ItemStack awkward = t.sync(() -> {
            Hut h = built(t, c, Hut.Type.ALCHEMIST, 0, 30, 1);
            Alchemist a = hire(c, h);
            BrewingRecipe r = (BrewingRecipe) a.teachable().stream().filter(x -> x instanceof BrewingRecipe b
                    && b.getResult().getItemMeta() instanceof org.bukkit.inventory.meta.PotionMeta m
                    && m.getBasePotionType() == org.bukkit.potion.PotionType.AWKWARD && b.getResult().getType() == Material.POTION).findFirst().orElseThrow();
            equal(null, a.teach(r), "taught the awkward potion");
            Inventory chest = a.chest();
            for (int i = 0; i < 3; i++) chest.addItem(Alchemist.waterBottle());
            chest.addItem(new ItemStack(Material.NETHER_WART), new ItemStack(Material.BLAZE_POWDER, 8));
            Hut box = t.place(c, Hut.Type.POST_BOX, 10, 0);
            ((PostBox) c.jobsAt(box).getFirst()).order(r.getResult(), 3, false);
            return r.getResult();
        });
        Job a = t.sync(() -> c.jobs.stream().filter(j -> j instanceof Alchemist).findFirst().orElseThrow());
        t.await("3 awkward potions brewed", 5 * MINUTE, () -> count(a.chest(), awkward::isSimilar) >= 3);
    }

    /** The enchanter with mana enough turns an ancient tome into an enchanted book from its hut level's table. */
    public static void enchanter(Ctx t) {
        Colony c = colony(t);
        Job e = t.sync(() -> {
            Hut h = t.place(c, Hut.Type.ENCHANTER, 10, 0);
            h.level = 5; // the quickest: 300 / 5 steps of a second
            Job j = hire(c, h);
            j.chest().addItem(Enchanter.ancientTome());
            return j;
        });
        Predicate<ItemStack> book = i -> i.getType() == Material.ENCHANTED_BOOK && !Enchanter.isAncientTome(i);
        t.await("an enchanted book", 5 * MINUTE, () -> count(e.bag(), book) + count(e.chest(), book) > 0);
        t.sync(() -> {
            ItemStack got = Arrays.stream(e.chest().getContents()).filter(i -> i != null && book.test(i)).findFirst()
                    .orElseGet(() -> Arrays.stream(e.bag().getContents()).filter(i -> i != null && book.test(i)).findFirst().orElseThrow());
            var stored = ((EnchantmentStorageMeta) got.getItemMeta()).getStoredEnchants();
            equal(1, stored.size(), "one enchantment on the book");
            var en = stored.entrySet().iterator().next();
            check(Enchanter.table(5).stream().anyMatch(x -> x.enchantment().equals(en.getKey()) && x.level() == en.getValue()),
                    "from the level 5 table: " + stored);
            equal(0, count(e.chest(), Enchanter::isAncientTome) + count(e.bag(), Enchanter::isAncientTome), "the tome used up");
        });
    }

    /** The beekeeper takes 3 honeycomb (the mod's getHoneycombsPerHarvest) with shears from its full linked hive, which is then empty. */
    public static void beekeeper(Ctx t) {
        Colony c = colony(t);
        Block hive = t.at(14, 0, 0);
        Job b = t.sync(() -> {
            hive.setType(Material.BEEHIVE);
            var data = (org.bukkit.block.data.type.Beehive) hive.getBlockData();
            data.setHoneyLevel(data.getMaximumHoneyLevel());
            hive.setBlockData(data);
            Hut h = t.place(c, Hut.Type.BEEKEEPER, 10, 0);
            h.level = 1;
            h.set(Settings.BREEDING, "false");
            Beekeeper j = hire(c, h);
            j.linked.add(hive);
            j.chest().addItem(new ItemStack(Material.SHEARS));
            return j;
        });
        t.await("honeycomb taken", 3 * MINUTE, () -> count(b.bag(), i -> i.getType() == Material.HONEYCOMB) + count(b.chest(), i -> i.getType() == Material.HONEYCOMB) >= 3);
        t.sync(() -> equal(0, ((org.bukkit.block.data.type.Beehive) hive.getBlockData()).getHoneyLevel(), "the hive emptied"));
    }

    /**
     * The composter fills its building's barrel with wheat from its chest; once fermented it brings compost to the chest.
     * It caught the worker stuck on a diagonal spot goBeside left it on, out of a straight-line reach of the barrel.
     */
    public static void composter(Ctx t) {
        Colony c = colony(t);
        Job k = t.sync(() -> {
            Hut h = built(t, c, Hut.Type.COMPOSTER, 0, 30, 1);
            Composter j = hire(c, h);
            j.list.add(Material.WHEAT);
            j.chest().addItem(new ItemStack(Material.WHEAT, 64));
            return j;
        });
        t.await("compost in the hut chest", 15 * MINUTE, () -> count(k.chest(), Compost::is) > 0, () -> report(t, c, k));
    }

    /**
     * Each hut's item lists, as its menu shows them once built: the right number at level 1, each taking one valid item and
     * refusing bedrock. The florist is at level 3, since at 1 and 2 it may leave no flowers out.
     */
    public static void itemLists(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        record Want(Hut.Type type, int level, Material... valid) {}
        Want[] wants = {
                new Want(Hut.Type.COMPOSTER, 1, Material.APPLE),
                new Want(Hut.Type.COOK, 1, Material.COAL, Material.BREAD),
                new Want(Hut.Type.SMELTERY, 1, Material.COAL, Material.RAW_IRON),
                new Want(Hut.Type.STONE_SMELTERY, 1, Material.COAL),
                new Want(Hut.Type.SAWMILL, 1),
                new Want(Hut.Type.LUMBERJACK, 1, Material.OAK_SAPLING),
                new Want(Hut.Type.BEEKEEPER, 1, Material.DANDELION),
                new Want(Hut.Type.FLORIST, 3, Material.POPPY),
                new Want(Hut.Type.NETHER_WORKER, 1, Material.BREAD)};
        t.sync(() -> {
            int dz = 0;
            for (Want want : wants) {
                Hut h = t.place(c, want.type(), 0, dz += 12);
                Job j = c.jobAt(h);
                h.level = want.level();
                var lists = j.lists();
                equal(want.valid().length, lists.size(), want.type() + "'s lists at level " + want.level());
                for (int i = 0; i < lists.size(); i++) {
                    Job.ItemList l = lists.get(i);
                    check(l.fits().test(new ItemStack(want.valid()[i])), want.type() + "'s " + l.title() + " takes " + want.valid()[i]);
                    check(!l.fits().test(new ItemStack(Material.BEDROCK)), want.type() + "'s " + l.title() + " refuses bedrock");
                }
            }
            return null;
        });
    }

    /** The concrete mixer makes 8 powder from 4 sand, 4 gravel and a dye (the mod's crafterrecipes/concretemixer), for a postbox order. */
    public static void concreteMixer(Ctx t) {
        Colony c = colony(t);
        Job m = t.sync(() -> {
            Hut h = t.place(c, Hut.Type.CONCRETE_MIXER, 10, 0);
            h.level = 1;
            Job j = hire(c, h);
            j.chest().addItem(new ItemStack(Material.SAND, 4), new ItemStack(Material.GRAVEL, 4), new ItemStack(Material.WHITE_DYE));
            Hut box = t.place(c, Hut.Type.POST_BOX, -10, 0);
            ((PostBox) c.jobsAt(box).getFirst()).order(new ItemStack(Material.WHITE_CONCRETE_POWDER), 8, false);
            return j;
        });
        t.await("8 white concrete powder", 3 * MINUTE, () -> count(m.chest(), i -> i.getType() == Material.WHITE_CONCRETE_POWDER) >= 8);
    }

    /** The crusher's daily mode: gravel from cobblestone, 2 into 1 (the mod's crusher recipes), up to its daily limit. */
    public static void crusher(Ctx t) {
        Colony c = colony(t);
        Job k = t.sync(() -> {
            Hut h = t.place(c, Hut.Type.CRUSHER, 10, 0);
            h.level = 1;
            h.set(Settings.CRUSHER_MODE, Material.GRAVEL.name());
            h.set(Settings.DAILY_LIMIT, "2");
            Job j = hire(c, h);
            j.chest().addItem(new ItemStack(Material.COBBLESTONE, 6));
            return j;
        });
        t.await("2 gravel crushed", 3 * MINUTE, () -> count(k.chest(), i -> i.getType() == Material.GRAVEL) >= 2);
        t.ticks(10 * 20); // time for a third, which the limit forbids
        t.sync(() -> {
            equal(2, count(k.chest(), i -> i.getType() == Material.GRAVEL), "the day's 2 gravel, no more");
            equal(2, count(k.chest(), i -> i.getType() == Material.COBBLESTONE), "2 cobblestone each");
        });
    }

    /**
     * The florist cuts the flower on its building's composted dirt with its shears, and puts compost on each spot. Ours
     * places the flower: one grows with a chance of 0.2% less 0.01% a hut level a second (the mod's), too slow to wait for.
     */
    public static void florist(Ctx t) {
        Colony c = colony(t);
        int[] spots = new int[1];
        Job f = t.sync(() -> {
            Hut h = built(t, c, Hut.Type.FLORIST, 0, 30, 1);
            Job j = hire(c, h);
            var dirt = h.workSpots("compost");
            check(!dirt.isEmpty(), "its building has composted dirt");
            spots[0] = dirt.size();
            dirt.getFirst().getRelative(org.bukkit.block.BlockFace.UP).setType(Material.POPPY);
            j.chest().addItem(new ItemStack(Material.SHEARS), Compost.item(16));
            return j;
        });
        Predicate<ItemStack> poppy = i -> i.getType() == Material.POPPY;
        t.await("the poppy cut and every spot composted", 5 * MINUTE, () -> count(f.bag(), poppy) + count(f.chest(), poppy) > 0
                && count(f.bag(), Compost::is) + count(f.chest(), Compost::is) <= 16 - spots[0], () -> report(t, c, f));
    }

    /** The healer brings a sick citizen in its hospital the cure items from its chest; the patient then gets well. */
    public static void healer(Ctx t) {
        Colony c = colony(t);
        Colonist patient = t.sync(() -> { // influenza: cured by a carrot and a potato (the plugin's data pack)
            Hut h = built(t, c, Hut.Type.HOSPITAL, 0, 30, 1);
            Job j = hire(c, h);
            Colonist p = c.colonists.get(1);
            p.disease = Disease.byId("minecolonies:influenza");
            check(p.disease != null, "influenza is known");
            for (Material m : p.disease.cures) j.chest().addItem(new ItemStack(m, 4));
            return p;
        });
        t.await("the patient cured", 6 * MINUTE, () -> patient.disease == null);
        t.sync(() -> {
            Job j = c.jobs.stream().filter(x -> x instanceof Healer).findFirst().orElseThrow();
            check(count(j.chest(), i -> i.getType() == Material.CARROT) < 4, "with the carrot from the hospital chest");
        });
    }

    /** The teacher teaches a child sitting in class: its intelligence grows. */
    public static void teacher(Ctx t) {
        Colony c = colony(t);
        Colonist child = t.sync(() -> {
            Colonist k = c.colonists.get(1);
            k.child = true;
            k.skills.shift(Skills.Skill.INTELLIGENCE, -98); // under the homeless cap of 10, so it can learn
            Hut h = built(t, c, Hut.Type.SCHOOL, 0, 30, 1);
            Job j = hire(c, h);
            j.chest().addItem(new ItemStack(Material.PAPER, 16));
            h.block.getWorld().setTime(1000); // class is by day: the wait for citizens can run into the night
            return k;
        });
        int before = t.sync(() -> child.skills.level(Skills.Skill.INTELLIGENCE));
        double progress = t.sync(() -> child.skills.progress(Skills.Skill.INTELLIGENCE));
        t.await("the child to learn", 6 * MINUTE, () -> child.skills.level(Skills.Skill.INTELLIGENCE) > before
                || child.skills.progress(Skills.Skill.INTELLIGENCE) > progress);
    }
}
