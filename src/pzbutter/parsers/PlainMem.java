package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/**
 * nativeMemPlain (F-017): the game's jar holds a second copy of LWJGL's MemoryUtil for Java 25 (META-INF/versions/25), whose memGet and memPut
 * methods go through a VarHandle that makes a memory segment per call. The JIT removes that only once a loop is fully compiled; until then every
 * pixel of a decoded texture costs a call chain and garbage. The same methods here read and write the address directly, as LWJGL's copy for older
 * Java versions does: same address, same value, no bounds check in either.
 */
public final class PlainMem {
    private PlainMem() {}

    static final String CLS = "org/lwjgl/system/MemoryUtil", PKG = "jdk.internal.misc";
    static final int METHODS = 15;   // memGetBoolean, and get and put of six types and of an address (memGetCLong and memPutCLong stay: a C long has 4 bytes on Windows)
    private static final ClassDesc UNSAFE = ClassDesc.of(PKG, "Unsafe");

    private static boolean handle(CodeElement e) {
        return e instanceof FieldInstruction f && (f.name().stringValue().startsWith("VH_JAVA_") || f.name().equalsString("VH_ADDRESS")) && f.owner().asInternalName().equals(CLS)
            && f.opcode() == java.lang.classfile.Opcode.GETSTATIC;
    }

    /** The access itself: VarHandle.get(long) or set(long, value). */
    private static boolean access(CodeElement e) {
        return e instanceof InvokeInstruction i && i.owner().asInternalName().equals("java/lang/invoke/VarHandle")
            && (i.type().stringValue().matches("\\(J\\)[BSIJFD]") && i.name().equalsString("get")
                || i.type().stringValue().matches("\\(J[BSIJFD]\\)V") && i.name().equalsString("set"));
    }

    private static String type(char c) {
        return switch (c) { case 'B' -> "Byte"; case 'S' -> "Short"; case 'I' -> "Int"; case 'J' -> "Long"; case 'F' -> "Float"; default -> "Double"; };
    }

    /** The stock launcher line exports the package; without that the rewritten methods could not link. */
    static boolean exported(ClassLoader l) { return Object.class.getModule().isExported(PKG, l.getUnnamedModule()); }

    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        if (!exported(loader)) return Miss.because("PlainMem: " + PKG + " is not exported to the game");
        return rewriteBody(bytes, loader);
    }

    static byte[] rewriteBody(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, CLS);
        if (m == null) return Miss.because("PlainMem: another class");
        // every method that reads one of these handles uses it for exactly one access; anything else is a LWJGL this was not written for
        var which = new java.util.HashSet<java.lang.classfile.MethodModel>();
        for (var mm : m.methods()) {
            if (mm.code().isEmpty()) continue;
            int h = 0, a = 0;
            for (var e : mm.code().get().elementList()) { if (handle(e)) h++; if (access(e)) a++; }
            if (h == 0 || mm.methodName().equalsString("<clinit>")) continue;
            if (h != 1 || a != 1) return Miss.because("PlainMem: " + mm.methodName().stringValue() + " has another shape");
            which.add(mm);
        }
        if (which.size() != METHODS) return Miss.because("PlainMem: " + which.size() + " methods, expected " + METHODS);
        return Rewrites.apply(m, loader, which::contains, (cb, e) -> {
            if (handle(e)) cb.invokestatic(UNSAFE, "getUnsafe", MethodTypeDesc.of(UNSAFE)).aconst_null();
            else if (access(e)) {
                var i = (InvokeInstruction) e;
                String d = i.type().stringValue();
                boolean get = i.name().equalsString("get");
                cb.invokevirtual(UNSAFE, (get ? "get" : "put") + type(d.charAt(get ? 3 : 2)), MethodTypeDesc.ofDescriptor(d).insertParameterTypes(0, ConstantDescs.CD_Object));
            } else cb.with(e);
        });
    }
}
