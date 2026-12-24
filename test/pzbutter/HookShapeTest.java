package pzbutter;

import java.lang.classfile.Annotation;
import java.lang.classfile.AnnotationElement;
import java.lang.classfile.AnnotationValue;
import java.lang.classfile.Attribute;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.Label;
import java.lang.classfile.MethodModel;
import java.lang.classfile.attribute.RuntimeVisibleAnnotationsAttribute;
import java.lang.classfile.instruction.ExceptionCatch;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.LabelTarget;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

/**
 * The hook shape lint (Plan 23 A3): an advice method of a holder may let nothing reach the game. It passes when its own
 * exception table covers every invoke with a Throwable (or catch-all) handler, or when each invoke outside a handler is an
 * invokestatic to a pzbutter method that passes the same rule (transitively; a cycle fails), or when it is an OnExit that sets suppress.
 */
final class HookShapeTest {
    private HookShapeTest() {}

    static final String ON_ENTER = "Lme/zed_0xff/zombie_buddy/Patch$OnEnter;";
    static final String ON_EXIT = "Lme/zed_0xff/zombie_buddy/Patch$OnExit;";

    /** Advice methods that cannot take a try, with the reason in a comment. Empty on purpose. */
    static final Set<String> KNOWN = Set.of();

    static void run() throws Exception {
        selfChecks();
        hookShapes();
        everyHolderDeclaresThread();
        threadDeclarationsHold();
        writableResultsAreWritten();
    }

    /**
     * An advice that takes the game's result as writable writes it. lightVisionOnce skipped the game's method on a known answer and never handed the answer
     * on, so the caller got null (2026-11-10 to 2026-12-24).
     */
    static void writableResultsAreWritten() throws Exception {
        List<String> bad = new ArrayList<>();
        for (Class<?> outer : ModCompat.OUTERS)
            for (Class<?> c : outer.getDeclaredClasses())
                if (c.isAnnotationPresent(me.zed_0xff.zombie_buddy.Patch.class)) bad.addAll(unwritten(c));
        if (!bad.isEmpty()) throw new AssertionError("a writable result that is never written: " + bad);
        assert unwritten(Forgets.class).size() == 1 && unwritten(Hands.class).isEmpty() : "the rule itself";
    }

    static final class Forgets { public static void exit(@me.zed_0xff.zombie_buddy.Patch.Return(readOnly = false) Object ret, Object v) { if (v != null) return; } }
    static final class Hands { public static void exit(long wide, @me.zed_0xff.zombie_buddy.Patch.Return(readOnly = false) Object ret, Object v) { if (v != null) ret = v; } }

    private static List<String> unwritten(Class<?> holder) {
        List<String> out = new ArrayList<>();
        for (java.lang.reflect.Method m : holder.getDeclaredMethods()) {
            int slot = 0;
            for (java.lang.reflect.Parameter p : m.getParameters()) {
                var r = p.getAnnotation(me.zed_0xff.zombie_buddy.Patch.Return.class);
                int at = slot;
                slot += p.getType() == long.class || p.getType() == double.class ? 2 : 1;
                if (r == null || r.readOnly()) continue;
                String desc = java.lang.invoke.MethodType.methodType(m.getReturnType(), m.getParameterTypes()).descriptorString();
                boolean written = ClassFile.of().parse(bytesOf(holder.getName().replace('.', '/'))).methods().stream()
                    .filter(x -> x.methodName().equalsString(m.getName()) && x.methodType().equalsString(desc))
                    .flatMap(x -> x.code().orElseThrow().elementStream())
                    .anyMatch(e -> e instanceof java.lang.classfile.instruction.StoreInstruction st && st.slot() == at
                        || e instanceof java.lang.classfile.instruction.IncrementInstruction inc && inc.slot() == at);
                if (!written) out.add(holder.getName() + "." + m.getName());
            }
        }
        return out;
    }

    static void everyHolderDeclaresThread() {
        for (Class<?> outer : ModCompat.OUTERS)
            for (Class<?> c : outer.getDeclaredClasses())
                if (c.isAnnotationPresent(me.zed_0xff.zombie_buddy.Patch.class) && Threads.of(c) == null)
                    throw new AssertionError(outer.getSimpleName() + "." + c.getSimpleName() + " declares no thread (@On)");
    }

    /** A holder declared MAIN or RENDER reaches a Threads call of its kind (a check or an assert). */
    static void threadDeclarationsHold() {
        List<String> bad = new ArrayList<>();
        for (Class<?> outer : ModCompat.OUTERS)
            for (Class<?> c : outer.getDeclaredClasses()) {
                if (!c.isAnnotationPresent(me.zed_0xff.zombie_buddy.Patch.class)) continue;
                Threads.Kind k = Threads.of(c);
                if (k == null || k == Threads.Kind.ANY) continue;
                Set<String> calls = threadCalls(bytesOf(c.getName().replace('.', '/')), HookShapeTest::bytesOf);
                boolean ok = k == Threads.Kind.MAIN ? calls.contains("main") || calls.contains("assertMain") : calls.contains("render") || calls.contains("assertRender");
                if (!ok) bad.add(outer.getSimpleName() + "." + c.getSimpleName() + " is " + k + " but reaches " + calls);
            }
        if (!bad.isEmpty()) throw new AssertionError("thread declarations without a check:\n" + String.join("\n", bad));
    }

    static void hookShapes() throws Exception {
        TreeSet<String> got = new TreeSet<>(unguarded());
        if (!got.equals(new TreeSet<>(KNOWN))) {
            TreeSet<String> extra = new TreeSet<>(got);
            extra.removeAll(KNOWN);
            throw new AssertionError("unguarded advice (" + extra.size() + "):\n" + String.join("\n", extra));
        }
    }

    /** Outer.Holder.method of every advice that can let a Throwable reach the game. */
    static List<String> unguarded() throws Exception {
        List<String> out = new ArrayList<>();
        Function<String, byte[]> loader = HookShapeTest::bytesOf;
        for (Class<?> outer : ModCompat.OUTERS)
            for (Class<?> c : outer.getDeclaredClasses())
                if (c.isAnnotationPresent(me.zed_0xff.zombie_buddy.Patch.class))
                    for (String m : unguardedMethods(bytesOf(c.getName().replace('.', '/')), loader))
                        out.add(outer.getSimpleName() + "." + c.getSimpleName() + "." + m);
        return out;
    }

    static byte[] bytesOf(String internalName) {
        try (java.io.InputStream in = HookShapeTest.class.getClassLoader().getResourceAsStream(internalName + ".class")) {
            return in == null ? null : in.readAllBytes();
        } catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
    }

    /** Names of the advice methods of one class file that fail the rule; callees are read through loader. */
    static List<String> unguardedMethods(byte[] holder, Function<String, byte[]> loader) {
        ClassModel cm = ClassFile.of().parse(holder);
        Map<String, Boolean> memo = new HashMap<>();
        List<String> out = new ArrayList<>();
        for (MethodModel mm : cm.methods()) {
            Annotation advice = adviceAnnotation(mm);
            if (advice == null) continue;
            if (advice.className().stringValue().equals(ON_EXIT) && sets(advice, "suppress")) continue;
            if (!passes(mm, cm.thisClass().asInternalName(), loader, memo)) out.add(mm.methodName().stringValue());
        }
        return out;
    }

    private static Annotation adviceAnnotation(MethodModel mm) {
        for (Attribute<?> a : mm.attributes())
            if (a instanceof RuntimeVisibleAnnotationsAttribute rva)
                for (Annotation an : rva.annotations()) {
                    String n = an.className().stringValue();
                    if (n.equals(ON_ENTER) || n.equals(ON_EXIT)) return an;
                }
        return null;
    }

    private static boolean sets(Annotation an, String element) {
        for (AnnotationElement e : an.elements())
            if (e.name().stringValue().equals(element) && e.value() instanceof AnnotationValue.OfClass c)
                return c.className().stringValue().equals("Ljava/lang/Throwable;");
        return false;
    }

    /** Every invoke outside a Throwable handler is an invokestatic to a pzbutter method that is fully covered. */
    private static boolean passes(MethodModel mm, String self, Function<String, byte[]> loader, Map<String, Boolean> memo) {
        CodeModel code = mm.code().orElse(null);
        if (code == null) return true;
        for (Open o : openInvokes(code))
            if (!(o.invoke.opcode() == java.lang.classfile.Opcode.INVOKESTATIC && fullyCovered(o.invoke, self, loader, memo))) {
                return false;
            }
        return true;
    }

    private static boolean fullyCovered(InvokeInstruction inv, String self, Function<String, byte[]> loader, Map<String, Boolean> memo) {
        String owner = inv.owner().asInternalName();
        if (!owner.startsWith("pzbutter/")) return false;
        String key = owner + "." + inv.name().stringValue() + inv.type().stringValue();
        Boolean known = memo.get(key);
        if (known != null) return known;
        memo.put(key, false);   // recursion: not covered until proven
        byte[] b = owner.equals(self) ? null : loader.apply(owner);
        if (b == null && owner.equals(self)) b = loader.apply(owner);
        boolean ok = false;
        if (b != null) {
            for (MethodModel m : ClassFile.of().parse(b).methods())
                if (m.methodName().equals(inv.name()) && m.methodType().equals(inv.type())) {
                    ok = m.code().isPresent() && passes(m, owner, loader, memo);
                    break;
                }
        }
        memo.put(key, ok);
        return ok;
    }

    /** The calls Plan 23 makes total: Guard and Log swallow their own failures, Threads.main/render are a reference compare. */
    private static boolean neverThrows(InvokeInstruction inv) {
        String o = inv.owner().asInternalName(), n = inv.name().stringValue();
        if (o.equals("java/lang/System") && (n.equals("nanoTime") || n.equals("currentTimeMillis"))) return true;
        if (o.matches("java/lang/(Boolean|Byte|Short|Integer|Long|Float|Double|Character)") && (n.endsWith("Value") || n.equals("valueOf") && !inv.type().stringValue().startsWith("(Ljava/lang/String"))) return true;   // boxing
        if (o.equals("java/lang/Thread") && n.equals("currentThread")) return true;
        if (o.startsWith("java/nio/") && n.equals("remaining")) return true;   // a counting advice reads the buffer it was handed
        if (o.equals("java/lang/ThreadLocal") && (n.equals("get") || n.equals("set") || n.equals("remove"))) return true;
        if (o.equals("java/lang/String") && (n.equals("valueOf") || n.equals("contains")) || o.equals("java/lang/Throwable") && n.equals("getMessage")) return true;   // total on the values the shims pass
        return o.equals("pzbutter/Guard") || o.equals("pzbutter/AddonGate") && (n.equals("fail") || n.equals("off")) || o.equals("pzbutter/Log") || o.equals("pzbutter/Threads") && (n.equals("main") || n.equals("render"));
    }

    private record Open(InvokeInstruction invoke) {}

    /** The invoke instructions of a code body that no Throwable (or catch-all) handler covers. */
    private static List<Open> openInvokes(CodeModel code) {
        List<CodeElement> els = code.elementList();
        Map<Label, Integer> at = new HashMap<>();
        for (int i = 0; i < els.size(); i++) if (els.get(i) instanceof LabelTarget lt) at.put(lt.label(), i);
        List<int[]> ranges = new ArrayList<>();
        for (CodeElement e : els)
            if (e instanceof ExceptionCatch ec && (ec.catchType().isEmpty() || ec.catchType().get().asInternalName().equals("java/lang/Throwable")))
                ranges.add(new int[] {at.get(ec.tryStart()), at.get(ec.tryEnd())});
        List<Open> out = new ArrayList<>();
        for (int i = 0; i < els.size(); i++) {
            if (!(els.get(i) instanceof InvokeInstruction inv)) continue;
            if (neverThrows(inv)) continue;
            boolean covered = false;
            for (int[] r : ranges) if (i >= r[0] && i < r[1]) { covered = true; break; }
            if (!covered) out.add(new Open(inv));
        }
        return out;
    }

    /** The Threads.main/render/assertMain/assertRender calls an advice reaches: its own body and pzbutter static callees, any depth. */
    static java.util.Set<String> threadCalls(byte[] holder, Function<String, byte[]> loader) {
        java.util.Set<String> out = new TreeSet<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        ClassModel cm = ClassFile.of().parse(holder);
        for (MethodModel mm : cm.methods()) if (adviceAnnotation(mm) != null) collectThreads(mm, loader, seen, out);
        return out;
    }

    private static void collectThreads(MethodModel mm, Function<String, byte[]> loader, java.util.Set<String> seen, java.util.Set<String> out) {
        CodeModel code = mm.code().orElse(null);
        if (code == null) return;
        for (CodeElement e : code.elementList()) {
            if (!(e instanceof InvokeInstruction inv)) continue;
            String owner = inv.owner().asInternalName(), name = inv.name().stringValue();
            if (owner.equals("pzbutter/Threads") && (name.equals("main") || name.equals("render") || name.equals("assertMain") || name.equals("assertRender"))) out.add(name);
            if (inv.opcode() != java.lang.classfile.Opcode.INVOKESTATIC || !owner.startsWith("pzbutter/")) continue;
            String key = owner + "." + name + inv.type().stringValue();
            if (!seen.add(key)) continue;
            byte[] b = loader.apply(owner);
            if (b == null) continue;
            for (MethodModel m : ClassFile.of().parse(b).methods())
                if (m.methodName().equals(inv.name()) && m.methodType().equals(inv.type())) collectThreads(m, loader, seen, out);
        }
    }

    // ---- self-checks on synthetic classes ----

    private static final ClassDesc HELPER = ClassDesc.of("pzbutter.SynHelper");
    private static final MethodTypeDesc VOID = MethodTypeDesc.of(java.lang.constant.ConstantDescs.CD_void);

    private static byte[] holder(boolean wrapped) {
        return ClassFile.of().build(ClassDesc.of("pzbutter.SynHolder"), cb -> cb.withMethod("enter", VOID, ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, mb -> {
            mb.with(RuntimeVisibleAnnotationsAttribute.of(Annotation.of(ClassDesc.ofDescriptor(ON_ENTER))));
            mb.withCode(c -> {
                if (wrapped) c.trying(t -> t.invokestatic(HELPER, "work", VOID), h -> h.catching(ClassDesc.of("java.lang.Throwable"), cc -> cc.pop()));
                else c.invokestatic(HELPER, "work", VOID);
                c.return_();
            });
        }));
    }

    private static byte[] helper(boolean covered) {
        return ClassFile.of().build(HELPER, cb -> cb.withMethod("work", VOID, ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, mb -> mb.withCode(c -> {
            if (covered) c.trying(t -> t.invokestatic(ClassDesc.of("pzbutter.Other"), "x", VOID), h -> h.catching(ClassDesc.of("java.lang.Throwable"), cc -> cc.pop()));
            else c.invokestatic(ClassDesc.of("pzbutter.Other"), "x", VOID);
            c.return_();
        })));
    }

    static void selfChecks() {
        Function<String, byte[]> unguardedCallee = n -> n.equals("pzbutter/SynHelper") ? helper(false) : null;
        Function<String, byte[]> guardedCallee = n -> n.equals("pzbutter/SynHelper") ? helper(true) : null;
        if (!unguardedMethods(holder(false), unguardedCallee).equals(List.of("enter"))) throw new AssertionError("an unguarded callee must be reported");
        if (!unguardedMethods(holder(false), guardedCallee).isEmpty()) throw new AssertionError("a callee that wraps its calls in catch Throwable passes");
        if (!unguardedMethods(holder(true), unguardedCallee).isEmpty()) throw new AssertionError("an advice with its own handler passes");
    }
}
