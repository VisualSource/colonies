package dev.minecp.colony;

import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * One description of a saved object's fields, run both ways: each call names a key once and takes the field's value.
 * Writing, it saves the value and returns it; reading, it returns the saved one. So {@code level = io.integer("level", level)}
 * both saves and loads a field, and a field can't be saved but not loaded.
 * <p>
 * Two forms per type. Without a default the key is always written, and a save without it keeps the value passed in
 * (the field's starting value). With a default it is written only when the value differs, and read back as the default.
 * Hut references wait, while reading, until {@link #done} gives the colony: a hut may refer to one read after it.
 */
public final class Keys {
    private final ConfigurationSection s;
    private final boolean reading;
    private final Colony colony; // writing: for hut references (none in a grave's copy of a citizen)
    private final List<Consumer<Colony>> pending = new ArrayList<>(); // reading: hut references, set by done

    private Keys(ConfigurationSection s, boolean reading, Colony colony) {
        this.s = s;
        this.reading = reading;
        this.colony = colony;
    }

    /** Saves into {@code s}; {@code colony} gives hut references their numbers. */
    public static Keys writer(ConfigurationSection s, Colony colony) {
        return new Keys(s, false, colony);
    }

    /** Loads from {@code s}; call {@link #done} once the colony's huts are all there. */
    public static Keys reader(ConfigurationSection s) {
        return new Keys(s, true, null);
    }

    public boolean reading() {
        return reading;
    }

    /** The section itself, for what has no type here yet. */
    public ConfigurationSection section() {
        return s;
    }

    /** Reading: sets the hut references read so far, from {@code colony}'s huts. */
    public void done(Colony colony) {
        pending.forEach(p -> p.accept(colony));
        pending.clear();
    }

    public int integer(String key, int value) {
        if (reading()) return s.contains(key) ? s.getInt(key) : value;
        s.set(key, value);
        return value;
    }

    public int integer(String key, int value, int dflt) {
        if (reading()) return s.getInt(key, dflt);
        if (value != dflt) s.set(key, value);
        return value;
    }

    public long number(String key, long value) {
        if (reading()) return s.contains(key) ? s.getLong(key) : value;
        s.set(key, value);
        return value;
    }

    public long number(String key, long value, long dflt) {
        if (reading()) return s.getLong(key, dflt);
        if (value != dflt) s.set(key, value);
        return value;
    }

    public double decimal(String key, double value) {
        if (reading()) return s.contains(key) ? s.getDouble(key) : value;
        s.set(key, value);
        return value;
    }

    public boolean bool(String key, boolean value) {
        if (reading()) return s.contains(key) ? s.getBoolean(key) : value;
        s.set(key, value);
        return value;
    }

    public boolean bool(String key, boolean value, boolean dflt) {
        if (reading()) return s.getBoolean(key, dflt);
        if (value != dflt) s.set(key, value);
        return value;
    }

    public String string(String key, String value) {
        if (reading()) return s.contains(key) ? s.getString(key) : value;
        s.set(key, value);
        return value;
    }

    public String string(String key, String value, String dflt) {
        if (reading()) return s.getString(key, dflt);
        if (!Objects.equals(value, dflt)) s.set(key, value);
        return value;
    }

    /** By its name. */
    public <E extends Enum<E>> E enumOf(String key, Class<E> type, E value, E dflt) {
        if (reading()) {
            String name = s.getString(key);
            return name == null ? dflt : Enum.valueOf(type, name); // a bad name throws: Saves skips the colony and keeps its file
        }
        if (value != dflt) s.set(key, value.name());
        return value;
    }

    /** By its name; a material this version doesn't have reads as the default. */
    public Material material(String key, Material value, Material dflt) {
        if (reading()) {
            Material m = Material.matchMaterial(s.getString(key, ""));
            return m != null ? m : dflt;
        }
        if (value != dflt) s.set(key, value.name());
        return value;
    }

    /** Blocks as spots; reading adds those whose world is loaded. {@code ifAny}: an empty one isn't written. */
    public void spots(String key, Collection<Block> blocks, boolean ifAny) {
        if (reading()) {
            for (String p : s.getStringList(key)) if (ColonyStore.spotAt(p) instanceof Block b) blocks.add(b);
            return;
        }
        if (!ifAny || !blocks.isEmpty()) s.set(key, blocks.stream().map(ColonyStore::spot).toList());
    }

    /** Materials by name; reading adds those this version has. */
    public void materials(String key, Collection<Material> materials) {
        if (reading()) {
            for (String m : s.getStringList(key)) if (Material.matchMaterial(m) instanceof Material x) materials.add(x);
            return;
        }
        s.set(key, materials.stream().map(Material::name).toList());
    }

    /** A list of strings: reading, the saved one (empty if none). {@code ifAny}: an empty one isn't written. */
    public List<String> strings(String key, List<String> value, boolean ifAny) {
        if (reading()) return s.getStringList(key);
        if (!ifAny || !value.isEmpty()) s.set(key, value);
        return value;
    }

    /** A list of numbers: reading, the saved one (empty if none). */
    public List<Integer> integers(String key, List<Integer> value) {
        if (reading()) return s.getIntegerList(key);
        s.set(key, value);
        return value;
    }

    /** Whole numbers; reading adds the saved ones. {@code ifAny}: an empty one isn't written. */
    public void longs(String key, Collection<Long> values, boolean ifAny) {
        if (reading()) {
            values.addAll(s.getLongList(key));
            return;
        }
        if (!ifAny || !values.isEmpty()) s.set(key, List.copyOf(values));
    }

    /** String pairs as a section; an empty map isn't written. Reading adds the saved pairs. */
    public void map(String key, Map<String, String> map) {
        if (reading()) {
            var m = s.getConfigurationSection(key);
            if (m != null) for (String k : m.getKeys(false)) map.put(k, m.getString(k));
            return;
        }
        if (!map.isEmpty()) s.createSection(key, map);
    }

    /** A hut, by its place in the colony's hut list (Colony.hutIndex); none isn't written. Reading sets it at {@link #done}. */
    public void hut(String key, Hut value, Consumer<Hut> set) {
        if (reading()) {
            int i = s.getInt(key, -1);
            pending.add(c -> set.accept(c.hutByIndex(i)));
            return;
        }
        if (value != null) s.set(key, colony.hutIndex(value));
    }

    /** Huts by their places; reading adds, at {@link #done}, those still there. */
    public void huts(String key, Collection<Hut> huts) {
        if (reading()) {
            List<Integer> saved = s.getIntegerList(key);
            pending.add(c -> { for (int i : saved) if (c.hutByIndex(i) instanceof Hut h) huts.add(h); });
            return;
        }
        s.set(key, huts.stream().map(colony::hutIndex).toList());
    }

    /** Something that saves itself into its own section: written always, read if there. */
    public void section(String key, Consumer<ConfigurationSection> save, Consumer<ConfigurationSection> load) {
        if (reading()) {
            if (s.isConfigurationSection(key)) load.accept(s.getConfigurationSection(key));
            return;
        }
        save.accept(s.createSection(key));
    }
}
