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
    interface Driver { int integer(int pname); void viewport(int[] out4); void activeTexture(int unitEnum); }

    static Driver driver = new Driver() {
        public int integer(int pname) { return org.lwjgl.opengl.GL11.glGetInteger(pname); }
        public void viewport(int[] out4) { org.lwjgl.opengl.GL11.glGetIntegerv(P_VIEWPORT, out4); }
        public void activeTexture(int unitEnum) { org.lwjgl.opengl.GL13.glActiveTexture(unitEnum); }
    };

    /** devGlStateCheck: every read also asks the driver; the first 10 disagreements are logged. */
    static boolean check;
    static int disagreements;
    private static long compared;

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
        if (compared++ % 10000 == 0) Log.say("glShadow: " + compared + " reads compared, " + disagreements + " disagreements");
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

    /** The 2D binding of unit u. The driver answers for the active unit only, so asking it (a miss, or the check) switches to u and back (C-554). */
    static int readTexture2d(int u) {
        int known = texture2d(u);
        if (feeding() && known != UNKNOWN && !check) return known;
        int active = readActiveTexture(), want = TEXTURE0 + u;
        if (active != want) driver.activeTexture(want);
        int v = answer(known, P_TEX2D, "texture2d");
        if (feeding() && u >= 0 && u < UNITS && unit == u && texRead[u] == UNKNOWN) texRead[u] = v;
        if (active != want) driver.activeTexture(active);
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

    // Direct-indexed primitive uniform cache for locations 0..255 (99.9% of GLSL uniforms) with O(1) epoch clear; overflow map only for >=256.
    private static final int UC_DIRECT = 256;
    private static final int[] ucFGen = new int[UC_DIRECT], ucIGen = new int[UC_DIRECT];
    private static final int[] ucFVal = new int[UC_DIRECT];
    private static final long[] ucIVal = new long[UC_DIRECT];
    private static int ucEpoch = 1;
    private static final java.util.HashMap<Integer, Long> ucFOver = new java.util.HashMap<>(8);
    private static final java.util.HashMap<Integer, Long> ucIOver = new java.util.HashMap<>(8);

    static void ucClear() {
        if (++ucEpoch == 0) {
            java.util.Arrays.fill(ucFGen, 0);
            java.util.Arrays.fill(ucIGen, 0);
            ucEpoch = 1;
        }
        if (!ucFOver.isEmpty()) ucFOver.clear();
        if (!ucIOver.isEmpty()) ucIOver.clear();
    }

    /** The glUseProgram advice face: the cache means the CURRENT program only. */
    @Guarded(value = "ucGuard", check = true)
    public static void ucUse() {
        ucClear();
    }

    /** True when the exact same value is already uploaded at that location. kind: true = 1f, false = 1i. */
    @Guarded(value = "ucGuard", orElse = "false", check = true)
    public static boolean ucSame(int location, float v, boolean kind) {
        if ((location & ~(UC_DIRECT - 1)) == 0) {
            if (kind) return ucFGen[location] == ucEpoch && ucFVal[location] == Float.floatToRawIntBits(v);
            return ucIGen[location] == ucEpoch && ucIVal[location] == (long) v;
        }
        java.util.HashMap<Integer, Long> m = kind ? ucFOver : ucIOver;
        if (m.isEmpty()) return false;
        long raw = kind ? (long) Float.floatToRawIntBits(v) : (long) v;
        Long cur = m.get(location);
        return cur != null && cur.longValue() == raw;
    }

    @Guarded(value = "ucGuard", check = true)
    public static void ucThrough(int location, float v, boolean kind) {
        if ((location & ~(UC_DIRECT - 1)) == 0) {
            if (kind) { ucFGen[location] = ucEpoch; ucFVal[location] = Float.floatToRawIntBits(v); }
            else { ucIGen[location] = ucEpoch; ucIVal[location] = (long) v; }
            return;
        }
        (kind ? ucFOver : ucIOver).put(location, kind ? (long) Float.floatToRawIntBits(v) : (long) v);
    }

    /** Static-final VarHandles for ShaderUniformSetter so ucInvoke needs zero reflection and zero synchronization. */
    private static final class UcHandles {
        static final java.lang.invoke.VarHandle LOC, TYPE, F1, I1;
        static final Throwable ERR;
        static {
            java.lang.invoke.VarHandle loc = null, type = null, f1 = null, i1 = null;
            Throwable err = null;
            try {
                Class<?> c = zombie.core.opengl.ShaderUniformSetter.class;
                var l = Game.lookup(c);
                loc = l.findVarHandle(c, "location", int.class);
                type = l.findVarHandle(c, "type", c.getDeclaredField("type").getType());
                f1 = l.findVarHandle(c, "f1", float.class);
                i1 = l.findVarHandle(c, "i1", int.class);
            } catch (Throwable t) { err = t; }
            LOC = loc; TYPE = type; F1 = f1; I1 = i1; ERR = err;
        }
    }

    /** The invoke advice face: true = skip the stock body (a 1f/1i already on the program); anything else stocks it. */
    public static boolean ucInvoke(Object self) {
        if (!ucGuard.on) return false;
        try {
            if (UcHandles.ERR != null) throw UcHandles.ERR;
            var s = (zombie.core.opengl.ShaderUniformSetter) self;
            int ord = ((Enum<?>) UcHandles.TYPE.get(s)).ordinal(); // 1 = 1f, 2 = 1i (the game's tableswitch order)
            if (ord == 1) {
                int loc = (int) UcHandles.LOC.get(s);
                int bits = Float.floatToRawIntBits((float) UcHandles.F1.get(s));
                if ((loc & ~(UC_DIRECT - 1)) == 0) {
                    if (ucFGen[loc] == ucEpoch && ucFVal[loc] == bits) return true;
                    ucFGen[loc] = ucEpoch;
                    ucFVal[loc] = bits;
                    return false;
                }
                float fv = Float.intBitsToFloat(bits);
                if (ucSame(loc, fv, true)) return true;
                ucThrough(loc, fv, true);
                return false;
            }
            if (ord == 2) {
                int loc = (int) UcHandles.LOC.get(s);
                long iv = (long) (float) (int) UcHandles.I1.get(s);
                if ((loc & ~(UC_DIRECT - 1)) == 0) {
                    if (ucIGen[loc] == ucEpoch && ucIVal[loc] == iv) return true;
                    ucIGen[loc] = ucEpoch;
                    ucIVal[loc] = iv;
                    return false;
                }
                float fv = (float) (int) UcHandles.I1.get(s);
                if (ucSame(loc, fv, false)) return true;
                ucThrough(loc, fv, false);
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

    // Flat (unit, target) -> texture name for standard units 0..15 and 4 common targets; fallback map only for rare units/targets.
    private static final int[] tcBoundArr = new int[UNITS * 4];
    private static final java.util.HashMap<Long, Integer> tcBoundOver = new java.util.HashMap<>(4);
    static int tcUnit = 33984;   // GL_TEXTURE0, the GL default

    // Primitive open-addressed table for (name, pname, target) -> value; O(1) clear via epoch, zero boxing.
    private static final int TC_SLOTS = 4096, TC_MASK = TC_SLOTS - 1;
    private static final long[] tcKeys = new long[TC_SLOTS];
    private static final int[] tcVals = new int[TC_SLOTS];
    private static final int[] tcGen = new int[TC_SLOTS];
    private static int tcEpoch = 1;
    static { java.util.Arrays.fill(tcBoundArr, UNKNOWN); }

    private static int tcHash(long key) { return (int) ((key * 0x9E3779B97F4A7C15L) >>> 52) & TC_MASK; }

    private static int tcBoundIdx(int unit, int target) {
        int u = unit - TEXTURE0;
        if (u < 0 || u >= UNITS) return -1;
        int s = targetSlot(target);
        return s < 4 ? (u << 2) | s : -1;
    }

    private static void tcClearParams() {
        if (++tcEpoch == 0) {
            java.util.Arrays.fill(tcGen, 0);
            tcEpoch = 1;
        }
    }

    static void tcClearAll() {
        java.util.Arrays.fill(tcBoundArr, UNKNOWN);
        if (!tcBoundOver.isEmpty()) tcBoundOver.clear();
        tcClearParams();
    }

    @Guarded(value = "tcGuard", check = true)
    public static void tcBind(int target, int name) {
        int idx = tcBoundIdx(tcUnit, target);
        if (idx >= 0) tcBoundArr[idx] = name;
        else tcBoundOver.put(((long) tcUnit << 32) | target, name);
    }

    /** Tracked with the key off too, so the unit is right whenever the cache is on. */
    public static void tcActive(int unit) {
        try { tcUnit = unit; } catch (Throwable ignored) { }
    }

    /** The argument of any glDeleteTextures: a name, a buffer or an array of names. */
    @Guarded(value = "tcGuard", check = true)
    public static void tcDeletedAll(Object names) {
        if (names instanceof java.nio.IntBuffer b) for (int i = b.position(); i < b.limit(); i++) tcDeleted2(b.get(i));
        else if (names instanceof int[] a) for (int name : a) tcDeleted2(name);
        else tcDeleted2((Integer) names);
    }

    @Guarded(value = "tcGuard", check = true)
    public static void tcDeleted2(int name) {
        long targetName = name & 0xffffffffL;
        int ep = tcEpoch;
        for (int idx = 0; idx < TC_SLOTS; ) {
            if (tcGen[idx] == ep && (tcKeys[idx] >>> 32) == targetName) {
                int hole = idx;
                int j = (hole + 1) & TC_MASK;
                while (tcGen[j] == ep) {
                    int h = tcHash(tcKeys[j]);
                    if (((hole - h) & TC_MASK) < ((j - h) & TC_MASK)) {
                        tcKeys[hole] = tcKeys[j];
                        tcVals[hole] = tcVals[j];
                        tcGen[hole] = ep;
                        hole = j;
                    }
                    j = (j + 1) & TC_MASK;
                }
                tcGen[hole] = 0;
                // Re-inspect idx in case a shifted entry also belonged to the deleted texture name.
            } else {
                idx++;
            }
        }
    }

    public static boolean tcParam(int name, int target, int pname, int value) {
        if (!tcGuard.on) return false;
        long key = ((long) name << 32) | ((long) (pname & 0xffff) << 16) | (target & 0xffff);
        int ep = tcEpoch;
        int i = tcHash(key);
        for (int probe = 0; probe < TC_SLOTS; probe++, i = (i + 1) & TC_MASK) {
            if (tcGen[i] != ep) return false;
            if (tcKeys[i] == key) return tcVals[i] == value;
        }
        return false;
    }

    public static void tcParamThrough(int name, int target, int pname, int value) {
        if (!tcGuard.on) return;
        long key = ((long) name << 32) | ((long) (pname & 0xffff) << 16) | (target & 0xffff);
        int ep = tcEpoch;
        int i = tcHash(key);
        for (int probe = 0; probe < TC_SLOTS; probe++, i = (i + 1) & TC_MASK) {
            if (tcGen[i] != ep) {
                tcGen[i] = ep;
                tcKeys[i] = key;
                tcVals[i] = value;
                return;
            }
            if (tcKeys[i] == key) {
                tcVals[i] = value;
                return;
            }
        }
        // Table full: clear epoch and store so probe loops never saturate.
        tcClearParams();
        int s = tcHash(key);
        tcGen[s] = tcEpoch;
        tcKeys[s] = key;
        tcVals[s] = value;
    }

    /** The param advice face: true = skip the stock send (same value for that texture already sent). */
    @Guarded(value = "tcGuard", orElse = "false", check = true)
    public static boolean onParam(int target, int pname, int value) {
        int name;
        int idx = tcBoundIdx(tcUnit, target);
        if (idx >= 0) {
            name = tcBoundArr[idx];
            if (name == UNKNOWN) {
                tcClearParams();
                return false;
            }
        } else {
            Integer boxed = tcBoundOver.isEmpty() ? null : tcBoundOver.get(((long) tcUnit << 32) | target);
            if (boxed == null) {
                tcClearParams();
                return false;
            }
            name = boxed;
        }
        long key = ((long) name << 32) | ((long) (pname & 0xffff) << 16) | (target & 0xffff);
        int ep = tcEpoch;
        int i = tcHash(key);
        for (int probe = 0; probe < TC_SLOTS; probe++, i = (i + 1) & TC_MASK) {
            if (tcGen[i] != ep) {
                tcGen[i] = ep;
                tcKeys[i] = key;
                tcVals[i] = value;
                return false;
            }
            if (tcKeys[i] == key) {
                if (tcVals[i] == value) return true;
                tcVals[i] = value;
                return false;
            }
        }
        tcClearParams();
        int s = tcHash(key);
        tcGen[s] = tcEpoch;
        tcKeys[s] = key;
        tcVals[s] = value;
        return false;
    }
}
