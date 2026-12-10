package pzbutter;

/**
 * bakeBudgetGpu: the GPU's time for a frame, from two timestamp queries (render frame start, just before the swap). A ring of four
 * query pairs; frame k's pair is read at frame k+3 and only when the driver says both results are available, otherwise that sample is
 * skipped. Nothing here waits for the GPU. {@link #lastGpuMs} is -1 until the first sample. Render thread only (lastGpuMs is volatile for
 * the game thread's bake planning).
 */
final class GpuTimer {
    private GpuTimer() {}

    static final Guard guard = new Guard("bakeBudgetGpu");

    /** True when the bake budget itself reads lastGpuMs (bakeBudgetGpu + bakeBudgetAdaptive). */
    static volatile boolean bakeMode = false;

    /** The last complete sample in ms, -1 before the first. */
    static volatile double lastGpuMs = -1;

    /** True when the bake budget also reads the render thread's time (bakeScheduler + bakeBudgetAdaptive). */
    static volatile boolean renderMode = false;
    /** Acquire-to-swap of the last drawn frame in ms, -1 before the first. */
    static volatile double lastRenderMs = -1;
    private static long acquireNs;   // render thread

    static void renderBegin(long now) { acquireNs = now; }

    static void renderEnd(long now) {
        if (acquireNs == 0) return;                      // a swap with no new frame (loading screen) keeps the last sample
        lastRenderMs = (now - acquireNs) / 1e6;
        acquireNs = 0;
    }

    static final int RING = 4, LAG = 3;

    /** bakeBudgetPriced: a frame's bakes are timed, from the first one's start to the last one's end. */
    static volatile boolean priced;
    /** The GPU time of the last read frame that baked, -1 before the first. */
    static volatile double lastBakeGpuMs = -1;
    private static int[] bakeIds;                              // 2 per slot
    private static final boolean[] bakeBegun = new boolean[RING], bakeEnded = new boolean[RING];

    /** Render thread, before a chunk bake: the frame's first one stamps the start. */
    static void bakeBegin() {
        if (!priced || !inFrame || ids == null) return;
        if (bakeIds == null) bakeIds = q.gen(RING * 2);
        int s = slot(frameNo);
        if (!bakeBegun[s]) { q.stamp(bakeIds[2 * s]); bakeBegun[s] = true; }
    }

    /** Render thread, after a chunk bake: moves the frame's bake end (and telemetry's AFTER_BAKE mark) behind it. */
    static void bakeEnd() {
        mark(AFTER_BAKE);
        if (!priced || !inFrame || bakeIds == null) return;
        int s = slot(frameNo);
        if (bakeBegun[s]) { q.stamp(bakeIds[2 * s + 1]); bakeEnded[s] = true; }
    }

    private static void readBake(int s) {
        if (!bakeBegun[s] || !bakeEnded[s] || !q.available(bakeIds[2 * s]) || !q.available(bakeIds[2 * s + 1])) return;
        long b = q.value(bakeIds[2 * s]), e = q.value(bakeIds[2 * s + 1]);
        if (e <= b) return;
        lastBakeGpuMs = (e - b) / 1e6;
        BakePrice.gpuSample(lastBakeGpuMs);
    }

    /** GL timestamp queries; the game uses LWJGL, tests a fake. */
    interface Queries {
        boolean capable();
        void stamp(int id);
        boolean available(int id);
        long value(int id);
        int[] gen(int n);
    }

    static final class LwjglQueries implements Queries {
        public boolean capable() {
            org.lwjgl.opengl.GLCapabilities c = org.lwjgl.opengl.GL.getCapabilities();
            return c.OpenGL33 || c.GL_ARB_timer_query;
        }
        public void stamp(int id) { org.lwjgl.opengl.GL33.glQueryCounter(id, 0x8E28); }
        public boolean available(int id) { return org.lwjgl.opengl.GL15.glGetQueryObjecti(id, 0x8867) != 0; }
        public long value(int id) { return org.lwjgl.opengl.GL33.glGetQueryObjectui64(id, 0x8866); }
        public int[] gen(int n) {
            java.nio.IntBuffer b = java.nio.ByteBuffer.allocateDirect(n * 4).order(java.nio.ByteOrder.nativeOrder()).asIntBuffer();
            org.lwjgl.opengl.GL15.glGenQueries(b);
            int[] a = new int[n];
            b.get(a);
            return a;
        }
    }

    static Queries q = new LwjglQueries();

    // ---- level full: two more marks between the existing pair (OWN 2.3); the pair itself stays exactly as bakeBudgetGpu uses it ----
    static final int TOP = 0, AFTER_BAKE = 1, BEFORE_UI = 2, BEFORE_SWAP = 3;
    /** Set by Telemetry at level full, before the first frame: the middle marks are generated and stamped only then. */
    static volatile boolean segmentsOn;
    private static final boolean[][] midStamped = new boolean[RING][2];
    private static final double[] segMs = {Double.NaN, Double.NaN, Double.NaN};
    private static volatile double spanMs = Double.NaN;
    private static long unavailable;

    /** The three segment times (TOP-AFTER_BAKE, AFTER_BAKE-BEFORE_UI, BEFORE_UI-BEFORE_SWAP) of the last frame read; NaN where a mark was not stamped. */
    static double[] lastSegmentsMs() { return segMs.clone(); }

    static double lastSpanMs() { return spanMs; }

    /** Frames whose results the driver had not finished when they were due. */
    static long unavailable() { return unavailable; }

    /** Render thread. Stamps AFTER_BAKE or BEFORE_UI for the frame in flight; TOP and BEFORE_SWAP are the frameBegin/frameEnd pair. */
    static void mark(int which) {
        if (!segmentsOn || !inFrame || ids == null || ids.length < RING * 4 || which != AFTER_BAKE && which != BEFORE_UI) return;
        int s = slot(frameNo), k = which == AFTER_BAKE ? 0 : 1;
        q.stamp(ids[RING * 2 + 2 * s + k]);
        midStamped[s][k] = true;
    }

    private static void readSegments(int s) {
        long top = q.value(ids[2 * s]), swap = q.value(ids[2 * s + 1]);
        long a = Long.MIN_VALUE, u = Long.MIN_VALUE;
        if (ids.length >= RING * 4) {
            if (midStamped[s][0] && q.available(ids[RING * 2 + 2 * s])) a = q.value(ids[RING * 2 + 2 * s]);
            if (midStamped[s][1] && q.available(ids[RING * 2 + 2 * s + 1])) u = q.value(ids[RING * 2 + 2 * s + 1]);
        }
        boolean ha = a != Long.MIN_VALUE, hu = u != Long.MIN_VALUE;
        segMs[0] = ha ? (a - top) / 1e6 : Double.NaN;
        segMs[1] = ha && hu ? (u - a) / 1e6 : Double.NaN;
        segMs[2] = hu ? (swap - u) / 1e6 : (ha ? (swap - a) / 1e6 : Double.NaN);
        spanMs = (swap - top) / 1e6;
    }

    private static int[] ids;                                  // 2 per slot: begin, end
    private static final long[] slotFrame = {-1, -1, -1, -1};  // the frame whose stamps a slot holds
    private static final boolean[] begun = new boolean[RING], ended = new boolean[RING];
    private static long frameNo;
    private static boolean inFrame;

    /** Samples read, and samples skipped because the driver had not finished them (or the pair was incomplete). */
    static long samples, skipped;
    /** The last 128 GPU frame times in ms (render thread writes, gpuPstateCtx reads without a lock: a torn read costs one sample). */
    static final float[] ring = new float[128];
    /** Sum of the samples in ms (gpuStats prints the minute's mean). */
    static double sumMs;

    /** WS-2: long-term GPU frame time over target; consumed by PZButter_WindSway for tree-detail auto-tuning. */
    static final class OverTargetState {
        public volatile double lastGpuMs = -1;
        public volatile boolean overTarget;
    }

    static final OverTargetState OVER = new OverTargetState();
    static boolean overTargetOn;
    private static final long OVER_TARGET_MS = 16;
    private static final long OVER_NANOS = 5_000_000_000L;
    private static final long RESTORE_NANOS = 10_000_000_000L;
    private static long overSince = -1, underSince = -1;

    static void tickOverTarget() {
        if (!overTargetOn) return;
        double sample = lastGpuMs;
        OVER.lastGpuMs = sample;
        if (sample < 0) return;
        long now = System.nanoTime();
        if (sample > OVER_TARGET_MS) {
            if (overSince < 0) overSince = now;
            underSince = -1;
            if (now - overSince >= OVER_NANOS) OVER.overTarget = true;
            return;
        }
        if (underSince < 0) underSince = now;
        overSince = -1;
        if (now - underSince >= RESTORE_NANOS) OVER.overTarget = false;
    }

    static void init() {
        bakeMode = Settings.flag("bakeBudgetGpu") && Settings.flag("bakeBudgetAdaptive");
        priced = Settings.flag("bakeScheduler") && Settings.flag("bakeBudgetPriced");
        overTargetOn = Settings.enabled && Settings.flag("windSwayAutoTreeDetail");
        overSince = underSince = -1;
        OVER.lastGpuMs = -1;
        OVER.overTarget = false;
        GpuFeed.on = Settings.flag("gpuPstateCtx") && Settings.flag("gpuPstateFeed");
        GpuFeed.reset();
        guard.on = bakeMode || priced || overTargetOn || Settings.flag("gpuPstate") || Settings.flag("gpuPstateCtx") || (Settings.flag("reflexBoost") && Settings.flag("reflexBoostAdaptive"));
        ids = null;
        bakeIds = null;
        frameNo = 0;
        inFrame = false;
        lastGpuMs = -1;
        java.util.Arrays.fill(slotFrame, -1);
        java.util.Arrays.fill(begun, false);
        java.util.Arrays.fill(ended, false);
        if (guard.on) {
            String why = bakeMode ? (Settings.flag("gpuPstate") ? "bakeBudgetGpu and gpuPstate" : "bakeBudgetGpu")
                : priced ? "bakeBudgetPriced"
                : (Settings.flag("gpuPstate") || Settings.flag("gpuPstateCtx")) ? "gpuPstate"
                : overTargetOn ? "windSwayAutoTreeDetail" : "reflexBoost";
            Log.say("" + why + " on: GPU frame time from timestamp queries");
        }
    }

    static int slot(long frame) { return (int) (frame & 3); }

    /** The frame whose pair is read at {@code frame}; below 0 there is nothing to read yet. */
    static long readable(long frame) { return frame - LAG; }

    /** Render frame start: reads the pair of the frame three back when it is ready, then stamps this frame's begin. */
    static void frameBegin() {
        if (inFrame) { inFrame = false; frameNo++; }          // a frame whose end never came (its pair stays incomplete and is skipped)
        if (ids == null) {
            if (!q.capable()) {
                guard.on = false;
                Log.say("gpu timer (bakeBudgetGpu, gpuPstate, telemetry): this driver has no timestamp queries (OpenGL 3.3 or GL_ARB_timer_query), key off");
                return;
            }
            ids = q.gen(segmentsOn ? RING * 4 : RING * 2);
        }
        long old = readable(frameNo);
        if (old >= 0) {
            int s = slot(old);
            if (slotFrame[s] == old && bakeIds != null) readBake(s);
            if (slotFrame[s] == old && begun[s] && ended[s]) {
                if (q.available(ids[2 * s]) && q.available(ids[2 * s + 1])) {
                    long b = q.value(ids[2 * s]), e = q.value(ids[2 * s + 1]);
                    if (e >= b) { double ms = (e - b) / 1e6; lastGpuMs = ms; sumMs += ms; ring[(int) (samples & (ring.length - 1))] = (float) ms; samples++; if (GpuFeed.on) GpuFeed.sample(old, ms); if (segmentsOn) readSegments(s); }
                    else skipped++;
                } else { skipped++; unavailable++; }
            } else skipped++;
            begun[s] = false;
            bakeBegun[s] = bakeEnded[s] = false;
            midStamped[s][0] = midStamped[s][1] = false;
            ended[s] = false;
        }
        int s = slot(frameNo);
        q.stamp(ids[2 * s]);
        slotFrame[s] = frameNo;
        begun[s] = true;
        ended[s] = false;
        inFrame = true;
    }

    /** Just before the swap: stamps the end of the frame begun by frameBegin; the next frame starts. */
    static void frameEnd() {
        if (!inFrame) return;
        int s = slot(frameNo);
        q.stamp(ids[2 * s + 1]);
        if (GpuFeed.on) GpuFeed.frameEnd(frameNo);
        ended[s] = true;
        inFrame = false;
        frameNo++;
    }

    /**
     * The load the bake budget reacts to: the largest of the game thread's step, the render thread's acquire-to-swap
     * (renderMode) and the GPU's frame time (bakeMode). The three overlap in time, so they are not added.
     */
    static double loadMs(double stepMs) {
        double ms = stepMs;
        if (renderMode) ms = Math.max(ms, lastRenderMs);
        if (bakeMode && guard.on) ms = Math.max(ms, lastGpuMs);
        return ms;
    }

    static void resetForTest() {
        resetForTestKeepQueries();
        q = new LwjglQueries();
    }

    static void resetForTestKeepQueries() {
        guard.on = false;
        bakeMode = false;
        priced = false;
        bakeIds = null;
        lastBakeGpuMs = -1;
        java.util.Arrays.fill(bakeBegun, false);
        java.util.Arrays.fill(bakeEnded, false);
        renderMode = false;
        lastRenderMs = -1;
        acquireNs = 0;
        ids = null;
        frameNo = 0;
        inFrame = false;
        lastGpuMs = -1;
        samples = skipped = unavailable = 0;
        segmentsOn = false;
        spanMs = Double.NaN;
        java.util.Arrays.fill(segMs, Double.NaN);
        for (boolean[] m : midStamped) m[0] = m[1] = false;
        sumMs = 0;
        java.util.Arrays.fill(slotFrame, -1);
        java.util.Arrays.fill(begun, false);
        java.util.Arrays.fill(ended, false);
    }
}
