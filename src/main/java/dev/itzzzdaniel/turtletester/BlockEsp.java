package dev.itzzzdaniel.turtletester;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;

/** Boxes whichever blocks you pick. Checks a few chunks a tick so it doesn't lag. */
public final class BlockEsp extends Modules.ColorEsp {
    private record Hit(int x, int y, int z, int rgb) {}

    private static final int CHUNKS_PER_TICK = 8;
    private static final int MOST_PER_CHUNK = 400;
    private static final String[] DEFAULTS = {
        "minecraft:diamond_ore", "minecraft:deepslate_diamond_ore", "minecraft:ancient_debris"
    };

    private final Slider ownColors = toggle("Color by block", true);
    private final Slider most = slider("Most boxes", 500, 100, 2000, 100);

    private final Set<Block> picked = new LinkedHashSet<>();
    private final Map<Block, Integer> colors = new HashMap<>();
    private final Map<Long, List<Hit>> byChunk = new HashMap<>();
    private List<Hit> nearest = List.of();
    private ClientLevel scannedLevel;
    private int cursor;

    BlockEsp() {
        super("Block ESP", "Shows the blocks you pick through walls.", 190);
        load(String.join(",", DEFAULTS));
    }

    // ---------------------------------------------------------- picked blocks

    public boolean has(Block block) {
        return picked.contains(block);
    }

    public Set<Block> picked() {
        return picked;
    }

    public void flip(Block block) {
        if (!picked.remove(block)) picked.add(block);
        rescan();
    }

    public void pickNone() {
        picked.clear();
        rescan();
    }

    @Override
    public String save() {
        List<String> names = new ArrayList<>();
        for (Block b : picked) names.add(BuiltInRegistries.BLOCK.getKey(b).toString());
        return String.join(",", names);
    }

    @Override
    public void load(String saved) {
        picked.clear();
        for (String name : saved.split(",")) {
            if (name.isBlank()) continue;
            Identifier id = Identifier.tryParse(name.trim());
            if (id != null && BuiltInRegistries.BLOCK.containsKey(id)) picked.add(BuiltInRegistries.BLOCK.getValue(id));
        }
        rescan();
    }

    @Override
    public String buttonText() {
        return "Pick blocks (" + picked.size() + ")";
    }

    @Override
    public void pressButton() {
        Minecraft mc = Minecraft.getInstance();
        mc.setScreen(new BlockPickerScreen(mc.screen, this));
    }

    // --------------------------------------------------------------- scanning

    private void rescan() {
        byChunk.clear();
        nearest = List.of();
        cursor = 0;
    }

    @Override
    protected void onDisable() {
        rescan();
        scannedLevel = null;
    }

    @Override
    protected void onTick() {
        Minecraft mc = Minecraft.getInstance();
        if (scannedLevel != mc.level) {
            rescan();
            scannedLevel = mc.level;
        }
        if (picked.isEmpty()) return;
        int cx = mc.player.chunkPosition().x;
        int cz = mc.player.chunkPosition().z;
        int radius = (int) Math.ceil(range.value / 16);
        int side = radius * 2 + 1;
        for (int i = 0; i < CHUNKS_PER_TICK; i++) {
            cursor = (cursor + 1) % (side * side);
            scan(mc.level, cx + cursor % side - radius, cz + cursor / side - radius);
        }
        // The chunk you're in is checked all the time, so blocks you mine go away quickly.
        if (mc.player.tickCount % 5 == 0) {
            scan(mc.level, cx, cz);
            sort(mc, cx, cz, radius);
        }
    }

    private static long id(int cx, int cz) {
        return (long) cx << 32 | (cz & 0xFFFFFFFFL);
    }

    private void scan(ClientLevel level, int cx, int cz) {
        if (!level.hasChunk(cx, cz)) {
            byChunk.remove(id(cx, cz));
            return;
        }
        LevelChunk chunk = level.getChunk(cx, cz);
        List<Hit> hits = new ArrayList<>();
        LevelChunkSection[] sections = chunk.getSections();
        for (int i = 0; i < sections.length && hits.size() < MOST_PER_CHUNK; i++) {
            LevelChunkSection section = sections[i];
            // Skips nearly every section without looking at each block.
            if (section.hasOnlyAir() || !section.maybeHas(s -> picked.contains(s.getBlock()))) continue;
            int bottom = chunk.getMinY() + i * 16;
            for (int n = 0; n < 4096 && hits.size() < MOST_PER_CHUNK; n++) {
                int x = n & 15;
                int z = n >> 4 & 15;
                int y = n >> 8;
                BlockState state = section.getBlockState(x, y, z);
                if (picked.contains(state.getBlock())) {
                    hits.add(new Hit(cx * 16 + x, bottom + y, cz * 16 + z, colorOf(state.getBlock())));
                }
            }
        }
        if (hits.isEmpty()) byChunk.remove(id(cx, cz));
        else byChunk.put(id(cx, cz), hits);
    }

    private void sort(Minecraft mc, int cx, int cz, int radius) {
        BlockPos me = mc.player.blockPosition();
        byChunk.keySet().removeIf(id -> Math.abs((int) (id >> 32) - cx) > radius
                || Math.abs((int) (long) id - cz) > radius);
        List<Hit> all = new ArrayList<>();
        for (List<Hit> hits : byChunk.values()) all.addAll(hits);
        all.sort(Comparator.comparingDouble(h -> {
            double dx = h.x - me.getX();
            double dy = h.y - me.getY();
            double dz = h.z - me.getZ();
            return dx * dx + dy * dy + dz * dz;
        }));
        nearest = all.size() > most.asInt() ? new ArrayList<>(all.subList(0, most.asInt())) : all;
    }

    void drawAll(Boxes boxes) {
        int one = color.rgb();
        for (Hit h : nearest) {
            draw(boxes, new AABB(h.x, h.y, h.z, h.x + 1, h.y + 1, h.z + 1), ownColors.on() ? h.rgb : one);
        }
    }

    // ----------------------------------------------------------------- colors

    int colorOf(Block block) {
        return colors.computeIfAbsent(block, b -> pickColor(BuiltInRegistries.BLOCK.getKey(b).getPath()));
    }

    private static int pickColor(String name) {
        if (name.contains("diamond")) return 0x40E0FF;
        if (name.contains("emerald")) return 0x33FF66;
        if (name.contains("gold")) return 0xFFD83D;
        if (name.contains("iron")) return 0xE8BE9E;
        if (name.contains("copper")) return 0xE07A4A;
        if (name.contains("redstone")) return 0xFF3030;
        if (name.contains("lapis")) return 0x3566FF;
        if (name.contains("coal")) return 0x707070;
        if (name.contains("quartz")) return 0xF0F0F0;
        if (name.contains("debris") || name.contains("netherite")) return 0xC0604A;
        if (name.contains("amethyst") || name.contains("obsidian")) return 0xB070FF;
        // Anything else gets its own color that always stays the same.
        return Slider.rainbow(Math.floorMod(name.hashCode(), 360));
    }
}
