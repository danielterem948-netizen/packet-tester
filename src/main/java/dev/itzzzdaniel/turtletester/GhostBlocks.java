package dev.itzzzdaniel.turtletester;

import java.io.IOException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Mirror;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Reads the schematic you placed in Litematica: the same blocks, the same spot, turned and mirrored the same way.
 * Litematica isn't part of this mod, so everything is looked up by name while the game runs.
 */
final class GhostBlocks {
    private static final long MOST_SPOTS = 4_000_000;

    /** The plan and the low corner of it in the world. */
    record Placed(BuildPlan plan, BlockPos corner) {}

    private GhostBlocks() {}

    static boolean installed() {
        return FabricLoader.getInstance().isModLoaded("litematica");
    }

    static Placed read() throws IOException {
        if (!installed()) throw new IOException("Litematica isn't installed");
        try {
            Object manager = Class.forName("fi.dy.masa.litematica.data.DataManager")
                    .getMethod("getSchematicPlacementManager").invoke(null);
            Object placement = call(manager, "getSelectedSchematicPlacement");
            if (placement == null) {
                List<?> all = (List<?>) call(manager, "getAllSchematicsPlacements");
                if (all.isEmpty()) throw new IOException("Place a schematic in Litematica first");
                if (all.size() > 1) throw new IOException("Select one placement in Litematica");
                placement = all.get(0);
            }
            return read(placement);
        } catch (ReflectiveOperationException | LinkageError | ClassCastException e) {
            throw new IOException("Can't read this Litematica version");
        }
    }

    private static Placed read(Object placement) throws ReflectiveOperationException, IOException {
        BlockPos origin = (BlockPos) call(placement, "getOrigin");
        Mirror mirror = (Mirror) call(placement, "getMirror");
        Rotation rotation = (Rotation) call(placement, "getRotation");
        Object schematic = call(placement, "getSchematic");
        Map<?, ?> regions = (Map<?, ?>) call(placement, "getEnabledRelativeSubRegionPlacements");

        Map<BlockPos, BlockState> world = new LinkedHashMap<>();
        BlockPos low = null;
        BlockPos high = null;
        long spots = 0;
        for (Map.Entry<?, ?> e : regions.entrySet()) {
            BlockPos size = (BlockPos) call(schematic, "getAreaSize", e.getKey());
            Object blocks = call(schematic, "getSubRegionContainer", e.getKey());
            if (size == null || blocks == null) continue;
            int w = Math.abs(size.getX());
            int h = Math.abs(size.getY());
            int l = Math.abs(size.getZ());
            spots += (long) w * h * l;
            if (spots > MOST_SPOTS) throw new IOException("This schematic is too big");

            Mirror ownMirror = (Mirror) call(e.getValue(), "getMirror");
            Rotation ownRotation = (Rotation) call(e.getValue(), "getRotation");
            BlockPos start = origin.offset(turn((BlockPos) call(e.getValue(), "getPos"), mirror, rotation));
            // A region can be drawn from any corner, so a side can be negative.
            BlockPos shift = new BlockPos(Math.min(0, size.getX() + 1), Math.min(0, size.getY() + 1),
                    Math.min(0, size.getZ() + 1));
            Rotation bothRotations = rotation.getRotated(ownRotation);
            Mirror blockMirror = ownMirror;
            if (ownMirror != Mirror.NONE
                    && (rotation == Rotation.CLOCKWISE_90 || rotation == Rotation.COUNTERCLOCKWISE_90)) {
                blockMirror = ownMirror == Mirror.FRONT_BACK ? Mirror.LEFT_RIGHT : Mirror.FRONT_BACK;
            }

            for (int corner = 0; corner < 8; corner++) {
                BlockPos p = start.offset(turn(turn(shift.offset((corner & 1) * (w - 1), (corner >> 1 & 1) * (h - 1),
                        (corner >> 2) * (l - 1)), mirror, rotation), ownMirror, ownRotation));
                low = low == null ? p : new BlockPos(Math.min(low.getX(), p.getX()), Math.min(low.getY(), p.getY()),
                        Math.min(low.getZ(), p.getZ()));
                high = high == null ? p : new BlockPos(Math.max(high.getX(), p.getX()), Math.max(high.getY(), p.getY()),
                        Math.max(high.getZ(), p.getZ()));
            }
            Method get = blocks.getClass().getMethod("get", int.class, int.class, int.class);
            for (int y = 0; y < h; y++) {
                for (int z = 0; z < l; z++) {
                    for (int x = 0; x < w; x++) {
                        BlockState s = (BlockState) get.invoke(blocks, x, y, z);
                        if (s.isAir()) continue;
                        BlockPos p = start.offset(turn(turn(shift.offset(x, y, z), mirror, rotation),
                                ownMirror, ownRotation));
                        world.put(p, s.mirror(mirror).mirror(blockMirror).rotate(bothRotations));
                    }
                }
            }
        }
        if (low == null || world.isEmpty()) throw new IOException("That placement is empty");

        List<BlockPos> order = new ArrayList<>(world.keySet());
        order.sort(java.util.Comparator.comparingInt(BlockPos::getY));
        Map<BlockPos, BuildPlan.Cell> cells = new LinkedHashMap<>();
        for (BlockPos p : order) {
            BuildPlan.Cell c = BuildPlan.read(world.get(p));
            if (c != null) cells.put(p.subtract(low), c);
        }
        // With more than one region, the space between them isn't part of the schematic.
        return new Placed(new BuildPlan((String) call(placement, "getName"), BuildPlan.Farm.NONE, regions.size() == 1,
                cells, high.getX() - low.getX() + 1, high.getY() - low.getY() + 1, high.getZ() - low.getZ() + 1, null), low);
    }

    /** Mirrors first and then turns around 0, 0, the same as Litematica. */
    private static BlockPos turn(BlockPos p, Mirror mirror, Rotation rotation) {
        int x = mirror == Mirror.FRONT_BACK ? -p.getX() : p.getX();
        int z = mirror == Mirror.LEFT_RIGHT ? -p.getZ() : p.getZ();
        return switch (rotation) {
            case CLOCKWISE_90 -> new BlockPos(-z, p.getY(), x);
            case CLOCKWISE_180 -> new BlockPos(-x, p.getY(), -z);
            case COUNTERCLOCKWISE_90 -> new BlockPos(z, p.getY(), -x);
            default -> new BlockPos(x, p.getY(), z);
        };
    }

    private static Object call(Object on, String name) throws ReflectiveOperationException {
        return on.getClass().getMethod(name).invoke(on);
    }

    private static Object call(Object on, String name, Object text) throws ReflectiveOperationException {
        return on.getClass().getMethod(name, String.class).invoke(on, text);
    }
}
