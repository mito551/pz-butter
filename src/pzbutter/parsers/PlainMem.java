package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.foreign.MemorySegment;
import java.nio.Buffer;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.nio.ShortBuffer;

/**
 * nativeMemPlain (F-017): the game's jar holds a second copy of LWJGL's MemoryUtil for Java 25 (META-INF/versions/25), whose memGet and memPut
 * methods go through a VarHandle that makes a memory segment per call. The JIT removes that only once a loop is fully compiled; until then every
 * pixel of a decoded texture costs a call chain and garbage. The same methods here read and write the address directly, as LWJGL's copy for older
 * Java versions does: same address, same value, no bounds check in either. Its memAddress methods (every GL call that hands over a buffer) make a
 * segment too, and the JIT leaves part of that cost even when warm: they read the buffer's own address field instead ({@link #address}).
 */
public final class PlainMem {
    private PlainMem() {}

    static final String CLS = "org/lwjgl/system/MemoryUtil", PKG = "jdk.internal.misc";
    static final int METHODS = 15;   // memGetBoolean, and get and put of six types and of an address (memGetCLong and memPutCLong stay: a C long has 4 bytes on Windows)
    private static final ClassDesc UNSAFE = ClassDesc.of(PKG, "Unsafe");

    static final int BUFFERS = 33;   // memAddress, memAddress0, memAddressSafe, memFree and memAlignedFree of each buffer type
    private static final sun.misc.Unsafe U;
    /** Where java.nio.Buffer keeps the native address; -1: not found, the class stays stock. */
    private static final long ADDRESS;

    static {
        sun.misc.Unsafe u = null;
        long at = -1;
        try {
            var f = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);
            u = (sun.misc.Unsafe) f.get(null);
            at = u.objectFieldOffset(Buffer.class.getDeclaredField("address"));
        } catch (Throwable t) { at = -1; }
        U = u;
        ADDRESS = at;
    }

    /** MemorySegment.ofBuffer(b).address(): the address of the buffer's position. A heap buffer has none and gets the stock answer. Public: the rewritten class calls these. */
    public static long address(ByteBuffer b) { return b.isDirect() ? U.getLong(b, ADDRESS) + b.position() : heap(b); }
    public static long address(ShortBuffer b) { return b.isDirect() ? U.getLong(b, ADDRESS) + ((long) b.position() << 1) : heap(b); }
    public static long address(CharBuffer b) { return b.isDirect() ? U.getLong(b, ADDRESS) + ((long) b.position() << 1) : heap(b); }
    public static long address(IntBuffer b) { return b.isDirect() ? U.getLong(b, ADDRESS) + ((long) b.position() << 2) : heap(b); }
    public static long address(FloatBuffer b) { return b.isDirect() ? U.getLong(b, ADDRESS) + ((long) b.position() << 2) : heap(b); }
    public static long address(LongBuffer b) { return b.isDirect() ? U.getLong(b, ADDRESS) + ((long) b.position() << 3) : heap(b); }
    public static long address(DoubleBuffer b) { return b.isDirect() ? U.getLong(b, ADDRESS) + ((long) b.position() << 3) : heap(b); }
    public static long address(Buffer b) {
        return switch (b) {
            case ByteBuffer x -> address(x);
            case FloatBuffer x -> address(x);
            case IntBuffer x -> address(x);
            case ShortBuffer x -> address(x);
            case CharBuffer x -> address(x);
            case LongBuffer x -> address(x);
            case DoubleBuffer x -> address(x);
        };
    }

    private static long heap(Buffer b) { return MemorySegment.ofBuffer(b).address(); }

    private static boolean segment(CodeElement e, String name) {
        return e instanceof InvokeInstruction i && i.owner().asInternalName().equals("java/lang/foreign/MemorySegment") && i.name().equalsString(name);
    }

    /** aload_0, ofBuffer, address: the address of the method's first argument. 0: none, -1: ofBuffer in any other place. */
    private static int buffer(java.lang.classfile.MethodModel mm) {
        java.util.List<java.lang.classfile.Instruction> code = new java.util.ArrayList<>();
        for (var e : mm.code().get().elementList()) if (e instanceof java.lang.classfile.Instruction i) code.add(i);
        int n = 0;
        for (int i = 0; i < code.size(); i++) {
            if (!segment(code.get(i), "ofBuffer")) continue;
            if (i == 0 || i + 1 == code.size() || !segment(code.get(i + 1), "address")
                || !(code.get(i - 1) instanceof java.lang.classfile.instruction.LoadInstruction l) || l.slot() != 0) return -1;
            n++;
        }
        return n;
    }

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
        if (ADDRESS < 0) return Miss.because("PlainMem: no address field in java.nio.Buffer");
        byte[] values = rewriteBody(bytes, loader);
        return values == null ? null : rewriteBuffers(values, loader);
    }

    static byte[] rewriteBuffers(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, CLS);
        if (m == null) return Miss.because("PlainMem: another class");
        var type = new java.util.HashMap<java.lang.classfile.MethodModel, ClassDesc>();
        for (var mm : m.methods()) {
            int n = mm.code().isEmpty() ? 0 : buffer(mm);
            if (n == 0) continue;
            if (n != 1 || !mm.flags().has(java.lang.reflect.AccessFlag.STATIC)) return Miss.because("PlainMem: " + mm.methodName().stringValue() + " takes a segment another way");
            type.put(mm, mm.methodTypeSymbol().parameterType(0));
        }
        if (type.size() != BUFFERS) return Miss.because("PlainMem: " + type.size() + " buffer methods, expected " + BUFFERS);
        ClassDesc me = ClassDesc.of("pzbutter.PlainMem");
        return FastTransform.classFile(loader).transformClass(m, (cb, ce) -> {
            if (!(ce instanceof java.lang.classfile.MethodModel mm) || !type.containsKey(mm)) { cb.with(ce); return; }
            boolean[] taken = {false};
            cb.transformMethod(mm, java.lang.classfile.MethodTransform.transformingCode((c, e) -> {
                if (segment(e, "ofBuffer")) taken[0] = true;   // the buffer stays on the stack for the call below
                else if (taken[0] && segment(e, "address")) { taken[0] = false; c.invokestatic(me, "address", MethodTypeDesc.of(ConstantDescs.CD_long, type.get(mm))); }
                else c.with(e);
            }));
        });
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
