package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.ArrayList;
import java.util.Collections;

/** vboQueueFast: oracle (reverse, take from the back, reverse: same order and leftovers as removeFirst) and probe (both classes rewrite, verify, once). */
public final class VboCursorTest {
    public static void run() throws Exception {
        for (int taken = 0; taken <= 5; taken++) {
            var stock = new ArrayList<>(java.util.List.of(1, 2, 3, 4, 5));
            var fast = new ArrayList<>(stock);
            Collections.reverse(fast);
            for (int i = 0; i < taken; i++) assert stock.removeFirst().equals(fast.removeLast()) : "same order";
            Collections.reverse(fast);
            assert stock.equals(fast) : "same leftovers";
        }
        for (String cls : VboCursor.CLASSES) {
            byte[] in;
            try (var s = ClassLoader.getSystemResourceAsStream(cls + ".class")) { in = s.readAllBytes(); }
            byte[] out = VboCursor.rewrite(in, ClassLoader.getSystemClassLoader(), cls);
            assert out != null : "anchors " + cls;
            assert ClassFile.of().verify(out).isEmpty() : ClassFile.of().verify(out);
            int reverses = 0;
            for (var mm : ClassFile.of().parse(out).methods()) if (mm.code().isPresent())
                for (var e : mm.code().get().elementList()) if (e instanceof InvokeInstruction i) {
                    assert !i.name().equalsString("removeFirst") : cls;
                    if (i.name().equalsString("reverse")) reverses++;
                }
            assert reverses >= 2 : cls + " " + reverses;
            assert VboCursor.rewrite(out, ClassLoader.getSystemClassLoader(), cls) == null : "already rewritten " + cls;
        }
        System.out.println("VboCursorTest ok");
    }
}
