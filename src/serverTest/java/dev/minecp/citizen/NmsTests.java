package dev.minecp.citizen;

import dev.minecp.Ctx;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.MultipleFacing;
import org.bukkit.block.data.type.Bed;
import org.bukkit.entity.Husk;
import org.bukkit.entity.Villager;
import org.bukkit.inventory.BrewingRecipe;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionType;

import static dev.minecp.Ctx.check;

/** Every server-internals call in {@link Nms}: the first thing a Minecraft update breaks. */
public final class NmsTests {
    private NmsTests() {}

    public static void drops(Ctx t) {
        t.sync(() -> {
            var drops = Nms.drops(Material.IRON_ORE, t.at(0, 0, 0), new ItemStack(Material.IRON_PICKAXE));
            check(drops.stream().anyMatch(i -> i.getType() == Material.RAW_IRON), "iron ore with an iron pickaxe drops raw iron, got " + drops);
            var silk = new ItemStack(Material.IRON_PICKAXE);
            silk.addEnchantment(org.bukkit.enchantments.Enchantment.SILK_TOUCH, 1);
            check(Nms.drops(Material.IRON_ORE, t.at(0, 0, 0), silk).stream().anyMatch(i -> i.getType() == Material.IRON_ORE), "with silk touch it drops itself");
        });
    }

    public static void reshape(Ctx t) {
        t.sync(() -> {
            Block a = t.at(0, 0, 0), b = t.at(1, 0, 0);
            a.setType(Material.OAK_FENCE, false);
            b.setType(Material.OAK_FENCE, false);
            check(!((MultipleFacing) a.getBlockData()).hasFace(BlockFace.EAST), "placed without physics, the fences don't join yet");
            Nms.reshape(a);
            check(((MultipleFacing) a.getBlockData()).hasFace(BlockFace.EAST), "after reshape the fence joins its neighbour");
        });
    }

    public static void brewsFrom(Ctx t) {
        t.sync(() -> {
            ItemStack awkward = new ItemStack(Material.POTION), water = new ItemStack(Material.POTION);
            awkward.editMeta(PotionMeta.class, m -> m.setBasePotionType(PotionType.AWKWARD));
            water.editMeta(PotionMeta.class, m -> m.setBasePotionType(PotionType.WATER));
            int recipes = 0, fromAwkward = 0;
            for (var it = org.bukkit.Bukkit.recipeIterator(); it.hasNext(); ) {
                if (!(it.next() instanceof BrewingRecipe r)) continue;
                recipes++;
                NamespacedKey key = r.getKey();
                if (Nms.brewsFrom(key, awkward)) fromAwkward++;
            }
            check(recipes > 0, "the server has brewing recipes");
            check(fromAwkward > 0, "some brewing recipe starts from an awkward potion");
            check(!Nms.brewsFrom(NamespacedKey.minecraft("no_such_recipe"), water), "an unknown recipe brews from nothing");
        });
    }

    public static void drive(Ctx t) {
        Husk mob = t.sync(() -> t.spawned(t.world.spawn(t.origin, Husk.class, h -> h.setPersistent(true))));
        double start = t.sync(() -> mob.getLocation().getX());
        for (int i = 0; i < 100; i++) {
            t.sync(() -> {
                Nms.keepActive(mob, 20); // with nobody near, Spigot would think for it only 1 tick in 20, as for the citizens' legs
                Nms.drive(mob, t.origin.getX() + 10, t.origin.getY(), t.origin.getZ(), 1.0);
            });
            t.ticks(1);
        }
        double moved = t.sync(() -> mob.getLocation().getX()) - start;
        check(moved > 3, "driven toward a point 10 blocks east, the mob moved " + moved);
        t.sync(() -> Nms.halt(mob));
        t.sync(() -> Nms.jump(mob));
        t.ticks(2);
        check(t.sync(() -> mob.getLocation().getY() > t.origin.getY() + 0.1 || mob.getVelocity().getY() > 0), "jump lifts the mob");
        t.sync(() -> {
            Nms.keepActive(mob, 100);
            check(!Nms.hurtByMobWithin(mob, 100), "nothing hurt the mob");
        });
    }

    public static void sleep(Ctx t) {
        Block foot = t.at(0, 0, 0), head = t.at(0, 0, -1);
        Villager v = t.sync(() -> {
            Bed footData = (Bed) Material.RED_BED.createBlockData(), headData = (Bed) Material.RED_BED.createBlockData();
            footData.setFacing(BlockFace.NORTH);
            headData.setFacing(BlockFace.NORTH);
            headData.setPart(Bed.Part.HEAD);
            foot.setBlockData(footData, false);
            head.setBlockData(headData, false);
            return t.spawned(t.world.spawn(t.origin, Villager.class, x -> x.setAware(false))); // its own brain would wake it by day
        });
        t.sync(() -> Nms.sleep(v, head));
        t.ticks(2);
        t.sync(() -> {
            check(v.isSleeping(), "the villager lies in the bed");
            check(((Bed) head.getBlockData()).isOccupied(), "the bed is marked occupied");
            Nms.wake(v);
        });
        t.ticks(2);
        t.sync(() -> {
            check(!v.isSleeping(), "the villager got up");
            check(!((Bed) head.getBlockData()).isOccupied(), "the bed is free again");
        });
    }
}
