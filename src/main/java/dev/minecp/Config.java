package dev.minecp;

import dev.minecp.citizen.Colonist;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * config.yml, read once at startup: every key, its default (MineColonies' where it has one) and its limits live in
 * {@link #read}. One section of the file per record. {@code commands:} isn't here: {@link Commands} reads it as each runs.
 */
public record Config(Claims claims, ChunkLoading chunkLoading, Protection protection, boolean pvp, int luckyOreChance,
                     Raids raids, Research research, Colonies colonies, Gameplay gameplay, Citizens citizens) {

    /** In chunks: claimed each way at founding, from another town hall, and at most from its own. */
    public record Claims(int initialSize, int minDistance, int maxSize) {}

    public record ChunkLoading(boolean enabled, int minutes, int strictness) {}

    public record Protection(boolean enabled, Explosions explosions) {}

    /** What explosions may damage inside a colony (the mod's turnOffExplosionsInColonies); players are always hurt. */
    public enum Explosions { EVERYTHING, ENTITIES, PLAYERS, NOTHING }

    public record Raids(boolean enabled, int difficulty, int maxRaiders, int averageNights, int minimumNights,
                        boolean breakDoors, boolean breakBlocks, boolean skyRaiders) {}

    /** {@code resetItem}: what undoing a research costs, null for the ancient tome. */
    public record Research(boolean creativeCompletion, Material resetItem, int resetCount) {}

    public record Colonies(boolean otherDimensions, boolean infinite, int minFromSpawn, int maxFromSpawn) {}

    public record Gameplay(int maxTreeSize, double foodModifier, boolean alwaysWorkInRain, double guardDamageMultiplier,
                           double guardHealthMultiplier, boolean mobsAttackCitizens, boolean infiniteSupplies, boolean noSupplyRestrictions) {}

    /** The names and skins are added to the built-in ones. */
    public record Citizens(int initialAmount, int maxPerColony, int diseaseModifier, boolean alwaysShowNames,
                           List<String> femaleNames, List<String> maleNames, List<String> lastNames, List<Colonist.Skin> skins) {}

    /** The one in use: config.yml's from startup on, every default before that (and in unit tests). */
    public static Config current = read(new YamlConfiguration(), warning -> {});

    /**
     * Every setting from {@code cfg}, the default where it's missing, clamped to its limits; {@code warn} says what was
     * wrong. Each is the mod's server setting named beside it, with its default and range unless noted.
     */
    static Config read(ConfigurationSection cfg, Consumer<String> warn) {
        var explosions = Explosions.EVERYTHING; // ours: vanilla; the mod defaults to ENTITIES
        try {
            explosions = Explosions.valueOf(cfg.getString("protection.explosions", "everything").toUpperCase());
        } catch (IllegalArgumentException e) {
            warn.accept("protection.explosions must be everything, entities, players or nothing; using everything.");
        }
        String resetName = cfg.getString("research.reset-cost.item", "ancient_tome");
        Material resetItem = resetName.equals("ancient_tome") ? null : Material.matchMaterial(resetName);
        if (!resetName.equals("ancient_tome") && (resetItem == null || !resetItem.isItem())) {
            warn.accept("research.reset-cost.item isn't an item; using ancient_tome.");
            resetItem = null;
        }
        return new Config(
                new Claims(
                        cfg.getInt("claims.initial-size", 4),                                   // initialColonySize
                        cfg.getInt("claims.min-distance", 8),                                   // minColonyDistance
                        cfg.getInt("claims.max-size", 20)),                                     // maxColonySize
                new ChunkLoading(
                        cfg.getBoolean("chunk-loading.enabled", true),                          // forceLoadColony
                        Math.clamp(cfg.getInt("chunk-loading.minutes", 20), 1, 1440),           // loadtime
                        Math.clamp(cfg.getInt("chunk-loading.strictness", 3), 1, 15)),          // colonyloadstrictness
                new Protection(
                        cfg.getBoolean("protection.enabled", true),                             // enablecolonyprotection
                        explosions),
                cfg.getBoolean("pvp.enabled", false),                                           // pvp_mode
                Math.clamp(cfg.getInt("miner.lucky-ore-chance", 1), 0, 100),                    // luckyBlockChance
                new Raids(
                        cfg.getBoolean("raids.enabled", true),                                  // enableColonyRaids
                        Math.clamp(cfg.getInt("raids.difficulty", 5), 0, 10),                   // raidDifficulty
                        Math.clamp(cfg.getInt("raids.max-raiders", 80), 6, 400),                // maxRaiders
                        Math.clamp(cfg.getInt("raids.average-nights", 14), 1, 50),              // averageNumberOfNightsBetweenRaids
                        Math.clamp(cfg.getInt("raids.minimum-nights", 10), 1, 30),              // minimumNumberOfNightsBetweenRaids
                        cfg.getBoolean("raids.break-doors", true),                              // raidersbreakdoors
                        cfg.getBoolean("raids.break-blocks", true),                             // raidersbreakblocks
                        cfg.getBoolean("raids.sky-raiders", false)),                            // skyRaiders
                new Research(
                        cfg.getBoolean("research.creative-completion", true),                   // researchCreativeCompletion
                        resetItem,                                                              // ours: the mod always takes an ancient tome
                        Math.max(0, cfg.getInt("research.reset-cost.amount", 1))),
                new Colonies(
                        cfg.getBoolean("colonies.other-dimensions", true),                      // allowOtherDimColonies
                        cfg.getBoolean("colonies.infinite", false),                             // allowInfiniteColonies
                        Math.clamp(cfg.getInt("colonies.min-distance-from-spawn", 0), 0, 1000), // minDistanceFromWorldSpawn
                        Math.max(1000, cfg.getInt("colonies.max-distance-from-spawn", 30_000))),// maxDistanceFromWorldSpawn
                new Gameplay(
                        Math.clamp(cfg.getInt("gameplay.max-tree-size", 400), 1, 1000),         // maxTreeSize
                        Math.clamp(cfg.getDouble("gameplay.food-modifier", 1), 0.1, 100),       // foodModifier
                        cfg.getBoolean("gameplay.workers-always-work-in-rain", false),          // workersAlwaysWorkInRain
                        Math.clamp(cfg.getDouble("gameplay.guard-damage-multiplier", 1), 0.1, 15), // guardDamageMultiplier
                        Math.clamp(cfg.getDouble("gameplay.guard-health-multiplier", 1), 0.1, 5),  // guardHealthMult
                        cfg.getBoolean("gameplay.mobs-attack-citizens", true),                  // mobAttackCitizens
                        cfg.getBoolean("gameplay.infinite-supplies", false),                    // allowInfiniteSupplyChests
                        cfg.getBoolean("gameplay.no-supply-placement-restrictions", false)),    // noSupplyPlacementRestrictions
                new Citizens(
                        Math.clamp(cfg.getInt("citizens.initial-amount", 4), 1, 10),            // initialCitizenAmount
                        Math.clamp(cfg.getInt("citizens.max-per-colony", 250), 25, 500),        // maxCitizenPerColony
                        Math.clamp(cfg.getInt("citizens.disease-modifier", 5), 1, 100),         // diseaseModifier
                        cfg.getBoolean("citizens.always-show-names", true),                     // alwaysRenderNameTag
                        names(cfg, "female"), names(cfg, "male"), names(cfg, "last"), skins(cfg, warn))); // ours
    }

    /** The shipped config.yml with {@code yaml}'s settings on top, as an admin would edit it (for tests). */
    public static Config with(String yaml) {
        YamlConfiguration cfg = new YamlConfiguration(), changes = new YamlConfiguration();
        try (var in = Config.class.getClassLoader().getResourceAsStream("config.yml")) {
            cfg.load(new InputStreamReader(java.util.Objects.requireNonNull(in, "config.yml is a resource"), StandardCharsets.UTF_8));
            changes.loadFromString(yaml);
        } catch (java.io.IOException | InvalidConfigurationException e) {
            throw new IllegalArgumentException(e);
        }
        for (String key : changes.getKeys(true)) if (!changes.isConfigurationSection(key)) cfg.set(key, changes.get(key));
        return read(cfg, warning -> {});
    }

    private static List<String> names(ConfigurationSection cfg, String list) {
        return cfg.getStringList("citizens.names." + list).stream().filter(n -> !n.isBlank()).map(String::strip).toList();
    }

    private static List<Colonist.Skin> skins(ConfigurationSection cfg, Consumer<String> warn) {
        List<Colonist.Skin> skins = new ArrayList<>();
        for (var m : cfg.getMapList("citizens.skins")) {
            String texture = String.valueOf(m.get("texture")).strip(), arms = String.valueOf(m.get("arms")), sex = String.valueOf(m.get("sex"));
            texture = texture.substring(texture.lastIndexOf('/') + 1).toLowerCase(); // the whole link works too
            if (!texture.matches("[0-9a-f]{32,64}") || !arms.matches("slim|wide") || !sex.matches("female|male")) {
                warn.accept("citizens.skins: skipping " + m + " (needs texture: <hash>, arms: slim or wide, sex: female or male).");
                continue;
            }
            skins.add(new Colonist.Skin(texture, arms.equals("slim"), sex.equals("female")));
        }
        return List.copyOf(skins);
    }
}
