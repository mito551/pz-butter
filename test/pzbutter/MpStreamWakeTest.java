package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.ConstantInstruction;

/** mpStreamWakeFast: probe (WorldStreamer's readBuf initializer becomes 32 KB, verifies, rewrites once) and oracle (guard off: the wake call does nothing). */
public final class MpStreamWakeTest {
    static void run() throws Exception {
        boolean was = MpStreamWake.guard.on, wasWake = StreamWake.guard.on;
        MpStreamWake.guard.on = false;
        StreamWake.resetForTest();
        long w = Work.counter("mpStreamWakeFast").sum();
        try {
            MpStreamWake.work();
            assert Work.counter("mpStreamWakeFast").sum() == w : "guard off: no wake";
            MpStreamWake.guard.on = true;
            MpStreamWake.work();
            assert Work.counter("mpStreamWakeFast").sum() == w + 1 : "guard on: one wake";
        } finally { MpStreamWake.guard.on = was; StreamWake.resetForTest(); StreamWake.guard.on = wasWake; }
        byte[] in;
        try (var s = ClassLoader.getSystemResourceAsStream(MpStreamWake.CLS + ".class")) { in = s.readAllBytes(); }
        byte[] out = MpStreamWake.rewrite(in, ClassLoader.getSystemClassLoader());
        assert out != null : "anchors";
        boolean big = false;
        for (var mm : ClassFile.of().parse(out).methods()) if (mm.methodName().equalsString("<init>"))
            for (var e : mm.code().get().elementList()) if (e instanceof ConstantInstruction c && c.constantValue() instanceof Integer i && i == MpStreamWake.READ_BUF) big = true;
        assert big : "readBuf is 32 KB";
        assert ClassFile.of().verify(out).isEmpty() : ClassFile.of().verify(out);
        assert MpStreamWake.rewrite(out, ClassLoader.getSystemClassLoader()) == null : "already rewritten";
        System.out.println("MpStreamWakeTest ok");
    }
}
