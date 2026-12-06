package pzbutter;

import java.lang.classfile.ClassElement;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.constantpool.PoolEntry;
import java.lang.classfile.constantpool.Utf8Entry;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.LocalVariable;
import java.lang.classfile.instruction.LocalVariableType;
import java.lang.classfile.instruction.TypeCheckInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.security.ProtectionDomain;
import java.util.ArrayList;

/**
 * P0, game build compatibility. Viewpoint Physics 3.3.1 was built against a game whose {@code IsoGridSquare.getObjects()} returned
 * {@code zombie.util.list.PZArrayList}; build 42.22 returns {@code java.util.List} and has no PZArrayList, so every call throws
 * {@code NoSuchMethodError} and the mod switches its drawing off. The target's classes use the list only in method bodies
 * (getObjects, then get, size, contains), so each {@code vpp.*} class is rewritten as it loads (or retransformed when it already
 * has): the type becomes {@code java.util.List} and its calls interface calls. Inert when the game still has PZArrayList.
 */
public final class VppCompat implements ClassFileTransformer {
    static final String OLD = "zombie/util/list/PZArrayList";
    static final ClassDesc LIST = ClassDesc.of("java.util.List");
    public static final AddonGate gate = new AddonGate(VppGateConfig.CFG, "gameBuildCompat");
    /** Classes rewritten so far (for the log line and tests). */
    public static volatile int rewritten;

    private VppCompat() {}

    /** Registers the rewrite when the game lacks PZArrayList; retransforms target classes that loaded first. */
    public static void install() {
        try {
            if (ClassLoader.getSystemResource(OLD + ".class") != null) { gate.on = false; return; }   // an older game build: nothing to fix
            Instrumentation inst = instrumentation();
            if (inst == null) { gate.off("no instrumentation from ZombieBuddy"); return; }
            inst.addTransformer(new VppCompat(), true);
            var loaded = new ArrayList<Class<?>>();
            for (Class<?> c : inst.getAllLoadedClasses()) if (target(c.getName().replace('.', '/')) && inst.isModifiableClass(c)) loaded.add(c);
            if (!loaded.isEmpty()) inst.retransformClasses(loaded.toArray(new Class<?>[0]));
        } catch (Throwable t) {
            gate.off("install: " + t);
        }
    }

    static Instrumentation instrumentation() {
        try {
            var f = Class.forName("me.zed_0xff.zombie_buddy.Loader", false, ClassLoader.getSystemClassLoader()).getDeclaredField("g_instrumentation");
            f.setAccessible(true);
            return f.get(null) instanceof Instrumentation i ? i : null;
        } catch (Throwable t) {
            return null;
        }
    }

    static boolean target(String internalName) { return internalName.startsWith("vpp/") && !internalName.startsWith("vpp/perf/"); }

    @Override public byte[] transform(Module module, ClassLoader loader, String className, Class<?> redefining, ProtectionDomain pd, byte[] bytes) {
        if (!gate.on || className == null || !target(className)) return null;
        try {
            byte[] out = remap(bytes, loader);
            if (out != null) rewritten++;
            return out;
        } catch (Throwable t) {
            gate.fail(t);
            return null;
        }
    }

    /** The class with PZArrayList replaced by java.util.List, or null when it does not name PZArrayList (or names it outside a method body). */
    public static byte[] remap(byte[] bytes, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(bytes);
        if (!names(m)) return null;
        for (var f : m.fields()) if (f.fieldType().stringValue().contains(OLD)) return null;
        for (var x : m.methods()) if (x.methodType().stringValue().contains(OLD)) return null;
        CodeTransform body = (cb, e) -> {
            if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals(OLD)) {
                cb.invoke(Opcode.INVOKEINTERFACE, LIST, i.name().stringValue(), swap(i.typeSymbol()), true);
            } else if (e instanceof InvokeInstruction i && i.type().stringValue().contains(OLD)) {
                cb.invoke(i.opcode(), i.owner().asSymbol(), i.name().stringValue(), swap(i.typeSymbol()), i.isInterface());
            } else if (e instanceof TypeCheckInstruction t && t.type().asInternalName().equals(OLD)) {
                if (t.opcode() == Opcode.CHECKCAST) cb.checkcast(LIST); else cb.instanceOf(LIST);
            } else if (e instanceof LocalVariable v && v.type().stringValue().contains(OLD)) {
                cb.localVariable(v.slot(), v.name().stringValue(), LIST, v.startScope(), v.endScope());
            } else if (!(e instanceof LocalVariableType v && v.signature().stringValue().contains(OLD))) {   // a generic debug entry is dropped
                cb.with(e);
            }
        };
        ClassLoader l = loader != null ? loader : ClassLoader.getSystemClassLoader();
        ClassFile cf = ClassFile.of(ClassFile.ConstantPoolSharingOption.NEW_POOL,
            ClassFile.ClassHierarchyResolverOption.of(ClassHierarchyResolver.ofResourceParsing(l).orElse(ClassHierarchyResolver.defaultResolver())));
        byte[] out = cf.transformClass(m, ClassTransform.transformingMethodBodies(body));
        return names(ClassFile.of().parse(out)) ? null : out;   // a reference this rewrite does not know: leave the class as shipped
    }

    private static boolean names(ClassModel m) {
        for (PoolEntry p : m.constantPool()) if (p instanceof Utf8Entry u && u.stringValue().contains(OLD)) return true;
        return false;
    }

    private static MethodTypeDesc swap(MethodTypeDesc t) {
        return MethodTypeDesc.ofDescriptor(t.descriptorString().replace("L" + OLD + ";", LIST.descriptorString()));
    }
}
