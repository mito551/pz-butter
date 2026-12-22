package pzbutter;

import java.nio.ByteBuffer;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** E7 depthMapFast (split from BootFast and BootRewrites, C-442). */
public final class DepthDecode {
    private DepthDecode() {}

    static final ThreadLocal<int[]> ROW = ThreadLocal.withInitial(() -> new int[0]);

    /**
     * TileDepthTexture.load's pixel loop: out[x + y * w] = -1 for alpha 0, else blue / 255, from the RGBA page; a row is read as one 32-bit word
     * per pixel (little endian) and converted without a branch (R5 variant round: about 25% faster than one bulk byte get per row, same output).
     * Returns true when every pixel was transparent (the tile's empty flag). Index of pixel (x, y): (top + y) * stride + (left + x) * 4.
     */
    public static boolean depthTile(ByteBuffer rgba, int stride, int left, int top, int w, int h, float[] out) {
        ByteBuffer d = rgba.duplicate().order(java.nio.ByteOrder.LITTLE_ENDIAN);
        int[] row = ROW.get();
        if (row.length < w) { row = new int[w]; ROW.set(row); }
        int acc = 0;
        for (int y = 0; y < h; y++) {
            int o = (top + y) * stride + left * 4;
            for (int x = 0; x < w; x++) row[x] = d.getInt(o + (x << 2));
            int base = y * w;
            for (int x = 0; x < w; x++) {
                int v = row[x];
                int al = v >>> 24;
                int m = (al - 1) >> 31;   // -1 when alpha == 0, else 0
                int fb = Float.floatToRawIntBits(((v >>> 16) & 255) / 255.0f);
                out[base + x] = Float.intBitsToFloat((fb & ~m) | (0xBF800000 & m));   // -1.0f bits when alpha == 0
                acc |= al;
            }
        }
        return acc == 0;
    }

    static int predict(int a, int b, int c) {
        int p = a + b - c, pa = Math.abs(p - a), pb = Math.abs(p - b), pc = Math.abs(p - c);
        return pa <= pb && pa <= pc ? a : pb <= pc ? b : c;
    }

    static final String TDT = "zombie/tileDepth/TileDepthTexture";

    /** E7 depthMapFast: load's pixel loop (up to the empty-flag test after it) becomes one DepthDecode.depthTile call that sets the empty flag. */
    static byte[] depthLoad(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(TDT)) return pzbutter.Miss.because("DepthDecode.depthLoad: !m.thisClass().asInternalName().equals(TDT)");
        ClassDesc bf = ClassDesc.of("pzbutter.DepthDecode"), self = ClassDesc.of("zombie.tileDepth.TileDepthTexture"), buf = ClassDesc.of("java.nio.ByteBuffer");
        int[] seen = {0};
        java.lang.classfile.CodeTransform ct = new java.lang.classfile.CodeTransform() {
            int phase;   // 0 start, 1 skipping the loop, 2 after it
            @Override public void accept(java.lang.classfile.CodeBuilder cb, java.lang.classfile.CodeElement e) {
                if (phase == 0) {
                    phase = 1;
                    cb.aload(0).aload(2).iload(3).iload(4).iload(5).aload(0).getfield(self, "width", ConstantDescs.CD_int).aload(0).getfield(self, "height", ConstantDescs.CD_int)
                      .aload(1).invokestatic(bf, "depthTile", MethodTypeDesc.of(ConstantDescs.CD_boolean, buf, ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_int,
                          ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_float.arrayType()))
                      .putfield(self, "empty", ConstantDescs.CD_boolean);
                }
                if (phase == 1) {
                    // the loop ends with "iinc 7, 1; goto head" for the rows; what follows is the stock tail
                    if (e instanceof java.lang.classfile.instruction.BranchInstruction b && b.opcode() == java.lang.classfile.Opcode.GOTO && prevInc7) { phase = 2; seen[0]++; }
                    prevInc7 = e instanceof java.lang.classfile.instruction.IncrementInstruction i && i.slot() == 7 && i.constant() == 1;
                    return;
                }
                cb.with(e);
            }
            boolean prevInc7;
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("load") && x.methodType().equalsString("([FLjava/nio/ByteBuffer;III)V"), ct));
        return seen[0] == 1 ? out : null;
    }
}
