package pzbutter;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.Arrays;

/**
 * Viewpoint and its addons ask OpenGL some dozens of times a frame what is bound or switched on, to put it back later. A threaded driver finishes all
 * queued work before it answers: 20 % of the render thread's time on a drive, 12 % with a horde (2026-12-24, NVIDIA). bakeNoSyncState answers for the viewport, the
 * framebuffers and the program from a record of what was last set; this one adds the other states they ask for. It is fed where every Java caller
 * passes, in LWJGL's wrappers (GlPatches, GpuPatches), so game, addons and windows are seen as well. {@code glPushAttrib} and
 * {@code glPopAttrib} arrive through {@link GlPops}. What is not known is asked once and remembered. bakeNoSyncCheck compares every 256th answer.
 * Needs bakeNoSync and bakeNoSyncState. Render thread only, and only while Viewpoint is active. Measured by switching it inside one
 * launch (2026-12-24): 11 % less time a frame, less in 9 of 9 comparisons. Off: {@code overrides=-vp.glStateShadow}.
 */
public final class VpGlShadow {
    private VpGlShadow() {}

    /** The hooks ask {@link GlPops#MORE} first: without the switch this class never loads. */
    public static final AddonGate gate = AddonGate.shipped(Addons.VP, "glStateShadow");
    public static final int UNKNOWN = NoSync.UniformCache.MISS;

    private static final int TEXTURE0 = 0x84C0, UNITS = 192, TEXTURE_2D = 0x0DE1, TEXTURE_LAYERS = 0x8C1A, ARRAY = 0x8892, UNPACK = 0x88EC, INDIRECT = 0x8F3F, STORAGE = 0x90D2;
    private static final int P_UNIT = 0x84E0, P_TEXTURE = 0x8069, P_VAO = 0x85B5, P_ARRAY = 0x8894, P_UNPACK = 0x88EF, P_DEPTH_FUNC = 0x0B74, P_DEPTH_MASK = 0x0B72,
        P_STORAGE_ALIGN = 0x90DF, P_TEXTURE_ALIGN = 0x919F, P_SCISSOR = 0x0C10, P_LAYERS = 0x8C1D, P_SAMPLER = 0x8919, P_STORAGE = 0x90D3, P_CLEAR = 0x0C22;
    /** glPushAttrib groups. */
    private static final int B_ENABLE = 0x2000, B_DEPTH = 0x100, B_VIEWPORT = 0x800, B_SCISSOR = 0x80000, B_TEXTURE = 0x40000, B_COLOUR = 0x4000;
    /** Cull face, depth, stencil, blend, scissor; and the group each belongs to besides B_ENABLE. */
    private static final int[] CAPS = {0x0B44, 0x0B71, 0x0B90, 0x0BE2, 0x0C11}, GROUP = {0x8, B_DEPTH, 0x400, 0x4000, B_SCISSOR};

    private static int unit, maxUnit, vao, array, unpack, depthFunc, depthMask, storageAlign = UNKNOWN, textureAlign = UNKNOWN;
    private static final int[] layers = new int[UNITS], sampler = new int[UNITS], storageAt = new int[8];
    /** Single numbers by {@link #at}: the indirect and the storage buffer, then blending: source and destination of colour and of alpha, both equations. */
    private static final int BLEND = 2, NUMBERS = 8;
    private static final int[] number = new int[NUMBERS];
    private static final int[] texture = new int[UNITS], cap = new int[CAPS.length], scissor = new int[4], clear = new int[4];   // clear: the bits of its floats

    /** What a glPushAttrib saved: its groups, then unit, the texture of unit 0, depth function and mask, the scissor box, the switches, the viewport and whether it was known, how to blend, the clear colour. */
    private static final int DEEPEST = 16, S_MASK = 0, S_UNIT = 1, S_TEXTURE = 2, S_FUNC = 3, S_WRITE = 4, S_SCISSOR = 5, S_CAPS = 9, S_VIEW = S_CAPS + 5, S_BLEND = S_VIEW + 5, S_CLEAR = S_BLEND + NUMBERS - BLEND, SAVED = S_CLEAR + 4;
    private static final int[][] pushed = new int[DEEPEST][SAVED];
    /** The texture, the array texture and the sampler of every unit when the textures were pushed. */
    private static final int[][] units = new int[DEEPEST][3 * UNITS];
    private static final int[] pushedMaxUnit = new int[DEEPEST];
    private static int depth;

    static { forget(); }

    /** Listens for as long as it may ever answer: NoSync's switches can go off and on again. */
    private static boolean listens() { return gate.on && GpuPatches.glThread(); }

    private static boolean live() { return !mute && listens() && NoSync.guard.on && NoSync.stateGuard.on; }

    /** DevToggle's entry vp.glStateShadow: keeps listening, answers nothing. */
    static boolean mute;

    static void forget() {
        unit = vao = array = unpack = depthFunc = depthMask = UNKNOWN;
        maxUnit = 0;
        Arrays.fill(texture, UNKNOWN);
        Arrays.fill(layers, UNKNOWN);
        Arrays.fill(sampler, UNKNOWN);
        Arrays.fill(storageAt, UNKNOWN);
        Arrays.fill(number, UNKNOWN);
        Arrays.fill(cap, UNKNOWN);
        Arrays.fill(scissor, UNKNOWN);
        Arrays.fill(clear, UNKNOWN);
    }

    // ---- what was set ----

    public static void active(int name) {
        if (!listens()) return;
        if (name >= TEXTURE0 && name < TEXTURE0 + UNITS) {
            int u = name - TEXTURE0;
            unit = u;
            if (u > maxUnit) maxUnit = u;
        } else unit = UNKNOWN;
    }

    public static void bound(int target, int id) {
        try {
            if (target != TEXTURE_2D && target != TEXTURE_LAYERS || !listens()) return;
            int[] of = target == TEXTURE_2D ? texture : layers;
            if (unit != UNKNOWN) of[unit] = id;
            else Arrays.fill(of, 0, maxUnit + 1, UNKNOWN);   // one of them changed
        } catch (Throwable t) { gate.fail(t); }
    }

    /** glBindTextureUnit, glBindTextures: the call does not say what kind of texture it is. */
    public static void unitsBound(int first, int count) {
        try {
            if (!listens()) return;
            int end = Math.min(first + count, UNITS);
            for (int u = Math.max(first, 0); u < end; u++) texture[u] = layers[u] = UNKNOWN;
            if (end - 1 > maxUnit) maxUnit = end - 1;
        } catch (Throwable t) { gate.fail(t); }
    }

    /** A deleted texture leaves 0 behind where it was bound. */
    public static void deleted(int id) {
        if (id == 0 || !listens()) return;
        int lim = maxUnit + 1;
        for (int u = 0; u < lim; u++) {
            if (texture[u] == id) texture[u] = 0;
            if (layers[u] == id) layers[u] = 0;
        }
        int dlim = Math.min(depth, DEEPEST);
        for (int i = 0; i < dlim; i++) {
            if (pushed[i][S_TEXTURE] == id) pushed[i][S_TEXTURE] = UNKNOWN;
            if ((pushed[i][S_MASK] & B_TEXTURE) == 0) continue;
            int[] ui = units[i];
            int plim = pushedMaxUnit[i] + 1;
            for (int u = 0; u < plim; u++) {
                if (ui[u] == id) ui[u] = UNKNOWN;
                if (ui[UNITS + u] == id) ui[UNITS + u] = UNKNOWN;
            }
        }
    }

    public static void deletedAll(Object ids) {
        try {
            if (ids instanceof IntBuffer b) for (int i = b.position(); i < b.limit(); i++) deleted(b.get(i));
            else if (ids instanceof int[] a) for (int id : a) deleted(id);
            else if (ids instanceof Integer id) deleted((int) id);
        } catch (Throwable t) { gate.fail(t); }
    }

    public static void buffer(int target, int id) {
        if (target != ARRAY && target != UNPACK && target != INDIRECT && target != STORAGE || !listens()) return;
        if (target == ARRAY) array = id;
        else if (target == UNPACK) unpack = id;
        else number[target == INDIRECT ? 0 : 1] = id;
    }

    /** glBindBufferBase, glBindBufferRange: the numbered place and the plain one. */
    public static void bufferAt(int target, int place, int id) {
        if (target != STORAGE || !listens()) return;
        number[1] = id;
        if (place >= 0 && place < storageAt.length) storageAt[place] = id;
    }

    public static void storageUnknown() { try { if (listens()) { number[1] = UNKNOWN; Arrays.fill(storageAt, UNKNOWN); } } catch (Throwable t) { gate.fail(t); } }

    public static void buffersDeleted() { if (listens()) { array = unpack = number[0] = UNKNOWN; storageUnknown(); } }

    public static void sampler(int place, int id) {
        if (place >= 0 && place < UNITS && listens()) {
            sampler[place] = id;
            if (place > maxUnit) maxUnit = place;
        }
    }

    /** Several at once, or deleted ones. */
    public static void samplersUnknown() {
        try {
            if (!listens()) return;
            Arrays.fill(sampler, 0, maxUnit + 1, UNKNOWN);
            int dlim = Math.min(depth, DEEPEST);
            for (int i = 0; i < dlim; i++) {
                if ((pushed[i][S_MASK] & B_TEXTURE) != 0) Arrays.fill(units[i], 2 * UNITS, 2 * UNITS + pushedMaxUnit[i] + 1, UNKNOWN);
            }
        } catch (Throwable t) { gate.fail(t); }
    }

    /** UNKNOWN for one draw buffer of many. */
    public static void blend(int from, int to, int alphaFrom, int alphaTo) { if (listens()) { number[2] = from; number[3] = to; number[4] = alphaFrom; number[5] = alphaTo; } }

    public static void equation(int colour, int alpha) { if (listens()) { number[6] = colour; number[7] = alpha; } }

    private static int at(int name) {
        return switch (name) {
            case 0x8F43 -> 0;
            case P_STORAGE -> 1;
            case 0x80C9 -> 2;
            case 0x80C8 -> 3;
            case 0x80CB -> 4;
            case 0x80CA -> 5;
            case 0x8009 -> 6;
            case 0x883D -> 7;
            default -> -1;
        };
    }

    public static void vertexArray(int id) { if (listens()) vao = id; }

    private static int capIndex(int name) {
        return switch (name) {
            case 0x0B44 -> 0;
            case 0x0B71 -> 1;
            case 0x0B90 -> 2;
            case 0x0BE2 -> 3;
            case 0x0C11 -> 4;
            default -> -1;
        };
    }

    public static void enabled(int name, int on) {
        int i = capIndex(name);
        if (i >= 0 && listens()) cap[i] = on;
    }

    public static void depthFunc(int f) { if (listens()) depthFunc = f; }

    public static void depthMask(boolean on) { if (listens()) depthMask = on ? 1 : 0; }

    public static void scissor(int x, int y, int w, int h) { if (listens()) { scissor[0] = x; scissor[1] = y; scissor[2] = w; scissor[3] = h; } }

    /** Outside 0 to 1 the driver's answer depends on the framebuffer: left to it, and for the same reason no answer of it is kept. */
    private static int kept(float v) { return v >= 0 && v <= 1 ? Float.floatToRawIntBits(v) : UNKNOWN; }

    public static void clearColour(float r, float g, float b, float a) {
        try {
            if (!listens()) return;
            clear[0] = kept(r); clear[1] = kept(g); clear[2] = kept(b); clear[3] = kept(a);
        } catch (Throwable t) { gate.fail(t); }
    }

    static void pushed(int mask) {
        if (!listens()) return;
        if (depth < DEEPEST) {
            int[] s = pushed[depth];
            s[S_MASK] = mask; s[S_UNIT] = unit; s[S_TEXTURE] = texture[0]; s[S_FUNC] = depthFunc; s[S_WRITE] = depthMask;
            System.arraycopy(scissor, 0, s, S_SCISSOR, 4);
            System.arraycopy(cap, 0, s, S_CAPS, cap.length);
            System.arraycopy(NoSync.state.viewport, 0, s, S_VIEW, 4);
            s[S_VIEW + 4] = NoSync.state.viewportKnown ? 1 : 0;
            System.arraycopy(number, BLEND, s, S_BLEND, NUMBERS - BLEND);
            System.arraycopy(clear, 0, s, S_CLEAR, 4);
            if ((mask & B_TEXTURE) != 0) {
                int lim = maxUnit + 1;
                pushedMaxUnit[depth] = maxUnit;
                System.arraycopy(texture, 0, units[depth], 0, lim);
                System.arraycopy(layers, 0, units[depth], UNITS, lim);
                System.arraycopy(sampler, 0, units[depth], 2 * UNITS, lim);
            }
        }
        depth++;
    }

    /** True when nothing is known any more: bakeNoSyncState then forgets the viewport and the framebuffers. No attribute group holds the framebuffers. */
    static boolean popped(boolean client) {
        if (!listens()) return true;
        if (client) { vao = array = unpack = UNKNOWN; return false; }
        if (depth == 0 || depth > DEEPEST) { depth = Math.max(depth - 1, 0); forget(); return true; }   // pushed before we listened, or too deep
        int[] s = pushed[--depth];
        int mask = s[S_MASK];
        for (int i = 0; i < cap.length; i++) if ((mask & (B_ENABLE | GROUP[i])) != 0) cap[i] = s[S_CAPS + i];
        if ((mask & B_DEPTH) != 0) { depthFunc = s[S_FUNC]; depthMask = s[S_WRITE]; }
        if ((mask & B_SCISSOR) != 0) System.arraycopy(s, S_SCISSOR, scissor, 0, 4);
        if ((mask & B_COLOUR) != 0) { System.arraycopy(s, S_BLEND, number, BLEND, NUMBERS - BLEND); System.arraycopy(s, S_CLEAR, clear, 0, 4); }
        if ((mask & B_TEXTURE) != 0) {
            int plim = pushedMaxUnit[depth] + 1;
            int lim = maxUnit + 1;
            same(texture, 0, plim, lim);
            same(layers, UNITS, plim, lim);
            same(sampler, 2 * UNITS, plim, lim);
            texture[0] = s[S_TEXTURE]; unit = s[S_UNIT];
            if (unit != UNKNOWN && unit > maxUnit) maxUnit = unit;
        }
        if ((mask & B_VIEWPORT) != 0) {
            if (s[S_VIEW + 4] == 1) NoSync.state.viewport(s[S_VIEW], s[S_VIEW + 1], s[S_VIEW + 2], s[S_VIEW + 3]);
            else NoSync.state.viewportKnown = false;
        }
        return false;
    }

    /** Which units a pop brings back is the driver's affair: one that is as it was at the push is known either way, any other is not. */
    private static void same(int[] now, int from, int plim, int lim) {
        int[] then = units[depth];
        int n = Math.min(plim, lim);
        for (int u = 0; u < n; u++) if (now[u] != then[from + u]) now[u] = UNKNOWN;
        if (lim > plim) Arrays.fill(now, plim, lim, UNKNOWN);
    }

    // ---- what is asked ----

    /** glGetInteger: the answer, or UNKNOWN. */
    static int integer(int name) {
        if (!live()) return UNKNOWN;
        return switch (name) {
            case P_UNIT -> unit == UNKNOWN ? UNKNOWN : TEXTURE0 + unit;
            case P_TEXTURE -> unit == UNKNOWN ? UNKNOWN : texture[unit];
            case P_VAO -> vao;
            case P_ARRAY -> array;
            case P_UNPACK -> unpack;
            case P_DEPTH_FUNC -> depthFunc;
            case P_STORAGE_ALIGN -> storageAlign;
            case P_TEXTURE_ALIGN -> textureAlign;
            case P_LAYERS -> unit == UNKNOWN ? UNKNOWN : layers[unit];
            case P_SAMPLER -> unit == UNKNOWN ? UNKNOWN : sampler[unit];
            default -> { int i = at(name); yield i < 0 ? UNKNOWN : number[i]; }
        };
    }

    /** glGetIntegeri: the answer, or UNKNOWN. */
    public static int integerAt(int name, int place) {
        try {
            if (name != P_STORAGE || place < 0 || place >= storageAt.length || !live() || storageAt[place] == UNKNOWN) return UNKNOWN;
            NoSync.stateAnswered++;
            return storageAt[place];
        } catch (Throwable t) { gate.fail(t); return UNKNOWN; }
    }

    public static void learnAt(int name, int place, int v) { if (name == P_STORAGE && place >= 0 && place < storageAt.length && live()) storageAt[place] = v; }

    /** The driver's answer to a glGetInteger. */
    static void learn(int name, int v) {
        if (!live()) return;
        switch (name) {
            case P_UNIT -> {
                if (v >= TEXTURE0 && v < TEXTURE0 + UNITS) {
                    int u = v - TEXTURE0;
                    unit = u;
                    if (u > maxUnit) maxUnit = u;
                } else unit = UNKNOWN;
            }
            case P_TEXTURE -> { if (unit != UNKNOWN) texture[unit] = v; }
            case P_VAO -> vao = v;
            case P_ARRAY -> array = v;
            case P_UNPACK -> unpack = v;
            case P_DEPTH_FUNC -> depthFunc = v;
            case P_STORAGE_ALIGN -> storageAlign = v;
            case P_TEXTURE_ALIGN -> textureAlign = v;
            case NoSync.StateRecord.DRAW_BINDING -> NoSync.state.draw = v;
            case NoSync.StateRecord.READ_BINDING -> NoSync.state.read = v;
            case P_LAYERS -> { if (unit != UNKNOWN) layers[unit] = v; }
            case P_SAMPLER -> { if (unit != UNKNOWN) sampler[unit] = v; }
            default -> { int i = at(name); if (i >= 0) number[i] = v; }
        }
    }

    /** glIsEnabled, and glGetBoolean of the depth mask: 1, 0 or UNKNOWN. */
    public static int on(int name) {
        try {
            if (!live()) return UNKNOWN;
            int known;
            if (name == P_DEPTH_MASK) known = depthMask;
            else {
                int i = capIndex(name);
                known = i >= 0 ? cap[i] : UNKNOWN;
            }
            if (known == UNKNOWN) return UNKNOWN;
            NoSync.stateAnswered++;
            if (NoSync.check && NoSync.checker.due()) {
                int d = driver.on(name) ? 1 : 0;
                if (d != known) { NoSync.mismatch(name == P_DEPTH_MASK ? "depth mask" : "switch 0x" + Integer.toHexString(name), known, d); learnOn(name, d == 1); return d; }
            }
            return known;
        } catch (Throwable t) { gate.fail(t); return UNKNOWN; }
    }

    public static void learnOn(int name, boolean on) { if (name == P_DEPTH_MASK) depthMask(on); else enabled(name, on ? 1 : 0); }

    /** glGetIntegerv of the viewport into a buffer, or of the scissor box: true when answered. */
    public static boolean four(int name, Object out) {
        try {
            if (name != NoSync.StateRecord.VIEWPORT && name != P_SCISSOR || !live()) return false;
            int[] from = name == P_SCISSOR ? scissor : NoSync.state.viewport;
            if (name == P_SCISSOR ? scissor[0] == UNKNOWN : !NoSync.state.viewportKnown) return false;
            if (out instanceof int[] a && a.length >= 4) System.arraycopy(from, 0, a, 0, 4);
            else if (out instanceof IntBuffer b && b.remaining() >= 4) for (int i = 0; i < 4; i++) b.put(b.position() + i, from[i]);
            else return false;
            NoSync.stateAnswered++;
            return true;
        } catch (Throwable t) { gate.fail(t); return false; }
    }

    public static void learnFour(int name, Object out) {
        try {
            if (name != NoSync.StateRecord.VIEWPORT && name != P_SCISSOR || !live()) return;
            int v0, v1, v2, v3;
            if (out instanceof int[] a && a.length >= 4) { v0 = a[0]; v1 = a[1]; v2 = a[2]; v3 = a[3]; }
            else if (out instanceof IntBuffer b && b.remaining() >= 4) { int pos = b.position(); v0 = b.get(pos); v1 = b.get(pos + 1); v2 = b.get(pos + 2); v3 = b.get(pos + 3); }
            else return;
            if (name == P_SCISSOR) { scissor[0] = v0; scissor[1] = v1; scissor[2] = v2; scissor[3] = v3; }
            else NoSync.state.viewport(v0, v1, v2, v3);
        } catch (Throwable t) { gate.fail(t); }
    }

    /** glGetFloatv of the clear colour: true when answered. */
    public static boolean floats(int name, Object out) {
        try {
            if (name != P_CLEAR || !live()) return false;
            for (int bits : clear) if (bits == UNKNOWN) return false;   // also -0
            if (out instanceof float[] a && a.length >= 4) for (int i = 0; i < 4; i++) a[i] = Float.intBitsToFloat(clear[i]);
            else if (out instanceof FloatBuffer b && b.remaining() >= 4) for (int i = 0; i < 4; i++) b.put(b.position() + i, Float.intBitsToFloat(clear[i]));
            else return false;
            NoSync.stateAnswered++;
            return true;
        } catch (Throwable t) { gate.fail(t); return false; }
    }

    /** glIsProgram: 1 or UNKNOWN. A yes is kept with the program's uniform places, which go when it is linked again or deleted. */
    public static int program(int id) {
        try {
            if (!live() || NoSync.uniforms.get(id, "is a program") != 1) return UNKNOWN;
            NoSync.stateAnswered++;
            return 1;
        } catch (Throwable t) { gate.fail(t); return UNKNOWN; }
    }

    public static void learnProgram(int id, boolean yes) { try { if (yes && live()) NoSync.uniforms.put(id, "is a program", 1); } catch (Throwable t) { gate.fail(t); } }

    /** glGetFragDataLocation: kept with the program's uniform places, which go when it is linked again or deleted. */
    public static int output(int program, CharSequence name) {
        if (!live()) return org.lwjgl.opengl.GL30.glGetFragDataLocation(program, name);
        String key = "output " + name;
        int at = NoSync.uniforms.get(program, key);
        if (at == UNKNOWN) NoSync.uniforms.put(program, key, at = org.lwjgl.opengl.GL30.glGetFragDataLocation(program, name));
        return at;
    }

    /** The driver's side of a check; tests swap it. */
    interface Driver { boolean on(int name); }
    static final Driver LWJGL = name -> name == P_DEPTH_MASK ? org.lwjgl.opengl.GL11C.glGetBoolean(name) : org.lwjgl.opengl.GL11C.glIsEnabled(name);
    static Driver driver = LWJGL;

    static void resetForTest() { forget(); depth = 0; storageAlign = textureAlign = UNKNOWN; driver = LWJGL; }
}
