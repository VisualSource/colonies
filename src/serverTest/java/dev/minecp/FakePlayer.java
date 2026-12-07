package dev.minecp;

import com.mojang.authlib.GameProfile;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.craftbukkit.CraftServer;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.entity.Player;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * A player for events and permission checks, made from server internals: a real {@code ServerPlayer} with no
 * open connection, never added to the world or the player list. Bukkit events built with it reach our listeners as a
 * player's would; messages sent to it go nowhere. It isn't online (Bukkit.getOnlinePlayers doesn't list it), so it
 * can't be used for what needs a client. Server internals: re-check on each Minecraft update, like Nms.
 */
final class FakePlayer {
    private FakePlayer() {}

    static Player create(String name, Location at) {
        var server = ((CraftServer) Bukkit.getServer()).getServer();
        var level = ((CraftWorld) at.getWorld()).getHandle();
        UUID id = UUID.nameUUIDFromBytes(("server test " + name).getBytes(StandardCharsets.UTF_8));
        GameProfile profile = new GameProfile(id, name);
        ServerPlayer sp = new ServerPlayer(server, level, profile, ClientInformation.createDefault());
        // a connection that was never opened: what is sent to it is queued and dropped with the player
        sp.connection = new ServerGamePacketListenerImpl(server, new Connection(PacketFlow.SERVERBOUND), sp, CommonListenerCookie.createInitial(profile, false));
        sp.snapTo(at.getX(), at.getY(), at.getZ(), at.getYaw(), at.getPitch());
        return sp.getBukkitEntity();
    }
}
