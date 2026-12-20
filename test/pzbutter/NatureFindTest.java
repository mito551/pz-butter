package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;

/** natureFindFast: probe (the rewritten class has no stream chain left, its string concatenations stay, and it verifies). */
public final class NatureFindTest {
    static void run() throws Exception {
        assert NatureFind.find(java.util.List.of(), "x") == null;
        byte[] in;
        try (var s = ClassLoader.getSystemResourceAsStream(NatureFind.CLS + ".class")) { in = s.readAllBytes(); }
        byte[] out = NatureFind.rewrite(in, ClassLoader.getSystemClassLoader());
        assert out != null;
        int indyBefore = 0, indyAfter = 0, find = 0, stream = 0;
        for (var mm : ClassFile.of().parse(in).methods()) if (mm.code().isPresent())
            for (var e : mm.code().get().elementList()) if (e instanceof InvokeDynamicInstruction) indyBefore++;
        for (var mm : ClassFile.of().parse(out).methods()) if (mm.code().isPresent())
            for (var e : mm.code().get().elementList()) {
                if (e instanceof InvokeDynamicInstruction) indyAfter++;
                if (e instanceof InvokeInstruction i) {
                    if (i.name().equalsString("find") && i.owner().asInternalName().equals("pzbutter/NatureFind")) find++;
                    if (i.name().equalsString("stream") || i.name().equalsString("findFirst") || i.name().equalsString("orElse")) stream++;
                }
            }
        assert find == 1 && stream == 0 : find + "/" + stream;
        assert indyAfter == indyBefore - 1 : indyBefore + " -> " + indyAfter;   // only the filter lambda went
        assert ClassFile.of().verify(out).isEmpty() : ClassFile.of().verify(out);
        assert NatureFind.rewrite(out, ClassLoader.getSystemClassLoader()) == null;
        System.out.println("NatureFindTest ok");
    }
}
