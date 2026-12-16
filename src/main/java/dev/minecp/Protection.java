package dev.minecp;

import dev.minecp.citizen.Colonist;
import dev.minecp.build.DecorationController;
import dev.minecp.colony.Action;
import dev.minecp.colony.Colony;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.data.Openable;
import org.bukkit.entity.AbstractArrow;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Llama;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.ThrownPotion;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.BlockInventoryHolder;
import org.bukkit.inventory.EquipmentSlot;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Inside a colony's claimed chunks, other players do what their rank there allows (the mod's
 * ColonyPermissionEventHandler). Hut blocks, the build tool, citizens and graves are checked where they are handled.
 */
final class Protection implements Listener {
    private final MineCP plugin;
    private final Map<UUID, Long> told = new HashMap<>(); // when each player was last told no, so it isn't every tick

    Protection(MineCP plugin) {
        this.plugin = plugin;
    }

    /** Whether {@code p} may do this at {@code at}; tells them why not. Outside every colony: yes. */
    boolean allowed(Player p, Location at, Action action) {
        Colony c = Config.current.protection().enabled() ? plugin.claims.colonyAt(at) : null;
        if (c == null || may(p, c, action)) return true;
        deny(p, c, action, at.getBlock());
        return false;
    }

    /** What a PvP attacker still may not do (the mod's cancelEvent calls that skip its attack check). Containers but huts' open for them, as the mod's. */
    private static final java.util.Set<Action> NOT_ATTACKERS = java.util.EnumSet.of(Action.ACCESS_HUTS, Action.PLACE_HUTS, Action.PLACE_BLOCKS, Action.ATTACK_CITIZEN, Action.ATTACK_ENTITY);

    /** Whether {@code p} may do this in {@code c}, by rank or as a PvP attacker (the mod's checkEventCancelation). */
    boolean may(Player p, Colony c, Action action) {
        return c.permissions.has(p, action) || !NOT_ATTACKERS.contains(action) && c.attackers.attacking(p);
    }

    /** A free block or spot of the colony there, for anyone but its hostile (the mod's isFreeToInteractWith). */
    private boolean free(Player p, Block b) {
        Colony c = Config.current.protection().enabled() ? plugin.claims.colonyAt(b.getLocation()) : null;
        return c != null && c.freeToUse(b) && c.permissions.rank(p.getUniqueId()) != dev.minecp.colony.Rank.HOSTILE;
    }

    void deny(Player p, Colony c, Action action) {
        deny(p, c, action, p.getLocation().getBlock());
    }

    /** Tells {@code p} no (at most once a second) and logs it for the town hall's list. */
    void deny(Player p, Colony c, Action action, Block at) {
        c.permissions.refused(new dev.minecp.colony.Permissions.Refusal(p.getUniqueId(), p.getName(), action, at));
        long now = System.currentTimeMillis();
        Long last = told.get(p.getUniqueId());
        if (last != null && now - last < 1000) return;
        told.put(p.getUniqueId(), now);
        p.sendActionBar(Component.text("Not allowed in " + c.name + " (" + c.permissions.rank(p.getUniqueId()).title()
                + "): " + action.label.toLowerCase(), NamedTextColor.RED));
    }

    private static boolean isCitizen(Entity e) {
        return e instanceof Mannequin || e.getScoreboardTags().contains(Colonist.LEGS_TAG);
    }

    /**
     * No hostile mob spawns naturally inside a colony's built buildings (the mod's MobSpawnEvent.PositionCheck: any
     * building of level 1 or more). Spawners, raids and commands still spawn there. Not tied to colony protection, as the mod's.
     */
    @EventHandler(ignoreCancelled = true)
    public void onPreSpawn(com.destroystokyo.paper.event.entity.PreCreatureSpawnEvent e) {
        if (e.getReason() != org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.NATURAL) return;
        Class<?> type = e.getType().getEntityClass();
        if (type == null || !org.bukkit.entity.Enemy.class.isAssignableFrom(type)) return;
        Colony c = plugin.claims.colonyAt(e.getSpawnLocation());
        if (c != null && c.inBuilding(e.getSpawnLocation())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onPlace(BlockPlaceEvent e) {
        if (plugin.items.hutType(e.getItemInHand()) != null) return; // PLACE_HUTS: MineCP.placeProblem
        if (!allowed(e.getPlayer(), e.getBlock().getLocation(), Action.PLACE_BLOCKS)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onBreak(BlockBreakEvent e) {
        Block b = e.getBlock();
        if (plugin.colonyAt(b) != null || plugin.graveColony(b) != null || DecorationController.is(b)) return; // MineCP checks huts and graves, Decorations controllers
        if (!allowed(e.getPlayer(), b.getLocation(), Action.BREAK_BLOCKS)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onIgnite(BlockIgniteEvent e) {
        if (e.getPlayer() != null ? !allowed(e.getPlayer(), e.getBlock().getLocation(), Action.PLACE_BLOCKS)
                : e.getIgnitingBlock() != null && crosses(e.getIgnitingBlock(), e.getBlock())) e.setCancelled(true); // fire or lava next door
    }

    /** Fire just outside the border burning a block just inside. */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onBurn(BlockBurnEvent e) {
        if (plugin.colonyAt(e.getBlock()) != null // a hut block (a field's hay) goes only by being broken
                || e.getIgnitingBlock() != null && crosses(e.getIgnitingBlock(), e.getBlock())) e.setCancelled(true);
    }

    /**
     * A hut block losing what holds it up (the town hall's bell) stays: otherwise it would drop with no break event,
     * leaving its hut on air and, in PvP, a town hall gone without the slow break or the colony ending.
     */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onSupportGone(com.destroystokyo.paper.event.block.BlockDestroyEvent e) {
        if (plugin.colonyAt(e.getBlock()) != null) e.setCancelled(true);
    }

    /**
     * Using a block: containers (a barrel is also openable, so they come first), doors and gates, then anything else
     * that does something when clicked. Both hands: when the main hand's use is refused, the off hand gets a turn.
     */
    @EventHandler(priority = EventPriority.LOW)
    public void onUse(PlayerInteractEvent e) {
        Block b = e.getClickedBlock();
        if (e.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK || b == null) return;
        if (e.useInteractedBlock() == Event.Result.DENY || plugin.items.isBuildTool(e.getItem()) || plugin.graveColony(b) != null) return;
        var ofHut = plugin.colonyAt(b); // the colony whose hut block this is
        if (ofHut != null && !e.getPlayer().isSneaking() && ofHut.hutAt(b).type != dev.minecp.colony.Hut.Type.STASH) { // a hut's menu (main hand): ACCESS_HUTS in MineCP
            if (e.getHand() == EquipmentSlot.OFF_HAND) e.setUseInteractedBlock(Event.Result.DENY); // not the chest behind it
            return;
        }
        if (free(e.getPlayer(), b)) return; // the permission tool's free blocks and spots
        Action action = b.getState(false) instanceof BlockInventoryHolder ? Action.OPEN_CONTAINER
                : b.getBlockData() instanceof Openable ? Action.ACCESS_TOGGLEABLES
                : interactable(b) ? Action.RIGHTCLICK_BLOCK : null;
        if (ofHut != null && action != null && Config.current.protection().enabled() && !ofHut.permissions.has(e.getPlayer(), action)) { // a hut's own chest: no PvP attacker's, as the mod's
            deny(e.getPlayer(), ofHut, action);
            e.setUseInteractedBlock(Event.Result.DENY);
            return;
        }
        if (action != null && !allowed(e.getPlayer(), b.getLocation(), action)) e.setUseInteractedBlock(Event.Result.DENY); // Paper then doesn't use the item in hand on it either, as the mod's
    }

    /**
     * The last word on a plain right-click on a hut block: never the chest behind it, whatever is in hand (a held item's
     * own listener may skip the hut menu, as the buff scroll does). Sneaking opens the chest, checked in onUse.
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onHutClick(PlayerInteractEvent e) {
        Block b = e.getClickedBlock();
        if (e.getAction() != org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK || b == null || e.getPlayer().isSneaking()) return;
        var c = plugin.colonyAt(b);
        if (c != null && c.hutAt(b).type != dev.minecp.colony.Hut.Type.STASH) e.setUseInteractedBlock(Event.Result.DENY);
    }

    /*
     * What a right-click on a block does with the item in hand: the mod checks RIGHTCLICK_BLOCK for any block clicked,
     * ours only for blocks that do something (onUse), so the item's own effects are checked here.
     */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onToolChange(org.bukkit.event.entity.EntityChangeBlockEvent e) { // stripping, tilling, paths, waxing
        if (e.getEntity() instanceof Player p && !allowed(p, e.getBlock().getLocation(), Action.RIGHTCLICK_BLOCK)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onFertilize(org.bukkit.event.block.BlockFertilizeEvent e) {
        if (e.getPlayer() != null && !allowed(e.getPlayer(), e.getBlock().getLocation(), Action.RIGHTCLICK_BLOCK)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onHangingPlace(org.bukkit.event.hanging.HangingPlaceEvent e) {
        if (e.getPlayer() != null && !allowed(e.getPlayer(), e.getBlock().getLocation(), Action.RIGHTCLICK_BLOCK)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onEntityPlace(org.bukkit.event.entity.EntityPlaceEvent e) { // boats, minecarts, armor stands, end crystals
        if (e.getPlayer() != null && !allowed(e.getPlayer(), e.getBlock().getLocation(), Action.RIGHTCLICK_BLOCK)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onEmpty(PlayerBucketEmptyEvent e) {
        if (!allowed(e.getPlayer(), e.getBlock().getLocation(), Action.FILL_BUCKET)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onFill(PlayerBucketFillEvent e) {
        if (!allowed(e.getPlayer(), e.getBlock().getLocation(), Action.FILL_BUCKET)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onDrop(PlayerDropItemEvent e) {
        if (!allowed(e.getPlayer(), e.getPlayer().getLocation(), Action.TOSS_ITEM)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onPickup(EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player p && !allowed(p, e.getItem().getLocation(), Action.PICKUP_ITEM)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onLaunch(ProjectileLaunchEvent e) {
        Projectile pr = e.getEntity();
        Action action = pr instanceof ThrownPotion ? Action.THROW_POTION : pr instanceof AbstractArrow ? Action.SHOOT_ARROW : null;
        if (action != null && pr.getShooter() instanceof Player p && !allowed(p, p.getLocation(), action)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onUseEntity(PlayerInteractEntityEvent e) {
        if (isCitizen(e.getRightClicked())) return;
        Colony at = Config.current.protection().enabled() ? plugin.claims.colonyAt(e.getRightClicked().getLocation()) : null; // the mod: a free spot only, for entities
        if (at != null && at.freePositions.contains(e.getRightClicked().getLocation().getBlock()) && at.permissions.rank(e.getPlayer().getUniqueId()) != dev.minecp.colony.Rank.HOSTILE) return;
        if (!allowed(e.getPlayer(), e.getRightClicked().getLocation(), Action.RIGHTCLICK_ENTITY)) e.setCancelled(true);
    }

    /** Taking or putting armor on an armor stand: its own event, not the entity click above. */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onArmorStand(PlayerArmorStandManipulateEvent e) {
        if (!allowed(e.getPlayer(), e.getRightClicked().getLocation(), Action.RIGHTCLICK_ENTITY)) e.setCancelled(true);
    }

    /**
     * Attacking a citizen or anything but a hostile mob, judged where the player stands, as the mod does; a citizen
     * also where it stands, so nobody can hit one from just outside the border. Lowest priority: before MineCP hands a
     * citizen's hit to its health. A colony's hostile players may attack its guards, as in the mod.
     */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOWEST)
    public void onAttack(EntityDamageByEntityEvent e) {
        Entity damager = e.getDamager() instanceof Projectile pr && pr.getShooter() instanceof Entity shooter ? shooter : e.getDamager();
        if (!(damager instanceof Player p) || e.getEntity() instanceof Enemy) return;
        boolean citizen = isCitizen(e.getEntity());
        Colony home = citizen ? plugin.colonyOfCitizen(e.getEntity()) : null;
        if (home != null && home.permissions.rank(p.getUniqueId()) == dev.minecp.colony.Rank.HOSTILE
                && home.jobOf(home.colonistOf(e.getEntity())) instanceof dev.minecp.job.Guard) return;
        if (!allowed(p, p.getLocation(), citizen ? Action.ATTACK_CITIZEN : Action.ATTACK_ENTITY)
                || citizen && !allowed(p, e.getEntity().getLocation(), Action.ATTACK_CITIZEN)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onHangingBreak(HangingBreakByEntityEvent e) {
        if (e.getRemover() instanceof Player p && !allowed(p, e.getEntity().getLocation(), Action.BREAK_BLOCKS)) e.setCancelled(true);
    }

    // ---- things that cross the border by themselves -----------------------------------------------------------

    /** Whether something starting at {@code from} would change a block at {@code to} that another colony claims. */
    private boolean crosses(Block from, Block to) {
        Colony c = Config.current.protection().enabled() ? plugin.claims.colonyAt(to.getLocation()) : null;
        return c != null && c != plugin.claims.colonyAt(from.getLocation());
    }

    /** A piston outside a colony can't push blocks in, pull them out, or reach in with its head. */
    private boolean pistonCrosses(Block piston, List<Block> moved, org.bukkit.block.BlockFace dir) {
        if (crosses(piston, piston.getRelative(dir))) return true;
        for (Block b : moved) // both neighbours: what the retract event calls its direction differs between versions
            if (crosses(piston, b) || crosses(piston, b.getRelative(dir)) || crosses(piston, b.getRelative(dir.getOppositeFace()))) return true;
        return false;
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onPistonExtend(BlockPistonExtendEvent e) {
        if (e.getBlocks().stream().anyMatch(b -> plugin.colonyAt(b) != null)) { e.setCancelled(true); return; } // a hut block can't be pushed off its spot
        if (pistonCrosses(e.getBlock(), e.getBlocks(), e.getDirection())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onPistonRetract(BlockPistonRetractEvent e) {
        if (e.getBlocks().stream().anyMatch(b -> plugin.colonyAt(b) != null)) { e.setCancelled(true); return; }
        if (pistonCrosses(e.getBlock(), e.getBlocks(), e.getDirection())) e.setCancelled(true);
    }

    /** Water and lava flowing in. */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onFlow(BlockFromToEvent e) {
        if (crosses(e.getBlock(), e.getToBlock())) e.setCancelled(true);
    }

    /** Fire spreading in (and grass, vines and the like, which also spread). */
    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onSpread(BlockSpreadEvent e) {
        if (crosses(e.getSource(), e.getBlock())) e.setCancelled(true);
    }

    // ---- explosions -------------------------------------------------------------------------------------------

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        keepColonyBlocks(e.blockList(), e.getLocation().getBlock());
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(BlockExplodeEvent e) {
        keepColonyBlocks(e.blockList(), e.getBlock());
    }

    private void keepColonyBlocks(List<Block> blocks, Block at) {
        Colony c = Config.current.protection().explosions() == Config.Explosions.NOTHING ? plugin.claims.colonyAt(at.getLocation()) : null; // the mod logs only explosions it stops
        if (c != null) c.permissions.refused(new dev.minecp.colony.Permissions.Refusal(null, "-", null, at));
        // Hut blocks (a Town Hall not founded yet too), graves and decoration controllers always survive; the rest of the claim as config.yml says.
        blocks.removeIf(b -> plugin.colonyAt(b) != null || Founding.pendingAt(b) != null || plugin.graveColony(b) != null || DecorationController.is(b)
                || Config.current.protection().explosions() != Config.Explosions.EVERYTHING && plugin.claims.colonyAt(b.getLocation()) != null);
    }

    @EventHandler(ignoreCancelled = true, priority = EventPriority.LOW)
    public void onBlast(EntityDamageEvent e) {
        var cause = e.getCause();
        if (cause != EntityDamageEvent.DamageCause.BLOCK_EXPLOSION && cause != EntityDamageEvent.DamageCause.ENTITY_EXPLOSION) return;
        Entity hit = e.getEntity();
        boolean spare = switch (Config.current.protection().explosions()) {
            case EVERYTHING, ENTITIES -> false;
            case PLAYERS -> !(hit instanceof Enemy) || hit instanceof Llama; // the mod's test, llamas included
            case NOTHING -> true;
        };
        if (spare && !(hit instanceof Player) && plugin.claims.colonyAt(hit.getLocation()) != null) e.setCancelled(true);
    }

    /**
     * Whether right-clicking the block does something (buttons, levers, beds, workstations...). Paper deprecates this
     * for missing item-defined interactions, with no replacement; it covers the blocks the mod's RIGHTCLICK_BLOCK guards.
     * shortcut: the warning is suppressed because there is no replacement yet; on each Paper update, check for one
     * (an API saying whether a block reacts to a right-click) and switch to it. A hand-kept block list was turned down,
     * as it needs updating for every new block.
     */
    @SuppressWarnings("deprecation")
    static boolean interactable(org.bukkit.block.Block b) {
        return b.getType().isInteractable();
    }
}
