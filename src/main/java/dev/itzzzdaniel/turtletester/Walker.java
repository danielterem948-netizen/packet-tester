package dev.itzzzdaniel.turtletester;

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.Settings;
import baritone.api.pathing.goals.GoalBlock;
import baritone.api.pathing.goals.GoalNear;
import baritone.api.schematic.ISchematic;
import baritone.api.schematic.format.ISchematicFormat;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** The only place that talks to Baritone. It finds paths and places blocks, Auto Build tells it what and where. */
final class Walker {
    private static final long MOST_SPOTS = 4_000_000;
    /** Things that change by themselves, or that Auto Build sets at the end. */
    private static final List<String> IGNORED = List.of("waterlogged", "north", "south", "east", "west", "up", "down",
            "powered", "power", "lit", "open", "extended", "triggered", "distance", "persistent", "snowy", "age",
            "moisture", "occupied", "enabled", "attached", "in_wall", "locked", "delay", "mode", "note", "instrument",
            "level", "stage", "has_record", "has_book", "short", "crafting", "disarmed", "shape");

    private static boolean broken;
    private static String lastWords = "";

    private Walker() {}

    /** Keeps Baritone locked: no chat commands, and it stops the moment you're somewhere it isn't allowed. */
    static void lock() {
        if (broken) return;
        try {
            Settings s = BaritoneAPI.getSettings();
            s.chatControl.value = false;
            s.chatControlAnyway.value = false;
            s.prefixControl.value = false;
            s.logger.value = message -> lastWords = message.getString();
            if (!Guard.allowedHere() && busy()) stop();
        } catch (LinkageError | RuntimeException e) {
            broken = true;
        }
    }

    static boolean works() {
        return !broken;
    }

    static String lastWords() {
        return lastWords;
    }

    private static IBaritone it() {
        return BaritoneAPI.getProvider().getPrimaryBaritone();
    }

    private static void rules(boolean mayBreak, boolean mayPlace, boolean layers, boolean smooth) {
        Settings s = BaritoneAPI.getSettings();
        s.allowBreak.value = mayBreak;
        s.allowPlace.value = mayPlace;
        s.allowInventory.value = true;
        s.buildInLayers.value = layers;
        s.smoothLook.value = smooth;
        s.okIfWater.value = false;
        s.farmWaitForGrowth.value = true;
        s.buildIgnoreProperties.value = new ArrayList<>(IGNORED);
    }

    static void build(BuildPlan plan, BlockPos corner, boolean mayBreak, boolean layers, boolean smooth) {
        rules(mayBreak, true, layers, smooth);
        it().getBuilderProcess().build(plan.name, new Shell(plan, mayBreak), corner);
    }

    static boolean building() {
        return it().getBuilderProcess().isActive();
    }

    static boolean buildPaused() {
        return it().getBuilderProcess().isPaused();
    }

    static void resumeBuild() {
        it().getBuilderProcess().resume();
    }

    /** Walks without touching any blocks, so it can't wreck the farm on the way. */
    static void walkTo(BlockPos feet, int close, boolean smooth) {
        rules(false, false, true, smooth);
        it().getCustomGoalProcess().setGoalAndPath(close <= 0 ? new GoalBlock(feet) : new GoalNear(feet, close));
    }

    static void farm(BlockPos middle, int range, boolean smooth) {
        rules(false, false, true, smooth);
        it().getFarmProcess().farm(range, middle);
    }

    static boolean farming() {
        return it().getFarmProcess().isActive();
    }

    static boolean busy() {
        IBaritone b = it();
        return b.getCustomGoalProcess().isActive() || b.getBuilderProcess().isActive() || b.getFarmProcess().isActive()
                || b.getPathingBehavior().isPathing();
    }

    static void stop() {
        if (broken) return;
        try {
            it().getPathingBehavior().cancelEverything();
        } catch (LinkageError | RuntimeException e) {
            broken = true;
        }
    }

    /** Reads a schematic file. The message of the exception is made for showing to you. */
    static BuildPlan read(File file) throws IOException {
        Optional<ISchematicFormat> format = BaritoneAPI.getProvider().getSchematicSystem().getByFile(file);
        if (format.isEmpty()) throw new IOException("Not a schematic file");
        ISchematic s;
        try (InputStream in = new BufferedInputStream(Files.newInputStream(file.toPath()))) {
            s = format.get().parse(in);
        } catch (RuntimeException e) {
            String why = e.getMessage() == null ? "" : e.getMessage();
            throw new IOException(why.contains("too old") ? "Too old. Save it again in a newer Litematica"
                    : why.contains("Sponge") ? "Too new. Save it as a .litematic instead" : "Can't read this file");
        }
        int w = s.widthX();
        int h = s.heightY();
        int l = s.lengthZ();
        if ((long) w * h * l > MOST_SPOTS) throw new IOException("Too big (" + w + " x " + h + " x " + l + ")");
        BlockState air = Blocks.AIR.defaultBlockState();
        Map<BlockPos, BuildPlan.Cell> cells = new LinkedHashMap<>();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                for (int z = 0; z < l; z++) {
                    if (!s.inSchematic(x, y, z, air)) continue;
                    BuildPlan.Cell c = BuildPlan.read(s.desiredState(x, y, z, air, List.of()));
                    if (c != null) cells.put(new BlockPos(x, y, z), c);
                }
            }
        }
        if (cells.isEmpty()) throw new IOException("There's nothing in it");
        return new BuildPlan(file.getName(), BuildPlan.Farm.NONE, true, cells, w, h, l, null);
    }

    /** Everything in a plan that isn't a job for a bucket. */
    private record Shell(BuildPlan plan, boolean mayBreak) implements ISchematic {
        @Override
        public boolean inSchematic(int x, int y, int z, BlockState now) {
            if (x < 0 || y < 0 || z < 0 || x >= plan.width || y >= plan.height || z >= plan.length) return false;
            BlockState there = now == null ? Blocks.AIR.defaultBlockState() : now;
            BlockState want = plan.wanted(new BlockPos(x, y, z), there, List.of());
            return want != null && (mayBreak || !want.isAir());
        }

        @Override
        public BlockState desiredState(int x, int y, int z, BlockState now, List<BlockState> carrying) {
            BlockState there = now == null ? Blocks.AIR.defaultBlockState() : now;
            BlockState want = plan.wanted(new BlockPos(x, y, z), there, carrying == null ? List.of() : carrying);
            return want == null ? there : want;
        }

        @Override
        public int widthX() {
            return plan.width;
        }

        @Override
        public int heightY() {
            return plan.height;
        }

        @Override
        public int lengthZ() {
            return plan.length;
        }
    }
}
