package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/**
 * Plan 34 Z-POOL: {@code poolStatsBatched}. Every pooled alloc, reuse and release bumps shared atomic counters, which frame
 * workers fight over. The counters are published only in multiplayer (StatisticManager.update, from GameClient and GameServer)
 * and read only by the debug animation recorder otherwise, so in single player outside debug mode nothing is counted at all.
 * Counts then start from the moment counting is on again.
 */
@On(Threads.Kind.ANY)
public final class PoolStats {
    private PoolStats() {}

    public static final Guard guard = new Guard("poolStatsBatched");

    /** First thing in both counting methods: true returns before any counter is touched. */
    public static boolean skip() {
        return skip(guard.on, zombie.network.GameClient.client || zombie.network.GameServer.server, zombie.core.Core.debug);
    }

    static boolean skip(boolean on, boolean multiplayer, boolean debug) { return on && !multiplayer && !debug; }

    static final String OWNER = "zombie/network/statistics/data/PerformanceStatistic";

    /** Null unless both counting methods are there. */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(OWNER)) return pzbutter.Miss.because("PoolStats.rewrite: !m.thisClass().asInternalName().equals(OWNER)");
        if (m.methods().stream().filter(x -> counting(x.methodName().stringValue()) && x.code().isPresent()).count() != 2) return pzbutter.Miss.because("PoolStats.rewrite: m.methods().stream().filter(x -> counting(x.methodName().stringValue()) && x.code().isPres");
        guard.arm();   // the rewrite runs only when the key is on
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethods(
            x -> counting(x.methodName().stringValue()),
            (mb, me) -> {
                if (me instanceof java.lang.classfile.CodeModel code) mb.transformCode(code, new CodeTransform() {
                    @Override public void atStart(CodeBuilder cb) {
                        var count = cb.newLabel();
                        cb.invokestatic(ClassDesc.of("pzbutter.PoolStats"), "skip", MethodTypeDesc.of(ConstantDescs.CD_boolean))
                          .ifeq(count).return_().labelBinding(count);
                    }
                    @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
                });
                else mb.with(me);
            }));
    }

    private static boolean counting(String method) { return method.equals("onPooledObjectAlloc") || method.equals("onPooledObjectReleased"); }
}
