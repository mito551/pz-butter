package pzbutter;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;

/**
 * Read-only bridge to the PZ Butter core's frame feed ({@code pzbutter.FrameFeed}). Absent when PZ Butter is not
 * installed: {@link #available()} false and the units that need the feed turn themselves off with "needs PZ Butter".
 */
public final class VpFeed {
    public static final int BALANCED = 0, GPU = 1, MAIN = 2, RCPU = 3;   // same values as FrameFeed

    public record Window(long atMs, double budgetMs, double p50Ms, double p90Ms, double p99Ms, double maxMs,
                         double mainMs, double gpuMs, double renderMs, int bound) {}

    private static VarHandle windowAtMs, lastHitchMs, budget, p50, p90, p99, max, main, gpu, render, boundField;
    private static boolean tried;

    private VpFeed() {}

    static synchronized void bind() throws ReflectiveOperationException {
        if (tried) {
            if (windowAtMs == null) throw new ClassNotFoundException("pzbutter.FrameFeed");
            return;
        }
        tried = true;
        Class<?> ff = Class.forName("pzbutter.FrameFeed");
        MethodHandles.Lookup l = MethodHandles.publicLookup();
        windowAtMs = l.findStaticVarHandle(ff, "windowAtMs", long.class);
        lastHitchMs = l.findStaticVarHandle(ff, "lastHitchMs", long.class);
        budget = l.findStaticVarHandle(ff, "budgetMs", double.class);
        p50 = l.findStaticVarHandle(ff, "p50Ms", double.class);
        p90 = l.findStaticVarHandle(ff, "p90Ms", double.class);
        p99 = l.findStaticVarHandle(ff, "p99Ms", double.class);
        max = l.findStaticVarHandle(ff, "maxMs", double.class);
        main = l.findStaticVarHandle(ff, "mainMs", double.class);
        gpu = l.findStaticVarHandle(ff, "gpuMs", double.class);
        render = l.findStaticVarHandle(ff, "renderMs", double.class);
        boundField = l.findStaticVarHandle(ff, "bound", int.class);
    }

    /** True when the core's feed exists. */
    public static boolean available() {
        try { bind(); return true; } catch (Throwable t) { return false; }
    }

    /** The last closed 1 s window, or null before the first one (windowAtMs == 0). */
    public static Window window() {
        try {
            bind();
            long at = (long) windowAtMs.get();
            if (at == 0) return null;
            return new Window(at, (double) budget.get(), (double) p50.get(), (double) p90.get(), (double) p99.get(),
                (double) max.get(), (double) main.get(), (double) gpu.get(), (double) render.get(), (int) boundField.get());
        } catch (Throwable t) { return null; }
    }

    public static long lastHitchMs() {
        try { bind(); return (long) lastHitchMs.get(); } catch (Throwable t) { return 0; }
    }

    /** Pure: the window says stutters the player sees — a 20 ms hitch in it, a recent 20 ms hitch, or p99 over 1.35 frames. */
    public static boolean stutter(Window w, long lastHitchMs, long nowMs) {
        if (w.maxMs() > 20) return true;
        if (lastHitchMs > 0 && nowMs - lastHitchMs <= 2500) return true;
        return w.budgetMs() > 0 && w.p99Ms() > 1.35 * w.budgetMs();
    }
}
