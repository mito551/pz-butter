package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL42;
import org.lwjgl.opengl.GL43;

import zombie.core.textures.ImageData;
import zombie.core.textures.MipMapLevel;

/**
 * texMipsGpu (U6b): when mipsOnLoader would build a picture's mip chain on a worker, skip that build and let mips.comp make the
 * chain on the graphics card during the level-0 upload instead. The game's generateHwId still runs its own level loop — the stub
 * mip levels (never uploaded: the swap drops those calls) keep its getMipMapData calls cheap. The chain follows our reference:
 * base premultiplied (the game's own formula, done CPU-side on the worker), then each level is the plain average of its four
 * input texels with max alpha for mips 1 and 2 and average alpha from mip 3. devTexMipsGpuCheck reads the first three chains
 * back and compares them with the reference, ±1 per channel.
 */
final class GpuMips {
    private GpuMips() {}

    static final int GL_RGBA8 = 0x8058, READ_ONLY = 0x88B8, WRITE_ONLY = 0x88B9,
        IMAGE_ACCESS = 0x00000040, TEXTURE_UPDATE = 0x00000100;

    static final String SOURCE = """
        #version 430
        layout(local_size_x = 64) in;
        layout(rgba8, binding = 0) readonly uniform image2D srcImg;
        layout(rgba8, binding = 1) writeonly uniform image2D dstImg;
        uniform ivec2 size;
        uniform int maxAlpha;
        uvec4 px(ivec2 inSize, int x, int y) {
            x = min(x, inSize.x - 1); y = min(y, inSize.y - 1);
            return uvec4(round(imageLoad(srcImg, ivec2(x, y)) * 255.0));
        }
        void main() {
            if (gl_GlobalInvocationID.x >= uint(size.x * size.y)) return;
            int x = int(gl_GlobalInvocationID.x) % size.x, y = int(gl_GlobalInvocationID.x) / size.x;
            uvec4 s0 = px(size * 2, 2 * x, 2 * y), s1 = px(size * 2, 2 * x + 1, 2 * y),
                  s2 = px(size * 2, 2 * x, 2 * y + 1), s3 = px(size * 2, 2 * x + 1, 2 * y + 1);
            uvec4 out4;
            for (int c = 0; c < 4; c++) {
                int sum = int(s0[c] + s1[c] + s2[c] + s3[c]);
                int v = c == 3 && maxAlpha == 1
                    ? max(max(int(s0[c]), int(s1[c])), max(int(s2[c]), int(s3[c])))
                    : (sum + 2) >> 2;
                out4[c] = uint(clamp(v, 0, 255));
            }
            imageStore(dstImg, ivec2(x, y), vec4(out4) / 255.0);
        }
        """;

    private static int program, sizeLoc, maxAlphaLoc;
    static volatile boolean ready;
    static int builtCount, checkedCount, worst;

    private static final Set<Object> PENDING = Collections.newSetFromMap(new WeakHashMap<>());
    /** The raw (unpremultiplied) base of the first pending textures, for the dev check; WeakHashMap keeps it bounded. */
    private static final java.util.Map<Object, byte[]> RAWS = Collections.synchronizedMap(new WeakHashMap<>());
    private static VarHandle mipMapsH;
    private static MethodHandle performPreH;
    private static volatile boolean bound;

    static boolean on() {
        try { return Settings.enabled && Settings.flag("texMipsGpu"); } catch (Throwable t) { return false; }
    }

    /** GL 4.3 without a context: capabilities are data, readable from any thread. */
    static boolean caps() {
        try {
            var c = org.lwjglx.opengl.Display.capabilities;
            return c != null && (c.OpenGL43 || (c.GL_ARB_compute_shader && c.GL_ARB_shader_storage_buffer_object));
        } catch (Throwable t) { return false; }
    }

    /**
     * Would the graphics card make this picture's chain? LoaderMips has already passed its own checks (mip path, frames, oversize).
     */
    static boolean eligible(Object image, int flags, String name) {
        return on() && caps() && image instanceof ImageData d && d.data != null
            && (flags & 4) == 0
            && !TexCompress.wouldCompressLarge(image, flags, name);
    }

    /**
     * The worker side of the handover: premultiply the base with the game's own method, leave a stub chain in its place, and
     * remember the picture for the level-0 upload. False when the key is off or something is missing — the caller builds stock.
     */
    static boolean takesOver(Object image, int flags, String name) {
        if (!eligible(image, flags, name)) return false;
        try {
            ImageData d = (ImageData) image;
            bind();
            performPreH.invoke(d);   // sets preMultipliedAlphaDone itself
            int count = d.getMipMapCount();
            if (count < 1) return false;
            MipMapLevel[] stubs = new MipMapLevel[count - 1];
            int w = zombie.core.textures.ImageData.getNextMipDimension(d.getWidthHW());
            int h = zombie.core.textures.ImageData.getNextMipDimension(d.getHeightHW());
            for (int i = 0; i < count - 1; i++) {
                stubs[i] = new MipMapLevel(w, h);
                w = zombie.core.textures.ImageData.getNextMipDimension(w);
                h = zombie.core.textures.ImageData.getNextMipDimension(h);
            }
            mipMapsH.set(d, stubs);
            PENDING.add(d);
            if (Settings.flag("devTexMipsGpuCheck") && RAWS.size() < 3) {
                ByteBuffer src = d.data.getBuffer();
                byte[] raw = new byte[d.getWidthHW() * d.getHeightHW() * 4];
                src.duplicate().rewind().get(raw);
                RAWS.put(d, raw);
            }
            return true;
        } catch (Throwable t) {
            Log.say("texMipsGpu off: " + t);
            ready = false;
            return false;
        }
    }

    /** True when generateHwId is uploading one of the remembered pictures. */
    static boolean takes(Object data) { return PENDING.contains(data); }

    /** Any picture waiting for its card-side chain? (cheap check before generateHwId's reflection) */
    static boolean any() { synchronized (PENDING) { return !PENDING.isEmpty(); } }

    static void forget(Object data) { PENDING.remove(data); }

    private static void bind() throws ReflectiveOperationException {
        if (bound) return;
        bound = true;
        mipMapsH = Game.field(ImageData.class, "mipMaps", MipMapLevel[].class);
        performPreH = Game.method(ImageData.class, "performPreMultipliedAlpha", MethodType.methodType(void.class));
        if (mipMapsH == null || performPreH == null) throw new IllegalStateException("no ImageData mip fields");
    }

    /**
     * The level-0 upload just happened (render thread, texture bound): allocate the rest of the chain and build every level with
     * the compute shader. Off with one log line on any GL problem; the built levels are already there either way.
     */
    static boolean build(Object data, int texId, int count, int w, int h, boolean check) {
        if (!ready && !init()) return false;
        try {
            for (int i = 1; i < count; i++)
                GL11.glTexImage2D(3553, i, GL_RGBA8, Math.max(1, w >> i), Math.max(1, h >> i), 0, 0x1908 /*GL_RGBA*/, 0x1401 /*UNSIGNED_BYTE*/, (ByteBuffer) null);
            GL43.glMemoryBarrier(TEXTURE_UPDATE);
            int prevProgram = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
            int prevTex = GL11.glGetInteger(0x8069);   // GL_TEXTURE_BINDING_2D
            try {
                GL20.glUseProgram(program);
                boolean first = builtCount == 0;
                for (int i = 1; i < count; i++) {
                    int iw = Math.max(1, w >> (i - 1)), ih = Math.max(1, h >> (i - 1));
                    int ow = Math.max(1, w >> i), oh = Math.max(1, h >> i);
                    GL42.glBindImageTexture(0, texId, i - 1, false, 0, READ_ONLY, GL_RGBA8);
                    GL42.glBindImageTexture(1, texId, i, false, 0, WRITE_ONLY, GL_RGBA8);
                    GL20.glUniform2i(sizeLoc, ow, oh);
                    GL20.glUniform1i(maxAlphaLoc, i <= 2 ? 1 : 0);
                    GL43.glDispatchCompute((ow * oh + 63) / 64, 1, 1);
                    GL43.glMemoryBarrier(IMAGE_ACCESS);
                    if (first && i <= 3) {
                        int err = GL11.glGetError();
                        if (err != 0) { Log.say("texMipsGpu off: GL error 0x" + Integer.toHexString(err) + " (" + ow + "x" + oh + ")"); ready = false; break; }
                    }
                }
                if (ready && check && checkedCount < 3) {
                    checkedCount++;
                    worst = 0;
                    verify(texId, RAWS.get(data), w, h, count);
                }
                builtCount++;
            } finally {
                GL42.glBindImageTexture(0, 0, 0, false, 0, READ_ONLY, GL_RGBA8);
                GL42.glBindImageTexture(1, 0, 0, false, 0, WRITE_ONLY, GL_RGBA8);
                GL20.glUseProgram(prevProgram);
                GL11.glBindTexture(3553, prevTex);
            }
        } catch (Throwable t) {
            ready = false;
            Log.say("texMipsGpu off: " + t);
        }
        if (!ready) { Log.say("texMipsGpu off: the built chain is unreliable; future pictures take the stock CPU path"); return false; }
        return true;
    }

    private static boolean init() {
        try {
            if (!caps()) { Log.say("texMipsGpu off: no compute shaders (OpenGL 4.3)"); return false; }
            int sh = GL20.glCreateShader(GL43.GL_COMPUTE_SHADER);
            GL20.glShaderSource(sh, SOURCE);
            GL20.glCompileShader(sh);
            if (GL20.glGetShaderi(sh, GL20.GL_COMPILE_STATUS) == 0) { Log.say("texMipsGpu off: the shader does not compile: " + GL20.glGetShaderInfoLog(sh)); GL20.glDeleteShader(sh); return false; }
            program = GL20.glCreateProgram();
            GL20.glAttachShader(program, sh);
            GL20.glLinkProgram(program);
            GL20.glDeleteShader(sh);
            if (GL20.glGetProgrami(program, GL20.GL_LINK_STATUS) == 0) { Log.say("texMipsGpu off: link: " + GL20.glGetProgramInfoLog(program)); return false; }
            sizeLoc = GL20.glGetUniformLocation(program, "size");
            maxAlphaLoc = GL20.glGetUniformLocation(program, "maxAlpha");
            ready = true;
            return true;
        } catch (Throwable t) { Log.say("texMipsGpu off: " + t); return false; }
    }

    /** Reads every level back and compares it with the reference ±1; one line per texture, off on the first breach. */
    private static void verify(int texId, byte[] raw, int w, int h, int count) {
        if (raw == null || raw.length != w * h * 4) return;
        byte[][] want = reference(raw, w, h, count);
        if (GL11.glGetInteger(0x88ED) != 0) return;   // GL_PIXEL_PACK_BUFFER_BINDING
        ByteBuffer got = ByteBuffer.allocateDirect(Math.max(1, w * h * 4)).order(ByteOrder.nativeOrder());
        for (int i = 0; i < count && ready; i++) {
            int lw = Math.max(1, w >> i), lh = Math.max(1, h >> i);
            if (got.capacity() < lw * lh * 4) got = ByteBuffer.allocateDirect(lw * lh * 4).order(ByteOrder.nativeOrder());
            got.clear();
            GL11.glGetTexImage(3553, i, 0x1908 /*GL_RGBA*/, 0x1401, got);
            byte[] have = want[i];
            for (int k = 0; k < lw * lh * 4; k++) {
                int a = have[k] & 255, b = got.get(k) & 255;
                int d = Math.abs(a - b);
                if (d > worst) worst = d;
            }
        }
        Log.say("texMipsGpu check: worst difference " + worst + " per channel" + (worst > 1 ? " — off" : " (within ±1)"));
        if (worst > 1) ready = false;
    }

    /** The CPU chain mips.comp should reproduce (the stock mip build): level 0 premultiplied (the game's floor(c*a/255)), then each level
     *  the plain truncated average of its four input texels with max alpha for mips 1 and 2 and average alpha from mip 3. */
    static byte[][] reference(byte[] rgba, int w, int h, int levels) {
        byte[][] out = new byte[levels][];
        byte[] cur = new byte[w * h * 4];
        for (int k = 0; k < w * h; k++) {
            int a = rgba[k * 4 + 3] & 255;
            cur[k * 4] = (byte) ((rgba[k * 4] & 255) * a / 255);
            cur[k * 4 + 1] = (byte) ((rgba[k * 4 + 1] & 255) * a / 255);
            cur[k * 4 + 2] = (byte) ((rgba[k * 4 + 2] & 255) * a / 255);
            cur[k * 4 + 3] = (byte) a;
        }
        out[0] = cur;
        for (int i = 1; i < levels; i++) {
            int pw = w, ph = h;
            w = zombie.core.textures.ImageData.getNextMipDimension(w);
            h = zombie.core.textures.ImageData.getNextMipDimension(h);
            byte[] next = new byte[w * h * 4];
            boolean max = i <= 2;
            for (int y = 0; y < h; y++)
                for (int x = 0; x < w; x++) {
                    int o = (y * w + x) * 4;
                    int sumR = 0, sumG = 0, sumB = 0, sumA = 0, maxA = 0;
                    for (int j = 0; j < 4; j++) {
                        int sx = Math.min(2 * x + (j & 1), pw - 1), sy = Math.min(2 * y + (j >> 1), ph - 1);
                        int p = (sy * pw + sx) * 4;
                        sumR += cur[p] & 255; sumG += cur[p + 1] & 255; sumB += cur[p + 2] & 255;
                        int a = cur[p + 3] & 255;
                        sumA += a; maxA = Math.max(maxA, a);
                    }
                    next[o] = (byte) (sumR / 4);
                    next[o + 1] = (byte) (sumG / 4);
                    next[o + 2] = (byte) (sumB / 4);
                    next[o + 3] = (byte) (max ? maxA : (sumA / 4));
                }
            out[i] = next;
            cur = next;
        }
        return out;
    }

    static void reset() {
        ready = false; program = 0; builtCount = checkedCount = worst = 0;
        PENDING.clear(); RAWS.clear(); bound = false;
        mipMapsH = null; performPreH = null;
    }
}
