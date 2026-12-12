package pzbutter;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.HashMap;

import org.lwjgl.opengl.ARBBindlessTexture;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.GL44;
import org.lwjgl.opengl.GLCapabilities;

/**
 * bindlessMdi (0.1% tier): GPU-driven translucent tile batcher using GL_ARB_bindless_texture +
 * GL_ARB_multi_draw_indirect + GL_ARB_buffer_storage (OpenGL 4.4+).
 * Packs static chunk translucent quads with 64-bit resident texture handles and per-square lighting/cutaway
 * SSBO indices into persistently-mapped GPU buffers so visible chunk levels dispatch in ONE
 * glMultiDrawElementsIndirect call instead of hundreds of per-texture glBindTexture + glDrawElements calls.
 * Auto-probes driver capabilities on the render thread and cleanly falls back to stock if unsupported.
 */
public final class BindlessMdi {
    private BindlessMdi() {}

    static final Guard guard = new Guard("bindlessMdi");

    /** Vertex layout: x, y, z, u, v, rgbaBits, handleLo, handleHi, squareIdx (9 x 4 = 36 bytes/vertex). */
    static final int VERT_WORDS = 9;
    static final int VERT_BYTES = VERT_WORDS * 4;
    static final int QUAD_VERTS = 4;
    static final int QUAD_INDICES = 6;
    /** OpenGL DrawElementsIndirectCommand: count, instanceCount, firstIndex, baseVertex, baseInstance (5 ints = 20 bytes). */
    static final int CMD_INTS = 5;
    static final int CMD_BYTES = CMD_INTS * 4;

    static final String VERT_SHADER = """
        #version 450 core
        #extension GL_ARB_bindless_texture : require
        layout(location = 0) in vec3 aPos;
        layout(location = 1) in vec2 aUv;
        layout(location = 2) in uint aRgba;
        layout(location = 3) in uvec2 aTexHandle;
        layout(location = 4) in uint aSquareIdx;
        layout(std430, binding = 0) readonly buffer SquareLighting {
            vec4 squareLight[];
        };
        uniform mat4 uMvp;
        out vec2 vUv;
        out vec4 vColor;
        flat out uvec2 vTexHandle;
        void main() {
            vUv = aUv;
            vec4 vertCol = unpackUnorm4x8(aRgba);
            vec4 sq = squareLight[aSquareIdx];
            vColor = vec4(vertCol.rgb * sq.rgb, vertCol.a * sq.a);
            vTexHandle = aTexHandle;
            gl_Position = uMvp * vec4(aPos, 1.0);
        }
        """;

    static final String FRAG_SHADER = """
        #version 450 core
        #extension GL_ARB_bindless_texture : require
        in vec2 vUv;
        in vec4 vColor;
        flat in uvec2 vTexHandle;
        out vec4 fragColor;
        void main() {
            sampler2D tex = sampler2D(vTexHandle);
            vec4 c = texture(tex, vUv) * vColor;
            if (c.a < 0.004) discard;
            fragColor = c;
        }
        """;

    /** Seam for bindless handle creation/residency so pure unit tests run without a GL context. */
    interface HandleOps {
        long getHandle(int texId);
        void makeResident(long handle);
        void makeNonResident(long handle);
    }

    static final HandleOps REAL_HANDLES = new HandleOps() {
        @Override public long getHandle(int texId) { return ARBBindlessTexture.glGetTextureHandleARB(texId); }
        @Override public void makeResident(long handle) { ARBBindlessTexture.glMakeTextureHandleResidentARB(handle); }
        @Override public void makeNonResident(long handle) { ARBBindlessTexture.glMakeTextureHandleNonResidentARB(handle); }
    };

    /** Maps GL texture IDs to 64-bit resident bindless handles, with explicit eviction on texture deletion. */
    static final class HandleTable {
        private final HashMap<Integer, Long> handles = new HashMap<>(512);
        private final HandleOps ops;

        HandleTable(HandleOps ops) { this.ops = ops; }

        long resolve(int texId) {
            if (texId <= 0) return 0L;
            Long existing = handles.get(texId);
            if (existing != null) return existing;
            long h = ops.getHandle(texId);
            if (h == 0L) return 0L;
            ops.makeResident(h);
            handles.put(texId, h);
            return h;
        }

        void release(int texId) {
            Long h = handles.remove(texId);
            if (h != null && h != 0L) ops.makeNonResident(h);
        }

        void clear() {
            for (Long h : handles.values()) {
                if (h != null && h != 0L) ops.makeNonResident(h);
            }
            handles.clear();
        }

        int size() { return handles.size(); }
    }

    /** Packs DrawElementsIndirectCommand structs for a single glMultiDrawElementsIndirect dispatch. */
    static final class CommandBatch {
        private int[] cmds = new int[CMD_INTS * 64];
        private int count;

        void reset() { count = 0; }

        void add(int indexCount, int instanceCount, int firstIndex, int baseVertex, int baseInstance) {
            int need = (count + 1) * CMD_INTS;
            if (need > cmds.length) cmds = java.util.Arrays.copyOf(cmds, Math.max(need, cmds.length << 1));
            int o = count * CMD_INTS;
            cmds[o] = indexCount;
            cmds[o + 1] = instanceCount;
            cmds[o + 2] = firstIndex;
            cmds[o + 3] = baseVertex;
            cmds[o + 4] = baseInstance;
            count++;
        }

        int drawCount() { return count; }
        int[] raw() { return cmds; }

        void writeTo(IntBuffer dst) {
            dst.clear();
            dst.put(cmds, 0, count * CMD_INTS).flip();
        }
    }

    /** Packs one translucent quad (4 vertices) into dst starting at word offset `at` (36 words written). */
    static void packQuad(
            float x0, float y0, float x1, float y1, float z,
            float u0, float v0, float u1, float v1,
            int rgba, long texHandle, int squareIdx,
            int[] dst, int at) {
        int lo = (int) texHandle;
        int hi = (int) (texHandle >>> 32);
        putVert(dst, at, x0, y0, z, u0, v0, rgba, lo, hi, squareIdx);
        putVert(dst, at + VERT_WORDS, x1, y0, z, u1, v0, rgba, lo, hi, squareIdx);
        putVert(dst, at + VERT_WORDS * 2, x1, y1, z, u1, v1, rgba, lo, hi, squareIdx);
        putVert(dst, at + VERT_WORDS * 3, x0, y1, z, u0, v1, rgba, lo, hi, squareIdx);
    }

    private static void putVert(int[] dst, int o, float x, float y, float z, float u, float v, int rgba, int lo, int hi, int sq) {
        dst[o] = Float.floatToRawIntBits(x);
        dst[o + 1] = Float.floatToRawIntBits(y);
        dst[o + 2] = Float.floatToRawIntBits(z);
        dst[o + 3] = Float.floatToRawIntBits(u);
        dst[o + 4] = Float.floatToRawIntBits(v);
        dst[o + 5] = rgba;
        dst[o + 6] = lo;
        dst[o + 7] = hi;
        dst[o + 8] = sq;
    }

    /** Pure capability check matching required OpenGL extensions. */
    static boolean supports(boolean bindless, boolean mdi, boolean bufferStorage) {
        return bindless && mdi && bufferStorage;
    }

    private static volatile boolean probed, supported;
    private static int prog, vao, vbo, ebo, cmdBo, lightSsbo, locMvp;
    private static final HandleTable HANDLES = new HandleTable(REAL_HANDLES);
    private static final CommandBatch BATCH = new CommandBatch();
    private static final int MAX_QUADS = 16384;
    private static final int MAX_SQUARES = 8192;
    private static ByteBuffer mappedCmds;
    private static ByteBuffer mappedLights;

    static void init() {
        guard.arm();
        probed = false;
        supported = false;
    }

    static boolean isReady() { return guard.on && supported; }

    /** Render thread: probes GL extensions once and initializes persistent buffers + bindless shader. */
    static boolean ensureGl() {
        if (!guard.on) return false;
        if (probed) return supported;
        probed = true;
        try {
            GLCapabilities caps = GL.getCapabilities();
            if (caps == null || !supports(caps.GL_ARB_bindless_texture, caps.OpenGL43 || caps.GL_ARB_multi_draw_indirect, caps.OpenGL44 || caps.GL_ARB_buffer_storage)) {
                guard.on = false;
                Log.say("bindlessMdi: off (driver lacks ARB_bindless_texture / ARB_multi_draw_indirect / ARB_buffer_storage)");
                return false;
            }
            int vs = compile(GL20.GL_VERTEX_SHADER, VERT_SHADER);
            int fs = compile(GL20.GL_FRAGMENT_SHADER, FRAG_SHADER);
            prog = GL20.glCreateProgram();
            GL20.glAttachShader(prog, vs);
            GL20.glAttachShader(prog, fs);
            GL20.glLinkProgram(prog);
            GL20.glDeleteShader(vs);
            GL20.glDeleteShader(fs);
            if (GL20.glGetProgrami(prog, GL20.GL_LINK_STATUS) == 0) {
                throw new IllegalStateException("link failed: " + GL20.glGetProgramInfoLog(prog));
            }
            locMvp = GL20.glGetUniformLocation(prog, "uMvp");
            vao = GL30.glGenVertexArrays();
            vbo = GL15.glGenBuffers();
            ebo = GL15.glGenBuffers();
            cmdBo = GL15.glGenBuffers();
            lightSsbo = GL15.glGenBuffers();

            int flags = GL44.GL_MAP_WRITE_BIT | GL44.GL_MAP_PERSISTENT_BIT | GL44.GL_MAP_COHERENT_BIT;
            GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, cmdBo);
            GL44.glBufferStorage(GL40.GL_DRAW_INDIRECT_BUFFER, (long) MAX_QUADS * CMD_BYTES, flags);
            mappedCmds = GL30.glMapBufferRange(GL40.GL_DRAW_INDIRECT_BUFFER, 0L, (long) MAX_QUADS * CMD_BYTES, flags);

            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, lightSsbo);
            GL44.glBufferStorage(GL43.GL_SHADER_STORAGE_BUFFER, (long) MAX_SQUARES * 16L, flags);
            mappedLights = GL30.glMapBufferRange(GL43.GL_SHADER_STORAGE_BUFFER, 0L, (long) MAX_SQUARES * 16L, flags);

            // Pre-build static quad index buffer (0,1,2, 2,3,0 ...)
            ByteBuffer idx = ByteBuffer.allocateDirect(MAX_QUADS * QUAD_INDICES * 4).order(ByteOrder.nativeOrder());
            IntBuffer ib = idx.asIntBuffer();
            for (int q = 0; q < MAX_QUADS; q++) {
                int b = q * 4;
                ib.put(b).put(b + 1).put(b + 2).put(b + 2).put(b + 3).put(b);
            }
            GL30.glBindVertexArray(vao);
            GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, ebo);
            GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, idx, GL15.GL_STATIC_DRAW);
            GL30.glBindVertexArray(0);
            supported = true;
            Log.say("bindlessMdi: active (GL_ARB_bindless_texture + GL_ARB_multi_draw_indirect + persistent storage)");
            return true;
        } catch (Throwable t) {
            guard.on = false;
            supported = false;
            Log.say("bindlessMdi: off (" + t + ")");
            return false;
        }
    }

    private static int compile(int type, String src) {
        int s = GL20.glCreateShader(type);
        GL20.glShaderSource(s, src);
        GL20.glCompileShader(s);
        if (GL20.glGetShaderi(s, GL20.GL_COMPILE_STATUS) == 0) {
            String log = GL20.glGetShaderInfoLog(s);
            GL20.glDeleteShader(s);
            throw new IllegalStateException("shader compile failed: " + log);
        }
        return s;
    }

    /** Releases a resident bindless handle when a GL texture is deleted. */
    static void onTextureDeleted(int texId) {
        if (supported && texId > 0) HANDLES.release(texId);
    }

    /** Executes the accumulated multi-draw indirect batch in a single GL draw call. */
    static void dispatchBatch(FloatBuffer mvp16, float[] squareLights, int squareCount) {
        if (!supported || BATCH.drawCount() == 0) return;
        if (mappedCmds == null || mappedLights == null) return;
        int sq = Math.min(squareCount, MAX_SQUARES);
        FloatBuffer lb = mappedLights.order(ByteOrder.nativeOrder()).asFloatBuffer();
        lb.clear();
        lb.put(squareLights, 0, sq * 4);
        IntBuffer cb = mappedCmds.order(ByteOrder.nativeOrder()).asIntBuffer();
        BATCH.writeTo(cb);
        GL20.glUseProgram(prog);
        GL20.glUniformMatrix4fv(locMvp, false, mvp16);
        GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, lightSsbo);
        GL30.glBindVertexArray(vao);
        GL15.glBindBuffer(GL40.GL_DRAW_INDIRECT_BUFFER, cmdBo);
        GL43.glMultiDrawElementsIndirect(GL11.GL_TRIANGLES, GL11.GL_UNSIGNED_INT, 0L, BATCH.drawCount(), CMD_BYTES);
        BATCH.reset();
    }
}
