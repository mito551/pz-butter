package pzbutter;

import java.lang.classfile.Annotation;
import java.lang.classfile.AnnotationElement;
import java.lang.classfile.AnnotationValue;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.attribute.RuntimeVisibleAnnotationsAttribute;
import java.lang.constant.ClassDesc;
import java.lang.instrument.ClassDefinition;
import java.lang.instrument.Instrumentation;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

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
    private static final ClassFile CF = ClassFile.of();
    private static final byte[] ADVICE_PREFIX = "Lnet/bytebuddy/asm/Advice$OnMethod".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    private static final ThreadLocal<Boolean> inner = ThreadLocal.withInitial(() -> false);
    private static final java.util.Map<ClassLoader, net.bytebuddy.dynamic.ClassFileLocator> LOCATORS =
        java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    // ---- the two ZbTransform hooks (null: ZombieBuddy's or ByteBuddy's own code runs) ----

    public static Object transformPatchClass(Class<?> c, Instrumentation inst, int verbosity, boolean flag) {
        if (!guard.on || inner.get() || c == null || inst == null || !thirdParty(c)) return null;
        inner.set(true);
        try {
            return ZbAccess.transformPatchClass(c, new Redefining(inst), verbosity, flag);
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
            ClassLoader cl = c.getClassLoader();
            var loc = cl == null ? net.bytebuddy.dynamic.ClassFileLocator.ForClassLoader.ofBootLoader()
                : LOCATORS.computeIfAbsent(cl, net.bytebuddy.dynamic.ClassFileLocator.ForClassLoader::of);
            return net.bytebuddy.asm.Advice.to(c, loc).withExceptionHandler(Handler.LOG);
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
        if (b == null || !cpHasAdvice(b)) return pzbutter.Miss.because("HookSafety.addSuppress: !any");
        var cm = CF.parse(b);
        boolean any = cm.methods().stream().anyMatch(m -> m.findAttribute(java.lang.classfile.Attributes.runtimeVisibleAnnotations())
            .map(a -> a.annotations().stream().anyMatch(HookSafety::needsSuppress)).orElse(false));
        if (!any) return pzbutter.Miss.because("HookSafety.addSuppress: !any");
        return CF.transformClass(cm, ClassTransform.transformingMethods((mb, me) -> {
            if (me instanceof RuntimeVisibleAnnotationsAttribute a) {
                List<Annotation> out = new ArrayList<>();
                for (Annotation an : a.annotations()) out.add(needsSuppress(an) ? withSuppress(an) : an);
                mb.with(RuntimeVisibleAnnotationsAttribute.of(out));
            } else mb.with(me);
        }));
    }

    /** Zero-alloc constant-pool UTF8 scan: skips full ClassFile.parse on 99% of classes that carry no ByteBuddy advice annotation. */
    private static boolean cpHasAdvice(byte[] b) {
        int len = b.length;
        if (len < 10) return false;
        int cpCount = ((b[8] & 0xFF) << 8) | (b[9] & 0xFF);
        int pos = 10;
        byte[] pfx = ADVICE_PREFIX;
        int pfxLen = pfx.length;
        for (int i = 1; i < cpCount; i++) {
            if (pos >= len) return true;
            int tag = b[pos++] & 0xFF;
            switch (tag) {
                case 1 -> {
                    if (pos + 2 > len) return true;
                    int ulen = ((b[pos] & 0xFF) << 8) | (b[pos + 1] & 0xFF);
                    pos += 2;
                    if ((ulen == 39 || ulen == 40) && pos + ulen <= len && b[pos] == 'L' && b[pos + 1] == 'n'
                            && java.util.Arrays.equals(b, pos, pos + pfxLen, pfx, 0, pfxLen)) {
                        return true;
                    }
                    pos += ulen;
                }
                case 7, 8, 16, 19, 20 -> pos += 2;
                case 3, 4, 9, 10, 11, 12, 17, 18 -> pos += 4;
                case 5, 6 -> { pos += 8; i++; }
                case 15 -> pos += 3;
                default -> { return true; }
            }
        }
        return false;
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
    private static final java.util.Map<java.security.ProtectionDomain, Boolean> THIRD_PARTY = new java.util.concurrent.ConcurrentHashMap<>();

    /** Not from PZ Butter's own jar (add-ons are other jars: they get the net too, which changes nothing for hooks that never throw). */
    static boolean thirdParty(Class<?> c) {
        java.security.ProtectionDomain pd = c.getProtectionDomain();
        if (pd == null) return false;
        Boolean cached = THIRD_PARTY.get(pd);
        if (cached != null) return cached;
        Path p = ModCallSites.jarOf(pd);
        boolean res = p != null && !p.equals(SELF);
        THIRD_PARTY.put(pd, res);
        return res;
    }

    @SuppressWarnings("unchecked")
    private static <T extends Throwable> RuntimeException sneaky(Throwable t) throws T { throw (T) t; }

    /** ZombieBuddy's Instrumentation, except that a redefinition of a hook class also carries addSuppress. */
    static final class Redefining extends InstrumentationProxy {
        Redefining(Instrumentation d) { super(d); }

        @Override public void redefineClasses(ClassDefinition... defs) throws ClassNotFoundException, java.lang.instrument.UnmodifiableClassException {
            ClassDefinition[] out = new ClassDefinition[defs.length];
            for (int i = 0; i < defs.length; i++) {
                byte[] n = null;
                try { n = addSuppress(defs[i].getDefinitionClassFile()); } catch (Throwable t) { guard.fail(t); }
                out[i] = n == null ? defs[i] : new ClassDefinition(defs[i].getDefinitionClass(), n);
            }
            d.redefineClasses(out);
        }
    }
}
