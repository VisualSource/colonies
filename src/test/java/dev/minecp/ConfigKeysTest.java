package dev.minecp;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Every key the plugin reads is in the shipped config.yml, with the same default the code falls back to: a misspelt key
 * would be ignored without a word, and a default changed in one place only would differ by whether config.yml exists.
 */
class ConfigKeysTest {
    // cfg.getInt("key", default): the type, the key and the default as written
    private static final Pattern READ = Pattern.compile("cfg\\.get(Int|Double|Boolean|String)\\(\"([^\"]+)\", ([^)]+)\\)");

    @Test
    void everyKeyReadIsShippedWithTheSameDefault() throws Exception {
        String source = Files.readString(Path.of(System.getProperty("user.dir"), "../../src/main/java/dev/minecp/MineCP.java")); // tests run in build/test-run
        YamlConfiguration shipped = new YamlConfiguration();
        try (var in = getClass().getClassLoader().getResourceAsStream("config.yml")) {
            assertNotNull(in, "config.yml is a resource");
            shipped.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        int n = 0;
        for (var m = READ.matcher(source); m.find(); n++) {
            String type = m.group(1), key = m.group(2), fallback = m.group(3).startsWith("\"") ? m.group(3).replace("\"", "") : m.group(3).replace("_", "");
            assertTrue(shipped.contains(key), "config.yml has " + key);
            if (!m.group(3).matches("[-0-9._]+|true|false|\"[^\"]*\"")) continue; // a constant (Claims.initialSize): only the key is checked
            Object value = shipped.get(key);
            String expected = switch (type) {
                case "Double" -> String.valueOf(Double.parseDouble(fallback));
                default -> fallback;
            };
            String actual = type.equals("Double") ? String.valueOf(((Number) value).doubleValue()) : String.valueOf(value);
            assertEquals(expected, actual, key + ": config.yml and the code's default");
        }
        assertTrue(n >= 30, "the pattern still finds the reads: " + n);
    }
}
