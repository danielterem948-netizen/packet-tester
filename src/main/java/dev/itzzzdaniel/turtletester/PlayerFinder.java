package dev.itzzzdaniel.turtletester;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundBlockDestructionPacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundLevelEventPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;

/**
 * Finds players from what the server sends us, to test the anti-freecam.
 * A player it sent outright gets a name. If it only sent clues, like mining cracks, it's just "Someone".
 */
public final class PlayerFinder {
    /** info is null when we only have clues. */
    public record Found(PlayerInfo info, String name, String how, int x, int y, int z, long seen) {
        public boolean known() {
            return info != null;
        }

        public boolean now() {
            return System.currentTimeMillis() - seen < 1500;
        }

        double distanceSquared(double ox, double oz) {
            return (x - ox) * (x - ox) + (z - oz) * (z - oz);
        }
    }

    private static final class Clues {
        final Set<Long> spots = new HashSet<>();
        double points;
        /** When a player last did something here. Machines never move this. */
        long lastHuman;
        long last;
        int x, y, z;
        String how = "";
    }

    private static final long KEEP_NAMED = 20_000;
    private static final long KEEP_CLUES = 30_000;
    private static final double ENOUGH = 4;
    private static final int BLOCK_BROKEN_EVENT = 2001;

    private static final Map<UUID, Found> NAMED = new ConcurrentHashMap<>();
    /** Written by the network thread, always while holding the lock on this map. */
    private static final Map<Long, Clues> CLUES = new ConcurrentHashMap<>();
    private static volatile boolean watching;
    private static volatile int hiddenY;
    private static volatile double myX, myY, myZ;
    private static volatile List<Found> results = List.of();

    private PlayerFinder() {}

    public static void configure(boolean on, int y) {
        if (y != hiddenY || on != watching) clear();
        hiddenY = y;
        watching = on;
    }

    public static void clear() {
        NAMED.clear();
        synchronized (CLUES) {
            CLUES.clear();
        }
        results = List.of();
    }

    public static List<Found> results() {
        return results;
    }

    /** Called on the network thread, so it must not touch the world. */
    public static void onPacket(Packet<?> packet) {
        if (!watching) return;
        if (packet instanceof ClientboundBundlePacket bundle) {
            for (Packet<?> inner : bundle.subPackets()) onPacket(inner);
        } else if (packet instanceof ClientboundBlockDestructionPacket p) {
            clue(p.getPos(), true, false, "mining");
        } else if (packet instanceof ClientboundLevelEventPacket p) {
            // Pistons and water break blocks too, so this only backs up a real player clue.
            if (p.getType() == BLOCK_BROKEN_EVENT) clue(p.getPos(), false, false, "breaking blocks");
        } else if (packet instanceof ClientboundSoundPacket p) {
            // Only sounds players make. Mobs, water and lava don't count.
            if (p.getSource() == SoundSource.PLAYERS) {
                clue(BlockPos.containing(p.getX(), p.getY(), p.getZ()), true, true, "player sounds");
            }
        }
        // Plain block changes are left out on purpose. Redstone clocks, farms and water cause them nonstop.
    }

    /**
     * @param human  only a player does this, so machines can't set it off
     * @param repeat whether the same spot can count again. A machine hits the same blocks over and over.
     */
    private static void clue(BlockPos pos, boolean human, boolean repeat, String how) {
        if (pos.getY() >= hiddenY) return;
        double dx = pos.getX() - myX;
        double dy = pos.getY() - myY;
        double dz = pos.getZ() - myZ;
        if (dx * dx + dy * dy + dz * dz < 100) return; // That was probably us.
        long id = (long) (pos.getX() >> 4) << 32 | ((pos.getZ() >> 4) & 0xFFFFFFFFL);
        long now = System.currentTimeMillis();
        synchronized (CLUES) {
            Clues c = CLUES.computeIfAbsent(id, k -> new Clues());
            if (!repeat && !c.spots.add(pos.asLong())) {
                // Someone still mining the same block is still there, but it's not a new clue.
                if (human) c.lastHuman = now;
                return;
            }
            if (c.spots.size() > 4096) c.spots.clear();
            // Old clues fade, so a chunk needs several close together.
            if (c.last > 0) c.points *= Math.pow(0.5, (now - c.last) / 10_000.0);
            c.points += 2;
            if (human) c.lastHuman = now;
            c.last = now;
            if (human || c.how.isEmpty()) {
                c.x = pos.getX();
                c.y = pos.getY();
                c.z = pos.getZ();
                c.how = how;
            }
        }
    }

    public static void tick(Minecraft mc, boolean onlyHidden, boolean sound) {
        myX = mc.player.getX();
        myY = mc.player.getY();
        myZ = mc.player.getZ();
        if (mc.player.tickCount % 4 != 0 || mc.getConnection() == null) return;
        long now = System.currentTimeMillis();

        for (Entity e : mc.level.entitiesForRendering()) {
            if (e == mc.player || !(e instanceof Player)) continue;
            if (onlyHidden && e.getY() >= hiddenY) continue;
            // NPCs and fake players usually aren't on the tab list.
            PlayerInfo info = mc.getConnection().getPlayerInfo(e.getUUID());
            if (info == null) continue;
            boolean isNew = !NAMED.containsKey(e.getUUID());
            NAMED.put(e.getUUID(), new Found(info, info.getProfile().name(), "server sent them",
                    e.getBlockX(), e.getBlockY(), e.getBlockZ(), now));
            if (isNew) {
                Modules.say(info.getProfile().name() + " loaded in, " + Math.round(e.distanceTo(mc.player)) + "m away");
                if (sound) mc.player.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP, 1, 1);
            }
        }
        NAMED.values().removeIf(f -> now - f.seen() > KEEP_NAMED);

        List<Found> list = new ArrayList<>(NAMED.values());
        List<Found> unknown = new ArrayList<>();
        synchronized (CLUES) {
            CLUES.values().removeIf(c -> now - c.last > KEEP_CLUES);
            for (Clues c : CLUES.values()) {
                if (now - c.lastHuman < KEEP_CLUES && c.points >= ENOUGH) unknown.add(new Found(null, "Someone", c.how, c.x, c.y, c.z, c.lastHuman));
            }
        }
        // Clues close to someone already on the list are most likely them, so don't count them twice.
        for (Found u : unknown) {
            boolean repeat = false;
            for (Found f : list) repeat |= f.distanceSquared(u.x(), u.z()) < 24 * 24;
            if (!repeat) list.add(u);
        }
        list.sort(Comparator.comparingDouble(f -> f.distanceSquared(myX, myZ)));
        results = List.copyOf(list);
    }
}
