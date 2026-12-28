package pzbutter;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.Arrays;

/**
 * Phase K12, {@code playerLosParallel}: the local player's sight pass ({@code IsoPlayer.updateLOS}) asks every moving object's
 * square "could the player see you / can the player see you". Stock answers each ask through the square's lighting, which for the
 * game's native lighting is a JNI dirty check per square. Here the frame workers answer those questions for every square in
 * the cell's object list before the stock loop runs; the loop's three lighting calls are rewritten to {@link #couldSee} and
 * {@link #canSee}, which return the stored answer. The loop itself (order, alpha, statistics, events) is stock, on the game thread.
 * <ul>
 * <li>A peek never refreshes a square. A square whose lighting would be refreshed by the stock call (the native "dirty" flag is
 * set while its tick is behind the frame's counter) has no stored answer and is asked the stock way.</li>
 * <li>Another lighting class, the non-FBO path and every error also mean "no answer": stock runs.</li>
 * <li>Client, single call per player per frame; stands down in multiplayer (the stock loop asks the server's cache there).</li>
 * <li>{@code devLosCheck} asks the stock call as well and counts differences.</li>
 * </ul>
 * Not built from the spec: finishing "can't be seen" zombies' target alpha on the worker (the loop does it on the game thread).
 */
public final class PlayerLos {
    private PlayerLos() {}

    static final Guard guard = new Guard("playerLosParallel");
    static boolean dev;
    static long passes, squares, answered, unknown, mismatches, failures;
    static int chunk = 64;

    static final int KNOWN = 8, COULD = 1, CAN = 2;

    /** One square's stored answer for a player: 0 unknown, else {@code KNOWN | COULD | CAN}. Worker thread safe. */
    interface Peek {
        int peek(Object square, int playerIndex);
    }

    static volatile Peek peek;

    /** Active player index, or -1 when no pass is active (combines active + activePlayer into 1 compare). */
    private static int activePlayer = -1;
    private static Object[] keys = new Object[512];
    private static byte[] vals = new byte[512];
    private static Object[] cand = new Object[1024];
    private static byte[] res = new byte[1024];

    static void init() {
        WorldExit.join("playerLosParallel", () -> { Arrays.fill(keys, null); Arrays.fill(cand, null); activePlayer = -1; }).holds(() -> WorldExit.filled(cand));
        guard.on = Settings.enabled && Settings.flag("playerLosParallel");
        dev = guard.on && Settings.flag("devLosCheck");
        activePlayer = -1;
        failures = 0;
    }

    static String status() {
        return "playerLosParallel: " + passes + " passes, " + squares + " squares, " + answered + " answered on workers, " + unknown + " stock"
            + (dev ? ", " + mismatches + " mismatches" : "") + (failures > 0 ? ", " + failures + " failures" : "");
    }

    // ---- the pass ----

    /** IsoPlayer.updateLOS entry (game thread): computes the answers. Never throws. */
    public static void prepare(Object player) {
        activePlayer = -1;
        try {
            if (!guard.on || FrameBatch.width() <= 1 || !Threads.main()) return;
            if (zombie.network.GameServer.server || zombie.network.GameClient.client) return;
            zombie.characters.IsoPlayer p = (zombie.characters.IsoPlayer) player;
            Peek k = peek;
            if (k == null) peek = k = new Real();
            int n = 0;
            zombie.iso.IsoGridSquare prevSq = null;
            for (zombie.iso.IsoMovingObject o : p.getCell().getObjectList()) {
                if (o == p) continue;
                zombie.iso.IsoGridSquare sq = o.getCurrentSquare();
                if (sq == null || sq == prevSq) continue;
                prevSq = sq;
                if (n == cand.length) { cand = Arrays.copyOf(cand, n * 2); res = new byte[n * 2]; }
                cand[n++] = sq;
            }
            run(k, p.getPlayerNum(), cand, n);
        } catch (Throwable t) {
            activePlayer = -1;
            failures++;
            guard.fail(t);
        }
    }

    /** Workers answer c[0..n); the table is built from the results (c is cleared). */
    static void run(Peek k, int pi, Object[] c, int n) {
        passes++;
        squares += n;
        if (n == 0) return;
        if (res.length < n) res = new byte[n];
        final byte[] r = res;
        int tasks = (n + chunk - 1) / chunk;
        try {
            FrameBatch.run(tasks, t -> {
                int to = Math.min(n, (t + 1) * chunk);
                for (int i = t * chunk; i < to; i++) r[i] = (byte) k.peek(c[i], pi);
            });
        } catch (Throwable t) {
            Arrays.fill(c, 0, n, null);
            throw t;
        }
        int size = Integer.highestOneBit(Math.max(8, n) * 2 - 1) << 1;
        if (keys.length < size) { keys = new Object[size]; vals = new byte[size]; }
        else { Arrays.fill(keys, 0, size, null); }
        int mask = size - 1;
        int known = 0;
        for (int i = 0; i < n; i++) {
            if (r[i] == 0) { unknown++; continue; }
            int h = slot(c[i], mask);
            while (keys[h] != null && keys[h] != c[i]) h = (h + 1) & mask;
            if (keys[h] == null) { keys[h] = c[i]; vals[h] = r[i]; known++; }
        }
        answered += known;
        tableMask = mask;
        activePlayer = pi;
        Arrays.fill(c, 0, n, null);
    }

    private static int tableMask;

    private static int slot(Object o, int mask) {
        return System.identityHashCode(o) & mask;
    }

    /** IsoPlayer.updateLOS exit, also on a throw: the answers are dropped. */
    public static void finish() {
        activePlayer = -1;
        if (keys.length > 1 << 16) { keys = new Object[512]; vals = new byte[512]; cand = new Object[1024]; res = new byte[1024]; }
    }

    // ---- the rewritten calls ----

    static int answer(Object sq, int pi) {
        if (pi != activePlayer) return 0;
        Object[] ks = keys;
        int mask = tableMask;
        int h = System.identityHashCode(sq) & mask;
        Object k = ks[h];
        if (k == sq) return vals[h];
        while (k != null) {
            h = (h + 1) & mask;
            k = ks[h];
            if (k == sq) return vals[h];
        }
        return 0;
    }

    /** Replaces IsoGridSquare.isCouldSee(int) inside updateLOS. Never throws. */
    public static boolean couldSee(zombie.iso.IsoGridSquare sq, int pi) {
        try {
            int a = answer(sq, pi);
            if (a == 0) return sq.isCouldSee(pi);
            boolean got = (a & COULD) != 0;
            if (dev && sq.isCouldSee(pi) != got) mismatch("could-see", sq);
            return got;
        } catch (Throwable t) {
            activePlayer = -1;
            failures++;
            guard.fail(t);
            return sq.isCouldSee(pi);
        }
    }

    /** Replaces IsoGridSquare.getCanSee(int) and isCanSee(int) inside updateLOS (the same getter). Never throws. */
    public static boolean canSee(zombie.iso.IsoGridSquare sq, int pi) {
        try {
            int a = answer(sq, pi);
            if (a == 0) return sq.isCanSee(pi);
            boolean got = (a & CAN) != 0;
            if (dev && sq.isCanSee(pi) != got) mismatch("can-see", sq);
            return got;
        } catch (Throwable t) {
            activePlayer = -1;
            failures++;
            guard.fail(t);
            return sq.isCanSee(pi);
        }
    }

    private static void mismatch(String what, zombie.iso.IsoGridSquare sq) {
        if (mismatches++ == 0) Log.say("devLosCheck: " + what + " of square " + sq.getX() + "," + sq.getY() + "," + sq.getZ() + " differs from the stock answer");
    }

    // ---- the real peek ----

    /**
     * Reads the game's lighting without refreshing it. Mirrors LightingJNI$JNILighting.update() on the FBO render chunk path: a
     * square whose chunk is gone, or whose tick equals the frame's counter, or whose native dirty flag is clear, keeps its stored
     * visibility byte (bit 2 = can see, bit 4 = could see); a dirty square is left to the stock call.
     */
    static final class Real implements Peek {
        private static final VarHandle VIS, TICK, PIDX, COUNTER;
        private static final Throwable INIT_ERR;
        static {
            VarHandle v = null, t = null, p = null, c = null;
            Throwable err = null;
            try {
                MethodHandles.Lookup l = Game.lookup(zombie.iso.LightingJNI.JNILighting.class);
                v = l.findVarHandle(zombie.iso.LightingJNI.JNILighting.class, "vis", byte.class);
                t = l.findVarHandle(zombie.iso.LightingJNI.JNILighting.class, "updateTick", int.class);
                p = l.findVarHandle(zombie.iso.LightingJNI.JNILighting.class, "playerIndex", int.class);
                c = Game.lookup(zombie.iso.LightingJNI.class)
                    .findStaticVarHandle(zombie.iso.LightingJNI.class, "updateCounter", int[].class);
            } catch (Throwable ex) { err = ex; }
            VIS = v; TICK = t; PIDX = p; COUNTER = c; INIT_ERR = err;
        }

        Real() throws ReflectiveOperationException {
            if (INIT_ERR != null) {
                if (INIT_ERR instanceof ReflectiveOperationException re) throw re;
                throw new ReflectiveOperationException(INIT_ERR);
            }
        }

        @Override public int peek(Object square, int pi) {
            zombie.iso.IsoGridSquare sq = (zombie.iso.IsoGridSquare) square;
            zombie.iso.IsoGridSquare.ILighting l = sq.lighting[pi];
            if (!(l instanceof zombie.iso.LightingJNI.JNILighting j)) {
                return KNOWN | (l.bCouldSee() ? COULD : 0) | (l.bCanSee() ? CAN : 0);
            }
            int lpi = (int) PIDX.get(j);
            if (lpi == -1 || !GameCompat.fboRenderChunk()) return 0;
            if (sq.chunk != null) {
                int c = ((int[]) COUNTER.get())[lpi];
                if (c != -1 && (int) TICK.get(j) != c && zombie.iso.LightingJNI.getSquareDirty(lpi, sq.x, sq.y, sq.z + 32)) return 0;
            }
            byte v = (byte) VIS.get(j);
            return KNOWN | ((v & 4) != 0 ? COULD : 0) | ((v & 2) != 0 ? CAN : 0);
        }
    }
}
