package pzbutter;

import java.lang.classfile.Annotation;
import java.lang.classfile.AnnotationElement;
import java.lang.classfile.AnnotationValue;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.attribute.RuntimeVisibleAnnotationsAttribute;
import java.lang.constant.ClassDesc;
import java.lang.instrument.ClassDefinition;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.jar.JarFile;

/**
 * modHookSafety (Plan 38c M1, off; owner 2026-12-03: "suppress + log"): a ZombieBuddy hook of another installed mod that
 * throws no longer reaches the game code it is woven into. ByteBuddy reads a hook's code from the mod's jar but its
 * annotations from the loaded class, which ZombieBuddy redefines once (PatchTransformer.transformPatchClass turns its own
 * annotations into ByteBuddy's). Two ZbTransform hooks:
 * <ul><li>in front of transformPatchClass: a third-party class is converted with an Instrumentation whose redefinition also sets
 * {@code suppress = Throwable} on every ByteBuddy enter/exit advice that has none (ByteBuddy then swallows a throw and the hook
 * returns its default: for a skipOn hook, "run the game's code");</li>
 * <li>in front of ByteBuddy's Advice.to(Class): for a third-party class, the same Advice with an exception handler that logs
 * what was swallowed ({@link #failed}).</li></ul>
 * PZ Butter's own hooks are never touched. A hook is not switched off after repeated failures (that needs its code changed).
 */
public final class HookSafety {
    private HookSafety() {}

    static final Guard guard = new Guard("modHookSafety");

    static final Set<String> ADVICE = Set.of("Lnet/bytebuddy/asm/Advice$OnMethodEnter;", "Lnet/bytebuddy/asm/Advice$OnMethodExit;");
    static final String NONE = "Lnet/bytebuddy/asm/Advice$NoExceptionHandler;";
    private static final ThreadLocal<Boolean> inner = ThreadLocal.withInitial(() -> false);

    // ---- the two ZbTransform hooks (null: ZombieBuddy's or ByteBuddy's own code runs) ----

    public static Object transformPatchClass(Class<?> c, Instrumentation inst, int verbosity, boolean flag) {
        if (!guard.on || inner.get() || c == null || inst == null || !thirdParty(c)) return null;
        inner.set(true);
        try {
            var m = Class.forName("me.zed_0xff.zombie_buddy.PatchTransformer", false, ClassLoader.getSystemClassLoader())
                .getDeclaredMethod("transformPatchClass", Class.class, Instrumentation.class, int.class, boolean.class);
            m.setAccessible(true);
            return m.invoke(null, c, new Redefining(inst), verbosity, flag);
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw sneaky(e.getCause());   // ZombieBuddy's own failure, as it would have thrown it
        } catch (Throwable t) {
            guard.fail(t);
            return null;
        } finally {
            inner.set(false);
        }
    }

    public static Object adviceTo(Class<?> c) {
        if (!guard.on || c == null || !thirdParty(c)) return null;
        try {
            return net.bytebuddy.asm.Advice.to(c, net.bytebuddy.dynamic.ClassFileLocator.ForClassLoader.of(c.getClassLoader()))
                .withExceptionHandler(Handler.LOG);
        } catch (Throwable t) {
            guard.fail(t);
            return null;
        }
    }

    /** The stack manipulation ByteBuddy runs with the swallowed Throwable on the stack: a call that consumes it. */
    static final class Handler {
        static final net.bytebuddy.implementation.bytecode.StackManipulation LOG = make();

        private static net.bytebuddy.implementation.bytecode.StackManipulation make() {
            try {
                return net.bytebuddy.implementation.bytecode.member.MethodInvocation.invoke(
                    new net.bytebuddy.description.method.MethodDescription.ForLoadedMethod(HookSafety.class.getMethod("failed", Throwable.class)));
            } catch (NoSuchMethodException e) { throw new IllegalStateException(e); }
        }
    }

    private static final java.util.Map<String, int[]> seen = new java.util.concurrent.ConcurrentHashMap<>();

    /** Called from the woven game code when a third-party hook threw: one line per hook class, then counted. Never throws. */
    public static void failed(Throwable t) {
        try {
            String where = t.getStackTrace().length > 0 ? t.getStackTrace()[0].getClassName() : "?";
            int[] n = seen.computeIfAbsent(where, k -> new int[1]);
            if (n[0]++ == 0) Log.say("modHookSafety: a hook in " + where + " threw " + t + "; the game went on (further ones counted)");
        } catch (Throwable ignored) { }
    }

    static int failures(String where) { int[] n = seen.get(where); return n == null ? 0 : n[0]; }

    // ---- what changes in a hook class ----

    /** The class with {@code suppress = Throwable} on every ByteBuddy advice annotation that has none (or NoExceptionHandler); null when nothing changes. */
    static byte[] addSuppress(byte[] b) {
        var cf = ClassFile.of();
        var cm = cf.parse(b);
        boolean any = cm.methods().stream().anyMatch(m -> m.findAttribute(java.lang.classfile.Attributes.runtimeVisibleAnnotations())
            .map(a -> a.annotations().stream().anyMatch(HookSafety::needsSuppress)).orElse(false));
        if (!any) return null;
        return cf.transformClass(cm, ClassTransform.transformingMethods((mb, me) -> {
            if (me instanceof RuntimeVisibleAnnotationsAttribute a) {
                List<Annotation> out = new ArrayList<>();
                for (Annotation an : a.annotations()) out.add(needsSuppress(an) ? withSuppress(an) : an);
                mb.with(RuntimeVisibleAnnotationsAttribute.of(out));
            } else mb.with(me);
        }));
    }

    static boolean needsSuppress(Annotation an) {
        if (!ADVICE.contains(an.className().stringValue())) return false;
        for (AnnotationElement e : an.elements())
            if (e.name().equalsString("suppress")) return e.value() instanceof AnnotationValue.OfClass c && c.className().equalsString(NONE);
        return true;
    }

    private static Annotation withSuppress(Annotation an) {
        List<AnnotationElement> es = new ArrayList<>();
        for (AnnotationElement e : an.elements()) if (!e.name().equalsString("suppress")) es.add(e);
        es.add(AnnotationElement.of("suppress", AnnotationValue.ofClass(ClassDesc.of("java.lang.Throwable"))));
        return Annotation.of(an.classSymbol(), es);
    }

    // ---- whose class it is ----

    private static final Path SELF = ModCallSites.jarOf(HookSafety.class.getProtectionDomain());

    /** Not from PZ Butter's own jar (add-ons are other jars: they get the net too, which changes nothing for hooks that never throw). */
    static boolean thirdParty(Class<?> c) {
        Path p = ModCallSites.jarOf(c.getProtectionDomain());
        return p != null && !p.equals(SELF);
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> RuntimeException sneaky(Throwable t) throws T { throw (T) t; }

    /** ZombieBuddy's Instrumentation, except that a redefinition of a hook class also carries addSuppress. */
    static final class Redefining implements Instrumentation {
        private final Instrumentation d;

        Redefining(Instrumentation d) { this.d = d; }

        @Override public void redefineClasses(ClassDefinition... defs) throws ClassNotFoundException, java.lang.instrument.UnmodifiableClassException {
            ClassDefinition[] out = new ClassDefinition[defs.length];
            for (int i = 0; i < defs.length; i++) {
                byte[] n = null;
                try { n = addSuppress(defs[i].getDefinitionClassFile()); } catch (Throwable t) { guard.fail(t); }
                out[i] = n == null ? defs[i] : new ClassDefinition(defs[i].getDefinitionClass(), n);
            }
            d.redefineClasses(out);
        }

        @Override public void addTransformer(ClassFileTransformer t, boolean canRetransform) { d.addTransformer(t, canRetransform); }
        @Override public void addTransformer(ClassFileTransformer t) { d.addTransformer(t); }
        @Override public boolean removeTransformer(ClassFileTransformer t) { return d.removeTransformer(t); }
        @Override public boolean isRetransformClassesSupported() { return d.isRetransformClassesSupported(); }
        @Override public void retransformClasses(Class<?>... cs) throws java.lang.instrument.UnmodifiableClassException { d.retransformClasses(cs); }
        @Override public boolean isRedefineClassesSupported() { return d.isRedefineClassesSupported(); }
        @Override public boolean isModifiableClass(Class<?> c) { return d.isModifiableClass(c); }
        @Override @SuppressWarnings("rawtypes") public Class[] getAllLoadedClasses() { return d.getAllLoadedClasses(); }
        @Override @SuppressWarnings("rawtypes") public Class[] getInitiatedClasses(ClassLoader l) { return d.getInitiatedClasses(l); }
        @Override public long getObjectSize(Object o) { return d.getObjectSize(o); }
        @Override public void appendToBootstrapClassLoaderSearch(JarFile j) { d.appendToBootstrapClassLoaderSearch(j); }
        @Override public void appendToSystemClassLoaderSearch(JarFile j) { d.appendToSystemClassLoaderSearch(j); }
        @Override public boolean isNativeMethodPrefixSupported() { return d.isNativeMethodPrefixSupported(); }
        @Override public void setNativeMethodPrefix(ClassFileTransformer t, String prefix) { d.setNativeMethodPrefix(t, prefix); }
        @Override public void redefineModule(Module m, Set<Module> reads, java.util.Map<String, Set<Module>> exports, java.util.Map<String, Set<Module>> opens,
                                             Set<Class<?>> uses, java.util.Map<Class<?>, List<Class<?>>> provides) { d.redefineModule(m, reads, exports, opens, uses, provides); }
        @Override public boolean isModifiableModule(Module m) { return d.isModifiableModule(m); }
    }
}
