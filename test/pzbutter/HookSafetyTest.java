package pzbutter;

import java.lang.classfile.Annotation;
import java.lang.classfile.AnnotationElement;
import java.lang.classfile.AnnotationValue;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.attribute.RuntimeVisibleAnnotationsAttribute;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.instrument.ClassDefinition;
import java.util.ArrayList;
import java.util.List;

/** Plan 38c M1: what modHookSafety changes in another mod's hook class, and what it logs. */
final class HookSafetyTest {
    private HookSafetyTest() {}

    static final ClassDesc ENTER = ClassDesc.ofDescriptor("Lnet/bytebuddy/asm/Advice$OnMethodEnter;");

    /** A hook class: m0 enter advice without suppress, m1 enter with NoExceptionHandler, m2 enter with its own suppress, m3 no advice. */
    static byte[] hookClass() {
        return ClassFile.of().build(ClassDesc.of("t.Hooks"), cb -> {
            Annotation none = Annotation.of(ENTER, AnnotationElement.of("skipOn", AnnotationValue.ofClass(ConstantDescs.CD_Object)));
            Annotation noHandler = Annotation.of(ENTER, AnnotationElement.of("suppress", AnnotationValue.ofClass(ClassDesc.ofDescriptor(HookSafety.NONE))));
            Annotation own = Annotation.of(ENTER, AnnotationElement.of("suppress", AnnotationValue.ofClass(ClassDesc.of("java.lang.IllegalStateException"))));
            Annotation[] as = {none, noHandler, own, null};
            for (int i = 0; i < 4; i++) {
                Annotation a = as[i];
                cb.withMethod("m" + i, MethodTypeDesc.of(ConstantDescs.CD_void), ClassFile.ACC_PUBLIC | ClassFile.ACC_STATIC, mb -> {
                    if (a != null) mb.with(RuntimeVisibleAnnotationsAttribute.of(a));
                    mb.withCode(c -> c.return_());
                });
            }
        });
    }

    static String suppressOf(byte[] b, String method) {
        for (var m : ClassFile.of().parse(b).methods()) {
            if (!m.methodName().equalsString(method)) continue;
            var at = m.findAttribute(Attributes.runtimeVisibleAnnotations());
            if (at.isEmpty()) return "no annotation";
            for (var e : at.get().annotations().get(0).elements())
                if (e.name().equalsString("suppress")) return ((AnnotationValue.OfClass) e.value()).className().stringValue();
            return "none";
        }
        return "missing";
    }

    static void run() throws Exception {
        byte[] in = hookClass();
        byte[] out = HookSafety.addSuppress(in);
        assert out != null;
        assert suppressOf(out, "m0").equals("Ljava/lang/Throwable;") : "advice without suppress gets Throwable";
        assert suppressOf(out, "m1").equals("Ljava/lang/Throwable;") : "NoExceptionHandler counts as none";
        assert suppressOf(out, "m2").equals("Ljava/lang/IllegalStateException;") : "the author's own suppress stays";
        assert suppressOf(out, "m3").equals("no annotation");
        assert HookSafety.addSuppress(out) == null : "nothing left to change";
        // other elements of the annotation are kept
        var m0 = ClassFile.of().parse(out).methods().get(0).findAttribute(Attributes.runtimeVisibleAnnotations()).get().annotations().get(0);
        assert m0.elements().stream().anyMatch(e -> e.name().equalsString("skipOn"));

        // the Instrumentation wrapper hands the changed bytes to the real redefinition
        List<byte[]> seen = new ArrayList<>();
        var fake = (java.lang.instrument.Instrumentation) java.lang.reflect.Proxy.newProxyInstance(HookSafetyTest.class.getClassLoader(),
            new Class<?>[] {java.lang.instrument.Instrumentation.class}, (p, mth, args) -> {
                if (mth.getName().equals("redefineClasses")) for (ClassDefinition d : (ClassDefinition[]) args[0]) seen.add(d.getDefinitionClassFile());
                return null;
            });
        new HookSafety.Redefining(fake).redefineClasses(new ClassDefinition(HookSafetyTest.class, in));
        assert seen.size() == 1 && suppressOf(seen.get(0), "m0").equals("Ljava/lang/Throwable;");

        // thirdParty: a class from this test's own classes is not PZ Butter's jar in the build layout either way; a JDK class has no jar
        assert !HookSafety.thirdParty(String.class);

        // the log handler builds, and failed() logs once per hook class
        assert HookSafety.Handler.LOG.isValid();
        Throwable t = new IllegalStateException("boom");
        t.setStackTrace(new StackTraceElement[] {new StackTraceElement("t.Hooks", "m0", null, 1)});
        HookSafety.failed(t); HookSafety.failed(t);
        assert HookSafety.failures("t.Hooks") == 2;
        System.out.println("[HookSafetyTest] ok");
    }
}
