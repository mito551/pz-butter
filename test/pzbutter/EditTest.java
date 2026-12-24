package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.Opcode;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.function.Supplier;

/** Edit: the edits are made, and every unexpected shape changes nothing and names itself. */
public final class EditTest {
    private EditTest() {}

    public static class Target {
        int field;
        static int twice(int x) { return 2 * x; }
        public int update(int x) { field = x; return twice(x) + twice(x + 1) + 7; }
        public int other(int x) { return twice(x); }
    }

    public static final class Hooks {
        static int started;
        public static void start() { started++; }
        public static int thrice(int x) { return 3 * x; }
    }

    private static final String CLS = "pzbutter/EditTest$Target", UPDATE = "update(I)I";
    private static final ClassDesc HOOKS = ClassDesc.of("pzbutter.EditTest$Hooks");
    private static final MethodTypeDesc INT = MethodTypeDesc.ofDescriptor("(I)I");
    private static final Edit.Spot TWICE = Edit.call(CLS, "twice", "(I)I");
    private static final Edit.Put THRICE = (cb, _, _) -> cb.invokestatic(HOOKS, "thrice", INT);

    static void run() throws Exception {
        byte[] stock = EditTest.class.getResourceAsStream("EditTest$Target.class").readAllBytes();
        ClassLoader l = EditTest.class.getClassLoader();
        assert update(stock) == 20 + 22 + 7;
        assert update(Edit.in(stock, l, CLS, UPDATE, Edit.at(2, TWICE, THRICE))) == 30 + 33 + 7 : "both calls";
        assert update(Edit.in(stock, l, CLS, UPDATE, Edit.at(2, TWICE, (cb, e, n) -> { if (n == 1) cb.invokestatic(HOOKS, "thrice", INT); else cb.with(e); }))) == 20 + 33 + 7 : "only the second";
        assert update(Edit.in(stock, l, CLS, "other", Edit.at(1, TWICE, THRICE))) == 49 : "another method stays stock";
        Hooks.started = 0;
        byte[] more = Edit.in(stock, l, CLS, UPDATE, Edit.start(cb -> cb.invokestatic(HOOKS, "start", MethodTypeDesc.ofDescriptor("()V"))),
            Edit.at(Edit.atLeast(1), TWICE, THRICE), Edit.at(1, Edit.constant(7), (cb, _, _) -> cb.bipush(8)), Edit.at(1, Edit.field(Opcode.PUTFIELD, null, "field"), (cb, e, _) -> cb.with(e).nop()));
        assert update(more) == 30 + 33 + 8 && Hooks.started == 1 : "several edits in one pass";
        byte[] chain = Edit.in(Edit.in(stock, l, CLS, UPDATE, Edit.at(2, TWICE, THRICE)), l, CLS, "other", Edit.at(1, TWICE, THRICE));
        assert update(chain) == 70 : "two methods";

        refused("expected 1 call of " + CLS + ".twice in " + UPDATE + ", found 2", () -> Edit.in(stock, l, CLS, UPDATE, Edit.at(1, TWICE, THRICE)));
        refused("expected at least 3 call of", () -> Edit.in(stock, l, CLS, UPDATE, Edit.at(Edit.atLeast(3), TWICE, THRICE)));
        refused("found 0", () -> Edit.in(stock, l, CLS, UPDATE, Edit.at(2, TWICE, THRICE), Edit.at(1, Edit.constant(7.0), THRICE)));   // the second edit's count also stops the first
        refused("found 3", () -> Edit.in(stock, l, null, null, Edit.at(1, TWICE, THRICE)));
        refused("wrong class: expected p/Other, got " + CLS, () -> Edit.in(stock, l, "p/Other", UPDATE, Edit.at(2, TWICE, THRICE)));
        refused("no method update(J)J", () -> Edit.in(stock, l, CLS, "update(J)J", Edit.start(_ -> {})));
        refused("boom", () -> Edit.in(stock, l, CLS, UPDATE, Edit.at(2, TWICE, (_, _, _) -> { throw new IllegalStateException("boom"); })));
        refused("found 0", () -> Edit.in(Edit.in(stock, l, CLS, UPDATE, Edit.at(1, Edit.constant(9), THRICE)), l, CLS, "other", Edit.at(1, TWICE, THRICE)));   // the first reason of a chain stays
        System.out.println("[EditTest] ok");
    }

    private static int update(byte[] cls) throws Exception {
        assert cls != null : Miss.take("no reason given");
        assert ClassFile.of().verify(cls).isEmpty() : ClassFile.of().verify(cls);
        Class<?> c = new ClassLoader(EditTest.class.getClassLoader()) { Class<?> define() { return defineClass(null, cls, 0, cls.length); } }.define();
        return (int) c.getMethod("update", int.class).invoke(c.getConstructor().newInstance(), 10);
    }

    /** The rewrite leaves its class stock and its reason contains {@code says}. */
    static void refused(String says, Supplier<byte[]> rewrite) {
        Miss.take(null);
        assert rewrite.get() == null : "not refused: " + says;
        String why = Miss.take("no reason given");
        assert why.contains(says) : why;
    }
}
