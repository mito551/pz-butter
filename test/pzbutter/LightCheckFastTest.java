package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.Stack;

/** lightCheckFast: oracle (has = Stack.contains) and probe (the rewrite swaps the one call, resets at start, verifies, and is idempotent). */
public final class LightCheckFastTest {
    static void run() throws Exception {
        LightCheckFast.guard.on = true;
        Stack<Object> s = new Stack<>();
        Object[] all = new Object[300];
        for (int i = 0; i < all.length; i++) { all[i] = new Object(); if (i % 2 == 0) s.push(all[i]); }
        LightCheckFast.reset();
        for (Object o : all) assert LightCheckFast.has(s, o) == s.contains(o);
        LightCheckFast.reset();
        s.remove(3);
        for (Object o : all) assert LightCheckFast.has(s, o) == s.contains(o) : "a new call sees the new stack";
        LightCheckFast.guard.on = false;
        assert LightCheckFast.has(s, all[0]) == s.contains(all[0]) : "guard off: stock answer";
        byte[] in;
        try (var st = ClassLoader.getSystemResourceAsStream(LightCheckFast.CLS + ".class")) { in = st.readAllBytes(); }
        byte[] out = LightCheckFast.rewrite(in, ClassLoader.getSystemClassLoader());
        assert out != null;
        int calls = 0, resets = 0;
        for (var mm : ClassFile.of().parse(out).methods()) if (mm.code().isPresent())
            for (var e : mm.code().get().elementList()) if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/LightCheckFast")) { if (i.name().equalsString("has")) calls++; else resets++; }
        assert calls == 1 && resets == 1 : calls + "," + resets;
        assert ClassFile.of().verify(out).isEmpty() : ClassFile.of().verify(out);
        assert LightCheckFast.rewrite(out, ClassLoader.getSystemClassLoader()) == null : "second pass finds no Stack.contains";
        LightCheckFast.guard.on = true;
        LightCheckFast.has(s, all[1]);
        assert Work.line() != null && java.util.regex.Pattern.compile("lightCheckFast=[1-9]").matcher(Work.line()).find() : Work.line();   // the exit line reports the work (a counter that never fired prints 0)
        LightCheckFast.guard.on = false;
        System.out.println("LightCheckFastTest ok");
    }
}
