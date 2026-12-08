package dev.minecp;

import dev.minecp.colony.Colony;
import dev.minecp.colony.Hut;
import org.bukkit.Chunk;

import java.util.UUID;

import static dev.minecp.Ctx.check;

/** Colonies tick while nobody is near: their once-a-second work mustn't load their chunks (a 1.3.0 server's profile). */
final class ChunkLoadTests {
    private ChunkLoadTests() {}

    static void requestsLeaveChunksUnloaded(Ctx t) {
        Colony c = t.found(UUID.randomUUID());
        Chunk far = t.sync(() -> {
            Hut farm = t.place(c, Hut.Type.FARMER, 400, 0); // well past the chunks the test keeps loaded
            farm.level = 1;
            Chunk ch = farm.block.getChunk();
            c.requests.refresh(); // while loaded: it asks for what it lacks
            check(ch.getPluginChunkTickets().isEmpty(), "no plugin keeps the farm's chunk: " + ch.getPluginChunkTickets());
            ch.getWorld().unloadChunkRequest(ch.getX(), ch.getZ());
            return ch;
        });
        t.await("the farm's chunk to unload", 20 * 60, () -> !far.isLoaded());
        t.sync(() -> {
            c.requests.refresh();
            check(!far.isLoaded(), "a refresh left the farm's chunk unloaded");
            return null;
        });
    }
}
