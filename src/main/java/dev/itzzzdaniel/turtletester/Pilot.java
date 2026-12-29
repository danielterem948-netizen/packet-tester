package dev.itzzzdaniel.turtletester;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.PriorityQueue;
import java.util.Set;

/**
 * Follows chunks someone already loaded. It draws a small map of everything it knows around you, finds the places where
 * the trail goes on out of sight, and plans a way there that stays in the middle. Then it flies along that way and
 * plans again a moment later.
 */
public final class Pilot {
    /** What's known about a chunk. Null means the server hasn't sent it yet. */
    public interface Chunks {
        ChunkAge.Age at(int cx, int cz);
    }

    /** How far the map goes to each side, in chunks. */
    private static final int REACH = 22;
    private static final int SIDE = REACH * 2 + 1;
    private static final byte NOTHING = 0, LOADED = 1, NEW = 2, UNSURE = 3;
    /** Aims this many chunks ahead on the planned way. Shorter wobbles, longer cuts corners. */
    private static final int AIM = 4;
    private static final int RECENT = 20;
    private static final int EDGE_CAP = 12;

    private final Set<Long> flown = new LinkedHashSet<>();
    /** Seen on this flight, so never a reason to turn around. */
    private final Set<Long> done = new HashSet<>();
    /** Really close to where you flew. The only thing it stays away from when it has lost the trail. */
    private final Set<Long> close = new HashSet<>();
    /** Seen on an earlier flight. Still better than flying off the trail. */
    private final Set<Long> before = new HashSet<>();
    private final ArrayDeque<Long> recent = new ArrayDeque<>();
    private boolean ended;
    private int nothingFor;
    /** Which way the trail was going the last time it could see one. */
    private float lastCourse = Float.NaN;

    private final byte[] raw = new byte[SIDE * SIDE];
    private final byte[] map = new byte[SIDE * SIDE];
    private final double[] edge = new double[SIDE * SIDE];
    private final double[] cost = new double[SIDE * SIDE];
    private final int[] from = new int[SIDE * SIDE];

    private record Step(int cell, double cost) {}

    public static long id(int cx, int cz) {
        return (long) cx << 32 | (cz & 0xFFFFFFFFL);
    }

    /** True when there's no loaded trail left around here. */
    public boolean ended() {
        return ended;
    }

    public Collection<Long> flown() {
        return flown;
    }

    public void restore(Collection<Long> path, int view) {
        clear();
        for (long c : path) {
            flown.add(c);
            mark(before, c, view);
        }
    }

    public void clear() {
        flown.clear();
        done.clear();
        close.clear();
        lastCourse = Float.NaN;
        before.clear();
        recent.clear();
        ended = false;
        nothingFor = 0;
    }

    private static void mark(Set<Long> set, long c, int radius) {
        int cx = (int) (c >> 32);
        int cz = (int) c;
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) set.add(id(cx + x, cz + z));
        }
    }

    /** Call this for every chunk you fly through. */
    public void fly(int cx, int cz, int view) {
        long c = id(cx, cz);
        if (!recent.isEmpty() && recent.peekLast() == c) return;
        flown.add(c);
        recent.addLast(c);
        if (recent.size() > 8) {
            Long[] path = recent.toArray(new Long[0]);
            mark(close, path[path.length - 9], 4);
        }
        while (recent.size() > RECENT) mark(done, recent.pollFirst(), view + 3);
    }

    /** Which way you've really been going, not just which way you look right now. */
    private float course(int cx, int cz, float heading) {
        if (recent.size() < 4) return heading;
        Long[] path = recent.toArray(new Long[0]);
        long old = path[Math.max(0, path.length - 8)];
        int dx = cx - (int) (old >> 32);
        int dz = cz - (int) old;
        return dx * dx + dz * dz < 4 ? heading : yaw(dx, dz);
    }

    private static float yaw(double dx, double dz) {
        return (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90);
    }

    private static double apart(float a, float b) {
        return Math.abs(((a - b) % 360 + 540) % 360 - 180);
    }

    /** Returns the yaw to fly. Call it a few times a second. */
    public float decide(Chunks chunks, double x, double z, float heading, int view) {
        int cx = (int) Math.floor(x / 16);
        int cz = (int) Math.floor(z / 16);
        read(chunks, cx, cz);
        measureEdges();
        findWays();
        float course = course(cx, cz, heading);
        int goal = pick(cx, cz, course, done, 115);
        if (goal >= 0) lastCourse = course;
        // Lost it. The trail can still go on somewhere it only passed by, so look around more.
        else if (!Float.isNaN(lastCourse)) goal = pick(cx, cz, lastCourse, close, 150);
        if (goal < 0) {
            // Could be chunks that are still on their way, so give it a moment before saying it's over.
            if (++nothingFor > 12) ended = true;
            return heading;
        }
        nothingFor = 0;
        ended = false;
        return aimAt(goal, x, z, cx, cz);
    }

    // ---------------------------------------------------------------- the map

    private void read(Chunks chunks, int cx, int cz) {
        for (int i = 0; i < raw.length; i++) {
            ChunkAge.Age age = chunks.at(cx + i % SIDE - REACH, cz + i / SIDE - REACH);
            raw[i] = age == null ? NOTHING : switch (age) {
                case BEFORE -> LOADED;
                case FIRST -> NEW;
                case UNKNOWN -> UNSURE;
            };
        }
        // One chunk that disagrees with everything around it is a mistake, and gaps get the answer of their neighbors.
        for (int i = 0; i < raw.length; i++) {
            map[i] = raw[i];
            if (raw[i] == NOTHING) continue;
            int loaded = 0;
            int fresh = 0;
            int px = i % SIDE;
            int pz = i / SIDE;
            for (int n = 0; n < 9; n++) {
                int nx = px + n % 3 - 1;
                int nz = pz + n / 3 - 1;
                if (n == 4 || nx < 0 || nz < 0 || nx >= SIDE || nz >= SIDE) continue;
                byte b = raw[nz * SIDE + nx];
                if (b == LOADED) loaded++;
                else if (b == NEW) fresh++;
            }
            if (raw[i] == UNSURE) {
                if (loaded > fresh) map[i] = LOADED;
                else if (fresh > loaded) map[i] = NEW;
            } else if (raw[i] == LOADED ? fresh >= 5 && loaded <= 1 : loaded >= 5 && fresh <= 1) {
                map[i] = raw[i] == LOADED ? NEW : LOADED;
            }
        }
    }

    /** How far every spot is from the closest chunk that isn't part of the trail. */
    private void measureEdges() {
        for (int i = 0; i < map.length; i++) edge[i] = map[i] == NEW ? 0 : EDGE_CAP;
        for (int pass = 0; pass < 2; pass++) {
            for (int k = 0; k < map.length; k++) {
                int i = pass == 0 ? k : map.length - 1 - k;
                int px = i % SIDE;
                int pz = i / SIDE;
                int s = pass == 0 ? -1 : 1;
                closer(i, px + s, pz, 1);
                closer(i, px, pz + s, 1);
                closer(i, px + s, pz + s, 1.41);
                closer(i, px - s, pz + s, 1.41);
            }
        }
    }

    private void closer(int i, int px, int pz, double step) {
        if (px >= 0 && pz >= 0 && px < SIDE && pz < SIDE) edge[i] = Math.min(edge[i], edge[pz * SIDE + px] + step);
    }

    /** The cheapest way from you to everywhere. Being near an edge costs more, and leaving the trail a lot more. */
    private void findWays() {
        Arrays.fill(cost, Double.MAX_VALUE);
        Arrays.fill(from, -1);
        int start = REACH * SIDE + REACH;
        cost[start] = 0;
        PriorityQueue<Step> open = new PriorityQueue<>((a, b) -> Double.compare(a.cost, b.cost));
        open.add(new Step(start, 0));
        while (!open.isEmpty()) {
            Step s = open.poll();
            if (s.cost > cost[s.cell]) continue;
            int px = s.cell % SIDE;
            int pz = s.cell / SIDE;
            for (int n = 0; n < 9; n++) {
                int nx = px + n % 3 - 1;
                int nz = pz + n / 3 - 1;
                if (n == 4 || nx < 0 || nz < 0 || nx >= SIDE || nz >= SIDE) continue;
                int next = nz * SIDE + nx;
                if (map[next] == NOTHING) continue;
                double each = map[next] == NEW ? 9 : (map[next] == UNSURE ? 2 : 1) + 5 / Math.max(1, edge[next]);
                double total = s.cost + each * (n % 2 == 0 ? 1.41 : 1);
                if (total >= cost[next]) continue;
                cost[next] = total;
                from[next] = s.cell;
                open.add(new Step(next, total));
            }
        }
    }

    /** The best place where the trail goes on past what the server has sent. Less than 0 means there isn't one. */
    private int pick(int cx, int cz, float course, Set<Long> skip, double mostTurn) {
        int best = -1;
        double bestValue = -Double.MAX_VALUE;
        for (int i = 0; i < map.length; i++) {
            if (map[i] != LOADED || cost[i] == Double.MAX_VALUE) continue;
            int dx = i % SIDE - REACH;
            int dz = i / SIDE - REACH;
            double far = Math.sqrt(dx * dx + dz * dz);
            if (far < 2 || !goesOn(i)) continue;
            double turn = apart(yaw(dx, dz), course);
            // Behind you is where you came from.
            if (turn > mostTurn) continue;
            long c = id(cx + dx, cz + dz);
            if (close.contains(c) || skip.contains(c)) continue;
            double value = -turn / 25 - cost[i] / far + Math.min(6, edge[i]) * 0.35 - (before.contains(c) ? 4 : 0);
            if (value > bestValue) {
                bestValue = value;
                best = i;
            }
        }
        return best;
    }

    private boolean goesOn(int i) {
        int px = i % SIDE;
        int pz = i / SIDE;
        if (px == 0 || pz == 0 || px == SIDE - 1 || pz == SIDE - 1) return true;
        return map[i - 1] == NOTHING || map[i + 1] == NOTHING || map[i - SIDE] == NOTHING || map[i + SIDE] == NOTHING;
    }

    private float aimAt(int goal, double x, double z, int cx, int cz) {
        int spot = goal;
        // Walk back along the way until it's close enough to aim at.
        while (from[spot] >= 0 && Math.hypot(spot % SIDE - REACH, spot / SIDE - REACH) > AIM) spot = from[spot];
        if (spot == REACH * SIDE + REACH) spot = goal;
        return yaw((cx + spot % SIDE - REACH) * 16 + 8 - x, (cz + spot / SIDE - REACH) * 16 + 8 - z);
    }
}
