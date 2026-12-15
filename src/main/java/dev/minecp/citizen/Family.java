package dev.minecp.citizen;

import org.bukkit.configuration.ConfigurationSection;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * A citizen's family (the mod's CitizenData family fields): its partner, children and siblings by id (dead ones are
 * forgotten), and its two parents (null for none; they stay after death, as the mod's). Saved with the citizen.
 */
public final class Family {
    public UUID partner;
    public final Set<UUID> children = new LinkedHashSet<>(), siblings = new LinkedHashSet<>();
    public final Kin[] parents = new Kin[2];

    /**
     * Another citizen, living or dead, by id, with the name it had for showing (names can repeat). The id is null when
     * unknown: the mourned in a save from before 1.4.0, kept by name.
     */
    public record Kin(UUID id, String name) {
        public static Kin of(Colonist c) {
            return c == null ? null : new Kin(c.id, c.name);
        }

        boolean is(Colonist c) {
            return id != null && id.equals(c.id);
        }

        /** "id name", or "? name" with no id. */
        String save() {
            return (id == null ? "?" : id.toString()) + " " + name;
        }

        /** As {@link #save}d; a 1.3.0 save's bare name (the mourned) has no id. Null for "". */
        static Kin load(String s) {
            if (s.isEmpty()) return null;
            int space = s.indexOf(' ');
            String first = space < 0 ? s : s.substring(0, space);
            if (first.equals("?")) return new Kin(null, s.substring(space + 1));
            try {
                return new Kin(UUID.fromString(first), s.substring(space + 1));
            } catch (IllegalArgumentException e) {
                return new Kin(null, s); // a name, saved before ids
            }
        }
    }

    /** Whether {@code o} is its partner, child, sibling or parent (the mod's isRelatedTo). */
    public boolean relatedTo(Colonist o) {
        return siblings.contains(o.id) || children.contains(o.id) || o.id.equals(partner) || isParent(parents[0], o) || isParent(parents[1], o);
    }

    private static boolean isParent(Kin parent, Colonist o) {
        return parent != null && parent.is(o);
    }


    /** {@code dead} died: no longer its partner, child or sibling (the mod's onDeath). */
    public void forget(UUID dead) {
        children.remove(dead);
        siblings.remove(dead);
        if (dead.equals(partner)) partner = null;
    }

    /**
     * {@code child} is born to {@code first} and {@code second} (either may be null), as the mod's trySpawnChild: two
     * parents become partners, the child takes their children as its siblings and they it, and it knows its parents.
     */
    public static void born(Colonist child, Colonist first, Colonist second, Collection<Colonist> living) {
        if (first != null && second != null) { first.family.partner = second.id; second.family.partner = first.id; }
        for (Colonist parent : java.util.Arrays.asList(first, second)) {
            if (parent == null) continue;
            child.family.siblings.addAll(parent.family.children);
            parent.family.children.add(child.id);
        }
        child.family.parents[0] = Kin.of(first);
        child.family.parents[1] = Kin.of(second);
        for (Colonist c : living) if (child.family.siblings.contains(c.id)) c.family.siblings.add(child.id);
    }

    public void save(ConfigurationSection cs) {
        if (partner != null) cs.set("partner", partner.toString());
        if (!children.isEmpty()) cs.set("children", children.stream().map(UUID::toString).toList());
        if (!siblings.isEmpty()) cs.set("siblings", siblings.stream().map(UUID::toString).toList());
        if (parents[0] != null || parents[1] != null)
            cs.set("parents", java.util.Arrays.stream(parents).map(k -> k == null ? "" : k.save()).toList());
    }

    /** Absent before 1.4.0, when none was kept: then it has none. */
    public void load(ConfigurationSection cs) {
        if (cs.isString("partner")) partner = UUID.fromString(cs.getString("partner"));
        cs.getStringList("children").forEach(k -> children.add(UUID.fromString(k)));
        cs.getStringList("siblings").forEach(k -> siblings.add(UUID.fromString(k)));
        List<String> saved = cs.getStringList("parents");
        for (int i = 0; i < Math.min(2, saved.size()); i++) parents[i] = Kin.load(saved.get(i));
    }
}
