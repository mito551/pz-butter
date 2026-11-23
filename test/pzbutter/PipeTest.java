package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeElement;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.NewObjectInstruction;

/** Phase K tests (UpdateBatch, PipeRewrites, the K keys). */
final class PipeTest {
    private PipeTest() {}

    static void run() {
        modelLockTests();
        System.out.println("PipeTest ok");
    }

    // ---- K5 modelLockPerInstance ----

    private static boolean[] initHas(byte[] cf) {   // {has the literal ldc, has new java/lang/Object}
        boolean[] r = new boolean[2];
        for (MethodModel m : ClassFile.of().parse(cf).methods()) {
            if (!m.methodName().equalsString("<init>") || !m.methodType().equalsString("()V")) continue;
            for (CodeElement e : m.code().orElseThrow()) {
                if (e instanceof ConstantInstruction.LoadConstantInstruction c && PipeRewrites.LOCK_LITERAL.equals(c.constantValue())) r[0] = true;
                if (e instanceof NewObjectInstruction n && n.className().asInternalName().equals("java/lang/Object")) r[1] = true;
            }
        }
        return r;
    }

    static void modelLockTests() {
        var cl = ClassLoader.getSystemClassLoader();
        byte[] stock = FastTest.bytes(PipeRewrites.MODELINST + ".class");
        boolean[] before = initHas(stock);
        assert before[0] : "stock ModelInstance shares one string literal as the lock";
        byte[] out = PipeRewrites.modelLock(stock, cl);   // locksDistinctPerInstance: the constructor makes a new object per instance
        assert out != null && ZombieMemoTest.verified(out);
        boolean[] after = initHas(out);
        assert !after[0] && after[1] : "the literal is gone from the constructor, a new Object stands in";
        // offSharedLiteral: another class (or an already rewritten one) is not touched, (the default is in the golden files)
        assert PipeRewrites.modelLock(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
        assert PipeRewrites.modelLock(out, cl) == null : "no literal left, so nothing to replace";
    }
}
