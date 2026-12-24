package pzbutter;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Array;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.function.IntFunction;
import java.util.function.IntUnaryOperator;
import zombie.core.textures.TextureID;

/** G7a: 28-byte far-shell vertices (stock 40) + the two shader edits that read them. Held: -Dpzbutter.vp.shellPack=true.
 *  Source vertex = 14 floats (position 0-2, UV 3-4, colour/rect 5-8, normal 9-11, fill 12, raw flags 13). Pure: no Viewpoint types. */
public final class VpShellPack {
    private VpShellPack() {}

    public static final int BYTES = 28;
    public static final int SRC_FLOATS = 14;

    private static final String ATTRS = """
        layout(location = 0) in vec3 aPos;
        layout(location = 1) in vec2 aUv;
        layout(location = 2) in vec4 aRect;
        layout(location = 3) in vec3 aNormal;
        layout(location = 4) in float aFill;
        layout(location = 5) in int aFlags;
        layout(location = 6) in int aDraw;
        """;

    private static final String PACKED = """
        layout(location = 0) in vec3 aPosPacked;
        layout(location = 1) in vec2 aUvPacked;
        layout(location = 2) in vec4 aRectPacked;
        layout(location = 3) in vec3 aNormalPacked;
        layout(location = 4) in float aFillPacked;
        layout(location = 5) in int aFlagsPacked;
        layout(location = 6) in int aDraw;
        """;

    private static final String UNPACK = """
            vec3 aPos = aPosPacked * (1.0 / 256.0);
            vec2 aUv = aUvPacked;
            vec4 aRect = aRectPacked;
            vec3 aNormal = aNormalPacked;
            float aFill = aFillPacked;
            int aFlags = aFlagsPacked;
        """;

    public static void pack(float[] src, int off, ByteBuffer out) {
        out.order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < 3; i++) out.putShort((short) Math.round(clamp(src[off + i], -127.99f, 127.99f) * 256));
        out.putShort(halfBits(src[off + 12]));
        out.putShort(halfBits(src[off + 3]));
        out.putShort(halfBits(src[off + 4]));
        for (int i = 5; i <= 8; i++) out.putShort((short) Math.round(clamp(src[off + i], 0, 1) * 65535));
        for (int i = 9; i <= 11; i++) out.put((byte) Math.round(clamp(src[off + i], -1, 1) * 127));
        out.put((byte) 0);
        out.putInt(Float.floatToRawIntBits(src[off + 13]));
    }

    public static void unpack(ByteBuffer in, float[] dst, int off) {
        in.order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < 3; i++) dst[off + i] = in.getShort() / 256.0f;
        dst[off + 12] = halfFloat(in.getShort());
        dst[off + 3] = halfFloat(in.getShort());
        dst[off + 4] = halfFloat(in.getShort());
        for (int i = 5; i <= 8; i++) dst[off + i] = (in.getShort() & 0xFFFF) / 65535.0f;
        for (int i = 9; i <= 11; i++) dst[off + i] = in.get() / 127.0f;
        in.get();
        dst[off + 13] = Float.intBitsToFloat(in.getInt());
    }

    /** Replaces the stock attribute block with the packed one and inserts the unpack prologue after `anchor`; null when either anchor is missing. Already-patched text returns unchanged. */
    public static String patch(String source, String anchor) {
        if (source.indexOf("aPosPacked") >= 0) return source;
        int attrs = source.indexOf(ATTRS);
        if (attrs < 0) return null;
        int at = source.indexOf(anchor, attrs);
        if (at < 0) return null;
        int lineEnd = source.indexOf('\n', at);
        if (lineEnd < 0) return null;
        return source.substring(0, attrs) + PACKED + source.substring(attrs + ATTRS.length(), lineEnd + 1) + UNPACK + source.substring(lineEnd + 1);
    }

    public static String patchVert(String source) { return patch(source, "void main() {"); }

    public static String patchVertexGlsl(String source) { return patch(source, "void fetchFarShell() {"); }

    public static long cacheKey(long viewpointKey) { return viewpointKey ^ 0x5A17_3D2C_9E4B_8F61L; }

    // ---- Task 12: session latch + wiring -----------------------------------------------

    public static final AddonGate gate = Addons.vpGap("shellPack");
    /** 0 = no shells yet, 1 = off for this session, 2 = both shader edits applied. */
    static volatile int state;
    static boolean vertSeen, irisSeen;

    public static boolean active() { return state == 2; }

    static void resetLatch() { state = 0; vertSeen = false; irisSeen = false; }

    static void latchOff(String why) {
        if (state != 0) return;
        state = 1;
        System.out.println("[PZ Butter Viewpoint] shellPack off: " + why);
    }

    /** First shell activity before both shaders were seen: the session stays stock. */
    static void latchIfShell() { if (state == 0) latchOff("first shell before both shaders seen"); }

    public static String noteVert(String path, String text) {
        if (state == 1 || path == null || !path.endsWith("far_shell.vert")) return text;
        if (!gate.on) return text;
        String out = patchVert(text);
        if (out == null) { latchOff("far_shell.vert text unknown"); return text; }
        if (state == 0) { vertSeen = true; if (irisSeen) state = 2; }
        return out;
    }

    public static String noteIris(String name, String text) {
        if (state == 1 || name == null || !name.endsWith("iris/far_shell_vertex.glsl")) return text;
        if (!gate.on) return text;
        String out = patchVertexGlsl(text);
        if (out == null) { latchOff("iris/far_shell_vertex.glsl text unknown"); return text; }
        if (state == 0) { irisSeen = true; if (vertSeen) state = 2; }
        return out;
    }

    /** Guard for every shell-data hook: true only when both shaders were seen first. */
    static boolean shouldReplace() {
        if (!gate.on) return false;
        if (state == 0) { latchIfShell(); return false; }
        return state == 2;
    }

    // ---- reflective bindings ------------------------------------------------------------

    private static boolean bound;
    private static Class<?> arenaCls, pageCls, rangesCls, quadCls, treeCls, fgsCls, poolCls;
    private static java.lang.invoke.VarHandle pagesVH, pageVerticesVH, pageSlotVH, pageVertexBufferVH, pageUsedVH, pageFreeVH,
        fgsPagesVH, fgsPackedVH, fgsVerticesVH, shellsVH;
    private static java.lang.invoke.MethodHandle newPageM, madeBytesM, rangesTake, quadReaching, cellAt, treeShift,
        fgsCtor, poolCap, memAlloc, memFree, gl15BindBuffer, gl15BufferSubData, gl30BindVao, gl30Enable, gl30Pointer, gl30IPointer,
        gl43IFormat, gl43Binding, gl43Divisor;

    public static synchronized void bind() throws ReflectiveOperationException {
        if (bound) return;
        arenaCls = AddonGate.cls("viewpoint.render.ShellArena");
        pageCls = AddonGate.cls("viewpoint.render.ShellArena$Page");
        rangesCls = AddonGate.cls("viewpoint.render.Ranges");
        quadCls = AddonGate.cls("viewpoint.render.QuadIndices");
        treeCls = AddonGate.cls("viewpoint.render.TreeAtlas");
        fgsCls = AddonGate.cls("viewpoint.render.FarGpu$Shell");
        poolCls = AddonGate.cls("viewpoint.platform.Pool");
        var arena = MethodHandles.privateLookupIn(arenaCls, MethodHandles.lookup());
        var page = MethodHandles.privateLookupIn(pageCls, MethodHandles.lookup());
        var tree = MethodHandles.privateLookupIn(treeCls, MethodHandles.lookup());
        var fgs = MethodHandles.privateLookupIn(fgsCls, MethodHandles.lookup());
        var pool = MethodHandles.privateLookupIn(poolCls, MethodHandles.lookup());
        var pub = MethodHandles.publicLookup();
        Class<?> pagesType = Array.newInstance(pageCls, 0).getClass();
        pagesVH = arena.findStaticVarHandle(arenaCls, "pages", pagesType);
        pageVerticesVH = arena.findStaticVarHandle(arenaCls, "pageVertices", int.class);
        newPageM = arena.findStatic(arenaCls, "newPage", MethodType.methodType(pageCls, int.class));
        madeBytesM = arena.findStatic(arenaCls, "madeBytes", MethodType.methodType(long.class));
        pageSlotVH = page.findVarHandle(pageCls, "slot", int.class);
        pageVertexBufferVH = page.findVarHandle(pageCls, "vertexBuffer", int.class);
        pageUsedVH = page.findVarHandle(pageCls, "used", int.class);
        pageFreeVH = page.findVarHandle(pageCls, "free", rangesCls);
        rangesTake = MethodHandles.privateLookupIn(rangesCls, MethodHandles.lookup())
            .findVirtual(rangesCls, "take", MethodType.methodType(int.class, int.class));
        quadReaching = MethodHandles.privateLookupIn(quadCls, MethodHandles.lookup())
            .findStatic(quadCls, "reaching", MethodType.methodType(int.class, int.class));
        cellAt = tree.findStatic(treeCls, "cellAt", MethodType.methodType(int.class, float.class, float.class));
        treeShift = tree.findStatic(treeCls, "shift", MethodType.methodType(float.class, int.class, int.class, int.class));
        fgsCtor = fgs.findConstructor(fgsCls, MethodType.methodType(void.class,
            TextureID[].class, int[].class, int[].class, ByteBuffer.class, int.class));
        fgsPagesVH = fgs.findVarHandle(fgsCls, "pages", TextureID[].class);
        fgsPackedVH = fgs.findVarHandle(fgsCls, "packed", ByteBuffer.class);
        fgsVerticesVH = pub.findVarHandle(fgsCls, "vertices", int.class);
        shellsVH = pool.findStaticVarHandle(poolCls, "SHELL", poolCls);
        poolCap = pool.findVirtual(poolCls, "cap", MethodType.methodType(long.class));
        Class<?> mem = Class.forName("org.lwjgl.system.MemoryUtil");
        memAlloc = pub.unreflect(mem.getMethod("memAlloc", int.class));
        memFree = pub.unreflect(mem.getMethod("memFree", ByteBuffer.class));
        Class<?> gl15 = Class.forName("org.lwjgl.opengl.GL15");
        gl15BindBuffer = pub.unreflect(gl15.getMethod("glBindBuffer", int.class, int.class));
        gl15BufferSubData = pub.unreflect(gl15.getMethod("glBufferSubData", int.class, long.class, ByteBuffer.class));
        Class<?> gl30 = Class.forName("org.lwjgl.opengl.GL30");
        gl30BindVao = pub.unreflect(gl30.getMethod("glBindVertexArray", int.class));
        gl30Enable = pub.unreflect(gl30.getMethod("glEnableVertexAttribArray", int.class));
        gl30Pointer = pub.unreflect(gl30.getMethod("glVertexAttribPointer", int.class, int.class, int.class, boolean.class, int.class, long.class));
        gl30IPointer = pub.unreflect(gl30.getMethod("glVertexAttribIPointer", int.class, int.class, int.class, int.class, long.class));
        Class<?> gl43 = Class.forName("org.lwjgl.opengl.GL43");
        gl43IFormat = pub.unreflect(gl43.getMethod("glVertexAttribIFormat", int.class, int.class, int.class, int.class));
        gl43Binding = pub.unreflect(gl43.getMethod("glVertexAttribBinding", int.class, int.class));
        gl43Divisor = pub.unreflect(gl43.getMethod("glVertexBindingDivisor", int.class, int.class));
        bound = true;
    }

    private static void ensureBound() throws ReflectiveOperationException { if (!bound) bind(); }

    private static long shellCap() throws Throwable {
        return (long) poolCap.invoke(shellsVH.get());
    }

    // ---- hook glue ----------------------------------------------------------------------

    public static ByteBuffer onPack(Object src) throws Throwable {
        if (!shouldReplace()) return null;
        ensureBound();
        FloatBuffer fb = (FloatBuffer) src;
        int n = fb.remaining() / SRC_FLOATS;
        ByteBuffer out = (ByteBuffer) memAlloc.invoke(n * BYTES);
        out.order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < n; i++) {
            float x = fb.get(), y = fb.get(), z = fb.get();
            float u = fb.get(), v = fb.get();
            float r0 = fb.get(), r1 = fb.get(), r2 = fb.get(), r3 = fb.get();
            float nx = fb.get(), ny = fb.get(), nz = fb.get();
            float fill = fb.get(), flags = fb.get();
            out.putShort((short) Math.round(clamp(x, -127.99f, 127.99f) * 256f));
            out.putShort((short) Math.round(clamp(y, -127.99f, 127.99f) * 256f));
            out.putShort((short) Math.round(clamp(z, -127.99f, 127.99f) * 256f));
            out.putShort(halfBits(fill));
            out.putShort(halfBits(u));
            out.putShort(halfBits(v));
            out.putShort((short) Math.round(clamp(r0, 0f, 1f) * 65535f));
            out.putShort((short) Math.round(clamp(r1, 0f, 1f) * 65535f));
            out.putShort((short) Math.round(clamp(r2, 0f, 1f) * 65535f));
            out.putShort((short) Math.round(clamp(r3, 0f, 1f) * 65535f));
            out.put((byte) Math.round(clamp(nx, -1f, 1f) * 127f));
            out.put((byte) Math.round(clamp(ny, -1f, 1f) * 127f));
            out.put((byte) Math.round(clamp(nz, -1f, 1f) * 127f));
            out.put((byte) 0);
            out.putInt(Float.floatToRawIntBits(flags));
        }
        out.flip();
        return out;
    }

    public static Integer onUpload(Object data, int vertices) throws Throwable {
        if (!shouldReplace()) return null;
        ensureBound();
        return upload28((ByteBuffer) data, vertices);
    }

    private static int upload28(ByteBuffer data, int vertices) throws Throwable {
        int pv = (int) pageVerticesVH.get();
        long cap = shellCap();
        if (pv == 0) { pv = (int) Math.min(1L << 26, cap) / BYTES; pageVerticesVH.set(pv); }
        long pb = (long) pv * BYTES;
        int needed = (int) Math.max(1, cap / pb);
        Object[] ps = (Object[]) pagesVH.get();
        if (ps.length < needed) {
            Object[] grown = (Object[]) Array.newInstance(pageCls, needed);
            System.arraycopy(ps, 0, grown, 0, ps.length);
            pagesVH.set(grown);
            ps = grown;
        }
        quadReaching.invoke(vertices / 4);
        int first = -1;
        Object page = null;
        for (Object p : ps) {
            if (p == null) continue;
            first = (int) rangesTake.invoke(pageFreeVH.get(p), vertices);
            if (first >= 0) { page = p; break; }
        }
        if (page == null) {
            for (int i = 0; i < ps.length; i++) {
                if (ps[i] != null) continue;
                if ((long) madeBytesM.invoke() + pb > cap) break;
                newPageM.invoke(i);
                ps = (Object[]) pagesVH.get();
                first = (int) rangesTake.invoke(pageFreeVH.get(ps[i]), vertices);
                page = ps[i];
                break;
            }
        }
        if (first < 0) return -1;
        gl15BindBuffer.invoke(34962, (int) pageVertexBufferVH.get(page));
        gl15BufferSubData.invoke(34962, (long) first * BYTES, data);
        gl15BindBuffer.invoke(34962, 0);
        pageUsedVH.set(page, (int) pageUsedVH.get(page) + vertices);
        return (int) pageSlotVH.get(page) * pv + first;
    }

    public static long onPageBytes(long ret) throws Throwable {
        if (!shouldReplace()) return ret;
        ensureBound();
        return (long) (int) pageVerticesVH.get() * BYTES;
    }

    public static void onPointAttrs(int vao, int vbo) throws Throwable {
        if (!shouldReplace()) return;
        ensureBound();
        gl30BindVao.invoke(vao);
        gl15BindBuffer.invoke(34962, vbo);
        gl30Enable.invoke(0); gl30Pointer.invoke(0, 3, 5122, true, BYTES, 0L);
        gl30Enable.invoke(1); gl30Pointer.invoke(1, 2, 5131, false, BYTES, 8L);
        gl30Enable.invoke(2); gl30Pointer.invoke(2, 4, 5123, true, BYTES, 12L);
        gl30Enable.invoke(3); gl30Pointer.invoke(3, 3, 5120, true, BYTES, 20L);
        gl30Enable.invoke(4); gl30Pointer.invoke(4, 1, 5131, false, BYTES, 6L);
        gl30Enable.invoke(5); gl30IPointer.invoke(5, 1, 5124, BYTES, 24L);
        gl15BindBuffer.invoke(34963, (int) quadReaching.invoke(0));
        gl30Enable.invoke(6);
        gl43IFormat.invoke(6, 1, 5124, 0);
        gl43Binding.invoke(6, 6);
        gl43Divisor.invoke(6, 1);
        gl30BindVao.invoke(0);
        gl15BindBuffer.invoke(34962, 0);
    }

    public static long onShellBytes(Object shell, long ret) throws Throwable {
        if (!shouldReplace()) return ret;
        ensureBound();
        return (long) (int) fgsVerticesVH.get(shell) * BYTES;
    }

    public static int[] onKeptCells(Object shell) throws Throwable {
        if (!shouldReplace()) return null;
        ensureBound();
        ByteBuffer packed = ((ByteBuffer) fgsPackedVH.get(shell)).duplicate().order(ByteOrder.LITTLE_ENDIAN);
        int n = (int) fgsVerticesVH.get(shell);
        boolean[] seen = new boolean[512];
        int[] tmp = new int[n];
        int m = 0;
        for (int i = 0; i < n; i++) {
            int base = i * BYTES;
            if ((packed.getInt(base + 24) & 128) == 0) continue;
            int cell = (int) cellAt.invoke(halfFloat(packed.getShort(base + 8)), halfFloat(packed.getShort(base + 10)));
            if (!seen[cell]) { seen[cell] = true; tmp[m++] = cell; }
        }
        return java.util.Arrays.copyOf(tmp, m);
    }

    public static Object onKeptRead(Object bbObj, Object pageFnObj, Object cellFnObj) throws Throwable {
        if (!shouldReplace()) return null;
        ensureBound();
        ByteBuffer bb = (ByteBuffer) bbObj;
        @SuppressWarnings("unchecked")
        IntFunction<Object> pageFn = (IntFunction<Object>) pageFnObj;
        IntUnaryOperator cellFn = (IntUnaryOperator) cellFnObj;
        int pagesLen = bb.getInt();
        Object[] pages = new Object[pagesLen];
        int[] first = new int[pagesLen];
        int[] count = new int[pagesLen];
        boolean ok = true;
        for (int i = 0; i < pagesLen; i++) {
            int id = bb.getInt();
            first[i] = bb.getInt();
            count[i] = bb.getInt();
            pages[i] = id == -1 ? null : pageFn.apply(id);
            ok &= id == -1 || pages[i] != null;
        }
        int cellsLen = bb.getInt();
        int[] oldTo = new int[cellsLen];
        int[] newIds = new int[cellsLen];
        for (int k = 0; k < cellsLen; k++) {
            oldTo[k] = bb.getInt();
            newIds[k] = cellFn.applyAsInt(bb.getInt());
            ok &= newIds[k] != -2;
        }
        int vertices = bb.getInt();
        if (!ok) return null;
        ByteBuffer packed = (ByteBuffer) memAlloc.invoke(vertices * BYTES);
        packed.order(ByteOrder.LITTLE_ENDIAN);
        packed.put(bb.slice(bb.position(), vertices * BYTES));
        packed.flip();
        bb.position(bb.position() + vertices * BYTES);
        // Tree-atlas UVs re-based inside the packed bytes (spec G7a).
        for (int i = 0; i < vertices; i++) {
            int base = i * BYTES;
            if ((packed.getInt(base + 24) & 128) == 0) continue;
            int cell = (int) cellAt.invoke(halfFloat(packed.getShort(base + 8)), halfFloat(packed.getShort(base + 10)));
            int idx = -1;
            for (int k = 0; k < cellsLen; k++) if (oldTo[k] == cell) { idx = k; break; }
            if (idx < 0) { memFree.invoke(packed); return null; }
            int nc = newIds[idx];
            if (nc != cell) {
                float u = halfFloat(packed.getShort(base + 8)) + (float) treeShift.invoke(cell, nc, 0);
                float v = halfFloat(packed.getShort(base + 10)) + (float) treeShift.invoke(cell, nc, 1);
                packed.putShort(base + 8, halfBits(u));
                packed.putShort(base + 10, halfBits(v));
            }
        }
        return fgsCtor.invoke(pages, first, count, packed, vertices);
    }

    public static long onCacheKey(long ret) { return gate.on && active() ? cacheKey(ret) : ret; }

    private static float clamp(float v, float lo, float hi) { return v < lo ? lo : v > hi ? hi : v; }

    /** IEEE 754 binary16 encode. */
    static short halfBits(float f) {
        int bits = Float.floatToRawIntBits(f);
        int sign = (bits >> 16) & 0x8000;
        int exp = (bits >> 23) & 0xFF;
        int man = bits & 0x7FFFFF;
        if (exp == 255) return (short) (sign | 0x7C00 | (man != 0 ? 0x200 : 0));
        int e = exp - 127 + 15;
        if (e >= 31) return (short) (sign | 0x7C00);
        if (e <= 0) {
            if (e < -10) return (short) sign;
            man |= 0x800000;
            return (short) (sign | (man >> (14 - e)));
        }
        return (short) (sign | (e << 10) | (man >> 13));
    }

    /** IEEE 754 binary16 decode. */
    static float halfFloat(int h) {
        int sign = (h & 0x8000) << 16;
        int exp = (h >> 10) & 0x1F;
        int man = h & 0x3FF;
        if (exp == 0) {
            if (man == 0) return Float.intBitsToFloat(sign);
            int e = -14;
            while ((man & 0x400) == 0) { man <<= 1; e--; }
            return Float.intBitsToFloat(sign | ((e + 127) << 23) | ((man & 0x3FF) << 13));
        }
        if (exp == 31) return Float.intBitsToFloat(sign | 0x7F800000 | (man << 13));
        return Float.intBitsToFloat(sign | ((exp - 15 + 127) << 23) | (man << 13));
    }
}
