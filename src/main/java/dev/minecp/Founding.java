package dev.minecp;

import dev.minecp.colony.Claims;
import dev.minecp.colony.Colony;
import dev.minecp.colony.Hut;
import dev.minecp.menu.Dialogs;

import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.block.structure.StructureRotation;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;

import java.util.List;

/**
 * Founding a colony (the mod's BlockHutTownHall, GetColonyInfoMessage, the Settlement Covenant window and
 * CreateColonyMessage), the mod's rules unless noted: a Town Hall placed outside every colony is just its block until
 * right-clicked. Then: a player who owns a colony already may delete or abandon it first (the mod's delete/abandon
 * window); too close to another colony, or to or from the world spawn, it says so; else the covenant, with the colony's
 * name to fill in, founds it there. Sneak + right-click rings the bell, as the hut blocks' own use. Broken before, it
 * drops as a Town Hall (keeping a picked-up one's level).
 */
final class Founding implements Listener {
    /** On a Town Hall bell not founded yet: "style;rotation;mirror;blueprint;level" from its placing (rotation empty: from the block). */
    private static final NamespacedKey PENDING = new NamespacedKey(MineCP.NAMESPACE, "town_hall");
    static final int RANGE = 15;           // the mod's DEFAULT_RANGE: the player must be this close to found it
    static final int NAME_LENGTH = 32;     // the covenant's name field (the mod's maxlength)
    static final int CLOSE = 1000;         // the mod's: the covenant names a neighbouring colony closer than this, in blocks

    private final MineCP plugin;

    Founding(MineCP plugin) {
        this.plugin = plugin;
    }

    /** What a placed Town Hall keeps until it founds a colony. */
    record Placed(String style, StructureRotation rotation, boolean mirror, String blueprint, int level) {}

    /** Marks a Town Hall just placed outside every colony. */
    void pending(Block at, Placed what) {
        if (!(at.getState(false) instanceof TileState t)) return;
        t.getPersistentDataContainer().set(PENDING, PersistentDataType.STRING, String.join(";", what.style,
                what.rotation == null ? "" : what.rotation.name(), String.valueOf(what.mirror), what.blueprint == null ? "" : what.blueprint,
                String.valueOf(what.level)));
    }

    /** The placing of a Town Hall not founded yet, or null if this block isn't one. */
    static Placed pendingAt(Block at) {
        if (at.getType() != Hut.Type.TOWN_HALL.block || !(at.getState(false) instanceof TileState t)) return null;
        String v = t.getPersistentDataContainer().get(PENDING, PersistentDataType.STRING);
        if (v == null) return null;
        String[] p = v.split(";", -1);
        if (p.length != 5) return null;
        try {
            return new Placed(p[0], p[1].isEmpty() ? null : StructureRotation.valueOf(p[1]), Boolean.parseBoolean(p[2]),
                    p[3].isEmpty() ? null : p[3], Integer.parseInt(p[4]));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND || e.getPlayer().isSneaking()) return;
        if (plugin.items.isBuildTool(e.getItem()) || plugin.items.supplyKind(e.getItem()) != null) return; // Placement's
        Block b = e.getClickedBlock();
        if (pendingAt(b) == null || plugin.colonyAt(b) != null) return;
        e.setCancelled(true);
        open(e.getPlayer(), b);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Placed placed = pendingAt(e.getBlock());
        if (placed == null || plugin.colonyAt(e.getBlock()) != null) return;
        e.setDropItems(false);
        if (e.getPlayer().getGameMode() != org.bukkit.GameMode.CREATIVE)
            e.getBlock().getWorld().dropItemNaturally(e.getBlock().getLocation().toCenterLocation(), plugin.items.hutItem(Hut.Type.TOWN_HALL, placed.level));
    }

    /** What right-clicking it shows (the mod's GetColonyInfoMessage). */
    private void open(Player p, Block at) {
        if (!near(p, at)) return;
        Colony own = plugin.colonyOf(p);
        if (own != null) { deleteOrAbandon(p, at, own); return; }
        if (plugin.saves.ownsUnloaded(p.getUniqueId())) {
            p.sendMessage(Component.text(UNLOADED, NamedTextColor.RED));
            return;
        }
        String problem = plugin.claims.foundingProblem(at, plugin.allColonies());
        if (problem != null) { cantFound(p, at, problem); return; }
        covenant(p, at);
    }

    private static boolean near(Player p, Block at) {
        return p.getWorld() == at.getWorld() && p.getLocation().distanceSquared(at.getLocation().toCenterLocation()) <= RANGE * RANGE;
    }

    /** Still a Town Hall to found, and the player beside it. */
    private static final String UNLOADED = "Your colony's save couldn't be loaded; ask an admin to check the server log.";

    private boolean stillThere(Player p, Block at) {
        return pendingAt(at) != null && plugin.colonyAt(at) == null && near(p, at);
    }

    /** The mod's Settlement Covenant: the colony's name, then founding it. Our own words. */
    private void covenant(Player p, Block at) {
        long year = Math.max(13, at.getWorld().getGameTime() / 20 / 60 / 100); // the mod's year count
        Colony next = null;
        double best = Double.MAX_VALUE;
        for (Colony c : plugin.allColonies())
            if (c.world() == at.getWorld() && c.center.getLocation().distance(at.getLocation()) < best) { best = c.center.getLocation().distance(at.getLocation()); next = c; }
        int away = next == null ? Integer.MAX_VALUE : (int) best - (Claims.initialSize << 4); // the mod's: from the edge of its first claims
        List<io.papermc.paper.registry.data.dialog.body.DialogBody> body = List.of(
                Dialogs.text(Component.text("In the year " + year + ", we lay the first stone of a new settlement, to be known as:")),
                Dialogs.text(Component.text("We will look after this land and everyone who lives on it.")),
                Dialogs.text(Component.text(away < CLOSE ? "We will keep good terms with our neighbours of " + next.name + ", " + Math.max(0, away) + " blocks away."
                        : "We will keep good terms with whatever neighbours come.")),
                Dialogs.text(Component.text("Founding claims the land around this Town Hall. The first citizens move in over the next few minutes.", NamedTextColor.GRAY)));
        List<DialogInput> inputs = List.of(DialogInput.text("name", Component.text("Colony name"))
                .initial(p.getName() + "'s Colony").maxLength(NAME_LENGTH).width(250).build());
        List<ActionButton> buttons = List.of(Dialogs.button(plugin, "Found the colony", 150, p, () -> stillThere(p, at), (player, view) -> {
            String name = view.getText("name") == null ? "" : view.getText("name").trim();
            if (name.isEmpty()) name = player.getName() + "'s Colony";
            found(player, at, name.length() > NAME_LENGTH ? name.substring(0, NAME_LENGTH) : name);
        }));
        Dialogs.show(p, "Settlement Covenant", body, inputs, buttons, 1);
    }

    /** The mod's CreateColonyMessage: every rule checked again, then the colony. */
    private void found(Player p, Block at, String name) {
        Placed placed = pendingAt(at);
        String problem = plugin.colonyOf(p) != null ? "You already have a colony."
                : plugin.saves.ownsUnloaded(p.getUniqueId()) ? UNLOADED
                : plugin.claims.foundingProblem(at, plugin.allColonies());
        if (placed == null) return;
        if (problem != null) { p.sendMessage(Component.text(problem, NamedTextColor.RED)); return; }
        if (at.getState(false) instanceof TileState t) { t.getPersistentDataContainer().remove(PENDING); t.update(); }
        plugin.found(p, name, at, placed);
    }

    /** The mod's warning window: why it can't be founded here, and taking the Town Hall back. */
    private void cantFound(Player p, Block at, String problem) {
        Dialogs.show(p, "Can't found a colony here", List.of(Dialogs.text(Component.text(problem, NamedTextColor.RED))), List.of(),
                List.of(pickUpButton(p, at)), 1);
    }

    private ActionButton pickUpButton(Player p, Block at) {
        return Dialogs.button(plugin, "Pick up the Town Hall", 150, p, () -> stillThere(p, at), (player, view) -> {
            Placed placed = pendingAt(at);
            if (!player.getInventory().addItem(plugin.items.hutItem(Hut.Type.TOWN_HALL, placed.level)).isEmpty()) {
                player.sendMessage(Component.text("Your inventory is full.", NamedTextColor.RED));
                return;
            }
            at.setType(Material.AIR);
        });
    }

    /** The mod's delete/abandon window, for a player who owns a colony already. */
    private void deleteOrAbandon(Player p, Block at, Colony own) {
        Block c = own.center;
        List<ActionButton> buttons = List.of(
                Dialogs.button(plugin, "Delete " + own.name, 150, p, () -> stillThere(p, at) && plugin.colonyOf(p) == own, (player, view) -> confirm(player, at, own, true)),
                Dialogs.button(plugin, "Abandon " + own.name, 150, p, () -> stillThere(p, at) && plugin.colonyOf(p) == own, (player, view) -> confirm(player, at, own, false)),
                pickUpButton(p, at));
        Dialogs.show(p, "You already lead a colony", List.of(Dialogs.text(Component.text("You lead " + own.name + " at " + c.getX() + " " + c.getY() + " " + c.getZ()
                + ". To found another here, either:")),
                Dialogs.text(Component.text("Delete it: its citizens are gone for good, and its buildings stand empty.")),
                Dialogs.text(Component.text("Abandon it: it goes on without an owner, and you stay on as one of its officers."))), List.of(), buttons, 1);
    }

    private void confirm(Player p, Block at, Colony own, boolean delete) {
        String what = delete ? "Delete " + own.name + "? Its citizens are gone for good. This can't be undone."
                : "Abandon " + own.name + "? It will have no owner, and you can't take it back yourself. This can't be undone.";
        Dialogs.show(p, delete ? "Delete colony" : "Abandon colony", List.of(Dialogs.text(Component.text(what, NamedTextColor.RED))), List.of(),
                List.of(Dialogs.button(plugin, delete ? "Delete it" : "Abandon it", 150, p, () -> plugin.colonyOf(p) == own, (player, view) -> {
                    if (delete) {
                        plugin.delete(own, player.getName());
                        player.sendMessage(Component.text(own.name + " was deleted.", NamedTextColor.YELLOW));
                    } else {
                        own.abandon(player.getName());
                        plugin.save(own);
                        plugin.getLogger().info("Colony " + own.where() + " abandoned by " + player.getName() + ".");
                        player.sendMessage(Component.text("You abandoned " + own.name + ". You are one of its officers now.", NamedTextColor.YELLOW));
                    }
                    if (stillThere(player, at)) open(player, at); // on to the covenant, as the mod's
                })), 1);
    }
}
