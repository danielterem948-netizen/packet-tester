package dev.itzzzdaniel.packettester;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundContainerButtonClickPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;

/** Holds the send/delay state for container packets. */
public final class PacketControl {
    /** Servers this is allowed on. Only add servers whose owner said yes. */
    private static final List<String> ALLOWED_HOSTS = List.of("turtlesmp.life", "localhost", "127.0.0.1");

    public static boolean sendPackets = true;
    public static boolean delayPackets = false;

    private static final List<Packet<?>> QUEUE = new ArrayList<>();
    private static boolean releasing = false;

    private PacketControl() {}

    public static boolean allowedHere() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.hasSingleplayerServer()) return true;
        ServerData server = mc.getCurrentServer();
        if (server == null || server.ip == null) return false;
        String host = server.ip.trim().toLowerCase(Locale.ROOT);
        int colon = host.indexOf(':');
        if (colon >= 0) host = host.substring(0, colon);
        if (host.endsWith(".")) host = host.substring(0, host.length() - 1);
        for (String allowed : ALLOWED_HOSTS) {
            if (host.equals(allowed) || host.endsWith("." + allowed)) return true;
        }
        return false;
    }

    /** Returns true when the packet should not go out right now. */
    public static boolean intercept(Packet<?> packet) {
        if (releasing || (sendPackets && !delayPackets)) return false;
        if (!(packet instanceof ServerboundContainerClickPacket)
                && !(packet instanceof ServerboundContainerButtonClickPacket)) return false;
        if (!allowedHere()) return false;
        if (sendPackets) QUEUE.add(packet);
        return true;
    }

    /** Sends everything that was held back, in order. Returns how many went out. */
    public static int release() {
        ClientPacketListener connection = Minecraft.getInstance().getConnection();
        int count = QUEUE.size();
        if (connection != null) {
            releasing = true;
            try {
                for (Packet<?> packet : QUEUE) connection.send(packet);
            } finally {
                releasing = false;
            }
        }
        QUEUE.clear();
        return count;
    }

    public static void reset() {
        sendPackets = true;
        delayPackets = false;
        QUEUE.clear();
    }
}
