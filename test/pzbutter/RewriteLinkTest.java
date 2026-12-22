package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;

/**
 * Every call a rewrite adds to a pzbutter class resolves to an existing, public member of a public class. The verifier does not check this:
 * a wrong name, signature or visibility only throws when the game reaches the call (basementsFast, and the BootFast split, C-442).
 */
public final class RewriteLinkTest {
    private RewriteLinkTest() {}

    static void run() throws Exception {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        var bad = new java.util.TreeSet<String>();
        int calls = 0;
        for (Rewrites.R r : Rewrites.ALL) {
            byte[] made;
            try (var in = l.getResourceAsStream(r.cls() + ".class")) { made = in == null ? null : r.fn().apply(in.readAllBytes(), l); }
            if (made == null) continue;
            for (var mm : ClassFile.of().parse(made).methods()) if (mm.code().isPresent()) for (var e : mm.code().get().elementList())
                if (e instanceof InvokeInstruction i && i.owner().asInternalName().startsWith("pzbutter/")) {
                    calls++;
                    try {
                        Class<?> c = Class.forName(i.owner().asInternalName().replace('/', '.'), false, l);
                        var t = java.lang.invoke.MethodType.fromMethodDescriptorString(i.type().stringValue(), l);
                        var m = i.name().equalsString("<init>") ? c.getConstructor(t.parameterArray()) : c.getMethod(i.name().stringValue(), t.parameterArray());
                        boolean sameReturn = !(m instanceof java.lang.reflect.Method x) || x.getReturnType() == t.returnType();
                        if (!java.lang.reflect.Modifier.isPublic(c.getModifiers()) || !sameReturn) bad.add("not reachable: " + r.key() + " " + i.owner().asInternalName() + "." + i.name().stringValue());
                    } catch (ReflectiveOperationException x) { bad.add("missing: " + r.key() + " " + i.owner().asInternalName() + "." + i.name().stringValue() + i.type().stringValue()); }
                }
        }
        assert calls > 1000 : "rewrites did not run: " + calls;
        assert bad.isEmpty() : String.join("\n", bad);
        System.out.println("[RewriteLinkTest] ok, " + calls + " calls");
    }
}
