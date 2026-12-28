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
        if (type != null || l == null || !contains(bytes, MARK)) return null;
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
        var annotations = ClassFile.of().parse(bytes).findAttribute(Attributes.runtimeVisibleAnnotations());
        if (annotations.isEmpty()) return null;
        for (Annotation a : annotations.get().annotations()) {
            if (!a.className().stringValue().equals(PATCH)) continue;
            for (var e : a.elements())
                if (e.name().stringValue().equals("isAdvice") && e.value() instanceof AnnotationValue.OfBoolean b) return !b.booleanValue();
            return false;   // isAdvice defaults to true
        }
        return null;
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
