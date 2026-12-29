package dev.itzzzdaniel.turtletester;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.SeaPickleBlock;
import net.minecraft.world.level.block.state.BlockState;

/** What goes where, and why. All spots count from the low corner. */
public final class BuildPlan {
    public enum Kind {
        /** This exact block. */
        EXACT,
        /** Any full block that holds water in. */
        SOLID,
        /** Dirt that can be hoed. */
        SOIL,
        /** A water source. */
        WATER,
        /** Any living coral block. Dies within seconds if no side touches water. */
        CORAL,
        /** Goes in by hand once the water is there, like a sea pickle. */
        WET,
        /** Has to be empty, but plants we grow are fine. */
        CLEAR,
        /** Doesn't matter, like water that flows there by itself. */
        ANY
    }

    public enum Farm { NONE, PICKLE, CROPS }

    public record Cell(Kind kind, BlockState state) {}

    private static final Cell SOLID = new Cell(Kind.SOLID, null);
    private static final Cell SOIL = new Cell(Kind.SOIL, null);
    private static final Cell WATER = new Cell(Kind.WATER, null);
    private static final Cell CORAL = new Cell(Kind.CORAL, null);
    private static final Cell CLEAR = new Cell(Kind.CLEAR, null);

    public final String name;
    public final Farm farm;
    /** Spots the plan doesn't mention should be empty. */
    public final boolean clearRest;
    public final Map<BlockPos, Cell> cells;
    public final int width, height, length;
    /** The middle of a farm. For pickles it's the one that never gets broken. */
    public final BlockPos middle;
    /** Everywhere a bucket goes, lowest layer first. */
    public final List<BlockPos> fill = new ArrayList<>();
    /** Things to place under water, coral first because the rest stands on it. */
    public final List<BlockPos> wet = new ArrayList<>();
    public final List<BlockPos> soil = new ArrayList<>();
    public int lava;

    BuildPlan(String name, Farm farm, boolean clearRest, Map<BlockPos, Cell> cells, int width, int height, int length,
            BlockPos middle) {
        this.name = name;
        this.farm = farm;
        this.clearRest = clearRest;
        this.cells = cells;
        this.width = width;
        this.height = height;
        this.length = length;
        this.middle = middle;
        sortOut();
    }

    // ------------------------------------------------------------------ farms

    /**
     * Bone meal on the middle pickle spreads new ones onto living coral up to 2 steps away, so the coral is exactly
     * that shape. The bottom layer gets water before the coral goes in, and the layer above stays water, so no coral is
     * ever dry.
     */
    static BuildPlan pickleFarm() {
        Map<BlockPos, Cell> c = new LinkedHashMap<>();
        for (int far = 0; far <= 4; far++) {
            for (int dx = -3; dx <= 3; dx++) {
                for (int dz = -3; dz <= 3; dz++) {
                    if (Math.abs(dx) + Math.abs(dz) != far) continue;
                    int x = dx + 3;
                    int z = dz + 3;
                    boolean pool = far <= 2;
                    c.put(new BlockPos(x, 0, z), SOLID);
                    c.put(new BlockPos(x, 1, z), pool ? CORAL : SOLID);
                    c.put(new BlockPos(x, 2, z), !pool ? SOLID : far > 0 ? WATER
                            : new Cell(Kind.WET, Blocks.SEA_PICKLE.defaultBlockState()));
                    c.put(new BlockPos(x, 3, z), CLEAR);
                    c.put(new BlockPos(x, 4, z), CLEAR);
                }
            }
        }
        // A step, so you can walk up onto the edge.
        c.put(new BlockPos(7, 0, 3), SOLID);
        c.put(new BlockPos(7, 1, 3), SOLID);
        c.put(new BlockPos(7, 2, 3), CLEAR);
        c.put(new BlockPos(7, 3, 3), CLEAR);
        c.put(new BlockPos(7, 4, 3), CLEAR);
        return new BuildPlan("Sea pickle farm", Farm.PICKLE, false, c, 8, 5, 7, new BlockPos(3, 2, 3));
    }

    /** One water source keeps farmland wet 4 blocks out, so 9 by 9 with the water in the middle. */
    static BuildPlan cropField() {
        Map<BlockPos, Cell> c = new LinkedHashMap<>();
        BlockPos middle = new BlockPos(4, 1, 4);
        c.put(middle.below(), SOLID);
        for (int x = 0; x < 9; x++) {
            for (int z = 0; z < 9; z++) {
                BlockPos ground = new BlockPos(x, 1, z);
                c.put(ground, ground.equals(middle) ? WATER : SOIL);
                c.put(ground.above(), CLEAR);
                c.put(ground.above(2), CLEAR);
            }
        }
        return new BuildPlan("Crop field", Farm.CROPS, false, c, 9, 4, 9, middle);
    }

    // ------------------------------------------------------------- schematics

    /** Sorts out which kind of spot a block from a schematic file is. Null means it's empty. */
    static Cell read(BlockState s) {
        if (s == null || s.isAir()) return null;
        if (s.is(Blocks.WATER) || s.is(Blocks.LAVA)) {
            return s.is(Blocks.WATER) && s.getFluidState().isSource() ? WATER : new Cell(Kind.ANY, s);
        }
        if (s.is(Blocks.BUBBLE_COLUMN)) return WATER;
        if (s.is(Blocks.STRUCTURE_VOID)) return new Cell(Kind.ANY, s);
        if (s.is(BlockTags.CORAL_BLOCKS)) return new Cell(Kind.WET, s);
        boolean inWater = s.getFluidState().is(FluidTags.WATER) && s.getFluidState().isSource();
        if (inWater && !s.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO)
                && (s.getBlock() instanceof SeaPickleBlock || s.is(BlockTags.CORALS) || s.is(BlockTags.WALL_CORALS)
                || s.is(Blocks.KELP) || s.is(Blocks.SEAGRASS))) {
            return new Cell(Kind.WET, s);
        }
        return new Cell(Kind.EXACT, s);
    }

    BuildPlan turned() {
        Map<BlockPos, Cell> c = new LinkedHashMap<>();
        for (Map.Entry<BlockPos, Cell> e : cells.entrySet()) {
            Cell old = e.getValue();
            c.put(turn(e.getKey()), old.state == null ? old
                    : new Cell(old.kind, old.state.rotate(Rotation.CLOCKWISE_90)));
        }
        return new BuildPlan(name, farm, clearRest, c, length, height, width, middle == null ? null : turn(middle));
    }

    private BlockPos turn(BlockPos p) {
        return new BlockPos(length - 1 - p.getZ(), p.getY(), p.getX());
    }

    // -------------------------------------------------------------- the smart bits

    private void sortOut() {
        Set<BlockPos> coral = new HashSet<>();
        List<BlockPos> plants = new ArrayList<>();
        for (Map.Entry<BlockPos, Cell> e : cells.entrySet()) {
            Cell c = e.getValue();
            switch (c.kind) {
                case WATER -> fill.add(e.getKey());
                case SOIL -> soil.add(e.getKey());
                case CORAL -> {
                    wet.add(e.getKey());
                    coral.add(e.getKey());
                }
                case WET -> {
                    if (c.state.is(BlockTags.CORAL_BLOCKS)) {
                        wet.add(e.getKey());
                        coral.add(e.getKey());
                    } else {
                        plants.add(e.getKey());
                        fill.add(e.getKey());
                    }
                }
                case ANY -> {
                    if (c.state != null && c.state.is(Blocks.LAVA)) lava++;
                }
                default -> { }
            }
        }
        wet.addAll(plants);
        // Coral spots get water first too, but only where it can't run out of the build.
        boolean changed = true;
        while (changed) changed = coral.removeIf(p -> !holdsWater(p, coral));
        for (BlockPos p : wet) if (coral.contains(p)) fill.add(p);
        fill.sort(Comparator.comparingInt(BlockPos::getY));
    }

    private boolean holdsWater(BlockPos p, Set<BlockPos> coral) {
        for (Direction d : Direction.values()) {
            if (d == Direction.UP) continue;
            BlockPos next = p.relative(d);
            Cell c = cells.get(next);
            if (c == null) return false;
            boolean full = c.kind == Kind.SOLID || c.kind == Kind.WATER || c.kind == Kind.WET && !isCoral(c)
                    || c.kind == Kind.EXACT && fullBlock(c.state);
            if (!full && !coral.contains(next)) return false;
        }
        return true;
    }

    static boolean isCoral(Cell c) {
        return c.kind == Kind.CORAL || c.kind == Kind.WET && c.state.is(BlockTags.CORAL_BLOCKS);
    }

    static boolean fullBlock(BlockState s) {
        return s.getFluidState().isEmpty() && s.isCollisionShapeFullBlock(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
    }

    /** Good for walls: full, doesn't fall, and not something you'd be sad to lose. */
    static boolean goodWall(BlockState s) {
        return fullBlock(s) && !(s.getBlock() instanceof FallingBlock) && !s.hasBlockEntity()
                && !s.is(BlockTags.CORAL_BLOCKS) && !s.is(BlockTags.SHULKER_BOXES) && !s.is(BlockTags.BEACON_BASE_BLOCKS)
                && !s.is(BlockTags.LEAVES) && !s.is(Blocks.TNT) && !s.is(Blocks.OBSIDIAN)
                && !s.is(Blocks.CRYING_OBSIDIAN) && !s.is(Blocks.ANCIENT_DEBRIS) && !s.is(Blocks.SPONGE)
                && !s.is(Blocks.WET_SPONGE) && !s.is(Blocks.MAGMA_BLOCK) && !s.is(Blocks.ICE);
    }

    static boolean goodSoil(BlockState s) {
        return s.is(Blocks.DIRT) || s.is(Blocks.GRASS_BLOCK) || s.is(Blocks.FARMLAND) || s.is(Blocks.COARSE_DIRT)
                || s.is(Blocks.DIRT_PATH);
    }

    static boolean isWater(BlockState s) {
        return s.getFluidState().is(FluidTags.WATER) && s.getFluidState().isSource();
    }

    static boolean anyWater(BlockState s) {
        return s.getFluidState().is(FluidTags.WATER);
    }

    /** Is this under-water thing in place and alive? */
    static boolean wetDone(Cell c, BlockState now) {
        return c.kind == Kind.CORAL ? now.is(BlockTags.CORAL_BLOCKS) : now.is(c.state.getBlock());
    }

    /**
     * What the walking builder should put here right now. Null means leave it alone, because it's fine already or
     * because it's a job for a bucket.
     */
    BlockState wanted(BlockPos spot, BlockState now, List<BlockState> carrying) {
        Cell c = cells.get(spot);
        if (c == null) return clearRest && !now.isAir() && now.getFluidState().isEmpty() ? air() : null;
        switch (c.kind) {
            case EXACT:
                return c.state;
            case SOLID:
                if (fullBlock(now)) return null;
                for (BlockState s : carrying) if (goodWall(s)) return s;
                return Blocks.COBBLESTONE.defaultBlockState();
            case SOIL:
                return goodSoil(now) ? null : Blocks.DIRT.defaultBlockState();
            case CLEAR:
                return now.isAir() || now.getBlock() instanceof CropBlock ? null : air();
            case WATER:
                return now.isAir() || anyWater(now) ? null : air();
            case CORAL:
            case WET:
                return now.isAir() || anyWater(now) || wetDone(c, now) ? null : air();
            default:
                return null;
        }
    }

    private static BlockState air() {
        return Blocks.AIR.defaultBlockState();
    }

    /** Blocks the build takes in total, as words and amounts. Used for the list in the menu. */
    Map<String, Integer> shopping() {
        Map<String, Integer> list = new LinkedHashMap<>();
        Map<Block, Integer> exact = new HashMap<>();
        for (Cell c : cells.values()) {
            switch (c.kind) {
                case SOLID -> list.merge("Any full blocks", 1, Integer::sum);
                case SOIL -> list.merge("Dirt (less if it's grass)", 1, Integer::sum);
                case CORAL -> list.merge("Living coral blocks", 1, Integer::sum);
                case EXACT, WET -> {
                    int n = amount(c.state);
                    if (n > 0) exact.merge(c.state.getBlock(), n, Integer::sum);
                }
                default -> { }
            }
        }
        List<Map.Entry<Block, Integer>> sorted = new ArrayList<>(exact.entrySet());
        sorted.sort((a, b) -> b.getValue() - a.getValue());
        for (Map.Entry<Block, Integer> e : sorted) list.merge(e.getKey().getName().getString(), e.getValue(), Integer::sum);
        if (!fill.isEmpty()) list.put("Water buckets", 2);
        if (farm == Farm.PICKLE) list.put("Bone meal", 64);
        if (farm == Farm.CROPS) {
            list.put("Hoe", 1);
            list.put("Seeds, carrots or potatoes", soil.size());
        }
        return list;
    }

    /** Doors and beds are two spots but one item, and a double slab is one spot but two. */
    static int amount(BlockState s) {
        String text = s.toString();
        if (text.contains("half=upper") || text.contains("part=head")) return 0;
        return text.contains("type=double") ? 2 : 1;
    }
}
