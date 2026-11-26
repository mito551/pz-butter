package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.Instruction;
import java.util.List;

final class PoolStatsTest {
    private static final String STATS = "zombie/network/statistics/data/PerformanceStatistic.class";

    static void run() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] out = PoolStats.rewrite(FastTest.bytes(STATS), l);
        check(out != null, "the installed game has both counting methods");
        check(FastTransform.verifyError(out, l) == null, "verifies: " + FastTransform.verifyError(out, l));
        for (String name : List.of("onPooledObjectAlloc", "onPooledObjectReleased")) {
            var method = ClassFile.of().parse(out).methods().stream().filter(m -> m.methodName().equalsString(name)).findFirst().orElseThrow();
            var code = method.code().orElseThrow().elementList().stream().filter(e -> e instanceof Instruction).map(e -> (Instruction) e).toList();
            check(code.get(0) instanceof InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/PoolStats") && i.name().equalsString("skip"),
                name + " asks first");
            check(code.get(1).opcode() == Opcode.IFEQ && code.get(2).opcode() == Opcode.RETURN, name + " returns when told to skip");
        }
        check(PoolStats.rewrite(FastTest.bytes("zombie/util/Pool.class"), l) == null, "another class is left alone");

        check(PoolStats.skip(true, false, false), "single player, no debug: nobody reads, do not count");
        check(!PoolStats.skip(false, false, false), "key off: stock");
        check(!PoolStats.skip(true, true, false), "multiplayer publishes the counters: stock");
        check(!PoolStats.skip(true, false, true), "debug mode (animation recorder reads them): stock");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("PoolStatsTest: " + what); }
}
