package dev.minecp.build;

import dev.minecp.Items;
import dev.minecp.MineCP;
import dev.minecp.citizen.Chat;
import dev.minecp.colony.Action;
import dev.minecp.colony.Colony;
import dev.minecp.job.Builder;
import com.destroystokyo.paper.event.inventory.PrepareResultEvent;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.UseCooldown;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Event;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.AnvilInventory;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.GrindstoneInventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The mod's Builder's Assistant Hammers (ItemAssistantHammer): a player holding one places the next blueprint blocks of
 * a build a builder has started, from their own inventory, one block a use. Ours: a tagged stick stands in for the
 * mod's item, as for the Build Tool. Holding one shows the build's ghosts, as the Build Goggles do (Goggles).
 */
public final class Hammers implements Listener {
    /** The mod's three: reach and durability (ModItemsInitializer). */
    public enum Tier {
        GOLD("Golden", 1, 200), IRON("Iron", 2, 400), DIAMOND("Diamond", 3, 1000);

        final String title;
        final int reach, durability;

        Tier(String title, int reach, int durability) {
            this.title = title;
            this.reach = reach;
            this.durability = durability;
        }
    }

    private static final NamespacedKey KEY = new NamespacedKey(MineCP.NAMESPACE, "assistant_hammer");
    private static final int COOLDOWN = 5;    // ticks between uses (the mod's addCooldown)
    private static final int LOOK = 3;        // used in the air: the block 3 ahead of the eyes (the mod's look angle multiplied by 3)
    private static final int AROUND = 2;      // the build's box, grown by 2 (the mod's inflate(2))
    private static final int THANKS = 20;     // 1 in 20 placements, the builder thanks the player (the mod's)
    private static final int CLANG = 5;       // 1 in 5 placements, the hammer clangs (the mod's)
    private static final int PARTICLES = 50;  // the mod's, around the placed block

    /** What a use came to (the mod's BuildAttemptResult). */
    private enum Outcome { PLACED, NO_ITEMS, NOTHING_TO_BUILD }

    private final MineCP plugin;

    public Hammers(MineCP plugin) {
        this.plugin = plugin;
    }

    public static ItemStack item(Tier t) {
        ItemStack item = new ItemStack(Material.STICK);
        item.editMeta(m -> {
            m.itemName(Component.text(t.title + " Builder's Assistant Hammer", NamedTextColor.GOLD));
            m.lore(List.of(Component.text("Reach: " + t.reach, NamedTextColor.BLUE).decoration(TextDecoration.ITALIC, false),
                    Component.text("Places materials for a builder", NamedTextColor.GRAY),
                    Component.text("in its started build", NamedTextColor.GRAY)));
            m.getPersistentDataContainer().set(KEY, PersistentDataType.STRING, t.name());
        });
        item.setData(DataComponentTypes.MAX_STACK_SIZE, 1);
        item.setData(DataComponentTypes.MAX_DAMAGE, t.durability);
        item.setData(DataComponentTypes.DAMAGE, 0);
        item.setData(DataComponentTypes.USE_COOLDOWN, UseCooldown.useCooldown(COOLDOWN / 20f).cooldownGroup(KEY).build()); // not every stick's
        Items.model(item, "assistanthammer_" + t.name().toLowerCase());
        return item;
    }

    /** The hammer's tier, or null if {@code item} isn't one. */
    static Tier tier(ItemStack item) {
        String t = item == null ? null : item.getPersistentDataContainer().get(KEY, PersistentDataType.STRING);
        if (t == null) return null;
        try {
            return Tier.valueOf(t);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    @EventHandler
    public void onUse(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || !e.getAction().isRightClick()) return;
        ItemStack hammer = e.getPlayer().getInventory().getItemInMainHand();
        Tier t = tier(hammer);
        if (t == null) return;
        e.setUseItemInHand(Event.Result.DENY);
        e.setUseInteractedBlock(Event.Result.DENY); // ours: a chest clicked isn't opened, the hammer works next to it
        Player p = e.getPlayer();
        if (p.hasCooldown(hammer)) return;
        Block target = e.getClickedBlock() != null ? e.getClickedBlock().getRelative(e.getBlockFace())
                : p.getEyeLocation().add(p.getLocation().getDirection().multiply(LOOK)).getBlock();
        use(p, hammer, t, target);
    }

    /** The mod's useOnBlock and placeBlock, on the server only (ours has no client half). */
    private void use(Player p, ItemStack hammer, Tier t, Block target) {
        Colony c = plugin.claims.colonyAt(target.getLocation()); // the colony whose land it is
        if (c == null || !c.permissions.has(p, Action.PLACE_BLOCKS)) return; // the mod says nothing
        for (Builder b : c.builders()) {
            BuildOrder o = b.order;
            if (o == null || !o.around(target, AROUND)) continue;
            BuildOrder.Step next = o.next(b.protect);
            if (next != null && next.isClear()) { // the mod's CLEAR stages
                tell(p, "You need to wait until the builder finishes clearing the area");
                return;
            }
            p.setCooldown(hammer, COOLDOWN);
            if (place(p, hammer, t, c, b, target) == Outcome.NO_ITEMS) tell(p, "No fitting items in your inventory");
            return;
        }
        tell(p, "You are too far from the building site or your builder needs to start working on it yet");
    }

    /**
     * The mod's tryBuildingBlockNearby: from {@code target} out to the reach, the first spot where the build wants a
     * block that isn't there, the world has air or a liquid, and the player carries its one item.
     */
    private static Outcome place(Player p, ItemStack hammer, Tier t, Colony c, Builder b, Block target) {
        boolean creative = p.getGameMode() == GameMode.CREATIVE, some = false;
        for (int r = 0; r <= t.reach; r++)
            for (int x = -r; x <= r; x++)
                for (int y = -r; y <= r; y++)
                    for (int z = -r; z <= r; z++) {
                        if (x * x + y * y + z * z > r * r) continue;
                        Block at = target.getRelative(x, y, z);
                        BuildOrder.Step s = b.order.at(at);
                        if (s == null || s.isClear() || b.protect.test(at) || at.getType() == s.data().getMaterial()
                                || !at.isEmpty() && !at.isLiquid()) continue;
                        ItemStack need = s.item(); // the mod: exactly one item; free halves come with the half that pays
                        if (need == null) continue;
                        some = true;
                        if (!creative && !p.getInventory().containsAtLeast(need, 1)) continue;
                        b.assisted(s);
                        if (!creative) {
                            p.getInventory().removeItem(need.asOne());
                            ItemStack back = Builder.emptied(need); // ours: as the builder's, the empty bucket comes back
                            if (back != null) give(p, back);
                            p.getInventory().setItemInMainHand(hammer.damage(1, p));
                        }
                        feedback(p, at, s);
                        var rnd = ThreadLocalRandom.current();
                        if (rnd.nextInt(THANKS) == 0) {
                            var worker = c.worker(b);
                            if (worker != null) worker.chat.notice("Thanks a lot for helping me building!", Chat.Priority.CHITCHAT);
                        }
                        return Outcome.PLACED;
                    }
        return some ? Outcome.NO_ITEMS : Outcome.NOTHING_TO_BUILD;
    }

    /** Particles, the block's place sound, and now and then the hammer's clang (the mod's). */
    private static void feedback(Player p, Block at, BuildOrder.Step s) {
        var rnd = ThreadLocalRandom.current();
        var w = at.getWorld();
        var centre = at.getLocation().toCenterLocation();
        w.spawnParticle(Particle.BLOCK, centre, PARTICLES, 0.4, 0.4, 0.4, s.data());
        if (rnd.nextInt(CLANG) == 0) // only its user hears it, as the mod's (played on the client)
            p.playSound(centre, Sound.BLOCK_CHAIN_HIT, SoundCategory.BLOCKS, (0.75f + rnd.nextFloat(0.5f)) * 2, 0.9f + rnd.nextFloat(0.2f));
        var sounds = s.data().getSoundGroup();
        w.playSound(centre, sounds.getPlaceSound(), SoundCategory.BLOCKS, sounds.getVolume() * (0.75f + rnd.nextFloat(0.5f)) * 2,
                sounds.getPitch() * (0.9f + rnd.nextFloat(0.2f)));
    }

    /** Into the player's inventory, or dropped at their feet when it is full. */
    private static void give(Player p, ItemStack item) {
        for (ItemStack over : p.getInventory().addItem(item).values()) p.getWorld().dropItem(p.getLocation(), over);
    }

    private static void tell(Player p, String text) {
        p.sendActionBar(Component.text(text, NamedTextColor.RED));
    }

    /** Hammers aren't combined or repaired: an anvil or grindstone would merge tiers into one. */
    @EventHandler
    public void onPrepare(PrepareResultEvent e) {
        if (!(e.getInventory() instanceof AnvilInventory) && !(e.getInventory() instanceof GrindstoneInventory)) return;
        ItemStack a = e.getInventory().getItem(0), b = e.getInventory().getItem(1);
        if ((tier(a) != null || tier(b) != null) && a != null && !a.isEmpty() && b != null && !b.isEmpty()) e.setResult(null);
    }
}
