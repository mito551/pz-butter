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
 * the order the caller names, so the draw list is the one a serial run would have made; postRender entries follow in the same
 * order. The state's own values that every draw bakes in (vertex colours, cutaway textures, wall shader: {@link #STATE}, map
 * ticket 04) are copied from the real state at begin(unit, main) and the last unit's end values go back at splice; a unit
 * that started from other values than a serial run would have given it counts as a state mismatch. devBakeRecordCheck
 * compares recorded+spliced with a direct run. Nothing here throws into the game.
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
        Object[] start;
    }

    private static final ThreadLocal<Local> LOCAL = ThreadLocal.withInitial(Local::new);

    /** One unit's draws, postRender entries, and its state values at start and end (null when begun without a main state). */
    private record Segment(TextureDraw[] sprite, Style[] style, TextureDraw[] post, Object[] start, Object[] end) {}

    /** GenericSpriteRenderState's private values that render(...) bakes into each draw; written only by their set/clear methods. */
    static final Field[] STATE = stateFields();

    private static Field[] stateFields() {
        String[] n = {"useVertColorsArray", "texture2Color0", "texture2Color1", "texture2Color2", "texture2Color3",
            "wallShaderTexRender", "texture1Cutaway", "texture1CutawayX", "texture1CutawayY", "texture1CutawayW",
            "texture1CutawayH", "texture2Cutaway"};
        try {
            Field[] f = new Field[n.length];
            for (int i = 0; i < n.length; i++) { f[i] = GenericSpriteRenderState.class.getDeclaredField(n[i]); f[i].setAccessible(true); }
            return f;
        } catch (Throwable t) {
            Log.say("devBakeRecordCheck: state values not reachable, not carried: " + t);
            return new Field[0];
        }
    }

    static Object[] values(GenericSpriteRenderState s) {
        Object[] v = new Object[STATE.length];
        try { for (int i = 0; i < v.length; i++) v[i] = STATE[i].get(s); } catch (IllegalAccessException e) { throw new IllegalStateException(e); }
        return v;
    }

    static void setValues(GenericSpriteRenderState s, Object[] v) {
        try { for (int i = 0; i < v.length; i++) STATE[i].set(s, v[i]); } catch (IllegalAccessException e) { throw new IllegalStateException(e); }
    }

    private static final ConcurrentHashMap<Integer, Segment> SEGMENTS = new ConcurrentHashMap<>();

    /** Draws made by this thread from here until end() are recorded as unit; the state values are not carried. */
    public static void begin(int unit) { begin(unit, null); }

    /**
     * As begin(unit), starting from main's state values. Read main where nothing writes it at the same time (the thread that
     * owns it, before handing the unit out).
     */
    public static void begin(int unit, GenericSpriteRenderState main) {
        Local l = LOCAL.get();
        if (l.unit >= 0) throw new IllegalStateException("recording unit " + l.unit);
        if (l.scratch == null) l.scratch = new SpriteRenderState(3);
        l.scratch.numSprites = 0;
        l.scratch.postRender.clear();
        l.start = null;
        if (main != null) { l.start = values(main); setValues(l.scratch, l.start); }
        l.unit = unit;
        open.incrementAndGet();
    }

    /** Ends this thread's unit and keeps its draws for splice. */
    public static void end() {
        Local l = LOCAL.get();
        if (l.unit < 0) return;
        SpriteRenderState s = l.scratch;
        int n = s.numSprites;
        Segment seg = new Segment(Arrays.copyOf(s.sprite, n), Arrays.copyOf(s.style, n), s.postRender.toArray(new TextureDraw[0]),
            l.start, l.start == null ? null : values(s));
        s.postRender.clear();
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

    static long stateMismatches;

    /**
     * Appends the recorded units to state in unitOrder; each unit's segment is used once. A unit that carried state values
     * must have started from the values the units before it left (else one state mismatch); state ends with the last ones.
     */
    public static void splice(Object genericSpriteRenderState, int[] unitOrder) {
        var st = (GenericSpriteRenderState) genericSpriteRenderState;
        Object[] expect = null;
        for (int unit : unitOrder) {
            Segment seg = SEGMENTS.remove(unit);
            if (seg == null) continue;
            if (seg.start != null) {
                if (expect == null) expect = values(st);
                if (!Arrays.equals(expect, seg.start)) stateMismatches++;
                expect = seg.end;
            }
            java.util.Collections.addAll(st.postRender, seg.post);
            for (int i = 0; i < seg.sprite.length; i++) {
                st.CheckSpriteSlots();   // room for one more
                st.sprite[st.numSprites] = seg.sprite[i];
                st.style[st.numSprites] = seg.style[i];
                st.numSprites++;
            }
        }
        if (expect != null) setValues(st, expect);
    }

    /** Test seam and cleanup: segments of units that were never spliced. */
    static void dropAll() { SEGMENTS.clear(); }

    // ---- devBakeRecordCheck ----

    static long checkedDraws, mismatches;
    private static final int EXPLAIN_MAX = 8;   // how many differences get a log line each
    private static int explained;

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
            begin(u, st);
            try { units[u].run(); } finally { end(); }
        }
        splice(st, order);
        int got = st.numSprites - start;
        int bad = got == n ? 0 : 1;
        if (got != n && explained < EXPLAIN_MAX) { explained++; Log.say("devBakeRecordCheck: draw count differs, straight " + n + " recorded " + got); }
        for (int i = 0; i < Math.min(n, got); i++) {
            Object[] a = stock.get(i), b = snapshot(st.sprite[start + i], st.style[start + i]);
            if (Arrays.deepEquals(a, b)) continue;
            bad++;
            if (explained < EXPLAIN_MAX) {
                explained++;
                for (int k = 0; k < a.length; k++)
                    if (!java.util.Objects.deepEquals(a[k], b[k])) {
                        Log.say("devBakeRecordCheck: draw " + i + " differs in " + (k < FIELDS.size() ? FIELDS.get(k).getName() : "style") + ": straight " + a[k] + " recorded " + b[k]);
                        break;
                    }
            }
        }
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
    @Guarded("guard")
    public static void floorCheck(Object cell, zombie.iso.IsoGridSquare square, int start) {
        var st = zombie.core.SpriteRenderer.instance.states.getPopulatingActiveState();
        inCheck = true;
        try { compareRerun(st, start, new Runnable[] {() -> ((zombie.iso.fboRenderChunk.FBORenderCell) cell).renderFloor(square)}); }
        finally { inCheck = false; }
    }

    /** At world exit: the applied line, then the counts start over. */
    public static void report() {
        String line = line();
        checkedDraws = 0;
        mismatches = 0;
        stateMismatches = 0;
        if (line != null) Log.say(line);
        else if (guard.on) Log.say("devBakeRecordCheck: 0 mismatches in 0 draws, 0 state mismatches");   // on but nothing checked: say so, silence reads as not run
    }

    static String line() {
        return checkedDraws == 0 && mismatches == 0 && stateMismatches == 0 ? null
            : "devBakeRecordCheck: " + mismatches + " mismatches in " + checkedDraws + " draws, " + stateMismatches + " state mismatches";
    }
}
