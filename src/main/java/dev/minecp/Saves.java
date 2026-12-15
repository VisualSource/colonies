package dev.minecp;

import dev.minecp.colony.Colony;
import dev.minecp.colony.ColonyStore;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

/**
 * One {@code <colony id>.yml} per colony (Colony.id: a colony saved before owners could change has its owner's). A colony is read into YAML text on the main thread (it reads live game
 * state); one writer thread writes it to a temporary file and moves that over the old one, so a crash mid-write
 * never leaves half a file, and writes and deletes of a colony happen in the order they were asked for.
 */
final class Saves {
    private final File dir;
    private final Logger log;
    private final Set<UUID> unloaded = new HashSet<>(); // players whose colony file was skipped: they may not found another
    private final ExecutorService writer = Executors.newSingleThreadExecutor(r -> new Thread(r, "Colonies saves"));

    Saves(File dir, Logger log) {
        this.dir = dir;
        this.log = log;
        dir.mkdirs();
    }

    /** Loads every colony file into {@code into}, by colony id. A file that fails to load is left alone. */
    void loadAll(Map<UUID, Colony> into) {
        File[] files = dir.listFiles((d, name) -> name.endsWith(".yml"));
        if (files != null) for (File f : files) {
            UUID id;
            try {
                id = UUID.fromString(f.getName().substring(0, f.getName().length() - ".yml".length()));
            } catch (IllegalArgumentException e) {
                log.warning("Skipped " + f.getName() + ": the file name isn't a colony id.");
                continue;
            }
            UUID owner = id; // who owns it, should it be skipped: the id until its file says otherwise (an old save)
            YamlConfiguration yaml = new YamlConfiguration();
            try {
                yaml.load(f);
            } catch (IOException | InvalidConfigurationException e) {
                // Not loaded, so never saved over: the file stays as it is for someone to fix.
                log.severe("Could not load " + f.getName() + "; that colony is skipped and its file left as is: " + e.getMessage());
                try { // its owner, from the line itself: newer colonies' ids aren't their owners'
                    var m = java.util.regex.Pattern.compile("(?m)^owner: *'?([0-9a-fA-F-]{36})'?\\s*$").matcher(Files.readString(f.toPath()));
                    if (m.find()) owner = UUID.fromString(m.group(1));
                } catch (IOException | IllegalArgumentException ignored) {} // unreadable: the id stands in
                unloaded.add(owner);
                continue;
            }
            try {
                if (yaml.getBoolean("abandoned")) owner = null;
                else if (yaml.isString("owner")) owner = UUID.fromString(yaml.getString("owner"));
            } catch (IllegalArgumentException ignored) {} // a bad owner: ColonyStore.load says so below
            Colony colony;
            try {
                colony = ColonyStore.load(id, yaml);
            } catch (RuntimeException e) { // a renamed enum or a bad value: skip it, as a file that can't be read
                log.log(java.util.logging.Level.SEVERE, "Could not load " + f.getName() + "; that colony is skipped and its file left as is", e);
                if (owner != null) unloaded.add(owner);
                continue;
            }
            if (colony == null) {
                log.warning("Colony " + id + " is in a world that is not loaded; skipped.");
                if (owner != null) unloaded.add(owner);
            } else into.put(colony.id, colony);
        }
    }

    /** Whether this player owns a colony whose file couldn't be loaded. */
    boolean ownsUnloaded(UUID player) {
        return unloaded.contains(player);
    }

    /** Saves one colony: its state is read here, on the main thread; the file is written on the writer thread. */
    void save(Colony c) {
        YamlConfiguration yaml = new YamlConfiguration();
        ColonyStore.save(c, yaml);
        String text = yaml.saveToString();
        Path file = fileOf(c.id);
        writer.execute(() -> write(file, text));
    }

    /** Removes a deleted colony's file, after any save of it still waiting. */
    void delete(UUID id) {
        Path file = fileOf(id);
        writer.execute(() -> {
            try {
                Files.deleteIfExists(file);
            } catch (IOException e) {
                log.severe("Could not delete " + file.getFileName() + ": " + e.getMessage());
            }
        });
    }

    /** Runs the writes still queued, waiting up to 30 seconds. */
    void finish() {
        writer.shutdown();
        try {
            if (!writer.awaitTermination(30, TimeUnit.SECONDS)) log.severe("Colony saves didn't finish within 30 seconds.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private Path fileOf(UUID id) {
        return dir.toPath().resolve(id + ".yml");
    }

    private void write(Path file, String text) {
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            try (var ch = java.nio.channels.FileChannel.open(tmp, java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.TRUNCATE_EXISTING, java.nio.file.StandardOpenOption.WRITE)) {
                var buf = java.nio.ByteBuffer.wrap(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                while (buf.hasRemaining()) ch.write(buf);
                ch.force(true); // on disk before it replaces the old file, so a power cut leaves one or the other whole
            }
            try {
                Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            log.severe("Could not save " + file.getFileName() + ": " + e.getMessage());
        }
    }
}
