package dev.itzzzdaniel.turtletester;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Picks which way to fly to follow chunks someone already loaded. It goes straight unless there's a good reason
 * not to, and treats everything you could already see from your path as done.
 */
public final class Pilot {
    /** What's known about a chunk. Null means the server hasn't sent it yet. */
    public interface Chunks {
        ChunkAge.Age at(int cx, int cz);
    }

    private record Way(double mean, int known, int trail) {}

    /** Right next to your path. */
    private static final int NEAR = 2;
    /** Your last few chunks don't count as done yet, or it couldn't follow a bend. */
    private static final int RECENT = 12;
    private static final double GOOD = 0.35;

    private final Set<Long> flown = new LinkedHashSet<>();
    private final Set<Long> near = new HashSet<>();
    private final Set<Long> done = new HashSet<>();
    private final ArrayDeque<Long> recent = new ArrayDeque<>();
    private int badLooks;
    private int cooldown;

    public static long id(int cx, int cz) {
        return (long) cx << 32 | (cz & 0xFFFFFFFFL);
    }

    public Collection<Long> flown() {
        return flown;
    }

    public void restore(Collection<Long> path, int view) {
        clear();
        for (long c : path) {
            flown.add(c);
            mark(done, c, view - 1);
        }
    }

    public void clear() {
        flown.clear();
        near.clear();
        done.clear();
        recent.clear();
        badLooks = 0;
        cooldown = 0;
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
        mark(near, c, NEAR);
        recent.addLast(c);
        while (recent.size() > RECENT) mark(done, recent.pollFirst(), view - 1);
    }

    private boolean wasThere(int x, int z, int cx, int cz) {
        long c = id(x, z);
        if (done.contains(c)) return true;
        return near.contains(c) && Math.max(Math.abs(x - cx), Math.abs(z - cz)) > NEAR;
    }

    private Way look(Chunks chunks, double x, double z, float yaw, int view) {
        double dx = -Math.sin(Math.toRadians(yaw));
        double dz = Math.cos(Math.toRadians(yaw));
        int cx = (int) Math.floor(x / 16);
        int cz = (int) Math.floor(z / 16);
        double sum = 0;
        double weights = 0;
        int known = 0;
        int trail = 0;
        for (int d = 1; d <= view; d++) {
            int tx = (int) Math.floor((x + dx * 16 * d) / 16);
            int tz = (int) Math.floor((z + dz * 16 * d) / 16);
            ChunkAge.Age age = chunks.at(tx, tz);
            // Not sent yet says nothing. Counting it as bad is what made it turn away from chunks still loading.
            if (age == null) continue;
            double weight = 1 - d / (view * 2.0);
            double value;
            if (wasThere(tx, tz, cx, cz)) {
                value = -1.5;
            } else {
                value = switch (age) {
                    case BEFORE -> 1;
                    case FIRST -> -0.7;
                    case UNKNOWN -> 0.2;
                };
                if (age == ChunkAge.Age.BEFORE) trail++;
            }
            sum += value * weight;
            weights += weight;
            known++;
        }
        return new Way(weights == 0 ? 0 : sum / weights, known, trail);
    }

    /** Returns the yaw to fly. Call it about twice a second. */
    public float decide(Chunks chunks, double x, double z, float heading, int view) {
        if (cooldown > 0) cooldown--;
        Way ahead = look(chunks, x, z, heading, view);
        if (ahead.known < 2) return heading;

        // Small corrections to stay on the trail.
        float best = heading;
        double bestValue = ahead.mean + 0.15;
        double bestMean = ahead.mean;
        for (int offset = -30; offset <= 30; offset += 10) {
            Way way = look(chunks, x, z, heading + offset, view);
            double value = way.mean - Math.abs(offset) * 0.008;
            if (way.known >= 2 && value > bestValue) {
                best = heading + offset;
                bestValue = value;
                bestMean = way.mean;
            }
        }
        if (bestMean >= GOOD) {
            badLooks = 0;
            return best;
        }
        // The trail ends here. Make sure before turning, and don't make one big turn right after another.
        if (++badLooks < 3 || cooldown > 0) return best;
        float turn = heading;
        double turnValue = GOOD;
        for (int offset = -120; offset <= 120; offset += 10) {
            Way way = look(chunks, x, z, heading + offset, view);
            double value = way.mean - Math.abs(offset) * 0.002;
            if (way.trail >= 3 && value > turnValue) {
                turn = heading + offset;
                turnValue = value;
            }
        }
        if (turn != heading) {
            badLooks = 0;
            cooldown = 12;
            return turn;
        }
        // Nothing new around. Going back would only repeat chunks, so keep going until another trail shows up.
        return bestMean < -0.9 ? away(chunks, x, z, heading, view) : heading;
    }

    /** Straight ahead was already flown, so take the smallest turn that leads out of there. */
    private float away(Chunks chunks, double x, double z, float heading, int view) {
        float best = heading;
        double bestValue = -Double.MAX_VALUE;
        for (int offset = -180; offset < 180; offset += 15) {
            Way way = look(chunks, x, z, heading + offset, view);
            double value = way.mean - Math.abs(offset) * 0.002;
            if (way.known >= 2 && value > bestValue) {
                best = heading + offset;
                bestValue = value;
            }
        }
        badLooks = 0;
        cooldown = 12;
        return best;
    }
}
