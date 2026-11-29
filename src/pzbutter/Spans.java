package pzbutter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * Frame-local time spans. The main thread packs up to 256 spans per frame into one {@code long[]} of
 * stride-3 triples; each producer thread owns a 1024-slot ring drained by the main thread.
 */
public final class Spans {
    public static final Guard guard = new Guard("spikeSpans");

    public static final int GC = 0, CHUNK = 1, LIGHTING = 2, SHADER = 3, TEXTURE = 4, GL_UPLOAD = 5, MODEL = 6,
            LUA = 7, UI = 8, CONTEXT = 9, ENTITY = 10, PATHFIND = 11, CONTAINER = 12, SAVE = 13, N = 14;
    public static final String[] NAMES = {"gc", "chunk-finish", "lighting", "shader", "texture", "gl-upload", "model",
            "lua", "ui", "context", "entity", "pathfind", "container", "save"};

    private static final int FRAME_CAP = 256;
    private static final int RING_CAP = 1024;
    private static final int RING_MASK = RING_CAP - 1;

    // main thread: (category, start, end) triples, stride 3
    private static final long[] frame = new long[FRAME_CAP * 3];
    private static int count;
    private static int overflow;
    private static final long[] overflowNs = new long[N];
    private static final int[] overflowCounts = new int[N];
    private static final String[] labels = new String[N];

    private static final AtomicLong dropped = new AtomicLong();

    private static final CopyOnWriteArrayList<Ring> rings = new CopyOnWriteArrayList<>();
    private static final ThreadLocal<Ring> mine = ThreadLocal.withInitial(() -> {
        Ring r = new Ring();
        rings.add(r);
        return r;
    });

    private Spans() {}

    static void init() { guard.arm(); }

    public static void add(int category, long startNs, long endNs) {
        if (!guard.on || category < 0 || category >= N) return;   // called from hooks: never throws
        int i = count;
        if (i < FRAME_CAP) {
            int b = i * 3;
            frame[b] = category;
            frame[b + 1] = startNs;
            frame[b + 2] = endNs;
            count = i + 1;
        } else {
            overflow++;
            overflowCounts[category]++;
            overflowNs[category] += endNs - startNs;
        }
    }

    public static void addOff(int category, long startNs, long endNs) {
        if (!guard.on || category < 0 || category >= N) return;
        Ring r = mine.get();
        long claim = r.claim;
        int i = (int) (claim & RING_MASK);
        if (r.pub.get(i) != 0L) {   // previous lap not drained yet
            dropped.incrementAndGet();
            return;
        }
        r.claim = claim + 1;        // only after the slot is free: advancing first leaves a hole the drainer stops at
        r.cat[i] = category;
        r.start[i] = startNs;
        r.end[i] = endNs;
        r.pub.set(i, 1L);
    }

    public static void label(int category, String label) {
        if (guard.on && category >= 0 && category < labels.length) labels[category] = label;
    }

    static String labelOf(int category) { return labels[category]; }

    /** Render thread: a render frame that uploaded more than 4 MiB. */
    public static void upload(long bytes, long startNs, long endNs) {
        if (guard.on && bytes > 4L * 1024 * 1024) addOff(GL_UPLOAD, startNs, endNs);
    }

    /** Main thread: walks each producer ring from its drain cursor until the first unpublished slot. */
    static List<Span> drainOff() {
        if (!guard.on) return List.of();
        ArrayList<Span> out = null;
        for (Ring r : rings) {
            int h = r.head;
            for (;;) {
                int i = h & RING_MASK;
                if (r.pub.get(i) == 0L) break;
                if (out == null) out = new ArrayList<>();
                out.add(new Span(r.cat[i], r.start[i], r.end[i]));
                r.pub.set(i, 0L);
                h++;
            }
            r.head = h;
        }
        return out == null ? List.of() : out;
    }

    static void resetFrame() {
        count = 0;
        overflow = 0;
        Arrays.fill(overflowNs, 0L);
        Arrays.fill(overflowCounts, 0);
        Arrays.fill(labels, null);
    }

    static FrameView frameView() {
        int n = count;
        int[] cats = new int[n];
        long[] starts = new long[n];
        long[] ends = new long[n];
        for (int i = 0; i < n; i++) {
            int b = i * 3;
            cats[i] = (int) frame[b];
            starts[i] = frame[b + 1];
            ends[i] = frame[b + 2];
        }
        return new FrameView(n, cats, starts, ends, overflow, overflowNs.clone(), overflowCounts.clone(),
                dropped.get(), labels.clone());
    }

    static long droppedForTest() { return dropped.get(); }

    static void resetForTest() {
        resetFrame();
        dropped.set(0L);
        for (Ring r : rings) {
            for (int i = 0; i < RING_CAP; i++) r.pub.set(i, 0L);
            r.claim = 0L;
            r.head = 0;
        }
    }

    /** One producer thread's ring: {@code claim} owner-written, {@code head} drainer-written, flag per slot. */
    private static final class Ring {
        final int[] cat = new int[RING_CAP];
        final long[] start = new long[RING_CAP];
        final long[] end = new long[RING_CAP];
        final AtomicLongArray pub = new AtomicLongArray(RING_CAP);
        long claim;
        int head;
    }

    record Span(int category, long startNs, long endNs) {}

    record FrameView(int count, int[] categories, long[] starts, long[] ends, int overflow,
                     long[] overflowNs, int[] overflowCounts, long dropped, String[] labels) {}
}
