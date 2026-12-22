package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;

/** Rewrites.swap (C-441): the call goes to the hook, and every unexpected shape names itself and changes nothing. */
public final class RewritesSwapTest {
    private RewritesSwapTest() {}

    public static final class Target {
        static int twice(int x) { return 2 * x; }
        int plus(int x) { return x + 1; }
        int update(int x) { return twice(x) + plus(x); }
    }

    public static final class Hooks {
        public static int twice(int x) { return 3 * x; }
        public static int plus(Target self, int x) { return x + 10; }
    }

    static void run() throws Exception {
        String cls = "pzbutter/RewritesSwapTest$Target";
        byte[] stock = RewritesSwapTest.class.getResourceAsStream("RewritesSwapTest$Target.class").readAllBytes();
        ClassLoader l = RewritesSwapTest.class.getClassLoader();
        byte[] one = Rewrites.swap(cls, "update", cls + ".twice(I)I", 1, Hooks.class.getName(), "twice").apply(stock, l);
        assert calls(one, "twice") == 1 && owner(one, "twice").equals("pzbutter/RewritesSwapTest$Hooks") : "static call swapped";
        byte[] both = Rewrites.swap(cls, null, cls + ".plus(I)I", 1, Hooks.class.getName(), "plus").apply(one, l);
        assert calls(both, "plus") == 1 && owner(both, "plus").equals("pzbutter/RewritesSwapTest$Hooks") : "instance call swapped, receiver first";
        assert ClassFile.of().verify(both).isEmpty() : ClassFile.of().verify(both);

        mismatch(Rewrites.swap(cls, "update", cls + ".twice(I)I", 2, Hooks.class.getName(), "twice"), stock, l, "expected 2 call of " + cls + ".twice in update, found 1");
        mismatch(Rewrites.swap(cls, "update", cls + ".twice(I)I", 1, Hooks.class.getName(), "twice"), one, l, "found 0");   // already rewritten
        mismatch(Rewrites.swap("pzbutter/Other", null, cls + ".twice(I)I", 1, Hooks.class.getName(), "twice"), stock, l, "wrong class");
        System.out.println("[RewritesSwapTest] ok");
    }

    private static void mismatch(java.util.function.BiFunction<byte[], ClassLoader, byte[]> swap, byte[] in, ClassLoader l, String says) {
        assertMismatch(() -> swap.apply(in, l), says);
    }

    static void assertMismatch(Runnable rewrite, String says) {
        try { rewrite.run(); }
        catch (Rewrites.Mismatch e) { assert e.getMessage().contains(says) : e.getMessage(); return; }
        throw new AssertionError("no mismatch: " + says);
    }

    private static java.util.List<InvokeInstruction> invokes(byte[] bytes, String name) {
        var out = new java.util.ArrayList<InvokeInstruction>();
        for (var m : ClassFile.of().parse(bytes).methods()) if (m.methodName().equalsString("update"))
            for (var e : m.code().orElseThrow().elementList()) if (e instanceof InvokeInstruction i && i.name().equalsString(name)) out.add(i);
        return out;
    }

    private static int calls(byte[] b, String name) { return invokes(b, name).size(); }

    private static String owner(byte[] b, String name) { return invokes(b, name).get(0).owner().asInternalName(); }
}
