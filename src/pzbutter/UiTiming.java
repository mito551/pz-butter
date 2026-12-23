package pzbutter;

import java.io.File;
import java.io.FileWriter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

import se.krka.kahlua.vm.KahluaTable;
import se.krka.kahlua.vm.LuaClosure;
import se.krka.kahlua.vm.Prototype;
import zombie.ui.UIElement;
import zombie.ui.UIManager;

/**
 * uiTiming: time spent in UIManager.render per frame, and in each top-level UI window (a UIElement rendered outside
 * another element), inclusive and self, with the sprites queued while it drew. Once a minute the total, the rest and
 * the 15 slowest windows go to the console and, with frameLog, to Zomboid/pzbutter/ui.out. The rest is the total
 * minus every window: OnPreUIDraw / OnPostUIDraw, fades, tooltips and modals, and Java windows whose render() never
 * calls super.render(). The 15 elements inside windows with the most time of their own follow as "ui part" lines (their
 * renders are counted over all windows). With uiCensus, the census lines follow the window lines.
 */
final class UiTiming {
    static final Guard guard = new Guard("uiTiming");
    static java.util.function.LongSupplier clock = System::nanoTime;
    private static final int MAX_DEPTH = 64;
    private static final long WINDOW_NS = 60_000_000_000L;

    static final class Stat {
        final String name;
        long inclNs, selfNs, renders, draws;

        Stat(String name) { this.name = name; }
    }

    private static final Map<String, Stat> stats = new HashMap<>();
    /** Elements inside a window, by name. inclNs counts an element nested in one of its own kind twice; selfNs does not. */
    private static final Map<String, Stat> parts = new HashMap<>();
    private static final Map<Object, String> names = new WeakHashMap<>();
    private static final long[] starts = new long[MAX_DEPTH];
    private static final long[] childNs = new long[MAX_DEPTH];
    private static final int[] drawsAt = new int[MAX_DEPTH];
    private static final Stat[] wins = new Stat[MAX_DEPTH];
    private static int depth;
    private static long uiStartNs, uiNs, frames;
    private static boolean uiOpen;
    private static final Window window = new Window(WINDOW_NS);

    private UiTiming() {}

    static void init() { guard.arm(); }

    static boolean on() { return guard.on || Spans.guard.on; }

    static void uiEnter() {
        if (!Threads.main()) return;
        uiStartNs = clock.getAsLong();
        uiOpen = true;
    }

    static void uiExit() {
        if (!Threads.main() || !uiOpen) return;
        uiOpen = false;
        long now = clock.getAsLong();
        if (Spans.guard.on) Spans.add(Spans.UI, uiStartNs, now);
        uiNs += now - uiStartNs;
        frames++;
    }

    static void elementEnter(Object element, int draws) {
        if (!Threads.main()) return;
        push(depth == 0 || guard.on ? nameOf(element) : null, draws);
    }

    /** The name given by the caller (tests). */
    static void elementEnterNamed(Object element, String name, int draws) {
        if (!Threads.main()) return;
        if (depth == 0) names.put(element, name);
        push(name, draws);
    }

    static void elementExit(int draws) {
        if (!Threads.main() || depth == 0) return;
        depth--;
        if (depth >= MAX_DEPTH) return;
        long now = clock.getAsLong();
        long incl = now - starts[depth];
        if (depth > 0) childNs[depth - 1] += incl;
        Stat s = wins[depth];
        wins[depth] = null;
        if (s != null) {
            s.inclNs += incl;
            s.selfNs += incl - childNs[depth];
            s.renders++;
            if (drawsAt[depth] >= 0 && draws >= 0) s.draws += Math.max(0, draws - drawsAt[depth]);
        }
        if (depth == 0) windowDone(now);
    }

    /** A render starts; a deeper one is pushed too (without timing), so every exit pops one. */
    private static void push(String name, int draws) {
        if (depth < MAX_DEPTH) {
            starts[depth] = clock.getAsLong();
            childNs[depth] = 0;
            drawsAt[depth] = draws;
            wins[depth] = name == null ? null : (depth == 0 ? stats : parts).computeIfAbsent(name, Stat::new);
        }
        depth++;
    }

    /** The window name for a top-level element, cached per element (uiCensus names windows the same way). */
    static String nameOf(Object element) {
        String name = names.get(element);
        if (name == null) {
            UIElement e = (UIElement) element;
            names.put(element, name = windowName(typeOf(e), e.getClass().getSimpleName(), windowFile(e)));
        }
        return name;
    }

    /** The Lua Type of an element's table, or null. */
    static String typeOf(UIElement e) {
        KahluaTable t = e.getTable();
        return t != null && UIManager.tableget(t, "Type") instanceof String s ? s : null;
    }

    /** The source file that defines an element's Lua window, or null for a Java one. */
    static String windowFile(UIElement e) {
        KahluaTable t = e.getTable();
        return t == null ? null : pickFile(fileOf(UIManager.tableget(t, "render")), fileOf(UIManager.tableget(t, "prerender")),
            fileOf(UIManager.tableget(t, "createChildren")), fileOf(UIManager.tableget(t, "new")));
    }

    private static String fileOf(Object fn) {
        if (!(fn instanceof LuaClosure c) || c.prototype == null) return null;
        Prototype p = c.prototype;
        return GameCompat.fullName(p) != null ? GameCompat.fullName(p) : GameCompat.shortName(p);
    }

    /** "Type (file)": the Lua Type or the Java class, and the source file of the window's Lua render. */
    static String windowName(String type, String javaClass, String file) {
        return (type != null ? type : javaClass) + " (" + (file != null ? file : "java") + ")";
    }

    private static void windowDone(long now) {
        long e = window.ready(now);
        if (e == Window.FIRST) { uiNs = 0; frames = 0; }
        else if (e >= 0) { report(e); window.restart(now); }   // after the report, as before: a throw is retried
    }

    private static void report(long elapsedNs) {
        List<String> lines = reportLines(stats.values(), elapsedNs, uiNs, frames);
        lines.addAll(partLines(parts.values(), elapsedNs));
        if (UiCensus.guard.on) lines.addAll(UiCensus.report(stats, elapsedNs));
        for (String l : lines) System.out.println(l);
        if (Settings.frameLog) {
            try { LogSink.append(Dirs.out("ui.out"), LogSink.block("# " + System.currentTimeMillis(), lines)); }
            catch (Throwable t) { guard.fail(t); }
        }
        stats.clear();
        parts.clear();
        uiNs = 0;
        frames = 0;
    }

    /** The 15 elements inside windows with the most time of their own, slowest first. */
    static List<String> partLines(Collection<Stat> all, long elapsedNs) {
        List<Stat> sorted = new ArrayList<>(all);
        sorted.sort((a, b) -> Long.compare(b.selfNs, a.selfNs));
        List<String> out = new ArrayList<>();
        double seconds = Math.max(1e-9, elapsedNs / 1e9);
        for (Stat s : sorted.subList(0, Math.min(15, sorted.size())))
            out.add(String.format(Locale.ROOT, Log.PREFIX + "ui part: self %7.3f ms/s  %6.1f us/render  %6d renders  %4d draws/render  %s",
                s.selfNs / 1e6 / seconds, s.selfNs / 1e3 / Math.max(1, s.renders), s.renders, s.draws / Math.max(1, s.renders), s.name));
        return out;
    }

    /** The UI total, then the 15 windows with the most inclusive time, slowest first. */
    static List<String> reportLines(Collection<Stat> all, long elapsedNs, long uiNs, long frames) {
        List<Stat> sorted = new ArrayList<>(all);
        sorted.sort((a, b) -> Long.compare(b.inclNs, a.inclNs));
        List<String> out = new ArrayList<>();
        double seconds = Math.max(1e-9, elapsedNs / 1e9);
        out.add(String.format(Locale.ROOT, Log.PREFIX + "ui: total %7.3f ms/s  %6.3f ms/frame  %d frames",
            uiNs / 1e6 / seconds, uiNs / 1e6 / Math.max(1, frames), frames));
        long windowNs = 0;
        for (Stat s : all) windowNs += s.inclNs;
        out.add(String.format(Locale.ROOT, Log.PREFIX + "ui: rest  %7.3f ms/s  (total minus every window, incl. Java windows that skip super.render)",
            Math.max(0, uiNs - windowNs) / 1e6 / seconds));
        for (int i = 0; i < Math.min(15, sorted.size()); i++) {
            Stat s = sorted.get(i);
            out.add(String.format(Locale.ROOT, Log.PREFIX + "ui: %7.3f ms/s  self %7.3f  %5d renders  %4d draws/render  %s",
                s.inclNs / 1e6 / seconds, s.selfNs / 1e6 / seconds, s.renders, s.draws / Math.max(1, s.renders), s.name));
        }
        return out;
    }

    // ---- test entry points (package-private) ----

    /** Tests run on the test thread: it becomes the main thread for the timed calls. */
    static void resetForTest() {
        FrameClock.mainThread = Thread.currentThread();
        stats.clear();
        parts.clear();
        names.clear();
        depth = 0;
        uiNs = frames = 0;
        uiOpen = false;
        window.reset();
    }

    static Stat statForTest(String name) { return stats.get(name); }

    static Stat partForTest(String name) { return parts.get(name); }

    static int depthForTest() { return depth; }

    static long uiNsForTest() { return uiNs; }

    static long framesForTest() { return frames; }

    /**
     * The file that defines a window: the first non-null one that is not a base UI file it derives from (an empty
     * ISUIElement.render says nothing about the window); else the first non-null one; else null.
     */
    static String pickFile(String... files) {
        String first = null;
        for (String f : files) {
            if (f == null) continue;
            if (first == null) first = f;
            if (!BASE_FILES.contains(f.substring(f.lastIndexOf('/') + 1))) return f;
        }
        return first;
    }

    private static final java.util.Set<String> BASE_FILES = java.util.Set.of("ISUIElement.lua", "ISPanel.lua",
        "ISPanelJoypad.lua", "ISCollapsableWindow.lua", "ISCollapsableWindowJoypad.lua", "ISBaseObject.lua");
}
