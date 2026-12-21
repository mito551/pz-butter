package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;

/** bloodRelevanceCull: probe (GameServer gets one guarded send call, verifies, rewrites once) and oracle (guard off or no connection: always send). */
public final class BloodCullTest {
    static void run() throws Exception {
        boolean was = BloodCull.guard.on;
        BloodCull.guard.on = false;
        try { assert BloodCull.send(null, 0f, 0f) : "no connection: send"; } finally { BloodCull.guard.on = was; }
        byte[] in;
        try (var s = ClassLoader.getSystemResourceAsStream(BloodCull.CLS + ".class")) { in = s.readAllBytes(); }
        byte[] out = BloodCull.rewrite(in, ClassLoader.getSystemClassLoader());
        assert out != null : "anchors";
        int mine = 0;
        for (var mm : ClassFile.of().parse(out).methods()) if (mm.methodName().equalsString("sendBloodSplatter"))
            for (var e : mm.code().get().elementList()) if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/BloodCull")) mine++;
        assert mine == 1 : mine;
        assert ClassFile.of().verify(out).isEmpty() : ClassFile.of().verify(out);
        assert BloodCull.rewrite(out, ClassLoader.getSystemClassLoader()) == null : "already rewritten";
        System.out.println("BloodCullTest ok");
    }
}
