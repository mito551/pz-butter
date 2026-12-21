package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.ConstantInstruction;

/** mpZeroDebugPing: probe (GameClient.update loses its 5 ms hold, verifies, rewrites once). */
public final class ZeroDebugPingTest {
    static void run() throws Exception {
        byte[] in;
        try (var s = ClassLoader.getSystemResourceAsStream(ZeroDebugPing.CLS + ".class")) { in = s.readAllBytes(); }
        byte[] out = ZeroDebugPing.rewrite(in, ClassLoader.getSystemClassLoader());
        assert out != null : "anchors";
        for (var mm : ClassFile.of().parse(out).methods()) if (mm.methodName().equalsString("update") && mm.code().isPresent()) {
            var els = mm.code().get().elementList();
            for (int i = 0; i + 1 < els.size(); i++)
                assert !(els.get(i) instanceof ConstantInstruction c && c.constantValue() instanceof Long l && l == 5L && els.get(i + 1) instanceof java.lang.classfile.instruction.OperatorInstruction o && o.opcode() == java.lang.classfile.Opcode.LADD) : "the 5 ms hold is gone";
        }
        assert ClassFile.of().verify(out).isEmpty() : ClassFile.of().verify(out);
        assert ZeroDebugPing.rewrite(out, ClassLoader.getSystemClassLoader()) == null : "already rewritten";
        System.out.println("ZeroDebugPingTest ok");
    }
}
