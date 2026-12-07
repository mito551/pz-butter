package pzbutter;

import zombie.core.Core;
import zombie.core.SpriteRenderer;
import zombie.ui.TextManager;
import zombie.ui.UIFont;

/**
 * Plan 32 bootProgress (extends bootPump). GameWindow.init draws no frame for most of the boot (stock paints one for the epilepsy warning), so the
 * window shows nothing while the mods, scripts and Lua files load. While the boot pump runs, the init thread paints a black frame with a progress
 * line at most ten times a second, from three places that run once per mod folder, per script file and per Lua file. The frame is the one the game's
 * own doEpilepsyWarningText paints (StartFrame, EndFrame, StartFrameUI, a black fill, text, EndFrameUI). Look only: it must not slow the boot.
 */
public final class BootProgress {
    private BootProgress() {}

    static final Guard guard = new Guard("bootProgress");
    static final int MOD = 0, SCRIPT = 1, LUA = 2;
    /** At most one frame per this many ns (10 per second). */
    static final long GAP_NS = 100_000_000L;
    static final long[] counts = new long[3];
    static long lastNs, paints, paintNs;
    private static volatile Thread initThread;
    private static volatile boolean running;

    /** bootPump is the base: the key needs it. */
    static void init() {
        try { guard.on = Settings.enabled && Settings.flag("bootProgress") && Settings.flag("bootPump"); }
        catch (Throwable t) { guard.on = false; }
        counts[0] = counts[1] = counts[2] = 0;
        lastNs = 0; paints = 0; paintNs = 0;
    }

    /** BootFast.pumpStart (the init thread, first thing in GameWindow.init). */
    static void begin() {
        initThread = Thread.currentThread();
        running = true;
    }

    /** BootFast.pumpStop (before the main loop starts): no frame after this. */
    static void end() {
        if (!running) return;
        running = false;
        initThread = null;
        if (guard.on) Log.say("bootProgress: " + paints + " frames, " + paintNs / 1_000_000 + " ms painting; mods " + counts[MOD] + ", scripts " + counts[SCRIPT] + ", lua " + counts[LUA]);
    }

    /**
     * Whether a frame is due: the key is on, the boot runs, this is the init thread, and the last frame is old enough. Never while
     * the boot screen (BootScreen) paints on the same thread: two painters alternate full frames and the window flickers.
     */
    static boolean due(boolean on, boolean running, boolean initThread, long lastNs, long nowNs, boolean otherScreen) {
        return on && running && initThread && !otherScreen && nowNs - lastNs >= GAP_NS;
    }

    /** The progress line of the counts. */
    static String line(long mods, long scripts, long lua) {
        return "mods " + mods + "  scripts " + scripts + "  lua " + lua;
    }

    /** A hook at one of the three places. */
    @Guarded("guard")
    public static void tick(int kind) {
        if (!guard.on) return;
        counts[kind]++;
        long now = System.nanoTime();
        if (!due(true, running, Thread.currentThread() == initThread, lastNs, now, BootScreen.guard.on)) return;
        lastNs = now;
        BootFast.pumpPause(true);   // no file task runs while the frame is built
        try { paint(); }
        finally { BootFast.pumpPause(false); }
        paints++;
        paintNs += System.nanoTime() - now;
    }

    private static void paint() {
        Core c = Core.getInstance();
        TextManager tm = TextManager.instance;
        if (c == null || tm == null) return;
        var font = tm.getFontFromEnum(UIFont.NewLarge);
        if (font == null) return;
        c.StartFrame();
        c.EndFrame();
        if (c.StartFrameUI()) {
            int w = c.getScreenWidth(), h = c.getScreenHeight();
            SpriteRenderer.instance.renderi(null, 0, 0, w, h, 0f, 0f, 0f, 1f, null);
            tm.DrawStringCentre(font, w / 2.0, h / 2.0 - font.getLineHeight(), "Loading", 1.0, 1.0, 1.0, 1.0);
            tm.DrawStringCentre(font, w / 2.0, h / 2.0, line(counts[MOD], counts[SCRIPT], counts[LUA]), 0.7, 0.7, 0.7, 1.0);
            c.EndFrameUI();
        }
    }
}
