package pzbutter;

import java.lang.classfile.ClassFile;

/** F-028: the installed Viewpoint's table read still has the shape the rewrite knows. */
final class VpTableMissJarTest {
    public static void main(String[] args) throws Exception {
        ClassLoader l = VpTableMissJarTest.class.getClassLoader();
        byte[] in;
        try (var s = l.getResourceAsStream(VpTableMiss.CLS + ".class")) { in = s.readAllBytes(); }
        byte[] out = VpTableMiss.rewrite(in, l);
        assert out != null : Miss.take("left stock");
        assert ClassFile.of().verify(out).isEmpty() : ClassFile.of().verify(out);
        System.out.println("VpTableMissJarTest ok");
    }
}
