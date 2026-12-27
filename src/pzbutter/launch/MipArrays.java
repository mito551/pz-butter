package pzbutter;

import java.nio.ByteBuffer;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** E12 mipmapArrays (split from BootFast and BootRewrites, C-442). */
public final class MipArrays {
    private MipArrays() {}

    /** True while the world-mipmap-colour debug option is on (stock only). A test seam. */
    static java.util.function.BooleanSupplier mipDebug = () -> {
        try { return zombie.debug.DebugOptions.instance.isoSprite.worldMipmapColors.getValue(); } catch (Throwable t) { return true; }
    };

    /** F-004: the time spent here and the halved levels made, all threads together; read at world exit. */
    static final java.util.concurrent.atomic.LongAdder NS = new java.util.concurrent.atomic.LongAdder(), LEVELS = new java.util.concurrent.atomic.LongAdder();

    static String stats() { return "mipmapArrays: " + LEVELS.sum() + " levels halved, " + NS.sum() / 1_000_000 + " ms in all since the start"; }

    static final ThreadLocal<byte[][]> MIP = ThreadLocal.withInitial(() -> new byte[3][0]);
    private static final ThreadLocal<int[][]> INT_ROWS = ThreadLocal.withInitial(() -> new int[3][0]);

    private static int[] intScratch(int[][] s, int slot, int n) {
        if (s[slot].length < n) s[slot] = new int[n];
        return s[slot];
    }

    /** Bytes this thread keeps for the mip work. A test seam. */
    static int mipScratchBytes() { int n = 0; for (byte[] a : MIP.get()) n += a.length; return n; }

    static byte[] scratch(byte[][] s, int slot, int n) {
        if (s[slot].length < n) s[slot] = new byte[n];
        return s[slot];
    }

    /** Reciprocals for n = 0..4 counted texels: (s * RECIP[n]) >>> 16 is s / n for every s up to 4 * 255. */
    static final int[] RECIP = {0, 65536, 32768, 21846, 16384};

    /** R, G, B and A of one little-endian RGBA texel, each in its own 16-bit lane (R lowest). */
    static long lanes(int v) {
        long x = v & 0xFFFFFFFFL;
        return (x & 0xFF) | ((x & 0xFF00) << 8) | ((x & 0xFF0000) << 16) | ((x >>> 24) << 48);
    }

    /**
     * ImageData.scaleMipLevelMaxAlpha, one dst texel at a time from its parent texels. As stock: the first texel of a 2x2 block is clamped into the parent
     * (a destination may be larger than half), the other three count only when inside it; texels with alpha 0 do not count, except the
     * first one when transparent colours are preserved. The plain average of later levels stays the game's: it is faster than arrays.
     */
    static void mipScale(zombie.core.textures.MipMapLevel src, zombie.core.textures.MipMapLevel dst, boolean preserve) {
        final int sw = src.width, sh = src.height, dw = dst.width, dh = dst.height;
        final java.nio.IntBuffer rdI = src.getBuffer().duplicate().order(java.nio.ByteOrder.LITTLE_ENDIAN).asIntBuffer();
        final java.nio.ByteBuffer out = dst.getBuffer();
        out.rewind();
        final java.nio.IntBuffer ow = out.duplicate().order(java.nio.ByteOrder.LITTLE_ENDIAN).asIntBuffer();
        // Fast interior path when dst fits strictly inside half of src (no per-pixel bounds checks, bulk int[] row transfers)
        if (sw >= dw * 2 && sh >= dh * 2) {
            int[][] rows = INT_ROWS.get();
            int srcRowLen = dw * 2;
            int[] row0 = intScratch(rows, 0, srcRowLen), row1 = intScratch(rows, 1, srcRowLen), outRow = intScratch(rows, 2, dw);
            for (int y = 0; y < dh; y++) {
                int sy0 = (y << 1) * sw;
                rdI.get(sy0, row0, 0, srcRowLen);
                rdI.get(sy0 + sw, row1, 0, srcRowLen);
                for (int x = 0, sx = 0; x < dw; x++, sx += 2) {
                    int first = row0[sx], rt = row0[sx + 1], bl = row1[sx], dg = row1[sx + 1];
                    if (((first | 0) >>> 24) != 0 && (rt >>> 24) != 0 && (bl >>> 24) != 0 && (dg >>> 24) != 0) {
                        int rb = ((first & 0x00FF00FF) + (rt & 0x00FF00FF) + (bl & 0x00FF00FF) + (dg & 0x00FF00FF)) >>> 2;
                        int g = (((first >>> 8) & 0xFF) + ((rt >>> 8) & 0xFF) + ((bl >>> 8) & 0xFF) + ((dg >>> 8) & 0xFF)) >>> 2;
                        int a = ((first >>> 24) + (rt >>> 24) + (bl >>> 24) + (dg >>> 24)) >>> 2;
                        outRow[x] = (rb & 0x00FF00FF) | (g << 8) | (a << 24);
                    } else {
                        outRow[x] = blendSlow(first, rt, bl, dg, preserve);
                    }
                }
                ow.put(y * dw, outRow, 0, dw);
            }
            return;
        }
        final int stride = sw * 4;
        final java.nio.ByteBuffer rd = src.getBuffer().duplicate().order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for (int y = 0; y < dh; y++) {
            final int sy = 2 * y;
            final int r0 = Math.min(sy, sh - 1) * stride;   // first and right: the clamped row
            final int r1 = (sy + 1) * stride;                // below and diagonal: only read when sy + 1 < sh
            final boolean right = sy < sh, below = sy + 1 < sh;
            final int base = y * dw;
            for (int x = 0; x < dw; x++) {
                final int sx = 2 * x;
                long sum = 0;
                int n = 0;
                if (right && sx + 1 < sw) {
                    long p = rd.getLong(r0 + sx * 4);   // first and right in one read
                    int first = (int) p, rt = (int) (p >>> 32);
                    if (preserve || (first >>> 24) != 0) { sum += lanes(first); n++; }
                    if ((rt >>> 24) != 0) { sum += lanes(rt); n++; }
                } else {
                    int first = rd.getInt(r0 + Math.min(sx, sw - 1) * 4);
                    if (preserve || (first >>> 24) != 0) { sum += lanes(first); n++; }
                }
                if (below && sx < sw) {
                    if (sx + 1 < sw) {
                        long p = rd.getLong(r1 + sx * 4);   // below and diagonal in one read
                        int bl = (int) p, dg = (int) (p >>> 32);
                        if ((bl >>> 24) != 0) { sum += lanes(bl); n++; }
                        if ((dg >>> 24) != 0) { sum += lanes(dg); n++; }
                    } else {
                        int bl = rd.getInt(r1 + sx * 4);
                        if ((bl >>> 24) != 0) { sum += lanes(bl); n++; }
                    }
                }
                int m = RECIP[n];
                int r = ((((int) sum) & 0xFFFF) * m) >>> 16;
                int g = ((((int) (sum >>> 16)) & 0xFFFF) * m) >>> 16;
                int b = ((((int) (sum >>> 32)) & 0xFFFF) * m) >>> 16;
                int a = ((((int) (sum >>> 48)) & 0xFFFF) * m) >>> 16;
                ow.put(base + x, r | g << 8 | b << 16 | a << 24);
            }
        }
    }

    /** The hook of scaleMipLevelMaxAlpha: true when done (false: the debug colours are on, stock runs). */
    public static boolean mipMax(boolean preserve, zombie.core.textures.MipMapLevel src, zombie.core.textures.MipMapLevel dst) {
        if (mipDebug.getAsBoolean()) return false;
        long t0 = System.nanoTime();
        mipScale(src, dst, preserve);
        NS.add(System.nanoTime() - t0);
        LEVELS.increment();
        return true;
    }

    /** x / 255 rounded down, exact for 0..65025 (every colour * alpha). */
    static int div255(int x) { return (x + 1 + (x >> 8)) >> 8; }

    private static int blendSlow(int first, int rt, int bl, int dg, boolean preserve) {
        long sum = 0;
        int n = 0;
        if (preserve || (first >>> 24) != 0) { sum += lanes(first); n++; }
        if ((rt >>> 24) != 0) { sum += lanes(rt); n++; }
        if ((bl >>> 24) != 0) { sum += lanes(bl); n++; }
        if ((dg >>> 24) != 0) { sum += lanes(dg); n++; }
        int m = RECIP[n];
        int r = ((((int) sum) & 0xFFFF) * m) >>> 16;
        int g = ((((int) (sum >>> 16)) & 0xFFFF) * m) >>> 16;
        int b = ((((int) (sum >>> 32)) & 0xFFFF) * m) >>> 16;
        int a = ((((int) (sum >>> 48)) & 0xFFFF) * m) >>> 16;
        return r | g << 8 | b << 16 | a << 24;
    }

    private static int premulPx(int px) {
        if (px == 0) return 0;
        int al = px >>> 24;
        if (al == 255) return px;
        if (al == 0) return 0;
        int rb = (px & 0x00FF00FF) * al;
        rb = ((rb + 0x00010001 + ((rb >>> 8) & 0x00FF00FF)) >>> 8) & 0x00FF00FF;
        int g = div255(((px >>> 8) & 255) * al);
        return rb | (g << 8) | (al << 24);
    }

    /** The hook of performPreMultipliedAlpha(level): colour * alpha / 255, rounded down as stock's float division does, 2 pixels at a time in place. */
    public static boolean mipPremultiply(zombie.core.textures.MipMapLevel level) {
        if (mipDebug.getAsBoolean()) return false;
        long t0 = System.nanoTime();
        int totalBytes = level.width * level.height * 4;
        java.nio.ByteBuffer bb = level.getBuffer().duplicate().order(java.nio.ByteOrder.LITTLE_ENDIAN);
        int lim = totalBytes & ~7;
        for (int off = 0; off < lim; off += 8) {
            long p = bb.getLong(off);
            if (p == 0L || (p & 0xFF000000_FF000000L) == 0xFF000000_FF000000L) continue;
            int lo = (int) p, hi = (int) (p >>> 32);
            int nlo = premulPx(lo), nhi = premulPx(hi);
            if (nlo != lo || nhi != hi) bb.putLong(off, (nlo & 0xFFFFFFFFL) | ((long) nhi << 32));
        }
        if (lim < totalBytes) {
            int px = bb.getInt(lim);
            int npx = premulPx(px);
            if (npx != px) bb.putInt(lim, npx);
        }
        NS.add(System.nanoTime() - t0);
        return true;
    }

    static final String IMAGEDATA = "zombie/core/textures/ImageData";

    // TODO: Variant rounds (V-025)
    /** E12 mipmapArrays: the two mip scalers and the per-level premultiply ask MipArrays first (stock runs while the mip-colour debug option is on). */
    static byte[] mipmaps(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(IMAGEDATA)) return pzbutter.Miss.because("MipArrays.mipmaps: !m.thisClass().asInternalName().equals(IMAGEDATA)");
        ClassDesc bf = ClassDesc.of("pzbutter.MipArrays"), mip = ClassDesc.of("zombie.core.textures.MipMapLevel"), self = ClassDesc.of("zombie.core.textures.ImageData");
        int[] seen = {0};
        java.util.function.BiFunction<String, java.util.function.Consumer<java.lang.classfile.CodeBuilder>, java.lang.classfile.CodeTransform> mk = (name, emit) -> new java.lang.classfile.CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) { emit.accept(cb); seen[0]++; }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) { cb.with(e); }
        };
        var maxT = mk.apply("max", cb -> { java.lang.classfile.Label stock = cb.newLabel();
            cb.aload(0).getfield(self, "preserveTransparentColor", ConstantDescs.CD_boolean).aload(1).aload(2)
              .invokestatic(bf, "mipMax", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_boolean, mip, mip)).ifeq(stock).return_().labelBinding(stock); });
        // stock stays reachable behind the hook: a hook that only returns leaves dead code, max_locals shrinks, and the kept local-variable table makes the JVM refuse the class
        var preT = mk.apply("pre", cb -> { java.lang.classfile.Label stock = cb.newLabel();
            cb.aload(1).invokestatic(bf, "mipPremultiply", MethodTypeDesc.of(ConstantDescs.CD_boolean, mip)).ifeq(stock).return_().labelBinding(stock); });
        ClassTransform body = (cb, e) -> {
            if (e instanceof java.lang.classfile.MethodModel mm && mm.code().isPresent()) {
                String n = mm.methodName().stringValue(), d = mm.methodType().stringValue();
                if (n.equals("scaleMipLevelMaxAlpha")) { cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(maxT)); return; }
                // scaleMipLevelAverage stays stock: offline 1024->512 stock 1.25 ms, the array version 2.3 ms (C-143)
                if (n.equals("performPreMultipliedAlpha") && d.equals("(Lzombie/core/textures/MipMapLevel;)V")) { cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode(preT)); return; }
            }
            cb.with(e);
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, body);
        return seen[0] == 2 ? out : null;
    }
}
