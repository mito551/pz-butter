package pzbutter;

import java.io.File;
import java.io.FileWriter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;

import se.krka.kahlua.vm.LuaClosure;
import se.krka.kahlua.vm.Prototype;
import zombie.Lua.Event;

/**
 * luaTiming (Smooth Frames 3.8): time spent in each Lua handler called through LuaCaller.protectedCallVoid on the
 * main thread, inclusive of what it calls, grouped by the handler's function (file:line) and the event it ran for.
 * Once a minute the ten slowest go to the console and, with frameLog, to Zomboid/pzbutter/lua.out.
 */
final class LuaTiming {
    static final Guard guard = new Guard("luaTiming");
    private static final int MAX_DEPTH = 64;
    private static final long WINDOW_NS = 60_000_000_000L;

    static final class Stat {
        final String file;
        final int line;
        final String event;
        long ns, calls;
        long allocBytes;
        long frameStamp = -1, frameNs;

        Stat(String file, int line, String event) { this.file = file; this.line = line; this.event = event; }
    }

    private static final IdentityHashMap<Prototype, Stat> stats = new IdentityHashMap<>();
    private static final java.util.Set<String> advised = new java.util.HashSet<>();
    private static final Object[] fns = new Object[MAX_DEPTH];
    private static final long[] starts = new long[MAX_DEPTH];
    private static final long[] allocStarts = new long[MAX_DEPTH];
    private static final boolean[] allocSampled = new boolean[MAX_DEPTH];
    private static final Object[] events = new Object[MAX_DEPTH];
    private static int depth, eventDepth;
    private static final Window window = new Window(WINDOW_NS);
    private static long lastSeenFrameNo = -1, curFrame = 1, lastSlowPrintMs;
    private static long spanFrameNo = -1, bestSpanNs;
    private static int samples, reads, sampledCalls;
    /** The bean answered -1 in this window: the machine cannot report per-thread allocation, so say n/a, not 0. */
    private static boolean allocUnavailable;
    private static final java.util.function.LongSupplier DEFAULT_CLOCK = System::nanoTime;
    private static java.util.function.LongSupplier allocReader = AllocGc::allocated;
    static java.util.function.LongSupplier clock = DEFAULT_CLOCK, wallClock = System::currentTimeMillis;
    private static Prototype lastProto;
    private static Stat lastStat;
    static java.util.function.Consumer<String> out = System.out::println;
    /** luaAdvise, cached: reading the key costs a couple of hundred nanoseconds and this runs per Lua call. */
    private static volatile boolean advise;
    /** luaBudgetAuto, cached like advise; it switches advise on, since it acts on what advise names. */
    private static volatile boolean auto;

    static boolean on() {
        return guard.on || Spans.guard.on || advise;
    }

    private LuaTiming() {}

    static void init() {
        guard.arm();
        try {
            auto = Settings.flag("luaBudgetAuto");
            advise = auto || Settings.flag("luaAdvise");
        } catch (Throwable t) { guard.fail(t); }
        lastSeenFrameNo = FrameClock.frameNo;
        curFrame = 1;
    }


    /**
     * luaTiming with pz-luajit: that runs a whole event in one native call, so no handler passes LuaCaller and nothing is timed.
     * While luaTiming is on, the handlers are called one by one here, as the game's own loop does; each still runs in LuaJIT.
     * Null: not our case, the event goes its usual way. Not for luaAdvise alone: that one is on in normal play.
     */
    static Boolean dispatch(Event event, se.krka.kahlua.integration.LuaCaller caller, Object[] args) {
        if (!guard.on || !LuajitCoord.active() || event == null || caller == null) return null;
        if (event.callbacks.isEmpty()) return Boolean.FALSE;
        each(event.callbacks, c -> {
            try { caller.protectedCallVoid(zombie.Lua.LuaManager.thread, c, args); }
            catch (Exception e) { zombie.core.logger.ExceptionLogger.logException(e); }
        });
        return Boolean.TRUE;
    }

    /** Event.trigger's loop: a handler that took itself off the list does not make the next one be missed. */
    static <T> void each(ArrayList<T> list, java.util.function.Consumer<T> call) {
        for (int n = 0; n < list.size(); n++) {
            T c = list.get(n);
            call.accept(c);
            if (!list.contains(c)) n--;
        }
    }

    static void eventEnter(Object event) {
        if (!Threads.main()) return;
        noteFrame();
        if (eventDepth < MAX_DEPTH) events[eventDepth] = event;
        eventDepth++;
    }

    static void eventExit() {
        if (!Threads.main() || eventDepth == 0) return;
        eventDepth--;
        if (eventDepth < MAX_DEPTH) events[eventDepth] = null;
    }

    /** A call starts; a skipped call is pushed too (without timing), so every exit pops one. */
    static void callEnter(Object fn, boolean skipped) {
        if (!Threads.main()) return;
        noteFrame();
        int d = depth;
        if (d < MAX_DEPTH) {
            fns[d] = skipped ? null : fn;
            starts[d] = clock == DEFAULT_CLOCK ? System.nanoTime() : clock.getAsLong();
            // One call in 16 is sampled for allocation; a nested call is never sampled, so its bytes are not counted twice.
            if (!skipped && Telemetry.level >= 3 && d == 0) {
                boolean sample = (samples++ & 15) == 0;
                allocSampled[d] = sample;
                if (sample) {
                    allocStarts[d] = allocReader.getAsLong();
                    if (allocStarts[d] < 0) allocUnavailable = true;
                    reads++;
                    sampledCalls++;
                }
            } else {
                allocSampled[d] = false;
            }
        }
        depth = d + 1;
    }

    static void callExit() {
        if (!Threads.main() || depth == 0) return;
        depth--;
        if (depth >= MAX_DEPTH) return;
        Object fn = fns[depth];
        fns[depth] = null;
        boolean sampled = allocSampled[depth];
        allocSampled[depth] = false;
        long allocBytes = 0;
        if (sampled) {
            long after = allocReader.getAsLong();
            if (after < 0) allocUnavailable = true;
            reads++;
            long before = allocStarts[depth];
            if (before >= 0 && after >= before) allocBytes = (after - before) * 16;
        }
        long now = clock == DEFAULT_CLOCK ? System.nanoTime() : clock.getAsLong();
        long ns = now - starts[depth];
        if (fn instanceof LuaClosure c && c.prototype != null) {
            record(c.prototype, ns, allocBytes);
            if (Spans.guard.on) {
                Spans.add(Spans.LUA, starts[depth], now);
                if (FrameClock.frameNo != spanFrameNo) {
                    spanFrameNo = FrameClock.frameNo;
                    bestSpanNs = 0;
                }
                if (ns >= bestSpanNs) {
                    bestSpanNs = ns;
                    Prototype p = c.prototype;
                    String file = GameCompat.label(p);
                    Spans.label(Spans.LUA, file + ":" + (p.lines != null && p.lines.length > 0 ? p.lines[0] : 0));
                }
            }
        }
        if (depth == 0) {
            long elapsed = window.ready(now);
            if (elapsed >= 0) report(now, elapsed);
        }
    }

    private static void record(Prototype p, long ns, long allocBytes) {
        Stat s;
        if (p == lastProto) {
            s = lastStat;
        } else {
            s = stats.get(p);
            if (s == null) {
                Object ev = eventDepth > 0 && eventDepth <= MAX_DEPTH ? events[eventDepth - 1] : null;
                String name = ev instanceof Event e ? e.name : "-";
                String file = GameCompat.label(p);
                stats.put(p, s = new Stat(file, p.lines != null && p.lines.length > 0 ? p.lines[0] : 0, name));
            }
            lastProto = p;
            lastStat = s;
        }
        s.ns += ns;
        s.calls++;
        s.allocBytes += allocBytes;
        long frame = curFrame;
        if (s.frameStamp != frame) {
            s.frameStamp = frame;
            s.frameNs = 0;
        }
        s.frameNs += ns;
    }

    /** A new frame: the first Lua activity of a frame names the previous frame's top functions when it was slow. */
    private static void noteFrame() {
        long f = FrameClock.frameNo;
        if (f == lastSeenFrameNo) return;
        lastSeenFrameNo = f;
        curFrame++;
        slowFrame(curFrame - 1, FrameClock.intervalMs, wallClock.getAsLong());
    }

    /** At most one slow-frame line a second, unless the frame was over 250 ms. */
    static boolean allowSlowPrint(double ms, long nowMs) {
        if (lastSlowPrintMs != 0 && nowMs - lastSlowPrintMs < 1000 && ms <= 250) return false;
        lastSlowPrintMs = nowMs;
        return true;
    }

    /** The frame's five slowest handlers; the minute totals are untouched. */
    private static void slowFrame(long frame, double ms, long nowMs) {
        if (ms <= 50 || !allowSlowPrint(ms, nowMs)) return;
        List<Stat> top = new ArrayList<>();
        for (Stat s : stats.values()) if (s.frameStamp == frame && s.frameNs > 0) top.add(s);
        if (top.isEmpty()) return;
        top.sort((a, b) -> Long.compare(b.frameNs, a.frameNs));
        StringBuilder sb = new StringBuilder(Log.PREFIX + "lua slow frame ").append(Math.round(ms)).append(" ms:");
        for (int i = 0; i < Math.min(5, top.size()); i++) {
            Stat s = top.get(i);
            sb.append(String.format(Locale.ROOT, " %s:%d %.1f ms;", s.file, s.line, s.frameNs / 1e6));
        }
        out.accept(sb.toString());
    }

    /** The running Lua handler's closure (deepest non-skipped call), or null outside Lua. No allocation: callers may sit on a hot path. */
    static Object currentClosure() {
        for (int i = Math.min(depth, MAX_DEPTH) - 1; i >= 0; i--) {
            if (fns[i] instanceof LuaClosure c && c.prototype != null) return c;
        }
        return null;
    }

    /** file:line of a closure from currentClosure(); "-" when there is none. Report time only: it allocates a String. */
    static String functionName(Object closure) {
        if (closure instanceof LuaClosure c && c.prototype != null) {
            Prototype p = c.prototype;
            String file = GameCompat.label(p);
            return file + ":" + (p.lines != null && p.lines.length > 0 ? p.lines[0] : 0);
        }
        return "-";
    }

    /** The running Lua handler as file:line; "-" outside Lua. Report time only: it allocates. */
    static String currentFunction() {
        return functionName(currentClosure());
    }

    static void resetSlowPrintForTest() { lastSlowPrintMs = 0; }

    /** Test seams: the reader, how often it read, how many calls were sampled, and one handler's totals. */
    static void allocReaderForTest(java.util.function.LongSupplier r) {
        allocReader = r == null ? AllocGc::allocated : r;
        reads = 0;
        allocUnavailable = false;
        samples = 0;
        sampledCalls = 0;
    }

    static int readsForTest() { return reads; }

    static int sampledForTest() { return sampledCalls; }

    static long allocBytesForTest(Object closure) {
        if (closure instanceof LuaClosure c && c.prototype != null) {
            Stat s = stats.get(c.prototype);
            return s == null ? 0 : s.allocBytes;
        }
        return 0;
    }

    static Stat statForTest(Object closure) {
        if (closure instanceof LuaClosure c && c.prototype != null) {
            Stat s = stats.get(c.prototype);
            if (s != null) return s;
        }
        return new Stat("?", 0, "-");
    }

    static void resetForTest() {
        depth = 0;
        eventDepth = 0;
        stats.clear();
        lastProto = null;
        lastStat = null;
        window.reset();
        lastSeenFrameNo = FrameClock.frameNo;
        curFrame = 1;
        lastSlowPrintMs = 0;
        clock = DEFAULT_CLOCK;
        wallClock = System::currentTimeMillis;
        out = System.out::println;
        java.util.Arrays.fill(fns, null);
        java.util.Arrays.fill(events, null);
        java.util.Arrays.fill(allocSampled, false);
        allocReaderForTest(null);
    }

    private static void report(long now, long elapsedNs) {
        double seconds = Math.max(1e-9, elapsedNs / 1e9);
        if (guard.on) {
            List<String> lines = reportLines(stats.values(), elapsedNs, Math.max(1, Settings.num("luaTimingTop")));
            LogSink.emitReport(lines, Dirs.out("lua.out"), wallClock.getAsLong(), out, guard);
        }
        if (advise) {
            try {
                int budget = 5;
                List<Stat> named = new ArrayList<>();
                for (String l : LuaAdvice.advise(stats.values(), seconds, budget, advised, named)) Log.say(l);
                if (auto) LuaBudgetAuto.named(named, seconds, budget);
            } catch (Throwable t) { guard.fail(t); }
        }
        stats.clear();
        lastProto = null;
        lastStat = null;
        window.restart(now);
    }

    /** The ten handlers with the most time, slowest first. */
    static List<String> reportLines(Collection<Stat> all, long elapsedNs) { return reportLines(all, elapsedNs, 10); }

    /** The {@code limit} handlers with the most time, slowest first. */
    static List<String> reportLines(Collection<Stat> all, long elapsedNs, int limit) {
        List<Stat> sorted = new ArrayList<>(all);
        sorted.sort((a, b) -> Long.compare(b.ns, a.ns));
        List<String> out = new ArrayList<>();
        double seconds = Math.max(1e-9, elapsedNs / 1e9);
        for (int i = 0; i < Math.min(limit, sorted.size()); i++) {
            Stat s = sorted.get(i);
            String line = String.format(Locale.ROOT, Log.PREFIX + "lua: %7.3f ms/s  %-16s %6d calls  %s:%d",
                s.ns / 1e6 / seconds, s.event, s.calls, s.file, s.line);
            if (Telemetry.level >= 3) {
                line += allocUnavailable ? "  n/a" : String.format(Locale.ROOT, "  %.2f MB/s", s.allocBytes / 1048576.0 / seconds);
            }
            out.add(line);
        }
        return out;
    }
}
