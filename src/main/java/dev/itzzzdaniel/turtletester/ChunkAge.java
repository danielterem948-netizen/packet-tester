package dev.itzzzdaniel.turtletester;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.GlobalPalette;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.LinearPalette;
import net.minecraft.world.level.chunk.Palette;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.SingleValuePalette;

/**
 * Works out if a chunk existed before you got there.
 *
 * Each 16x16x16 section comes with a list of the blocks in it. While a chunk is being generated that list starts
 * with air, because the section started out empty. Once the server has saved and reloaded the chunk, the list is
 * rebuilt in reading order, so it starts with whatever block is in the first corner.
 *
 * Biomes work the same way, and they're even better: every chunk starts out as plains until its real biome is filled
 * in. A list that still has plains in it when nothing there is plains was never saved. That works in empty chunks too,
 * which is most of the End. The idea to use biomes comes from XaeroPlus.
 */
public final class ChunkAge {
    public enum Age { BEFORE, FIRST, UNKNOWN }

    /** One map per dimension. The first answer is kept, since your own visit makes a chunk look old. */
    private static final Map<Object, Map<Long, Age>> KNOWN = new HashMap<>();

    private ChunkAge() {}

    public static void clear() {
        KNOWN.clear();
    }

    /** Mods like Bobby put saved copies of chunks where the server didn't send any. Those say nothing. */
    private static boolean real(LevelChunk chunk) {
        return chunk.getClass() == LevelChunk.class;
    }

    /** True when the server itself has sent this chunk. */
    static boolean sent(ClientLevel level, int cx, int cz) {
        return level.hasChunk(cx, cz) && real(level.getChunk(cx, cz));
    }

    public static Age of(ClientLevel level, LevelChunk chunk) {
        if (!real(chunk)) return Age.UNKNOWN;
        long id = (long) chunk.getPos().x << 32 | (chunk.getPos().z & 0xFFFFFFFFL);
        return KNOWN.computeIfAbsent(level.dimension(), k -> new HashMap<>()).computeIfAbsent(id, k -> check(chunk));
    }

    /** What we know about a chunk, even if it isn't loaded right now. Null means nothing. */
    public static Age lookup(ClientLevel level, int cx, int cz) {
        if (level.hasChunk(cx, cz)) {
            LevelChunk chunk = level.getChunk(cx, cz);
            if (real(chunk)) return of(level, chunk);
        }
        Map<Long, Age> known = KNOWN.get(level.dimension());
        return known == null ? null : known.get((long) cx << 32 | (cz & 0xFFFFFFFFL));
    }

    private static Age check(LevelChunk chunk) {
        Age biomes = checkBiomes(chunk);
        return biomes != Age.UNKNOWN ? biomes : checkBlocks(chunk);
    }

    /** Can't tell where the biome really is plains, because then it's in the list either way. */
    private static Age checkBiomes(LevelChunk chunk) {
        for (LevelChunkSection section : chunk.getSections()) {
            if (!(section.getBiomes() instanceof PalettedContainer<Holder<Biome>> biomes)) continue;
            Palette<Holder<Biome>> list = biomes.data.palette();
            if (list instanceof GlobalPalette<?>) continue;
            int plains = -1;
            for (int i = 0; i < list.getSize(); i++) {
                if (list.valueFor(i).is(Biomes.PLAINS)) plains = i;
            }
            if (plains < 0) return Age.BEFORE;
            if (list.getSize() == 1) continue;
            Set<Integer> used = new HashSet<>();
            biomes.data.storage().getAll(used::add);
            if (!used.contains(plains)) return Age.FIRST;
        }
        return Age.UNKNOWN;
    }

    private static Age checkBlocks(LevelChunk chunk) {
        // Underground is counted apart, because an anti-freecam or anti-xray can rewrite it and ruin the clues.
        int[] above = new int[2];
        int[] below = new int[2];
        int weak = 0;
        LevelChunkSection[] sections = chunk.getSections();
        for (int i = 0; i < sections.length; i++) {
            LevelChunkSection section = sections[i];
            if (section.hasOnlyAir()) continue;
            Palette<BlockState> palette = ((PalettedContainer<BlockState>) section.getStates()).data.palette();
            // These two don't keep a list for the section, so they say nothing.
            if (palette instanceof GlobalPalette<?> || palette instanceof SingleValuePalette<?>) continue;
            BlockState corner = section.getBlockState(0, 0, 0);
            if (corner.isAir()) continue;
            BlockState listed = palette.valueFor(0);
            int[] votes = chunk.getMinY() + i * 16 >= 0 ? above : below;
            if (listed.isAir()) votes[0]++;
            else if (listed == corner) {
                // With lots of different blocks the list gets rebuilt while the chunk is still being made, so a brand
                // new one can look old. That only counts when there's nothing better.
                if (palette instanceof LinearPalette<?>) votes[1]++;
                else weak++;
            }
        }
        Age age = judge(above);
        if (age == Age.UNKNOWN) age = judge(below);
        return age == Age.UNKNOWN && above[0] + below[0] == 0 && weak >= 2 ? Age.BEFORE : age;
    }

    /** One clue is enough if nothing disagrees. Otherwise two out of three have to agree. */
    private static Age judge(int[] votes) {
        int total = votes[0] + votes[1];
        if (total == 0) return Age.UNKNOWN;
        if (votes[0] * 3 >= total * 2) return Age.FIRST;
        if (votes[1] * 3 >= total * 2) return Age.BEFORE;
        return Age.UNKNOWN;
    }

    /**
     * For showing to people: a chunk that disagrees with everything around it is most likely a mistake.
     * The real edge of a trail always has a few neighbors that match.
     */
    public static Age smooth(ClientLevel level, int cx, int cz) {
        Age mine = lookup(level, cx, cz);
        if (mine == null) return Age.UNKNOWN;
        int before = 0;
        int first = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) continue;
                Age age = lookup(level, cx + dx, cz + dz);
                if (age == Age.BEFORE) before++;
                else if (age == Age.FIRST) first++;
            }
        }
        if (before >= 6 && first <= 1) return Age.BEFORE;
        if (first >= 6 && before <= 1) return Age.FIRST;
        return mine;
    }
}
