package pzbutter;

import java.util.ArrayList;
import java.util.List;

/**
 * luaBoundary: which Java methods Lua calls, and how often twice in a frame. One identity table of 4096 slots,
 * open addressed with at most 16 probes, everything past that in one "other" slot. Counted per call: one lookup,
 * two increments. Names are resolved only when the minute report runs.
 */
public final class LuaBoundary {
    static final Guard guard = new Guard("luaBoundary");

    static final int SLOTS = 4096, PROBE = 16, TOP = 10;

    private static final Object[] key = new Object[SLOTS];
    private static final long[] minuteCalls = new long[SLOTS];
    private static final long[] minuteRepeats = new long[SLOTS];
    private static final int[] frameCalls = new int[SLOTS];
    private static final int[] frameStamp = new int[SLOTS];
    private static final boolean[] inTop = new boolean[SLOTS];
    /** The Lua closure that called, not its formatted name: formatting here would allocate on a hot path. */
    private static final Object[] handler = new Object[SLOTS];

    private static final int[] touched = new int[SLOTS];
    private static int touchedCount;
    private static int frameNo = 1;

    private static long otherCalls, otherRepeats;
    private static long frameStampOverflow, frameCallsOverflow;
    private static long minuteMs, lastReportMs;

    private LuaBoundary() {}

    static void init() {
        try {
            guard.on = guard.arm() && Telemetry.level >= 3;
            if (guard.on) Log.say("luaBoundary: java calls from lua counted at level deep");
        } catch (Throwable t) { guard.fail(t); }
    }

    /** Main thread, MethodCaller.call entry. */
    static void count(Object caller) {
        if (!guard.on) return;
        try {
            if (!Threads.main()) return;
            int i = slot(caller);
            if (i < 0) { otherCalls++; if (frameStampOverflow != frameNo) { frameStampOverflow = frameNo; otherRepeats += Math.max(0, frameCallsOverflow - 1); frameCallsOverflow = 0; } frameCallsOverflow++; return; }
            minuteCalls[i]++;
            if (frameStamp[i] != frameNo) {
                frameStamp[i] = frameNo;
                frameCalls[i] = 0;
                if (touchedCount < SLOTS) touched[touchedCount++] = i;
            }
            frameCalls[i]++;
            if (inTop[i]) handler[i] = LuaTiming.currentClosure();   // a reference, not a String: this is a hot path
        } catch (Throwable t) { guard.fail(t); }
    }

    private static int slot(Object caller) {
        int mask = SLOTS - 1;
        int h = System.identityHashCode(caller) & mask;
        for (int p = 0; p < PROBE; p++) {
            int i = (h + p) & mask;
            Object k = key[i];
            if (k == caller) return i;
            if (k == null) { key[i] = caller; return i; }
        }
        return -1;
    }

    /** Main thread, once a frame: every slot touched this frame adds its repeats, then the frame starts over. */
    public static void frameEnd() {
        if (!guard.on) return;
        try {
            for (int n = 0; n < touchedCount; n++) {
                int i = touched[n];
                minuteRepeats[i] += Math.max(0, frameCalls[i] - 1);
            }
            touchedCount = 0;
            frameNo++;
            long now = System.currentTimeMillis();
            if (minuteMs == 0) { minuteMs = lastReportMs = now; }
            else if (now - minuteMs >= 60_000L) {
                minuteMs = now;
                for (String l : reportLines((now - lastReportMs) / 1e3, TOP)) Log.say(l);
                lastReportMs = now;
            }
        } catch (Throwable t) { guard.fail(t); }
    }

    /**
     * The top methods by calls this minute, then the other line; the calling handler is named for slots already in the
     * previous minute's top, read at count time so the hot path stays one lookup.
     */
    static List<String> reportLines(double seconds, int topN) {
        List<String> out = new ArrayList<>();
        if (seconds <= 0) return out;
        List<Integer> idx = new ArrayList<>();
        for (int i = 0; i < SLOTS; i++) if (minuteCalls[i] > 0) idx.add(i);
        idx.sort((a, b) -> Long.compare(minuteCalls[b], minuteCalls[a]));
        java.util.Arrays.fill(inTop, false);
        for (int n = 0; n < Math.min(topN, idx.size()); n++) {
            int i = idx.get(n);
            String name = methodName(key[i]);
            String from = handler[i] == null ? null : LuaTiming.functionName(handler[i]);
            out.add("lua->java: " + Fmt.f1(minuteCalls[i] / seconds) + " calls/s, " + Fmt.f1(minuteRepeats[i] / seconds)
                + " repeated within a frame: " + name + (from != null ? " (" + from + ")" : ""));
            inTop[i] = true;
            handler[i] = null;
        }
        if (otherCalls > 0) out.add("lua->java: " + otherCalls + " other");
        for (int i = 0; i < SLOTS; i++) { minuteCalls[i] = 0; minuteRepeats[i] = 0; handler[i] = null; }
        otherCalls = 0;
        otherRepeats = 0;
        frameStampOverflow = 0;
        frameCallsOverflow = 0;
        return out;
    }

    /** Report time only: the reflected method's name, "-" when the caller is gone. */
    private static String methodName(Object caller) {
        try { return caller == null ? "-" : UiCensus.methodName(caller); }
        catch (Throwable t) { return "-"; }
    }

    // ---- test seams ----

    static long callsForTest(Object caller) {
        for (int i = 0; i < SLOTS; i++) if (key[i] == caller) return minuteCalls[i];
        return -1;
    }

    static long repeatsForTest(Object caller) {
        for (int i = 0; i < SLOTS; i++) if (key[i] == caller) return minuteRepeats[i];
        return -1;
    }

    static long otherForTest() { return otherCalls; }

    static void resetForTest() {
        java.util.Arrays.fill(key, null);
        java.util.Arrays.fill(minuteCalls, 0L);
        java.util.Arrays.fill(minuteRepeats, 0L);
        java.util.Arrays.fill(frameCalls, 0);
        java.util.Arrays.fill(frameStamp, 0);
        java.util.Arrays.fill(inTop, false);
        java.util.Arrays.fill(handler, null);
        touchedCount = 0;
        otherCalls = otherRepeats = 0;
        frameStampOverflow = 0;
        frameCallsOverflow = 0;
        minuteMs = lastReportMs = 0;
        frameNo = 1;
        guard.on = false;
    }
}
