package dev.itzzzdaniel.turtletester;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SpawnerBlockEntity;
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

    /** Who puts this kind of thing in the world. */
    private enum Kind {
        /** Never made by the world. */
        OWN,
        /** Hoppers and redstone. Only trial chambers and ancient cities come with these. */
        TECH,
        /** Chests, beds and so on, which naturalAreas and dungeons have too. */
        COMMON
    }

    private static final class Score {
        double own, tech, common;
        /** Signs of a dungeon, mineshaft, stronghold and so on. */
        boolean wild;
        boolean village;
        /** Trial chamber or ancient city. */
        boolean vault;
        double sumX, sumY, sumZ;
        int spots;
        final List<BlockPos> spawners = new ArrayList<>();
        final Map<String, Integer> things = new LinkedHashMap<>();

        void add(String thing, int count, double each, Kind kind) {
            switch (kind) {
                case OWN -> own += count * each;
                case TECH -> tech += count * each;
                case COMMON -> common += count * each;
            }
            things.merge(thing, count, Integer::sum);
        }

        double all() {
            return own + tech + common;
        }
    }

    private static final int CHUNKS_PER_TICK = 8;
    private static final int SAME_BASE = 64;
    static final int CLOSE = 72;

    private record Placed(double each, Kind kind) {}

    private static final Map<Block, Placed> PLACED = Map.of(
            Blocks.CRAFTING_TABLE, new Placed(1, Kind.COMMON), Blocks.ANVIL, new Placed(2, Kind.OWN),
            Blocks.RESPAWN_ANCHOR, new Placed(3, Kind.OWN), Blocks.NETHERITE_BLOCK, new Placed(10, Kind.OWN),
            Blocks.DIAMOND_BLOCK, new Placed(5, Kind.OWN), Blocks.EMERALD_BLOCK, new Placed(4, Kind.OWN),
            Blocks.REPEATER, new Placed(0.5, Kind.TECH), Blocks.COMPARATOR, new Placed(1, Kind.TECH),
            Blocks.OBSERVER, new Placed(0.5, Kind.TECH), Blocks.STICKY_PISTON, new Placed(0.5, Kind.TECH));

    /** How many of a block in one chunk mean a natural structure. */
    private static final Map<Block, Integer> WILD = Map.of(
            Blocks.MOSSY_COBBLESTONE, 8, Blocks.COBWEB, 3, Blocks.RAIL, 4, Blocks.END_PORTAL_FRAME, 1,
            Blocks.GILDED_BLACKSTONE, 2, Blocks.NETHER_BRICKS, 60, Blocks.PURPUR_BLOCK, 40);
    private static final Map<Block, Integer> VILLAGE = Map.of(Blocks.DIRT_PATH, 25);
    /** Villages spread out, so their signs count for this many chunks around. */
    private static final int VILLAGE_SIZE = 5;
    /** Mineshaft tunnels go on past the chunk with the rails or cobwebs in it. */
    private static final int WILD_SIZE = 2;

    private static final Set<String> NATURAL_MOBS = Set.of(
            "zombie", "skeleton", "spider", "cave_spider", "silverfish", "blaze", "magma_cube");
    private static final String SMALL_CAPS =
            "\u1D00\u0299\u1D04\u1D05\u1D07\uA730\u0262\u029C\u026A\u1D0A\u1D0B\u029F\u1D0D\u0274\u1D0F\u1D18\u01EB\u0280\uA731\u0455\u1D1B\u1D1C\u1D20\u1D21\u028F\u1D22";
    private static final String NORMAL_LETTERS = "abcdefghijklmnopqrsstuvwyz";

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
        List<BlockPos> spawners = new ArrayList<>();
        for (Map.Entry<BlockPos, BlockEntity> e : chunk.getBlockEntities().entrySet()) {
            String name = BuiltInRegistries.BLOCK.getKey(e.getValue().getBlockState().getBlock()).getPath();
            if (name.equals("spawner")) spawners.add(e.getKey());
            double before = s.all();
            score(s, name);
            if (s.all() <= before) continue;
            s.sumX += e.getKey().getX();
            s.sumY += e.getKey().getY();
            s.sumZ += e.getKey().getZ();
            s.spots++;
        }
        Map<Block, Integer> signs = new HashMap<>();
        for (LevelChunkSection section : chunk.getSections()) {
            if (section.hasOnlyAir() || !section.maybeHas(b -> PLACED.containsKey(b.getBlock())
                    || WILD.containsKey(b.getBlock()) || VILLAGE.containsKey(b.getBlock()))) continue;
            section.getStates().count((state, count) -> {
                Block block = state.getBlock();
                Placed placed = PLACED.get(block);
                // Capped, so one big pile of something doesn't decide it alone.
                if (placed != null) s.add(plain(block), Math.min(count, 10), placed.each, placed.kind);
                else if (WILD.containsKey(block) || VILLAGE.containsKey(block)) signs.merge(block, count, Integer::sum);
            });
        }
        signs.forEach((block, count) -> {
            if (count >= WILD.getOrDefault(block, Integer.MAX_VALUE)) s.wild = true;
            if (count >= VILLAGE.getOrDefault(block, Integer.MAX_VALUE)) s.village = true;
        });
        judgeSpawners(chunk, s, spawners);
        return s;
    }

    /**
     * Player spawners are three or more right next to each other, or one with a mob natural spawners never have.
     * Natural ones are on their own.
     */
    private static void judgeSpawners(LevelChunk chunk, Score s, List<BlockPos> spawners) {
        s.spawners.addAll(spawners);
        for (BlockPos a : spawners) {
            // Counts everything touching this one, going from spawner to spawner.
            Set<BlockPos> group = new HashSet<>(Set.of(a));
            boolean grew = true;
            while (grew) {
                grew = false;
                for (BlockPos b : spawners) {
                    if (group.contains(b) || group.stream().noneMatch(g -> g.distSqr(b) <= 5)) continue;
                    grew |= group.add(b);
                }
            }
            // Mineshafts can have a few cave spider spawners close together in the cobwebs.
            if (group.size() >= 3 && !(s.wild && mobAt(chunk, a).equals("cave_spider"))) {
                s.add("spawners", 1, 5, Kind.OWN);
            } else if (oddMob(chunk, a)) {
                s.add("plugin spawners", 1, 15, Kind.OWN);
            } else {
                s.wild = true;
                continue;
            }
            s.sumX += a.getX();
            s.sumY += a.getY();
            s.sumZ += a.getZ();
            s.spots++;
        }
    }

    /** True for spawners like iron golem or creeper, which only plugins and admins make. */
    private static boolean oddMob(LevelChunk chunk, BlockPos pos) {
        String mob = mobAt(chunk, pos);
        return !mob.isEmpty() && !NATURAL_MOBS.contains(mob);
    }

    /** The mob spinning in a spawner, or nothing if the server didn't say. */
    private static String mobAt(LevelChunk chunk, BlockPos pos) {
        if (!(chunk.getBlockEntity(pos) instanceof SpawnerBlockEntity spawner)) return "";
        Entity mob = spawner.getSpawner().getOrCreateDisplayEntity(chunk.getLevel(), pos);
        return mob == null ? "" : BuiltInRegistries.ENTITY_TYPE.getKey(mob.getType()).getPath();
    }

    /** Spawner plugins often float a name over the block, like "5x Skeleton Spawner". */
    private Set<Long> namedSpawners(Minecraft mc) {
        Set<Long> chunks = new HashSet<>();
        for (Entity e : mc.level.entitiesForRendering()) {
            Component text = e instanceof Display.TextDisplay display ? display.getText()
                    : e instanceof ArmorStand ? e.getCustomName() : null;
            if (text == null || !normal(text.getString()).contains("spawner")) continue;
            BlockPos at = e.blockPosition();
            long chunk = id(at.getX() >> 4, at.getZ() >> 4);
            Score s = byChunk.get(chunk);
            if (s != null && s.spawners.stream().anyMatch(p -> p.distSqr(at) <= 25)) chunks.add(chunk);
        }
        return chunks;
    }

    /** Servers love tiny capital letters, so turn those back into normal ones. */
    static String normal(String text) {
        StringBuilder out = new StringBuilder();
        for (char c : text.toLowerCase(Locale.ROOT).toCharArray()) {
            int small = SMALL_CAPS.indexOf(c);
            out.append(small >= 0 ? NORMAL_LETTERS.charAt(small) : c);
        }
        return out.toString();
    }

    private static String plain(Block b) {
        return BuiltInRegistries.BLOCK.getKey(b).getPath().replace('_', ' ') + "s";
    }

    private static void score(Score s, String name) {
        if (name.equals("trial_spawner") || name.equals("vault") || name.equals("sculk_shrieker")) s.vault = true;
        else if (name.equals("bell")) s.village = true;
        else if (name.endsWith("shulker_box")) s.add("shulkers", 1, 5, Kind.OWN);
        else if (name.equals("ender_chest")) s.add("ender chests", 1, 3, Kind.OWN);
        else if (name.equals("beacon")) s.add("beacons", 1, 12, Kind.OWN);
        else if (name.equals("conduit")) s.add("conduits", 1, 8, Kind.OWN);
        else if (name.equals("enchanting_table")) s.add("enchanting tables", 1, 5, Kind.OWN);
        else if (name.equals("hopper")) s.add("hoppers", 1, 1, Kind.TECH);
        else if (name.equals("crafter")) s.add("crafters", 1, 2, Kind.TECH);
        else if (name.equals("dispenser") || name.equals("dropper")) s.add("droppers", 1, 1, Kind.TECH);
        else if (name.endsWith("chest")) s.add("chests", 1, 1.5, Kind.COMMON);
        else if (name.equals("barrel")) s.add("barrels", 1, 1, Kind.COMMON);
        else if (name.equals("brewing_stand")) s.add("brewing stands", 1, 2, Kind.COMMON);
        else if (name.endsWith("furnace") || name.equals("smoker")) s.add("furnaces", 1, 1, Kind.COMMON);
        else if (name.endsWith("_bed")) s.add("bed parts", 1, 0.75, Kind.COMMON);
        else if (name.endsWith("_sign")) s.add("signs", 1, 0.5, Kind.COMMON);
    }

    // ---------------------------------------------------------------- finding

    /** Adds up each 3x3 group of chunks and keeps the best ones that aren't on top of each other. */
    private void look(Minecraft mc) {
        Set<Long> naturalAreas = new HashSet<>();
        for (Map.Entry<Long, Score> e : byChunk.entrySet()) {
            if (e.getValue().wild) spread(naturalAreas, (int) (e.getKey() >> 32), (int) (long) e.getKey(), WILD_SIZE);
            if (e.getValue().village) spread(naturalAreas, (int) (e.getKey() >> 32), (int) (long) e.getKey(), VILLAGE_SIZE);
        }
        for (Entity e : mc.level.entitiesForRendering()) {
            if (e.getType() == EntityType.CHEST_MINECART) {
                spread(naturalAreas, e.getBlockX() >> 4, e.getBlockZ() >> 4, WILD_SIZE);
            }
            if (e.getType() == EntityType.VILLAGER) spread(naturalAreas, e.getBlockX() >> 4, e.getBlockZ() >> 4, 2);
        }

        Set<Long> named = namedSpawners(mc);
        List<Base> found = new ArrayList<>();
        for (Map.Entry<Long, Score> e : byChunk.entrySet()) {
            if (e.getValue().all() <= 0 && !named.contains(e.getKey())) continue;
            int cx = (int) (e.getKey() >> 32);
            int cz = (int) (long) e.getKey();
            // Half an area can look like anything, so wait until everything around it has been checked.
            if (!scanned(cx, cz, 1)) continue;
            double own = 0;
            double tech = 0;
            double common = 0;
            boolean wild = naturalAreas.contains(e.getKey());
            boolean vault = false;
            double x = 0;
            double y = 0;
            double z = 0;
            int spots = 0;
            Map<String, Integer> things = new HashMap<>();
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    Score s = byChunk.get(id(cx + dx, cz + dz));
                    own += s.own;
                    tech += s.tech;
                    common += s.common;
                    wild |= s.wild;
                    vault |= s.vault;
                    x += s.sumX;
                    y += s.sumY;
                    z += s.sumZ;
                    spots += s.spots;
                    s.things.forEach((name, count) -> things.merge(name, count, Integer::sum));
                    if (!named.contains(id(cx + dx, cz + dz)) || s.things.containsKey("plugin spawners")) continue;
                    own += 15;
                    things.merge("plugin spawners", s.spawners.size(), Integer::sum);
                    for (BlockPos p : s.spawners) {
                        x += p.getX();
                        y += p.getY();
                        z += p.getZ();
                        spots++;
                    }
                }
            }
            if (!natural.on()) wild = vault = false;
            // Next to natural stuff, only things the world never makes really count.
            double points = own + (vault ? 0 : tech) + common * (wild || vault ? 0.1 : 1);
            if (points < needed.value || spots == 0) continue;
            int bx = (int) Math.round(x / spots);
            int bz = (int) Math.round(z / spots);
            if (Math.abs(bx) < spawn.value && Math.abs(bz) < spawn.value) continue;
            boolean sure = points >= needed.value * 2
                    || things.containsKey("spawners") || things.containsKey("plugin spawners") || obvious(things, wild || vault);
            found.add(new Base(bx, (int) Math.round(y / spots), bz, points, sure && scanned(cx, cz, 3), words(things)));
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

    private static void spread(Set<Long> set, int cx, int cz, int radius) {
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) set.add(id(cx + x, cz + z));
        }
    }

    private boolean scanned(int cx, int cz, int radius) {
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) if (!byChunk.containsKey(id(cx + x, cz + z))) return false;
        }
        return true;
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
            // Modules come back on when you join, and the autopilot would fly you away from the base.
            Modules.AUTO_FIREWORK.stopFollowing();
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
    private static boolean obvious(Map<String, Integer> things, boolean natural) {
        boolean special = things.containsKey("shulkers") || things.containsKey("ender chests")
                || things.containsKey("beacons") || things.containsKey("enchanting tables")
                || things.containsKey("spawners");
        if (!natural) {
            special |= things.getOrDefault("hoppers", 0) >= 4
                    || things.getOrDefault("chests", 0) + things.getOrDefault("barrels", 0) >= 12;
        }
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
