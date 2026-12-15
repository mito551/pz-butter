package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeElement;
import java.lang.classfile.instruction.InvokeInstruction;

/** C-317: every game class that calls a GL pop calls the wrapper instead, and the class still verifies. */
final class GlPopsTest {
    static void run() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        int[] total = new int[1];
        for (String c : GlPops.CLASSES) {
            byte[] in = FastTest.bytes(c + ".class");
            check(pops(in, "org/lwjgl/opengl/GL") > 0, c + " calls a pop (the list is current)");
            byte[] out = GlPops.rewrite(in, l);
            check(out != null && FastTransform.verifyError(out, l) == null, c + " rewrites and verifies");
            check(pops(out, "org/lwjgl/opengl/GL") == 0, c + " has no direct pop left");
            total[0] += pops(out, "pzbutter/GlPops");
            check(GlPops.rewrite(out, l) == null, c + " twice: nothing left to rewrite");
        }
        check(total[0] >= GlPops.CLASSES.length, "wrapper calls: " + total[0]);
        GlShadow.invalidate();
        check(FastTest.bytes("zombie/GameWindow.class") != null && GlPops.rewrite(FastTest.bytes("zombie/GameWindow.class"), l) == null, "another class");
        System.out.println("ok glPops");
    }

    private static int pops(byte[] b, String owner) {
        int[] n = new int[1];
        for (var m : ClassFile.of().parse(b).methods())
            m.code().ifPresent(code -> { for (CodeElement e : code)
                if (e instanceof InvokeInstruction i && i.owner().asInternalName().startsWith(owner) && i.name().stringValue().matches("glPop(Client)?Attrib|pop(Client)?Attrib")) n[0]++; });
        return n[0];
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
}
