package dev.minecp.citizen;

import org.bukkit.configuration.ConfigurationSection;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * A citizen's family (the mod's CitizenData family fields): its partner, children and siblings by id (dead ones are
 * forgotten), its two parents by name ("" for none; they stay after death, as the mod's). Saved with the citizen.
 */
public final class Family {
    public UUID partner;
    public final Set<UUID> children = new LinkedHashSet<>(), siblings = new LinkedHashSet<>();
    public final String[] parents = {"", ""};

    /** Whether {@code o} is its partner, child, sibling or parent (the mod's isRelatedTo). */
    public boolean relatedTo(Colonist o) {
        return siblings.contains(o.id) || children.contains(o.id) || o.id.equals(partner) || parents[0].equals(o.name) || parents[1].equals(o.name);
    }

    /** {@code dead} died: no longer its partner, child or sibling (the mod's onDeath). */
    public void forget(UUID dead) {
        children.remove(dead);
        siblings.remove(dead);
        if (dead.equals(partner)) partner = null;
    }

    /**
     * {@code child} is born to {@code first} and {@code second} (either may be null), as the mod's trySpawnChild: two
     * parents become partners, the child takes their children as its siblings and they it, and it knows them by name.
     */
    public static void born(Colonist child, Colonist first, Colonist second, Collection<Colonist> living) {
        if (first != null && second != null) { first.family.partner = second.id; second.family.partner = first.id; }
        for (Colonist parent : java.util.Arrays.asList(first, second)) {
            if (parent == null) continue;
            child.family.siblings.addAll(parent.family.children);
            parent.family.children.add(child.id);
        }
        child.family.parents[0] = first == null ? "" : first.name;
        child.family.parents[1] = second == null ? "" : second.name;
        for (Colonist c : living) if (child.family.siblings.contains(c.id)) c.family.siblings.add(child.id);
    }

    public void save(ConfigurationSection cs) {
        if (partner != null) cs.set("partner", partner.toString());
        if (!children.isEmpty()) cs.set("children", children.stream().map(UUID::toString).toList());
        if (!siblings.isEmpty()) cs.set("siblings", siblings.stream().map(UUID::toString).toList());
        if (!parents[0].isEmpty() || !parents[1].isEmpty()) cs.set("parents", List.of(parents));
    }

    /** Absent before 1.4.0, when none was kept: then it has none. */
    public void load(ConfigurationSection cs) {
        if (cs.isString("partner")) partner = UUID.fromString(cs.getString("partner"));
        cs.getStringList("children").forEach(k -> children.add(UUID.fromString(k)));
        cs.getStringList("siblings").forEach(k -> siblings.add(UUID.fromString(k)));
        List<String> names = cs.getStringList("parents");
        for (int i = 0; i < Math.min(2, names.size()); i++) parents[i] = names.get(i);
    }
}
