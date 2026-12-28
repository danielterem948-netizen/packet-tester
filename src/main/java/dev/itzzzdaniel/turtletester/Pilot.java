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
    private static final int RECENT = 20;
    /** Reaches past what you could see, so it doesn't follow the edge of its own trail back. */
    private static final int DONE_EXTRA = 5;
    private static final double GOOD = 0.35;
    private static final int SEARCH = 24;
    private static final int MOST_CHECKS = 6;

    private final Set<Long> flown = new LinkedHashSet<>();
    private final Set<Long> near = new HashSet<>();
    private final Set<Long> done = new HashSet<>();
    private final ArrayDeque<Long> recent = new ArrayDeque<>();
    private int badLooks;
    private int cooldown;
    /** A spot it's flying to because the trail might go on there. */
    private Long goingBack;
    private final Set<Long> checked = new HashSet<>();
    private int checks;
    private int goodLooks;
    /** Which way the trail was going the last time it was easy to follow. */
    private float course = Float.NaN;
    private boolean ended;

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
            mark(done, c, view + DONE_EXTRA);
        }
    }

    public void clear() {
        flown.clear();
        near.clear();
        done.clear();
        recent.clear();
        badLooks = 0;
        cooldown = 0;
        goingBack = null;
        checked.clear();
        checks = 0;
        goodLooks = 0;
        course = Float.NaN;
        ended = false;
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
        if (recent.size() > 8) {
            Long[] path = recent.toArray(new Long[0]);
            mark(done, path[path.length - 9], 4);
        }
        while (recent.size() > RECENT) mark(done, recent.pollFirst(), view + DONE_EXTRA);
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
        int cx = (int) Math.floor(x / 16);
        int cz = (int) Math.floor(z / 16);
        if (goingBack != null) {
            int tx = (int) (goingBack >> 32);
            int tz = (int) (long) goingBack;
            if (Math.max(Math.abs(tx - cx), Math.abs(tz - cz)) > 1) {
                return (float) (Math.toDegrees(Math.atan2(tz - cz, tx - cx)) - 90);
            }
            // Back on the trail, so pick a way from here right away.
            goingBack = null;
            badLooks = 9;
            cooldown = 0;
        }
        Way ahead = look(chunks, x, z, heading, view);
        if (ahead.known < 2) return heading;
        if (ahead.mean >= GOOD && badLooks < 9) {
            badLooks = 0;
            if (goodLooks >= 4) course = heading;
            // Following it fine for a while, so it can search again the next time it gets lost.
            ended = false;
            if (++goodLooks > 25) {
                checks = 0;
                checked.clear();
            }
            return heading + toMiddle(chunks, x, z, heading, view);
        }

        goodLooks = 0;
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
            return best + toMiddle(chunks, x, z, best, view);
        }
        // The trail ends here. Make sure before turning, and don't make one big turn right after another.
        if (++badLooks < 2 || cooldown > 0) return best;
        float turn = heading;
        double turnValue = GOOD;
        for (int offset = -150; offset <= 150; offset += 10) {
            Way way = look(chunks, x, z, heading + offset, view);
            double value = way.mean - Math.abs(offset) * 0.002;
            if (way.trail >= 3 && value > turnValue && !backwards(heading + offset)) {
                turn = heading + offset;
                turnValue = value;
            }
        }
        if (turn != heading) {
            badLooks = 0;
            cooldown = 10;
            return turn;
        }
        // Lost the trail. Go check the closest place where it went on out of sight.
        goingBack = checks < MOST_CHECKS ? wentOn(chunks, cx, cz) : null;
        if (goingBack != null) {
            checks++;
            checked.add(goingBack);
            return (float) (Math.toDegrees(Math.atan2((int) (long) goingBack - cz, (int) (goingBack >> 32) - cx)) - 90);
        }
        ended = true;
        // Everything loaded around here is done, so keep going until another trail shows up.
        return bestMean < -0.9 ? away(chunks, x, z, heading, view) : heading;
    }

    /**
     * How much to turn to end up in the middle of the trail. Checks how far the loaded chunks go to each side at a
     * few spots ahead, then aims between the edges.
     */
    private static float toMiddle(Chunks chunks, double x, double z, float yaw, int view) {
        double dx = -Math.sin(Math.toRadians(yaw));
        double dz = Math.cos(Math.toRadians(yaw));
        double shift = 0;
        int spots = 0;
        int reach = Math.max(2, view - 2);
        for (int d = 1; d <= reach; d++) {
            double px = x + dx * 16 * d;
            double pz = z + dz * 16 * d;
            if (chunks.at((int) Math.floor(px / 16), (int) Math.floor(pz / 16)) != ChunkAge.Age.BEFORE) continue;
            // Right of yaw is (-dz, dx).
            double right = edge(chunks, px, pz, -dz, dx, view);
            double left = edge(chunks, px, pz, dz, -dx, view);
            boolean seesRight = right <= view;
            boolean seesLeft = left <= view;
            if (seesRight && seesLeft) shift += (right - left) / 2;
            else if (seesRight) shift -= view + 1 - right;
            else if (seesLeft) shift += view + 1 - left;
            spots++;
        }
        if (spots == 0) return 0;
        shift /= spots;
        // Half a chunk off is close enough, and leaving it alone keeps the flight straight.
        if (Math.abs(shift) < 0.5) return 0;
        double angle = Math.toDegrees(Math.atan2(shift, reach));
        return (float) Math.max(-30, Math.min(30, angle));
    }

    /** Chunks until the first new one to that side, in half steps. More than view means there's no edge in sight. */
    private static double edge(Chunks chunks, double x, double z, double dx, double dz, int view) {
        for (double d = 0.5; d <= view; d += 0.5) {
            ChunkAge.Age age = chunks.at((int) Math.floor((x + dx * 16 * d) / 16), (int) Math.floor((z + dz * 16 * d) / 16));
            if (age == ChunkAge.Age.FIRST) return d;
            if (age == null) break;
        }
        return view + 1;
    }

    /** The closest loaded chunk with one next to it that the server never sent, so the trail could go on there. */
    private Long wentOn(Chunks chunks, int cx, int cz) {
        for (int ring = 2; ring <= SEARCH; ring++) {
            for (int a = -ring; a <= ring; a++) {
                for (int[] at : new int[][] {{a, -ring}, {a, ring}, {-ring, a}, {ring, a}}) {
                    int x = cx + at[0];
                    int z = cz + at[1];
                    if (chunks.at(x, z) != ChunkAge.Age.BEFORE || wasChecked(x, z)) continue;
                    // Not behind where the trail was going, or it would just fly home.
                    if (!Float.isNaN(course) && -Math.sin(Math.toRadians(course)) * at[0]
                            + Math.cos(Math.toRadians(course)) * at[1] < -8) continue;
                    if (chunks.at(x + 1, z) == null || chunks.at(x - 1, z) == null || chunks.at(x, z + 1) == null
                            || chunks.at(x, z - 1) == null) return id(x, z);
                }
            }
        }
        return null;
    }

    private boolean backwards(float yaw) {
        return !Float.isNaN(course) && Math.abs(((yaw - course) % 360 + 540) % 360 - 180) > 120;
    }

    private boolean wasChecked(int x, int z) {
        for (long c : checked) if (Math.max(Math.abs((int) (c >> 32) - x), Math.abs((int) c - z)) < 5) return true;
        return false;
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
