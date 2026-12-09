package dev.minecp.citizen;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.crafting.BrewingRecipe;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.craftbukkit.CraftServer;
import org.bukkit.craftbukkit.entity.CraftLivingEntity;
import org.bukkit.craftbukkit.entity.CraftMob;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.craftbukkit.util.CraftNamespacedKey;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.inventory.ItemStack;

/**
 * Server internals (Mojang names via paperweight-userdev), for what the API can't do. The only other use is
 * {@code dev.minecp.ChestNames#send} (a block entity update with just a chest's name). Raids use keepActive, druids hurtByMobWithin, the warehouse sort creativeOrder, the Alchemist brewsFrom, the Smeltery drops, the Builder reshape. Re-check all against each new
 * Minecraft/Paper release.
 */
public final class Nms {
    private Nms() {}

    /** Whether a living attacker hurt {@code e} in the last {@code ticks} ticks (vanilla's lastHurtByMobTimestamp, which the API doesn't show). */
    public static boolean hurtByMobWithin(LivingEntity e, int ticks) {
        var h = ((CraftLivingEntity) e).getHandle();
        int at = h.getLastHurtByMobTimestamp();
        return at != 0 && h.tickCount > at && h.tickCount - at < ticks;
    }

    /**
     * Keeps a mob's AI running for the next {@code ticks} ticks even with no player within Spigot's entity activation
     * range (32 blocks for monsters), past which it would think only 1 tick in 20. The API has no switch for this.
     */
    public static void keepActive(Mob m, int ticks) {
        ((CraftMob) m).getHandle().activatedTick = Math.max(((CraftMob) m).getHandle().activatedTick, Bukkit.getCurrentTick() + ticks);
    }

    /**
     * Vanilla's shape of a block from its neighbours as they are now (fence, pane and bar connections, wall heights,
     * stair corners, snowy grass), set without updating anything else. Builders place with physics off, so this is how
     * what they place, and what stands next to it, look right.
     */
    public static void reshape(Block b) {
        var level = ((org.bukkit.craftbukkit.CraftWorld) b.getWorld()).getHandle();
        BlockPos pos = new BlockPos(b.getX(), b.getY(), b.getZ());
        var state = level.getBlockState(pos);
        var shaped = net.minecraft.world.level.block.Block.updateFromNeighbourShapes(state, level, pos);
        if (shaped != state) level.setBlock(pos, shaped, net.minecraft.world.level.block.Block.UPDATE_CLIENTS | net.minecraft.world.level.block.Block.UPDATE_KNOWN_SHAPE);
    }

    /** Vanilla sleep: the client lays the body out along the bed only if it knows the bed. Marks the bed occupied. */
    static void sleep(LivingEntity e, Block head) {
        ((CraftLivingEntity) e).getHandle().startSleeping(new BlockPos(head.getX(), head.getY(), head.getZ()));
    }

    /**
     * Steers the mob toward a point for the next tick, without vanilla's path search. Call every tick.
     * setWait first: MoveControl ignores new targets while it thinks it is mid-jump, which on a ladder is forever.
     */
    static void drive(Mob m, double x, double y, double z, double speed) {
        var move = ((CraftMob) m).getHandle().getMoveControl();
        move.setWait();
        move.setWantedPosition(x, y, z, speed);
    }

    /** Stops steering: no forward push and no jump (MoveControl jumps a mob standing in a ladder block). */
    static void halt(Mob m) {
        ((CraftMob) m).getHandle().getMoveControl().setWait();
    }

    /** Jumps this tick (on a ladder: climbs). The API's setJumping is overwritten by the jump control each tick. */
    static void jump(Mob m) {
        ((CraftMob) m).getHandle().getJumpControl().jump();
    }

    /** What a block of this kind drops to {@code tool}, with no block there (the API needs one placed). */
    public static java.util.List<ItemStack> drops(org.bukkit.Material block, Block at, ItemStack tool) {
        return net.minecraft.world.level.block.Block.getDrops(org.bukkit.craftbukkit.util.CraftMagicNumbers.getBlock(block).defaultBlockState(),
                ((org.bukkit.craftbukkit.CraftWorld) at.getWorld()).getHandle(), new BlockPos(at.getX(), at.getY(), at.getZ()), null, null,
                CraftItemStack.asNMSCopy(tool)).stream().map(CraftItemStack::asBukkitCopy).toList();
    }

    /** The damage {@code weapon}'s enchantments add against {@code target}, hit by {@code attacker} (vanilla's EnchantmentHelper.modifyDamage). */
    public static float enchantDamage(ItemStack weapon, LivingEntity attacker, LivingEntity target) {
        var level = ((org.bukkit.craftbukkit.CraftWorld) target.getWorld()).getHandle();
        var source = level.damageSources().mobAttack(((CraftLivingEntity) attacker).getHandle());
        return net.minecraft.world.item.enchantment.EnchantmentHelper.modifyDamage(level, CraftItemStack.asNMSCopy(weapon), ((CraftLivingEntity) target).getHandle(), source, 0);
    }

    /** Whether a brewing recipe takes this bottle: the API's recipe leaves out which potion its input holds. */
    public static boolean brewsFrom(NamespacedKey recipe, ItemStack bottle) {
        var manager = ((CraftServer) Bukkit.getServer()).getServer().getRecipeManager();
        return manager.byKey(CraftNamespacedKey.toResourceKey(Registries.RECIPE, recipe))
                .map(h -> h.value() instanceof BrewingRecipe r && r.getInput().test(CraftItemStack.asNMSCopy(bottle))).orElse(false);
    }

    /** Ends vanilla sleep and frees the bed. */
    static void wake(LivingEntity e) {
        ((CraftLivingEntity) e).getHandle().stopSleeping();
    }

    private static java.util.Map<org.bukkit.Material, Integer> tabs; // built once: the creative tabs don't change while the server runs

    /**
     * Where an item comes in the creative menu, for the warehouse's sort (the mod's creative tab key, then its item id):
     * its first category tab's place times 100000 plus its item registry id; items in no tab after all of those. The
     * API's creative category is a placeholder on servers (always building blocks), so vanilla's tabs are read here.
     */
    public static int creativeOrder(org.bukkit.Material m) {
        if (tabs == null) {
            var server = net.minecraft.server.MinecraftServer.getServer();
            net.minecraft.world.item.CreativeModeTabs.tryRebuildTabContents(server.getWorldData().enabledFeatures(), false, server.registryAccess());
            java.util.Map<org.bukkit.Material, Integer> found = new java.util.EnumMap<>(org.bukkit.Material.class);
            int t = 0;
            for (var tab : net.minecraft.world.item.CreativeModeTabs.tabs()) {
                if (tab.getType() != net.minecraft.world.item.CreativeModeTab.Type.CATEGORY) continue;
                for (var item : tab.getDisplayItems()) found.putIfAbsent(org.bukkit.craftbukkit.inventory.CraftItemType.minecraftToBukkit(item.getItem()), t);
                t++;
            }
            tabs = found;
        }
        var item = org.bukkit.craftbukkit.inventory.CraftItemType.bukkitToMinecraft(m);
        return tabs.getOrDefault(m, Integer.MAX_VALUE / 100000 - 1) * 100000 + net.minecraft.core.registries.BuiltInRegistries.ITEM.getId(item);
    }
}
