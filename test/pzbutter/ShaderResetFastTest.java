package pzbutter;

import java.lang.classfile.ClassFile;

/** shaderResetFast: probe (Reset(List) reads its argument, verifies, rewrites once). */
public final class ShaderResetFastTest {
    public static void run() throws Exception {
        byte[] in;
        try (var s = ClassLoader.getSystemResourceAsStream(ShaderResetFast.CLS + ".class")) { in = s.readAllBytes(); }
        byte[] out = ShaderResetFast.rewrite(in, ClassLoader.getSystemClassLoader());
        assert out != null : "anchors";
        assert ClassFile.of().verify(out).isEmpty() : ClassFile.of().verify(out);
        assert ShaderResetFast.rewrite(out, ClassLoader.getSystemClassLoader()) == null : "already rewritten";
        System.out.println("ShaderResetFastTest ok");
    }
}
