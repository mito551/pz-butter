package pzbutter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * Named time spans for one frame. The main thread writes into per-frame arrays; other threads
 * publish into a fixed ring that the main thread drains. Nothing here allocates or locks while
 * the guard is off, and nothing throws: a full ring drops the span and counts it.
 */
final class Spans {
    static final Guard guard = new Guard("spikeSpans");

    static final int GC = 0;
    static final int CHUNK = 1;
    static final int LIGHTING = 2;
    static final int SHADER = 3;
    static final int TEXTURE = 4;
    static final int GL_UPLOAD = 5;
    static final int MODEL = 6;
    static final int LUA = 7;
    static final int UI = 8;
    static final int CONTEXT = 9;
    static final int ENTITY = 10;
    static final int PATHFIND = 11;
    static final int CONTAINER = 12;
    static final int SAVE = 13;
    static final int N = 14;

    static final String[] NAMES = {
        "gc", "chunk-finish", "lighting", "shader", "texture", "gl-upload", "model",
        "lua", "ui", "context", "entity", "pathfind", "container", "save"
    };

    private static final int FRAME_CAP = 256;
    private static final int RING_CAP = 1024;
    private static final int RING_MASK = RING_CAP - 1;

    private static int count;
    private static final int[] cat = new int[FRAME_CAP];
    private static final long[] start = new long[FRAME_CAP];
    private static final long[] end = new long[FRAME_CAP];
    private static int overflow;
    private static final long[] overflowNs = new long[N];
    private static final int[] overflowCount = new int[N];
    private static final String[] labels = new String[N];

    private static final AtomicLong claim = new AtomicLong();
    private static final AtomicLong consumed = new AtomicLong();
    private static final AtomicLongArray published = new AtomicLongArray(RING_CAP);
    private static final int[] ringCat = new int[RING_CAP];
    private static final long[] ringStart = new long[RING_CAP];
    private static final long[] ringEnd = new long[RING_CAP];
    private static final AtomicLong dropped = new AtomicLong();

    private Spans() {}

    static void init() {
        guard.arm();
    }

    /** Frame start, in ns, or 0 when spans are off, so a source hook costs one read. */
    static long begin() {
        return guard.on ? System.nanoTime() : 0L;
    }

    static void add(int category, long startNs, long endNs) {
        if (!guard.on) return;
        if (count < FRAME_CAP) {
            cat[count] = category;
            start[count] = startNs;
            end[count] = endNs;
            count++;
        } else {
            overflowNs[category] += endNs - startNs;
            overflowCount[category]++;
            overflow++;
        }
    }

    static void addOff(int category, long startNs, long endNs) {
        if (!guard.on) return;
        long seq;
        while (true) {
            seq = claim.get();
            if (seq - consumed.get() >= RING_CAP) {
                dropped.incrementAndGet();
                return;
            }
            if (claim.compareAndSet(seq, seq + 1)) break;
        }
        int slot = (int) seq & RING_MASK;
        ringCat[slot] = category;
        ringStart[slot] = startNs;
        ringEnd[slot] = endNs;
        published.set(slot, seq + 1);
    }

    /** Latest label for a category this frame (the Lua handler, the context class). */
    static void label(int category, String label) {
        if (guard.on) labels[category] = label;
    }

    /** Main thread. Spans that are not yet published stay for the next drain. */
    static List<Span> drainOff() {
        if (!guard.on) return List.of();
        ArrayList<Span> out = null;
        long seq = consumed.get();
        int slot = (int) seq & RING_MASK;
        while (published.get(slot) == seq + 1) {
            if (out == null) out = new ArrayList<>(16);
            out.add(new Span(ringCat[slot], ringStart[slot], ringEnd[slot]));
            published.set(slot, 0L);
            consumed.incrementAndGet();
            seq++;
            slot = (int) seq & RING_MASK;
        }
        return out == null ? List.of() : out;
    }

    /** Frame end, after attribution read the arrays. */
    static void resetFrame() {
        count = 0;
        overflow = 0;
        Arrays.fill(overflowNs, 0L);
        Arrays.fill(overflowCount, 0);
        Arrays.fill(labels, null);
    }

    static String labelOf(int category) {
        return labels[category];
    }

    static FrameView frameView() {
        return new FrameView(count, Arrays.copyOf(cat, count), Arrays.copyOf(start, count),
                Arrays.copyOf(end, count), overflow, Arrays.copyOf(overflowNs, N),
                Arrays.copyOf(overflowCount, N), dropped.get(), Arrays.copyOf(labels, N));
    }

    static long droppedForTest() {
        return dropped.get();
    }

    static void resetForTest() {
        resetFrame();
        claim.set(0L);
        consumed.set(0L);
        dropped.set(0L);
        for (int i = 0; i < RING_CAP; i++) published.set(i, 0L);
    }

    record Span(int category, long startNs, long endNs) {}

    record FrameView(int count, int[] categories, long[] starts, long[] ends, int overflow,
                     long[] overflowNs, int[] overflowCounts, long dropped, String[] labels) {}
}
