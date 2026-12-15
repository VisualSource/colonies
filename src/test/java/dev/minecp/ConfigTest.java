package dev.minecp;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.*;

/** config.yml and {@link Config#read} agree on every key and default, and the limits hold. */
class ConfigTest {
    /** A config that notes every key asked for. */
    private static final class Recording extends YamlConfiguration {
        final Set<String> asked = new TreeSet<>();

        @Override
        public Object get(String path, Object def) {
            asked.add(path);
            return super.get(path, def);
        }
    }

    private static Recording shipped() throws Exception {
        Recording cfg = new Recording();
        try (var in = ConfigTest.class.getClassLoader().getResourceAsStream("config.yml")) {
            assertNotNull(in, "config.yml is a resource");
            cfg.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        return cfg;
    }

    @Test
    void everyKeyReadIsShippedAndEveryShippedKeyIsRead() throws Exception {
        Recording cfg = shipped();
        cfg.asked.clear();
        Config.read(cfg, w -> fail("the shipped config warns: " + w));
        Set<String> asked = new TreeSet<>(cfg.asked);
        asked.removeIf(cfg::isConfigurationSection); // the sections passed through on the way to a key
        Set<String> leaves = new TreeSet<>();
        for (String key : cfg.getKeys(true))
            if (!cfg.isConfigurationSection(key) && !key.startsWith("commands.")) leaves.add(key); // Commands reads those itself
        Set<String> misspelt = new TreeSet<>(asked);
        misspelt.removeAll(leaves);
        assertEquals(Set.of(), misspelt, "read but not in config.yml");
        Set<String> unread = new TreeSet<>(leaves);
        unread.removeAll(asked);
        assertEquals(Set.of(), unread, "in config.yml but never read");
    }

    @Test
    void theDefaultsAreTheShippedValues() throws Exception {
        assertEquals(Config.read(shipped(), w -> {}), Config.read(new YamlConfiguration(), w -> {}));
    }

    @Test
    void valuesPastTheirLimitsAreClamped() {
        Config high = Config.with("""
                raids:
                  difficulty: 99
                  max-raiders: 1
                gameplay:
                  food-modifier: 0
                citizens:
                  initial-amount: 50
                colonies:
                  max-distance-from-spawn: 10
                """);
        assertEquals(10, high.raids().difficulty());
        assertEquals(6, high.raids().maxRaiders());
        assertEquals(0.1, high.gameplay().foodModifier());
        assertEquals(10, high.citizens().initialAmount());
        assertEquals(1000, high.colonies().maxFromSpawn());
    }

    @Test
    void aBadValueWarnsAndFallsBack() {
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("protection.explosions", "some");
        List<String> warnings = new ArrayList<>();
        Config c = Config.read(cfg, warnings::add);
        assertEquals(Config.Explosions.EVERYTHING, c.protection().explosions());
        assertEquals(1, warnings.size(), warnings.toString());
    }
}
