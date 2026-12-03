package pzbutter;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import zombie.core.Styles.Style;
import zombie.core.sprite.GenericSpriteRenderState;
import zombie.core.sprite.SpriteRenderState;
import zombie.core.textures.TextureDraw;

/**
 * Per-thread draw recorder (Plan 38 pre Task 10.1, C-005). Between begin(unit) and end() every draw this thread makes goes to
 * the thread's own scratch state (SpriteRendererStates.getPopulatingActiveState answers it), so render code can run on a
 * worker. end() lifts the recorded TextureDraw and Style slots out as one segment; splice appends segments to the real state in
 * the order the caller names, so the draw list is the one a serial run would have made. Not replayed: the state's own flags
 * (vertex-colour mode, cutaway textures, wall shader), which the unit's code would set on the state: units that set them stay
 * on the game thread. devBakeRecordCheck compares recorded+spliced with a direct run. Nothing here throws into the game.
 */
public final class DrawRecorder {
    private DrawRecorder() {}

    public static final Guard guard = new Guard("devBakeRecordCheck");

    static void init() { guard.arm(); }

    /** Units begun and not yet ended, on all threads: the patch's only cost while no unit runs is this read. */
    public static final AtomicInteger open = new AtomicInteger();

    private static final class Local {
        SpriteRenderState scratch;
        int unit = -1;
    }

    private static final ThreadLocal<Local> LOCAL = ThreadLocal.withInitial(Local::new);

    private record Segment(TextureDraw[] sprite, Style[] style) {}

    private static final ConcurrentHashMap<Integer, Segment> SEGMENTS = new ConcurrentHashMap<>();

    /** Draws made by this thread from here until end() are recorded as unit. */
    public static void begin(int unit) {
        Local l = LOCAL.get();
        if (l.unit >= 0) throw new IllegalStateException("recording unit " + l.unit);
        if (l.scratch == null) l.scratch = new SpriteRenderState(3);
        l.scratch.numSprites = 0;
        l.unit = unit;
        open.incrementAndGet();
    }

    /** Ends this thread's unit and keeps its draws for splice. */
    public static void end() {
        Local l = LOCAL.get();
        if (l.unit < 0) return;
        SpriteRenderState s = l.scratch;
        int n = s.numSprites;
        Segment seg = new Segment(Arrays.copyOf(s.sprite, n), Arrays.copyOf(s.style, n));
        Arrays.fill(s.sprite, 0, n, null);   // the segment owns them now: the scratch makes its own next time
        Arrays.fill(s.style, 0, n, null);
        s.numSprites = 0;
        SEGMENTS.put(l.unit, seg);
        l.unit = -1;
        open.decrementAndGet();
    }

    public static boolean active() { return LOCAL.get().unit >= 0; }

    /** The scratch state while this thread records, else null. */
    public static GenericSpriteRenderState state() {
        if (open.get() == 0) return null;
        Local l = LOCAL.get();
        return l.unit >= 0 ? l.scratch : null;
    }

    /** Appends the recorded units to state in unitOrder; each unit's segment is used once. */
    public static void splice(Object genericSpriteRenderState, int[] unitOrder) {
        var st = (GenericSpriteRenderState) genericSpriteRenderState;
        for (int unit : unitOrder) {
            Segment seg = SEGMENTS.remove(unit);
            if (seg == null) continue;
            for (int i = 0; i < seg.sprite.length; i++) {
                st.CheckSpriteSlots();   // room for one more
                st.sprite[st.numSprites] = seg.sprite[i];
                st.style[st.numSprites] = seg.style[i];
                st.numSprites++;
            }
        }
    }

    /** Test seam and cleanup: segments of units that were never spliced. */
    static void dropAll() { SEGMENTS.clear(); }

    // ---- devBakeRecordCheck ----

    static long checkedDraws, mismatches;

    /**
     * Runs the units serially on this thread, once straight into state and once recorded then spliced in the same order, and
     * compares the two draw lists field by field. state's list ends as the stock run left it.
     */
    public static int check(Object genericSpriteRenderState, Runnable[] units) {
        var st = (GenericSpriteRenderState) genericSpriteRenderState;
        int start = st.numSprites;
        for (Runnable u : units) u.run();
        return compareRerun(st, start, units);
    }

    /**
     * The units already ran straight into state from start on. Takes that list, cuts it back, runs the units again recorded and
     * spliced in order, and compares the two lists. state's list ends as the straight run left it (the recorded copy is dropped).
     */
    static int compareRerun(GenericSpriteRenderState st, int start, Runnable[] units) {
        int n = st.numSprites - start;
        TextureDraw[] keep = Arrays.copyOfRange(st.sprite, start, start + n);
        Style[] keepStyle = Arrays.copyOfRange(st.style, start, start + n);
        List<Object[]> stock = new ArrayList<>(n);
        for (int i = 0; i < n; i++) stock.add(snapshot(keep[i], keepStyle[i]));
        st.numSprites = start;
        int[] order = new int[units.length];
        for (int u = 0; u < units.length; u++) {
            order[u] = u;
            begin(u);
            try { units[u].run(); } finally { end(); }
        }
        splice(st, order);
        int got = st.numSprites - start;
        int bad = got == n ? 0 : 1;
        for (int i = 0; i < Math.min(n, got); i++)
            if (!Arrays.deepEquals(stock.get(i), snapshot(st.sprite[start + i], st.style[start + i]))) bad++;
        // the straight run's draws are the ones the game keeps
        for (int i = 0; i < n; i++) { st.numSprites = start + i; st.CheckSpriteSlots(); st.sprite[start + i] = keep[i]; st.style[start + i] = keepStyle[i]; }
        st.numSprites = start + n;
        checkedDraws += n;
        mismatches += bad;
        return bad;
    }

    private static final List<Field> FIELDS = new ArrayList<>();
    static {
        for (Field f : TextureDraw.class.getFields()) {
            if (Modifier.isStatic(f.getModifiers()) || f.getName().equals("future") || f.getName().equals("probe")) continue;
            FIELDS.add(f);
        }
    }

    /** Every public field's value (the drawer by class, as it holds the unit's own objects) plus the style's class. */
    private static Object[] snapshot(TextureDraw d, Style style) {
        Object[] v = new Object[FIELDS.size() + 1];
        try {
            for (int i = 0; i < v.length - 1; i++) {
                Object x = FIELDS.get(i).get(d);
                v[i] = FIELDS.get(i).getName().equals("drawer") && x != null ? x.getClass() : x;
            }
        } catch (IllegalAccessException e) { throw new IllegalStateException(e); }
        v[v.length - 1] = style == null ? null : style.getClass();
        return v;
    }

    private static boolean inCheck;

    /** OnEnter of renderFloor(IsoGridSquare): where the call's draws begin, or -1 when not checking. */
    public static int floorStart() {
        if (!guard.on || inCheck || active()) return -1;
        try { return zombie.core.SpriteRenderer.instance.states.getPopulatingActiveState().numSprites; }
        catch (Throwable t) { guard.fail(t); return -1; }
    }

    /** OnExit: run the same call again recorded, splice, compare. */
    public static void floorCheck(Object cell, zombie.iso.IsoGridSquare square, int start) {
        try {
            var st = zombie.core.SpriteRenderer.instance.states.getPopulatingActiveState();
            inCheck = true;
            try { compareRerun(st, start, new Runnable[] {() -> ((zombie.iso.fboRenderChunk.FBORenderCell) cell).renderFloor(square)}); }
            finally { inCheck = false; }
        } catch (Throwable t) { guard.fail(t); }
    }

    /** At world exit: the applied line, then the counts start over. */
    public static void report() {
        String line = line();
        checkedDraws = 0;
        mismatches = 0;
        if (line != null) Log.say(line);
    }

    static String line() {
        return checkedDraws == 0 && mismatches == 0 ? null : "devBakeRecordCheck: " + mismatches + " mismatches in " + checkedDraws + " draws";
    }
}
