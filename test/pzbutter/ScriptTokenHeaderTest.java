package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.Arrays;
import java.util.Random;

/** scriptHeaderFast: oracle (braceSplit equals String.split on random and edge strings) and probe (every game class loses its split call). */
public final class ScriptTokenHeaderTest {
    static void run() throws Exception {
        String[] fixed = {"", "{", "}", "{}", "a", "a{", "{a", "a{b}", "item Foo { Weight = 1, }", "a{{b}}c{", "module x { item y { } }", "{{{", "a}}}", " \n{ } ", "recipe A{B{C}D}E}}"};
        for (String s : fixed) same(s);
        Random r = new Random(11);
        String alpha = "ab {}\n_.";
        for (int n = 0; n < 5000; n++) {
            StringBuilder sb = new StringBuilder();
            for (int i = r.nextInt(30); i > 0; i--) sb.append(alpha.charAt(r.nextInt(alpha.length())));
            same(sb.toString());
        }
        for (String cls : ScriptTokenHeader.CLASSES) {
            byte[] in;
            try (var s = ClassLoader.getSystemResourceAsStream(cls + ".class")) { in = s.readAllBytes(); }
            byte[] out = ScriptTokenHeader.rewrite(in, ClassLoader.getSystemClassLoader(), cls);
            assert out != null : cls;
            int left = 0, mine = 0;
            for (var mm : ClassFile.of().parse(out).methods()) if (mm.code().isPresent())
                for (var e : mm.code().get().elementList()) {
                    if (e instanceof ConstantInstruction.LoadConstantInstruction c && "[{}]".equals(c.constantValue())) left++;
                    if (e instanceof InvokeInstruction i && i.name().equalsString("braceSplit")) mine++;
                }
            assert left == 0 && mine >= 1 : cls + " " + left + "/" + mine;
            assert ClassFile.of().verify(out).isEmpty() : cls + ClassFile.of().verify(out);
            assert ScriptTokenHeader.rewrite(out, ClassLoader.getSystemClassLoader(), cls) == null : cls;
        }
        System.out.println("ScriptTokenHeaderTest ok");
    }

    static void same(String s) { assert Arrays.equals(ScriptTokenHeader.braceSplit(s), s.split("[{}]")) : "[" + s + "]"; }
}
