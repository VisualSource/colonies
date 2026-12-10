package dev.minecp.citizen;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;

/**
 * A disease, read as the mod's DiseasesListener reads them: every data pack's {@code colony/diseases/*.json} (any
 * namespace), each with a name, a rarity (its weight among the diseases) and its cure items, one of each, which the
 * sick citizen must have in its own inventory to get well. The plugin's own data pack carries the mod's three; with no
 * data pack offering any (that one disabled), the plugin uses those three.
 */
public final class Disease {
    public final String id;   // "minecolonies:influenza": saved with a sick citizen
    public final String label;
    final int rarity;
    public final List<Material> cures;

    Disease(String id, String label, int rarity, List<Material> cures) {
        this.id = id;
        this.label = label;
        this.rarity = rarity;
        this.cures = List.copyOf(cures);
    }

    /** The mod's own diseases (its data/minecolonies/colony/diseases). */
    static final List<Disease> DEFAULTS = List.of(
            new Disease("minecolonies:influenza", "influenza", 100, List.of(Material.CARROT, Material.POTATO)),
            new Disease("minecolonies:measles", "measles", 10, List.of(Material.POPPY, Material.DANDELION, Material.KELP)),
            new Disease("minecolonies:smallpox", "smallpox", 1, List.of(Material.HONEY_BOTTLE, Material.GOLDEN_APPLE)));

    private static List<Disease> loaded; // the data packs', read on first use and again after a reload

    /** Every disease: the data packs', else {@link #DEFAULTS}. */
    public static List<Disease> all() {
        if (loaded == null) {
            if (org.bukkit.Bukkit.getServer() == null) return DEFAULTS; // no server: the unit tests
            loaded = read();
        }
        return loaded.isEmpty() ? DEFAULTS : loaded;
    }

    /** The data packs changed (/minecraft:reload): read them again on next use, as the mod's listener does. */
    public static void reload() {
        loaded = null;
    }

    /** A disease by its saved id, or by the enum name saves before 1.4.0 used ("INFLUENZA"); null if no pack has it any more. */
    public static Disease byId(String id) {
        String key = id.contains(":") ? id : "minecolonies:" + id.toLowerCase(java.util.Locale.ROOT);
        for (Disease d : all()) if (d.id.equals(key)) return d;
        return null;
    }

    /** A disease by weight (the mod's getRandomDisease). */
    public static Disease random() {
        return pick(all(), ThreadLocalRandom.current());
    }

    static Disease pick(List<Disease> from, Random rnd) {
        int total = 0;
        for (Disease d : from) total += d.rarity;
        int r = rnd.nextInt(total);
        for (Disease d : from) if ((r -= d.rarity) < 0) return d;
        return from.getFirst();
    }

    /**
     * One disease file, the mod's format: {"name": ..., "rarity": 10, "items": [{"item": "minecraft:poppy", "count": 1}]}.
     * Counts are read as 1, as the mod's. The name may be the mod's translation key ("com.minecolonies.coremod.diseases.measles"),
     * which a vanilla client can't show: its last part is used. @return null when it can't be used (no rarity, no known cure items).
     */
    static Disease parse(String id, String json) {
        JsonObject o = JsonParser.parseString(json).getAsJsonObject();
        int rarity = o.has("rarity") ? o.get("rarity").getAsInt() : 0;
        List<Material> cures = new ArrayList<>();
        if (o.has("items")) for (var e : o.getAsJsonArray("items")) {
            if (!e.isJsonObject() || !e.getAsJsonObject().has("item")) continue;
            Material m = Material.matchMaterial(e.getAsJsonObject().get("item").getAsString());
            if (m != null && !cures.contains(m)) cures.add(m);
        }
        if (rarity <= 0 || cures.isEmpty()) return null; // ours: a disease nobody can catch or cure is left out
        String name = o.has("name") ? o.get("name").getAsString() : id.substring(id.lastIndexOf('/') + 1);
        return new Disease(id, name.substring(name.lastIndexOf('.') + 1).replace('_', ' '), rarity, cures);
    }

    /** Every enabled data pack's diseases, in the server's resource order (a later pack's file of the same id wins). */
    private static List<Disease> read() {
        List<Disease> out = new ArrayList<>();
        var log = org.bukkit.plugin.java.JavaPlugin.getProvidingPlugin(Disease.class).getLogger();
        var found = net.minecraft.server.MinecraftServer.getServer().getResourceManager()
                .listResources("colony/diseases", f -> f.getPath().endsWith(".json"));
        for (var e : found.entrySet()) {
            String path = e.getKey().getPath();
            String id = e.getKey().getNamespace() + ":" + path.substring("colony/diseases/".length(), path.length() - ".json".length());
            try (var reader = e.getValue().openAsReader()) {
                Disease d = parse(id, reader.lines().collect(java.util.stream.Collectors.joining("\n")));
                if (d != null) out.add(d);
                else log.warning("Disease " + id + " left out: it needs a rarity above 0 and at least one known cure item.");
            } catch (Exception ex) {
                log.warning("Disease " + id + " left out: " + ex.getMessage());
            }
        }
        return out;
    }

    /** One of each cure item in {@code inv}. */
    public boolean curedBy(org.bukkit.inventory.Inventory inv) {
        if (inv == null) return false;
        for (Material m : cures) if (!inv.contains(m)) return false;
        return true;
    }

    /** "a carrot and a potato". */
    public String cureLabel() {
        List<String> names = cures.stream().map(m -> "a " + m.name().toLowerCase().replace('_', ' ')).toList();
        return names.size() == 1 ? names.getFirst()
                : String.join(", ", names.subList(0, names.size() - 1)) + " and " + names.getLast();
    }
}
