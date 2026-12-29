package dev.itzzzdaniel.turtletester;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import net.fabricmc.loader.api.FabricLoader;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SeaPickleBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.lwjgl.glfw.GLFW;

/**
 * Builds schematics and farms, and runs the farms. It never keeps a list of what it did. It looks at the world every
 * time and does the next thing that's missing, so you can stop it, log off or break something and it still works.
 */
public final class AutoBuild extends Module {
    static final String LITEMATICA = "litematica placement";
    private static final int PREVIEW = 2400;
    private static final List<Integer> KEYS = List.of(GLFW.GLFW_KEY_ENTER, GLFW.GLFW_KEY_UP, GLFW.GLFW_KEY_DOWN,
            GLFW.GLFW_KEY_LEFT, GLFW.GLFW_KEY_RIGHT, GLFW.GLFW_KEY_PAGE_UP, GLFW.GLFW_KEY_PAGE_DOWN);
    private static final double EYES = 1.62;
    private static final int COLLECT_AFTER = 3;
    private static final Vec3[] SPOTS_ON_FACE = {
        new Vec3(0.5, 0.5, 0), new Vec3(0.25, 0.25, 0), new Vec3(0.75, 0.25, 0), new Vec3(0.25, 0.75, 0),
        new Vec3(0.75, 0.75, 0), new Vec3(0.5, 0.85, 0), new Vec3(0.5, 0.15, 0)
    };

    private final Slider delay = slider("Wait between clicks", 5, 2, 20, 1);
    private final Slider mayBreak = toggle("Break what's in the way", true);
    private final Slider layers = toggle("One layer at a time", true);
    private final Slider smooth = toggle("Smooth turning", false);
    private final Slider keepFarming = toggle("Run the farm after", true);
    private final Slider outline = toggle("Show outline", true);

    private BuildPlan plan;
    private String choice = "";
    private BlockPos corner;
    private int turns;
    private String place = "";
    private String problem = "";
    private int previewTicks;
    /** The outline follows your crosshair until you click. */
    private boolean aiming;
    private final Set<Integer> held = new HashSet<>();

    private boolean shellDone;
    private int shellTries;
    private int cooldown;
    private int waited;
    private int carriedBefore;
    private String status = "";
    private List<String> missing = List.of();
    private int percent;
    private Aim aim;
    private int aimed;
    private int rounds;
    private int noGrowth;
    private boolean fedLast;
    private int collectTries;
    private boolean collecting;
    private final Set<BlockPos> badStands = new HashSet<>();
    private final Map<BlockPos, Integer> failures = new HashMap<>();
    /** Clicks that should have changed something, so a server that says no doesn't make it click forever. */
    private final Map<BlockPos, Integer> clicks = new HashMap<>();

    /** Where to stand and exactly what to click from there. */
    private record Aim(BlockPos cell, BlockPos stand, BlockHitResult hit) {}

    /** Works out what you'd hit from some eye position, or null if it isn't what we want. */
    private interface Look {
        BlockHitResult from(Vec3 eye);
    }

    AutoBuild() {
        super("Auto Build", Category.MISC, "Builds a schematic or a farm by itself. Pick one first.");
    }

    // ---------------------------------------------------------------- picking

    static File folder() {
        return FabricLoader.getInstance().getGameDir().resolve("schematics").toFile();
    }

    static List<String> files() {
        List<String> names = new ArrayList<>();
        File[] found = folder().listFiles();
        if (found == null) return names;
        for (File f : found) {
            String n = f.getName().toLowerCase(java.util.Locale.ROOT);
            if (f.isFile() && (n.endsWith(".litematic") || n.endsWith(".schem") || n.endsWith(".schematic"))) {
                names.add(f.getName());
            }
        }
        names.sort(String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    String choice() {
        return choice;
    }

    BuildPlan plan() {
        return plan;
    }

    String problem() {
        return problem;
    }

    void pick(String wanted) {
        setEnabled(false);
        aiming = false;
        turns = 0;
        choose(wanted);
        if (plan == null) return;
        if (fromLitematica()) Store.save();
        else putHere();
    }

    private void choose(String wanted) {
        choice = wanted;
        plan = null;
        problem = "";
        try {
            if (wanted.equals("pickles")) plan = BuildPlan.pickleFarm();
            else if (wanted.equals("crops")) plan = BuildPlan.cropField();
            else if (wanted.equals(LITEMATICA)) {
                GhostBlocks.Placed ghost = GhostBlocks.read();
                plan = ghost.plan();
                corner = ghost.corner();
                turns = 0;
                place = Guard.place();
                previewTicks = PREVIEW;
            }
            else if (!wanted.isEmpty()) {
                if (!Walker.works()) throw new IOException("Baritone didn't load");
                // Only the name, so a saved setting can't point outside the folder.
                plan = Walker.read(new File(folder(), new File(wanted).getName()));
            }
        } catch (IOException | LinkageError e) {
            problem = e instanceof IOException && e.getMessage() != null ? e.getMessage() : "Can't read this file";
            return;
        }
        for (int i = 0; i < turns && plan != null; i++) plan = plan.turned();
        reset();
    }

    /** Litematica decides where this one goes, so it has to be moved there. */
    boolean fromLitematica() {
        return choice.equals(LITEMATICA);
    }

    // ----------------------------------------------------------------- moving

    /** Closes the menu and lets you aim the outline. */
    void startAiming() {
        if (plan == null || fromLitematica()) return;
        setEnabled(false);
        aiming = true;
        previewTicks = PREVIEW;
        place = Guard.place();
        Minecraft.getInstance().setScreen(null);
    }

    boolean moving() {
        return !isEnabled() && plan != null && corner != null && previewTicks > 0 && place.equals(Guard.place());
    }

    /** Runs before the game looks at your clicks, so placing the outline doesn't hit or place a block. */
    void beforeClicks(Minecraft mc) {
        if (!aiming) return;
        if (mc.screen != null || !moving()) {
            aiming = false;
            return;
        }
        previewTicks = PREVIEW;
        follow(mc);
        if (took(mc.options.keyUse)) turn();
        if (took(mc.options.keyAttack)) {
            aiming = false;
            reset();
            Store.save();
        }
    }

    private static boolean took(KeyMapping key) {
        boolean clicked = false;
        while (key.consumeClick()) clicked = true;
        key.setDown(false);
        return clicked;
    }

    private int down() {
        return plan.farm == BuildPlan.Farm.CROPS ? 2 : plan.farm == BuildPlan.Farm.PICKLE ? 1 : 0;
    }

    /** Puts the middle of it on the block you look at. */
    private void follow(Minecraft mc) {
        if (!(mc.player.pick(80, 1, false) instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) return;
        BlockPos spot = hit.getBlockPos().relative(hit.getDirection());
        corner = spot.offset(-plan.width / 2, -down(), -plan.length / 2);
    }

    /** Arrow keys and page up/down, seen from where you look. Enter starts it. */
    private void keys(Minecraft mc) {
        if (mc.screen != null || aiming || !moving()) {
            // Counts as held already, so the Enter that sends a chat message doesn't start building.
            held.addAll(KEYS);
            return;
        }
        if (pressed(mc, GLFW.GLFW_KEY_ENTER)) {
            setEnabled(true);
            return;
        }
        if (fromLitematica()) return;
        Direction ahead = mc.player.getDirection();
        if (pressed(mc, GLFW.GLFW_KEY_UP)) nudge(ahead);
        if (pressed(mc, GLFW.GLFW_KEY_DOWN)) nudge(ahead.getOpposite());
        if (pressed(mc, GLFW.GLFW_KEY_LEFT)) nudge(ahead.getCounterClockWise());
        if (pressed(mc, GLFW.GLFW_KEY_RIGHT)) nudge(ahead.getClockWise());
        if (pressed(mc, GLFW.GLFW_KEY_PAGE_UP)) nudge(Direction.UP);
        if (pressed(mc, GLFW.GLFW_KEY_PAGE_DOWN)) nudge(Direction.DOWN);
    }

    private boolean pressed(Minecraft mc, int key) {
        if (InputConstants.isKeyDown(mc.getWindow(), key)) return held.add(key);
        held.remove(key);
        return false;
    }

    private void nudge(Direction way) {
        corner = corner.relative(way);
        previewTicks = PREVIEW;
        reset();
        Store.save();
    }

    /** A little in front of you, with the floor level with the ground you're standing on. */
    void putHere() {
        Minecraft mc = Minecraft.getInstance();
        if (plan == null || mc.player == null || fromLitematica()) return;
        Direction d = mc.player.getDirection();
        BlockPos feet = mc.player.blockPosition();
        int x = d.getStepX() > 0 ? 2 : d.getStepX() < 0 ? -1 - plan.width : -plan.width / 2;
        int z = d.getStepZ() > 0 ? 2 : d.getStepZ() < 0 ? -1 - plan.length : -plan.length / 2;
        corner = feet.offset(x, -down(), z);
        place = Guard.place();
        previewTicks = PREVIEW;
        reset();
        Store.save();
    }

    void turn() {
        if (plan == null || fromLitematica()) return;
        turns = (turns + 1) % 4;
        plan = plan.turned();
        previewTicks = PREVIEW;
        reset();
        Store.save();
    }

    private void reset() {
        Walker.stop();
        shellDone = false;
        shellTries = 0;
        cooldown = 0;
        waited = 0;
        aim = null;
        aimed = 0;
        rounds = 0;
        noGrowth = 0;
        fedLast = false;
        collecting = false;
        collectTries = 0;
        badStands.clear();
        failures.clear();
        clicks.clear();
        missing = List.of();
        status = "Starting";
        percent = 0;
    }

    @Override
    public String save() {
        if (corner == null) return choice;
        return choice + "|" + corner.getX() + "," + corner.getY() + "," + corner.getZ() + "|" + turns + "|" + place;
    }

    @Override
    public void load(String saved) {
        String[] p = saved.split("\\|", 4);
        if (p.length == 4) {
            String[] n = p[1].split(",");
            if (n.length != 3) return;
            corner = new BlockPos(Integer.parseInt(n[0]), Integer.parseInt(n[1]), Integer.parseInt(n[2]));
            turns = Integer.parseInt(p[2]) & 3;
            place = p[3];
        }
        // The file itself is only read once you turn it on.
        choice = p[0];
    }

    @Override
    protected boolean comesBack() {
        return false;
    }

    @Override
    public String buttonText() {
        return choice.isEmpty() ? "Pick what to build" : "Building: " + title(choice);
    }

    static String title(String choice) {
        if (choice.equals(LITEMATICA)) return "My Litematica placement";
        return choice.equals("pickles") ? "Sea pickle farm" : choice.equals("crops") ? "Crop field" : choice;
    }

    @Override
    public void pressButton() {
        Minecraft mc = Minecraft.getInstance();
        if (plan == null && !choice.isEmpty()) choose(choice);
        mc.setScreen(new BuildScreen(mc.screen, this));
    }

    // ---------------------------------------------------------------- on and off

    @Override
    protected void onEnable() {
        aiming = false;
        // Litematica's is read again every time, in case you moved it.
        if (fromLitematica() || plan == null && !choice.isEmpty()) choose(choice);
        reset();
        if (!Walker.works()) status = "Baritone didn't load, so this can't walk";
        else if (plan == null) status = problem.isEmpty() ? "Pick what to build in its settings" : problem;
    }

    @Override
    protected void onDisable() {
        Walker.stop();
        aim = null;
    }

    boolean draws() {
        return outline.on() && plan != null && corner != null && (isEnabled() || previewTicks > 0)
                && place.equals(Guard.place());
    }

    List<String> lines() {
        List<String> all = new ArrayList<>();
        if (!isEnabled()) {
            all.add(plan.name);
            if (aiming) {
                all.add("Left click: put it here");
                all.add("Right click: turn it");
            } else {
                if (fromLitematica()) all.add("Move it in Litematica");
                else all.add("Arrow keys, Page Up/Down: move it");
                all.add("Enter: start building");
            }
            return all;
        }
        all.add(plan == null ? "Auto Build" : plan.name + "  " + percent + "%");
        all.add(status);
        for (int i = 0; i < Math.min(5, missing.size()); i++) all.add(missing.get(i));
        if (missing.size() > 5) all.add("+" + (missing.size() - 5) + " more");
        return all;
    }

    void draw(Boxes boxes) {
        AABB all = new AABB(corner.getX(), corner.getY(), corner.getZ(), corner.getX() + plan.width,
                corner.getY() + plan.height, corner.getZ() + plan.length);
        boxes.box(all, 0x35D07F, false);
        if (plan.cells.size() > 700) return;
        Level level = Minecraft.getInstance().level;
        for (Map.Entry<BlockPos, BuildPlan.Cell> e : plan.cells.entrySet()) {
            BlockPos p = corner.offset(e.getKey());
            BuildPlan.Cell c = e.getValue();
            if (c.kind() == BuildPlan.Kind.CLEAR || done(level, p, c)) continue;
            int color = switch (c.kind()) {
                case WATER -> 0x4C8DFF;
                case CORAL -> 0xFF6FB5;
                case WET -> 0xB6E34A;
                case SOIL -> 0xB5835A;
                default -> 0xC9D2DE;
            };
            boxes.box(new AABB(p).deflate(0.12), color, false);
        }
    }

    /** Counts down the preview even while it's off. */
    void tickPreview() {
        if (previewTicks > 0) previewTicks--;
        if (Guard.allowedHere()) keys(Minecraft.getInstance());
    }

    // ---------------------------------------------------------------- the brain

    private static boolean done(Level level, BlockPos p, BuildPlan.Cell c) {
        BlockState now = level.getBlockState(p);
        return switch (c.kind()) {
            case EXACT -> now.is(c.state().getBlock());
            case SOLID -> BuildPlan.fullBlock(now);
            case SOIL -> BuildPlan.goodSoil(now);
            case WATER -> BuildPlan.isWater(now);
            case CORAL, WET -> BuildPlan.wetDone(c, now);
            default -> true;
        };
    }

    @Override
    protected void onTick() {
        Minecraft mc = Minecraft.getInstance();
        if (plan == null || corner == null || !Walker.works()) return;
        if (!place.equals(Guard.place())) {
            status = "That build is in another world. Pick a new spot";
            return;
        }
        if (Modules.FREECAM.active()) {
            Walker.stop();
            shellDone = false;
            aim = null;
            status = "Paused while Freecam is on";
            return;
        }
        if (mc.player.tickCount % (plan.cells.size() > 50_000 ? 200 : 20) == 0) takeStock(mc);
        if (mc.player.tickCount % 400 == 0) badStands.clear();
        if (cooldown > 0) {
            cooldown--;
            return;
        }
        if (!shellDone) {
            shell(mc);
            return;
        }
        if (aim != null) {
            carryOut(mc);
            return;
        }
        if (water(mc) || underWater(mc) || till(mc) || tune(mc)) return;
        int skipped = skipped(mc.level);
        if (skipped > 0 && plan.farm != BuildPlan.Farm.NONE) {
            status = "Couldn't finish " + skipped + " spots. Turn it off and on to try again";
            return;
        }
        if (keepFarming.on() && plan.farm == BuildPlan.Farm.PICKLE) pickles(mc);
        else if (keepFarming.on() && plan.farm == BuildPlan.Farm.CROPS) crops();
        else finish(skipped);
    }

    /** Spots it gave up on that still aren't right. */
    private int skipped(Level level) {
        int n = 0;
        for (Map.Entry<BlockPos, BuildPlan.Cell> e : plan.cells.entrySet()) {
            BuildPlan.Kind k = e.getValue().kind();
            if (k == BuildPlan.Kind.EXACT || k == BuildPlan.Kind.SOLID || k == BuildPlan.Kind.CLEAR) continue;
            BlockPos p = corner.offset(e.getKey());
            if (gaveUp(p) && !done(level, p, e.getValue())) n++;
        }
        return n;
    }

    private void finish(int skipped) {
        String extra = skipped > 0 ? ", but I couldn't do " + skipped + " spots" : "";
        if (plan.lava > 0) extra += ". Lava is up to you (" + plan.lava + ")";
        Modules.say("Finished building " + plan.name + extra);
        setEnabled(false);
    }

    /** Step 1: walls, floors and everything dry. Baritone does this part. */
    private void shell(Minecraft mc) {
        if (Walker.building()) {
            if (!Walker.buildPaused()) {
                status = "Building";
                waited = 0;
                return;
            }
            status = missing.isEmpty() ? "Stuck, trying again soon" : "Waiting for blocks";
            int carrying = carrying(mc);
            if (++waited > 200 || carrying != carriedBefore) {
                waited = 0;
                carriedBefore = carrying;
                Walker.resumeBuild();
            }
            return;
        }
        int wrong = wrongShell(mc.level);
        if (wrong == 0) {
            Walker.stop();
            shellDone = true;
            cooldown = 10;
            return;
        }
        if (shellTries++ >= 4) {
            // Some blocks can't be placed the way the file wants. Better to go on than to loop forever.
            Walker.stop();
            shellDone = true;
            Modules.say("Auto Build: " + wrong + " blocks are still wrong, moving on");
            return;
        }
        status = "Planning";
        carriedBefore = carrying(mc);
        Walker.build(plan, corner, mayBreak.on(), layers.on(), smooth.on());
        cooldown = 20;
    }

    private int wrongShell(Level level) {
        int wrong = 0;
        for (Map.Entry<BlockPos, BuildPlan.Cell> e : plan.cells.entrySet()) {
            BlockPos p = corner.offset(e.getKey());
            if (!level.hasChunk(p.getX() >> 4, p.getZ() >> 4)) {
                wrong++;
                continue;
            }
            BlockState now = level.getBlockState(p);
            BlockState want = plan.wanted(e.getKey(), now, List.of());
            if (want == null || want.isAir() && (now.isAir() || !mayBreak.on())) continue;
            if (!now.is(want.getBlock())) wrong++;
        }
        return wrong;
    }

    /** Step 2: water, one layer at a time, using as few buckets as it can. */
    private boolean water(Minecraft mc) {
        List<BlockPos> todo = new ArrayList<>();
        int lowest = Integer.MAX_VALUE;
        for (BlockPos rel : plan.fill) {
            BlockPos p = corner.offset(rel);
            if (gaveUp(p) || rel.getY() > lowest) continue;
            BlockState now = mc.level.getBlockState(p);
            if (BuildPlan.isWater(now)) continue;
            BuildPlan.Cell c = plan.cells.get(rel);
            if (BuildPlan.isCoral(c) && now.is(BlockTags.CORAL_BLOCKS)) continue;
            // Something solid ended up here, like coral that died. The builder clears it out again.
            if (!now.isAir() && !BuildPlan.anyWater(now)) {
                if (!mayBreak.on()) continue;
                shellDone = false;
                shellTries = Math.min(shellTries, 2);
                return true;
            }
            lowest = rel.getY();
            todo.add(p);
        }
        if (todo.isEmpty()) return false;
        if (mc.level.dimension() == Level.NETHER) {
            status = "Water dries up in the Nether, build it somewhere else";
            return true;
        }
        if (find(mc, s -> s.is(Items.WATER_BUCKET)) < 0) return refill(mc);
        status = "Pouring water (" + todo.size() + " spots left)";
        // Water fills a gap by itself when two sides are sources, so pour where that helps the most.
        List<BlockPos> gaps = List.copyOf(todo);
        todo.sort(Comparator.comparingInt(p -> -fillsBeside(mc.level, p, gaps)));
        return plan(mc, todo, p -> eye -> placeInto(mc, eye, p));
    }

    private static int fillsBeside(Level level, BlockPos poured, List<BlockPos> todo) {
        int filled = 0;
        for (Direction d : Direction.Plane.HORIZONTAL) {
            BlockPos gap = poured.relative(d);
            if (!todo.contains(gap)) continue;
            int sources = 0;
            for (Direction e : Direction.Plane.HORIZONTAL) {
                BlockPos side = gap.relative(e);
                if (side.equals(poured) || BuildPlan.isWater(level.getBlockState(side))) sources++;
            }
            if (sources >= 2) filled++;
        }
        return filled;
    }

    /** Only takes water that comes straight back. */
    private boolean refill(Minecraft mc) {
        if (find(mc, s -> s.is(Items.BUCKET)) < 0) {
            status = "Need 2 water buckets";
            return true;
        }
        List<BlockPos> endless = new ArrayList<>();
        for (BlockPos rel : plan.fill) {
            BlockPos p = corner.offset(rel);
            if (!mc.level.getBlockState(p).is(Blocks.WATER) || !BuildPlan.isWater(mc.level.getBlockState(p))) continue;
            int sources = 0;
            for (Direction d : Direction.Plane.HORIZONTAL) {
                BlockState side = mc.level.getBlockState(p.relative(d));
                if (side.is(Blocks.WATER) && BuildPlan.isWater(side)) sources++;
            }
            if (sources >= 2) endless.add(p);
        }
        if (endless.isEmpty()) {
            status = "Out of water. Fill up your buckets (2 is enough)";
            return true;
        }
        status = "Refilling the bucket";
        return plan(mc, endless, p -> eye -> clickOn(mc, eye, p, ClipContext.Fluid.SOURCE_ONLY));
    }

    /** Step 3: coral, then what grows on it. Coral only goes where water touches it. */
    private boolean underWater(Minecraft mc) {
        List<BlockPos> ready = new ArrayList<>();
        BuildPlan.Cell kind = null;
        int left = 0;
        int dry = 0;
        for (BlockPos rel : plan.wet) {
            BlockPos p = corner.offset(rel);
            BuildPlan.Cell c = plan.cells.get(rel);
            if (gaveUp(p) || BuildPlan.wetDone(c, mc.level.getBlockState(p))) continue;
            left++;
            if (BuildPlan.isCoral(c) && !touchesWater(mc.level, p)) {
                dry++;
                continue;
            }
            // One kind at a time, in the order of the list.
            if (kind == null) kind = c;
            if (kind.equals(c)) ready.add(p);
        }
        if (left == 0) return false;
        if (ready.isEmpty()) {
            if (plan.farm == BuildPlan.Farm.NONE) {
                Modules.say("Auto Build: left out " + dry + " coral, no water touches it so it would die");
                for (BlockPos rel : plan.wet) clicks.put(corner.offset(rel), 8);
                return false;
            }
            status = "Coral would dry out here, there's no water";
            return true;
        }
        BuildPlan.Cell wanted = kind;
        if (find(mc, s -> fits(s, wanted)) < 0) {
            status = "Need " + nameOf(wanted);
            return true;
        }
        status = "Placing " + nameOf(wanted) + " (" + left + " left)";
        return plan(mc, ready, p -> eye -> placeInto(mc, eye, p));
    }

    private static boolean touchesWater(Level level, BlockPos p) {
        for (Direction d : Direction.values()) {
            if (BuildPlan.anyWater(level.getBlockState(p.relative(d)))) return true;
        }
        return false;
    }

    private static boolean fits(ItemStack stack, BuildPlan.Cell c) {
        if (!(stack.getItem() instanceof BlockItem item)) return false;
        if (c.kind() == BuildPlan.Kind.CORAL) return item.getBlock().defaultBlockState().is(BlockTags.CORAL_BLOCKS);
        return stack.is(c.state().getBlock().asItem());
    }

    private static String nameOf(BuildPlan.Cell c) {
        return c.kind() == BuildPlan.Kind.CORAL ? "living coral blocks" : c.state().getBlock().getName().getString();
    }

    /** Step 4, for fields: hoe the dirt once the water is there. */
    private boolean till(Minecraft mc) {
        List<BlockPos> todo = new ArrayList<>();
        for (BlockPos rel : plan.soil) {
            BlockPos p = corner.offset(rel);
            if (!gaveUp(p) && !mc.level.getBlockState(p).is(Blocks.FARMLAND) && mc.level.getBlockState(p.above()).isAir()) {
                todo.add(p);
            }
        }
        if (todo.isEmpty()) return false;
        if (Walker.farming()) Walker.stop();
        if (find(mc, s -> s.is(ItemTags.HOES)) < 0) {
            status = "Need a hoe";
            return true;
        }
        status = "Hoeing (" + todo.size() + " left)";
        todo.sort(Comparator.comparingDouble(p -> p.distToCenterSqr(mc.player.position())));
        return plan(mc, todo, p -> eye -> {
            BlockHitResult hit = clickOn(mc, eye, p, ClipContext.Fluid.NONE);
            return hit != null && hit.getDirection() == Direction.UP ? hit : null;
        });
    }

    /** Step 5, for schematics: click repeaters and comparators until they're set right. */
    private boolean tune(Minecraft mc) {
        List<BlockPos> todo = new ArrayList<>();
        for (Map.Entry<BlockPos, BuildPlan.Cell> e : plan.cells.entrySet()) {
            BlockState want = e.getValue().state();
            if (want == null || !want.is(Blocks.REPEATER) && !want.is(Blocks.COMPARATOR)) continue;
            BlockPos p = corner.offset(e.getKey());
            if (needsTuning(mc.level.getBlockState(p), want) && !gaveUp(p)) todo.add(p);
        }
        if (todo.isEmpty()) return false;
        status = "Setting repeaters (" + todo.size() + " left)";
        return plan(mc, todo, p -> eye -> clickOn(mc, eye, p, ClipContext.Fluid.NONE));
    }

    private static boolean needsTuning(BlockState now, BlockState want) {
        if (!now.is(want.getBlock())) return false;
        if (want.is(Blocks.REPEATER)) {
            return !now.getValue(BlockStateProperties.DELAY).equals(want.getValue(BlockStateProperties.DELAY));
        }
        return now.getValue(BlockStateProperties.MODE_COMPARATOR) != want.getValue(BlockStateProperties.MODE_COMPARATOR);
    }

    // ---------------------------------------------------------------- farming

    private void pickles(Minecraft mc) {
        BlockPos middle = corner.offset(plan.middle);
        ItemEntity drop = collecting || rounds >= COLLECT_AFTER ? nearestPickle(mc, middle) : null;
        if (drop != null && hasRoom(mc) && collectTries < 40) {
            collecting = true;
            status = "Picking up pickles";
            if (!Walker.busy()) {
                // First from the edge, then climbs in if it can't reach.
                Walker.walkTo(drop.blockPosition(), collectTries++ % 2 == 0 ? 2 : 0, smooth.on());
                cooldown = 10;
            }
            return;
        }
        if (collecting || rounds >= COLLECT_AFTER) {
            Walker.stop();
            collecting = false;
            collectTries = 0;
            rounds = 0;
        }
        List<BlockPos> grown = new ArrayList<>();
        for (BlockPos rel : plan.fill) {
            BlockPos p = corner.offset(rel);
            if (!p.equals(middle) && !gaveUp(p) && mc.level.getBlockState(p).getBlock() instanceof SeaPickleBlock) grown.add(p);
        }
        if (!grown.isEmpty()) {
            fedLast = false;
            noGrowth = 0;
            status = "Harvesting (" + grown.size() + " spots)";
            grown.sort(Comparator.comparingDouble(p -> p.distToCenterSqr(mc.player.getEyePosition())));
            plan(mc, grown, p -> eye -> clickOn(mc, eye, p, ClipContext.Fluid.NONE));
            return;
        }
        if (fedLast) {
            fedLast = false;
            if (++noGrowth >= 6) {
                status = "Bone meal isn't growing anything here";
                noGrowth = 0;
                cooldown = 200;
                return;
            }
        }
        if (find(mc, s -> s.is(Items.BONE_MEAL)) < 0) {
            if (nearestPickle(mc, middle) != null && hasRoom(mc) && collectTries == 0) collecting = true;
            status = "Out of bone meal. You have " + count(mc, s -> s.is(Items.SEA_PICKLE)) + " pickles";
            return;
        }
        status = "Growing pickles";
        plan(mc, List.of(middle), p -> eye -> clickOn(mc, eye, p, ClipContext.Fluid.NONE));
    }

    private static ItemEntity nearestPickle(Minecraft mc, BlockPos middle) {
        ItemEntity best = null;
        for (Entity e : mc.level.entitiesForRendering()) {
            if (!(e instanceof ItemEntity item) || !item.getItem().is(Items.SEA_PICKLE)) continue;
            if (item.blockPosition().distManhattan(middle) > 7) continue;
            if (best == null || item.distanceToSqr(mc.player) < best.distanceToSqr(mc.player)) best = item;
        }
        return best;
    }

    /** Baritone already knows when crops are ripe and plants them again. */
    private void crops() {
        status = "Farming";
        if (Walker.farming()) return;
        Walker.farm(corner.offset(plan.middle), 7, smooth.on());
        cooldown = 60;
    }

    // ------------------------------------------------------------ aiming and clicking

    private boolean gaveUp(BlockPos p) {
        return failures.getOrDefault(p, 0) >= 3 || clicks.getOrDefault(p, 0) >= 8;
    }

    private interface Way {
        Look to(BlockPos cell);
    }

    /** Finds the first spot in the list it can really see and reach from somewhere. Always returns true. */
    private boolean plan(Minecraft mc, List<BlockPos> cells, Way way) {
        BlockPos feet = mc.player.blockPosition();
        // From right here is best.
        if (mc.player.onGround() && !Walker.busy()) {
            for (BlockPos cell : cells) {
                BlockHitResult hit = way.to(cell).from(mc.player.getEyePosition());
                if (hit == null || inTheWay(feet, cell)) continue;
                aim = new Aim(cell, feet, hit);
                aimed = 0;
                look = way.to(cell);
                return true;
            }
        }
        int tried = 0;
        for (BlockPos cell : cells) {
            // A few a tick at most, so it doesn't lag.
            if (tried++ >= 3) break;
            Look to = way.to(cell);
            for (BlockPos stand : stands(mc, cell)) {
                BlockHitResult hit = to.from(new Vec3(stand.getX() + 0.5, floor(mc.level, stand) + EYES, stand.getZ() + 0.5));
                if (hit == null) continue;
                aim = new Aim(cell, stand, hit);
                aimed = 0;
                look = to;
                return true;
            }
            failures.merge(cell, 1, Integer::sum);
        }
        cooldown = 5;
        return true;
    }

    private Look look;

    private static boolean inTheWay(BlockPos feet, BlockPos cell) {
        return cell.equals(feet) || cell.equals(feet.above());
    }

    /** Dry spots to stand on near a block, closest to you first. */
    private List<BlockPos> stands(Minecraft mc, BlockPos cell) {
        List<BlockPos> found = new ArrayList<>();
        for (BlockPos p : BlockPos.betweenClosed(cell.offset(-4, -3, -4), cell.offset(4, 3, 4))) {
            if (badStands.contains(p) || inTheWay(p, cell) || !standable(mc.level, p)) continue;
            found.add(p.immutable());
        }
        found.sort(Comparator.comparingDouble(p -> p.distToCenterSqr(mc.player.position())));
        return found;
    }

    private static boolean standable(Level level, BlockPos feet) {
        for (BlockPos p : new BlockPos[] {feet, feet.above()}) {
            BlockState s = level.getBlockState(p);
            if (!s.getCollisionShape(level, p).isEmpty() || !s.getFluidState().isEmpty()) return false;
        }
        VoxelShape below = level.getBlockState(feet.below()).getCollisionShape(level, feet.below());
        double top = below.isEmpty() ? 0 : below.max(Direction.Axis.Y);
        return top > 0.9 && top <= 1;
    }

    private static double floor(Level level, BlockPos feet) {
        return feet.getY() - 1 + level.getBlockState(feet.below()).getCollisionShape(level, feet.below()).max(Direction.Axis.Y);
    }

    private static double reach(Minecraft mc) {
        return mc.player.blockInteractionRange() - 0.15;
    }

    private static Vec3 onFace(BlockPos p, Direction side, Vec3 spot) {
        double a = spot.x;
        double b = spot.y;
        double out = side.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1 : 0;
        return switch (side.getAxis()) {
            case X -> new Vec3(p.getX() + out, p.getY() + b, p.getZ() + a);
            case Y -> new Vec3(p.getX() + a, p.getY() + out, p.getZ() + b);
            case Z -> new Vec3(p.getX() + a, p.getY() + b, p.getZ() + out);
        };
    }

    /** A click that puts something into this spot: the inside of a wall or floor next to it. */
    private static BlockHitResult placeInto(Minecraft mc, Vec3 eye, BlockPos cell) {
        for (Direction d : new Direction[] {Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.WEST,
            Direction.EAST, Direction.UP}) {
            BlockPos against = cell.relative(d);
            BlockState s = mc.level.getBlockState(against);
            // Clicking a chest or a button would open or press it instead.
            if (s.isAir() || !s.getFluidState().isEmpty() || !BuildPlan.fullBlock(s) || s.hasBlockEntity()) continue;
            Direction side = d.getOpposite();
            for (Vec3 spot : SPOTS_ON_FACE) {
                BlockHitResult hit = ray(mc, eye, onFace(against, side, spot), ClipContext.Fluid.NONE);
                if (hit != null && hit.getBlockPos().equals(against) && hit.getDirection() == side) return hit;
            }
        }
        return null;
    }

    /** A click on the thing in this spot. */
    private static BlockHitResult clickOn(Minecraft mc, Vec3 eye, BlockPos cell, ClipContext.Fluid fluid) {
        AABB box = new AABB(cell);
        if (fluid == ClipContext.Fluid.NONE) {
            VoxelShape shape = mc.level.getBlockState(cell).getShape(mc.level, cell);
            if (shape.isEmpty()) return null;
            box = shape.bounds().move(cell);
        }
        Vec3 c = box.getCenter();
        double q = box.getXsize() / 4;
        Vec3[] points = {new Vec3(c.x, box.maxY - 0.01, c.z), c, new Vec3(c.x - q, c.y, c.z - q),
            new Vec3(c.x + q, c.y, c.z + q), new Vec3(c.x - q, c.y, c.z + q), new Vec3(c.x + q, c.y, c.z - q)};
        for (Vec3 point : points) {
            BlockHitResult hit = ray(mc, eye, point, fluid);
            if (hit != null && hit.getBlockPos().equals(cell)) return hit;
        }
        return null;
    }

    private static BlockHitResult ray(Minecraft mc, Vec3 eye, Vec3 point, ClipContext.Fluid fluid) {
        Vec3 way = point.subtract(eye);
        if (way.length() > reach(mc)) return null;
        BlockHitResult hit = mc.level.clip(new ClipContext(eye, point.add(way.normalize().scale(0.05)),
                ClipContext.Block.OUTLINE, fluid, mc.player));
        return hit.getType() == HitResult.Type.BLOCK ? hit : null;
    }

    /** Walk there, turn, hold the right thing, click. */
    private void carryOut(Minecraft mc) {
        if (Walker.busy()) {
            if (++waited > 400) {
                waited = 0;
                miss();
            }
            return;
        }
        waited = 0;
        BlockHitResult hit = look.from(mc.player.getEyePosition());
        if (hit == null || !mc.player.onGround()) {
            aimed++;
            if (mc.player.blockPosition().equals(aim.stand) || aimed > 60) {
                if (aimed > 15) miss();
            } else if (aimed % 20 == 1) {
                Walker.walkTo(aim.stand, 0, smooth.on());
                cooldown = 3;
            }
            return;
        }
        Predicate<ItemStack> item = tool(mc);
        if (item == null) {
            aim = null;
            return;
        }
        if (!hold(mc, item)) {
            aim = null;
            cooldown = 5;
            return;
        }
        Modules.face(hit.getLocation(), 1);
        // The server has to see you looking there first.
        if (aimed < 1000) {
            aimed = 1000;
            cooldown = 1;
            return;
        }
        click(mc, hit);
        // Something changed, so spots that were hidden before might be fine now.
        failures.clear();
        aim = null;
    }

    private void miss() {
        Walker.stop();
        badStands.add(aim.stand);
        failures.merge(aim.cell, 1, Integer::sum);
        aim = null;
    }

    private enum Job { POUR, SCOOP, PLACE, HOE, TUNE, FEED, HARVEST }

    /** What this click is for. Decided from the world, right before clicking. */
    private Job job(Minecraft mc) {
        BlockPos rel = aim.cell.subtract(corner);
        BuildPlan.Cell c = plan.cells.get(rel);
        BlockState now = mc.level.getBlockState(aim.cell);
        if (c == null) return null;
        if (c.kind() == BuildPlan.Kind.SOIL) return now.is(Blocks.FARMLAND) ? null : Job.HOE;
        if (c.kind() == BuildPlan.Kind.EXACT) return needsTuning(now, c.state()) ? Job.TUNE : null;
        if (now.getBlock() instanceof SeaPickleBlock && plan.farm == BuildPlan.Farm.PICKLE) {
            return rel.equals(plan.middle) ? Job.FEED : Job.HARVEST;
        }
        boolean pouring = plan.fill.contains(rel) && !BuildPlan.isWater(now);
        if (pouring && !now.is(BlockTags.CORAL_BLOCKS)) return Job.POUR;
        if (look.from(mc.player.getEyePosition()).getBlockPos().equals(aim.cell)) return Job.SCOOP;
        return c.kind() == BuildPlan.Kind.WATER || BuildPlan.wetDone(c, now) ? null : Job.PLACE;
    }

    private Predicate<ItemStack> tool(Minecraft mc) {
        Job job = job(mc);
        if (job == null) return null;
        BuildPlan.Cell c = plan.cells.get(aim.cell.subtract(corner));
        return switch (job) {
            case POUR -> s -> s.is(Items.WATER_BUCKET);
            case SCOOP -> s -> s.is(Items.BUCKET);
            case PLACE -> s -> fits(s, c);
            case HOE -> s -> s.is(ItemTags.HOES);
            case FEED -> s -> s.is(Items.BONE_MEAL);
            case TUNE, HARVEST -> s -> true;
        };
    }

    private void click(Minecraft mc, BlockHitResult hit) {
        Job job = job(mc);
        cooldown = delay.asInt();
        if (job == null) return;
        switch (job) {
            case POUR, SCOOP -> {
                // Buckets go by where you look, not by which block you clicked.
                mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
                cooldown = Math.max(12, cooldown);
            }
            case HARVEST -> {
                mc.gameMode.startDestroyBlock(hit.getBlockPos(), hit.getDirection());
                if (harvestDone(mc)) rounds++;
            }
            default -> mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
        }
        if (job == Job.POUR || job == Job.PLACE || job == Job.HOE || job == Job.TUNE) {
            clicks.merge(aim.cell, 1, Integer::sum);
        }
        if (job == Job.FEED) {
            fedLast = true;
            cooldown = Math.max(10, cooldown);
        }
        mc.player.swing(InteractionHand.MAIN_HAND);
    }

    /** True once only the middle pickle is left. */
    private boolean harvestDone(Minecraft mc) {
        for (BlockPos rel : plan.fill) {
            BlockPos p = corner.offset(rel);
            if (!rel.equals(plan.middle) && !p.equals(aim.cell)
                    && mc.level.getBlockState(p).getBlock() instanceof SeaPickleBlock) return false;
        }
        return true;
    }

    // -------------------------------------------------------------- inventory

    private static int find(Minecraft mc, Predicate<ItemStack> wanted) {
        for (int i = 0; i < 36; i++) if (wanted.test(mc.player.getInventory().getItem(i))) return i;
        return -1;
    }

    private static int count(Minecraft mc, Predicate<ItemStack> wanted) {
        int n = 0;
        for (int i = 0; i < 36; i++) {
            ItemStack s = mc.player.getInventory().getItem(i);
            if (!s.isEmpty() && wanted.test(s)) n += s.getCount();
        }
        return n;
    }

    private static int carrying(Minecraft mc) {
        return count(mc, s -> s.getItem() instanceof BlockItem);
    }

    private static boolean hasRoom(Minecraft mc) {
        return find(mc, s -> s.isEmpty() || s.is(Items.SEA_PICKLE) && s.getCount() < s.getMaxStackSize()) >= 0;
    }

    /** Puts it in your hand, out of your inventory if it has to. */
    private static boolean hold(Minecraft mc, Predicate<ItemStack> wanted) {
        int selected = mc.player.getInventory().getSelectedSlot();
        if (wanted.test(mc.player.getInventory().getItem(selected))) return true;
        int slot = find(mc, wanted);
        if (slot < 0) return false;
        if (slot < 9) {
            mc.player.getInventory().setSelectedSlot(slot);
            return true;
        }
        if (mc.player.containerMenu != mc.player.inventoryMenu) return false;
        int empty = selected;
        for (int i = 0; i < 9; i++) {
            if (mc.player.getInventory().getItem(i).isEmpty()) {
                empty = i;
                break;
            }
        }
        mc.gameMode.handleInventoryMouseClick(0, slot, empty, ClickType.SWAP, mc.player);
        mc.player.getInventory().setSelectedSlot(empty);
        return true;
    }

    /** Works out how far along it is and what you're short of. */
    private void takeStock(Minecraft mc) {
        int total = 0;
        int finished = 0;
        int walls = 0;
        int coral = 0;
        Map<Item, Integer> need = new LinkedHashMap<>();
        for (Map.Entry<BlockPos, BuildPlan.Cell> e : plan.cells.entrySet()) {
            BuildPlan.Cell c = e.getValue();
            if (c.kind() == BuildPlan.Kind.CLEAR || c.kind() == BuildPlan.Kind.ANY) continue;
            total++;
            if (done(mc.level, corner.offset(e.getKey()), c)) {
                finished++;
                continue;
            }
            switch (c.kind()) {
                case SOLID -> walls++;
                case CORAL -> coral++;
                case SOIL -> need.merge(Items.DIRT, 1, Integer::sum);
                case EXACT, WET -> need.merge(c.state().getBlock().asItem(), BuildPlan.amount(c.state()), Integer::sum);
                default -> { }
            }
        }
        percent = total == 0 ? 100 : finished * 100 / total;
        List<String> list = new ArrayList<>();
        if (!mc.player.getAbilities().instabuild) {
            shortOf(list, "full blocks", walls - count(mc, s -> s.getItem() instanceof BlockItem b
                    && BuildPlan.goodWall(b.getBlock().defaultBlockState())));
            shortOf(list, "living coral blocks", coral - count(mc, s -> s.getItem() instanceof BlockItem b
                    && b.getBlock().defaultBlockState().is(BlockTags.CORAL_BLOCKS)));
            for (Map.Entry<Item, Integer> e : need.entrySet()) {
                if (e.getKey() == Items.AIR) continue;
                shortOf(list, e.getKey().getDefaultInstance().getHoverName().getString(),
                        e.getValue() - count(mc, s -> s.is(e.getKey())));
            }
        }
        missing = list;
    }

    private static void shortOf(List<String> list, String name, int amount) {
        if (amount > 0) list.add("Need " + amount + " more " + name);
    }
}
