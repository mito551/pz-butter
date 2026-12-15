package pzbutter;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

/**
 * Per-frame GL call counters (OWN 2.4). Advice bumps {@link #C} directly; the render thread publishes the frame's deltas
 * and the running totals at swap. Increments are not atomic by design (OWN rule 4): the GL context has one owner at a time
 * and a rare lost increment on a hand-off is accepted.
 */
public final class GlCounts {
    public static final Guard guard = new Guard("glCounters");

    public static final int DRAW_ARRAYS = 0;
    public static final int DRAW_ELEMENTS = 1;
    public static final int DRAW_OTHER = 2;
    public static final int VERTICES = 3;
    public static final int PROGRAM = 4;
    public static final int TEX_BIND_0 = 5;
    public static final int TEX_BIND_1 = 6;
    public static final int TEX_BIND_2 = 7;
    public static final int TEX_BIND_3 = 8;
    public static final int TEX_BIND_4 = 9;
    public static final int TEX_BIND_5 = 10;
    public static final int TEX_BIND_6 = 11;
    public static final int TEX_BIND_7 = 12;
    public static final int TEX_BIND_HIGH = 13;
    public static final int ACTIVE_TEXTURE = 14;
    public static final int BUFFER_BIND = 15;
    public static final int UNIFORM_CALLS = 16;
    public static final int UNIFORM_FLOATS = 17;
    public static final int BUFDATA_CALLS = 18;
    public static final int BUFDATA_BYTES = 19;
    public static final int SUBDATA_CALLS = 20;
    public static final int SUBDATA_BYTES = 21;
    public static final int MAP_CALLS = 22;
    public static final int MAP_BYTES = 23;
    public static final int FBO_BIND = 24;
    public static final int VIEWPORT = 25;
    public static final int SCISSOR = 26;
    public static final int STATE_HIT = 27;
    public static final int STATE_MISS = 28;
    public static final int RESPEC_IMMUTABLE = 29;
    public static final int N = 30;

    static final String[] NAMES = {"drawArrays", "drawElements", "drawOther", "vertices", "program", "texBind0", "texBind1", "texBind2", "texBind3", "texBind4", "texBind5", "texBind6", "texBind7", "texBindHigh", "activeTexture", "bufferBind", "uniformCalls", "uniformFloats", "bufdataCalls", "bufdataBytes", "subdataCalls", "subdataBytes", "mapCalls", "mapBytes", "fboBind", "viewport", "scissor", "stateHit", "stateMiss", "respecImmutable"};

    /** The live counters. */
    public static final long[] C = new long[N];

    /** One published pair: this frame's deltas and the running totals. Never mutated after publication. */
    private static final class Snap {
        final long[] last;
        final long[] total;

        Snap(long[] last, long[] total) {
            this.last = last;
            this.total = total;
        }
    }

    private static final long[] PREV = new long[N];
    private static Snap pub = new Snap(new long[N], new long[N]);
    private static final VarHandle PUB;

    static {
        try {
            PUB = MethodHandles.lookup().findStaticVarHandle(GlCounts.class, "pub", Snap.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private GlCounts() {}

    static void init() {
        guard.arm();
        GlShadow.uniforms = guard.on;
        if (Settings.flag("gpuPstateCtx") && Settings.flag("gpuPstateFeed")) guard.on = true;   // gpuPstateFeed reads the counts
        if (Settings.flag("fogPass") || Settings.flag("rainTilesInstanced")) guard.on = true;   // their readbacks come from the shadow (Plan 39 C7)
        GlShadow.check = Settings.flag("devGlStateCheck");
    }

    /** Render thread, at swap end: publishes the deltas since the last swap and the totals. One 2 x N long allocation per frame. */
    static void swap() {
        long[] cur = C;
        long[] tot = new long[N];
        long[] last = new long[N];
        System.arraycopy(cur, 0, tot, 0, N);
        long[] prev = PREV;
        for (int i = 0; i < N; i++) last[i] = cur[i] - prev[i];
        System.arraycopy(cur, 0, prev, 0, N);
        PUB.setRelease(new Snap(last, tot));
    }

    /** The most recently published per-frame deltas; the caller must not write to it. */
    static long[] last() { return ((Snap) PUB.getAcquire()).last; }

    /** Running totals since start, published at the same moment as {@link #last()}. */
    static long[] total() { return ((Snap) PUB.getAcquire()).total; }
}
