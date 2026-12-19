package pzbutter;
// TODO: Variant rounds (V-037)

// TODO: Variant rounds (V-001)
/**
 * Shadow of the GL state the game sets, to count redundant calls (OWN 7.2) and, through the getters, to answer glGet readbacks
 * (Plan 39 C7). Render thread, no allocation. A value of UNKNOWN makes the next call of its kind a miss, and a getter answers UNKNOWN
 * until a hook has seen a call since the last invalidate(). A reader that gets UNKNOWN asks the driver once and learns the answer.
 * Blend is tracked, never counted. The hooks run when any reader is on (see GlCounts.init), not only with glCounters.
 */
public final class GlShadow {
    private GlShadow() {}

    static final int UNKNOWN = Integer.MIN_VALUE;
    private static final int TEXTURE0 = 0x84C0, UNITS = 16, SLOTS = 4096, MASK = SLOTS - 1;

    private static int program = UNKNOWN, unit = UNKNOWN, depthFunc = UNKNOWN, depthMask = UNKNOWN;
    private static int blendS = UNKNOWN, blendD = UNKNOWN;
    private static final int[][] tex = new int[UNITS][5];
    private static final int[] buf = new int[4], fbo = new int[3];
    /** 2D binding per unit, recorded only while the active unit was known (the counter assumes unit 0 when it is not). */
    private static final int[] texRead = new int[UNITS];
    private static final int[] view = new int[4], scis = new int[4];
    // uniforms: open-addressed on (program, location); a slot is live when gen[i] == epoch
    private static final long[] ukey = new long[SLOTS];
    private static final int[] uval = new int[SLOTS * 4], ugen = new int[SLOTS];
    private static int epoch = 1;
    /** The uniform table is the diagnostic counter only (glCounters): readers do not need it. */
    static boolean uniforms;

    static { invalidate(); }

    private static void count(boolean hit) { GlCounts.C[hit ? GlCounts.STATE_HIT : GlCounts.STATE_MISS]++; }

    static void invalidate() {
        program = unit = depthFunc = depthMask = blendS = blendD = UNKNOWN;
        for (int[] t : tex) java.util.Arrays.fill(t, UNKNOWN);
        java.util.Arrays.fill(buf, UNKNOWN);
        java.util.Arrays.fill(fbo, UNKNOWN);
        java.util.Arrays.fill(texRead, UNKNOWN);
        java.util.Arrays.fill(view, UNKNOWN);
        java.util.Arrays.fill(scis, UNKNOWN);
        if (++epoch == 0) { java.util.Arrays.fill(ugen, 0); epoch = 1; }   // clear by epoch; a wrap clears for real
    }

    /** C-317: glPopAttrib and glPopClientAttrib restore bindings, texture params, viewport and more with no bind call, so nothing known before survives. */
    static void popped() {
        invalidate();
        tcClearAll();
        tcUnit = UNKNOWN;
    }

    static void program(int id) { count(program == id); program = id; }

    static void activeTexture(int unitEnum) { int u = unitEnum - TEXTURE0; count(unit == u); unit = u; }

    private static int targetSlot(int target) {
        return switch (target) { case 0x0DE1 -> 0; case 0x806F -> 1; case 0x8513 -> 2; case 0x8C1A -> 3; default -> 4; };
    }

    static void texture(int target, int id) {
        int u = unit == UNKNOWN ? 0 : unit;
        GlCounts.C[u >= 0 && u < 8 ? GlCounts.TEX_BIND_0 + u : GlCounts.TEX_BIND_HIGH]++;
        int[] row = u >= 0 && u < UNITS ? tex[u] : tex[UNITS - 1];
        int s = targetSlot(target);
        if (s == 0 && unit != UNKNOWN && u >= 0 && u < UNITS) texRead[u] = id;
        count(row[s] == id);
        row[s] = id;
    }

    static void buffer(int target, int id) {
        int s = switch (target) { case 0x8892 -> 0; case 0x8893 -> 1; case 0x8A11 -> 2; default -> 3; };
        count(buf[s] == id);
        buf[s] = id;
    }

    static void framebuffer(int target, int id) {
        int s = switch (target) { case 0x8CA9 -> 0; case 0x8CA8 -> 1; default -> 2; };
        count(fbo[s] == id);
        fbo[s] = id;
        if (target == 0x8D40) { fbo[0] = id; fbo[1] = id; }   // GL_FRAMEBUFFER binds both: the counter above keeps its slot
    }

    private static void rect(int[] a, int x, int y, int w, int h) {
        count(a[0] == x && a[1] == y && a[2] == w && a[3] == h);
        a[0] = x; a[1] = y; a[2] = w; a[3] = h;
    }

    static void viewport(int x, int y, int w, int h) { rect(view, x, y, w, h); }

    static void scissor(int x, int y, int w, int h) { rect(scis, x, y, w, h); }

    static void depthFunc(int func) { count(depthFunc == func); depthFunc = func; }

    static void depthMask(boolean on) { int v = on ? 1 : 0; count(depthMask == v); depthMask = v; }

    static void blendFunc(int s, int d) { blendS = s; blendD = d; }

    static void uniform(int location, float a, float b, float c, float d, int n) {
        int ia = Float.floatToRawIntBits(a), ib = Float.floatToRawIntBits(b), ic = Float.floatToRawIntBits(c), id = Float.floatToRawIntBits(d);
        long key = ((long) program << 32) | (location & 0xFFFFFFFFL);
        int i = (int) ((key * 0x9E3779B97F4A7C15L) >>> 52) & MASK;   // 12 bits of the golden-ratio hash
        for (int probe = 0; probe < SLOTS; probe++, i = (i + 1) & MASK) {
            int v = i << 2;
            if (ugen[i] != epoch) {   // free slot: first sight of this uniform
                ugen[i] = epoch; ukey[i] = key;
                uval[v] = ia; uval[v + 1] = ib; uval[v + 2] = ic; uval[v + 3] = id;
                count(false);
                return;
            }
            if (ukey[i] == key) {
                boolean same = uval[v] == ia && (n < 2 || uval[v + 1] == ib) && (n < 3 || uval[v + 2] == ic) && (n < 4 || uval[v + 3] == id);
                uval[v] = ia; uval[v + 1] = ib; uval[v + 2] = ic; uval[v + 3] = id;
                count(same);
                return;
            }
        }
        count(false);   // table full: count a miss, never skip
    }

    /** A buffer was deleted: a binding to it is gone (the driver rebinds 0). */
    static void bufferDeleted(int id) { for (int i = 0; i < buf.length; i++) if (buf[i] == id) buf[i] = UNKNOWN; }

    // ---- readable state (Plan 39 C7) ----

    private static final int P_PROGRAM = 0x8B8D, P_ACTIVE = 0x84E0, P_ARRAY = 0x8894, P_DRAW = 0x8CA6, P_READ = 0x8CAA, P_TEX2D = 0x8069, P_VIEWPORT = 0x0BA2;

    /** The driver's side of a readback; tests swap it. */
    interface Driver { int integer(int pname); void viewport(int[] out4); }

    static Driver driver = new Driver() {
        public int integer(int pname) { return org.lwjgl.opengl.GL11.glGetInteger(pname); }
        public void viewport(int[] out4) { org.lwjgl.opengl.GL11.glGetIntegerv(P_VIEWPORT, out4); }
    };

    /** devGlStateCheck: every read also asks the driver; the first 10 disagreements are logged. */
    static boolean check;
    static int disagreements;

    /** True while the hooks feed the shadow; off, every getter answers UNKNOWN and readers go to the driver. */
    static boolean feeding() { return GlCounts.guard.on; }

    static int program() { return program; }
    static int activeTexture() { return unit == UNKNOWN ? UNKNOWN : TEXTURE0 + unit; }
    static int texture2d(int u) { return u >= 0 && u < UNITS ? texRead[u] : UNKNOWN; }
    static int arrayBuffer() { return buf[0]; }
    static int drawFbo() { return fbo[0]; }
    static int readFbo() { return fbo[1]; }

    /** Copies the viewport into out4 and says true when it is known. */
    static boolean viewport(int[] out4) {
        if (view[0] == UNKNOWN) return false;
        System.arraycopy(view, 0, out4, 0, 4);
        return true;
    }

    private static void verify(String what, int shadow, int driverValue) {
        if (shadow == driverValue) return;
        if (++disagreements <= 10) Log.say("glShadow: " + what + " shadow " + shadow + " but the driver says " + driverValue);
    }

    /** The answer, from the shadow when known (and not checking), else from the driver, learned when the hooks feed. */
    private static int answer(int known, int pname, String what) {
        if (!feeding()) return driver.integer(pname);
        if (known == UNKNOWN) return driver.integer(pname);
        if (check) { int d = driver.integer(pname); verify(what, known, d); return d; }   // checking: the driver is the truth
        return known;
    }

    static int readProgram() { int v = answer(program, P_PROGRAM, "program"); if (feeding() && program == UNKNOWN) program = v; return v; }

    static int readActiveTexture() { int v = answer(activeTexture(), P_ACTIVE, "activeTexture"); if (feeding() && unit == UNKNOWN) unit = v - TEXTURE0; return v; }

    static int readArrayBuffer() { int v = answer(buf[0], P_ARRAY, "arrayBuffer"); if (feeding() && buf[0] == UNKNOWN) buf[0] = v; return v; }

    static int readDrawFbo() { int v = answer(fbo[0], P_DRAW, "drawFbo"); if (feeding() && fbo[0] == UNKNOWN) fbo[0] = v; return v; }

    static int readReadFbo() { int v = answer(fbo[1], P_READ, "readFbo"); if (feeding() && fbo[1] == UNKNOWN) fbo[1] = v; return v; }

    /** The 2D binding of unit u; the driver answers for the active unit, so a miss on another unit is a driver call for that unit's turn: callers read it with u active. */
    static int readTexture2d(int u) {
        int v = answer(texture2d(u), P_TEX2D, "texture2d");
        if (feeding() && u >= 0 && u < UNITS && unit == u && texRead[u] == UNKNOWN) texRead[u] = v;
        return v;
    }

    /** The 2D binding of whichever unit is active. */
    static int readTexture2dActive() { int a = readActiveTexture(); return readTexture2d(a - TEXTURE0); }

    static void readViewport(int[] out4) {
        if (feeding() && viewport(out4)) { if (check) { int[] d = new int[4]; driver.viewport(d); for (int i = 0; i < 4; i++) verify("viewport[" + i + "]", out4[i], d[i]); } return; }
        driver.viewport(out4);
        if (feeding()) System.arraycopy(out4, 0, view, 0, 4);
    }

    static void resetForTest() { invalidate(); check = false; disagreements = 0; }

    static void uniformI(int location, int a, int b, int c, int d, int n) {
        uniform(location, Float.intBitsToFloat(a), Float.intBitsToFloat(b), Float.intBitsToFloat(c), Float.intBitsToFloat(d), n);
    }

    // ---- uniformCache: 1f/1i uniforms already on the program skip their upload; a program bind clears it ----

    public static final Guard ucGuard = new Guard("uniformCache");

    @Guarded("ucGuard")
    static void initUc() {
        ucGuard.arm();
        if (!ucGuard.on) ucClear();
    }

    static final java.util.HashMap<Integer, Long> ucF = new java.util.HashMap<>();
    static final java.util.HashMap<Integer, Long> ucI = new java.util.HashMap<>();

    static void ucClear() {
        ucF.clear();
        ucI.clear();
    }

    /** The glUseProgram advice face: the cache means the CURRENT program only. */
    @Guarded(value = "ucGuard", check = true)
    public static void ucUse() {
        ucClear();
    }

    /** True when the exact same value is already uploaded at that location. kind: true = 1f, false = 1i. */
    @Guarded(value = "ucGuard", orElse = "false", check = true)
    public static boolean ucSame(int location, float v, boolean kind) {
        java.util.HashMap<Integer, Long> m = kind ? ucF : ucI;
        long raw = kind ? (long) Float.floatToRawIntBits(v) : (long) v;
        Long cur = m.get(location);
        return cur != null && cur.longValue() == raw;
    }

    @Guarded(value = "ucGuard", check = true)
    public static void ucThrough(int location, float v, boolean kind) {
        (kind ? ucF : ucI).put(location, kind ? (long) Float.floatToRawIntBits(v) : (long) v);
    }

    static java.lang.reflect.Field ucLocation, ucType, ucF1, ucI1;

    static synchronized void ucReflect() throws Exception {
        if (ucLocation != null) return;
        Class<?> c = zombie.core.opengl.ShaderUniformSetter.class;
        ucLocation = c.getDeclaredField("location");
        ucType = c.getDeclaredField("type");
        ucF1 = c.getDeclaredField("f1");
        ucI1 = c.getDeclaredField("i1");
        for (java.lang.reflect.Field f : new java.lang.reflect.Field[] {ucLocation, ucType, ucF1, ucI1}) f.setAccessible(true);
    }

    /** The invoke advice face: true = skip the stock body (a 1f/1i already on the program); anything else stocks it. */
    public static boolean ucInvoke(Object self) {
        if (!ucGuard.on) return false;
        try {
            ucReflect();
            int ord = ((Enum<?>) ucType.get(self)).ordinal(); // 1 = 1f, 2 = 1i (the game's tableswitch order)
            if (ord == 1) {
                int loc = ucLocation.getInt(self);
                if (ucSame(loc, ucF1.getFloat(self), true)) return true;
                ucThrough(loc, ucF1.getFloat(self), true);
                return false;
            }
            if (ord == 2) {
                int loc = ucLocation.getInt(self);
                if (ucSame(loc, (float) ucI1.getInt(self), false)) return true;
                ucThrough(loc, (float) ucI1.getInt(self), false);
                return false;
            }
            return false;
        } catch (Throwable t) {
            ucGuard.fail(t);
            return false;
        }
    }

    // ---- texParamCache: texture parameters are re-sent only when they change for that texture ----

    public static final Guard tcGuard = new Guard("texParamCache");

    @Guarded("tcGuard")
    static void initTc2() {
        tcGuard.arm();
        if (!tcGuard.on) tcClearAll();
    }

    static final java.util.HashMap<Long, Integer> tcBound = new java.util.HashMap<>();   // (unit, target) -> name
    static int tcUnit = 33984;   // GL_TEXTURE0, the GL default
    static final java.util.HashMap<Long, Integer> tcParams = new java.util.HashMap<>();

    static void tcClearAll() {
        tcBound.clear();
        tcParams.clear();
    }

    @Guarded(value = "tcGuard", check = true)
    public static void tcBind(int target, int name) {
        tcBound.put(((long) tcUnit << 32) | target, name);
    }

    /** Tracked with the key off too, so the unit is right whenever the cache is on. */
    public static void tcActive(int unit) {
        try { tcUnit = unit; } catch (Throwable ignored) { }
    }

    @Guarded(value = "tcGuard", check = true)
    public static void tcDeleted2(int name) {
        tcParams.keySet().removeIf(k -> (k >>> 32) == (name & 0xffffffffL));
    }

    public static boolean tcParam(int name, int target, int pname, int value) {
        if (!tcGuard.on) return false;
        long key = ((long) name << 32) | ((long) (pname & 0xffff) << 16) | (target & 0xffff);
        Integer cur = tcParams.get(key);
        return cur != null && cur.intValue() == value;
    }

    public static void tcParamThrough(int name, int target, int pname, int value) {
        if (!tcGuard.on) return;
        long key = ((long) name << 32) | ((long) (pname & 0xffff) << 16) | (target & 0xffff);
        tcParams.put(key, value);
    }

    /** The param advice face: true = skip the stock send (same value for that texture already sent). */
    @Guarded(value = "tcGuard", orElse = "false", check = true)
    public static boolean onParam(int target, int pname, int value) {
        Integer name = tcBound.get(((long) tcUnit << 32) | target);
        if (name == null) {
            tcParams.clear();
            return false;
        }
        if (tcParam(name, target, pname, value)) return true;
        tcParamThrough(name, target, pname, value);
        return false;
    }
}
