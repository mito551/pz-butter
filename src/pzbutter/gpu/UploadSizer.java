package pzbutter;

import java.lang.invoke.VarHandle;
import java.nio.ByteBuffer;
import java.util.WeakHashMap;
import java.util.Locale;

/**
 * vboSizeClasses (covers VRAM Steady): the game's {@code GLVertexBufferObject.bufferData} re-specifies a buffer's storage at the exact
 * byte size of every batch, twice per {@code VBORenderer.flush}. Ours gives each buffer storage of a power-of-two size class and writes
 * the batch with {@code glBufferSubData} at offset 0. {@code orphan} re-specifies the same size with no data before each write (the
 * driver may recycle the block) and follows the class down as well as up; {@code subdata} only ever grows. A lag guard (as VRAM Steady's:
 * over 250 ms of upload time per second for 3 windows in a row) times the game's own upload for {@link #TRIAL} batches; when that one is
 * at least a tenth quicker it stays for the session (a slow second of a slow machine alone is no reason). Render thread only.
 */
final class UploadSizer {
    private UploadSizer() {}

    static final Guard guard = new Guard("vboSizeClasses");

    static final int OFF = 0, ORPHAN = 1, SUBDATA = 2;
    static int mode;
    /** The smallest size class in bytes. */
    static long minBytes = 65_536L;

    static void init() {
        String m = Settings.enabled ? Settings.text("vboSizeClasses").toLowerCase(Locale.ROOT) : "off";
        mode = m.equals("orphan") ? ORPHAN : m.equals("subdata") ? SUBDATA : OFF;
        int kb = Integer.highestOneBit(Settings.num("vboSizeClassMinKb"));
        minBytes = kb * 1024L;
        guard.on = mode != OFF;
        if (guard.on) Log.say("vboSizeClasses " + (mode == ORPHAN ? "orphan" : "subdata") + ", size classes from " + kb + " KB");
    }

    /** The storage size for a batch of n bytes: min up to min, else the next power of two, n itself when that overflows. */
    static long sizeClass(long n, long min) {
        if (n <= min) return min;
        long c = Long.highestOneBit(n - 1) << 1;
        return c <= 0 ? n : c;
    }

    static final int ALLOC = 0, RESPEC = 1, SUB = 2;

    /** What to do with a buffer: new storage of the class, the same size again (orphan), or just write. */
    static int decide(boolean known, boolean idChanged, long capacity, long n, long cls, int mode) {
        if (!known || idChanged || capacity < n || (mode == ORPHAN && capacity != cls)) return ALLOC;
        return mode == ORPHAN ? RESPEC : SUB;
    }

    /** The lag guard (VRAM Steady 3.4): upload time summed per window of at least 1 s; over 250 ms/s for 3 windows in a row trips it. */
    static final class Guard3 {
        private long windowStart, cost;
        private int over, n;
        /** The cost per second of the window that closed last, in ns. */
        double lastPerSec;
        /** The mean cost of one upload in it, in ns. */
        double lastEach;

        boolean add(long ns, long nowNs) {
            cost += ns;
            n++;
            long dt = nowNs - windowStart;
            if (dt < 1_000_000_000L) return false;
            lastPerSec = cost * 1e9 / dt;
            lastEach = (double) cost / n;
            if (lastPerSec > 250e6) over++; else over = 0;
            windowStart = nowNs;
            cost = n = 0;
            return over >= 3;
        }
    }

    static Guard3 lag = new Guard3();

    /** Batches the game's own upload is timed for after the lag guard tripped. */
    static final int TRIAL = 500;
    /** Batches left of the trial; -1: none so far, 0: decided. */
    private static int trial = -1;
    private static long trialNs;
    private static double ours;

    /** The two GL calls of an upload; tests swap them. */
    interface Uploader {
        void alloc(int type, long bytes, int usage);
        void sub(int type, ByteBuffer data);
        /** The game's own upload. */
        void stock(int type, ByteBuffer data, int usage);
    }

    private static final Uploader LWJGL = new Uploader() {
        public void alloc(int type, long bytes, int usage) { org.lwjgl.opengl.GL15.glBufferData(type, bytes, usage); }
        public void sub(int type, ByteBuffer data) { org.lwjgl.opengl.GL15.glBufferSubData(type, 0L, data); }
        public void stock(int type, ByteBuffer data, int usage) { org.lwjgl.opengl.GL15.glBufferData(type, data, usage); }
    };
    static Uploader gl = LWJGL;

    /** Per buffer object: [capacity, id it was made for]. */
    private static final WeakHashMap<Object, long[]> state = new WeakHashMap<>();   // the game's VBO has no equals(): identity, and a destroyed one is dropped (C-350)
    // 128-slot weak front cache (low collision rate, zero expungeStaleEntries on hit, GC-safe for destroyed VBOs).
    @SuppressWarnings("unchecked")
    private static final java.lang.ref.WeakReference<Object>[] fcKey = new java.lang.ref.WeakReference[128];
    private static final long[][] fcVal = new long[128][];

    private static void clearFrontCache() {
        java.util.Arrays.fill(fcKey, null);
        java.util.Arrays.fill(fcVal, null);
    }

    static long uploads, bytes, reallocs, passed;

    /** Static-final VarHandles so C2 compiles field reads to single mov instructions (no VarHandleGuards). */
    private static final class F {
        static final VarHandle TYPE, USAGE, ID;
        static final boolean OK;
        static {
            Class<?> c = zombie.core.VBO.GLVertexBufferObject.class;
            TYPE = Game.field(c, "type", int.class);
            USAGE = Game.field(c, "usage", int.class);
            ID = Game.field(c, "id", int.class);
            OK = TYPE != null && USAGE != null && ID != null;
            if (!OK) Log.say("vboSizeClasses off: cannot reach GLVertexBufferObject fields");
        }
    }

    /** True when the batch was uploaded here (the game's bufferData is skipped); false leaves it to the game. */
    static boolean upload(Object vbo, ByteBuffer data) {
        int m = mode;
        if (m == OFF) return false;
        if (!(zombie.core.VBO.GLVertexBufferObject.funcs instanceof zombie.core.VBO.GLBufferObject15) || data == null || data.remaining() <= 0) {
            passed++;
            return false;
        }
        if (!F.OK) { mode = OFF; guard.on = false; return false; }
        int id = (int) F.ID.get(vbo);
        long n = data.remaining();
        int slot = (System.identityHashCode(vbo) * 0x9E3779B9) >>> 25;
        var ref = fcKey[slot];
        long[] st = (ref != null && ref.refersTo(vbo)) ? fcVal[slot] : null;
        if (st == null) {
            st = state.get(vbo);
            if (st != null) { fcKey[slot] = new java.lang.ref.WeakReference<>(vbo); fcVal[slot] = st; }
        }
        // Fast path for SUBDATA hits: skips sizeClass(), F.USAGE.get(), and decide() branch tree.
        if (m == SUBDATA && trial <= 0 && st != null && st[1] == id && st[0] >= n) {
            if (!GlBuffers.own(id, GlBuffers.SUBDATA)) { passed++; return false; }
            int type = (int) F.TYPE.get(vbo);
            long t0 = System.nanoTime();
            gl.sub(type, data);
            uploads++;
            bytes += n;
            long now = System.nanoTime();
            if (lag.add(now - t0, now) && trial < 0) tryStock(lag.lastEach);
            return true;
        }
        long cls = sizeClass(n, minBytes);
        int d = decide(st != null, st != null && st[1] != id, st == null ? 0 : st[0], n, cls, m);
        if (!GlBuffers.own(id, GlBuffers.SUBDATA) || d != SUB && !GlBuffers.respec(id)) { passed++; return false; }   // another feature owns this buffer
        int type = (int) F.TYPE.get(vbo);
        long t0 = System.nanoTime();
        if (trial > 0) {
            gl.stock(type, data, (int) F.USAGE.get(vbo));
            if (st != null) st[0] = 0;   // storage of exactly this batch now: the next write of ours makes new storage
            trialNs += System.nanoTime() - t0;
            if (--trial == 0) settle((double) trialNs / TRIAL);
            return true;
        }
        if (d == ALLOC) {
            gl.alloc(type, cls, (int) F.USAGE.get(vbo));
            if (st == null) { st = new long[2]; state.put(vbo, st); fcKey[slot] = new java.lang.ref.WeakReference<>(vbo); fcVal[slot] = st; }
            st[0] = cls;
            st[1] = id;
            reallocs++;
        } else if (d == RESPEC) {
            gl.alloc(type, st[0], (int) F.USAGE.get(vbo));
        }
        gl.sub(type, data);
        uploads++;
        bytes += n;
        long now = System.nanoTime();
        if (lag.add(now - t0, now) && trial < 0) tryStock(lag.lastEach);
        return true;
    }

    /** The next batches go the game's way, to compare them with our ns a batch. */
    static void tryStock(double each) { trial = TRIAL; trialNs = 0; ours = each; }

    /** The end of the trial: the game's upload took this many ns a batch. */
    private static void settle(double stock) {
        boolean back = stock < 0.9 * ours;
        if (back) { mode = OFF; guard.on = false; }
        Log.say("vboSizeClasses: uploads took " + Math.round(lag.lastPerSec / 1e6) + " ms per second here, " + Math.round(ours / 1e3) + " us each, the game's "
            + Math.round(stock / 1e3) + " us: " + (back ? "back to the game's upload for this session" : "kept"));
    }

    /** Back to stock: mode off, guard off, no remembered buffers, counters 0, the real GL calls. */
    static void resetForTest() {
        mode = OFF;
        minBytes = 65_536L;
        guard.on = false;
        lag = new Guard3();
        trial = -1;
        state.clear();
        clearFrontCache();
        uploads = bytes = reallocs = passed = 0;
        gl = LWJGL;
    }
}
