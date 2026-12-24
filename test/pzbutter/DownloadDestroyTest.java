package pzbutter;

import java.lang.classfile.ClassFile;

/** downloadNoWait: probe (destroy() no longer asks whether the worker lives, verifies, rewrites once). */
public final class DownloadDestroyTest {
    public static void run() throws Exception {
        byte[] in;
        try (var s = ClassLoader.getSystemResourceAsStream(DownloadDestroy.CLS + ".class")) { in = s.readAllBytes(); }
        byte[] out = DownloadDestroy.rewrite(in, ClassLoader.getSystemClassLoader());
        assert out != null : "anchors";
        assert ClassFile.of().verify(out).isEmpty() : ClassFile.of().verify(out);
        assert DownloadDestroy.rewrite(out, ClassLoader.getSystemClassLoader()) == null : "already rewritten";
        System.out.println("DownloadDestroyTest ok");
    }
}
