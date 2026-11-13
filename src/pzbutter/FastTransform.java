package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Plan 24 Stage C: method-body rewrites of game classes, in memory only. A class of another shape is left untouched. */
final class FastTransform implements ClassFileTransformer {
    /** Per key: "on", "off" or "failed: <reason>". */
    static final Map<String, String> status = new ConcurrentHashMap<>();

    private static final String ECS = "zombie/characters/ecs/ECSComponent";

    FastTransform() {}

    @Override public byte[] transform(Module module, ClassLoader loader, String className, Class<?> redefining, ProtectionDomain pd, byte[] bytes) {
        String key = null;
        try {
            if (className == null) return null;
            ClassLoader l = loader == null ? ClassLoader.getSystemClassLoader() : loader;
            byte[] out = null;
            if (className.equals(ECS) && Settings.flag("ecsLookupFast")) { key = "ecsLookupFast"; out = ecs(bytes, l); }
            if (key != null) status.put(key, out != null ? "on" : "failed: method not found");
            return out;
        } catch (Throwable t) {
            if (key != null) status.put(key, "failed: " + t);
            try { System.out.println("[PZButter] fastTransform " + className + " " + t); } catch (Throwable ignored) {}
            return null;
        }
    }

    /** Registers the transformer when a key is on and retransforms target classes that loaded before premain. */
    static void install(java.lang.instrument.Instrumentation inst, Set<String> loaded) {
        boolean ecs = Settings.flag("ecsLookupFast");
        status.put("ecsLookupFast", ecs ? "waiting" : "off");
        if (!ecs || inst == null) return;
        try { inst.addTransformer(new FastTransform(), true); }
        catch (Throwable t) { status.put("ecsLookupFast", "failed: " + t); return; }
        if (loaded.contains(ECS.replace('/', '.'))) {
            try { inst.retransformClasses(Class.forName(ECS.replace('/', '.'), false, ClassLoader.getSystemClassLoader())); }
            catch (Throwable t) { status.put("ecsLookupFast", "failed: loaded before premain"); }
        }
    }

    static byte[] ecs(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ECS)) return null;
        ClassDesc fast = ClassDesc.of("pzbutter.EcsFast"), cls = ConstantDescs.CD_Class;
        return replaceBody(m, loader, "getECSClass", "(Ljava/lang/Class;)Ljava/lang/Class;",
            cb -> cb.aload(0).invokestatic(fast, "root", MethodTypeDesc.of(cls, cls)).areturn());
    }

    /** The class with the one method's body replaced by what emit writes; null when the method is missing. */
    private static byte[] replaceBody(ClassModel m, ClassLoader loader, String name, String desc, java.util.function.Consumer<CodeBuilder> emit) {
        if (m.methods().stream().noneMatch(mm -> mm.methodName().equalsString(name) && mm.methodType().equalsString(desc))) return null;
        CodeTransform ct = new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) { emit.accept(cb); }
            @Override public void accept(CodeBuilder cb, CodeElement e) {}
        };
        return WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            mm -> mm.methodName().equalsString(name) && mm.methodType().equalsString(desc), ct));
    }
}
