package dev.itzzzdaniel.turtletester;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundBlockDestructionPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundLevelEventPacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

/**
 * Looks at what the server really sent us about each chunk below the hidden Y level.
 * If the anti-freecam works, everything here should stay at zero while you're above ground.
 */
public final class ChunkWatch {
    public static final class Info {
        public final int x, z;
        /** Counts of packets about hidden blocks. The network thread writes these. */
        public volatile int updates, sounds, breaking;
        public volatile long lastActivity;
        /** Filled in by the chunk scan. */
        public volatile int containers, entities, players;
        public volatile boolean scanned, realBlocks;

        Info(int x, int z) {
            this.x = x;
            this.z = z;
        }

        public boolean recent() {
            return System.currentTimeMillis() - lastActivity < 60_000;
        }

        /** Things that point to someone being there. Terrain alone doesn't count. */
        public int score() {
            return players * 100 + breaking * 5 + updates + sounds + containers + entities;
        }

        public boolean leaks() {
            return realBlocks || score() > 0;
        }
    }

    private static final Map<Long, Info> CHUNKS = new ConcurrentHashMap<>();
    private static final int RADIUS = 8;
    private static volatile boolean watching;
    private static volatile int hiddenY;
    private static int cursor;

    private ChunkWatch() {}

    public static void configure(boolean on, int y) {
        if (y != hiddenY) CHUNKS.clear();
        hiddenY = y;
        watching = on;
    }

    public static int hiddenY() {
        return hiddenY;
    }

    public static void clear() {
        CHUNKS.clear();
        cursor = 0;
    }

    private static Info info(int cx, int cz) {
        long id = (cx & 0xFFFFFFFFL) << 32 | (cz & 0xFFFFFFFFL);
        return CHUNKS.computeIfAbsent(id, k -> new Info(cx, cz));
    }

    public static Info at(int cx, int cz) {
        return CHUNKS.get((cx & 0xFFFFFFFFL) << 32 | (cz & 0xFFFFFFFFL));
    }

    /** Called on the network thread, so it must not touch the world. */
    public static void onPacket(Packet<?> packet) {
        if (!watching) return;
        if (packet instanceof ClientboundBundlePacket bundle) {
            for (Packet<?> inner : bundle.subPackets()) onPacket(inner);
        } else if (packet instanceof ClientboundBlockUpdatePacket p) {
            mark(p.getPos(), 0);
        } else if (packet instanceof ClientboundSectionBlocksUpdatePacket p) {
            p.runUpdates((pos, state) -> mark(pos, 0));
        } else if (packet instanceof ClientboundLevelEventPacket p) {
            mark(p.getPos(), 1);
        } else if (packet instanceof ClientboundSoundPacket p) {
            mark(BlockPos.containing(p.getX(), p.getY(), p.getZ()), 1);
        } else if (packet instanceof ClientboundBlockDestructionPacket p) {
            mark(p.getPos(), 2);
        }
    }

    private static synchronized void mark(BlockPos pos, int kind) {
        if (pos.getY() >= hiddenY) return;
        Info info = info(pos.getX() >> 4, pos.getZ() >> 4);
        if (kind == 0) info.updates++;
        else if (kind == 1) info.sounds++;
        else info.breaking++;
        info.lastActivity = System.currentTimeMillis();
    }

    /** Scans one chunk a tick, working around the player. */
    public static void tick(Minecraft mc) {
        if (!watching || mc.level == null || mc.player == null) return;
        ChunkPos me = mc.player.chunkPosition();
        int side = RADIUS * 2 + 1;
        cursor = (cursor + 1) % (side * side);
        scan(mc, me.x + cursor % side - RADIUS, me.z + cursor / side - RADIUS);
        if (mc.player.tickCount % 10 == 0) scan(mc, me.x, me.z);
        if (mc.player.tickCount % 10 == 5) countEntities(mc);
    }

    private static void scan(Minecraft mc, int cx, int cz) {
        if (!mc.level.hasChunk(cx, cz)) return;
        LevelChunk chunk = mc.level.getChunk(cx, cz);
        Info info = info(cx, cz);

        int containers = 0;
        for (BlockPos pos : chunk.getBlockEntities().keySet()) {
            if (pos.getY() < hiddenY) containers++;
        }

        // Real ground has lots of different blocks. A hidden chunk is all air or all one filler block.
        boolean real = false;
        LevelChunkSection[] sections = chunk.getSections();
        int minY = mc.level.getMinY();
        for (int i = 0; i < sections.length && !real; i++) {
            if (minY + i * 16 + 15 >= hiddenY) break;
            if (sections[i].hasOnlyAir()) continue;
            // The bottom section always has bedrock in it, so it doesn't prove anything.
            if (i == 0) continue;
            Set<BlockState> seen = new HashSet<>();
            for (int n = 0; n < 512 && seen.size() < 4; n++) {
                seen.add(sections[i].getBlockState((n & 7) * 2, (n >> 3 & 7) * 2, (n >> 6 & 7) * 2));
            }
            real = seen.size() >= 4;
        }
        info.containers = containers;
        info.realBlocks = real;
        info.scanned = true;
    }

    private static void countEntities(Minecraft mc) {
        for (Info info : CHUNKS.values()) {
            info.entities = 0;
            info.players = 0;
        }
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e == mc.player || e.getY() >= hiddenY) continue;
            Info info = info(e.getBlockX() >> 4, e.getBlockZ() >> 4);
            if (e instanceof Player) info.players++;
            else info.entities++;
        }
    }

    public static List<Info> worst(int limit) {
        List<Info> list = new ArrayList<>();
        for (Info info : CHUNKS.values()) if (info.score() > 0) list.add(info);
        list.sort(Comparator.comparingInt(Info::score).reversed());
        return list.size() > limit ? list.subList(0, limit) : list;
    }

    public static List<String> reportLines() {
        List<String> lines = new ArrayList<>();
        lines.add("Checked below Y " + hiddenY + ". Stand above that Y level for a fair test.");
        int scanned = 0;
        int real = 0;
        for (Info info : CHUNKS.values()) {
            if (info.scanned) scanned++;
            if (info.realBlocks) real++;
        }
        lines.add("Chunks scanned: " + scanned + ", with real underground blocks sent: " + real);
        for (Info i : worst(100)) {
            lines.add("chunk " + i.x + ", " + i.z + " (block " + (i.x * 16 + 8) + ", " + (i.z * 16 + 8) + ")"
                    + "  players=" + i.players + " entities=" + i.entities + " containers=" + i.containers
                    + " blockUpdates=" + i.updates + " sounds=" + i.sounds + " breaking=" + i.breaking);
        }
        return lines;
    }
}
