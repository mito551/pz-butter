package pzbutter;

import java.lang.invoke.VarHandle;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Consumer;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiFunction;

import se.krka.kahlua.integration.expose.caller.AbstractCaller;
import se.krka.kahlua.integration.expose.caller.MethodCaller;
import se.krka.kahlua.vm.KahluaTable;
import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.core.SpriteRenderer;
import zombie.core.opengl.GLState;
import zombie.core.sprite.GenericSpriteRenderState;
import zombie.core.textures.TextureDraw;
import zombie.entity.components.fluids.FluidContainer;
import zombie.gameStates.IngameState;
import zombie.input.Mouse;
import zombie.GameWindow;
import zombie.inventory.InventoryItem;
import zombie.ui.UIElement;
import zombie.ui.UIManager;

/**
 * uiRetained (Plan 3c): a top-level UI window that read nothing new since its last render is drawn from the draw list
 * recorded then. While a top-level render is open, everything it reads (Lua table reads, Java getters, item icons)
 * goes into that window's record, children included; the next frame re-reads all of it, and replays only when every
 * value is the same. Only the main thread; a window nested in another is part of the outer record.
 *
 * Known limit (Plan 18 B-D3-2): the read set sees table reads (KahluaTableImpl.rawget/rawset/iterator) and Java
 * calls, not Lua upvalues — a render that draws from a file-level `local` changed elsewhere in Lua reads nothing
 * new and replays stale state. No such vanilla render; a full Lua-hooking rewrite would close it (Plan 3c Task 6).
 * shortcut: upvalues stay outside the read set; upgrade when a shipped mod window proves to hit it.
 */
final class UiRetain {
    static final Guard guard = new Guard("uiRetained");
    static final Guard check = new Guard("uiRetainCheck");
    private static final String[] TARGETS = {"zombie.ui.UIElement", "zombie.ui.UIManager", "zombie.core.Core",
        "zombie.core.opengl.GLState", "zombie.core.logger.ExceptionLogger", "zombie.core.textures.Texture",
        "zombie.inventory.InventoryItem", "se.krka.kahlua.integration.expose.caller.MethodCaller",
        "se.krka.kahlua.integration.expose.ReturnValues", "se.krka.kahlua.stdlib.OsLib", "se.krka.kahlua.stdlib.RandomLib"};
    private static final Object[] NO_ARGS = new Object[0];

    /** guard.on || check.on, kept in sync: the one check every hook path starts with. */
    static boolean any;
    /** True while a recorded top-level render is open: the note paths do work only then. Main thread writes it. */
    static boolean noting;
    /** True while verification re-reads: nothing is noted. */
    static boolean suspended;
    /** uiRetainedChildren: every element entered gets its own record, with its children as segments (Task 5). */
    static boolean children;
    /** uiRetainedChildren: a child whose fresh render averages under this many ns is not recorded (0 = record every child). */
    static long cheapNs;
    /** uiRetainedChildLearned: once a child's check has been timed, it is recorded only when its render costs more than the check. */
    static boolean cheapLearned;
    /** uiDepsKeyIndex: a read set keeps each (table, key) once, found through a per-table key index. */
    static boolean keyIndex;
    /** uiAnimate: a window whose last redraw differed from the one before keeps redrawing, unchecked, for 100 ms. */
    static boolean animate;
    /** The clock the motion rules read; tests replace it. */
    static java.util.function.LongSupplier clock = System::nanoTime;
    static final long MOTION_NS = 100_000_000L;
    /** uiSlack: hover- and motion-driven redraws wait for room before the frame cap; the stock UI interval is the floor. */
    static boolean slack;
    static final long STOCK_NS = 1_000_000_000L / 60;
    /** uiMoveReplay: a top-level window that learned its picture does not change with its place is drawn shifted while it moves. */
    static boolean moveReplay;
    static long statMoved;
    private static int openMove;   // Geometry.moveKind of the open render against the record it replaces
    private static double openDx, openDy;
    /** Time left before the frame cap in ns (negative: past it), or Long.MAX_VALUE with no cap in force; tests replace it. */
    static java.util.function.LongSupplier roomNs = () -> SlackWork.active() ? SlackWork.roomNs(clock.getAsLong()) : Long.MAX_VALUE;
    /** uiSlackBudget=ema: the budget comes from the base-work EMA (Plan 31 J3) instead of the plain room before the cap. */
    static boolean emaBudget;
    /** The frame cap interval in ns, 0 with none; tests replace it. */
    static java.util.function.LongSupplier capNs = SlackWork::capNs;
    static final Budget budget = new Budget();
    static long frameBudget;
    private static long uiFrameStartNs, freshNs, lastFreshNs;
    private static long spent;   // estimated cost of the redraws granted this UI frame

    /**
     * Base-work and overhead EMAs (weight 1/8, seeded by their first sample). Base: the game step minus the fresh UI render time
     * in it. Overhead: a UI frame's own time minus its fresh renders. The budget for hover redraws: capped, 0.85 of the cap minus
     * both; uncapped, a fifth of the base minus the overhead; 0 until a base sample exists (only floor renders run).
     */
    static final class Budget {
        private double base, over;
        private boolean haveBase, haveOver;

        void step(long stepNs, long freshNs) {
            double x = Math.max(0, stepNs - freshNs);
            base = haveBase ? base + (x - base) / 8 : x;
            haveBase = true;
        }

        void uiFrame(long frameNs, long freshNs) {
            double x = Math.max(0, frameNs - freshNs);
            over = haveOver ? over + (x - over) / 8 : x;
            haveOver = true;
        }

        long budgetNs(long capNs) {
            if (!haveBase) return 0;
            return (long) (capNs > 0 ? capNs * 0.85 - base - over : base / 5 - over);
        }

        boolean sampled() { return haveBase; }
    }
    static long statDenied;
    /** True while the UI draws in the game (not a menu); tests replace it. */
    static java.util.function.BooleanSupplier playing = () -> GameWindow.states.current instanceof IngameState;
    /** How a replayed parent renders a child: the stock render, which enters the hook again; tests replace it. */
    static Consumer<UIElement> renderChild = UIElement::render;

    private static final AtomicLong EPOCH = new AtomicLong();
    private static Set<String> excluded = Set.of();
    private static boolean modsToo = true;

    // the open top-level render (main thread)
    private static Object root;
    private static Record rec;
    private static int depth;
    private static GenericSpriteRenderState openState;
    private static int openFrom;
    private static UiSlice checkSlice;
    private static long openNs;   // uiSlack: clock reading when the open top-level render began
    private static UiSlice motionPrior;   // uiAnimate: the kept picture the open render is compared with
    private static final Call[] pending = new Call[64];
    private static int callDepth;

    private static final Map<Object, Record> records = new WeakHashMap<>();
    private static final Map<Object, CallInfo> infos = new IdentityHashMap<>();
    private static long seenEpoch;
    private static int uiFrame;
    private static final int PRUNE_EVERY = 600;
    private static Object lastState;
    private static int lastPlayers = -1, lastW, lastH;

    private UiRetain() {}

    // ---- bound members ----

    private static final class F {
        static final VarHandle STENCIL = Game.staticField(UIElement.class, "stencilLevel", int.class);
        static final VarHandle CLIPPED = Game.field(UIElement.class, "renderClippedChildren", boolean.class);
    }

    static void init() {
        UiWrites.init();
        handles = Settings.flag("uiRetainHandles");
        opaqueBackoff = Settings.flag("uiOpaqueBackoff");
        boolean want = Settings.flag("uiRetained");
        if (want && !Settings.flag("uiVerify")) {
            Log.say("uiRetained needs uiVerify=true; uiRetained off");
            want = false;
        }
        boolean diag = Settings.flag("uiRetainCheck");
        excluded = parseNames(Settings.text("uiRetainExclude"));
        excluded.addAll(ALWAYS_LIVE);
        modsToo = Settings.flag("uiRetainedMods");
        boolean ready = true;
        if (want || diag) ready = F.STENCIL != null && F.CLIPPED != null && KahluaRuntime.hasCallerHandles();
        if (!ready) Log.say("uiRetained: game members missing; off");
        guard.on = want && ready;
        check.on = diag && ready;
        any = guard.on || check.on;
        children = any && Settings.flag("uiRetainedChildren");
        cheapNs = children && !check.on ? Settings.num("uiRetainedChildCheapUs") * 1000L : 0;   // the check covers every child
        cheapLearned = cheapNs > 0 && Settings.flag("uiRetainedChildLearned");
        keyIndex = any && Settings.flag("uiDepsKeyIndex");
        animate = guard.on && Settings.flag("uiAnimate");
        slack = guard.on && Settings.flag("uiSlack");
        emaBudget = slack && "ema".equals(Settings.text("uiSlackBudget"));
        moveReplay = guard.on && Settings.flag("uiMoveReplay");
        if (guard.on || check.on) for (String c : TARGETS) Main.classPresent(c);
    }

    // ---- pure cores ----

    /** == ; else equals for Double, Float, Integer, Long, Boolean and String of the same class; else false. */
    static boolean same(Object a, Object b) {
        if (a == b) return true;
        if (a == null || b == null) return false;
        Class<?> c = a.getClass();
        if (c != b.getClass()) return false;
        return (c == Double.class || c == String.class || c == Boolean.class || c == Integer.class || c == Float.class
            || c == Long.class) && a.equals(b);
    }

    /**
     * Everything one window read from Lua tables: (table, key, value) in read order. With uiDepsKeyIndex a (table, key)
     * pair is kept once (its first value): each table has a slot of the keys seen, searched linearly below INDEX_AT
     * keys and through an open-addressing index from there. The kept entries are the same with or without the index.
     */
    static final class ReadSet {
        static final int INDEX_AT = 4;
        private static final Object NO_TABLE = new Object();

        private final boolean dedupe;
        private final int indexAt;
        // every kept entry, in order
        private Object[] tables = new Object[16], keys = new Object[16], values = new Object[16];
        /** The table's write count when the read was recorded (uiWriteCounter), -1 when not counted. */
        private int[] writes = new int[16];
        /** A table was read that cannot be watched: the quiet epoch says nothing about this set. */
        boolean untracked;
        private int size;
        // per-table state, looked up by identity through a small open-addressing table
        private Object[] idTab = new Object[16];
        private int[] idState = new int[16];
        private int idCount;
        private State[] states = new State[8];
        private int nStates;
        // 1-slot MRU cache: consecutive Lua reads often target the same table (e.g. `self`).
        private Object lastTable = NO_TABLE;
        private State lastState;
        /** True while every recorded table had a single non-negative write count throughout this render (enables O(nStates) stillSame). */
        private boolean allTablesCounted = true;

        ReadSet() { this(UiRetain.keyIndex, INDEX_AT); }

        /** dedupe: keep each (table, key) once. indexAt: keys in a slot before it builds its index (MAX_VALUE: never). */
        ReadSet(boolean dedupe, int indexAt) {
            this.dedupe = dedupe;
            this.indexAt = indexAt;
        }

        void add(Object table, Object key, Object value) {
            if (dedupe) {
                State st = stateFor(table);
                if (st.contains(key)) return;
                append(table, key, value, st);
                st.addKey(key, indexAt);
                return;
            }
            append(table, key, value, null);
        }

        /** True when every read gives the value it gave when recorded. */
        boolean stillSame(BiFunction<Object, Object, Object> read) {
            // Fast path: when every read table had a consistent write count during render, verify O(nStates) tables instead of O(size) reads.
            if (dedupe && allTablesCounted && nStates > 0 && UiWrites.active) {
                State[] sts = states;
                boolean allUnchanged = true;
                for (int i = 0, m = nStates; i < m; i++) {
                    State st = sts[i];
                    if (UiWrites.readFast(st.table) != st.snapWrite) { allUnchanged = false; break; }
                }
                if (allUnchanged) return true;
            }
            Object[] ts = tables, ks = keys, vs = values;
            int[] ws = writes;
            for (int i = 0, n = size; i < n; i++) {
                int w = ws[i];
                if (w >= 0 && UiWrites.readFast(ts[i]) == w) continue;   // no write changed this table since the read
                if (!same(vs[i], read.apply(ts[i], ks[i]))) return false;
            }
            return true;
        }

        int size() { return size; }
        Object tableAt(int i) { return tables[i]; }
        Object keyAt(int i) { return keys[i]; }
        Object valueAt(int i) { return values[i]; }

        boolean indexed(Object table) {
            if (!dedupe) return false;
            int i = findState(table);
            return i >= 0 && states[i].indexed;
        }

        void clear() {
            Arrays.fill(tables, 0, size, null);   // the record must not keep Lua tables and values alive
            Arrays.fill(keys, 0, size, null);
            Arrays.fill(values, 0, size, null);
            size = 0;
            Arrays.fill(idTab, null);
            idCount = 0;
            for (int i = 0; i < nStates; i++) states[i].reset();
            nStates = 0;
            lastTable = NO_TABLE;
            lastState = null;
            allTablesCounted = true;
            untracked = false;
        }

        private void append(Object table, Object key, Object value, State st) {
            int sz = size;
            if (sz == tables.length) {
                int n = sz * 2;
                tables = Arrays.copyOf(tables, n);
                keys = Arrays.copyOf(keys, n);
                values = Arrays.copyOf(values, n);
                writes = Arrays.copyOf(writes, n);
            }
            tables[sz] = table;
            keys[sz] = key;
            values[sz] = value;
            int w = UiWrites.snapshot(table);
            writes[sz] = w;
            if (st != null) {
                if (w < 0) { st.snapWrite = -1; allTablesCounted = false; }
                else if (st.n == 0) st.snapWrite = w;
                else if (st.snapWrite != w) { st.snapWrite = -1; allTablesCounted = false; }
            } else {
                allTablesCounted = false;
                if (UiWrites.epochOn && !UiWrites.watcher.test(table)) untracked = true;
            }
            size = sz + 1;
        }

        private int findState(Object table) {
            Object tk = table != null ? table : NO_TABLE;
            int mask = idTab.length - 1;
            int s = System.identityHashCode(tk) & mask, step = 0;
            while (idTab[s] != null) {
                if (idTab[s] == tk) return idState[s];
                step++;
                s = (s + step) & mask;
            }
            return -1;
        }

        private State stateFor(Object table) {
            Object tk = table != null ? table : NO_TABLE;
            if (tk == lastTable && lastState != null) return lastState;
            int i = findState(table);
            if (i >= 0) {
                State st = states[i];
                lastTable = tk; lastState = st;
                return st;
            }
            if (nStates == states.length) states = Arrays.copyOf(states, nStates * 2);
            State st = states[nStates];
            if (st == null) states[nStates] = st = new State();
            st.table = table;
            // Mark watched once per distinct table instead of once per read from that table.
            if (UiWrites.epochOn && !UiWrites.watcher.test(table)) untracked = true;
            placeId(tk, nStates);
            nStates++;
            idCount++;
            if (idCount * 2 > idTab.length) rehashId();
            lastTable = tk; lastState = st;
            return st;
        }

        private void placeId(Object tk, int stateIdx) {
            int mask = idTab.length - 1;
            int s = System.identityHashCode(tk) & mask, step = 0;
            while (idTab[s] != null) {
                step++;
                s = (s + step) & mask;
            }
            idTab[s] = tk;
            idState[s] = stateIdx;
        }

        private void rehashId() {
            Object[] oldTab = idTab;
            int[] oldState = idState;
            idTab = new Object[oldTab.length * 2];
            idState = new int[oldTab.length * 2];
            for (int i = 0; i < oldTab.length; i++) {
                if (oldTab[i] == null) continue;
                int mask = idTab.length - 1;
                int s = System.identityHashCode(oldTab[i]) & mask, step = 0;
                while (idTab[s] != null) {
                    step++;
                    s = (s + step) & mask;
                }
                idTab[s] = oldTab[i];
                idState[s] = oldState[i];
            }
        }

        /** Keys of one table in order, plus its hash index once it has reached indexAt keys. */
        private static final class State {
            Object table;
            int snapWrite = -1;
            Object[] keys = new Object[8];
            int n;
            boolean indexed;
            // index slots hold the key objects themselves; null = empty. Kept all-null while not indexed.
            Object[] slots;
            int icount;

            void reset() {
                table = null;
                snapWrite = -1;
                Arrays.fill(keys, 0, n, null);   // a Lua table used as a key must not stay reachable
                n = 0;
                if (indexed) {
                    Arrays.fill(slots, null);
                    indexed = false;
                }
                icount = 0;
            }

            boolean contains(Object k) {
                if (indexed) {
                    if (k instanceof String) return containsString((String) k);
                    if (indexable(k)) return containsIndexed(k);
                }
                Object[] ks = keys;
                for (int j = 0, len = n; j < len; j++) {
                    Object e = ks[j];
                    if (e == k || same(e, k)) return true;
                }
                return false;
            }

            private boolean containsString(String k) {
                Object[] sl = slots;
                int mask = sl.length - 1;
                int h = k.hashCode();
                int s = (h ^ (h >>> 16)) & mask;
                Object e = sl[s];
                if (e == k) return true;
                while (e != null) {
                    if (e == k || (e instanceof String && k.equals(e))) return true;
                    s = (s + 1) & mask;
                    e = sl[s];
                }
                return false;
            }

            void addKey(Object k, int indexAt) {
                if (n == keys.length) keys = Arrays.copyOf(keys, n * 2);
                keys[n++] = k;
                if (indexed) {
                    if (indexable(k)) insert(k);
                } else if (n >= indexAt) {
                    build();
                }
            }

            private void build() {
                if (slots == null) slots = new Object[8];
                for (int j = 0; j < n; j++) if (indexable(keys[j])) insert(keys[j]);
                indexed = true;
            }

            private boolean containsIndexed(Object k) {
                Object[] sl = slots;
                int mask = sl.length - 1;
                int h = k.hashCode();
                int s = (h ^ (h >>> 16)) & mask;
                while (true) {
                    Object e = sl[s];
                    if (e == null) return false;
                    if (e == k || same(e, k)) return true;
                    s = (s + 1) & mask;
                }
            }

            private void insert(Object k) {
                if ((icount + 1) * 2 > slots.length) grow();
                place(slots, k);
                icount++;
            }

            private void grow() {
                Object[] old = slots;
                slots = new Object[old.length * 2];
                for (Object e : old) if (e != null) place(slots, e);
            }

            private static void place(Object[] arr, Object k) {
                int mask = arr.length - 1;
                int h = k.hashCode();
                int s = (h ^ (h >>> 16)) & mask;
                while (arr[s] != null) s = (s + 1) & mask;
                arr[s] = k;
            }

            /** Only String/Double/Integer/Long/Float/Boolean can be found through the index. */
            private static boolean indexable(Object k) {
                if (k instanceof String) return true;
                if (k == null) return false;
                Class<?> c = k.getClass();
                return c == Double.class || c == Integer.class || c == Long.class
                    || c == Float.class || c == Boolean.class;
            }

            /** murmur3 fmix32 finalizer. */
            private static int mix(int h) {
                h ^= h >>> 16;
                h *= 0x85ebca6b;
                h ^= h >>> 13;
                h *= 0xc2b2ae35;
                h ^= h >>> 16;
                return h;
            }
        }
    }

    /** What decides whether an element draws the same pictures: its own and its parent's place, size, clip and children. */
    static final class Geometry {
        double absX, absY, width, height, xScroll, yScroll, y, pAbsY, pHeight;
        int maxDrawHeight, pMaxDraw, kids, kidsHash;
        boolean visible, enabled, hasParent, pClipped;

        static Geometry of(UIElement e) {
            Geometry g = new Geometry();
            g.absX = d(e.getAbsoluteX());
            g.absY = d(e.getAbsoluteY());
            g.width = d(e.getWidth());
            g.height = d(e.getHeight());
            g.xScroll = d(e.getXScroll());
            g.yScroll = d(e.getYScroll());
            g.y = e.y;
            g.maxDrawHeight = e.maxDrawHeight;
            g.visible = Boolean.TRUE.equals(e.isVisible());
            g.enabled = e.isEnabled();
            UIElement p = e.getParent();
            if (p != null) {
                g.hasParent = true;
                g.pAbsY = d(p.getAbsoluteY());
                g.pHeight = d(p.getHeight());
                g.pMaxDraw = p.maxDrawHeight;
                g.pClipped = F.CLIPPED != null && (boolean) F.CLIPPED.get(p);
            }
            ArrayList<UIElement> c = e.getControls();
            if (c != null) {
                g.kids = c.size();
                int h = 1;
                for (int i = 0; i < g.kids; i++) h = h * 31 + System.identityHashCode(c.get(i));
                g.kidsHash = h;
            }
            return g;
        }

        private static double d(Double v) { return v == null ? Double.NaN : v; }

        static final int NONE = 0, MOVED = 1, SIZE = 2;

        Geometry copy() {
            Geometry g = new Geometry();
            g.absX = absX; g.absY = absY; g.width = width; g.height = height; g.xScroll = xScroll; g.yScroll = yScroll;
            g.y = y; g.pAbsY = pAbsY; g.pHeight = pHeight;
            g.maxDrawHeight = maxDrawHeight; g.pMaxDraw = pMaxDraw; g.kids = kids; g.kidsHash = kidsHash;
            g.visible = visible; g.enabled = enabled; g.hasParent = hasParent; g.pClipped = pClipped;
            return g;
        }

        /** This geometry at the place of n (absolute x and y, and its own y). */
        Geometry movedTo(Geometry n) {
            Geometry g = copy();
            g.absX = n.absX; g.absY = n.absY; g.y = n.y;
            return g;
        }

        /** A child's geometry after its window moved by (dx, dy). */
        Geometry shifted(double dx, double dy) {
            Geometry g = copy();
            g.absX += dx; g.absY += dy; g.pAbsY += dy;
            return g;
        }

        /** What happened to a top-level window between two geometries: only its place changed, its size changed, or neither. */
        static int moveKind(Geometry o, Geometry n) {
            if (o == null || n == null || o.hasParent || n.hasParent) return NONE;
            if (bits(o.width) != bits(n.width) || bits(o.height) != bits(n.height)) return SIZE;
            return !o.equals(n) && o.movedTo(n).equals(n) ? MOVED : NONE;
        }

        /** Did only the place change: {dx, dy}, else null. A window moves by its own x and y; a child moves with its window. */
        static double[] moveBy(Geometry o, Geometry n) {
            if (o == null || n == null) return null;
            double dx = n.absX - o.absX, dy = n.absY - o.absY;
            boolean moved = o.hasParent ? !o.equals(n) && o.shifted(dx, dy).equals(n) : moveKind(o, n) == MOVED;
            return moved ? new double[] {dx, dy} : null;
        }

        boolean equals(Geometry o) {
            return o != null && bits(absX) == bits(o.absX) && bits(absY) == bits(o.absY) && bits(width) == bits(o.width)
                && bits(height) == bits(o.height) && bits(xScroll) == bits(o.xScroll) && bits(yScroll) == bits(o.yScroll)
                && bits(y) == bits(o.y) && maxDrawHeight == o.maxDrawHeight && visible == o.visible && enabled == o.enabled
                && hasParent == o.hasParent && bits(pAbsY) == bits(o.pAbsY) && bits(pHeight) == bits(o.pHeight)
                && pMaxDraw == o.pMaxDraw && pClipped == o.pClipped && kids == o.kids && kidsHash == o.kidsHash;
        }

        private static long bits(double v) { return Double.doubleToLongBits(v); }
    }

    /** One Java getter the window called: what it was called with and what it answered. */
    static final class Call {
        final CallInfo info;
        final Object self;
        final Object[] args;
        Object answer;
        boolean answered;

        Call(CallInfo info, Object self, Object[] args) {
            this.info = info;
            this.self = self;
            this.args = args;
        }

        boolean stillSame() {
            if (!answered) return true;   // it pushed nothing (void, or it threw): nothing to compare
            try { return sameAnswer(answer, info.invoke(info.hasSelf ? self : info.owner, args)); }
            catch (Throwable t) { return false; }
        }
    }

    /** A getter's answer: arrays by content (element by element with same), anything else with same. */
    static boolean sameAnswer(Object a, Object b) {
        if (a instanceof Object[] x && b instanceof Object[] y) {
            if (x.length != y.length) return false;
            for (int i = 0; i < x.length; i++) if (!sameAnswer(x[i], y[i])) return false;
            return true;
        }
        return same(a, b);
    }

    /** A recorded answer for later compares, arrays deep: an in-place mutation of a nested array must stay visible
     * (the verify compares the recorded copy with the fresh invoke, so shared mutable slots always compare equal). */
    static Object deepCopy(Object v) {
        if (v instanceof Object[] a) {
            Object[] out = a.clone();
            for (int i = 0; i < out.length; i++) out[i] = deepCopy(out[i]);
            return out;
        }
        return v;
    }

    static volatile boolean handles;
    /** uiOpaqueBackoff: frames (about a second at 60 fps) a window with side effects is left alone at most. */
    static final int OPAQUE_MAX = 60;
    static volatile boolean opaqueBackoff;

    /** The frames to leave a window with side effects alone after one more such render: 1, 2, 4 ... 60. */
    static int backoff(int cur) { return cur == 0 ? 1 : Math.min(OPAQUE_MAX, cur * 2); }

    /** (receiver, Object[] arguments) -> answer, the shape Method.invoke has; null when the method cannot be unreflected. */
    static java.lang.invoke.MethodHandle handleOf(Method m) {
        try {
            java.lang.invoke.MethodHandle h = java.lang.invoke.MethodHandles.lookup().unreflect(m).asFixedArity().asSpreader(Object[].class, m.getParameterCount());
            if (java.lang.reflect.Modifier.isStatic(m.getModifiers())) h = java.lang.invoke.MethodHandles.dropArguments(h, 0, Object.class);
            return h.asType(java.lang.invoke.MethodType.methodType(Object.class, Object.class, Object[].class));
        } catch (Throwable t) { return null; }
    }

    /** A MethodCaller's method, read once: how it is called again and what kind of answer it gives. */
    static final class CallInfo {
        final Method method;
        final Object owner;
        final boolean hasSelf;
        final int kind;
        final boolean reinvoke;
        int lastFrame;   // the uiFrame info() last answered from this entry; drives the infos prune

        private java.lang.invoke.MethodHandle handle;
        private boolean handleTried;

        /** The getter again: through a handle built on first use when uiRetainHandles is on, else Method.invoke as before. */
        Object invoke(Object recv, Object[] args) throws Throwable {
            if (handles) {
                if (!handleTried) { handleTried = true; handle = handleOf(method); }
                java.lang.invoke.MethodHandle h = handle;
                if (h != null) return h.invoke(recv, args);
            }
            return method.invoke(recv, args);
        }

        CallInfo(Method method, Object owner, boolean hasSelf) {
            this.method = method;
            this.owner = owner;
            this.hasSelf = hasSelf;
            String name = method.getName();
            kind = UiCensus.kind(name);
            reinvoke = kind == UiCensus.OTHER && (name.startsWith("get") || name.startsWith("is") || name.startsWith("has")
                || name.startsWith("can") || name.startsWith("contains") || name.startsWith("size") || name.startsWith("count"));
        }
    }

    /** An item icon the window drew, with the Java values the icon draw reads from the item. */
    static final class Icon {
        final InventoryItem item;
        final Object[] values;

        Icon(InventoryItem item) {
            this.item = item;
            this.values = iconValues(item);
        }

        boolean stillSame() {
            Object[] now = iconValues(item);
            if (now.length != values.length) return false;
            for (int i = 0; i < now.length; i++) if (!UiRetain.same(values[i], now[i])) return false;
            return true;
        }
    }

    static Object[] iconValues(InventoryItem it) {
        FluidContainer fc = it.getFluidContainer();
        if (fc == null) {
            zombie.iso.objects.IsoWorldInventoryObject w = it.getWorldItem();
            if (w != null) fc = w.getFluidContainer();
        }
        Object[] v = new Object[fc == null ? 6 : 12];
        v[0] = it.getTex();
        v[1] = it.getR();
        v[2] = it.getG();
        v[3] = it.getB();
        v[4] = it.getTextureColorMask();
        v[5] = it.getTextureFluidMask();
        if (fc != null) {
            v[6] = fc.getAmount();
            v[7] = fc.getCapacity();
            zombie.core.Color c = fc.getColor();
            v[8] = c == null ? null : c.r;
            v[9] = c == null ? null : c.g;
            v[10] = c == null ? null : c.b;
            v[11] = c == null ? null : c.a;
        }
        return v;
    }

    /** What one top-level window kept from its last real render. */
    static final class Record {
        Geometry geometry;
        int stencilIn, stencilOut;
        long epoch;
        boolean fbo;
        final ReadSet reads = new ReadSet();
        Call[] calls = new Call[0];
        int nCalls;
        Icon[] icons = new Icon[0];
        int nIcons;
        UIElement[] kidEls = new UIElement[0];
        Geometry[] kidGeo = new Geometry[0];
        int nKids;
        int lastFrame;   // the UI frame of its last render or replay
        boolean volatileSeen, errorSeen, mouseSeen, live;
        long quietEpoch = -1;   // UiWrites.epoch when every read of the set was last verified the same (uiQuietEpoch)
        int opaque;             // frames the window is left unrecorded after a render with side effects (uiOpaqueBackoff), doubling to 60
        int skipUntil;          // the UI frame until which it is not recorded
        final SlackWork.Cost cost = new SlackWork.Cost();   // what its fresh render took (uiSlack)
        final SlackWork.Cost drawCost = new SlackWork.Cost(), checkCost = new SlackWork.Cost();   // as a child: one render, one check of its record
        long lastFresh;   // clock reading when its last fresh render ended
        boolean moveInvariant;   // a fresh render after a move equalled the old picture shifted (uiMoveReplay)
        int changeRun;   // fresh renders in a row that differed from the one before (uiAnimate)
        long lastChange;   // clock reading of the last one
        int mouseX, mouseY;   // where the mouse was when a window read it
        UiSlice slice;   // null: nothing replayable kept
        UiSlice spare;   // the slice object to record into again
        // uiRetainedChildren: the own pieces around the children (nKids + 1 of them) and the stencil level at each edge
        UiSlice[] segs = new UiSlice[0];
        int[] bounds = new int[0];   // per piece: live from, live to (while recording), stencil in, stencil out
        Object[] controls;   // getControls() when the render ended

        private void room(int i) {
            if (segs.length <= i) segs = Arrays.copyOf(segs, i + 4);
            if (bounds.length <= 4 * i + 3) bounds = Arrays.copyOf(bounds, 4 * i + 16);
        }

        void putSeg(int i, UiSlice sl, int in, int out) {
            room(i);
            segs[i] = sl;
            bounds[4 * i + 2] = in;
            bounds[4 * i + 3] = out;
        }

        void segFrom(int i, int from, int in) { room(i); bounds[4 * i] = from; bounds[4 * i + 2] = in; }

        void segTo(int i, int to, int out) { room(i); bounds[4 * i + 1] = to; bounds[4 * i + 3] = out; }

        Call addCall(Call c) {
            if (nCalls == calls.length) calls = Arrays.copyOf(calls, Math.max(8, nCalls * 2));
            return calls[nCalls++] = c;
        }

        void addIcon(Icon i) {
            if (nIcons == icons.length) icons = Arrays.copyOf(icons, Math.max(8, nIcons * 2));
            icons[nIcons++] = i;
        }

        void addKid(UIElement e) {
            if (nKids == kidEls.length) {
                kidEls = Arrays.copyOf(kidEls, Math.max(8, nKids * 2));
                kidGeo = Arrays.copyOf(kidGeo, kidEls.length);
            }
            kidEls[nKids] = e;
            kidGeo[nKids++] = Geometry.of(e);
        }

        void reset() {
            reads.clear();
            Arrays.fill(calls, 0, nCalls, null);
            Arrays.fill(icons, 0, nIcons, null);
            Arrays.fill(kidEls, 0, nKids, null);
            Arrays.fill(kidGeo, 0, nKids, null);
            nCalls = nIcons = nKids = 0;
            controls = null;
            volatileSeen = errorSeen = mouseSeen = false;
            quietEpoch = -1;
        }
    }

    /** The replay rule for the parts that need no game objects: the Java getters, icons and children are checked apart. */
    static boolean canReplay(Record r, int stencilNow, long epochNow, boolean fboNow, Geometry gNow,
                             BiFunction<Object, Object, Object> read) {
        return canReplayAt(r, r.geometry, stencilNow, epochNow, fboNow, gNow, read);
    }

    /** canReplay against the geometry the record is taken to have (a moved window: its own, at the new place). */
    static boolean canReplayAt(Record r, Geometry kept, int stencilNow, long epochNow, boolean fboNow, Geometry gNow,
                               BiFunction<Object, Object, Object> read) {
        return r.slice != null && !r.volatileSeen && !r.errorSeen && r.epoch == epochNow && r.fbo == fboNow
            && r.stencilIn == stencilNow && kept != null && kept.equals(gNow) && readsSame(r, read);
    }

    /** Every read of the record gives what it gave: at once when no watched table changed since they were last all verified. */
    static boolean readsSame(Record r, BiFunction<Object, Object, Object> read) {
        boolean quiet = UiWrites.epochOn && !r.reads.untracked;
        if (quiet && r.quietEpoch == UiWrites.epoch) return true;
        boolean same = r.reads.stillSame(read);
        if (same && quiet) r.quietEpoch = UiWrites.epoch;
        return same;
    }

    static boolean callsSame(Record r) {
        for (int i = 0; i < r.nCalls; i++) if (!r.calls[i].stillSame()) return false;
        return true;
    }

    private static boolean iconsSame(Record r) {
        for (int i = 0; i < r.nIcons; i++) if (!r.icons[i].stillSame()) return false;
        return true;
    }

    /** The children as recorded, their window moved by (dx, dy) since. */
    private static boolean kidsSame(Record r, double dx, double dy) {
        for (int i = 0; i < r.nKids; i++) {
            Geometry kept = dx == 0 && dy == 0 ? r.kidGeo[i] : r.kidGeo[i].shifted(dx, dy);
            if (!Geometry.of(r.kidEls[i]).equals(kept)) return false;
        }
        return true;
    }

    /** A window that read the mouse position keeps its picture only while the mouse stays where it was. */
    static boolean mouseClear(Record r, int mx, int my) {
        return !r.mouseSeen || r.mouseX == mx && r.mouseY == my;
    }

    /**
     * uiSlack: should a hover- or motion-driven redraw wait? Only with a cap in force: it waits when its
     * estimated cost does not fit what is left before the cap, until the stock interval has passed since its last
     * fresh render. A granted redraw is added to this UI frame's spend.
     */
    static boolean holds(Record r, long now) {
        long room = emaBudget ? frameBudget : roomNs.getAsLong();
        if (room == Long.MAX_VALUE) return false;
        long est = r.cost.estimate();
        if (est <= room - spent || now - r.lastFresh >= STOCK_NS) { spent += est; return false; }
        statDenied++;
        return true;
    }

    /** Should this child be drawn fresh each time instead of recorded? Never before its render was timed. */
    static boolean cheap(SlackWork.Cost draw, SlackWork.Cost check, long cutoffNs, boolean learned) {
        if (cutoffNs <= 0 || !draw.seen()) return false;
        return draw.mean() < (learned && check.seen() ? check.mean() : cutoffNs);
    }

    /** uiAnimate: kept picture, a recent run of changing redraws. Without a record nothing is in motion. */
    static boolean moving(Record r, long now) {
        return r.slice != null && r.changeRun > 0 && now - r.lastChange < MOTION_NS;
    }

    /** A fresh render compared with the one before: a change starts or extends the motion, an identical one ends it. */
    static void noteMotion(Record r, boolean differed, long now) {
        if (differed) { r.changeRun++; r.lastChange = now; }
        else r.changeRun = 0;
    }

    /** The children a render drew, by identity and in order, against the element's getControls() now. */
    static boolean sameControls(Object[] recorded, java.util.List<?> now) {
        int n = now == null ? 0 : now.size();
        if (recorded.length != n) return false;
        for (int i = 0; i < n; i++) if (recorded[i] != now.get(i)) return false;
        return true;
    }

    /**
     * Draws a clean parent: its first piece, then the stock loop over the live getControls() (the pieces between
     * children are empty, so nothing else is recorded there), then its last piece. The stencil level is set to what
     * was recorded before each step. A child that returns with another level (it drew live and moved it) makes the
     * parent draw stock next frame; the pieces still go out, they are the recorded picture.
     */
    static void walk(Record r, GenericSpriteRenderState s, UIElement e, Consumer<UIElement> render) {
        int k = r.nKids;
        F.STENCIL.set(r.bounds[2]);
        GLState.startFrame();
        UiSlice.replay(r.segs[0], s);
        GLState.startFrame();
        if (k > 0) {
            int out = r.bounds[3];
            F.STENCIL.set(out);
            ArrayList<UIElement> cs = e.getControls();
            for (int i = 0; i < cs.size(); i++) {
                render.accept(cs.get(i));
                if ((int) F.STENCIL.get() != out) { r.slice = null; F.STENCIL.set(out); }
            }
            F.STENCIL.set(r.bounds[4 * k + 2]);
            GLState.startFrame();
            UiSlice.replay(r.segs[k], s);
            GLState.startFrame();
        }
        F.STENCIL.set(r.stencilOut);
    }

    private static final Map<Class<?>, Boolean> javaRender = new IdentityHashMap<>();

    /** True when the element or anything in its getControls() tree is of a class other than UIElement that declares render(). */
    static boolean hasJavaRender(UIElement e) { return hasJavaRender(e, 0); }

    private static boolean hasJavaRender(UIElement e, int level) {
        if (level > 32) return true;   // deeper than any real window: not worth tracing
        if (overridesRender(e.getClass())) return true;
        ArrayList<UIElement> c = e.getControls();
        if (c != null) for (int i = 0; i < c.size(); i++) if (hasJavaRender(c.get(i), level + 1)) return true;
        return false;
    }

    private static boolean overridesRender(Class<?> k) {
        if (k == UIElement.class) return false;
        Boolean b = javaRender.get(k);
        if (b == null) {
            boolean has = false;
            for (Class<?> c = k; c != null && c != UIElement.class && !has; c = c.getSuperclass()) {
                try { c.getDeclaredMethod("render"); has = true; } catch (NoSuchMethodException ignored) { }
            }
            javaRender.put(k, b = has);
        }
        return b;
    }

    static Set<String> parseNames(String csv) {
        Set<String> out = new LinkedHashSet<>();
        for (String s : csv.split(",")) if (!s.isBlank()) out.add(s.trim());
        return out;
    }

    /**
     * Windows whose render changes state a replay would not reproduce, live whatever uiRetainExclude says. ISEquippedItem (the
     * sidebar): its render moves the health button (the heart pulse, healthBtn:setX), keeps previousHealth and checks its tooltips;
     * uiRetainCheck 2026-11-28: 4744 of 4800 would-be replays drew a different list (0 entries kept, 6 live).
     */
    static final Set<String> ALWAYS_LIVE = Set.of("ISEquippedItem");

    static Set<String> excludedNames() { return excluded; }

    static boolean excluded(Set<String> names, String javaClass, String luaType) {
        return names.contains(javaClass) || luaType != null && names.contains(luaType);
    }

    /** A window file under the game's media/lua (no mods or workshop folder on the way); a Java window has none. */
    static boolean gameFile(String file) {
        if (file == null) return true;
        String f = file.replace('\\', '/');
        if (!f.contains("media/lua/")) return false;
        for (String seg : f.split("/")) if (seg.equals("mods") || seg.equals("workshop")) return false;
        return true;
    }

    // ---- epoch ----

    /** A fact every kept picture depends on changed (resize, texture lifetime, FBO option, fonts, game state): drop them all. */
    static void bumpEpoch() { EPOCH.incrementAndGet(); }

    /** UIManager.resize exit: it runs every frame; only a real size change counts. */
    static void onResize() {
        if (!(guard.on || check.on)) return;
        try {
            Core c = Core.getInstance();
            int w = c.getScreenWidth(), h = c.getScreenHeight();
            if (w != lastW || h != lastH) { lastW = w; lastH = h; bumpEpoch(); }
        } catch (Throwable t) { fail(t); }
    }

    // ---- render hooks (main thread) ----


    // cleanup (abort() runs) on every failure, so this is not a Guard trip action
    static void fail(Throwable t) {
        try { abort(); } catch (Throwable ignored) { }
        guard.fail(t);
        check.fail(t);
        any = guard.on || check.on;
    }

    /** UIManager.render entry: a new UI frame; whatever a lost exit left open is dropped. */
    static void frameStart() {
        if (root != null || sp > 0) abort();
        spent = 0;
        if (emaBudget) { uiFrameStartNs = clock.getAsLong(); freshNs = 0; frameBudget = budget.budgetNs(capNs.getAsLong()); }
        if (++uiFrame % PRUNE_EVERY == 0) {
            records.values().removeIf(r -> uiFrame - r.lastFrame > PRUNE_EVERY);   // destroyed windows
            infos.values().removeIf(ci -> ci == null || uiFrame - ci.lastFrame > PRUNE_EVERY);   // stale caller info: recomputed on demand
        }
    }

    /** UIManager.render exit: the UI frame's own time and fresh render time feed the budget (never throws into the game). */
    static void frameEnd() {
        if (!emaBudget || uiFrameStartNs == 0) return;
        budget.uiFrame(clock.getAsLong() - uiFrameStartNs, freshNs);
        lastFreshNs = freshNs;
        uiFrameStartNs = 0;
    }

    /** FrameClock.end: the game step length, less the fresh UI render time of this frame. */
    static void stepEnded(long stepNs) {
        if (emaBudget) budget.step(stepNs, lastFreshNs);
        lastFreshNs = 0;
    }

    private static void abort() {
        for (int i = 0; i < sp; i++) stack[i].clear();
        sp = 0;
        root = null;
        rec = null;
        noting = false;
        depth = callDepth = 0;
        checkSlice = null;
        motionPrior = null;
        openMove = Geometry.NONE;
        suspended = false;
    }

    /** UIElement.render entry. True: the window was replayed and the stock render must be skipped. */
    static boolean onRenderEnter(UIElement e) {
        if (!any || !Threads.main()) return false;
        try {
            if (children) return enterChild(e);
            if (root != null) {
                depth++;
                if (rec != null) rec.addKid(e);
                return false;
            }
            return begin(e);
        } catch (Throwable t) { fail(t); return false; }
    }

    /** UIElement.render exit, for a render that was not replayed. threw: the render ended with an exception. */
    static void onRenderExit(UIElement e, boolean threw) {
        if (!Threads.main()) return;
        try {
            if (children) { exitChild(e, threw); return; }
            if (root == null) return;
            if (depth > 0) { depth--; return; }
            if (root != e) { abort(); return; }
            finish(e, threw);
        } catch (Throwable t) { fail(t); }
    }

    private static boolean begin(UIElement e) {
        long ep = checkEpoch();
        Record r = records.get(e);
        if (r == null) {
            r = new Record();
            r.live = excluded(excluded, e.getClass().getSimpleName(), UiTiming.typeOf(e))
                || !modsToo && !gameFile(UiTiming.windowFile(e));
            records.put(e, r);
        }
        r.lastFrame = uiFrame;
        root = e;
        depth = callDepth = 0;
        if (!r.live && overridesRender(e.getClass())) r.live = true;   // its Java render draws from Java fields nobody watches
        if (r.live || Core.debug || !playing.getAsBoolean()) return false;
        if (opaqueBackoff && r.skipUntil > uiFrame) return false;   // a render with side effects: drawn live, not recorded, until its back-off ends
        GenericSpriteRenderState s = populating();
        if (s == null) return false;
        int stencil = (int) F.STENCIL.get();
        boolean fbo = UIManager.useUiFbo;
        UiSlice old = r.slice;
        long now = animate || slack || moveReplay ? clock.getAsLong() : 0;
        boolean motion = animate && moving(r, now);
        boolean content = old != null && !motion && verifyContent(r, e, stencil, ep, fbo);
        boolean would = content && mouseClear(r, Mouse.getXA(), Mouse.getYA());
        Geometry g = null;
        boolean moved = false;
        if (guard.on && !check.on && !would && !motion && moveReplay && old != null && r.moveInvariant) {
            g = Geometry.of(e);
            moved = moveReplay(r, e, g, stencil, ep, fbo, now);
        }
        if (guard.on && !check.on && (would || moved || old != null && slack && held(r, e, stencil, ep, fbo, motion, content, now))) {
            if (tryReplay(r, old, s)) { root = null; return true; }
            if (any) root = e;   // this window and its children draw live this frame, nothing is recorded
            return false;
        }
        if (root != e) return false;   // a check threw and fail() closed everything: nothing may be left open
        if (g == null) g = Geometry.of(e);
        openMove = (animate || moveReplay) && r.geometry != null ? Geometry.moveKind(r.geometry, g) : Geometry.NONE;
        if (openMove == Geometry.MOVED) { openDx = g.absX - r.geometry.absX; openDy = g.absY - r.geometry.absY; }
        else if (openMove == Geometry.SIZE) r.moveInvariant = false;   // a size change forgets what was learned
        r.slice = null;
        r.reset();
        r.geometry = g;
        r.stencilIn = stencil;
        r.epoch = ep;
        r.fbo = fbo;
        checkSlice = would ? old : null;
        motionPrior = animate || openMove == Geometry.MOVED ? old : null;
        openNs = now;
        GLState.startFrame();
        openState = s;
        openFrom = s.numSprites;
        rec = r;
        noting = true;
        return false;
    }

    /**
     * uiSlack: a redraw only the mouse or a motion run asked for (a changed read, getter or geometry is input and never
     * waits) that does not fit before the cap keeps the kept picture. A motion run skipped its checks, so they run here
     * before it may wait.
     */
    /**
     * uiMoveReplay: a window that learned its picture does not depend on its place, moved (only its place changed) and
     * rendered fresh within the stock interval, is drawn from the kept picture shifted by the move. Everything it read
     * is checked as for any replay, its children's places shifted with it.
     */
    private static boolean moveReplay(Record r, UIElement e, Geometry g, int stencil, long ep, boolean fbo, long now) {
        if (now - r.lastFresh >= STOCK_NS || Geometry.moveKind(r.geometry, g) != Geometry.MOVED) return false;
        double dx = g.absX - r.geometry.absX, dy = g.absY - r.geometry.absY;
        if (!verifyContent(r, e, stencil, ep, fbo, g, r.geometry.movedTo(g), dx, dy) || !mouseClear(r, Mouse.getXA(), Mouse.getYA())) return false;
        UiSlice.translate(r.slice, dx, dy);
        r.geometry = g;
        for (int i = 0; i < r.nKids; i++) r.kidGeo[i] = r.kidGeo[i].shifted(dx, dy);
        statMoved++;
        return true;
    }

    private static boolean held(Record r, UIElement e, int stencil, long ep, boolean fbo, boolean motion, boolean content, long now) {
        if (!motion && !content) return false;
        if (motion && !verifyContent(r, e, stencil, ep, fbo)) return false;
        return holds(r, now);
    }

    /** Replays a kept slice. On a throw nothing partial stays in the queue and nothing stays open; stock draws. */
    static boolean tryReplay(Record r, UiSlice old, GenericSpriteRenderState s) {
        int n0 = s.numSprites;
        try {
            GLState.startFrame();
            UiSlice.replay(old, s);
            GLState.startFrame();
            F.STENCIL.set(r.stencilOut);
            return true;
        } catch (Throwable t) {
            s.numSprites = n0;
            fail(t);   // aborts what is open and counts the failure
            return false;
        }
    }

    /** Every re-read of a window's record, with nothing noted. */
    private static boolean verify(Record r, UIElement e, int stencil, long ep, boolean fbo) {
        return verifyContent(r, e, stencil, ep, fbo) && mouseClear(r, Mouse.getXA(), Mouse.getYA());
    }

    /** verify without the mouse: what the window read and drew from is the same (a mouse-only change is a hover). */
    private static boolean verifyContent(Record r, UIElement e, int stencil, long ep, boolean fbo) {
        return verifyContent(r, e, stencil, ep, fbo, Geometry.of(e), r.geometry, 0, 0);
    }

    private static boolean verifyContent(Record r, UIElement e, int stencil, long ep, boolean fbo, Geometry now, Geometry kept,
                                         double dx, double dy) {
        suspended = true;
        try {
            return canReplayAt(r, kept, stencil, ep, fbo, now, (t, k) -> ((KahluaTable) t).rawget(k))
                && (!children || r.controls != null && sameControls(r.controls, e.getControls()))
                && (children || kidsSame(r, dx, dy)) && callsSame(r) && iconsSame(r);
        } catch (Throwable t) { fail(t); return false; }
        finally { suspended = false; }
    }

    // ---- uiRetainedChildren (main thread) ----

    /** An open render. r == null: nothing is recorded (live element, or a parent being replayed). */
    private static final class Frame {
        UIElement e;
        Record r;
        GenericSpriteRenderState s;
        int wasPieces;   // pieces the record held when this render began and would have replayed (uiRetainCheck)
        long startNs;   // clock reading when the render began (uiSlack, cheap children)
        Record fold;    // a cheap child: not recorded; what it reads is noted in its parent's record
        Record timed;   // the child's own record, for its render time
        int motionPieces;   // pieces the record held when this render began, replayable or not (uiAnimate)
        int movePieces;   // pieces the record held when this render began after only a move by (dx, dy) (uiMoveReplay)
        double dx, dy;

        void clear() { e = null; r = null; s = null; fold = null; timed = null; }
    }

    private static final Frame[] stack = new Frame[128];
    private static int sp;

    private static Frame push(UIElement e, Record r, GenericSpriteRenderState s) {
        if (sp == stack.length) throw new IllegalStateException("UI nesting too deep");
        Frame f = stack[sp];
        if (f == null) stack[sp] = f = new Frame();
        sp++;
        f.e = e;
        f.r = r;
        f.s = s;
        f.wasPieces = 0;
        f.motionPieces = 0;
        f.movePieces = 0;
        f.fold = null;
        f.timed = null;
        sync();
        return f;
    }

    /** Notes go to the innermost open render's record, if it records. */
    private static void sync() {
        Frame t = sp > 0 ? stack[sp - 1] : null;
        rec = t == null ? null : t.r != null ? t.r : t.fold;
        noting = rec != null;
        callDepth = 0;
    }

    private static Record recordFor(UIElement e) {
        Record r = records.get(e);
        if (r == null) {
            r = new Record();
            r.live = excluded(excluded, e.getClass().getSimpleName(), UiTiming.typeOf(e))
                || !modsToo && !gameFile(UiTiming.windowFile(e));
            if (!r.live && overridesRender(e.getClass())) r.live = true;   // its Java render draws from Java fields nobody watches
            records.put(e, r);
        }
        r.lastFrame = uiFrame;
        return r;
    }

    /** UIElement.render entry with children on. True: the element was drawn from its record. */
    private static boolean enterChild(UIElement e) {
        long ep = checkEpoch();
        Record r = recordFor(e);
        Frame top = sp > 0 ? stack[sp - 1] : null;
        Record parent = top == null ? null : top.r;
        if (parent != null) cut(top, e);
        GenericSpriteRenderState s = r.live || Core.debug || !playing.getAsBoolean() ? null : populating();
        if (s == null) { push(e, null, null); return false; }
        if (top != null && cheap(r.drawCost, r.checkCost, cheapNs, cheapLearned)) {
            r.slice = null;
            Frame f = push(e, null, s);
            f.fold = parent;
            f.timed = r;
            f.startNs = clock.getAsLong();
            sync();
            return false;
        }
        int stencil = (int) F.STENCIL.get();
        boolean fbo = UIManager.useUiFbo;
        boolean motion = animate && moving(r, clock.getAsLong());
        int prior = animate && r.slice != null ? r.nKids + 1 : 0;
        long now = animate || slack || cheapNs > 0 || moveReplay ? clock.getAsLong() : 0;
        long checkFrom = cheapLearned && r.slice != null ? clock.getAsLong() : 0;
        boolean content = r.slice != null && !motion && verifyContent(r, e, stencil, ep, fbo);
        if (checkFrom != 0 && !motion) r.checkCost.learn(Math.max(0, clock.getAsLong() - checkFrom));
        boolean would = content && mouseClear(r, Mouse.getXA(), Mouse.getYA());
        Geometry movedGeo = null;
        double[] by = null;
        if (moveReplay && r.slice != null && !would && !motion) {
            movedGeo = Geometry.of(e);
            by = Geometry.moveBy(r.geometry, movedGeo);
            if (by == null && r.geometry != null && (r.geometry.width != movedGeo.width || r.geometry.height != movedGeo.height))
                r.moveInvariant = false;   // a size change forgets what was learned
        }
        boolean moved = by != null && guard.on && !check.on && r.moveInvariant && moveReplayPieces(r, e, movedGeo, by, stencil, ep, fbo, now);
        if (moved || guard.on && !check.on && (would || r.slice != null && slack && held(r, e, stencil, ep, fbo, motion, content, now))) {
            if (!replayParent(r, e, s)) return false;   // failed: everything open was dropped, stock draws
            if (parent != null) resume(top);
            return true;
        }
        int pieces = would ? r.nKids + 1 : 0;
        int movePrior = by != null ? r.nKids + 1 : 0;
        r.slice = null;
        r.reset();
        r.geometry = Geometry.of(e);
        r.stencilIn = stencil;
        r.epoch = ep;
        r.fbo = fbo;
        GLState.startFrame();
        Frame f = push(e, r, s);
        f.wasPieces = pieces;
        f.motionPieces = prior;
        f.movePieces = movePrior;
        if (by != null) { f.dx = by[0]; f.dy = by[1]; }
        f.startNs = now;
        f.timed = r;
        r.segFrom(0, s.numSprites, stencil);
        return false;
    }

    /** A child render starts inside a recorded parent: the parent's piece so far ends here. */
    private static void cut(Frame top, UIElement child) {
        Record p = top.r;
        if (callDepth > 0) p.volatileSeen = true;   // rendered from inside a Java call of the parent's Lua: not attributable
        p.segTo(p.nKids, top.s.numSprites, (int) F.STENCIL.get());
        p.addKid(child);
        GLState.startFrame();
    }

    /** The child is done: the parent's next piece starts here. */
    private static void resume(Frame top) {
        Record p = top.r;
        p.segFrom(p.nKids, top.s.numSprites, (int) F.STENCIL.get());
        GLState.startFrame();
    }

    /** Draws a clean parent from its pieces; its children render themselves through the hook. On a throw nothing partial stays. */
    static boolean replayParent(Record r, UIElement e, GenericSpriteRenderState s) {
        int n0 = s.numSprites;
        int st0 = (int) F.STENCIL.get();
        try {
            push(e, null, s);   // children entered meanwhile are nobody's segments but their own
            walk(r, s, e, renderChild);
            sp--;
            stack[sp].clear();
            sync();
            return true;
        } catch (Throwable t) {
            s.numSprites = n0;
            F.STENCIL.set(st0);
            fail(t);
            return false;
        }
    }

    // TODO: Variant rounds (V-018)
    /** moveReplay for a record of pieces: its own pieces move with it; its children render through the hook and answer for themselves. */
    private static boolean moveReplayPieces(Record r, UIElement e, Geometry g, double[] by, int stencil, long ep, boolean fbo, long now) {
        if (now - r.lastFresh >= STOCK_NS) return false;
        if (!verifyContent(r, e, stencil, ep, fbo, g, g, by[0], by[1]) || !mouseClear(r, Mouse.getXA(), Mouse.getYA())) return false;
        for (int i = 0; i <= r.nKids; i++) UiSlice.translate(r.segs[i], by[0], by[1]);
        r.geometry = g;
        for (int i = 0; i < r.nKids; i++) r.kidGeo[i] = r.kidGeo[i].shifted(by[0], by[1]);
        statMoved++;
        return true;
    }

    /** The first fresh render after a move: every own piece equals the kept one shifted by the move. Read before the pieces are recorded over. */
    private static boolean piecesShifted(Record r, GenericSpriteRenderState s, int k, double dx, double dy) {
        for (int i = 0; i <= k; i++)
            if (!UiSlice.sameShifted(r.segs[i], s, r.bounds[4 * i], r.bounds[4 * i + 1], dx, dy)) return false;
        return true;
    }

    private static void exitChild(UIElement e, boolean threw) {
        if (sp == 0) return;
        Frame f = stack[sp - 1];
        if (f.e != e) { abort(); return; }
        Record r = f.r;
        if (f.timed != null && cheapNs > 0 && !threw) f.timed.drawCost.learn(Math.max(0, clock.getAsLong() - f.startNs));
        GenericSpriteRenderState s = f.s;
        int pieces = f.wasPieces, prior = f.motionPieces, movePrior = f.movePieces;
        double dx = f.dx, dy = f.dy;
        long startNs = f.startNs;
        f.clear();
        sp--;
        Frame top = sp > 0 ? stack[sp - 1] : null;
        sync();
        if (r != null) finishChild(e, r, s, pieces, prior, movePrior, dx, dy, startNs, threw);
        if (top != null && top.r != null) resume(top);
    }

    private static void finishChild(UIElement e, Record r, GenericSpriteRenderState s, int pieces, int prior, int movePrior, double dx, double dy,
                                    long startNs, boolean threw) {
        GenericSpriteRenderState s2 = populating();
        int to = s2 == null ? -1 : s2.numSprites;
        int k = r.nKids;
        int stencil = (int) F.STENCIL.get();
        r.segTo(k, to, stencil);
        r.stencilOut = stencil;
        boolean ok = !threw && s2 == s;
        Object[] seen = Arrays.copyOf(r.kidEls, k, Object[].class);
        ok = ok && sameControls(seen, e.getControls());   // a control that never entered the hook drew inside our pieces
        for (int i = 0; ok && i <= k; i++) ok = r.bounds[4 * i] <= r.bounds[4 * i + 1];
        for (int i = 0; ok && i < k; i++) ok = !overridesRender(r.kidEls[i].getClass());   // its Java render draws outside the hook, into our first or last piece
        for (int i = 1; ok && i < k; i++) ok = r.bounds[4 * i] == r.bounds[4 * i + 1];   // the loop between children draws nothing
        for (int i = 0; ok && i < k; i++) ok = r.bounds[4 * i + 3] == r.bounds[4 * i + 6];   // a child must leave the stencil level as it found it
        if (ok && pieces == k + 1) checkPieces(e, r, s, k);
        if (ok && prior > 0) noteMotion(r, prior != k + 1 || piecesDiffer(r, s, k), clock.getAsLong());
        if (ok && movePrior > 0) r.moveInvariant = movePrior == k + 1 && piecesShifted(r, s, k, dx, dy);   // any mismatch clears it
        if (ok && (slack || moveReplay)) learn(r, startNs, clock.getAsLong());
        if (ok && !r.errorSeen && !r.volatileSeen && Geometry.of(e).equals(r.geometry)) {
            boolean all = true;
            for (int i = 0; i <= k && all; i++) {
                UiSlice sl = UiSlice.record(s, r.bounds[4 * i], r.bounds[4 * i + 1], i < r.segs.length ? r.segs[i] : null);
                if (sl == null) all = false;
                else {
                    sl.stencilIn = r.bounds[4 * i + 2];
                    sl.stencilOut = r.bounds[4 * i + 3];
                    r.putSeg(i, sl, sl.stencilIn, sl.stencilOut);
                }
            }
            if (all) { r.controls = seen; r.slice = r.segs[0]; }
        }
        if (threw) r.slice = null;
        GLState.startFrame();
    }

    /** The first of the k + 1 kept pieces that differs from the live range it was recorded from, or -1. */
    private static int firstDifferent(Record r, GenericSpriteRenderState s, int k) {
        for (int i = 0; i <= k; i++) {
            UiSlice was = i < r.segs.length ? r.segs[i] : null;
            if (was != null && !UiSlice.sameAs(was, s, r.bounds[4 * i], r.bounds[4 * i + 1])) return i;
        }
        return -1;
    }

    private static boolean piecesDiffer(Record r, GenericSpriteRenderState s, int k) { return firstDifferent(r, s, k) >= 0; }

    /** uiRetainCheck: the pieces kept last time against the live ones (before they are overwritten). */
    private static void checkPieces(UIElement e, Record r, GenericSpriteRenderState s, int k) {
        String name = UiTiming.nameOf(e);
        int[] c = checks.computeIfAbsent(name, x -> new int[2]);
        c[0]++;
        int i = firstDifferent(r, s, k);
        if (i >= 0) {
            if (c[1] == 0) {
                int from = r.bounds[4 * i], to = r.bounds[4 * i + 1];
                for (String line : mismatches(r.segs[i], s, from, to, 5)) Log.say("uiRetainCheck " + name + ": piece " + i + " " + line);
            }
            c[1]++;
        }
        if (c[0] >= 100 && c[0] % 100 == 0 || c[0] == 1) {
            Log.say("uiRetainCheck " + name + ": would replay " + c[0] + " times, draw list differed " + c[1]);
        }
    }

    private static long checkEpoch() {
        Object st = GameWindow.states == null ? null : GameWindow.states.current;
        int np = IsoPlayer.numPlayers;
        if (st != lastState || np != lastPlayers) { lastState = st; lastPlayers = np; bumpEpoch(); }
        long ep = EPOCH.get();
        if (ep != seenEpoch) { records.clear(); seenEpoch = ep; }
        return ep;
    }

    /** The state the UI draws into; tests replace it. */
    static java.util.function.Supplier<GenericSpriteRenderState> populating = () -> SpriteRenderer.instance.states.getPopulatingActiveState();

    private static GenericSpriteRenderState populating() { return populating.get(); }

    private static void learn(Record r, long from, long to) {
        r.cost.learn(Math.max(0, to - from));
        freshNs += Math.max(0, to - from);
        r.lastFresh = to;
    }

    private static void finish(UIElement e, boolean threw) {
        Record r = rec;
        GenericSpriteRenderState s = openState;
        int from = openFrom;
        UiSlice was = checkSlice;
        UiSlice prior = motionPrior;
        int move = openMove;
        root = null;
        rec = null;
        openState = null;
        noting = false;
        checkSlice = null;
        motionPrior = null;
        openMove = Geometry.NONE;
        depth = callDepth = 0;
        if (r == null) return;
        GenericSpriteRenderState s2 = populating();
        int to = s2 == null ? -1 : s2.numSprites;
        boolean ok = !threw && s2 == s && to >= from;
        if (ok && was != null) checkAgainst(e, was, s, from, to);
        if (ok && prior != null) {
            boolean moved = move == Geometry.MOVED;
            boolean same = moved ? UiSlice.sameShifted(prior, s, from, to, openDx, openDy) : UiSlice.sameAs(prior, s, from, to);
            if (animate) noteMotion(r, !same, clock.getAsLong());
            if (moved) r.moveInvariant = same;   // any mismatch clears it
        }
        if (ok && (slack || moveReplay)) learn(r, openNs, clock.getAsLong());
        if (ok && !r.volatileSeen && hasJavaRender(e)) r.volatileSeen = true;
        if (opaqueBackoff) {
            if (r.volatileSeen || r.errorSeen) { r.opaque = backoff(r.opaque); r.skipUntil = uiFrame + r.opaque; }
            else r.opaque = 0;
        }
        r.stencilOut = (int) F.STENCIL.get();
        if (ok && !r.errorSeen && !r.volatileSeen && Geometry.of(e).equals(r.geometry)) {   // a render that moved itself is not kept
            UiSlice sl = UiSlice.record(s, from, to, r.spare);
            if (sl != null) {
                sl.stencilIn = r.stencilIn;
                sl.stencilOut = r.stencilOut;
                r.spare = sl;
            }
            r.slice = sl;
        }
        if (threw) r.slice = null;
        GLState.startFrame();
    }

    // ---- uiRetainCheck ----

    private static final Map<String, int[]> checks = new HashMap<>();   // window -> {would replay, differed}
    private static final class DrawFields {
        static final Field[] ALL = Arrays.stream(TextureDraw.class.getFields())
            .filter(f -> !java.lang.reflect.Modifier.isStatic(f.getModifiers())).toArray(Field[]::new);
    }

    private static void checkAgainst(UIElement e, UiSlice was, GenericSpriteRenderState s, int from, int to) {
        String name = UiTiming.nameOf(e);
        int[] c = checks.computeIfAbsent(name, k -> new int[2]);
        c[0]++;
        if (!UiSlice.sameAs(was, s, from, to)) {
            if (c[1]++ == 0) for (String line : mismatches(was, s, from, to, 5)) Log.say("uiRetainCheck " + name + ": " + line);
        }
        if (c[0] >= 100 && c[0] % 100 == 0 || c[0] == 1) {
            Log.say("uiRetainCheck " + name + ": would replay " + c[0] + " times, draw list differed " + c[1]);
        }
    }

    /** The first differences (entry index and field) between a kept slice and a live range. */
    static java.util.List<String> mismatches(UiSlice a, GenericSpriteRenderState s, int from, int to, int max) {
        java.util.List<String> out = new ArrayList<>();
        if (a.n != to - from) { out.add("entries " + a.n + " kept, " + (to - from) + " live"); return out; }
        for (int i = 0; i < a.n && out.size() < max; i++) {
            if (a.styles[i] != s.style[from + i]) out.add("entry " + i + " field style");
            TextureDraw x = a.entries[i], y = s.sprite[from + i];
            for (Field f : DrawFields.ALL) {
                try {
                    if (!Objects.deepEquals(f.get(x), f.get(y)) && out.size() < max) out.add("entry " + i + " field " + f.getName());
                } catch (Throwable t) { out.add("entry " + i + " field " + f.getName() + " unreadable"); }
            }
        }
        if (out.isEmpty()) out.add("differs in a private field of an entry");
        return out;
    }

    // ---- notes (main thread, while a recorded render is open) ----

    /** A Lua table read by the open window. */
    static void noteRead(Object table, Object key, Object value) {
        if (!noting || suspended || !Threads.main()) return;
        rec.reads.add(table, key, value);
    }

    /** A Java method called from Lua starts. A getter is kept with a copy of its arguments (Kahlua reuses the array). */
    static void noteCall(Object caller, Object self, Object args) {
        if (!noting || suspended || !Threads.main()) return;
        Call c = null;
        CallInfo ci = info(caller);
        if (ci == null || caller instanceof AbstractCaller ac && ac.needsMultipleReturnValues()) rec.volatileSeen = true;   // cannot tell what it is, or it answers with several values
        else if (ci.kind == UiCensus.TIME || ci.kind == UiCensus.RANDOM) rec.volatileSeen = true;
        else if (ci.kind == UiCensus.MOUSE) {
            rec.mouseSeen = true;
            rec.mouseX = Mouse.getXA();
            rec.mouseY = Mouse.getYA();
            c = MOUSE_CALL;
        } else if (ci.reinvoke) c = rec.addCall(new Call(ci, self, args instanceof Object[] a ? a.clone() : NO_ARGS));
        if (callDepth < pending.length) pending[callDepth] = c;
        else rec.volatileSeen = true;   // nested deeper than the pending table: the answer would land on a stale ancestor slot
        callDepth++;
    }

    static void callExit() {
        if (noting && callDepth > 0 && Threads.main()) callDepth--;
    }

    /** A Java answer for Lua: the answer of the innermost open getter. */
    static void noteAnswer(Object value) {
        if (!noting || suspended || callDepth == 0 || !Threads.main()) return;
        Call c = pending[Math.min(callDepth, pending.length) - 1];
        if (c == MOUSE_CALL) return;
        if (c == null) { rec.volatileSeen = true; return; }   // an answer nobody can check again
        if (!c.answered) {
            c.answer = deepCopy(value);
            c.answered = true;
        }
    }

    private static final Map<String, int[]> writeLogs = new HashMap<>();

    /** A Lua table write by the open window: one that changes what the table holds makes the window live. */
    static void noteWrite(Object table, Object key, Object value) {
        if (!noting || suspended || !Threads.main()) return;
        suspended = true;
        boolean same;
        try { same = same(((KahluaTable) table).rawget(key), value); }
        finally { suspended = false; }
        if (same) return;
        rec.volatileSeen = true;
        for (int i = 0; i < sp; i++) if (stack[i].r != null) stack[i].r.volatileSeen = true;   // a child's write changes what every open parent read
        if (check.on && root instanceof UIElement e) {
            int[] n = writeLogs.computeIfAbsent(UiTiming.nameOf(e), k -> new int[1]);
            if (n[0]++ < 5) Log.say("uiRetainCheck " + UiTiming.nameOf(e) + ": render writes key " + key);
        }
    }

    /** The window reads the clock, random numbers or iterates a table: it is live. */
    static void noteVolatile() {
        if (!noting || suspended || !Threads.main()) return;
        rec.volatileSeen = true;
    }

    static void noteItemIcon(Object item) {
        if (!noting || suspended || item == null || !Threads.main()) return;
        rec.addIcon(new Icon((InventoryItem) item));
    }

    /** Lua logged an exception: whatever this render drew is not kept. */
    static void noteError() {
        if (!noting || suspended || !Threads.main()) return;
        rec.errorSeen = true;
    }

    // ---- always-on method-call tracker (main thread): a void Java call from Lua on a recorded element between
    // frames mutates it in ways no record fact can re-read, so its kept picture is dropped (findings G2-44).
    // Getters skip it (their answer is re-read at verify); a call inside the element's own open render is what
    // that picture is recording. shortcut: any void call between frames drops the picture, even one that changes
    // nothing; curate uiRetainExclude if a window re-records every frame.
    private static int trackDepth;
    private static final Object[] trackSelf = new Object[64];
    private static final boolean[] trackAnswered = new boolean[64];

    static void callTrackEnter(Object self) {
        if (!any || !Threads.main()) return;
        if (trackDepth < trackSelf.length) { trackSelf[trackDepth] = self; trackAnswered[trackDepth] = false; }
        trackDepth++;
    }

    static void callTrackAnswer() {
        if (!any || !Threads.main() || trackDepth == 0 || trackDepth > trackAnswered.length) return;
        trackAnswered[trackDepth - 1] = true;
    }

    static void callTrackExit() {
        if (!any || !Threads.main() || trackDepth == 0) return;
        trackDepth--;
        if (trackDepth >= trackSelf.length || trackAnswered[trackDepth]) return;   // a getter (answered) or beyond the table
        Object self = trackSelf[trackDepth];
        trackSelf[trackDepth] = null;
        if (self instanceof UIElement) {
            Record r = records.get(self);
            if (r != null && r.slice != null && !walkedNow(self)) r.slice = null;
        }
    }

    /** The elements whose own picture is open right now: a void call they make is what that picture records. */
    private static boolean walkedNow(Object self) {
        if (root == self) return true;
        for (int i = 0; i < sp; i++) if (stack[i].e == self) return true;
        return false;
    }

    private static final Call MOUSE_CALL = new Call(null, null, null);   // a mouse answer: kept as the position it came from

    static CallInfo info(Object caller) {
        CallInfo ci = infos.get(caller);
        if (ci == null && !infos.containsKey(caller)) {
            try {
                MethodCaller mc = (MethodCaller) caller;
                if (KahluaRuntime.hasCallerHandles())
                    ci = new CallInfo(KahluaRuntime.method(mc), KahluaRuntime.owner(mc), KahluaRuntime.hasSelf(mc));
            } catch (Throwable t) { ci = null; }
            infos.put(caller, ci);
        }
        if (ci != null) ci.lastFrame = uiFrame;
        return ci;
    }

    // ---- test entry points (package-private) ----

    /** Tests run on the test thread: it becomes the main thread, and r the open record. */
    static void openForTest(Record r) { openForTest(r, new Object(), null); }

    static void openForTest(Record r, Object rootElement, GenericSpriteRenderState s) {
        FrameClock.mainThread = Thread.currentThread();
        abort();
        root = rootElement;
        rec = r;
        noting = true;
        openState = s;
        openFrom = s == null ? 0 : s.numSprites;
    }

    static int depthForTest() { return depth; }

    static int stackForTest() { return sp; }

    static int recordCountForTest() { return records.size(); }
    static int infoCountForTest() { return infos.size(); }

    static void resetFramesForTest() { uiFrame = 0; }

    static int stencilForTest() { return (int) F.STENCIL.get(); }

    static void setStencilForTest(int v) { F.STENCIL.set(v); }

    static boolean openForTest() { return root != null; }

    static void closeForTest() { abort(); }

    static void putRecordForTest(Object e, Record r) { records.put(e, r); }

    static boolean moveInvariantForTest(Object e) { Record r = records.get(e); return r != null && r.moveInvariant; }
}
