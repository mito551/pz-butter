package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;

final class AnimTest {
    static final String AP = "zombie/core/skinnedmodel/animation/AnimationPlayer";

    static void run() throws Exception {
        rewriteAddsMembers();
        updateInternalAsksDefer();
        guardOnEveryOpenMethod();
        ignoresOtherClasses();
        unknownShapeUntouched();
    }

    static ClassModel rewritten() {
        byte[] tr = FastTransform.anim(FastTest.bytes(AP + ".class"), ClassLoader.getSystemClassLoader());
        assert tr != null;
        return ClassFile.of().parse(tr);
    }

    static String code(MethodModel m) { return m.code().orElseThrow().toDebugString(); }

    static void rewriteAddsMembers() {
        ClassModel a = ClassFile.of().parse(FastTest.bytes(AP + ".class")), b = rewritten();
        assert b.fields().size() == a.fields().size() + 2 && b.methods().size() == a.methods().size() + 1;
        assert b.fields().stream().anyMatch(f -> f.fieldName().equalsString("pzb$pending") && f.fieldType().equalsString("Z"));
        assert b.fields().stream().anyMatch(f -> f.fieldName().equalsString("pzb$dt") && f.fieldType().equalsString("F"));
        MethodModel bones = b.methods().stream().filter(m -> m.methodName().equalsString("pzb$bones")).findFirst().orElseThrow();
        assert bones.methodType().equalsString("(F)V") && code(bones).contains("updateAnimation_StandardAnimation") && !code(bones).contains("AnimBatch");
    }

    static void updateInternalAsksDefer() {
        String c = code(rewritten().methods().stream().filter(m -> m.methodName().equalsString("updateInternal")).findFirst().orElseThrow());
        int defer = c.indexOf("owner: pzbutter/AnimBatch, method name: defer"), stock = c.indexOf("updateAnimation_StandardAnimation"), ragdoll = c.indexOf("postUpdateRagdoll");
        assert defer > 0 && stock > defer && ragdoll > stock : c;                       // ask first, stock call kept after it, ragdoll step last
        assert c.indexOf("updateAnimation_StandardAnimation", stock + 1) < 0 : c;       // still exactly one stock call
    }

    static void guardOnEveryOpenMethod() {
        java.util.Set<String> open = java.util.Set.of("getIsoGameCharacter", "releaseRagdollController", "pzb$bones", "<init>");
        for (MethodModel m : rewritten().methods()) {
            if (m.code().isEmpty()) continue;
            int f = m.flags().flagsMask();
            boolean guarded = code(m).contains("owner: pzbutter/AnimBatch, method name: touch");
            boolean want = (f & (ClassFile.ACC_STATIC | ClassFile.ACC_PRIVATE)) == 0 && !open.contains(m.methodName().stringValue());
            assert guarded == want : m.methodName().stringValue();
        }
    }

    static void ignoresOtherClasses() {
        assert FastTransform.anim(FastTest.bytes("java/lang/Object.class"), ClassLoader.getSystemClassLoader()) == null;
    }

    static void unknownShapeUntouched() {   // already rewritten once: the probe field is there
        byte[] once = FastTransform.anim(FastTest.bytes(AP + ".class"), ClassLoader.getSystemClassLoader());
        assert FastTransform.anim(once, ClassLoader.getSystemClassLoader()) == null;
    }
}
