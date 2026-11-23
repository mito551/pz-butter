package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** Phase F bake and render rewrites of FBORenderCell and neighbours. Each returns null unless every anchor was found as expected. */
final class BakeRewrites {
    private BakeRewrites() {}

    static final String CELL = LightRewrites.CELL;

    /** Runs a body transform on one method; the transform counts what it found. */
    static byte[] on(byte[] cf, ClassLoader loader, String cls, String method, String desc, CodeTransform ct) {
        try {
            ClassModel m = ClassFile.of().parse(cf);
            if (!m.thisClass().asInternalName().equals(cls)) return null;
            return WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
                x -> x.methodName().equalsString(method) && x.methodType().equalsString(desc), ct));
        } catch (Throwable t) {
            return null;
        }
    }

    /** checkNewlyOnScreenChunks(int): RenderTopUp.tick(player) before the first instruction. */
    static byte[] topUp(byte[] cf, ClassLoader loader) {
        int[] first = {0};
        CodeTransform ct = (cb, e) -> {
            if (first[0]++ == 0) {
                cb.iload(1);
                cb.invokestatic(ClassDesc.of("pzbutter.RenderTopUp"), "tick", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_int));
            }
            cb.with(e);
        };
        byte[] out = on(cf, loader, CELL, "checkNewlyOnScreenChunks", "(I)Z", ct);
        return out;
    }
}
