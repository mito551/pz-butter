package pzbutter;

import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.instrument.ClassDefinition;
import java.util.ArrayList;
import java.util.List;
import me.zed_0xff.zombie_buddy.Patch;

/** zbPatchBatch (C-294): ZombieBuddy's patch-class rewrites, done for a whole collectPatches list in one redefineClasses call. */
public final class PatchBatchTest {
    private PatchBatchTest() {}

    @Patch(className = "zombie.Nowhere", methodName = "a")
    public static final class AdviceA {
        @Patch.OnEnter public static void enter(@Patch.Argument(0) Object o) {}
    }

    @Patch(className = "zombie.Nowhere", methodName = "b")
    public static final class AdviceB {
        @Patch.OnExit public static void exit(@Patch.This Object self) {}
    }

    @Patch(className = "zombie.Nowhere", methodName = "c", isAdvice = false)
    public static final class Delegating {
        @Patch.RuntimeType public static Object call(@Patch.This Object self, @Patch.AllArguments Object[] args) { return null; }
    }

    /** No ZombieBuddy annotation on a method: nothing to rewrite. */
    @Patch(className = "zombie.Nowhere", methodName = "d")
    public static final class Plain {
        public static void nothing() {}
    }

    public static void run() throws Exception {
        List<ClassDefinition[]> calls = new ArrayList<>();
        var fake = (java.lang.instrument.Instrumentation) java.lang.reflect.Proxy.newProxyInstance(PatchBatchTest.class.getClassLoader(),
            new Class<?>[] {java.lang.instrument.Instrumentation.class}, (p, m, args) -> {
                if (m.getName().equals("redefineClasses")) calls.add((ClassDefinition[]) args[0]);
                return null;
            });
        boolean was = PatchBatch.guard.on;
        PatchBatch.guard.on = true;
        try {
            int n = PatchBatch.prepare(List.of(AdviceA.class, AdviceB.class, Delegating.class, Plain.class), fake);
            assert n == 3 : n;
            assert calls.size() == 1 : "one JVM call for the list, not " + calls.size();
            ClassDefinition[] defs = calls.get(0);
            assert defs.length == 3;
            assert defs[0].getDefinitionClass() == AdviceA.class && defs[2].getDefinitionClass() == Delegating.class;
            assert annos(defs[0].getDefinitionClassFile()).contains("Lnet/bytebuddy/asm/Advice$OnMethodEnter;") : annos(defs[0].getDefinitionClassFile());
            assert annos(defs[1].getDefinitionClassFile()).contains("Lnet/bytebuddy/asm/Advice$OnMethodExit;");
            assert annos(defs[2].getDefinitionClassFile()).contains("Lnet/bytebuddy/implementation/bind/annotation/RuntimeType;") : "a delegation class is rewritten as delegation";
            assert annos(defs[2].getDefinitionClassFile()).contains("Lnet/bytebuddy/implementation/bind/annotation/This;") : annos(defs[2].getDefinitionClassFile());
            assert annos(defs[0].getDefinitionClassFile()).contains("Lnet/bytebuddy/asm/Advice$Argument;") : annos(defs[0].getDefinitionClassFile());
            assert annos(defs[0].getDefinitionClassFile()).contains("Lme/zed_0xff/zombie_buddy/Patch;") : "the class-level @Patch stays: applyPatches reads it next";


            // C-527: the same rewrite from the bytes, before the class is defined
            var load = new PatchLoad(ZbAccess.patchRewriter());
            for (ClassDefinition d : defs) {
                Class<?> c = d.getDefinitionClass();
                byte[] out = load.rewrite(bytes(c));
                assert annos(out).equals(annos(d.getDefinitionClassFile())) : c.getSimpleName() + ": " + annos(out) + " / " + annos(d.getDefinitionClassFile());
                assert PatchLoad.delegates(bytes(c)).equals(ZbAccess.patchDelegates(c)) : c;
                assert load.transform(c.getClassLoader(), c.getName(), c, null, bytes(c)) == null : "a redefinition is left alone";
            }
            assert annos(load.rewrite(bytes(Plain.class))).equals(annos(bytes(Plain.class)));
            assert load.rewrite(bytes(PatchBatchTest.class)) == null : "no class-level @Patch";

            calls.clear();
            PatchBatch.guard.on = false;
            assert PatchBatch.prepare(List.of(AdviceA.class), fake) == 0 && calls.isEmpty() : "off: nothing";
        } finally { PatchBatch.guard.on = was; }
        System.out.println("PatchBatchTest OK");
    }

    private static byte[] bytes(Class<?> c) throws java.io.IOException {
        try (var in = c.getClassLoader().getResourceAsStream(c.getName().replace('.', '/') + ".class")) { return in.readAllBytes(); }
    }

    /** Every annotation descriptor in the class file (class and method level). */
    static String annos(byte[] b) {
        var cm = ClassFile.of().parse(b);
        StringBuilder sb = new StringBuilder();
        cm.findAttribute(Attributes.runtimeVisibleAnnotations()).ifPresent(a -> a.annotations().forEach(x -> sb.append(x.classSymbol().descriptorString()).append(' ')));
        for (var m : cm.methods()) {
            m.findAttribute(Attributes.runtimeVisibleAnnotations()).ifPresent(a -> a.annotations().forEach(x -> sb.append(x.classSymbol().descriptorString()).append(' ')));
            m.findAttribute(Attributes.runtimeVisibleParameterAnnotations()).ifPresent(a -> a.parameterAnnotations().forEach(ps -> ps.forEach(x -> sb.append(x.classSymbol().descriptorString()).append(' '))));
        }
        return sb.toString();
    }
}
