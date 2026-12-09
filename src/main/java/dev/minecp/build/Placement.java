package dev.minecp.build;

import dev.minecp.MineCP;
import dev.minecp.colony.Colony;
import dev.minecp.colony.Hut;
import dev.minecp.job.Job;
import dev.minecp.menu.Dialogs;

import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.GameMode;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.block.structure.StructureRotation;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * The build tool (our Build Tool item stands in for Structurize's): right-click a block and browse the colony's style
 * by its categories, as the mod's build tool does ({@link Catalog}): huts in any of their versions (from a hut item you
 * carry) and builds without a hut (decorations, infrastructure, walls). A preview of the level 1 build (or its highest) stays in view,
 * only for you, until you confirm or cancel; right-click again for the mod's controls: move relative to where you face,
 * up/down, rotate, mirror, confirm, cancel. A hut is placed at once; a build without a hut is queued for the builder.
 */
public final class Placement implements Listener {
    public static boolean infiniteSupplies, noRestrictions; // the mod's allowInfiniteSupplyChests and noSupplyPlacementRestrictions (config)
    private static final StructureRotation[] TURNS = {StructureRotation.NONE, StructureRotation.CLOCKWISE_90,
            StructureRotation.CLOCKWISE_180, StructureRotation.COUNTERCLOCKWISE_90};
    private static final BlockFace[] SIDES = {BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST};

    // The mod's supply deployers (ISupplyItem, ItemSupplyCampDeployer, ItemSupplyChestDeployer): placed 10 blocks ahead,
    // at most a third of the footprint may fail its checks, the ship needs 3 layers of water and room 7 above them.
    private static final int SUPPLY_OFFSET = 10, WATER_LEVELS = 3, SCAN_HEIGHT = 7;
    private static final double SUPPLY_TOLERANCE = 1.0 / 3;

    private static final class Session {
        final Catalog.Entry entry;
        final String style;
        String supply; // "camp" or "ship" while placing a supply item, else null
        boolean free;  // placing a free supply item
        Block anchor; // where the hut block goes; for a build without a hut, its corner
        int turn;     // index into TURNS
        boolean mirror;
        int level = 1; // the level previewed (the mod's build tool shows any of them)
        int step = 1;  // blocks a move goes, from the dialog's slider
        final List<BlockDisplay> shown = new ArrayList<>();
        final Map<Hut, List<BlockDisplay>> near = new HashMap<>(); // huts next to it, drawn at their highest level
        final Map<Hut, BuildOrder> standing = new HashMap<>(), highest = new HashMap<>(); // read once per placement

        Session(Catalog.Entry entry, String style, Block anchor) {
            this.entry = entry;
            this.style = style;
            this.anchor = anchor;
        }
    }

    private final MineCP plugin;
    private final Map<UUID, Session> sessions = new HashMap<>();

    public Placement(MineCP plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent e) {
        String supply = plugin.items.supplyKind(e.getItem());
        if (e.getHand() != EquipmentSlot.HAND || supply == null && !plugin.items.isBuildTool(e.getItem())) return;
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK && e.getAction() != Action.RIGHT_CLICK_AIR) return;
        e.setCancelled(true); // nothing else happens with the click
        Player p = e.getPlayer();
        Session s = sessions.get(p.getUniqueId());
        if (s != null) controls(p, s);
        else if (supply != null) supplies(p, supply, e.getItem(), e.getClickedBlock());
        else if (e.getClickedBlock() != null) choose(p, e.getClickedBlock().getRelative(e.getBlockFace()));
        else p.sendMessage(Component.text("Right-click the ground where it should go.", NamedTextColor.YELLOW));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        end(e.getPlayer());
    }

    @EventHandler
    public void onWorld(PlayerChangedWorldEvent e) {
        end(e.getPlayer());
    }

    public void endAll() {
        for (Session s : sessions.values()) clear(s);
        sessions.clear();
    }

    private static final org.bukkit.NamespacedKey LAST_STYLE = new org.bukkit.NamespacedKey(MineCP.NAMESPACE, "build_style");

    /**
     * The style last picked in the build tool (remembered, as Structurize's is), else that of the colony a build here
     * would join, else the player's own colony's, else the default.
     */
    private void choose(Player p, Block anchor) {
        String last = p.getPersistentDataContainer().get(LAST_STYLE, org.bukkit.persistence.PersistentDataType.STRING);
        if (last != null && Colony.styles().contains(last)) { browse(p, anchor, last, ""); return; }
        Colony c = plugin.claims.colonyAt(anchor.getLocation());
        if (c == null) c = plugin.colonyOf(p);
        browse(p, anchor, c == null ? Colony.DEFAULT_STYLE : c.style, "");
    }

    /** The style picked in the dialog's style list (remembered from then on), else the one it was shown in. */
    private static String picked(Player p, DialogResponseView view, String shown) {
        String style = view == null ? null : view.getText("style");
        if (style == null || !Colony.styles().contains(style)) return shown;
        if (!style.equals(shown)) p.getPersistentDataContainer().set(LAST_STYLE, org.bukkit.persistence.PersistentDataType.STRING, style);
        return style;
    }

    /** One category of the style: its sub-categories, then what can be placed in it (huts with how many you carry). */
    private void browse(Player p, Block anchor, String style, String folder) {
        boolean creative = p.getGameMode() == GameMode.CREATIVE;
        List<ActionButton> buttons = new ArrayList<>();
        // The mod's build tool: any installed style, picked above the categories. A category or build that the newly
        // picked style lacks shows that style's top level instead.
        for (String sub : Catalog.folders(style, folder))
            buttons.add(button(Catalog.title(sub) + " ›", p, null, (player, view) -> {
                String st = picked(player, view, style);
                browse(player, anchor, st, Catalog.folders(st, folder).contains(sub) ? sub : "");
            }));
        for (Catalog.Entry e : Catalog.entries(style, folder)) {
            String label = e.name();
            if (e.hut() != null && !creative) label += " (" + carried(p, e.hut()) + ")";
            buttons.add(button(label, p, null, (player, view) -> {
                String st = picked(player, view, style);
                if (Catalog.entries(st, folder).contains(e)) start(player, e, st, anchor);
                else browse(player, anchor, st, "");
            }));
        }
        // a dialog can't redraw itself as its style list changes: this shows the picked style's categories
        if (folder.isEmpty() && Colony.styles().size() > 1)
            buttons.add(button("Show the picked style", p, null, (player, view) -> browse(player, anchor, picked(player, view, style), "")));
        if (!folder.isEmpty()) {
            int up = folder.lastIndexOf('/');
            buttons.add(button("‹ Back", p, null, player -> browse(player, anchor, style, up < 0 ? "" : folder.substring(0, up))));
        }
        if (buttons.isEmpty()) {
            p.sendMessage(Component.text("Nothing to build in the " + style + " style: is its data pack installed?", NamedTextColor.RED));
            return;
        }
        List<DialogInput> inputs = new ArrayList<>();
        if (folder.isEmpty() && Colony.styles().size() > 1) {
            List<SingleOptionDialogInput.OptionEntry> styles = new ArrayList<>();
            for (String st : Colony.styles()) styles.add(SingleOptionDialogInput.OptionEntry.create(st, Component.text(st), st.equals(style)));
            inputs.add(DialogInput.singleOption("style", Component.text("Style"), styles).width(250).build());
        }
        Dialogs.show(p, folder.isEmpty() ? "Build tool: " + style : Catalog.title(folder),
                List.of(text(folder.isEmpty() ? "Pick a style, then a category. A hut needs its hut item; anything else is built by your builder."
                        + (inputs.isEmpty() ? "" : " Huts placed in a style keep it: their upgrades are built in it.") : "What goes here?")),
                inputs, buttons, 2);
    }

    /** A supply item: which style's camp or ship (the mod uses the pack the player picked), then its placement. */
    private void supplies(Player p, String kind, ItemStack item, Block clicked) {
        if (!dev.minecp.colony.ClaimMap.otherDimensions && p.getWorld().getEnvironment() != org.bukkit.World.Environment.NORMAL) {
            p.sendMessage(Component.text("Colonies can only be founded in the overworld.", NamedTextColor.RED));
            return;
        }
        if (p.getWorld().getEnvironment() == org.bukkit.World.Environment.THE_END) { // ours: the mod's would come there too
            p.sendMessage(Component.text("Supplies don't arrive in the End.", NamedTextColor.RED));
            return;
        }
        boolean free = plugin.items.freeSupply(item);
        if (!plugin.items.sawStory(item)) { story(p, kind, free, clicked); return; }
        if (!free && !infiniteSupplies && usedSupplies(p)) {
            p.sendMessage(Component.text("You have had your supplies already: each player gets one camp or ship.", NamedTextColor.RED));
            return;
        }
        if (kind.equals("ship") && nether(p.getWorld())) { // the mod's one Nether ship, its warped style's (the original pack carries it)
            if (BuildOrder.exists(NETHER_STYLE + "/" + NETHER_SHIP)) startSupply(p, kind, free, NETHER_SHIP, NETHER_STYLE, clicked);
            else p.sendMessage(Component.text("The Nether ship isn't there: is the original data pack installed?", NamedTextColor.RED));
            return;
        }
        String path = "decorations/supplies/supply" + kind;
        List<ActionButton> buttons = new ArrayList<>();
        for (String style : dev.minecp.colony.Colony.styles())
            if (BuildOrder.exists(style + "/" + path)) buttons.add(button(style, p, null, player -> startSupply(player, kind, free, path, style, clicked)));
        if (buttons.isEmpty()) { p.sendMessage(Component.text("No style has a supply " + kind + ": is a style's data pack installed?", NamedTextColor.RED)); return; }
        show(p, kind.equals("ship") ? "Supply Ship" : "Supply Camp", List.of(text("In which style?")), buttons);
    }

    /**
     * The mod's WindowSupplyStory, shown until read on each supply item: what it is for and where it goes; "Place"
     * marks the held item read and goes on to the style. Ours: our own words, and no random biome tale for a free one.
     */
    private void story(Player p, String kind, boolean free, Block clicked) {
        boolean ship = kind.equals("ship");
        String name = ship ? "Supply Ship" : "Supply Camp";
        List<DialogBody> body = new ArrayList<>();
        if (free) body.add(text("Someone left this behind long ago, still packed and ready. It's yours, even if you have placed supplies before."));
        body.add(text("Set up this " + name + " to found a colony. Besides plenty of supplies, it carries a Town Hall block and a Build Tool. "
                + "Place the Town Hall where your colony should stand, then build huts with the Build Tool and settle citizens to work them. "
                + "Keep them housed, fed and healthy, and guard them against raiders, and the colony will grow."));
        body.add(text(ship ? "Place it on open water with room for the whole ship." : "Place it on flat, open ground with room for the whole camp."));
        show(p, name, body, List.of(
                button("Place " + name, p, null, player -> {
                    ItemStack held = player.getInventory().getItemInMainHand();
                    if (!kind.equals(plugin.items.supplyKind(held))) return; // no longer held
                    plugin.items.markStory(held);
                    supplies(player, kind, held, clicked);
                }),
                button("Cancel", p, null, player -> {})));
    }

    /** Starts placing the camp or ship centred 10 blocks ahead: the camp's ground layer on the ground, the ship's keel 3 below the water's surface. */
    private void startSupply(Player p, String kind, boolean free, String path, String style, Block clicked) {
        Block at = (clicked != null ? clicked : p.getLocation().getBlock()).getRelative(p.getFacing(), SUPPLY_OFFSET);
        var w = at.getWorld();
        int top = surface(at, kind.equals("ship"));
        Block anchor = w.getBlockAt(at.getX(), kind.equals("ship") ? top - (WATER_LEVELS - 1) : top, at.getZ());
        var entry = new Catalog.Entry(path, kind.equals("ship") ? "Supply Ship" : "Supply Camp", null, false);
        BuildOrder o = BuildOrder.create(entry.structure(style), anchor.getLocation(), TURNS[0], false, null);
        if (o == null) return;
        int[] fp = o.footprint();
        anchor = anchor.getRelative((fp[0] - fp[1]) / 2, 0, (fp[2] - fp[3]) / 2); // the corner, so it is centred there
        end(p);
        Session s = new Session(entry, style, anchor);
        s.supply = kind;
        s.free = free;
        sessions.put(p.getUniqueId(), s);
        if (draw(p, s)) p.sendMessage(Component.text("Placing the " + entry.name() + ". Right-click with it again to move, turn or confirm it.", NamedTextColor.GREEN));
    }

    private static final int LOOK_ABOVE = 10; // ours: how far above you the ground or lava in the Nether is looked for from
    private static final String NETHER_STYLE = "original", NETHER_SHIP = "decorations/supplies/nethership";

    private static boolean nether(org.bukkit.World w) {
        return w.getEnvironment() == org.bukkit.World.Environment.NETHER;
    }

    /** The surface at a spot; in the Nether, under its roof, the first ground (or, for a ship, lava) down from 10 above, else {@code at}'s height. */
    private static int surface(Block at, boolean ship) {
        var w = at.getWorld();
        if (!nether(w)) return w.getHighestBlockYAt(at.getX(), at.getZ(), org.bukkit.HeightMap.MOTION_BLOCKING_NO_LEAVES); // water counts
        for (int y = at.getY() + LOOK_ABOVE; y > w.getMinHeight(); y--) {
            Block b = w.getBlockAt(at.getX(), y, at.getZ());
            if ((ship ? b.getType() == org.bukkit.Material.LAVA : b.getType().isSolid()) && b.getRelative(BlockFace.UP).isEmpty()) return y;
        }
        return at.getY();
    }

    private static final String SUPPLIES_USED = "supplies_used";

    /** The resetsupplies command: the player may place a camp or ship again (the mod takes one off the item's use count). */
    public static void resetSupplies(Player p) {
        p.getPersistentDataContainer().remove(new org.bukkit.NamespacedKey(MineCP.NAMESPACE, SUPPLIES_USED));
    }

    /** Whether the player has placed a camp or ship before (the mod counts uses of the item); creative may place more. */
    private boolean usedSupplies(Player p) {
        return p.getGameMode() != GameMode.CREATIVE
                && p.getPersistentDataContainer().has(new org.bukkit.NamespacedKey(MineCP.NAMESPACE, SUPPLIES_USED));
    }

    /**
     * The mod's checks (canCampBePlaced, canShipBePlaced), each allowing a third of the footprint to fail: the camp's
     * ground layer stands on solid ground with nothing solid on it; the ship's hull is in water for its 3 lowest layers,
     * with nothing solid in its way up to 7 more (the mod's loop takes layers 0 to 3 + 7, both included; ours also: those
     * 3 layers are mostly water). Every style's supply blueprints have the mod's default levels (1 ground layer, 3 water
     * layers), so they are fixed here rather than read from the blueprint's tag. Ours, stricter: no part inside a colony
     * where the player may not place blocks (the mod counts those spots among the third), and no container in the way.
     * @return why not, or null.
     */
    private String supplyProblem(Player p, Session s, BuildOrder o) {
        var w = s.anchor.getWorld();
        int[] fp = o.footprint();
        for (int cx = fp[0] >> 4; cx <= (fp[1] - 1) >> 4; cx++) for (int cz = fp[2] >> 4; cz <= (fp[3] - 1) >> 4; cz++) {
            Colony c = plugin.claims.colonyAt(w, cx, cz);
            if (c != null && !c.permissions.has(p, dev.minecp.colony.Action.PLACE_BLOCKS)) return "That is inside " + c.name + ".";
        }
        Set<Block> planned = new HashSet<>();
        int height = 0;
        for (BuildOrder.Step st : o.steps) {
            // ours: the paste replaces everything in its box, and a chest's items would be lost with it
            if (st.block().getState(false) instanceof org.bukkit.block.Container) return "A chest or other container is in the way at "
                    + st.block().getX() + " " + st.block().getY() + " " + st.block().getZ() + ".";
            planned.add(st.block());
            height = Math.max(height, st.block().getY() - s.anchor.getY() + 1);
        }
        if (noRestrictions) return null; // the mod's noSupplyPlacementRestrictions; ours still checks permissions and containers above
        boolean ship = "ship".equals(s.supply);
        int y0 = s.anchor.getY(), inTheWay = 0, unsupported = 0, dry = 0;
        for (int x = fp[0]; x < fp[1]; x++) for (int z = fp[2]; z < fp[3]; z++) {
            if (!ship) {
                Block ground = w.getBlockAt(x, y0, z);
                if (planned.contains(ground) && !ground.getType().isSolid()) unsupported++;
                if (ground.getRelative(BlockFace.UP).getType().isSolid()) inTheWay++;
                continue;
            }
            for (int y = 0; y <= Math.min(WATER_LEVELS + SCAN_HEIGHT, height - 1); y++) {
                Block b = w.getBlockAt(x, y0 + y, z);
                if (y < WATER_LEVELS && !floats(b)) dry++;
                if (!planned.contains(b)) continue; // the structure leaves this spot as it is
                if (y < WATER_LEVELS) { if (!floats(b)) unsupported++; }
                else if (b.getType().isSolid()) inTheWay++;
            }
        }
        double allowed = (fp[1] - fp[0]) * (fp[3] - fp[2]) * SUPPLY_TOLERANCE;
        // Ours: the mod only asks for water where the hull is (a few blocks in its lowest layers), so a ship could
        // land on dry ground; here two thirds of everything under it must be water too.
        if (ship && dry > allowed * WATER_LEVELS) unsupported = Integer.MAX_VALUE;
        if (unsupported > allowed) return ship ? "The ship needs open " + (nether(w) ? "lava" : "water") + " under it, " + WATER_LEVELS + " blocks deep. Move it down or out to sea."
                : "The camp needs solid ground under it. Move it down or to flatter ground.";
        if (inTheWay > allowed) return ship ? "Too much is in the ship's way above the " + (nether(w) ? "lava." : "water.") : "Too much stands on the ground there. Move it up or clear the spot.";
        return null;
    }

    /** Water, or lava in the Nether. */
    /** A placement the build tool asks other plugins about (spawn protection and the like); Colonies' own hut handler ignores it. */
    public static final class Asked extends org.bukkit.event.block.BlockPlaceEvent {
        Asked(Player p, Block b, ItemStack item) {
            super(b, b.getState(), b.getRelative(BlockFace.DOWN), item, p, true, EquipmentSlot.HAND);
        }
    }

    /** Whether protection plugins let {@code p} build at {@code b}, asked as placing {@code item} there (nothing is placed). */
    private static boolean mayPlace(Player p, Block b, ItemStack item) {
        var spawn = b.getWorld().getSpawnLocation();
        int r = org.bukkit.Bukkit.getSpawnRadius(); // vanilla's spawn protection, checked before any place event: as the server does
        if (r > 0 && !p.isOp() && !org.bukkit.Bukkit.getOperators().isEmpty() && b.getWorld().getEnvironment() == org.bukkit.World.Environment.NORMAL
                && Math.max(Math.abs(b.getX() - spawn.getBlockX()), Math.abs(b.getZ() - spawn.getBlockZ())) <= r) return false;
        var e = new Asked(p, b, item);
        return e.callEvent() && e.canBuild();
    }

    private static boolean floats(Block b) {
        if (nether(b.getWorld())) return b.getType() == org.bukkit.Material.LAVA;
        return b.getType() == org.bukkit.Material.WATER || b.getBlockData() instanceof org.bukkit.block.data.Waterlogged wl && wl.isWaterlogged();
    }

    /**
     * The mod's SuppliesHandler: placed at once with everything in it, the supply item used up, once per player. The
     * barrel's Town Hall and gold scepter (converted as tagged stand-ins) become our Town Hall and Build Tool.
     */
    private void placeSupplies(Player p, Session s) {
        BuildOrder o = order(s);
        String problem = o == null ? "No structure for the " + s.entry.name() + "." : !s.free && !infiniteSupplies && usedSupplies(p) ? "You have had your supplies already." : supplyProblem(p, s, o);
        int slot = -1;
        var inv = p.getInventory();
        for (int i = 0; i < inv.getSize() && slot < 0; i++) if (s.supply.equals(plugin.items.supplyKind(inv.getItem(i))) && s.free == plugin.items.freeSupply(inv.getItem(i))) slot = i;
        if (problem == null && slot < 0) problem = "You no longer carry the " + s.entry.name() + "."; // creative too, as in the mod
        if (problem == null && !mayPlace(p, s.anchor, inv.getItem(slot))) problem = "You can't build here.";
        if (problem != null) {
            p.sendMessage(Component.text(problem, NamedTextColor.RED));
            return; // placement stays open to fix it
        }
        end(p);
        o.paste();
        boolean townHall = false, buildTool = false;
        for (BuildOrder.Step st : o.steps)
            if (st.block().getState(false) instanceof org.bukkit.block.Container c)
                for (int i = 0; i < c.getInventory().getSize(); i++) {
                    ItemStack real = plugin.items.starter(c.getInventory().getItem(i));
                    if (real == null) continue;
                    c.getInventory().setItem(i, real);
                    townHall |= plugin.items.hutType(real) == Hut.Type.TOWN_HALL;
                    buildTool |= plugin.items.isBuildTool(real);
                }
        // Ours: should a style's have no kit aboard, whatever is missing goes to the player.
        List<ItemStack> missing = new ArrayList<>();
        if (!townHall) missing.add(plugin.items.hutItem(Hut.Type.TOWN_HALL));
        if (!buildTool) missing.add(plugin.items.buildTool());
        inv.setItem(slot, null); // used up, in creative too (the mod's)
        p.getPersistentDataContainer().set(new org.bukkit.NamespacedKey(MineCP.NAMESPACE, SUPPLIES_USED), org.bukkit.persistence.PersistentDataType.BOOLEAN, true); // creative and free ones too, as the mod's
        plugin.getLogger().info(p.getName() + " placed a " + s.entry.name().toLowerCase() + " (" + s.style + ") at " + s.anchor.getWorld().getName()
                + " " + s.anchor.getX() + " " + s.anchor.getY() + " " + s.anchor.getZ() + (missing.isEmpty() ? "." : "; kit given directly."));
        dev.minecp.Advancements.award(p, "minecolonies/root|story/craft_supply"); // the mod's: placing supplies, in its tab and the Story tab
        p.playSound(p.getLocation(), org.bukkit.Sound.ENTITY_PLAYER_LEVELUP, 1, 1);
        missing.forEach(it -> inv.addItem(it).values().forEach(left -> p.getWorld().dropItem(p.getLocation(), left)));
        p.sendMessage(Component.text("Your " + s.entry.name().toLowerCase() + " has arrived. " + (missing.isEmpty()
                ? "A Town Hall and a Build Tool are in its storage" : "You have been given a Town Hall and a Build Tool")
                + ": place the Town Hall and right-click it to found your colony.", NamedTextColor.GREEN));
    }

    private int carried(Player p, Hut.Type type) {
        int have = 0;
        for (ItemStack it : p.getInventory().getContents()) if (it != null && plugin.items.hutType(it) == type) have += it.getAmount();
        return have;
    }

    private void start(Player p, Catalog.Entry entry, String style, Block anchor) {
        if (entry.hut() != null && p.getGameMode() != GameMode.CREATIVE && carried(p, entry.hut()) == 0) {
            p.sendMessage(Component.text("Carry a " + entry.hut().title + " item (crafted with the Build Tool) to place it.", NamedTextColor.RED));
            return;
        }
        end(p);
        Session s = new Session(entry, style, anchor);
        sessions.put(p.getUniqueId(), s);
        if (draw(p, s)) p.sendMessage(Component.text("Placing the " + entry.name()
                + ". Right-click with the Build Tool to move, turn or confirm it.", NamedTextColor.GREEN));
    }

    /** The building as it would stand now. Null if its structure is missing. */
    private static BuildOrder order(Session s) {
        return BuildOrder.create(s.entry.structure(s.style), s.anchor.getLocation(), TURNS[s.turn], s.mirror, s.entry.hut() != null ? s.anchor : null);
    }

    /** What its levels share: the hut block, or a build's decoration controller (null if it has none). */
    private static Block anchor(Session s) {
        if (s.entry.hut() != null) return s.anchor;
        BuildOrder o = order(s);
        return o == null || o.controller == null ? null : o.controller.block();
    }

    /** The levels it has a structure for, from 1 (just 1 for a build without levels). */
    private static List<Integer> levels(Session s) {
        List<Integer> out = new ArrayList<>(List.of(1));
        if (s.entry.leveled())
            for (int level = 2; level <= MAX_LEVEL; level++) if (BuildOrder.exists(s.entry.structure(s.style, level))) out.add(level);
        return out;
    }

    private static final int MAX_LEVEL = 5; // the mod's buildings go up to level 5

    /** Replaces the preview. @return false (and ends placement) if the structure is missing. */
    private boolean draw(Player p, Session s) {
        s.shown.forEach(org.bukkit.entity.Entity::remove);
        s.shown.clear();
        BuildOrder o = s.level == 1 ? order(s)
                : BuildOrder.create(s.entry.structure(s.style, s.level), s.anchor.getLocation(), TURNS[s.turn], s.mirror, anchor(s));
        if (o == null) {
            p.sendMessage(Component.text("No structure for the " + s.entry.name() + " in the " + s.style + " style.", NamedTextColor.RED));
            end(p);
            return false;
        }
        for (BuildOrder.Step st : Ghosts.visible(o, false)) s.shown.add(Ghosts.ghost(st.block(), st.data()));
        // The building's boundary, as the tape will show it once placed.
        s.shown.addAll(Tape.around(s.anchor.getWorld(), o.footprint(), s.anchor.getY() + 0.01, false));
        for (BlockDisplay d : s.shown) p.showEntity(plugin, d);
        neighbours(p, s, o);
        return true;
    }

    private static final int NEAR = 2 + 4; // the mod's: 2 blocks plus its neighborbuildingrange default

    /**
     * The mod's build tool preview of the huts around it (ColonyBlueprintRenderer's NearBuildPreview): each hut of the
     * colony there whose building comes within 6 blocks of the preview shows its highest level, its blocks still to
     * place as ghosts and a blue box around it (the box only once it is at that level), so a new building can leave it room.
     */
    private void neighbours(Player p, Session s, BuildOrder preview) {
        Colony c = plugin.claims.colonyAt(s.anchor.getLocation());
        int[] at = Ghosts.bounds(preview);
        Set<Hut> want = new HashSet<>();
        if (c != null)
            for (Hut h : c.huts) {
                if (h.type.path == null || h.block.getWorld() != s.anchor.getWorld()) continue;
                // its building as it stands (the mod's in-world corners), or its first level while there is none
                BuildOrder now = s.standing.computeIfAbsent(h, x -> x.level > 0 && x.builtStyle != null ? x.built() : x.built(x.style, 1));
                if (now == null) continue;
                int[] b = Ghosts.bounds(now);
                if (b[3] < at[0] - NEAR || b[0] > at[3] + NEAR || b[4] < at[1] - NEAR || b[1] > at[4] + NEAR || b[5] < at[2] - NEAR || b[2] > at[5] + NEAR) continue;
                want.add(h);
                if (s.near.containsKey(h)) continue;
                BuildOrder max = s.highest.computeIfAbsent(h, Placement::highest);
                // ghosts while not at its highest yet, else the box only
                List<BlockDisplay> ds = max == null ? List.of()
                        : Ghosts.of(max, h.level == 0 || !max.structure.equals(h.structure(h.style, h.level)));
                for (BlockDisplay d : ds) p.showEntity(plugin, d);
                s.near.put(h, ds);
            }
        s.near.entrySet().removeIf(e -> {
            if (want.contains(e.getKey())) return false;
            e.getValue().forEach(org.bukkit.entity.Entity::remove);
            return true;
        });
    }

    /** A hut's building at its highest level, in the style its upgrades are built in; null if it has no structure. */
    private static BuildOrder highest(Hut h) {
        for (int level = h.type.maxLevel(); level >= 1; level--)
            if (BuildOrder.exists(h.structure(h.style, level))) return h.built(h.style, level);
        return null;
    }

    /**
     * The mod's build tool window, as a dialog: each button closes it, so the preview can be seen to change. Ours: a
     * slider sets how many blocks a move goes (1 to 5), kept for the next moves.
     */
    private void controls(Player p, Session s) {
        BlockFace facing = p.getFacing();
        List<ActionButton> buttons = new ArrayList<>(List.of(
                move("Forward", p, s, facing),
                move("Back", p, s, facing.getOppositeFace()),
                move("Left", p, s, turn(facing, -1)),
                move("Right", p, s, turn(facing, 1)),
                move("Up", p, s, BlockFace.UP),
                move("Down", p, s, BlockFace.DOWN),
                button("Rotate left", p, s, x -> { s.turn = (s.turn + 3) % 4; draw(x, s); }),
                button("Rotate right", p, s, x -> { s.turn = (s.turn + 1) % 4; draw(x, s); }),
                button("Mirror: " + (s.mirror ? "on" : "off"), p, s, x -> { s.mirror = !s.mirror; draw(x, s); })));
        List<Integer> levels = levels(s);
        if (levels.size() > 1) { // each level in turn, then back to 1
            int next = levels.get((levels.indexOf(s.level) + 1) % levels.size());
            buttons.add(button("Preview: level " + s.level + " › " + next, p, s, x -> { s.level = next; draw(x, s); }));
        }
        buttons.add(button("Cancel", p, s, this::end));
        buttons.add(button("Confirm", p, s, x -> confirm(x, s)));
        List<DialogInput> inputs = List.of(DialogInput.numberRange("step", Component.text("Blocks per move"), 1, MAX_STEP)
                .step(1f).initial((float) s.step).width(250).build());
        Dialogs.show(p, s.entry.name(), List.of(text("Placing the " + s.entry.name() + ". Directions are from where you face.")), inputs, buttons, 2);
    }

    private static final int MAX_STEP = 5;

    private ActionButton move(String label, Player p, Session s, BlockFace f) {
        return button(label, p, s, (x, view) -> {
            Float step = view.getFloat("step");
            s.step = step == null ? 1 : Math.clamp(Math.round(step), 1, MAX_STEP);
            s.anchor = s.anchor.getRelative(f, s.step);
            draw(x, s);
        });
    }

    private static BlockFace turn(BlockFace f, int quarterTurns) {
        for (int i = 0; i < 4; i++) if (SIDES[i] == f) return SIDES[(i + quarterTurns + 4) % 4];
        return f;
    }

    /**
     * As in the mod: a hut's item is used up and its hut block put down (the builder builds it from the hut's menu); a
     * build without a hut goes to the builder as a work order, if it is wholly inside a colony and you may manage huts.
     */
    private void confirm(Player p, Session s) {
        if (s.supply != null) { placeSupplies(p, s); return; }
        if (s.entry.hut() == null) { queue(p, s); return; }
        Hut.Type type = s.entry.hut();
        BuildOrder o = order(s);
        String problem = s.anchor.getY() < s.anchor.getWorld().getMinHeight() ? "Too low to build."
                : o == null ? "No structure for the " + s.entry.name() + "."
                : plugin.placeProblem(p, type, s.anchor, o.footprint(), true);
        if (problem == null && plugin.colonyAt(s.anchor) != null) problem = "Another hut is in that spot.";
        if (problem == null && (plugin.graveColony(s.anchor) != null || !Job.contents(s.anchor).isEmpty()))
            problem = "Clear the block at the hut spot first.";
        int slot = -1;
        var inv = p.getInventory();
        for (int i = 0; i < inv.getSize() && slot < 0; i++) if (inv.getItem(i) != null && plugin.items.hutType(inv.getItem(i)) == type) slot = i;
        if (problem == null && slot < 0 && p.getGameMode() != GameMode.CREATIVE) problem = "You no longer carry a " + type.title + ".";
        // Last, so it is only asked when the block really goes: as a player break, so protection plugins can refuse it.
        var broken = s.anchor.isEmpty() ? null : new org.bukkit.event.block.BlockBreakEvent(s.anchor, p);
        if (problem == null && broken != null && !broken.callEvent()) problem = "You can't break the block at the hut spot.";
        if (problem == null && !mayPlace(p, s.anchor, slot >= 0 ? inv.getItem(slot) : plugin.items.hutItem(type))) problem = "You can't build here.";
        if (problem != null) {
            p.sendMessage(Component.text(problem, NamedTextColor.RED));
            return; // placement stays open to fix it
        }
        // The hut block, turned the way the building's own hut block is.
        BlockData block = type.block.createBlockData();
        for (BuildOrder.Step st : o.steps)
            if (st.block().equals(s.anchor) && st.data() instanceof Directional marker && block instanceof Directional d
                    && d.getFaces().contains(marker.getFacing())) d.setFacing(marker.getFacing());
        // A handler may have dropped something itself (a storage rack drops as a rack): then the block just goes.
        if (broken != null) { if (broken.isDropItems()) s.anchor.breakNaturally(); else s.anchor.setType(org.bukkit.Material.AIR); }
        s.anchor.setBlockData(block);
        int level = slot >= 0 ? plugin.items.hutLevel(inv.getItem(slot)) : 0; // a picked-up hut keeps its level
        if (slot >= 0 && p.getGameMode() != GameMode.CREATIVE) {
            ItemStack it = inv.getItem(slot);
            it.subtract();
            inv.setItem(slot, it.isEmpty() ? null : it);
        }
        end(p);
        // The version placed: its upgrades follow it (the mod's blueprint path); the usual one needs no note.
        plugin.placed(p, type, s.anchor, new Hut.Placing(TURNS[s.turn], s.mirror, s.entry.path().equals(type.path) ? null : s.entry.path(), s.style, level));
    }

    /** A build without a hut: queued for the colony's builder, which builds it like any work order. */
    private void queue(Player p, Session s) {
        BuildOrder o = order(s);
        Colony c = plugin.claims.colonyAt(s.anchor.getLocation());
        String problem = o == null ? "No structure for the " + s.entry.name() + "."
                : c == null ? "Place it inside a colony's border."
                : !c.permissions.has(p, dev.minecp.colony.Action.MANAGE_HUTS) ? "You can't order builds in " + c.name + "."
                : !plugin.claims.ownsAll(c, s.anchor.getWorld(), o.footprint()) ? "The " + s.entry.name().toLowerCase() + " would reach outside " + c.name + "'s border."
                : c.queueDecoration(new Colony.Decoration(s.entry.structure(s.style), s.entry.name(), s.anchor.getLocation(), TURNS[s.turn], s.mirror));
        if (problem != null) {
            p.sendMessage(Component.text(problem, NamedTextColor.RED));
            return; // placement stays open to fix it
        }
        plugin.save(c);
        end(p);
        p.sendMessage(Component.text("The " + s.entry.name().toLowerCase() + " is queued for the builder of " + c.name + ".", NamedTextColor.GREEN));
    }

    private void end(Player p) {
        Session s = sessions.remove(p.getUniqueId());
        if (s != null) clear(s);
    }

    private static void clear(Session s) {
        s.shown.forEach(org.bukkit.entity.Entity::remove);
        s.near.values().forEach(ds -> ds.forEach(org.bukkit.entity.Entity::remove));
    }

    /** A button for {@code shownTo} only, run while that placement is still the open one. */
    private ActionButton button(String label, Player shownTo, Session s, Consumer<Player> action) {
        return button(label, shownTo, s, (player, view) -> action.accept(player));
    }

    /** The same, with what the dialog's inputs held. */
    private ActionButton button(String label, Player shownTo, Session s, java.util.function.BiConsumer<Player, DialogResponseView> action) {
        return Dialogs.button(plugin, label, 150, shownTo, () -> s == null || sessions.get(shownTo.getUniqueId()) == s, action);
    }

    private static DialogBody text(String s) {
        return Dialogs.text(Component.text(s));
    }

    private static void show(Player p, String title, List<DialogBody> body, List<ActionButton> buttons) {
        Dialogs.show(p, title, body, List.of(), buttons, 2);
    }
}
