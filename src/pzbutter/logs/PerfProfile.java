package pzbutter;

import java.io.File;
import java.util.Arrays;

/**
 * Opt-in profile lines (E7): with a file {@code Zomboid/Lua/PZButterProfile.on} present at start, one line a minute with the
 * frame-time percentiles and what happened shortly before each slow frame. Without the file a frame costs one field read.
 */
final class PerfProfile {
    private PerfProfile() {}

    enum Cause { VEHICLE, CHUNK, MENU, OTHER }

    static final long STUTTER_NS = 50_000_000L, WINDOW_NS = 750_000_000L;
    static boolean active;

    private static final long[] ring = new long[4096], sorted = new long[4096];
    private static final long[] lastNs = new long[3];
    private static final boolean[] seen = new boolean[3];
    private static final int[] stutters = new int[4];
    private static final Window minute = new Window(60_000L);
    private static int count, next;

    static void init() { active = new File(Dirs.zomboid(), "Lua/PZButterProfile.on").isFile(); }

    static void note(Cause c, long nowNs) {
        if (!active) return;
        lastNs[c.ordinal()] = nowNs;
        seen[c.ordinal()] = true;
    }

    static void frame(long durNs, long nowNs) {
        ring[next] = durNs;
        next = (next + 1) % ring.length;
        if (count < ring.length) count++;
        if (durNs <= STUTTER_NS) return;
        Cause cause = Cause.OTHER;
        long best = WINDOW_NS;
        for (int i = 0; i < lastNs.length; i++) {
            if (seen[i] && nowNs - lastNs[i] <= best) { best = nowNs - lastNs[i]; cause = Cause.values()[i]; }
        }
        stutters[cause.ordinal()]++;
    }

    /** The line for what was recorded since the last one, or null when there was nothing. */
    static String drain() {
        if (count == 0) return null;
        System.arraycopy(ring, 0, sorted, 0, count);
        Arrays.sort(sorted, 0, count);
        String line = "profile: frames=" + count + " p50=" + ms(0.50) + " p95=" + ms(0.95) + " p99=" + ms(0.99)
            + " stutters=" + (stutters[0] + stutters[1] + stutters[2] + stutters[3]) + " (vehicle=" + stutters[0]
            + " chunk=" + stutters[1] + " menu=" + stutters[2] + " other=" + stutters[3] + ")";
        count = next = 0;
        Arrays.fill(stutters, 0);
        return line;
    }

    private static String ms(double p) {
        long v = sorted[Math.max(0, (int) Math.ceil(p * count) - 1)];
        return (v / 10_000L) / 100.0 + "";
    }

    /** FrameClock.end, game thread, only while active. */
    static void frameEnd(long intervalNs, long nowNs) {
        var player = zombie.characters.IsoPlayer.getInstance();
        if (player == null) return;   // menus and loading screens are not frames of play
        if (player.getVehicle() != null) note(Cause.VEHICLE, nowNs);
        if (zombie.input.Mouse.isButtonDown(1)) note(Cause.MENU, nowNs);   // a right click opens the context menu
        frame(intervalNs, nowNs);
        if (minute.due(System.currentTimeMillis()) > 0) {
            String line = drain();
            if (line != null) Log.say(line);
        }
    }
}
