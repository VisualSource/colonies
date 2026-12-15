package dev.minecp.colony;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** A save in a newer format than this plugin knows is refused before anything is read (Saves then leaves its file alone). */
class SaveVersionTest {
    @Test
    void newerFormatRefused() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("save-version", ColonyStore.VERSION + 1);
        var e = assertThrows(IllegalStateException.class, () -> ColonyStore.load(UUID.randomUUID(), yaml));
        assertTrue(e.getMessage().contains("update the plugin"), e.getMessage());
    }
}
