package pzbutter;

/**
 * Per-frame GL call counters (OWN 2.4). Advice bumps {@link #C} directly; the render thread publishes the frame's deltas
 * and the running totals at swap. Increments are not atomic by design (OWN rule 4): the GL context has one owner at a time
 * and a rare lost increment on a hand-off is accepted.
 */
final class GlCounts {
    static final Guard guard = new Guard("glCounters");

    static final int DRAW_ARRAYS = 0;
    static final int DRAW_ELEMENTS = 1;
    static final int DRAW_OTHER = 2;
    static final int VERTICES = 3;
    static final int PROGRAM = 4;
    static final int TEX_BIND_0 = 5;
    static final int TEX_BIND_1 = 6;
    static final int TEX_BIND_2 = 7;
    static final int TEX_BIND_3 = 8;
    static final int TEX_BIND_4 = 9;
    static final int TEX_BIND_5 = 10;
    static final int TEX_BIND_6 = 11;
    static final int TEX_BIND_7 = 12;
    static final int TEX_BIND_HIGH = 13;
    static final int ACTIVE_TEXTURE = 14;
    static final int BUFFER_BIND = 15;
    static final int UNIFORM_CALLS = 16;
    static final int UNIFORM_FLOATS = 17;
    static final int BUFDATA_CALLS = 18;
    static final int BUFDATA_BYTES = 19;
    static final int SUBDATA_CALLS = 20;
    static final int SUBDATA_BYTES = 21;
    static final int MAP_CALLS = 22;
    static final int MAP_BYTES = 23;
    static final int FBO_BIND = 24;
    static final int VIEWPORT = 25;
    static final int SCISSOR = 26;
    static final int STATE_HIT = 27;
    static final int STATE_MISS = 28;
    static final int RESPEC_IMMUTABLE = 29;
    static final int N = 30;

    static final String[] NAMES = {"drawArrays", "drawElements", "drawOther", "vertices", "program", "texBind0", "texBind1", "texBind2", "texBind3", "texBind4", "texBind5", "texBind6", "texBind7", "texBindHigh", "activeTexture", "bufferBind", "uniformCalls", "uniformFloats", "bufdataCalls", "bufdataBytes", "subdataCalls", "subdataBytes", "mapCalls", "mapBytes", "fboBind", "viewport", "scissor", "stateHit", "stateMiss", "respecImmutable"};

    /** The live counters. */
    static final long[] C = new long[N];

    /** One publication: the frame's deltas and the totals at the same moment. Never written after it is published. */
    private record Snap(long[] last, long[] total) {}

    private static volatile Snap snap = new Snap(new long[N], new long[N]);
    private static final long[] prev = new long[N], now = new long[N];   // render thread only
    private static final long[] running = new long[N];

    private GlCounts() {}

    static void init() { guard.arm(); }

    /** Render thread, at swap end: publishes the deltas since the last swap and the totals. One 2 x N long allocation per frame. */
    static void swap() {
        System.arraycopy(C, 0, now, 0, N);
        long[] d = new long[N], t = new long[N];
        for (int i = 0; i < N; i++) {
            d[i] = now[i] - prev[i];
            running[i] += d[i];
            t[i] = running[i];
            prev[i] = now[i];
        }
        snap = new Snap(d, t);
    }

    /** The most recently published per-frame deltas; the caller must not write to it. */
    static long[] last() { return snap.last; }

    /** Running totals since start, published at the same moment as {@link #last()}. */
    static long[] total() { return snap.total; }
}
