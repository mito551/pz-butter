package pzbutter;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import zombie.core.Core;
import zombie.core.SpriteRenderer;
import zombie.core.Translator;
import zombie.core.fonts.AngelCodeFont;
import zombie.ui.TextManager;
import zombie.ui.UIFont;

/**
 * Boot loading screen (launch to main menu; the one painter of the boot: the older text-only progress frame was merged into it), inspired by the loading screen of Lugli's Fast Loading
 * (workshop 3787104045, MIT). The game draws one frame (its epilepsy warning) and then loads for tens of seconds with that
 * frame frozen. This draws the game's own stage text, the file or mod being read, a progress bar, and two clocks (since
 * process start, since the stage began).
 *
 * Cost: the hot hooks pay one volatile read and one nanoTime. A frame is forced only when the gate is open, and the gate
 * closes for max(MIN_GAP, 20 x the last frame's own cost), so painting stays under about 5 % of boot time on any GPU.
 * Only the thread that reported the first stage draws. No settings key: modCompat=auto switches it off when another mod
 * patches the same methods (the {@link #COMPAT} pseudo key); a repeated failure switches it off through its Guard.
 *
 * The first stage ("Loading Mods") begins before Main.main has armed a hook, so its text comes from a premain rewrite ({@link #first}) and
 * its frames are drawn by {@link EarlyPen}; without the preload the screen starts when Main.main runs.
 *
 * The bar's shares are learned: each boot saves the start offset of every stage, the next boot reads them back
 * ({@code PZButter/boot-stages.txt}). The first boot has no history and shows an asymptotic bar.
 */
public final class BootScreen {
    private BootScreen() {}

    static final Guard guard = new Guard("bootScreen");
    /** ModCompat forces this off when another Java mod patches the same boot methods (BootPatches). */
    static final String COMPAT = "mod:PZButter_Boot.screen";

    private static final long MIN_GAP_NS = 100_000_000L;
    private static final long WARNING_NS = 10_000_000_000L;
    private static final double CAP = 0.985;
    private static final double FIRST_BOOT_HALF_MS = 20_000;

    private static volatile Thread owner;
    private static volatile String stage = "", detail = "";
    static long origin, stageAt;
    private static long nextAt, warnUntil;
    private static boolean painting;
    /** The first stage: other mods' Java parts are not in yet, so EarlyPen draws. */
    private static boolean early;
    private static boolean armed, fromRewrite, earlyBroken;

    /** This boot, in order: stage text (numbered when repeated) and start offset in ms. */
    private static final List<String> keys = new ArrayList<>();
    private static final List<Long> starts = new ArrayList<>();
    private static final Map<String, Integer> seen = new HashMap<>();

    /** Last boot: key to index, then start offsets, then total. */
    private static Map<String, Integer> oldIndex = Map.of();
    private static long[] oldStarts = new long[0];
    private static long oldTotal;
    static int cur = -1;   // index of the current stage in the old record, -1 if it is new

    static void init() { if (!Side.server()) arm(); }

    private static void arm() {
        if (armed || !Settings.enabled) return;
        armed = true;
        origin = processStartNanos();
        load();
        guard.on = true;
        if (!fromRewrite) stage("Loading Mods");   // Main.main runs inside that stage: its text was reported before any hook was in
    }

    private static long processStartNanos() {
        long now = System.nanoTime();
        try {
            java.time.Instant s = ProcessHandle.current().info().startInstant().orElse(null);
            if (s != null) return now - Math.max(0, java.time.Duration.between(s, java.time.Instant.now()).toNanos());
        } catch (Throwable ignored) { }
        return now;
    }

    // ---- hooks ----

    /** GameWindow.DoLoadingText's first line, by the premain rewrite: the hook (stage) then has nothing left to do. */
    public static void first(String text) {
        fromRewrite = true;
        // the command line knows the side; Side.server() would load the player and character classes before the mods can patch them
        try { if (!Side.serverCommand(System.getProperty("sun.java.command"))) arm(); } catch (Throwable t) { guard.fail(t); }
        report(text);
    }

    /** GameWindow.DoLoadingText: the game's own stage text. */
    public static void stage(String text) { if (!fromRewrite) report(text); }

    @Guarded(value = "guard", check = true)
    static void report(String text) {
        if (Settings.forced(COMPAT)) { guard.on = false; return; }
        long now = System.nanoTime();
        if (owner == null) owner = Thread.currentThread();
        enter(text, now);
        if (Thread.currentThread() == owner) paint(now);
    }

    /** Forgets this boot's stage record (tests). */
    static void resetRun() { keys.clear(); starts.clear(); seen.clear(); armed = fromRewrite = false; owner = null; }

    static int stages() { return keys.size(); }
    static boolean early() { return early; }

    /** Stage bookkeeping, no drawing. */
    static void enter(String text, long now) {
        String key = text == null ? "" : text;
        int n = seen.merge(key, 1, Integer::sum);
        String k = n == 1 ? key : key + "#" + n;
        keys.add(k);
        starts.add((now - origin) / 1_000_000);
        early = keys.size() == 1;
        Integer i = oldIndex.get(k);
        cur = i == null ? -1 : i;
        stage = key;
        detail = "";
        stageAt = now;
    }

    /** What is being read now (a mod id or a file); drawn at the next frame. */
    public static void file(String name) {
        if (!guard.on) return;
        detail = name;
        pulse();
    }

    /** A call that repeats during loading: forces a frame when the gate is open. */
    @Guarded(value = "guard", check = true)
    public static void pulse() {
        long now = System.nanoTime();
        if (now < nextAt || Thread.currentThread() != owner) return;
        paint(now);
    }

    /** GameWindow.doEpilepsyWarningText exit: the game drew its warning; keep it on screen for a while. */
    public static void warned() {
        if (guard.on) warnUntil = System.nanoTime() + WARNING_NS;
    }

    /** MainScreenState.enter: boot is over. Saves this boot's stage offsets for the next bar. */
    public static void retire() {
        if (!guard.on) return;
        try {
            guard.on = false;
            save((System.nanoTime() - origin) / 1_000_000);
        } catch (Throwable t) { Log.say("boot screen: save failed: " + t); }
    }

    // ---- drawing ----

    private static void paint(long now) {
        if (painting) return;
        painting = true;
        try {
            Core c = Core.getInstance();
            TextManager tm = TextManager.instance;
            if (c == null || tm == null || tm.font == null || SpriteRenderer.instance == null || early && earlyBroken) return;
            int w = c.getScreenWidth(), h = c.getScreenHeight();
            if (w <= 0 || h <= 0) return;
            if (early) {
                try { EarlyPen.frame(w, h, pen -> body(pen, w, h, tm, now)); }
                catch (Throwable t) { earlyBroken = true; Log.say("boot screen: starts with the second stage: " + t); }
            } else whilePumpIdle(() -> {
                c.StartFrame();
                c.EndFrame();
                c.StartFrameUI();
                try { body(new GamePen(tm), w, h, tm, now); } finally { c.EndFrameUI(); }
            });
            long end = System.nanoTime();
            nextAt = end + Math.max(MIN_GAP_NS, (end - now) * 20);
        } catch (Throwable t) { guard.fail(t); }
        finally { painting = false; }
    }

    /**
     * No file task runs while a frame is built, but a boot step that pumps the file system itself (the depth manager, create(), the font
     * loop) has already paused the pump, and a frame drawn inside it must not un-pause it: the pump thread would then run beside that
     * step's own calls ("item.future is null", seen in 1 of 3 boots of build 02712047). So only a pause made here is undone here.
     */
    static void whilePumpIdle(Runnable body) {
        boolean was = BootPump.pumpPaused();
        if (!was) BootPump.pumpPause(true);
        try { body.run(); } finally { if (!was) BootPump.pumpPause(false); }
    }

    /** What the screen is drawn with; text is centred on cx. */
    interface Pen {
        void rect(int x, int y, int w, int h, float r, float g, float b);
        void text(AngelCodeFont font, double cx, double y, String s, double r, double g, double b);
    }

    /** The game's own renderer, inside a UI frame. */
    private record GamePen(TextManager tm) implements Pen {
        @Override public void rect(int x, int y, int w, int h, float r, float g, float b) { SpriteRenderer.instance.renderi(null, x, y, w, h, r, g, b, 1f, null); }
        @Override public void text(AngelCodeFont font, double cx, double y, String s, double r, double g, double b) { tm.DrawStringCentre(font, cx, y, s, r, g, b, 1); }
    }

    private static void body(Pen pen, int w, int h, TextManager tm, long now) {
        pen.rect(0, 0, w, h, 0f, 0f, 0f);
        AngelCodeFont big = tm.getFontFromEnum(UIFont.NewLarge), small = tm.getFontFromEnum(UIFont.Small);
        if (big == null || small == null) return;
        int lh = big.getLineHeight(), sl = small.getLineHeight();
        double y = h * 0.40;
        if (now < warnUntil) {   // the game's own warning stays up, our block moves below it
            double wy = (int) (h / 2f - 3.5f * lh);
            for (int i = 1; i <= 8; i++, wy += lh) pen.text(big, w / 2f, wy, Translator.getText("UI_EpilepsyWarning_" + i), 1, 1, 1);
            y = wy + lh;
        }
        double cx = w / 2.0;
        pen.text(big, cx, y, stage, 0.88, 0.89, 0.92);
        y += lh * 1.2;
        String d = detail;
        if (d != null && !d.isEmpty()) pen.text(small, cx, y, tail(d, 80), 0.6, 0.62, 0.66);
        y += sl * 1.8;
        int bw = Math.max(200, w * 2 / 5), bh = Math.max(6, h / 135), bx = (int) cx - bw / 2;
        pen.rect(bx, (int) y, bw, bh, 0.2f, 0.2f, 0.22f);
        pen.rect(bx, (int) y, (int) (bw * fraction(now)), bh, 0.88f, 0.89f, 0.92f);
        y += bh + sl * 0.8;
        pen.text(small, cx, y, "Total " + secs((now - origin) / 1_000_000) + "   |   Stage " + secs((now - stageAt) / 1_000_000), 0.6, 0.62, 0.66);
    }

    /** Bar position 0..CAP: last boot's offsets anchor the current stage; a new stage or the first boot falls back to a total-based guess. */
    static double fraction(long now) {
        double el = (now - origin) / 1e6;
        if (oldTotal <= 0) return CAP * el / (el + FIRST_BOOT_HALF_MS);
        double done = el;
        if (cur >= 0) {
            long s = oldStarts[cur];
            long next = cur + 1 < oldStarts.length ? oldStarts[cur + 1] : oldTotal;
            done = s + Math.min((now - stageAt) / 1e6, Math.max(0, next - s));
        }
        return Math.min(CAP, done / oldTotal);
    }

    static String secs(long ms) { return ms / 1000 + "." + ms / 100 % 10 + " s"; }

    static String tail(String s, int max) { return s.length() <= max ? s : "..." + s.substring(s.length() - max + 3); }

    // ---- learned shares ----

    private static Path store() { return Dirs.state("boot-stages.txt").toPath(); }

    /** First line: total ms. Then one line per stage: start ms, tab, key. */
    static void load() {
        try {
            Path p = store();
            if (!Files.isRegularFile(p)) return;
            List<String> lines = Files.readAllLines(p, StandardCharsets.UTF_8);
            Map<String, Integer> idx = new HashMap<>();
            List<Long> st = new ArrayList<>();
            long total = Long.parseLong(lines.get(0).trim());
            for (int i = 1; i < lines.size(); i++) {
                int t = lines.get(i).indexOf('\t');
                if (t <= 0) continue;
                st.add(Long.parseLong(lines.get(i).substring(0, t)));
                idx.put(lines.get(i).substring(t + 1), st.size() - 1);
            }
            long[] a = new long[st.size()];
            for (int i = 0; i < a.length; i++) a[i] = st.get(i);
            if (total > 0 && a.length > 0) { oldIndex = idx; oldStarts = a; oldTotal = total; }
        } catch (Throwable ignored) { }   // a damaged file means a first-boot bar
    }

    static void save(long totalMs) throws java.io.IOException {
        if (keys.isEmpty()) return;
        StringBuilder sb = new StringBuilder().append(totalMs).append('\n');
        for (int i = 0; i < keys.size(); i++) sb.append(starts.get(i)).append('\t').append(keys.get(i).replace('\n', ' ').replace('\t', ' ')).append('\n');
        Path p = store();
        Files.createDirectories(p.getParent());
        Files.writeString(p, sb.toString(), StandardCharsets.UTF_8);
    }
}
