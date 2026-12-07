package dev.minecp.colony;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** A colony's members, their ranks, and what each rank may do (the mod's {@code Permissions}). */
public final class Permissions {
    /** A member: the name is kept for menus, as the player may be offline. */
    public record Member(String name, Rank rank) {}

    /** A refused attempt in the colony (the mod's PermissionEvent): who (null for an explosion), what (null: an explosion), where. */
    public record Refusal(UUID player, String name, Action action, org.bukkit.block.Block at) {}

    private static final int MAX_REFUSALS = 100; // the mod's MAX_COLONY_EVENTS
    private final java.util.LinkedList<Refusal> refusals = new java.util.LinkedList<>(); // oldest first; not saved, as the mod's

    private UUID owner; // null: abandoned
    private final Map<UUID, Member> members = new LinkedHashMap<>(); // everyone but the owner and neutral players
    private final Map<Rank, Set<Action>> actions = new EnumMap<>(Rank.class);

    Permissions(UUID owner) {
        this.owner = owner;
        for (Rank r : Rank.values()) actions.put(r, r.defaults());
    }

    void owner(UUID owner) {
        this.owner = owner;
    }

    public Rank rank(UUID player) {
        if (player.equals(owner)) return Rank.OWNER;
        Member m = members.get(player);
        return m == null ? Rank.NEUTRAL : m.rank();
    }

    public boolean has(Rank rank, Action action) {
        // The owner can always reach the menus and these settings, whatever was saved (the mod's upgradePermissions).
        if (rank == Rank.OWNER && (action == Action.ACCESS_HUTS || action == Action.MANAGE_HUTS || action == Action.EDIT_PERMISSIONS)) return true;
        if (rank == Rank.NEUTRAL && (action == Action.EDIT_PERMISSIONS || action == Action.TELEPORT_TO_COLONY)) return false; // as the mod
        return actions.get(rank).contains(action) || fullyAbandoned() && !CLOSED_WHEN_ABANDONED.contains(action);
    }

    /**
     * What stays closed in a fully abandoned colony: the mod's fullyAbandonedPermissionsFlag leaves out the first four
     * (and its EXPLODE, which no rank has). Ours: messages too, as the mod sends a colony's only to players near it, and
     * ours go to whoever online may receive them, which would be everyone.
     */
    static final Set<Action> CLOSED_WHEN_ABANDONED = EnumSet.of(Action.EDIT_PERMISSIONS, Action.MANAGE_HUTS,
            Action.TELEPORT_TO_COLONY, Action.RALLY_GUARDS, Action.RECEIVE_MESSAGES);

    /**
     * Fully abandoned (the mod's): no owner and no officer left. Everyone, of any rank, may then do anything there but
     * what {@link #CLOSED_WHEN_ABANDONED} keeps closed (the map actions are open, as the mod's). Ours is worked out each time; the mod's flag is checked when ranks change.
     */
    public boolean fullyAbandoned() {
        return owner == null && members.values().stream().noneMatch(m -> m.rank() == Rank.OFFICER);
    }

    /** Whether {@code p} may do this here; an operator in creative mode gets the mod's OP actions on top of their rank. */
    public boolean has(Player p, Action action) {
        return has(rank(p.getUniqueId()), action)
                || p.hasPermission("minecp.admin") && p.getGameMode() == GameMode.CREATIVE && Rank.OP.contains(action);
    }

    public Map<UUID, Member> members() {
        return Map.copyOf(members);
    }

    /** Sets a player's rank; neutral removes them. The owner's rank can't change. @return false for the owner. */
    public boolean setRank(UUID player, String name, Rank rank) {
        if (player.equals(owner) || rank == Rank.OWNER) return false;
        if (rank == Rank.NEUTRAL) members.remove(player);
        else {
            members.put(player, new Member(name, rank));
            refusals.removeIf(r -> player.equals(r.player())); // the mod's removePermissionEvents
        }
        return true;
    }

    /**
     * Adds a player who has played on this server, by name, at a member rank. @return why not, or null when added.
     * (The mod looks players up in its profile cache too.)
     */
    public String add(String name, Rank rank) {
        var target = Bukkit.getOfflinePlayerIfCached(name); // no web lookup
        if (target == null) return "No player called " + name + " has played on this server.";
        return setRank(target.getUniqueId(), target.getName(), rank) ? null : "That's the owner.";
    }

    /** Whether this player is a member (owner, officer or friend): hostile players are listed but aren't members. */
    public boolean isMember(UUID player) {
        Rank r = rank(player);
        return r != Rank.NEUTRAL && r != Rank.HOSTILE;
    }

    /** Logs a refusal for the town hall's list, once for the same who, what and where, keeping the last 100. */
    public void refused(Refusal r) {
        if (refusals.contains(r)) return;
        if (refusals.size() >= MAX_REFUSALS) refusals.removeFirst();
        refusals.add(r);
    }

    /** The refusals, newest first. */
    public java.util.List<Refusal> refusals() {
        return refusals.reversed();
    }

    public void allow(Rank rank, Action action, boolean on) {
        if (on) actions.get(rank).add(action);
        else actions.get(rank).remove(action);
    }

    void save(ConfigurationSection s) {
        members.forEach((id, m) -> {
            s.set("members." + id + ".name", m.name());
            s.set("members." + id + ".rank", m.rank().name());
        });
        actions.forEach((r, set) -> s.set("ranks." + r.name(), set.stream().map(Enum::name).toList()));
        s.set("ranks-known", java.util.Arrays.stream(Action.values()).map(Enum::name).toList());
    }

    void load(ConfigurationSection s) {
        var ms = s.getConfigurationSection("members");
        if (ms != null) for (String id : ms.getKeys(false))
            members.put(UUID.fromString(id), new Member(ms.getString(id + ".name", "?"), Rank.valueOf(ms.getString(id + ".rank", "FRIEND"))));
        var rs = s.getConfigurationSection("ranks");
        // Actions newer than the save (before 1.4.0 no list was saved: the map actions are new) start at their defaults.
        Set<String> known = new java.util.HashSet<>(s.getStringList("ranks-known"));
        if (known.isEmpty()) for (Action a : Action.values()) if (a != Action.MAP_BORDER && a != Action.MAP_DEATHS) known.add(a.name());
        if (rs != null) for (String r : rs.getKeys(false)) {
            Rank rank = Rank.valueOf(r);
            Set<Action> set = EnumSet.noneOf(Action.class);
            for (String a : rs.getStringList(r)) set.add(Action.valueOf(a));
            for (Action a : rank.defaults()) if (!known.contains(a.name())) set.add(a);
            actions.put(rank, set);
        }
    }
}
