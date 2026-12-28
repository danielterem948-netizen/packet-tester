package dev.itzzzdaniel.turtletester;

import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;

/** The server lock. Every module checks this, so nothing runs anywhere else. */
public final class Guard {
    /** Only add servers whose owner said yes. */
    private static final List<String> ALLOWED_HOSTS = List.of("turtlesmp.life", "apollocpvp.org", "localhost", "127.0.0.1");

    private Guard() {}

    public static boolean allowedHere() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.level == null) return false;
        if (mc.hasSingleplayerServer()) return true;
        ServerData server = mc.getCurrentServer();
        return server != null && server.ip != null && hostAllowed(server.ip);
    }

    /** A name for where you are, so saved bases only show up in the right place. */
    public static String place() {
        Minecraft mc = Minecraft.getInstance();
        ServerData server = mc.getCurrentServer();
        String where = mc.hasSingleplayerServer() || server == null ? "singleplayer" : server.ip.toLowerCase(Locale.ROOT);
        return where + " " + mc.level.dimension();
    }

    static boolean hostAllowed(String address) {
        String host = address.trim().toLowerCase(Locale.ROOT);
        int colon = host.indexOf(':');
        if (colon >= 0) host = host.substring(0, colon);
        if (host.endsWith(".")) host = host.substring(0, host.length() - 1);
        for (String allowed : ALLOWED_HOSTS) {
            if (host.equals(allowed) || host.endsWith("." + allowed)) return true;
        }
        return false;
    }
}
