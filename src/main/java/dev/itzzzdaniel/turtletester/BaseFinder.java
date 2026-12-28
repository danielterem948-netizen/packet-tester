package dev.itzzzdaniel.turtletester;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;

/**
 * Says when an area looks like a base. Everything players put in bases is worth points, and points from
 * chunks next to each other are added up.
 */
public final class BaseFinder extends Modules.Esp {
    public record Base(int x, int y, int z, double points, boolean sure, String what) {
        double distanceSquared(double ox, double oz) {
            return (x - ox) * (x - ox) + (z - oz) * (z - oz);
        }
    }

    /** A base it left the server for, so it can show you when you're back. */
    private record Saved(String place, Base base) {}

    private static final class Score {
        double points;
        /** Below 1 when something here only comes from a natural structure. */
        double natural = 1;
        int spawners;
        double sumX, sumY, sumZ;
        int spots;
        final Map<String, Integer> things = new LinkedHashMap<>();

        void add(String thing, int count, double each) {
            points += count * each;
            things.merge(thing, count, Integer::sum);
        }
    }

    private static final int CHUNKS_PER_TICK = 8;
    private static final int SAME_BASE = 64;
    static final int CLOSE = 72;

    private static final Map<Block, Double> PLACED = Map.of(
            Blocks.CRAFTING_TABLE, 1.0, Blocks.ANVIL, 2.0, Blocks.RESPAWN_ANCHOR, 3.0,
            Blocks.NETHERITE_BLOCK, 10.0, Blocks.DIAMOND_BLOCK, 5.0, Blocks.EMERALD_BLOCK, 4.0,
            Blocks.REPEATER, 0.5, Blocks.COMPARATOR, 1.0, Blocks.OBSERVER, 0.5, Blocks.STICKY_PISTON, 0.5);

    private final Slider needed = slider("Points needed", 15, 5, 60, 1);
    private final Slider natural = toggle("Skip natural stuff", true);
    private final Slider spawn = slider("Ignore near 0,0", 300, 0, 5000, 100);
    private final Slider alert = toggle("Alert sound", true);
    private final Slider leave = toggle("Leave when found", false);
    private final Slider sureOnly = toggle("Leave only if sure", false);

    private final Map<Long, Score> byChunk = new HashMap<>();
    private final List<Base> bases = new ArrayList<>();
    private final List<Saved> saved = new ArrayList<>();
    private boolean tellMe;
    /** What the last look found, before it was mixed with older finds. */
    private List<Base> current = List.of();
    private final List<Base> skipped = new ArrayList<>();
    private int closeFor;
    private ClientLevel scannedLevel;
    private int cursor;

    BaseFinder() {
        super("Base Finder", Category.ANTIFREECAM, "Tells you when chests and other stuff look like a base.");
    }

    public List<Base> bases() {
        return bases;
    }

    /** Runs after you log back in. Turns itself on so you can see the base it left for. */
    void welcomeBack() {
        if (!tellMe || saved.isEmpty()) return;
        tellMe = false;
        Store.save();
        Base b = saved.get(saved.size() - 1).base;
        setEnabled(true);
        Minecraft.getInstance().player.displayClientMessage(Component.literal("[Base] It left because of this one: "
                + b.x + ", " + b.y + ", " + b.z + ": " + b.what + ". Leave when found is off now."), false);
    }

    @Override
    public String buttonText() {
        return saved.isEmpty() ? null : "Forget saved (" + saved.size() + ")";
    }

    @Override
    public void pressButton() {
        saved.clear();
        bases.clear();
        skipped.clear();
    }

    @Override
    public String save() {
        StringBuilder text = new StringBuilder(tellMe ? "tell" : "told");
        for (Saved s : saved) {
            Base b = s.base;
            text.append('\n').append(String.join("|", s.place, String.valueOf(b.x), String.valueOf(b.y),
                    String.valueOf(b.z), String.valueOf(b.points), String.valueOf(b.sure), b.what));
        }
        return text.toString();
    }

    @Override
    public void load(String text) {
        saved.clear();
        String[] lines = text.split("\n");
        tellMe = lines[0].equals("tell");
        for (int i = 1; i < lines.length; i++) {
            String[] p = lines[i].split("\\|", 7);
            if (p.length < 7) continue;
            saved.add(new Saved(p[0], new Base(Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3]),
                    Double.parseDouble(p[4]), Boolean.parseBoolean(p[5]), p[6])));
        }
    }

    @Override
    protected void onDisable() {
        byChunk.clear();
        bases.clear();
        scannedLevel = null;
    }

    @Override
    protected void onTick() {
        Minecraft mc = Minecraft.getInstance();
        if (scannedLevel != mc.level) {
            byChunk.clear();
            bases.clear();
            skipped.clear();
            current = List.of();
            String here = Guard.place();
            for (Saved s : saved) if (s.place.equals(here)) bases.add(s.base);
            scannedLevel = mc.level;
        }
        int cx = mc.player.chunkPosition().x;
        int cz = mc.player.chunkPosition().z;
        int radius = (int) Math.ceil(range.value / 16);
        int side = radius * 2 + 1;
        for (int i = 0; i < CHUNKS_PER_TICK; i++) {
            cursor = (cursor + 1) % (side * side);
            int x = cx + cursor % side - radius;
            int z = cz + cursor / side - radius;
            if (mc.level.hasChunk(x, z)) byChunk.put(id(x, z), scan(mc.level.getChunk(x, z)));
        }
        if (mc.player.tickCount % 20 == 0) {
            byChunk.keySet().removeIf(id -> Math.abs((int) (id >> 32) - cx) > radius + 2
                    || Math.abs((int) (long) id - cz) > radius + 2);
            look(mc);
        }
    }

    private static long id(int cx, int cz) {
        return (long) cx << 32 | (cz & 0xFFFFFFFFL);
    }

    // ---------------------------------------------------------------- scoring

    private static Score scan(LevelChunk chunk) {
        Score s = new Score();
        for (Map.Entry<BlockPos, BlockEntity> e : chunk.getBlockEntities().entrySet()) {
            String name = BuiltInRegistries.BLOCK.getKey(e.getValue().getBlockState().getBlock()).getPath();
            double before = s.points;
            score(s, name);
            if (s.points <= before && !name.equals("spawner")) continue;
            s.sumX += e.getKey().getX();
            s.sumY += e.getKey().getY();
            s.sumZ += e.getKey().getZ();
            s.spots++;
        }
        for (LevelChunkSection section : chunk.getSections()) {
            if (section.hasOnlyAir() || !section.maybeHas(b -> PLACED.containsKey(b.getBlock()))) continue;
            section.getStates().count((state, count) -> {
                Double each = PLACED.get(state.getBlock());
                // Capped, so one big pile of something doesn't decide it alone.
                if (each != null) s.add(plain(state.getBlock()), Math.min(count, 10), each);
            });
        }
        // One spawner is just a dungeon. A few together means someone moved them there.
        if (s.spawners >= 2) s.add("spawners", s.spawners, 5);
        return s;
    }

    private static String plain(Block b) {
        return BuiltInRegistries.BLOCK.getKey(b).getPath().replace('_', ' ') + "s";
    }

    private static void score(Score s, String name) {
        if (name.equals("trial_spawner") || name.equals("vault")) s.natural = 0;
        else if (name.startsWith("sculk_") || name.equals("calibrated_sculk_sensor")) s.natural = Math.min(s.natural, 0.2);
        else if (name.equals("bell")) s.natural = Math.min(s.natural, 0.3);
        else if (name.equals("spawner")) s.spawners++;
        else if (name.endsWith("shulker_box")) s.add("shulkers", 1, 5);
        else if (name.equals("ender_chest")) s.add("ender chests", 1, 3);
        else if (name.endsWith("chest")) s.add("chests", 1, 1.5);
        else if (name.equals("barrel")) s.add("barrels", 1, 1);
        else if (name.equals("hopper")) s.add("hoppers", 1, 1);
        else if (name.equals("beacon")) s.add("beacons", 1, 12);
        else if (name.equals("conduit")) s.add("conduits", 1, 8);
        else if (name.equals("enchanting_table")) s.add("enchanting tables", 1, 5);
        else if (name.equals("brewing_stand")) s.add("brewing stands", 1, 2);
        else if (name.endsWith("furnace") || name.equals("smoker")) s.add("furnaces", 1, 1);
        else if (name.equals("dispenser") || name.equals("dropper") || name.equals("crafter")) s.add("redstone", 1, 1);
        else if (name.endsWith("_bed")) s.add("bed parts", 1, 0.75);
        else if (name.endsWith("_sign")) s.add("signs", 1, 0.5);
    }

    // ---------------------------------------------------------------- finding

    /** Adds up each 3x3 group of chunks and keeps the best ones that aren't on top of each other. */
    private void look(Minecraft mc) {
        List<Base> found = new ArrayList<>();
        for (Map.Entry<Long, Score> e : byChunk.entrySet()) {
            if (e.getValue().points <= 0) continue;
            int cx = (int) (e.getKey() >> 32);
            int cz = (int) (long) e.getKey();
            double points = 0;
            double real = 1;
            double x = 0;
            double y = 0;
            double z = 0;
            int spots = 0;
            Map<String, Integer> things = new HashMap<>();
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    Score s = byChunk.get(id(cx + dx, cz + dz));
                    if (s == null) continue;
                    points += s.points;
                    real = Math.min(real, s.natural);
                    x += s.sumX;
                    y += s.sumY;
                    z += s.sumZ;
                    spots += s.spots;
                    s.things.forEach((name, count) -> things.merge(name, count, Integer::sum));
                }
            }
            if (natural.on()) points *= real;
            if (points < needed.value || spots == 0) continue;
            int bx = (int) Math.round(x / spots);
            int bz = (int) Math.round(z / spots);
            if (Math.abs(bx) < spawn.value && Math.abs(bz) < spawn.value) continue;
            found.add(new Base(bx, (int) Math.round(y / spots), bz, points,
                    points >= needed.value * 2 || obvious(things), words(things)));
        }
        found.sort(Comparator.comparingDouble(Base::points).reversed());
        List<Base> kept = new ArrayList<>();
        for (Base b : found) {
            boolean repeat = false;
            for (Base k : kept) repeat |= k.distanceSquared(b.x, b.z) < SAME_BASE * SAME_BASE;
            if (!repeat) kept.add(b);
        }
        current = kept;
        for (Base b : kept) remember(mc, b);
        checkClose(mc);
        bases.sort(Comparator.comparingDouble(b -> b.distanceSquared(mc.player.getX(), mc.player.getZ())));
    }

    private void remember(Minecraft mc, Base b) {
        for (int i = 0; i < bases.size(); i++) {
            Base old = bases.get(i);
            if (!same(old, b)) continue;
            // Same base, seen better now that more of it has loaded.
            if (b.points > old.points || (b.sure && !old.sure)) {
                bases.set(i, old.sure && !b.sure ? new Base(b.x, b.y, b.z, b.points, true, b.what) : b);
                if (b.sure && !old.sure) found(mc, b);
            }
            return;
        }
        bases.add(b);
        found(mc, b);
    }

    private static boolean same(Base a, Base b) {
        return a.distanceSquared(b.x, b.z) < SAME_BASE * SAME_BASE;
    }

    private void found(Minecraft mc, Base b) {
        // In chat, so you can scroll back to the coords later.
        mc.player.displayClientMessage(Component.literal((b.sure ? "[Base] " : "[Maybe a base] ")
                + b.x + ", " + b.y + ", " + b.z + ": " + b.what), false);
        if (alert.on()) mc.player.playSound(SoundEvents.PLAYER_LEVELUP, 0.6F, 1.4F);
        if (leave.on() && (b.sure || !sureOnly.on())) {
            // Off before leaving, so it can't kick you again when you log back in.
            leave.set(0);
            saved.add(new Saved(Guard.place(), b));
            tellMe = true;
            Store.save();
            Modules.leave((b.sure ? "Found a base at " : "Maybe found a base at ") + b.x + ", " + b.y + ", " + b.z
                    + ": " + b.what);
        }
    }

    /** The closest "maybe" worth flying over to, or null. */
    Base toCheck(double x, double z) {
        Base best = null;
        double bestDistance = 400 * 400;
        for (Base b : bases) {
            double distance = b.distanceSquared(x, z);
            if (b.sure || distance >= bestDistance || skipped.stream().anyMatch(s -> same(s, b))) continue;
            best = b;
            bestDistance = distance;
        }
        return best;
    }

    /** Couldn't get there, so stop trying. */
    void skip(Base b) {
        skipped.add(b);
    }

    /** Once you're right by a maybe and everything there has loaded, it can decide for real. */
    private void checkClose(Minecraft mc) {
        Base b = toCheck(mc.player.getX(), mc.player.getZ());
        if (b == null || b.distanceSquared(mc.player.getX(), mc.player.getZ()) > CLOSE * CLOSE) {
            closeFor = 0;
            return;
        }
        if (++closeFor < 2) return;
        closeFor = 0;
        for (Base now : current) {
            if (!same(now, b)) continue;
            Base sure = new Base(now.x, now.y, now.z, now.points, true, now.what);
            bases.set(bases.indexOf(b), sure);
            found(mc, sure);
            return;
        }
        // Up close there isn't enough there, or it's a village or something.
        bases.remove(b);
        skipped.add(b);
        Modules.say("Checked it, not a base");
    }

    /** Stuff people only really have at a base, next to a mix of other things. */
    private static boolean obvious(Map<String, Integer> things) {
        boolean special = things.containsKey("shulkers") || things.containsKey("ender chests")
                || things.containsKey("beacons") || things.containsKey("enchanting tables")
                || things.containsKey("spawners") || things.getOrDefault("hoppers", 0) >= 4
                || things.getOrDefault("chests", 0) + things.getOrDefault("barrels", 0) >= 12;
        return special && things.size() >= 3;
    }

    private static String words(Map<String, Integer> things) {
        List<Map.Entry<String, Integer>> list = new ArrayList<>(things.entrySet());
        list.sort(Map.Entry.<String, Integer>comparingByValue().reversed());
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < Math.min(3, list.size()); i++) {
            if (i > 0) text.append(", ");
            text.append(list.get(i).getValue()).append(' ').append(list.get(i).getKey());
        }
        return text.toString();
    }

    void drawAll(Boxes boxes) {
        for (Base b : bases) {
            draw(boxes, new AABB(b.x - 4, b.y - 3, b.z - 4, b.x + 5, b.y + 4, b.z + 5), b.sure ? 0xFF5555 : 0xFFD040);
        }
    }
}
