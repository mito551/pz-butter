package pzbutter;

import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.concurrent.Phaser;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Sealed evaluator for the hunt-luareplay target: per-frame cost of the event replay machinery
 * (LuaReplay.capture on workers + LuaReplay.replay into a counting fire on the game thread), at
 * S6-like scale. Each run: one warm-up, then RUNS timed runs; median and spread are reported.
 * Every timed frame verifies the fired sequence equals the stock inline order (orders ascending,
 * one order per worker, ties in that worker's capture order) — a mismatch throws.
 */
public final class LuaReplayBench {
    static final int FRAMES = 2000, RUNS = 7;
    static final int WORKERS = 4, ORDERS = 88, EVENTS_PER_ZOMBIE = 16; // ≈1408 events/frame
    static final String[] NAMES = {
        "OnZombieUpdate", "OnCharacterDeath", "OnWeaponHitCharacter", "OnZombieFight",
        "OnPlayerGetDamage", "OnContainerUpdate", "OnThumpableDestroy", "OnClothingUpdated",
        "OnObjectChanged", "OnHeartbeat", "OnAIStateChanged", "OnSoundPlayed",
    };
    static final com.sun.management.ThreadMXBean MX =
        (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();

    public static void main(String[] args) throws Exception {
        MX.setThreadAllocatedMemoryEnabled(true);
        report("frame", true);
        report("empty", false);
    }

    static void report(String name, boolean withEvents) throws Exception {
        double[] ns = new double[RUNS], bytes = new double[RUNS];
        for (int r = -1; r < RUNS; r++) {
            Run run = new Run(withEvents);
            long a0 = allocated(), t0 = System.nanoTime();
            run.frames(FRAMES);
            long t1 = System.nanoTime(), a1 = allocated();
            run.close();
            if (r >= 0) { ns[r] = (t1 - t0) / (double) FRAMES; bytes[r] = (a1 - a0) / (double) FRAMES; }
        }
        Arrays.sort(ns); Arrays.sort(bytes);
        System.out.printf("luareplay %s: %8.1f ns/frame (min %.1f, max %.1f), %6.1f B/frame, equiv ok%n",
            name, ns[RUNS / 2], ns[0], ns[RUNS - 1], bytes[RUNS / 2]);
    }

    static long allocated() {
        long total = MX.getCurrentThreadAllocatedBytes();
        for (long id : WORKER_IDS) total += MX.getThreadAllocatedBytes(id);
        return total;
    }
    static long[] WORKER_IDS;

    /** W worker threads + the caller. Workers capture one frame's events, then spin until the next frame. */
    static final class Run {
        final AtomicBoolean running = new AtomicBoolean(true);
        final Phaser ph = new Phaser(WORKERS + 1);
        volatile int curFrame;
        final Thread[] workers = new Thread[WORKERS];
        final Shadow[] shadows = new Shadow[WORKERS];
        /** Recorded fires: order + name index, ring sized for the worst frame. */
        int[] firedOrder = new int[ORDERS * EVENTS_PER_ZOMBIE + 64];
        int[] firedName = new int[ORDERS * EVENTS_PER_ZOMBIE + 64];
        int firedN;

        Run(boolean withEvents) throws InterruptedException {
            long[] ids = new long[WORKERS];
            for (int w = 0; w < WORKERS; w++) {
                Shadow s = new Shadow(this, w, withEvents);
                shadows[w] = s;
                workers[w] = new Thread(s, "bench-worker-" + w);
                workers[w].start();
            }
            for (int w = 0; w < WORKERS; w++) ids[w] = workers[w].getId();
            WORKER_IDS = ids;
        }

        void frames(int n) throws Exception {
            curFrame = 0;
            for (int f = 1; f <= n; f++) {
                curFrame = f;
                ph.arriveAndAwaitAdvance(); // workers capture, then arrive
                firedN = 0;
                LuaReplay.replay(c -> fire(c));
                if (firedN != expectedN()) throw new IllegalStateException("event count drifted: " + firedN);
                verify();
            }
            // let the empty path pay its keep too: replay with nothing captured, verified once
        }

        void fire(Object[] call) {
            String name = (String) call[0];
            for (int i = 0; i < NAMES.length; i++)
                if (NAMES[i] == name) {
                    firedOrder[firedN] = LuaReplay.current;
                    firedName[firedN] = i;
                    firedN++;
                    return;
                }
            throw new IllegalStateException("unknown event name: " + name);
        }

        int expectedN() {
            int n = 0;
            for (Shadow s : shadows) n += s.n;
            return n;
        }

        /** Fired sequence must be the shadows merged by order ascending, ties in capture order. */
        void verify() {
            int[] ptr = new int[WORKERS];
            int j = 0;
            for (int o = 0; o < ORDERS; o++) {
                Shadow s = shadows[o % WORKERS];
                int p = ptr[o % WORKERS];
                while (p < s.n && s.order[p] == o) {
                    if (firedOrder[j] != o || firedName[j] != s.name[p])
                        throw new IllegalStateException("order drifted at fire " + j + ": got (" + firedOrder[j]
                            + "," + NAMES[firedName[j]] + ") want (" + o + "," + NAMES[s.name[p]] + ")");
                    j++; p++;
                }
                ptr[o % WORKERS] = p;
            }
            if (j != firedN || LuaReplay.failures != 0)
                throw new IllegalStateException("extra fires or failures: " + j + "/" + firedN + "/" + LuaReplay.failures);
        }

        void close() throws InterruptedException {
            running.set(false);
            curFrame = -1;
            ph.arriveAndAwaitAdvance(); // release workers parked on the frame barrier
            for (Thread t : workers) t.join(1000);
        }
    }

    /** One worker's captures this frame, kept as (order, name index) pairs for the equivalence check. */
    static final class Shadow implements Runnable {
        final Run run;
        final int w;
        final boolean withEvents;
        final int[] order = new int[ORDERS * EVENTS_PER_ZOMBIE / WORKERS + 64];
        final int[] name = new int[ORDERS * EVENTS_PER_ZOMBIE / WORKERS + 64];
        int n;
        long seed;

        Shadow(Run run, int w, boolean withEvents) {
            this.run = run; this.w = w; this.withEvents = withEvents;
            seed = System.nanoTime() ^ (w + 1);
        }

        @Override public void run() {
            AtomicBoolean running = run.running;
            Phaser ph = run.ph;
            int last = 0;
            for (;;) {
                int f = run.curFrame;
                if (f < 0) { ph.arriveAndDeregister(); return; }
                if (f != last) {
                    last = f;
                    if (withEvents) capture(f);
                    ph.arrive();
                    // spin until the caller consumed this frame; replay must see no concurrent captures
                    while (running.get() && run.curFrame == f) Thread.onSpinWait();
                    n = 0;
                    continue;
                }
                Thread.onSpinWait();
            }
        }

        void capture(int f) {
            n = 0;
            for (int o = w; o < ORDERS; o += WORKERS) {
                for (int e = 0; e < EVENTS_PER_ZOMBIE; e++) {
                    seed = seed * 0x9E3779B97F4A7C15L + 1;
                    int ni = (int) ((seed >>> 33) % NAMES.length);
                    // args are refs in stock too; reuse constants so the bench measures only machinery allocs
                    Object[] call;
                    switch ((int) ((seed >>> 20) & 3)) {
                        case 0: call = new Object[] { NAMES[ni], f, o, e }; break;
                        case 1: call = new Object[] { NAMES[ni], f, o, e, NAMES[0], NAMES[1] }; break;
                        case 2: call = new Object[] { NAMES[ni], f }; break;
                        default: call = new Object[] { NAMES[ni], f, o, e, NAMES[2], NAMES[3], NAMES[4], NAMES[5], NAMES[6] };
                    }
                    LuaReplay.capture(o, call);
                    order[n] = o;
                    name[n] = ni;
                    n++;
                }
            }
        }
    }
}
