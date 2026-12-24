package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Instruction;
import java.lang.classfile.Opcode;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/** Rewrites by an instruction's place in its method, for what a counted {@link Edit} cannot say: replace a span, guard one, move one. */
final class VpSteps {
    private VpSteps() {}

    /** Asked before each instruction; false drops it. Labels stay where they are. */
    interface Step { boolean keep(CodeBuilder cb, int n); }

    private static boolean is(java.lang.classfile.MethodModel m, String method) {
        return method.indexOf('(') < 0 ? m.methodName().equalsString(method) : method.equals(m.methodName().stringValue() + m.methodType().stringValue());
    }

    /** The instructions of the one method with this name, or "name(desc)ret"; empty when there is none or more than one. */
    static List<Instruction> code(ClassModel m, String method) {
        List<Instruction> r = null;
        for (var mm : m.methods()) if (is(mm, method) && mm.code().isPresent()) {
            if (r != null) return List.of();
            r = new ArrayList<>();
            for (var e : mm.code().get().elementList()) if (e instanceof Instruction i) r.add(i);
        }
        return r == null ? List.of() : r;
    }

    /** The first place at or after {@code from} where these opcodes follow each other, or -1. */
    static int find(List<Instruction> code, int from, Opcode... ops) {
        for (int i = Math.max(from, 0); i + ops.length <= code.size(); i++) {
            int k = 0;
            while (k < ops.length && code.get(i + k).opcode() == ops[k]) k++;
            if (k == ops.length) return i;
        }
        return -1;
    }

    /** The first place at or after {@code from} of an instruction the spot matches, or -1. */
    static int find(List<Instruction> code, int from, Edit.Spot spot) {
        for (int i = Math.max(from, 0); i < code.size(); i++) if (spot.test().test(code.get(i))) return i;
        return -1;
    }

    /** {@code steps}: a fresh one per pass, since a body may be built twice. */
    static byte[] apply(ClassModel m, ClassLoader loader, String method, Supplier<Step> steps) {
        return Rewrites.apply(m, loader, x -> is(x, method), CodeTransform.ofStateful(() -> new CodeTransform() {
            final Step step = steps.get();
            int n;
            @Override public void accept(CodeBuilder cb, CodeElement e) { if (!(e instanceof Instruction) || step.keep(cb, n++)) cb.with(e); }
        }));
    }
}
