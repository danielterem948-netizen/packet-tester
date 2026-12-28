package dev.itzzzdaniel.packettester;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.network.protocol.game.ServerboundContainerButtonClickPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;

/** Holds the send/delay state for container packets. */
public final class PacketControl {
    /** Servers this is allowed on. Only add servers whose owner said yes. */
    private static final List<String> ALLOWED_HOSTS = List.of("turtlesmp.life", "apollocpvp.org", "localhost", "127.0.0.1");

    public static boolean sendPackets = true;
    public static boolean delayPackets = false;
    /** Also hold back commands, closing GUIs and right clicks, not only GUI clicks. */
    public static boolean delayEverything = false;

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
        boolean click = packet instanceof ServerboundContainerClickPacket
                || packet instanceof ServerboundContainerButtonClickPacket;
        boolean other = packet instanceof ServerboundContainerClosePacket
                || packet instanceof ServerboundChatCommandPacket
                || packet instanceof ServerboundUseItemOnPacket
                || packet instanceof ServerboundUseItemPacket
                || packet instanceof ServerboundInteractPacket;
        if (!click && !other) return false;
        if (!allowedHere()) return false;
        if (releasing) {
            TestLog.write("SENT " + describe(packet));
            return false;
        }
        if (click && !sendPackets) {
            TestLog.write("BLOCKED " + describe(packet));
            return true;
        }
        if (delayPackets && (click || delayEverything)) {
            QUEUE.add(packet);
            TestLog.write("HELD " + describe(packet));
            return true;
        }
        TestLog.write("SENT " + describe(packet));
        return false;
    }

    private static String describe(Packet<?> packet) {
        if (packet instanceof ServerboundContainerClickPacket p) {
            return "click gui=" + p.containerId() + " revision=" + p.stateId() + " slot=" + p.slotNum()
                    + " button=" + p.buttonNum() + " type=" + p.clickType();
        }
        if (packet instanceof ServerboundContainerClosePacket p) return "close gui=" + p.getContainerId();
        // Only the command name, so passwords or messages never end up in the log.
        if (packet instanceof ServerboundChatCommandPacket p) return "command /" + p.command().split(" ")[0];
        if (packet instanceof ServerboundContainerButtonClickPacket) return "button click";
        if (packet instanceof ServerboundInteractPacket) return "entity click";
        return "right click";
    }

    public static int held() {
        return QUEUE.size();
    }

    /** Turns delay on or off. Turning it off sends everything. Returns how many went out. */
    public static int toggleDelay() {
        delayPackets = !delayPackets;
        return delayPackets ? 0 : release();
    }

    /** Sends one packet right away, even while delay is on. */
    public static void sendNow(Packet<?> packet) {
        ClientPacketListener connection = Minecraft.getInstance().getConnection();
        if (connection == null) return;
        releasing = true;
        try {
            connection.send(packet);
        } finally {
            releasing = false;
        }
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
        delayEverything = false;
        QUEUE.clear();
    }
}
