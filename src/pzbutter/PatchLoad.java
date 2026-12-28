package pzbutter;

import java.lang.classfile.Annotation;
import java.lang.classfile.AnnotationValue;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.Constructor;
import java.nio.charset.StandardCharsets;
import java.security.ProtectionDomain;
import java.util.Arrays;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.ClassWriter;
import net.bytebuddy.jar.asm.Opcodes;

/**
 * zbPatchBatch (C-527): ZombieBuddy's annotation rewrite, run as a patch class is first defined. Its later transformPatchClass
 * then finds no annotation of its own and redefines nothing (q1273: 61 redefines a start, 3.2 s, become one of 0.09 s for the
 * classes defined before this hook, which {@link PatchBatch} still takes). The rewrite is ZombieBuddy's own visitor; frames are
 * copied, not recomputed (computing them can load classes inside a load hook, and those reach no transformer). A class this
 * leaves alone is rewritten by ZombieBuddy as before.
 */
final class PatchLoad implements ClassFileTransformer {
    private static final String PATCH = "Lme/zed_0xff/zombie_buddy/Patch;";
    private static final byte[] MARK = PATCH.getBytes(StandardCharsets.US_ASCII);
    private static final ClassFile CF = ClassFile.of();

    private final Constructor<?> visitor;

    PatchLoad(Constructor<?> visitor) { this.visitor = visitor; }

    static void install(Instrumentation inst) {
        if (inst == null || !Settings.enabled || !Settings.flag("zbPatchBatch")) return;
        try {
            var hook = new PatchLoad(ZbAccess.patchRewriter());
            new ClassWriter(0);   // the ASM classes load now, not inside the hook
            inst.addTransformer(hook);
        } catch (Throwable t) { Log.say("zbPatchBatch: patch classes are not rewritten as they load: " + t); }
    }

    @Override public byte[] transform(ClassLoader l, String name, Class<?> type, ProtectionDomain pd, byte[] bytes) {
        if (type != null || l == null || !hasPatchMarker(bytes)) return null;
        try { return rewrite(bytes); }
        catch (Throwable t) { Log.say("zbPatchBatch: " + name + " left to ZombieBuddy: " + t); return null; }
    }

    /** Null for a class without a class-level @Patch: ZombieBuddy rewrites none of those. */
    byte[] rewrite(byte[] bytes) throws ReflectiveOperationException {
        Boolean delegates = delegates(bytes);
        if (delegates == null) return null;
        ClassReader r = new ClassReader(bytes);
        ClassWriter w = new ClassWriter(r, 0);
        r.accept((ClassVisitor) visitor.newInstance(Opcodes.ASM9, w, delegates), 0);
        return w.toByteArray();
    }

    /** The flag PatchEngine gives its rewrite (ZbAccess.patchDelegates), read from the bytes. */
    static Boolean delegates(byte[] bytes) {
        var annotations = CF.parse(bytes).findAttribute(Attributes.runtimeVisibleAnnotations());
        if (annotations.isEmpty()) return null;
        for (Annotation a : annotations.get().annotations()) {
            if (!a.className().stringValue().equals(PATCH)) continue;
            for (var e : a.elements())
                if (e.name().stringValue().equals("isAdvice") && e.value() instanceof AnnotationValue.OfBoolean b) return !b.booleanValue();
            return false;   // isAdvice defaults to true
        }
        return null;
    }

    /** Walks only the classfile constant pool for a 32-byte CONSTANT_Utf8 matching MARK, skipping all method bodies and attributes. */
    static boolean hasPatchMarker(byte[] b) {
        int len = b.length;
        if (len < 10 || b[0] != (byte) 0xCA || b[1] != (byte) 0xFE || b[2] != (byte) 0xBA || b[3] != (byte) 0xBE) return contains(b, MARK);
        int cpCount = ((b[8] & 0xFF) << 8) | (b[9] & 0xFF);
        int pos = 10;
        for (int i = 1; i < cpCount; i++) {
            if (pos >= len) return false;
            int tag = b[pos++] & 0xFF;
            switch (tag) {
                case 1 -> {   // CONSTANT_Utf8
                    if (pos + 2 > len) return false;
                    int uLen = ((b[pos] & 0xFF) << 8) | (b[pos + 1] & 0xFF);
                    pos += 2;
                    if (pos + uLen > len) return false;
                    if (uLen == 32 && b[pos] == 'L' && b[pos + 31] == ';'
                            && Arrays.equals(b, pos, pos + 32, MARK, 0, 32)) return true;
                    pos += uLen;
                }
                case 3, 4, 9, 10, 11, 12, 17, 18 -> pos += 4;
                case 5, 6 -> { pos += 8; i++; }
                case 7, 8, 16, 19, 20 -> pos += 2;
                case 15 -> pos += 3;
                default -> { return contains(b, MARK); }
            }
        }
        return false;
    }

    private static boolean contains(byte[] in, byte[] mark) {
        for (int i = 0, end = in.length - mark.length; i <= end; i++) {
            int j = 0;
            while (j < mark.length && in[i + j] == mark[j]) j++;
            if (j == mark.length) return true;
        }
        return false;
    }
}
