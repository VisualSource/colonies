package dev.minecp.colony;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Which colony owns each claimed chunk, from every colony's {@link Colony#claims()}. */
public final class ClaimMap {
    private Map<UUID, Map<Long, Colony>> owners = new HashMap<>(); // by world, then chunk (Claims.key)
    private int version; // goes up on every update (Border redraws)

    /**
     * Works the owners out again after any colony's claims changed. As in the mod, a chunk stays with the colony that
     * claimed it first: a colony's first chunks are always its own (no colony can be founded where they would overlap),
     * chunks a colony already held stay its own (saved, so also after a restart), and only new claims are shared out, the older colony first.
     */
    public void update(Collection<Colony> colonies) {
        version++;
        Map<UUID, Map<Long, Colony>> old = owners;
        owners = new HashMap<>();
        for (Colony c : colonies) for (long k : Claims.core(c)) chunks(c).put(k, c);
        for (Colony c : colonies) {
            var held = old.getOrDefault(world(c).getUID(), Map.of());
            for (long k : c.claims()) if (held.get(k) == c || c.heldOnLoad.contains(k)) chunks(c).putIfAbsent(k, c);
            c.heldOnLoad.clear(); // from now on what it holds is in the map
        }
        // Claims nobody held yet go by founding date (as do contested ones in saves from before 1.4.0, which didn't keep owners).
        colonies.stream().sorted(Comparator.comparingLong(c -> c.founded))
                .forEach(c -> { for (long k : c.claims()) chunks(c).putIfAbsent(k, c); });
    }

    private Map<Long, Colony> chunks(Colony c) {
        return owners.computeIfAbsent(world(c).getUID(), w -> new HashMap<>());
    }

    private static World world(Colony c) {
        return c.world();
    }

    public int version() {
        return version;
    }

    /** The colony owning this chunk, or null. */
    public Colony colonyAt(World world, int chunkX, int chunkZ) {
        var chunks = owners.get(world.getUID());
        return chunks == null ? null : chunks.get(Claims.key(chunkX, chunkZ));
    }

    /** The colony whose land {@code at} is on, or null. */
    public Colony colonyAt(Location at) {
        return colonyAt(at.getWorld(), at.getBlockX() >> 4, at.getBlockZ() >> 4);
    }

    /** The chunks {@code c} owns (Claims.key), for its save. */
    java.util.List<Long> heldBy(Colony c) {
        return owners.getOrDefault(world(c).getUID(), Map.of()).entrySet().stream().filter(e -> e.getValue() == c).map(Map.Entry::getKey).toList();
    }

    /** Whether every chunk under a building's box (minX, maxX+1, minZ, maxZ+1) is {@code c}'s. */
    public boolean ownsAll(Colony c, World world, int[] box) {
        for (long k : Claims.chunks(box)) if (colonyAt(world, Claims.x(k), Claims.z(k)) != c) return false;
        return true;
    }

    // The mod's minDistanceFromWorldSpawn and maxDistanceFromWorldSpawn defaults, across (x and z).
    public static int minFromSpawn = 0, maxFromSpawn = 30_000;
    public static boolean otherDimensions = true; // the mod's allowOtherDimColonies (config)

    /**
     * Why a new colony can't be founded at {@code at} (the mod's rules): too near or far from the world's spawn, too
     * near another colony's center, or its first chunks are claimed.
     */
    public String foundingProblem(Block at, Collection<Colony> colonies) {
        if (!otherDimensions && at.getWorld().getEnvironment() != org.bukkit.World.Environment.NORMAL) return "Colonies can only be founded in the overworld.";
        var spawn = at.getWorld().getSpawnLocation();
        double fromSpawn = Math.hypot(at.getX() - spawn.getBlockX(), at.getZ() - spawn.getBlockZ());
        if (fromSpawn < minFromSpawn) return "Too close to the world's spawn: go " + (int) Math.ceil(minFromSpawn - fromSpawn) + " blocks farther.";
        if (fromSpawn > maxFromSpawn) return "Too far from the world's spawn: come " + (int) Math.ceil(fromSpawn - maxFromSpawn) + " blocks closer.";
        int range = Math.max(Claims.minDistance, Claims.initialSize) * 16; // the mod's isFarEnoughFromColonies
        for (Colony c : colonies) {
            Block centre = c.center;
            if (centre.getWorld().equals(at.getWorld()) && centre.getLocation().distance(at.getLocation()) < range)
                return "Too close to " + c.name + ": colonies must be at least " + range + " blocks apart (" + Math.max(100, range - (int) centre.getLocation().distance(at.getLocation())) + " more to go).";
        }
        int cx = at.getX() >> 4, cz = at.getZ() >> 4, r = Claims.initialSize;
        for (int x = cx - r; x <= cx + r; x++) for (int z = cz - r; z <= cz + r; z++) {
            Colony c = colonyAt(at.getWorld(), x, z);
            if (c != null) return "A colony here would claim land " + c.name + " already claims.";
        }
        return null;
    }
}
