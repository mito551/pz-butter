package pzbutter;

import java.lang.classfile.ClassFile;

/** modScanWalk/bootDirCache call redirect: probe (loadMod's calls found, verifies, rewrites once). */
public final class ModScanCallsTest {
    static void run() throws Exception {
        byte[] in;
        try (var s = ClassLoader.getSystemResourceAsStream(ModScanCalls.CLS + ".class")) { in = s.readAllBytes(); }
        byte[] out = ModScanCalls.rewrite(in, ClassLoader.getSystemClassLoader());
        assert out != null : "anchors";
        assert ClassFile.of().verify(out).isEmpty() : ClassFile.of().verify(out);
        assert ModScanCalls.rewrite(out, ClassLoader.getSystemClassLoader()) == null : "already rewritten";
        System.out.println("ModScanCallsTest ok");
    }
}
