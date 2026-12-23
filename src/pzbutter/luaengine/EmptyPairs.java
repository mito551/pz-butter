package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Label;
import java.lang.classfile.MethodModel;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.Map;
import se.krka.kahlua.vm.KahluaTableIterator;
import se.krka.kahlua.vm.LuaCallFrame;

/** luaPairsEmpty: {@code pairs} makes an iterator object even for an empty table, and that one always answers "end". One shared object does the same; like the game's, it stays at the end when the table is filled later. */
@On(Threads.Kind.ANY)
public final class EmptyPairs {
    private EmptyPairs() {}

    public static final Guard guard = new Guard("luaPairsEmpty");

    @Guarded("guard")
    static void init() { guard.arm(); }

    static final String CLS = "se/krka/kahlua/j2se/KahluaTableImpl";

    private static final KahluaTableIterator EMPTY = new KahluaTableIterator() {
        @Override public boolean advance() { return false; }
        @Override public Object getKey() { return null; }
        @Override public Object getValue() { return null; }
        @Override public int call(LuaCallFrame frame, int n) { return 0; }
    };

    /** The shared iterator for an empty table, else null. Public: the rewritten class calls it. */
    public static KahluaTableIterator of(Map<?, ?> delegate) { return guard.on && delegate.isEmpty() ? EMPTY : null; }

    /** iterator(): asks {@link #of} first and returns its answer unless that is null. */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(classFile, CLS);
        if (m == null) return Miss.because("EmptyPairs.rewrite: not KahluaTableImpl");
        java.util.function.Predicate<MethodModel> which = x -> x.methodName().equalsString("iterator") && x.methodType().equalsString("()Lse/krka/kahlua/vm/KahluaTableIterator;") && x.code().isPresent();
        long n = m.methods().stream().filter(which).count();
        if (n != 1) return Miss.because("EmptyPairs.rewrite: expected one iterator(), found " + n);
        return Rewrites.apply(m, loader, which, new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) {
                Label stock = cb.newLabel();
                cb.aload(0).getfield(ClassDesc.of("se.krka.kahlua.j2se.KahluaTableImpl"), "delegate", ClassDesc.of("java.util.Map"))
                  .invokestatic(ClassDesc.of("pzbutter.EmptyPairs"), "of", MethodTypeDesc.ofDescriptor("(Ljava/util/Map;)Lse/krka/kahlua/vm/KahluaTableIterator;"))
                  .dup().ifnull(stock).areturn().labelBinding(stock).pop();
            }
            @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
        });
    }
}
