package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.attribute.ConstantValueAttribute;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;

/**
 * Rewrites a listed game class: each getstatic of a listed scratch field (outside {@code <clinit>}) becomes
 * {@code Scratch.get(k)} plus a checkcast, the list's `field` lines are added, and a marker int constant carries the list's
 * text hash. Loads no class and runs no game code; any failure leaves the class untouched.
 */
public final class WorkerTransform implements ClassFileTransformer {
    static final String MARKER = "pzbutter$w";
    private static final ClassDesc SCRATCH = ClassDesc.of("pzbutter.Scratch");
    private static final MethodTypeDesc GET = MethodTypeDesc.of(ConstantDescs.CD_Object, ConstantDescs.CD_int);

    private final WorkerList list;
    private final LogSink log;

    WorkerTransform(WorkerList list, LogSink log) {
        this.list = list;
        this.log = log;
    }

    @Override public byte[] transform(Module module, ClassLoader loader, String className, Class<?> redefining, ProtectionDomain pd, byte[] bytes) {
        try {
            if (redefining != null || className == null || !list.listed(className)) return null;
            return transform(bytes, list, loader);
        } catch (Throwable t) {
            try { if (log != null) synchronized (log) { log.begin(System.currentTimeMillis()).text("workerTransform " + className + " " + t).end(System.currentTimeMillis()); log.flushBuf(); } }
            catch (Throwable ignored) {}
            return null;
        }
    }

    static byte[] transform(byte[] classFile, WorkerList list) { return transform(classFile, list, null); }

    /** The transformed class, or null (untouched) when it is not listed, clashes with an added name, or the list is out of date. */
    static byte[] transform(byte[] classFile, WorkerList list, ClassLoader loader) {
        ClassFile cf0 = ClassFile.of();
        ClassModel m = cf0.parse(classFile);
        String self = m.thisClass().asInternalName();
        if (!list.listed(self)) return pzbutter.Miss.because("WorkerTransform.transform: !list.listed(self)");
        String binary = self.replace('/', '.');
        var added = list.fieldsOf(binary);
        for (var f : m.fields()) {
            if (f.fieldName().equalsString(MARKER) || added.stream().anyMatch(a -> f.fieldName().equalsString(a.name()))) return pzbutter.Miss.because("WorkerTransform.transform: f.fieldName().equalsString(MARKER) || added.stream().anyMatch(a -> f.fieldName().equalsStr");
        }
        boolean reads = false;
        for (MethodModel mm : m.methods()) {
            if (mm.methodName().equalsString("<clinit>")) continue;
            for (CodeModel code : mm.code().stream().toList())
                for (CodeElement e : code)
                    if (e instanceof FieldInstruction f && scratchK(f, list) >= 0) reads = true;
        }
        if (!reads && added.isEmpty()) return pzbutter.Miss.because("WorkerTransform.transform: !reads && added.isEmpty()");

        ClassLoader l = loader != null ? loader : ClassLoader.getSystemClassLoader();
        for (MethodModel mm : m.methods()) {
            if (mm.methodName().equalsString("<clinit>")) continue;
            for (CodeModel code : mm.code().stream().toList())
                for (CodeElement e : code)
                    if (e instanceof FieldInstruction f && scratchK(f, list) >= 0 && !typeAccessible(f.type().stringValue(), l))
                        return pzbutter.Miss.because("WorkerTransform.transform: unexpected shape");
        }

        ClassFile cf = FastTransform.classFile(l);
        ClassTransform bodies = ClassTransform.transformingMethodBodies(mm -> !mm.methodName().equalsString("<clinit>"), (b, e) -> {
            if (e instanceof FieldInstruction f && scratchK(f, list) >= 0) {
                b.loadConstant(scratchK(f, list)).invokestatic(SCRATCH, "get", GET).checkcast(ClassDesc.ofDescriptor(f.type().stringValue()));
            } else b.with(e);
        });
        ClassTransform extra = ClassTransform.endHandler(cb -> {
            for (var a : added) cb.withField(a.name(), ClassDesc.ofDescriptor(a.desc()), ClassFile.ACC_PUBLIC);
            cb.withField(MARKER, ConstantDescs.CD_int, fb -> fb
                .withFlags(ClassFile.ACC_STATIC | ClassFile.ACC_FINAL | ClassFile.ACC_SYNTHETIC)   // not public: the game offers every public static field to Lua and warns about this one on a parent and its child
                .with(ConstantValueAttribute.of(cb.constantPool().intEntry(list.textHash()))));
        });
        return cf.transformClass(m, bodies.andThen(extra));
    }

    /**
     * A read of one static field, in either form a later rewrite can meet: the stock {@code getstatic}, or the
     * {@code k; Scratch.get; checkcast} this transform leaves on a listed class (it runs first in the chain, being
     * retransform-incapable). {@link #at} is true on the element that completes the read, so a rewrite that wraps the
     * value can emit its call right after it. Stateful across consecutive elements; any other instruction resets it.
     */
    static final class StaticRead {
        private final String owner, name, desc;
        private int step;

        StaticRead(String owner, String name, String desc) { this.owner = owner; this.name = name; this.desc = desc; }

        boolean at(CodeElement e) {
            if (e instanceof java.lang.classfile.PseudoInstruction) return false;
            if (e instanceof FieldInstruction f && f.opcode() == Opcode.GETSTATIC) {
                step = 0;
                return f.owner().asInternalName().equals(owner) && f.name().equalsString(name) && f.type().equalsString(desc);
            }
            if (e instanceof java.lang.classfile.instruction.ConstantInstruction c && c.constantValue() instanceof Integer k && k >= 0) {
                step = k == Scratch.index(owner, name, desc) ? 1 : 0;
                return false;
            }
            if (step == 1 && e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.opcode() == Opcode.INVOKESTATIC
                    && i.owner().asSymbol().equals(SCRATCH) && i.name().equalsString("get")) {
                step = 2;
                return false;
            }
            boolean hit = step == 2 && e instanceof java.lang.classfile.instruction.TypeCheckInstruction t && t.opcode() == Opcode.CHECKCAST;
            step = 0;
            return hit;
        }

        /** Whether any method but {@code <clinit>} reads the field. */
        boolean in(ClassModel m) {
            for (MethodModel mm : m.methods()) {
                if (mm.methodName().equalsString("<clinit>")) continue;
                if (in(mm)) return true;
            }
            return false;
        }

        boolean in(MethodModel mm) {
            step = 0;
            for (CodeModel code : mm.code().stream().toList()) for (CodeElement e : code) if (at(e)) return true;
            return false;
        }
    }

    private static int scratchK(FieldInstruction f, WorkerList list) {
        if (f.opcode() != Opcode.GETSTATIC) return -1;
        return list.scratchIndex(f.owner().asInternalName(), f.name().stringValue(), f.type().stringValue());
    }

    /**
     * Is the type of a scratch field public? Read from its class file, never loaded: this runs inside a transformer, and a class
     * defined there is not offered to the transformers (a field-adding rewrite of it is then refused as a redefinition).
     * Package-private for the test.
     */
    static boolean typeAccessible(String desc, ClassLoader l) {
        if (desc.startsWith("[")) return typeAccessible(desc.substring(1), l);
        if (desc.length() == 1) return true;
        String self = desc.substring(1, desc.length() - 1);
        try (var in = l.getResourceAsStream(self + ".class")) {
            if (in == null) {   // no class file (a loader that defines types in memory): the old check; a real game class always has one
                try { return java.lang.reflect.Modifier.isPublic(Class.forName(self.replace('/', '.'), false, l).getModifiers()); }
                catch (Throwable t) { return false; }
            }
            ClassModel m = ClassFile.of().parse(in.readAllBytes());
            if (self.indexOf('$') >= 0) {   // a nested class: its own flags are in the InnerClasses attribute (protected shows as public in the class file)
                var inner = m.findAttribute(java.lang.classfile.Attributes.innerClasses());
                if (inner.isPresent())
                    for (var ic : inner.get().classes())
                        if (ic.innerClass().asInternalName().equals(self)) return ic.flags().contains(java.lang.reflect.AccessFlag.PUBLIC);
            }
            return m.flags().has(java.lang.reflect.AccessFlag.PUBLIC);
        } catch (Throwable t) {
            return false;
        }
    }
}
