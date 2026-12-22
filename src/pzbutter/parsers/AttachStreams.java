package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * worldGenAttachFast (audit B-10, attachments half): AttachmentsHandler.attach builds three stream pipelines per generated
 * square (distinct floor materials around it, the non-null ones, and the three beside each corner). Each becomes one loop
 * into a list with the same elements in the same order.
 */
public final class AttachStreams {
    private AttachStreams() {}

    static final String CLS = "zombie/iso/worldgen/attachments/AttachmentsHandler";
    private static final java.util.concurrent.atomic.LongAdder WORK = Work.counter("worldGenAttachFast");

    /** Same elements as c.stream().distinct().toList(). Public: the rewritten class calls it. */
    public static List<Object> distinct(Collection<?> c) {
        WORK.increment();
        List<Object> out = new ArrayList<>(c.size());
        for (Object o : c) if (!out.contains(o)) out.add(o);
        return out;
    }

    /** Same elements as c.stream().distinct().filter(Objects::nonNull).toList(). */
    public static List<Object> distinctNonNull(Collection<?> c) {
        List<Object> out = distinct(c);
        out.remove(null);
        return out;
    }

    private static boolean call(CodeElement e, String owner, String name) {
        return e instanceof InvokeInstruction i && i.owner().asInternalName().equals(owner) && i.name().equalsString(name);
    }

    private static boolean isStream(CodeElement e) { return call(e, "java/util/Collection", "stream"); }
    private static boolean isOf(CodeElement e) {
        return call(e, "java/util/stream/Stream", "of") && ((InvokeInstruction) e).type().equalsString("([Ljava/lang/Object;)Ljava/util/stream/Stream;");
    }
    private static boolean isDistinct(CodeElement e) { return call(e, "java/util/stream/Stream", "distinct"); }
    private static boolean isFilter(CodeElement e) { return call(e, "java/util/stream/Stream", "filter"); }
    private static boolean isToList(CodeElement e) { return call(e, "java/util/stream/Stream", "toList"); }
    private static boolean isPredicate(CodeElement e) {
        return e instanceof InvokeDynamicInstruction d && d.typeSymbol().returnType().descriptorString().equals("Ljava/util/function/Predicate;");
    }

    /** Null unless the class has exactly the chains described above (changed game, or already rewritten). */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, CLS);
        if (m == null || Rewrites.count(m, AttachStreams::isStream) != 2 || Rewrites.count(m, AttachStreams::isOf) != 1
            || Rewrites.count(m, AttachStreams::isDistinct) != 3 || Rewrites.count(m, AttachStreams::isFilter) != 1
            || Rewrites.count(m, AttachStreams::isPredicate) != 1 || Rewrites.count(m, AttachStreams::isToList) != 3) return pzbutter.Miss.because("AttachStreams.rewrite: || Rewrites.count(m, AttachStreams::isPredicate) != 1 || Rewrites.count(m, AttachStreams::");
        ClassDesc me = ClassDesc.of("pzbutter.AttachStreams"), list = ClassDesc.of("java.util.List");
        MethodTypeDesc one = MethodTypeDesc.of(list, ClassDesc.of("java.util.Collection"));
        MethodTypeDesc asList = MethodTypeDesc.of(list, ClassDesc.of("java.lang.Object").arrayType());
        return Rewrites.apply(m, loader, null, new CodeTransform() {
            boolean nonNull;
            @Override public void atStart(java.lang.classfile.CodeBuilder cb) { nonNull = false; }
            @Override public void accept(java.lang.classfile.CodeBuilder cb, CodeElement e) {
                if (isStream(e) || isDistinct(e) || isPredicate(e)) return;   // the collection stays on the stack
                if (isFilter(e)) { nonNull = true; return; }
                if (isOf(e)) { cb.invokestatic(ClassDesc.of("java.util.Arrays"), "asList", asList); return; }
                if (isToList(e)) { cb.invokestatic(me, nonNull ? "distinctNonNull" : "distinct", one); nonNull = false; return; }
                cb.with(e);
            }
        });
    }
}
