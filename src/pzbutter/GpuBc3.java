package pzbutter;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL43;

/**
 * texCompressGpu (Plan 33 I7): BC3 blocks from a compute shader, a line-for-line port of {@link Bc3}'s integer maths (one invocation per 4x4
 * block), written into a buffer that then serves as the pixel-unpack buffer of glCompressedTexImage2D: nothing is read back and no CPU
 * thread encodes. Render thread only, GL 4.3 (compute + storage buffers). devTexCompressGpuCheck compares the first blocks with {@link Bc3} and
 * turns the encoder off, loudly, on the first difference.
 */
final class GpuBc3 {
    private GpuBc3() {}

    static final int MIN_SIDE = 8;   // smaller levels are not worth a dispatch: stock's path

    static final String SOURCE = """
        #version 430
        layout(local_size_x = 64) in;
        layout(std430, binding = 0) writeonly buffer Out { uvec4 blocks[]; };
        layout(std430, binding = 1) readonly buffer In { uint px[]; };
        uniform ivec2 size;
        int R5(int i) { return (i * 31 + 127) / 255; }
        int R6(int i) { return (i * 63 + 127) / 255; }
        int ex5(int v) { return (v << 3) | (v >> 2); }
        int ex6(int v) { return (v << 2) | (v >> 4); }
        void main() {
            int bw = (size.x + 3) >> 2, bh = (size.y + 3) >> 2;
            if (gl_GlobalInvocationID.x >= uint(bw * bh)) return;
            int bx = int(gl_GlobalInvocationID.x) % bw, by = int(gl_GlobalInvocationID.x) / bw;
            int pr[16], pg[16], pb[16], pa[16];
            int aMin = 255, aMax = 0, rMin = 255, rMax = 0, gMin = 255, gMax = 0, bMin = 255, bMax = 0;
            int sr = 0, sg = 0, sb = 0, srg = 0, srb = 0, sgb = 0;
            for (int i = 0; i < 16; i++) {
                int x = min((bx << 2) + (i & 3), size.x - 1), y = min((by << 2) + (i >> 2), size.y - 1);
                uint v = px[y * size.x + x];
                int r = int(v & 255u), g = int((v >> 8) & 255u), b = int((v >> 16) & 255u), a = int(v >> 24);
                pr[i] = r; pg[i] = g; pb[i] = b; pa[i] = a;
                aMin = min(aMin, a); aMax = max(aMax, a);
                rMin = min(rMin, r); rMax = max(rMax, r);
                gMin = min(gMin, g); gMax = max(gMax, g);
                bMin = min(bMin, b); bMax = max(bMax, b);
                sr += r; sg += g; sb += b; srg += r * g; srb += r * b; sgb += g * b;
            }
            int covRG = 16 * srg - sr * sg, covRB = 16 * srb - sr * sb, covGB = 16 * sgb - sg * sb;
            int rExt = rMax - rMin, gExt = gMax - gMin, bExt = bMax - bMin;
            rMin += rExt >> 4; rMax -= rExt >> 4;
            gMin += gExt >> 4; gMax -= gExt >> 4;
            bMin += bExt >> 4; bMax -= bExt >> 4;
            int a0 = aMax, a1 = aMin;
            int apal[8];
            if (a0 > a1) {
                apal[0] = a0; apal[1] = a1; apal[2] = (6 * a0 + a1) / 7; apal[3] = (5 * a0 + 2 * a1) / 7;
                apal[4] = (4 * a0 + 3 * a1) / 7; apal[5] = (3 * a0 + 4 * a1) / 7; apal[6] = (2 * a0 + 5 * a1) / 7; apal[7] = (a0 + 6 * a1) / 7;
            } else {
                apal[0] = a0; apal[1] = a1; apal[2] = (4 * a0 + a1) / 5; apal[3] = (3 * a0 + 2 * a1) / 5;
                apal[4] = (2 * a0 + 3 * a1) / 5; apal[5] = (a0 + 4 * a1) / 5; apal[6] = 0; apal[7] = 255;
            }
            bool flipR, flipG, flipB;
            if (rExt >= gExt && rExt >= bExt) { flipR = false; flipG = covRG < 0; flipB = covRB < 0; }
            else if (gExt >= bExt) { flipG = false; flipR = covRG < 0; flipB = covGB < 0; }
            else { flipB = false; flipR = covRB < 0; flipG = covGB < 0; }
            int rHi = flipR ? rMin : rMax, rLo = flipR ? rMax : rMin;
            int gHi = flipG ? gMin : gMax, gLo = flipG ? gMax : gMin;
            int bHi = flipB ? bMin : bMax, bLo = flipB ? bMax : bMin;
            int c0 = (R5(rHi) << 11) | (R6(gHi) << 5) | R5(bHi);
            int c1 = (R5(rLo) << 11) | (R6(gLo) << 5) | R5(bLo);
            if (c0 < c1) { int t = c0; c0 = c1; c1 = t; }
            int e0r = ex5((c0 >> 11) & 31), e0g = ex6((c0 >> 5) & 63), e0b = ex5(c0 & 31);
            int e1r = ex5((c1 >> 11) & 31), e1g = ex6((c1 >> 5) & 63), e1b = ex5(c1 & 31);
            int pal[12] = int[12](e0r, e0g, e0b, e1r, e1g, e1b, (2 * e0r + e1r) / 3, (2 * e0g + e1g) / 3, (2 * e0b + e1b) / 3,
                (e0r + 2 * e1r) / 3, (e0g + 2 * e1g) / 3, (e0b + 2 * e1b) / 3);
            uint aLo = 0u, aHi = 0u, colorBits = 0u;
            if (a0 != a1) {
                for (int i = 0; i < 16; i++) {
                    int best = 0, bestD = abs(pa[i] - apal[0]);
                    for (int k = 1; k < 8; k++) { int dd = abs(pa[i] - apal[k]); if (dd < bestD) { bestD = dd; best = k; } }
                    for (int j = 0; j < 3; j++) {
                        int p = 3 * i + j;
                        uint bit = uint((best >> j) & 1);
                        if (p < 32) aLo |= bit << p; else aHi |= bit << (p - 32);
                    }
                }
            }
            for (int i = 0; i < 16; i++) {
                int best = 0, bestD = 0x7fffffff;
                for (int k = 0; k < 4; k++) {
                    int dr = pr[i] - pal[k * 3], dg = pg[i] - pal[k * 3 + 1], db = pb[i] - pal[k * 3 + 2];
                    int dd = dr * dr + dg * dg + db * db;
                    if (k == 0 || dd < bestD) { bestD = dd; best = k; }
                }
                colorBits |= uint(best) << (2 * i);
            }
            blocks[gl_GlobalInvocationID.x] = uvec4(uint(a0) | (uint(a1) << 8) | ((aLo & 0xFFFFu) << 16),
                (aLo >> 16) | ((aHi & 0xFFFFu) << 16), uint(c0) | (uint(c1) << 16), colorBits);
        }
        """;

    private static int program, outBuf, inBuf, sizeLoc;
    private static long outCap, inCap;
    private static ByteBuffer scratch;
    static volatile boolean ready;
    static int checked, mismatches;
    static final int CHECK_BLOCKS = 32;

    /** GL 4.3 compute and storage buffers, and a shader that compiles; render thread, context current. Off with one log line otherwise. */
    static boolean init() {
        try {
            var c = org.lwjglx.opengl.Display.capabilities;
            if (c == null || !(c.OpenGL43 || (c.GL_ARB_compute_shader && c.GL_ARB_shader_storage_buffer_object))) { Log.say("texCompressGpu off: no compute shaders (OpenGL 4.3)"); return false; }
            int sh = GL20.glCreateShader(GL43.GL_COMPUTE_SHADER);
            GL20.glShaderSource(sh, SOURCE);
            GL20.glCompileShader(sh);
            if (GL20.glGetShaderi(sh, GL20.GL_COMPILE_STATUS) == 0) { Log.say("texCompressGpu off: the shader does not compile: " + GL20.glGetShaderInfoLog(sh)); GL20.glDeleteShader(sh); return false; }
            program = GL20.glCreateProgram();
            GL20.glAttachShader(program, sh);
            GL20.glLinkProgram(program);
            GL20.glDeleteShader(sh);
            if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == 0) { Log.say("texCompressGpu off: link: " + GL20.glGetProgramInfoLog(program)); return false; }
            sizeLoc = GL20.glGetUniformLocation(program, "size");
            outBuf = GL15.glGenBuffers();
            inBuf = GL15.glGenBuffers();
            ready = true;
            Log.say("texCompressGpu: BC3 compute shader ready");
            return true;
        } catch (Throwable t) { Log.say("texCompressGpu off: " + t); return false; }
    }

    private static ByteBuffer direct(ByteBuffer src, int bytes) {
        if (src.isDirect() && src.remaining() >= bytes) return src.duplicate().limit(src.position() + bytes);
        if (scratch == null || scratch.capacity() < bytes) scratch = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder());
        scratch.clear();
        ByteBuffer d = src.duplicate();
        d.limit(d.position() + bytes);
        scratch.put(d).flip();
        return scratch;
    }

    /**
     * Encodes one level and uploads it with glCompressedTexImage2D from the buffer the compute shader wrote. The caller made sure of the format,
     * the size and that the texture is bound. Restores the program and the unpack buffer it touched. Returns false when stock must upload it.
     */
    static boolean upload(int target, int level, int w, int h, int border, ByteBuffer rgba, boolean check) {
        if (!ready || w < MIN_SIDE || h < MIN_SIDE || rgba == null || rgba.remaining() < w * h * 4) return false;
        int bw = (w + 3) >> 2, bh = (h + 3) >> 2, blocks = bw * bh, outBytes = blocks * 16, inBytes = w * h * 4;
        int prevProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        try {
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, inBuf);
            GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, direct(rgba, inBytes), GL15.GL_STREAM_DRAW);
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, outBuf);
            if (outCap < outBytes) { GL15.glBufferData(GL43.GL_SHADER_STORAGE_BUFFER, (long) outBytes, GL15.GL_DYNAMIC_COPY); outCap = outBytes; }
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 0, outBuf);
            GL30.glBindBufferBase(GL43.GL_SHADER_STORAGE_BUFFER, 1, inBuf);
            GL20.glUseProgram(program);
            GL20.glUniform2i(sizeLoc, w, h);
            GL43.glDispatchCompute((blocks + 63) / 64, 1, 1);
            GL43.glMemoryBarrier(GL43.GL_BUFFER_UPDATE_BARRIER_BIT | 0x00000080);   // + GL_PIXEL_BUFFER_BARRIER_BIT
            if (check && checked < CHECK_BLOCKS) { verify(rgba, w, h, outBytes); if (!ready) { GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0); return false; } }
            GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, 0);
            GL15.glBindBuffer(GL21Unpack, outBuf);
            org.lwjgl.opengl.GL13.glCompressedTexImage2D(target, level, 0x83F3, w, h, border, outBytes, 0L);
            GL15.glBindBuffer(GL21Unpack, 0);
            return true;
        } catch (Throwable t) {
            try { GL15.glBindBuffer(GL21Unpack, 0); } catch (Throwable ignored) { }
            ready = false;
            Log.say("texCompressGpu off: " + t);
            return false;
        } finally {
            try { GL20.glUseProgram(prevProgram); GlShadow.invalidate(); } catch (Throwable ignored) { }
        }
    }

    private static final int GL21Unpack = 0x88EC;   // GL_PIXEL_UNPACK_BUFFER

    /** Reads the answer back (a few levels only) and compares it with the worker encoder's. */
    private static void verify(ByteBuffer rgba, int w, int h, int outBytes) {
        checked++;
        ByteBuffer got = ByteBuffer.allocateDirect(outBytes);
        GL15.glBindBuffer(GL43.GL_SHADER_STORAGE_BUFFER, outBuf);   // glBindBufferBase left the input buffer in this slot
        GL15.glGetBufferSubData(GL43.GL_SHADER_STORAGE_BUFFER, 0, got);
        byte[] src = new byte[w * h * 4], want = new byte[outBytes];
        ByteBuffer d = rgba.duplicate();
        d.get(src);
        Bc3.encodeTo(src, w, h, want);
        for (int i = 0; i < outBytes; i++) if (want[i] != got.get(i)) {
            mismatches++;
            ready = false;
            Log.say("texCompressGpu off: block " + (i / 16) + " byte " + (i % 16) + " is " + (got.get(i) & 255) + ", the worker encoder gives " + (want[i] & 255) + " (" + w + "x" + h + ")");
            return;
        }
    }

    static void reset() { ready = false; program = outBuf = inBuf = 0; outCap = 0; checked = mismatches = 0; scratch = null; }
}
