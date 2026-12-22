package pzbutter;

import java.nio.ByteBuffer;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** E8 pngPaethFast (split from BootFast and BootRewrites, C-442). */
public final class PngDecode {
    private PngDecode() {}

    static final String PNG = "zombie/core/textures/PNGDecoder";

    /** PNGDecoder.unfilterPaeth for four bytes per pixel: cur[i] += paeth(left, up, up-left), the left and up-left kept in locals. */
    public static void paeth4(byte[] cur, byte[] prev, int len) {
        for (int i = 1; i <= 4; i++) cur[i] = (byte) (cur[i] + prev[i]);   // stock throws on a row shorter than 5 too
        int a0 = 0, a1 = 0, a2 = 0, a3 = 0, c0 = 0, c1 = 0, c2 = 0, c3 = 0;
        if (len > 4) { a0 = cur[1] & 255; a1 = cur[2] & 255; a2 = cur[3] & 255; a3 = cur[4] & 255; c0 = prev[1] & 255; c1 = prev[2] & 255; c2 = prev[3] & 255; c3 = prev[4] & 255; }
        int i = 5;
        for (; i + 3 < len; i += 4) {
            int b0 = prev[i] & 255, b1 = prev[i + 1] & 255, b2 = prev[i + 2] & 255, b3 = prev[i + 3] & 255;
            a0 = (cur[i] + DepthDecode.predict(a0, b0, c0)) & 255; cur[i] = (byte) a0;
            a1 = (cur[i + 1] + DepthDecode.predict(a1, b1, c1)) & 255; cur[i + 1] = (byte) a1;
            a2 = (cur[i + 2] + DepthDecode.predict(a2, b2, c2)) & 255; cur[i + 2] = (byte) a2;
            a3 = (cur[i + 3] + DepthDecode.predict(a3, b3, c3)) & 255; cur[i + 3] = (byte) a3;
            c0 = b0; c1 = b1; c2 = b2; c3 = b3;
        }
        for (; i < len; i++) {   // a partial last pixel
            int a = cur[i - 4] & 255, b = prev[i] & 255, c = prev[i - 4] & 255;
            cur[i] = (byte) (cur[i] + DepthDecode.predict(a, b, c));
        }
    }

    static final class Lut { byte[] palCopy, alphaCopy; int[] rgba; boolean[] ok; }

    static final ThreadLocal<Lut> LUT = ThreadLocal.withInitial(Lut::new);

    static final ThreadLocal<byte[]> LINE = ThreadLocal.withInitial(() -> new byte[0]);

    /**
     * PNGDecoder.copyPALtoRGBA: the line's palette indices become RGBA bytes, from a 256-entry table of the (fixed per image) palette, put
     * in one bulk call. alpha null = opaque. false: an index the palette or its alpha table does not cover (stock throws there): nothing written.
     */
    public static boolean palToRgba(ByteBuffer out, byte[] cur, byte[] pal, byte[] alpha) {
        Lut l = LUT.get();
        if (l.rgba == null || !java.util.Arrays.equals(l.palCopy, pal) || !java.util.Arrays.equals(l.alphaCopy, alpha)) {   // the arrays may be reused for the next image
            l.palCopy = pal.clone(); l.alphaCopy = alpha == null ? null : alpha.clone(); l.rgba = new int[256]; l.ok = new boolean[256];
            for (int i = 0; i < 256; i++) {
                boolean ok = i * 3 + 2 < pal.length && (alpha == null || i < alpha.length);
                l.ok[i] = ok;
                if (ok) l.rgba[i] = (pal[i * 3] & 255) << 24 | (pal[i * 3 + 1] & 255) << 16 | (pal[i * 3 + 2] & 255) << 8 | (alpha == null ? 255 : alpha[i] & 255);
            }
        }
        int n = cur.length - 1;
        if (n <= 0) return true;
        byte[] line = LINE.get();
        if (line.length < n * 4) LINE.set(line = new byte[n * 4]);
        for (int i = 0; i < n; i++) {
            int idx = cur[i + 1] & 255;
            if (!l.ok[idx]) return false;
            int v = l.rgba[idx];
            line[4 * i] = (byte) (v >>> 24); line[4 * i + 1] = (byte) (v >>> 16); line[4 * i + 2] = (byte) (v >>> 8); line[4 * i + 3] = (byte) v;
        }
        out.put(line, 0, n * 4);
        return true;
    }

    /** E8 pngPaethFast (1/2): unfilterPaeth hands a four-byte-per-pixel row to PngDecode.paeth4. */
    static byte[] paeth(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(PNG)) return pzbutter.Miss.because("PngDecode.paeth: !m.thisClass().asInternalName().equals(PNG)");
        ClassDesc bf = ClassDesc.of("pzbutter.PngDecode"), self = ClassDesc.of("zombie.core.textures.PNGDecoder");
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) {
                java.lang.classfile.Label stock = cb.newLabel();
                cb.aload(0).getfield(self, "bytesPerPixel", ConstantDescs.CD_int).iconst_4().if_icmpne(stock)
                  .aload(1).aload(2).aload(1).arraylength().invokestatic(bf, "paeth4", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_byte.arrayType(), ConstantDescs.CD_byte.arrayType(), ConstantDescs.CD_int))
                  .return_().labelBinding(stock);
            }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) { cb.with(e); }
        };
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("unfilterPaeth") && x.methodType().equalsString("([B[B)V"), ct));
    }

    /** E8 pngPaethFast (2/2): copyPALtoRGBA asks PngDecode.palToRgba first (false: stock loop). */
    static byte[] palette(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(PNG)) return pzbutter.Miss.because("PngDecode.palette: !m.thisClass().asInternalName().equals(PNG)");
        ClassDesc bf = ClassDesc.of("pzbutter.PngDecode"), self = ClassDesc.of("zombie.core.textures.PNGDecoder"), buf = ClassDesc.of("java.nio.ByteBuffer");
        ClassDesc bytes = ConstantDescs.CD_byte.arrayType();
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) {
                java.lang.classfile.Label stock = cb.newLabel();
                cb.aload(1).aload(2).aload(0).getfield(self, "palette", bytes).aload(0).getfield(self, "paletteA", bytes)
                  .invokestatic(bf, "palToRgba", MethodTypeDesc.of(ConstantDescs.CD_boolean, buf, bytes, bytes, bytes)).ifeq(stock).return_().labelBinding(stock);
            }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) { cb.with(e); }
        };
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("copyPALtoRGBA") && x.methodType().equalsString("(Ljava/nio/ByteBuffer;[B)V"), ct));
    }
}
