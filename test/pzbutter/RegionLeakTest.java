package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;

/** regionJobLeakFix: oracle (rewritten real class calls the release hook after save) and probe (SP releases every job, server none). */
public final class RegionLeakTest {
    static void run() throws Exception {
        rewriteMatchesRealClassBytecode();
        spReleasesBackToPoolServerLeavesForOutgoing();
        missingAnchorReturnsNullSafely();
        System.out.println("RegionLeakTest ok");
    }

    static void rewriteMatchesRealClassBytecode() throws Exception {
        byte[] in;
        try (var s = ClassLoader.getSystemResourceAsStream(RegionLeakFixes.CLS + ".class")) { in = s.readAllBytes(); }
        byte[] out = RegionLeakFixes.rewrite(in, ClassLoader.getSystemClassLoader());
        assert out != null;
        var m = ClassFile.of().parse(out);
        int hooks = 0, saves = 0;
        for (var mm : m.methods()) if (mm.code().isPresent())
            for (var e : mm.code().get().elementList()) if (e instanceof InvokeInstruction i) {
                if (i.owner().asInternalName().equals("pzbutter/RegionLeakFixes") && i.name().equalsString("releaseIfSinglePlayer")) hooks++;
                if (i.name().equalsString("saveChunksToDisk")) saves++;
            }
        assert hooks == 1 && saves == 1 : hooks + "/" + saves;
        assert ClassFile.of().verify(out).isEmpty() : ClassFile.of().verify(out);   // the dup and the pop around the save keep the stack shape
        byte[] both = RegionWorkerFast.rewrite(out, ClassLoader.getSystemClassLoader());   // regionWorkerFast rewrites the same class
        assert both != null && ClassFile.of().verify(both).isEmpty() : "both rewrites on one class";
        assert RegionLeakFixes.rewrite(out, ClassLoader.getSystemClassLoader()) == null;   // already rewritten: no bare save+pop left
    }

    static void spReleasesBackToPoolServerLeavesForOutgoing() {
        int[] released = {0};
        try {
            RegionLeakFixes.pool = j -> released[0]++;
            RegionLeakFixes.server = () -> false;
            for (int i = 0; i < 200; i++) RegionLeakFixes.releaseIfSinglePlayer(new Object());
            assert released[0] == 200;
            RegionLeakFixes.releaseIfSinglePlayer(null);
            assert released[0] == 200;
            RegionLeakFixes.server = () -> true;
            for (int i = 0; i < 200; i++) RegionLeakFixes.releaseIfSinglePlayer(new Object());
            assert released[0] == 200;
        } finally { RegionLeakFixes.resetForTest(); }
    }

    static void missingAnchorReturnsNullSafely() throws Exception {
        byte[] dummy;
        try (var s = ClassLoader.getSystemResourceAsStream("pzbutter/RegionLeakTest.class")) { dummy = s.readAllBytes(); }
        assert RegionLeakFixes.rewrite(dummy, ClassLoader.getSystemClassLoader()) == null;
    }
}
