package dev.itzzzdaniel.turtletester;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.GlobalPalette;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.Palette;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.SingleValuePalette;

/**
 * Works out if a chunk existed before you got there.
 *
 * Each 16x16x16 section comes with a list of the blocks in it. While a chunk is being generated that list starts
 * with air, because the section started out empty. Once the server has saved and reloaded the chunk, the list is
 * rebuilt in reading order, so it starts with whatever block is in the first corner.
 */
public final class ChunkAge {
    public enum Age { BEFORE, FIRST, UNKNOWN }

    public static final long NOWHERE = Long.MIN_VALUE;

    /** One map per dimension. The first answer is kept, since your own visit makes a chunk look old. */
    private static final Map<Object, Map<Long, Age>> KNOWN = new HashMap<>();

    private ChunkAge() {}

    public static void clear() {
        KNOWN.clear();
    }

    public static Age of(ClientLevel level, LevelChunk chunk) {
        long id = (long) chunk.getPos().x << 32 | (chunk.getPos().z & 0xFFFFFFFFL);
        return KNOWN.computeIfAbsent(level.dimension(), k -> new HashMap<>()).computeIfAbsent(id, k -> check(chunk));
    }

    /** What we know about a chunk, even if it isn't loaded right now. Null means nothing. */
    public static Age lookup(ClientLevel level, int cx, int cz) {
        if (level.hasChunk(cx, cz)) return of(level, level.getChunk(cx, cz));
        Map<Long, Age> known = KNOWN.get(level.dimension());
        return known == null ? null : known.get((long) cx << 32 | (cz & 0xFFFFFFFFL));
    }

    /** The closest chunk someone else loaded that isn't in the skip list. */
    public static long closestLoaded(ClientLevel level, int cx, int cz, Set<Long> skip) {
        long best = NOWHERE;
        double bestDistance = Double.MAX_VALUE;
        for (Map.Entry<Long, Age> e : KNOWN.getOrDefault(level.dimension(), Map.of()).entrySet()) {
            if (e.getValue() != Age.BEFORE || skip.contains(e.getKey())) continue;
            double dx = (int) (e.getKey() >> 32) - cx;
            double dz = (int) (long) e.getKey() - cz;
            double distance = dx * dx + dz * dz;
            if (distance < bestDistance) {
                bestDistance = distance;
                best = e.getKey();
            }
        }
        return best;
    }

    private static Age check(LevelChunk chunk) {
        int before = 0;
        int first = 0;
        boolean flowing = false;
        for (LevelChunkSection section : chunk.getSections()) {
            if (section.hasOnlyAir()) continue;
            Palette<BlockState> palette = ((PalettedContainer<BlockState>) section.getStates()).data.palette();
            // These two don't keep a list for the section, so they say nothing.
            if (palette instanceof GlobalPalette<?> || palette instanceof SingleValuePalette<?>) continue;
            BlockState listed = palette.valueFor(0);
            BlockState corner = section.getBlockState(0, 0, 0);
            if (!corner.isAir()) {
                if (listed.isAir()) first++;
                else if (listed == corner) before++;
            }
            // Water and lava only start flowing after a chunk has been loaded for a bit.
            flowing |= section.maybeHas(s -> !s.getFluidState().isEmpty() && !s.getFluidState().isSource());
        }
        if (first > before) return Age.FIRST;
        if (before > first || flowing) return Age.BEFORE;
        return Age.UNKNOWN;
    }
}
