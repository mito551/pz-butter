package pzbutter;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/** Named time spans: 256 per frame on the main thread, plus a lock-free 1024 ring for other threads. */
final class Spans {
    static final Guard guard = new Guard("spikeSpans");

    static final int GC = 0, CHUNK = 1, LIGHTING = 2, SHADER = 3, TEXTURE = 4, GL_UPLOAD = 5, MODEL = 6,
            LUA = 7, UI = 8, CONTEXT = 9, ENTITY = 10, PATHFIND = 11, CONTAINER = 12, SAVE = 13, N = 14;
    static final String[] NAMES = {"gc", "chunk-finish", "lighting", "shader", "texture", "gl-upload", "model",
            "lua", "ui", "context", "entity", "pathfind", "container", "save"};

    private static final int MAX = 256;
    private static final int RING = 1024, RMASK = RING - 1;

    // packed triples: category, startNs, endNs
    private static final long[] main = new long[MAX * 3];
    private static int count;
    private static final long[] overflowNs = new long[N];
    private static final int[] overflowCounts = new int[N];
    private static int overflow;
    private static final String[] labels = new String[N];

    // ring: seq == index means free, index + 1 means published, index + RING means drained
    private static final long[] seq = new long[RING];
    private static final int[] ringCategory = new int[RING];
    private static final long[] ringStart = new long[RING];
    private static final long[] ringEnd = new long[RING];
    private static final AtomicLong claim = new AtomicLong();
    private static final AtomicLong dropped = new AtomicLong();
    private static long drainPos;
    private static final VarHandle SEQ = MethodHandles.arrayElementVarHandle(long[].class);

    private Spans() {}

    static void init() { resetForTest(); }

    static long begin() {
        return guard.on ? System.nanoTime() : 0L;
    }

    static void add(int category, long startNs, long endNs) {
        if (!guard.on) return;
        try {
            addMain(category, startNs, endNs);
        } catch (Throwable ignored) { }
    }

    private static void addMain(int category, long startNs, long endNs) {
        if (category < 0 || category >= N) return;
        int c = count;
        if (c < MAX) {
            int at = c * 3;
            main[at] = category;
            main[at + 1] = startNs;
            main[at + 2] = endNs;
            count = c + 1;
        } else {
            overflowNs[category] += endNs - startNs;
            overflowCounts[category]++;
            overflow++;
        }
    }

    static void addOff(int category, long startNs, long endNs) {
        if (!guard.on) return;
        try {
            if (category < 0 || category >= N) return;
            long i;
            int slot;
            while (true) {
                i = claim.get();
                slot = (int) i & RMASK;
                if ((long) SEQ.getAcquire(seq, slot) != i) {   // slot still holds the previous lap
                    dropped.incrementAndGet();
                    return;
                }
                if (claim.compareAndSet(i, i + 1)) break;
            }
            ringCategory[slot] = category;
            ringStart[slot] = startNs;
            ringEnd[slot] = endNs;
            SEQ.setRelease(seq, slot, i + 1);
        } catch (Throwable ignored) { }
    }

    static void label(int category, String label) {
        if (!guard.on) return;
        if (category < 0 || category >= N) return;
        labels[category] = label;
    }

    static List<Span> drainOff() {
        if (!guard.on) return List.of();
        long end = claim.get();
        long pos = drainPos;
        ArrayList<Span> out = null;
        long hole = -1L;
        for (long i = pos; i < end; i++) {
            int slot = (int) i & RMASK;
            long s = (long) SEQ.getAcquire(seq, slot);
            if (s == i + 1) {
                if (out == null) out = new ArrayList<>();
                out.add(new Span(ringCategory[slot], ringStart[slot], ringEnd[slot]));
                SEQ.setRelease(seq, slot, i + RING);
            } else if (s == i && hole < 0) {
                hole = i;   // claimed, not yet published: skip it, come back next drain
            }
        }
        drainPos = hole >= 0 ? hole : end;
        return out == null ? List.of() : out;
    }

    static void resetFrame() {
        count = 0;
        overflow = 0;
        Arrays.fill(overflowNs, 0L);
        Arrays.fill(overflowCounts, 0);
        Arrays.fill(labels, null);
    }

    static String labelOf(int category) {
        return category < 0 || category >= N ? null : labels[category];
    }

    static FrameView frameView() {
        int n = count;
        int[] categories = new int[n];
        long[] starts = new long[n];
        long[] ends = new long[n];
        for (int i = 0; i < n; i++) {
            int at = i * 3;
            categories[i] = (int) main[at];
            starts[i] = main[at + 1];
            ends[i] = main[at + 2];
        }
        return new FrameView(n, categories, starts, ends, overflow, overflowNs.clone(),
                overflowCounts.clone(), dropped.get(), labels.clone());
    }

    static long droppedForTest() {
        return dropped.get();
    }

    static void resetForTest() {
        count = 0;
        overflow = 0;
        Arrays.fill(overflowNs, 0L);
        Arrays.fill(overflowCounts, 0);
        Arrays.fill(labels, null);
        Arrays.fill(main, 0L);
        claim.set(0L);
        drainPos = 0L;
        dropped.set(0L);
        for (int i = 0; i < RING; i++) seq[i] = i;
    }

    record Span(int category, long startNs, long endNs) {}
    record FrameView(int count, int[] categories, long[] starts, long[] ends, int overflow,
                     long[] overflowNs, int[] overflowCounts, long dropped, String[] labels) {}
}
