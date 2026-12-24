package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * One counted edit of a Premain Rewrite: find a known number of spots in a class, write something there. A wrong class, a missing
 * method, a wrong count or an error leaves the class stock: {@link #in} returns null and {@link Miss} has the reason.
 * <pre>
 * Edit.in(bytes, loader, CLS, "validate", Edit.at(1, Edit.call(null, "hasSafehouse", null), (cb, e, n) -> cb.aload(2).invokestatic(SELF, "find", T)));
 * </pre>
 * Several edits share one pass, each with its own count. A rewrite that must remember what it saw earlier in the method (skip a
 * span, wait for a second instruction) writes its own CodeTransform.
 */
public record Edit(int want, Spot spot, Put put) {
    /** What to look for: {@code what} names it in a reason. */
    public record Spot(String what, Predicate<CodeElement> test) {}

    /** Writes the bytecode for one spot. {@code e} is the instruction found: {@code cb.with(e)} keeps it. {@code n}: how many of this edit's spots came before it in the method. */
    public interface Put { void put(CodeBuilder cb, CodeElement e, int n); }

    /** {@code want} spots exactly, or {@link #atLeast}. */
    public static Edit at(int want, Spot spot, Put put) { return new Edit(want, spot, put); }

    /** Code before the method's first instruction. */
    public static Edit start(Consumer<CodeBuilder> put) { return new Edit(0, null, (cb, _, _) -> put.accept(cb)); }

    public static int atLeast(int n) { return -n; }

    /** A call; a null owner (with slashes) or descriptor matches any. */
    public static Spot call(String owner, String name, String desc) {
        return new Spot("call of " + (owner == null ? "" : owner + ".") + name, e -> e instanceof InvokeInstruction i && i.name().equalsString(name)
            && (owner == null || i.owner().asInternalName().equals(owner)) && (desc == null || i.type().equalsString(desc)));
    }

    /** A field access; a null owner matches any. */
    public static Spot field(Opcode op, String owner, String name) {
        return new Spot(op + " of " + name, e -> e instanceof FieldInstruction f && f.opcode() == op && f.name().equalsString(name)
            && (owner == null || f.owner().asInternalName().equals(owner)));
    }

    /** A loaded constant, compared with equals: 1 is an int, 1.0 a double. */
    public static Spot constant(Object value) {
        return new Spot("constant " + value, e -> e instanceof ConstantInstruction c && value.equals(c.constantValue()));
    }

    /**
     * The class with the edits made, or null (stock). {@code cls}: internal name, null for any. {@code method}: "name", "name(desc)ret" or
     * null for every method. Null bytes stay null, so edits of several methods chain and all apply or none does.
     */
    public static byte[] in(byte[] bytes, ClassLoader loader, String cls, String method, Edit... edits) {
        if (bytes == null) return null;
        try {
            ClassModel m = ClassFile.of().parse(bytes);
            String is = m.thisClass().asInternalName();
            if (cls != null && !is.equals(cls)) return Miss.because("wrong class: expected " + cls + ", got " + is);
            Predicate<MethodModel> which = method == null ? _ -> true : method.indexOf('(') < 0 ? x -> x.methodName().equalsString(method)
                : x -> method.equals(x.methodName().stringValue() + x.methodType().stringValue());
            List<CodeModel> bodies = m.methods().stream().filter(which).flatMap(x -> x.code().stream()).toList();
            if (bodies.isEmpty()) return Miss.because("no method " + method + " in " + is);
            for (Edit d : edits) {
                if (d.spot == null) continue;
                int found = 0;
                for (CodeModel b : bodies) for (CodeElement e : b) if (d.spot.test.test(e)) found++;
                if (d.want < 0 ? found < -d.want : found != d.want) return Miss.because("expected " + (d.want < 0 ? "at least " + -d.want : d.want) + " "
                    + d.spot.what + " in " + (method == null ? is : method) + ", found " + found);
            }
            return Rewrites.apply(m, loader, which, CodeTransform.ofStateful(() -> pass(edits)));   // a fresh pass per method, also when a body is built twice
        } catch (Throwable t) {
            return Miss.because(cls + "." + method + ": " + t);
        }
    }

    private static CodeTransform pass(Edit[] edits) {
        int[] n = new int[edits.length];
        return new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) { for (Edit d : edits) if (d.spot == null) d.put.put(cb, null, 0); }

            @Override public void accept(CodeBuilder cb, CodeElement e) {
                for (int i = 0; i < edits.length; i++)
                    if (edits[i].spot != null && edits[i].spot.test.test(e)) { edits[i].put.put(cb, e, n[i]++); return; }
                cb.with(e);
            }
        };
    }
}
