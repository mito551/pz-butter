package pzbutter;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import zombie.core.Styles.Style;
import zombie.core.sprite.GenericSpriteRenderState;
import zombie.core.sprite.SpriteRenderState;
import zombie.core.textures.TextureDraw;

// TODO: Variant rounds (V-028)
/**
 * Per-thread draw recorder (Plan 38 pre Task 10.1, C-005). Between begin(unit) and end() every draw this thread makes goes to
 * the thread's own scratch state (SpriteRendererStates.getPopulatingActiveState answers it), so render code can run on a
 * worker. end() lifts the recorded TextureDraw and Style slots out as one segment; splice appends segments to the real state in
 * the order the caller names, so the draw list is the one a serial run would have made; postRender entries follow in the same
 * order. The state's own values that every draw bakes in (vertex colours, cutaway textures, wall shader: {@link #STATE}, map
 * ticket 04) are copied from the real state at begin(unit, main) and the last unit's end values go back at splice; a unit
 * that started from other values than a serial run would have given it counts as a state mismatch. The game also drops a GL
 * state command whose value its cache (GLState) already holds, so a recording thread dedupes against its own copy of that
 * cache ({@link #glSet}), seeded and carried the same way. devBakeRecordCheck
 * compares recorded+spliced with a direct run. Nothing here throws into the game.
 */
public final class DrawRecorder {
    private DrawRecorder() {}

    public static final Guard guard = Guard.auto("devBakeRecordCheck");

    /** Units begun and not yet ended, on all threads: the patch's only cost while no unit runs is this read. */
    public static final AtomicInteger open = new AtomicInteger();

    private static final class Local {
        SpriteRenderState scratch;
        int unit = -1;
        Object[] start;
        Object[] gl, glStart;
    }

    private static final ThreadLocal<Local> LOCAL = ThreadLocal.withInitial(Local::new);

    /** One unit's draws, postRender entries, and its state values at start and end (null when begun without a main state). */
    private record Segment(TextureDraw[] sprite, Style[] style, TextureDraw[] post, Object[] start, Object[] end,
                           Object[] glStart, Object[] glEnd) {}

    /** The game's GL state cache: one object per GL state, each with the value it last emitted and a dirty flag. */
    static final class Gl {
        static final Object[] STATES;
        private static final Field CURRENT, DIRTY;
        private static final java.lang.reflect.Method NEW, EMIT, COPY;
        static {
            Object[] s = new Object[0];
            Field cur = null, dirty = null;
            java.lang.reflect.Method make = null, emit = null, copy = null;
            try {
                Class<?> base = Class.forName("zombie.core.opengl.IOpenGLState"), value = Class.forName("zombie.core.opengl.IOpenGLState$Value");
                cur = base.getDeclaredField("currentValue");
                dirty = base.getDeclaredField("dirty");
                make = base.getDeclaredMethod("defaultValue");
                emit = base.getDeclaredMethod("Set", value);
                copy = value.getMethod("set", value);
                cur.setAccessible(true); dirty.setAccessible(true); make.setAccessible(true); emit.setAccessible(true); copy.setAccessible(true);
                List<Object> all = new ArrayList<>();
                for (Field f : Class.forName("zombie.core.opengl.GLState").getFields())
                    if (base.isAssignableFrom(f.getType())) all.add(f.get(null));
                s = all.toArray();
            } catch (Throwable t) {
                Log.say("devBakeRecordCheck: GL state cache not reachable, not carried: " + t);
            }
            STATES = s; CURRENT = cur; DIRTY = dirty; NEW = make; EMIT = emit; COPY = copy;
        }

        static int index(Object state) {
            for (int i = 0; i < STATES.length; i++) if (STATES[i] == state) return i;
            return -1;
        }

        private static Object copy(Object state, Object v) throws ReflectiveOperationException {
            Object c = NEW.invoke(state);
            COPY.invoke(c, v);
            return c;
        }

        /** The cache's values; null where the state is dirty (the next set emits whatever it is). */
        static Object[] snapshot() {
            Object[] v = new Object[STATES.length];
            try {
                for (int i = 0; i < v.length; i++)
                    if (!DIRTY.getBoolean(STATES[i])) v[i] = copy(STATES[i], CURRENT.get(STATES[i]));
            } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
            return v;
        }

        /** Makes the cache hold v, emitting nothing. */
        static void apply(Object[] v) {
            try {
                for (int i = 0; i < v.length; i++) {
                    if (v[i] != null) COPY.invoke(CURRENT.get(STATES[i]), v[i]);
                    DIRTY.setBoolean(STATES[i], v[i] == null);
                }
            } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        }
    }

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
        l.glStart = main == null ? null : Gl.snapshot();
        l.gl = l.glStart == null ? new Object[Gl.STATES.length] : l.glStart.clone();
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
            l.start, l.start == null ? null : values(s), l.glStart, l.gl);
        s.postRender.clear();
        Arrays.fill(s.sprite, 0, n, null);   // the segment owns them now: the scratch makes its own next time
        Arrays.fill(s.style, 0, n, null);
        s.numSprites = 0;
        SEGMENTS.put(l.unit, seg);
        l.unit = -1;
        open.decrementAndGet();
    }

    public static boolean active() { return LOCAL.get().unit >= 0; }

    /**
     * IOpenGLState.set on a recording thread: the same test the game makes, against this unit's copy of the cache, which the
     * other threads do not write. True when handled here (stock must not run).
     */
    @Guarded(value = "guard", orElse = "false")
    public static boolean glSet(Object state, Object value) {
        if (open.get() == 0) return false;
        Local l = LOCAL.get();
        if (l.unit < 0) return false;
        int i = Gl.index(state);
        if (i < 0) return false;
        if (l.gl[i] != null && value.equals(l.gl[i])) return true;
        try {
            l.gl[i] = Gl.copy(state, value);
            Gl.EMIT.invoke(state, value);
        } catch (ReflectiveOperationException e) { throw new IllegalStateException(e); }
        return true;
    }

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
        Object[] expect = null, expectGl = null;
        for (int unit : unitOrder) {
            Segment seg = SEGMENTS.remove(unit);
            if (seg == null) continue;
            if (seg.start != null) {
                if (expect == null) expect = values(st);
                if (!Arrays.equals(expect, seg.start)) stateMismatches++;
                expect = seg.end;
            }
            if (seg.glStart != null) {
                if (expectGl == null) expectGl = Gl.snapshot();
                if (!Arrays.equals(expectGl, seg.glStart)) stateMismatches++;
                expectGl = seg.glEnd;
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
        if (expectGl != null) Gl.apply(expectGl);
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
        int start = freshSlots(st);
        Object[] gl = Gl.snapshot();
        for (Runnable u : units) u.run();
        return compareRerun(st, start, units, gl);
    }

    /**
     * Empties the free slots, so both runs write into new ones, and returns where they begin. A GL command sets only its own fields and leaves
     * the rest from the slot's last use (a letter's corners and texture): 91 % of the draws "differed" by that alone (2026-12-28).
     */
    private static int freshSlots(GenericSpriteRenderState st) {
        Arrays.fill(st.sprite, st.numSprites, st.sprite.length, null);
        return st.numSprites;
    }

    /**
     * The units already ran straight into state from start on. Takes that list, cuts it back, runs the units again recorded and
     * spliced in order, and compares the two lists. state's list ends as the straight run left it (the recorded copy is dropped).
     * gl is the GL state cache as it was before the straight run: the rerun must start from it, or it drops commands.
     */
    static int compareRerun(GenericSpriteRenderState st, int start, Runnable[] units, Object[] gl) {
        int n = st.numSprites - start;
        TextureDraw[] keep = Arrays.copyOfRange(st.sprite, start, start + n);
        Style[] keepStyle = Arrays.copyOfRange(st.style, start, start + n);
        List<Object[]> stock = new ArrayList<>(n);
        for (int i = 0; i < n; i++) stock.add(snapshot(keep[i], keepStyle[i]));
        st.numSprites = start;
        Gl.apply(gl);
        int[] order = new int[units.length];
        for (int u = 0; u < units.length; u++) {
            order[u] = u;
            begin(u, st);
            try { units[u].run(); } finally { end(); }
        }
        splice(st, order);
        int got = st.numSprites - start;
        int bad = got == n ? 0 : 1;
        for (int i = 0; i < Math.min(n, got); i++) {
            Object[] mine = snapshot(st.sprite[start + i], st.style[start + i]);
            if (Arrays.deepEquals(stock.get(i), mine)) continue;
            bad++;
            if (KINDS.size() < 12) {
                String[] d = differing(stock.get(i), mine);
                if (KINDS.add(d[0])) Log.say("devBakeRecordCheck: draw " + i + " of " + n + "/" + got + " differs: " + d[1]);
            }
        }
        if (got != n && explained < 24) { explained++; Log.say("devBakeRecordCheck: straight " + n + " draws, recorded " + got); }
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

    /** One draw of each kind is logged, the kind being which fields differ, so a mismatch count can be traced to its causes. */
    private static final Set<String> KINDS = new HashSet<>();
    private static int explained;

    /** {names of the differing fields, the same with both values}. */
    private static String[] differing(Object[] a, Object[] b) {
        StringBuilder s = new StringBuilder(), names = new StringBuilder();
        for (int i = 0; i < a.length; i++) {
            if (Arrays.deepEquals(new Object[] {a[i]}, new Object[] {b[i]})) continue;
            String f = i < FIELDS.size() ? FIELDS.get(i).getName() : "style";
            names.append(f).append(' ');
            s.append(f).append('=').append(show(a[i])).append('/').append(show(b[i])).append(' ');
        }
        return new String[] {names.toString(), s.toString().trim()};
    }

    private static String show(Object x) {
        String s = x instanceof float[] f ? Arrays.toString(f) : x instanceof int[] n ? Arrays.toString(n) : String.valueOf(x);
        return s.length() > 40 ? s.substring(0, 40) : s;
    }

    private static boolean inCheck;
    private static Object[] floorGl;

    /** OnEnter of renderFloor(IsoGridSquare): where the call's draws begin, or -1 when not checking. */
    public static int floorStart() {
        if (!guard.on || inCheck || active()) return -1;
        try {
            floorGl = Gl.snapshot();
            return freshSlots(zombie.core.SpriteRenderer.instance.states.getPopulatingActiveState());
        }
        catch (Throwable t) { guard.fail(t); return -1; }
    }

    /** OnExit: run the same call again recorded, splice, compare. */
    @Guarded("guard")
    public static void floorCheck(Object cell, zombie.iso.IsoGridSquare square, int start) {
        var st = zombie.core.SpriteRenderer.instance.states.getPopulatingActiveState();
        inCheck = true;
        try { compareRerun(st, start, new Runnable[] {() -> ((zombie.iso.fboRenderChunk.FBORenderCell) cell).renderFloor(square)}, floorGl); }
        finally { inCheck = false; }
    }

    private static final java.lang.invoke.MethodHandle OBJECT = Game.method(zombie.iso.fboRenderChunk.FBORenderCell.class, "renderMinusFloor_NotDoorOrWall",
        java.lang.invoke.MethodType.methodType(void.class, zombie.iso.IsoObject.class));
    static long passObjects, passPlain, passDraws, passBad;

    /** OnEnter of renderMinusFloor_NotDoorOrWall: the see-through pass's own check (Task 2.9), only for objects a worker may draw; else -1. */
    public static int objectStart(Object cell, zombie.iso.IsoObject o) {
        if (!guard.on || inCheck || active() || !((zombie.iso.fboRenderChunk.FBORenderCell) cell).renderTranslucentOnly) return -1;
        try {
            passObjects++;
            if (!pzbutter.bakes.TileRecord.plain(o, zombie.iso.IsoCamera.frameState.playerIndex)) return -1;
            passPlain++;
            return floorStart();
        }
        catch (Throwable t) { guard.fail(t); return -1; }
    }

    /** OnExit: the same object drawn again recorded, spliced, compared. */
    @Guarded("guard")
    public static void objectCheck(Object cell, zombie.iso.IsoObject o, int start) {
        var st = zombie.core.SpriteRenderer.instance.states.getPopulatingActiveState();
        long draws = checkedDraws;
        inCheck = true;
        try {
            passBad += compareRerun(st, start, new Runnable[] {() -> {
                try { OBJECT.invoke((zombie.iso.fboRenderChunk.FBORenderCell) cell, o); }
                catch (Throwable t) { throw new IllegalStateException(t); }
            }}, floorGl);
        } finally { inCheck = false; }
        passDraws += checkedDraws - draws;
    }

    /** At world exit: the applied line, then the counts start over. */
    public static void report() {
        String line = line();
        if (passObjects > 0) Log.say("devBakeRecordCheck, see-through pass: " + passBad + " mismatches in " + passDraws + " draws; "
            + passPlain + " of " + passObjects + " objects may be drawn by a worker");
        passObjects = passPlain = passDraws = passBad = 0;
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
