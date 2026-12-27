package pzbutter;

import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.util.HashMap;
import java.util.HashSet;

/**
 * bakeNoSync: a threaded driver finishes all queued work before it answers a question that returns a value. The game asks a few on its
 * bake and draw paths (a new texture or framebuffer name, a framebuffer completeness check, a uniform location, which program is current).
 * Here they are answered from our own records: names come from pools the driver filled 64 at a time (one question per 64), a framebuffer
 * shape the driver called complete once is complete again, a uniform location is remembered per program until the program is relinked or
 * deleted, and the current program is whatever {@code glUseProgram} last set. Every answer is the driver's own, so it is right for every
 * caller while the record holds. {@code bakeNoSyncCheck} asks the driver again for every 256th answer and logs a difference.
 *
 * <p>The cores and enter/exit state machine live here behind one {@link Driver} seam; {@link GpuPatches} and {@link GlPatches} carry only
 * thin {@code @Patch} adapters. Render (GL context) thread only.
 */
public final class NoSync {
    private NoSync() {}

    public static final Guard guard = new Guard("bakeNoSync");
    /** bakeNoSyncCheck: every 256th answer is also asked of the driver. */
    static boolean check;

    /** bakeNoSyncState (Plan 9b B3): the viewport and the framebuffer bindings are answered from a record. Needs bakeNoSync. */
    public static final Guard stateGuard = new Guard("bakeNoSyncState");

    static void init() {
        guard.arm();
        check = guard.on && Settings.flag("bakeNoSyncCheck");
        stateGuard.arm();
        if (!guard.on) stateGuard.on = false;
        if (guard.on) Log.say("bakeNoSync on" + (check ? ", checking every 256th answer against the driver" : "") + (stateGuard.on ? ", viewport and framebuffer bindings recorded" : ""));
    }

    static final int POOL = 64, LOW = 16;
    static final int FRAMEBUFFER_COMPLETE = 0x8CD5, CURRENT_PROGRAM = 0x8B8D, GL_FRAMEBUFFER = 0x8D40;

    /** The driver's side of check readbacks; production uses LWJGL GL*C (under the hooked wrappers), tests swap it. */
    interface Driver {
        int integer(int pname);
        int uniform(int program, CharSequence name);
        int status();
        void viewport(int[] out);
    }

    static final class LwjglDriver implements Driver {
        public int integer(int pname) { return org.lwjgl.opengl.GL11C.glGetInteger(pname); }
        public int uniform(int program, CharSequence name) { return org.lwjgl.opengl.GL20C.glGetUniformLocation(program, name); }
        public int status() { return org.lwjgl.opengl.GL30C.glCheckFramebufferStatus(GL_FRAMEBUFFER); }
        public void viewport(int[] out) { org.lwjgl.opengl.GL11C.glGetIntegerv(StateRecord.VIEWPORT, out); }
    }

    static Driver driver = new LwjglDriver();

    /** Driver-made names nobody has bound, handed out last in, first out. */
    static final class NamePool {
        private final int[] names = new int[POOL];
        private int n;

        int take() { return n == 0 ? -1 : names[--n]; }
        void add(int name) { if (name > 0 && n < POOL) names[n++] = name; }
        boolean low() { return n < LOW; }
        int size() { return n; }
        void clear() { n = 0; }
    }

    /** Framebuffer shapes the driver has called complete (primitive long[] list: typically <16 unique shapes, zero boxing). */
    static final class ShapeMemo {
        private long[] keys = new long[16];
        private int count;
        long current = -1;
        int depth;

        static long key(int w, int h, boolean depthTex, int dw, int dh, boolean depthRb) {
            if (w < 0 || h < 0 || w > 0xFFFF || h > 0xFFFF) return -1;
            if (!depthTex) { dw = 0; dh = 0; }
            else if (dw <= 0 || dh <= 0 || dw > 0x7FFF || dh > 0x7FFF) return -1;
            return (long) w | (long) h << 16 | (long) dw << 32 | (long) dh << 47 | (depthRb ? 1L << 62 : 0L);
        }

        boolean complete(long key) {
            if (key < 0) return false;
            for (int i = 0; i < count; i++) if (keys[i] == key) return true;
            return false;
        }

        void remember(long key, int status) {
            if (key < 0 || status != FRAMEBUFFER_COMPLETE) return;
            for (int i = 0; i < count; i++) if (keys[i] == key) return;
            if (count == keys.length) keys = java.util.Arrays.copyOf(keys, count * 2);
            keys[count++] = key;
        }

        void forget(long key) {
            for (int i = 0; i < count; i++) {
                if (keys[i] == key) { keys[i] = keys[--count]; return; }
            }
        }

        void enter(long key) { if (depth++ == 0) current = key; }
        void exit() { if (depth > 0 && --depth == 0) current = -1; }
        void clear() { count = 0; current = -1; depth = 0; }
    }

    /** Uniform locations per (program, name); -1 (not found) is an answer too. 1-slot program cache skips Integer boxing. */
    static final class UniformCache {
        static final int MISS = Integer.MIN_VALUE;
        private final HashMap<Integer, HashMap<String, Integer>> byProgram = new HashMap<>();
        private int lastProg = Integer.MIN_VALUE;
        private HashMap<String, Integer> lastMap;

        int get(int program, CharSequence name) {
            if (name == null) return MISS;
            HashMap<String, Integer> m = program == lastProg ? lastMap : byProgram.get(program);
            if (m == null) return MISS;
            lastProg = program; lastMap = m;
            String key = name instanceof String s ? s : name.toString();
            Integer v = m.get(key);
            return v == null ? MISS : v;
        }

        void put(int program, CharSequence name, int loc) {
            if (name == null || loc == MISS) return;
            HashMap<String, Integer> m = program == lastProg ? lastMap : byProgram.get(program);
            if (m == null) {
                m = new HashMap<>();
                byProgram.put(program, m);
            }
            lastProg = program; lastMap = m;
            m.put(name instanceof String s ? s : name.toString(), loc);
        }

        void drop(int program) {
            if (program == lastProg) { lastProg = Integer.MIN_VALUE; lastMap = null; }
            byProgram.remove(program);
        }

        void clear() { byProgram.clear(); lastProg = Integer.MIN_VALUE; lastMap = null; }
    }

    /** The program glUseProgram last set; unknown until the first one after install. */
    static final class ProgramRecord {
        static final int UNKNOWN = -1;
        int current = UNKNOWN;
        final java.util.BitSet confirmed = new java.util.BitSet(128);

        void used(int program) { current = program >= 0 ? program : UNKNOWN; }
        int answer(int pname) { return pname == CURRENT_PROGRAM && current >= 0 ? current : UniformCache.MISS; }
        void forget() { current = UNKNOWN; }
        void gone(int program) { if (program >= 0) confirmed.clear(program); if (current == program) current = UNKNOWN; }
    }

    /** The draw and read framebuffer bindings and the viewport as the game last set them. */
    static final class StateRecord {
        static final int UNKNOWN = -1, FRAMEBUFFER = 0x8D40, DRAW = 0x8CA9, READ = 0x8CA8, DRAW_BINDING = 0x8CA6, READ_BINDING = 0x8CAA, VIEWPORT = 0x0BA2;
        int draw = UNKNOWN, read = UNKNOWN;
        final int[] viewport = new int[4];
        boolean viewportKnown;

        void bound(int target, int fb) {
            if (fb < 0) { forgetBindings(); return; }
            if (target == FRAMEBUFFER) { draw = fb; read = fb; }
            else if (target == DRAW) draw = fb;
            else if (target == READ) read = fb;
            else forgetBindings();
        }

        void viewport(int x, int y, int w, int h) { viewport[0] = x; viewport[1] = y; viewport[2] = w; viewport[3] = h; viewportKnown = true; }

        int answer(int pname) {
            if (pname == DRAW_BINDING && draw >= 0) return draw;
            if (pname == READ_BINDING && read >= 0) return read;
            return UniformCache.MISS;
        }

        boolean copyViewport(int[] out) {
            if (!viewportKnown || out == null || out.length < 4) return false;
            System.arraycopy(viewport, 0, out, 0, 4);
            return true;
        }

        void forgetBindings() { draw = UNKNOWN; read = UNKNOWN; }
        void forget() { forgetBindings(); viewportKnown = false; }
    }

    /** bakeNoSyncCheck's cadence and its log budget. */
    static final class CheckCounter {
        private int calls;
        int mismatches;

        boolean due() { return (++calls & 255) == 0; }
        boolean log() { return ++mismatches <= 5; }
        void clear() { calls = 0; mismatches = 0; }
    }

    static final NamePool textures = new NamePool(), framebuffers = new NamePool(), renderbuffers = new NamePool();
    static final ShapeMemo shapes = new ShapeMemo();
    static final UniformCache uniforms = new UniformCache();
    static final ProgramRecord programs = new ProgramRecord();
    static final CheckCounter checker = new CheckCounter();
    static final StateRecord state = new StateRecord();
    static long stateAnswered;
    static long namesPooled, fboAnswered, uniformsAnswered, programAnswered, asked;

    static final int K_NONE = 0, K_TEXTURE = 1, K_FRAMEBUFFER = 2, K_RENDERBUFFER = 3, K_STATUS = 4, K_UNIFORM = 5, K_INTEGER = 6;
    static int pendingKind, pendingInt;

    // ---- enter/exit state machine (render thread) ----

    private static boolean pend(int kind, int answer) {
        pendingInt = answer;
        pendingKind = kind;
        return true;
    }

    private static boolean pending(int kind) {
        if (pendingKind != kind || !GpuPatches.glThread()) return false;
        pendingKind = K_NONE;
        return true;
    }

    static void mismatch(String what, int record, int driverVal) {
        if (checker.log())
            Log.say("bakeNoSync: the " + what + " record said " + record + ", the driver " + driverVal);
    }

    public static boolean onGenTexture() {
        if (!guard.on || !GpuPatches.glThread()) return false;
        try {
            int n = textures.take();
            if (n <= 0) return false;
            namesPooled++;
            return pend(K_TEXTURE, n);
        } catch (Throwable t) { guard.fail(t); return false; }
    }

    public static int onGenTextureExit(int ret) { return pending(K_TEXTURE) ? pendingInt : ret; }

    public static boolean onGenFramebuffer() {
        if (!guard.on || !GpuPatches.glThread()) return false;
        try {
            int n = framebuffers.take();
            if (n <= 0) return false;
            namesPooled++;
            return pend(K_FRAMEBUFFER, n);
        } catch (Throwable t) { guard.fail(t); return false; }
    }

    public static int onGenFramebufferExit(int ret) { return pending(K_FRAMEBUFFER) ? pendingInt : ret; }

    public static boolean onGenRenderbuffer() {
        if (!guard.on || !GpuPatches.glThread()) return false;
        try {
            int n = renderbuffers.take();
            if (n <= 0) return false;
            namesPooled++;
            return pend(K_RENDERBUFFER, n);
        } catch (Throwable t) { guard.fail(t); return false; }
    }

    public static int onGenRenderbufferExit(int ret) { return pending(K_RENDERBUFFER) ? pendingInt : ret; }

    public static void onFboInitEnter(Object color, Object depth, boolean depthRb) {
        if (!guard.on || !GpuPatches.glThread()) return;
        try {
            long key = -1;
            if (color instanceof zombie.interfaces.ITexture c) {
                boolean dt = depth instanceof zombie.interfaces.ITexture;
                int dw = 0, dh = 0;
                if (dt) { zombie.interfaces.ITexture d = (zombie.interfaces.ITexture) depth; dw = d.getWidthHW(); dh = d.getHeightHW(); }
                key = ShapeMemo.key(c.getWidthHW(), c.getHeightHW(), dt, dw, dh, depthRb);
            }
            shapes.enter(key);
        } catch (Throwable t) { guard.fail(t); }
    }

    public static void onFboInitExit() {
        if (!guard.on || !GpuPatches.glThread()) return;
        try { shapes.exit(); }
        catch (Throwable t) { guard.fail(t); }
    }

    public static boolean onFboStatus() {
        if (!guard.on || !GpuPatches.glThread()) return false;
        try {
            long k = shapes.current;
            if (k < 0 || !shapes.complete(k)) return false;
            fboAnswered++;
            return pend(K_STATUS, FRAMEBUFFER_COMPLETE);
        } catch (Throwable t) { guard.fail(t); return false; }
    }

    public static int onFboStatusExit(int ret) {
        if (pendingKind != K_STATUS && !guard.on) return ret;
        if (!GpuPatches.glThread()) return ret;
        try {
            if (pending(K_STATUS)) {
                int a = pendingInt;
                if (check && checker.due()) {
                    int d = driver.status();
                    if (d != a) {
                        mismatch("framebuffer shape", a, d);
                        shapes.forget(shapes.current);
                        return d;
                    }
                }
                return a;
            }
            asked++;
            shapes.remember(shapes.current, ret);
        } catch (Throwable t) { guard.fail(t); }
        return ret;
    }

    public static boolean onUniform(int program, CharSequence name) {
        if (!guard.on || !GpuPatches.glThread()) return false;
        try {
            int loc = uniforms.get(program, name);
            if (loc == UniformCache.MISS) return false;
            uniformsAnswered++;
            return pend(K_UNIFORM, loc);
        } catch (Throwable t) { guard.fail(t); return false; }
    }

    public static int onUniformExit(int program, CharSequence name, int ret) {
        if (pendingKind != K_UNIFORM && !guard.on) return ret;
        if (!GpuPatches.glThread()) return ret;
        try {
            if (pending(K_UNIFORM)) {
                int a = pendingInt;
                if (check && checker.due()) {
                    int d = driver.uniform(program, name);
                    if (d != a) {
                        mismatch("uniform location", a, d);
                        uniforms.put(program, name, d);
                        return d;
                    }
                }
                return a;
            }
            asked++;
            uniforms.put(program, name, ret);
        } catch (Throwable t) { guard.fail(t); }
        return ret;
    }

    public static void onProgramGone(int program) {
        if (!guard.on || !GpuPatches.glThread()) return;
        try { uniforms.drop(program); programs.gone(program); }
        catch (Throwable t) { guard.fail(t); }
    }

    public static void onUseProgram(int program) {
        if (!guard.on || !GpuPatches.glThread()) return;
        try {
            programs.used(program);
            if (program > 0 && !programs.confirmed.get(program)) {
                programs.confirmed.set(program);
                if (driver.integer(CURRENT_PROGRAM) != program) {
                    programs.confirmed.clear(program);
                    programs.forget();
                }
            }
        } catch (Throwable t) { guard.fail(t); }
    }

    public static boolean onGetInteger(int pname) {
        if (!guard.on || !GpuPatches.glThread()) return false;
        try {
            int a = programs.answer(pname);
            if (a == UniformCache.MISS && stateGuard.on) {
                a = state.answer(pname);
                if (a == UniformCache.MISS && GlPops.MORE) a = VpGlShadow.integer(pname);
                if (a != UniformCache.MISS) stateAnswered++;
            } else if (a != UniformCache.MISS) programAnswered++;
            if (a == UniformCache.MISS) return false;
            return pend(K_INTEGER, a);
        } catch (Throwable t) { guard.fail(t); return false; }
    }

    public static void onBindFramebuffer(int target, int fb) {
        if (!stateGuard.on || !guard.on || !GpuPatches.glThread()) return;
        try { state.bound(target, fb); }
        catch (Throwable t) { stateGuard.fail(t); }
    }

    public static void onDeleteFramebuffers() {
        if (!stateGuard.on || !GpuPatches.glThread()) return;
        try { state.forgetBindings(); }
        catch (Throwable t) { stateGuard.fail(t); }
    }

    public static void onViewport(int x, int y, int w, int h) {
        if (!stateGuard.on || !guard.on || !GpuPatches.glThread()) return;
        try { state.viewport(x, y, w, h); }
        catch (Throwable t) { stateGuard.fail(t); }
    }

    /** glPopAttrib / glPopClientAttrib can restore viewport and bindings without calling glViewport/glBindFramebuffer. */
    public static void onPopAttrib() {
        if (!stateGuard.on || !guard.on || !GpuPatches.glThread()) return;
        try { state.forget(); }
        catch (Throwable t) { stateGuard.fail(t); }
    }

    public static boolean onGetIntegerv(int pname, int[] out) {
        if (pname != StateRecord.VIEWPORT || !stateGuard.on || !guard.on || !GpuPatches.glThread()) return false;
        try {
            if (!state.copyViewport(out)) return false;
            stateAnswered++;
            if (check && checker.due()) {
                int[] d = new int[4];
                driver.viewport(d);
                if (!java.util.Arrays.equals(d, java.util.Arrays.copyOf(out, 4))) {
                    if (checker.log()) Log.say("bakeNoSync: the viewport record said " + java.util.Arrays.toString(java.util.Arrays.copyOf(out, 4)) + ", the driver " + java.util.Arrays.toString(d));
                    state.viewport(d[0], d[1], d[2], d[3]);
                    System.arraycopy(d, 0, out, 0, 4);
                }
            }
            return true;
        } catch (Throwable t) { stateGuard.fail(t); return false; }
    }

    public static int onGetIntegerExit(int pname, int ret) {
        if (pendingKind != K_INTEGER) { if (GlPops.MORE) VpGlShadow.learn(pname, ret); return ret; }
        if (!pending(K_INTEGER)) return ret;
        int a = pendingInt;
        if (check && checker.due()) {
            try {
                int d = driver.integer(pname);
                if (d != a) {
                    if (pname == CURRENT_PROGRAM) {
                        mismatch("current shader", a, d);
                        programs.used(d);
                    } else if (GlPops.MORE && pname != StateRecord.DRAW_BINDING && pname != StateRecord.READ_BINDING) {
                        mismatch("state 0x" + Integer.toHexString(pname), a, d);
                        VpGlShadow.learn(pname, d);
                    } else {
                        mismatch(pname == StateRecord.DRAW_BINDING ? "draw framebuffer" : "read framebuffer", a, d);
                        if (pname == StateRecord.DRAW_BINDING) state.draw = d; else state.read = d;
                    }
                    return d;
                }
            } catch (Throwable t) { guard.fail(t); }
        }
        return a;
    }

    // ---- GL pool top-up (render thread) ----

    private static IntBuffer scratch;

    static void topUp() {
        if (textures.low()) {
            IntBuffer b = scratch(POOL - textures.size());
            org.lwjgl.opengl.GL11.glGenTextures(b);
            drain(b, textures);
        }
        if (framebuffers.low()) {
            IntBuffer b = scratch(POOL - framebuffers.size());
            org.lwjgl.opengl.GL30.glGenFramebuffers(b);
            drain(b, framebuffers);
        }
        if (renderbuffers.low()) {
            IntBuffer b = scratch(POOL - renderbuffers.size());
            org.lwjgl.opengl.GL30.glGenRenderbuffers(b);
            drain(b, renderbuffers);
        }
    }

    private static IntBuffer scratch(int n) {
        if (scratch == null) scratch = java.nio.ByteBuffer.allocateDirect(POOL * 4).order(ByteOrder.nativeOrder()).asIntBuffer();
        scratch.clear();
        scratch.limit(n);
        return scratch;
    }

    private static void drain(IntBuffer b, NamePool p) {
        for (int i = 0; i < b.limit(); i++) p.add(b.get(i));
    }

    static void resetForTest() {
        guard.on = false;
        check = false;
        textures.clear(); framebuffers.clear(); renderbuffers.clear();
        shapes.clear(); uniforms.clear(); programs.forget(); programs.confirmed.clear(); checker.clear();
        stateGuard.on = false; state.forget(); stateAnswered = 0;
        namesPooled = fboAnswered = uniformsAnswered = programAnswered = asked = 0;
        pendingKind = K_NONE; pendingInt = 0;
        driver = new LwjglDriver();
    }
}
