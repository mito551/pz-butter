package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.nio.charset.StandardCharsets;
import java.security.ProtectionDomain;

/**
 * C-378: outdated mods compiled against 42.22 read {@code Prototype.filename}, which 42.23 moved into {@code Prototype.origin}
 * (NoSuchFieldError at the read; TrippingZombiesRealLimbs' Skully's bridge goes OFF). As a mod class loads, each such read
 * becomes {@link GameCompat#fullName}: same stack effect (a Prototype in, its file name out). Nothing happens on a game jar
 * that still has the field.
 */
public final class ModPorts implements ClassFileTransformer {
    private ModPorts() {}

    static final String PROTO = "se/krka/kahlua/vm/Prototype";
    private static final byte[] NAME_ASCII = "filename".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] PROTO_ASCII = PROTO.getBytes(StandardCharsets.US_ASCII);

    /** Premain, before any mod jar loads. */
    static void install(Instrumentation inst) {
        if (inst == null || !Settings.enabled || hasField()) return;
        inst.addTransformer(new ModPorts(), false);
    }

    static boolean hasField() {
        try { se.krka.kahlua.vm.Prototype.class.getField("filename"); return true; }
        catch (NoSuchFieldException e) { return false; }
    }

    @Override public byte[] transform(Module module, ClassLoader loader, String name, Class<?> redefining, ProtectionDomain pd, byte[] bytes) {
        if (redefining != null || !GlPops.modClass(name) || !mentions(bytes)) return null;
        try {
            ClassLoader l = loader == null ? ClassLoader.getSystemClassLoader() : loader;
            byte[] out = rewrite(bytes);
            if (out == null) return null;
            String bad = FastTransform.verifyError(out, l);
            if (bad != null) { Log.say("modPorts: " + name + " does not verify, left stock: " + bad); return null; }
            Log.say("modPorts: " + name + " reads Prototype.filename (gone in 42.23): now through Prototype.origin");
            return out;
        } catch (Throwable t) {
            Log.say("modPorts: " + name + " left stock: " + t);
            return null;
        }
    }

    private static boolean mentions(byte[] b) {
        return b != null && indexOf(b, NAME_ASCII) >= 0 && indexOf(b, PROTO_ASCII) >= 0;
    }

    private static int indexOf(byte[] hay, byte[] needle) {
        outer:
        for (int i = 0, last = hay.length - needle.length; i <= last; i++) {
            for (int j = 0; j < needle.length; j++) if (hay[i + j] != needle[j]) continue outer;
            return i;
        }
        return -1;
    }

    static boolean isRead(CodeElement e) {
        return e instanceof FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETFIELD
            && f.owner().asInternalName().equals(PROTO) && f.name().equalsString("filename")
            && f.type().equalsString("Ljava/lang/String;");
    }

    /** The class with every {@code getfield Prototype.filename} replaced, or null when it has none. */
    static byte[] rewrite(byte[] bytes) {
        ClassFile cf = ClassFile.of();
        ClassModel m = cf.parse(bytes);
        ClassDesc self = ClassDesc.ofInternalName("pzbutter/GameCompat");
        MethodTypeDesc t = MethodTypeDesc.ofDescriptor("(L" + PROTO + ";)Ljava/lang/String;");
        int[] sites = {0};
        CodeTransform ct = (CodeBuilder cb, CodeElement e) -> {
            if (isRead(e)) { sites[0]++; cb.invokestatic(self, "fullName", t); }
            else cb.with(e);
        };
        byte[] out = cf.transformClass(m, java.lang.classfile.ClassTransform.transformingMethodBodies(ct));
        return sites[0] > 0 ? out : null;
    }
}
