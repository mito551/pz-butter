package pzbutter;

import java.util.Arrays;
import java.util.Set;

/** Plan 31 R5: LuaTick per-frame cost. Scenarios: off (hz 0), spaced (3 events x 40 handlers, 240 fps, 60 Hz), cheap (all handlers cheap). Median of 7, ns per frame. */
public final class LuaTickBench {
    public static final class Ev { public final String name; Ev(String n) { name = n; } }
    static long sink;

    static long one(String sc, int frames, boolean count) {
        boolean off = sc.equals("off"), cheap = sc.equals("cheap");
        LuaTick.configure(off ? 0 : 60, Set.of("OnTick", "OnPlayerUpdate", "OnTickEvenPaused"), 8, 20_000);
        LuaTick.setFpsForTest(240);
        Ev[] evs = {new Ev("OnTick"), new Ev("OnPlayerUpdate"), new Ev("OnKeyPressed")};
        Object[] fns = new Object[40];
        for (int i = 0; i < fns.length; i++) fns[i] = new Object();
        long ran = 0, t0 = System.nanoTime();
        for (int f = 0; f < frames; f++) {
            for (Ev e : evs) {
                LuaTick.eventEnter(e);
                for (Object fn : fns) {
                    boolean skip = LuaTick.callEnter(fn, false);
                    if (!skip) { ran++; sink += cheap ? 1 : 2; }
                    LuaTick.callExit();
                }
                LuaTick.eventExit();
            }
            LuaTick.frameEnd(f * 4_166_667L + 1_000_000_000L);
        }
        long dt = System.nanoTime() - t0;
        sink += ran;
        if (count) System.out.println("tick." + sc + ".handlers_run=" + ran);
        return dt / frames;
    }

    public static void main(String[] a) {
        for (String sc : new String[] {"off", "spaced", "cheap"}) {
            for (int i = 0; i < 3; i++) one(sc, 5_000, false);
            long[] r = new long[7];
            for (int i = 0; i < r.length; i++) r[i] = one(sc, 50_000, false);
            Arrays.sort(r);
            System.out.println("tick." + sc + " median_ns_per_frame=" + r[3]);
        }
        // output check: with zero-cost handlers every handler is cheap after the first call, so the counts are fixed
        one("off", 1000, true); one("cheap", 1000, true);
    }
}
