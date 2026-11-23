package pzbutter;

import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** Phase K (worker pipeline) body rewrites. Each returns null unless every anchor was found as expected. */
final class PipeRewrites {
    private PipeRewrites() {}

    static final String MODELINST = "zombie/core/skinnedmodel/model/ModelInstance";
    static final String LOCK_LITERAL = "ModelInstance Thread Lock";

    /**
     * modelLockPerInstance, ModelInstance.&lt;init&gt;: the lock field's interned string literal (one monitor for every instance)
     * becomes {@code new Object()}. The only consumer is ModelManager$ModelSlot.Update, which takes the field's value as it finds it.
     */
    static byte[] modelLock(byte[] cf, ClassLoader loader) {
        int[] found = {0};
        CodeTransform ct = (cb, e) -> {
            if (e instanceof ConstantInstruction.LoadConstantInstruction c && LOCK_LITERAL.equals(c.constantValue())) {
                found[0]++;
                cb.new_(ClassDesc.of("java.lang.Object")).dup().invokespecial(ConstantDescs.CD_Object, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void));
            } else cb.with(e);
        };
        byte[] out = BakeRewrites.on(cf, loader, MODELINST, "<init>", "()V", ct);
        return found[0] == 1 ? out : null;
    }
}
