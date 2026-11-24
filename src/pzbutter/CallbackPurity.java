package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.MethodModel;
import java.lang.classfile.constantpool.MethodHandleEntry;
import java.lang.classfile.instruction.ArrayStoreInstruction;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.MonitorInstruction;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Phase K9: which of a character class's animation-variable callbacks are plain reads. The class's {@code registerVariableCallbacks}
 * registers each callback as {@code setVariable(key, lambda, descriptor)}; a key is <em>pure</em> when its lambda (and every lambda it
 * calls in the same class) only reads fields and calls getters, with no field or array write, no monitor, no read of a shared static
 * scratch vector and no call outside the plain getter shapes. A worker may read a pure key's slot; any other callback sends the zombie
 * back to the game thread ({@link ActionBatch#callback}). Run over the class bytes once; the answer is a set of keys.
 */
final class CallbackPurity {
    private CallbackPurity() {}

    /** Callee names that are getters or arithmetic by shape. */
    private static final String[] PURE_PREFIX = {"get", "is", "has", "can", "should", "was", "contains", "equals", "size", "length", "ordinal", "abs", "min", "max",
        "floor", "ceil", "sqrt", "valueOf", "booleanValue", "floatValue", "intValue", "compare", "isEmpty", "charAt", "startsWith", "endsWith", "indexOf"};

    /** key -> true when pure, over every {@code registerVariableCallbacks} supplier in the class. */
    static Map<String, Boolean> classify(byte[] classFile) {
        ClassModel m = ClassFile.of().parse(classFile);
        Map<String, MethodModel> byName = new HashMap<>();
        for (MethodModel mm : m.methods()) byName.put(mm.methodName().stringValue() + mm.methodType().stringValue(), mm);
        Map<String, Boolean> memo = new HashMap<>();
        Map<String, Boolean> out = new HashMap<>();
        for (MethodModel reg : m.methods()) {
            if (!reg.methodName().equalsString("registerVariableCallbacks") || reg.code().isEmpty()) continue;
            String key = null;
            for (CodeElement e : reg.code().get().elementList()) {
                if (e instanceof ConstantInstruction.LoadConstantInstruction c && c.constantValue() instanceof String s) key = s;
                else if (e instanceof InvokeDynamicInstruction i && i.name().equalsString("get") && key != null) {
                    String impl = null;
                    for (var arg : i.invokedynamic().bootstrap().arguments())
                        if (arg instanceof MethodHandleEntry h) { impl = h.reference().name().stringValue() + h.reference().type().stringValue(); break; }
                    if (impl != null) out.put(key, pure(m, byName, impl, memo, new HashSet<>()));
                }
            }
        }
        return out;
    }

    private static boolean pure(ClassModel m, Map<String, MethodModel> byName, String impl, Map<String, Boolean> memo, Set<String> stack) {
        Boolean known = memo.get(impl);
        if (known != null) return known;
        if (!stack.add(impl)) return true;   // a cycle adds nothing impure by itself
        MethodModel mm = byName.get(impl);
        boolean ok = mm != null && mm.code().isPresent();
        if (ok) {
            for (CodeElement e : mm.code().get().elementList()) {
                if (e instanceof FieldInstruction f) {
                    String op = f.opcode().name();
                    if (op.startsWith("PUT")) { ok = false; break; }
                    String t = f.typeSymbol().descriptorString();
                    if (op.equals("GETSTATIC") && (t.endsWith("Vector2;") || t.endsWith("Vector3;") || t.endsWith("Vector4;") || t.endsWith("Vector2f;") || t.endsWith("Vector3f;"))) { ok = false; break; }
                } else if (e instanceof ArrayStoreInstruction || e instanceof MonitorInstruction) { ok = false; break; }
                else if (e instanceof InvokeDynamicInstruction d) {
                    if (!d.name().equalsString("makeConcatWithConstants")) { ok = false; break; }
                } else if (e instanceof InvokeInstruction i) {
                    String name = i.name().stringValue();
                    String owner = i.owner().asInternalName();
                    if (owner.equals(m.thisClass().asInternalName()) && name.startsWith("lambda$")) {
                        if (!pure(m, byName, name + i.type().stringValue(), memo, stack)) { ok = false; break; }
                    } else if (name.equals("<init>") || name.equals("<clinit>")) {
                        ok = owner.startsWith("java/lang/") && !owner.equals("java/lang/Thread");   // boxing and string builders only
                        if (!ok) break;
                    } else {
                        boolean shape = false;
                        for (String p : PURE_PREFIX) if (name.startsWith(p)) { shape = true; break; }
                        if (!shape) { ok = false; break; }
                    }
                }
            }
        }
        stack.remove(impl);
        memo.put(impl, ok);
        return ok;
    }
}
