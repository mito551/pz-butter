package pzbutter;

import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.Set;

/**
 * luaTickHz (inspired by PZO): handlers of the listed events (OnTick ...) run every n-th frame, n = round(fps/hz),
 * never staler than luaTickMaxStaleFrames. A handler measured cheaper than luaTickCheapUs, a pinned handler and a
 * handler of a mod named in luaTickModsEveryFrame run every frame. State is per (event slot, handler id), main thread.
 */
final class LuaTick {
    static final Guard guard = new Guard("luaTickHz");
    private static int hz, maxStale = 8;
    private static long cheapNs = 20_000L;
    private static Set<String> events = Set.of();
    private static String[] everyFrameMods = new String[0];

    private static final class H {
        long last = Long.MIN_VALUE / 2;
        double cost = -1;           // EWMA ns, -1 = never measured (runs every frame until it is)
        String pinned;
        boolean checked;
    }

    private static H[][] slots = new H[16][];
    private static long frame;
    private static long lastFrameNs;
    private static double fps = 60;
    private static final java.util.HashMap<String, Integer> SLOT_OF = new java.util.HashMap<>();
    private static final IdentityHashMap<Object, Integer> EVENT_SLOT = new IdentityHashMap<>();   // Event object -> slot or -1 (not listed)
    private static java.lang.reflect.Field nameField;

    private LuaTick() {}

    static void init() {
        int h = Settings.enabled ? Settings.num("luaTickHz", 0, 0, 240) : 0;
        configure(h, Set.of(Settings.text("luaTickEvents", "OnTick,OnPlayerUpdate,OnTickEvenPaused").split(",")),
            Settings.num("luaTickMaxStaleFrames", 8, 1, 600), Settings.num("luaTickCheapUs", 20, 0, 10_000) * 1000L,
            Settings.text("luaTickModsEveryFrame", "").split(","));
    }

    static void configure(int hzNew, Set<String> ev, int stale, long cheap, String... mods) {
        reset();
        hz = hzNew; events = ev; maxStale = Math.max(1, stale); cheapNs = cheap;
        everyFrameMods = Arrays.stream(mods).map(String::trim).filter(s -> !s.isEmpty()).toArray(String[]::new);
        guard.on = hz > 0;
    }

    /** Forget every per-session state (world exit, Core.ResetLua). The settings stay. */
    static void reset() {
        slots = new H[16][]; frame = 0; lastFrameNs = 0; fps = 60;
        SLOT_OF.clear(); EVENT_SLOT.clear();
        depth = 0; curSlot = -1; curBase = -1; curIdx = 0; callDepth = 0;
    }

    static void setFpsForTest(double f) { fps = f; }

    static long frame() { return frame; }

    /** Once per game frame (frame exit). */
    static void frameEnd(long nowNs) {
        frame++;
        if (lastFrameNs != 0 && nowNs > lastFrameNs) fps += (1e9 / (nowNs - lastFrameNs) - fps) * 0.05;
        lastFrameNs = nowNs;
    }

    private static H state(int slot, int handler) {
        if (slot >= slots.length) slots = Arrays.copyOf(slots, Math.max(slot + 1, slots.length * 2));
        H[] a = slots[slot];
        if (a == null) a = slots[slot] = new H[8];
        if (handler >= a.length) a = slots[slot] = Arrays.copyOf(a, Math.max(handler + 1, a.length * 2));
        H h = a[handler];
        return h != null ? h : (a[handler] = new H());
    }

    /** Should this handler run on this frame. Runs it (stamps its last frame) when true. */
    static boolean due(int slot, int handler, long frameNo) {
        if (hz <= 0) return true;
        H h = state(slot, handler);
        if (h.pinned != null || h.cost < 0 || h.cost < cheapNs) { h.last = frameNo; return true; }
        long n = Math.min(maxStale, Math.max(1, Math.round(fps / hz)));
        if (frameNo - h.last >= n) { h.last = frameNo; return true; }
        return false;
    }

    static void ran(int slot, int handler, long ns) {
        H h = state(slot, handler);
        h.cost = h.cost < 0 ? ns : h.cost + (ns - h.cost) * 0.25;
    }

    static void pin(int slot, int handler, String reason) { state(slot, handler).pinned = reason; }

    // ---- game glue (main thread) ----

    private static int depth;
    private static int[] slotStack = new int[16], baseStack = new int[16], idxStack = new int[16];
    private static int curSlot = -1, curBase = -1, curIdx;
    private static long[] startStack = new long[16];
    private static int[] handlerStack = new int[16];
    private static int callDepth;

    static void eventEnter(Object event) {
        if (depth == slotStack.length) { slotStack = Arrays.copyOf(slotStack, depth * 2); baseStack = Arrays.copyOf(baseStack, depth * 2); idxStack = Arrays.copyOf(idxStack, depth * 2); }
        slotStack[depth] = curSlot; baseStack[depth] = curBase; idxStack[depth] = curIdx; depth++;
        Integer s = EVENT_SLOT.get(event);
        if (s == null) {
            String name;
            try {
                if (nameField == null) nameField = event.getClass().getField("name");
                name = String.valueOf(nameField.get(event));
            } catch (ReflectiveOperationException e) { name = ""; }
            s = events.contains(name) ? SLOT_OF.computeIfAbsent(name, k -> SLOT_OF.size()) : -1;
            EVENT_SLOT.put(event, s);
        }
        curSlot = s; curBase = callDepth; curIdx = 0;   // only calls made directly by this trigger are its handlers
    }

    static void eventExit() {
        if (depth > 0) { depth--; curSlot = slotStack[depth]; curBase = baseStack[depth]; curIdx = idxStack[depth]; }
    }

    private static void push(long start, int packed) {
        if (callDepth == startStack.length) { startStack = Arrays.copyOf(startStack, callDepth * 2); handlerStack = Arrays.copyOf(handlerStack, callDepth * 2); }
        startStack[callDepth] = start; handlerStack[callDepth++] = packed;
    }

    /**
     * A call inside a listed event: true skips it. Handler id = its position among the trigger's calls (the event's callback
     * index; an add or remove shifts it for a frame or two, which only moves a handler's turn within luaTickMaxStaleFrames).
     * alreadySkipped: another gate skipped it; the entry is pushed so the exit stays balanced, nothing is stamped or measured.
     */
    static boolean callEnter(Object fn, boolean alreadySkipped) {
        int slot = curSlot;
        if (slot < 0 || callDepth != curBase) { push(0, -1); return false; }
        int id = curIdx++;
        if (alreadySkipped) { push(0, -1); return false; }
        H st = state(slot, id);
        if (!st.checked) {
            st.checked = true;
            String path = null;
            try { path = LuaBudget.pathOf.apply(fn); } catch (Throwable ignored) { }
            if (path != null) {
                String norm = path.replace('\\', '/');
                for (String m : everyFrameMods) if (norm.contains("/" + m + "/")) { st.pinned = "mod " + m; break; }
            }
        }
        if (!due(slot, id, frame)) { push(0, -1); return true; }
        push(System.nanoTime(), (slot << 20) | id);
        return false;
    }

    static void callExit() {
        if (callDepth == 0) return;
        callDepth--;
        int packed = handlerStack[callDepth];
        if (packed >= 0 && startStack[callDepth] != 0) ran(packed >>> 20, packed & 0xFFFFF, System.nanoTime() - startStack[callDepth]);
    }
}
