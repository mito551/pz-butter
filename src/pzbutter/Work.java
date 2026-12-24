package pzbutter;

import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * Work counters of the audit features: how many times each took its fast path, printed as one line when the process exits (with frameLog on)
 * ("work: key=N ..."), so a run with no gain can be told from a run where the feature never fired. A counter is a LongAdder
 * resolved once into a static field; hitting it costs one uncontended add. Never throws.
 */
public final class Work {
    private Work() {}

    private static final Map<String, LongAdder> ALL = new ConcurrentHashMap<>();
    private static boolean hooked;

    public static synchronized LongAdder counter(String key) {
        if (!hooked) {
            hooked = true;
            try { Runtime.getRuntime().addShutdownHook(new Thread(Work::print, "pzb-work-exit")); } catch (Throwable ignored) { }
        }
        return ALL.computeIfAbsent(key, k -> new LongAdder());
    }

    /** The line, or null when no counter exists. A registered counter that never fired prints as 0: "never ran" and "not loaded" differ (a {@link Guard#auto} class loads at its first call, so there a missing counter means never called). */
    static String line() {
        StringBuilder b = new StringBuilder();
        for (var e : new TreeMap<>(ALL).entrySet()) b.append(' ').append(e.getKey()).append('=').append(e.getValue().sum());
        return b.length() == 0 ? null : "work:" + b;
    }

    /** Shutdown hook: only with frameLog (test runs set it), so a player gets no extra line at exit. */
    static void print() {
        try { if (!Settings.flag("frameLog")) return; String l = line(); if (l != null) Log.say(l); } catch (Throwable ignored) { }
    }
}
