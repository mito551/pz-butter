package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.DirectMethodHandleDesc;
import java.lang.constant.DynamicCallSiteDesc;
import java.lang.constant.MethodHandleDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.CallSite;
import java.lang.invoke.ConstantCallSite;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import zombie.characters.ecs.ECSComponent;
import zombie.characters.ecs.ECSEntity;

/**
 * ecsLookupFast: ECSComponent.getECSClass(Class) answered from a per-class memo; ECSEntity's cast helper call is a plain
 * isInstance test; and (Plan 33 B1) every lookup written with a literal component class is an invokedynamic site that works
 * out the class's root once.
 */
public final class EcsFast {
    private EcsFast() {}

    private static final ClassValue<Class<?>> ROOT = new ClassValue<>() {
        @Override protected Class<?> computeValue(Class<?> c) {
            Class<?> last = null;
            for (Class<?> k = c; k != null && k != zombie.characters.ecs.ECSComponent.class; k = k.getSuperclass()) last = k;   // the game's own loop
            return last == null ? void.class : last;   // ClassValue cannot hold null
        }
    };

    /** What zombie.util.Type.tryCastTo answers, without the second (cast) test. */
    public static Object castOrNull(Object o, Class<?> type) { return type.isInstance(o) ? o : null; }

    // ---- the literal-class call sites ----

    /** The game classes with a literal-class lookup (jar scan, 42.22). */
    static final String[] SITE_CLASSES = {"zombie/characters/ecs/ECSEntity", "zombie/characters/IsoGameCharacter", "zombie/characters/IsoPlayer",
        "zombie/characters/IsoZombie", "zombie/iso/IsoMovingObject", "zombie/characters/CharacterInputComponentEntity", "zombie/input/AimingReticle"};

    private static final MethodType SITE = MethodType.methodType(ECSComponent.class, ECSEntity.class);
    private static final DirectMethodHandleDesc BSM = MethodHandleDesc.ofMethod(DirectMethodHandleDesc.Kind.STATIC,
        ClassDesc.of("pzbutter.EcsFast"), "bootstrap",
        MethodTypeDesc.of(ClassDesc.of("java.lang.invoke.CallSite"), ConstantDescs.CD_MethodHandles_Lookup, ConstantDescs.CD_String,
            ConstantDescs.CD_MethodType, ConstantDescs.CD_Class));
    private static final MethodTypeDesc SITE_DESC = MethodTypeDesc.of(ClassDesc.of("zombie.characters.ecs.ECSComponent"), ClassDesc.of("zombie.characters.ecs.ECSEntity"));
    private static final ClassDesc SELF_DESC = ClassDesc.of("pzbutter.EcsFast");
    private static final MethodTypeDesc CAST_DESC = MethodTypeDesc.of(ConstantDescs.CD_Object, ConstantDescs.CD_Object, ConstantDescs.CD_Class);

    /**
     * Bootstrap of a rewritten {@code entity.tryGetECSComponent(Literal.class)} or {@code getECSComponent}: a constant site holding
     * the literal and its root. {@code name} is the stock method, which still answers whenever there is nothing to return.
     */
    public static CallSite bootstrap(MethodHandles.Lookup caller, String name, MethodType type, Class<?> literal) throws ReflectiveOperationException {
        MethodHandles.Lookup here = MethodHandles.lookup();
        @SuppressWarnings({"unchecked", "rawtypes"})
        Class<?> root = ECSComponent.getECSClass((Class) literal);
        boolean must = name.equals("getECSComponent");
        MethodHandle h;
        if (root == literal) {
            h = MethodHandles.insertArguments(here.findStatic(EcsFast.class, must ? "mustSame" : "trySame",
                MethodType.methodType(ECSComponent.class, Class.class, ECSEntity.class)), 0, root);
        } else {
            h = MethodHandles.insertArguments(here.findStatic(EcsFast.class, must ? "mustSub" : "trySub",
                MethodType.methodType(ECSComponent.class, Class.class, Class.class, ECSEntity.class)), 0, root, literal);
        }
        String fieldName = cachedFieldFor(root);
        if (fieldName != null) {
            try {   // the fields ecsLookupFast adds to IsoGameCharacter; without them, the map as for every other component
                Class<?> character = zombie.characters.IsoGameCharacter.class;
                MethodHandle get = here.findGetter(character, fieldName, root).asType(MethodType.methodType(ECSComponent.class, Object.class));
                MethodHandle set = here.findSetter(character, fieldName, root).asType(MethodType.methodType(void.class, Object.class, ECSComponent.class));
                if (root == literal) {
                    h = MethodHandles.insertArguments(here.findStatic(EcsFast.class, "cachedSame",
                        MethodType.methodType(ECSComponent.class, MethodHandle.class, MethodHandle.class, MethodHandle.class, ECSEntity.class)), 0, get, set, h);
                } else {
                    h = MethodHandles.insertArguments(here.findStatic(EcsFast.class, "cachedSub",
                        MethodType.methodType(ECSComponent.class, MethodHandle.class, MethodHandle.class, MethodHandle.class, Class.class, ECSEntity.class)), 0, get, set, h, literal);
                }
            } catch (NoSuchFieldException ignored) {}
        }
        return new ConstantCallSite(h.asType(type));
    }

    private static String cachedFieldFor(Class<?> root) {
        if (root == zombie.characters.component.StateMachineComponent.class) return "pzb$sm";
        if (root == zombie.characters.component.FrameKeeperComponent.class) return "pzb$fk";
        if (root == zombie.characters.component.NetworkComponent.class) return "pzb$net";
        if (root == zombie.characters.component.AIComponent.class) return "pzb$ai";
        return null;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static ECSComponent trySame(Class<?> root, ECSEntity e) {
        HashMap<?, ?> map = e.getECSComponentMap();
        if (map == null) return e.tryGetECSComponent((Class) root);
        Object c = map.get(root);
        return root.isInstance(c) ? (ECSComponent) c : null;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static ECSComponent mustSame(Class<?> root, ECSEntity e) {
        HashMap<?, ?> map = e.getECSComponentMap();
        if (map != null) {
            Object c = map.get(root);
            if (root.isInstance(c)) return (ECSComponent) c;
        }
        return e.getECSComponent((Class) root);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static ECSComponent trySub(Class<?> root, Class<?> literal, ECSEntity e) {
        HashMap<?, ?> map = e.getECSComponentMap();
        if (map == null) return e.tryGetECSComponent((Class) literal);
        Object c = map.get(root);
        return literal.isInstance(c) ? (ECSComponent) c : null;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static ECSComponent mustSub(Class<?> root, Class<?> literal, ECSEntity e) {
        HashMap<?, ?> map = e.getECSComponentMap();
        if (map != null) {
            Object c = map.get(root);
            if (literal.isInstance(c)) return (ECSComponent) c;
        }
        return e.getECSComponent((Class) literal);
    }

    /** The character's cached root component while still owned by this character, else falls back to map and populates the field. */
    static ECSComponent cachedSame(MethodHandle get, MethodHandle set, MethodHandle map, ECSEntity e) throws Throwable {
        if (e instanceof zombie.characters.IsoGameCharacter) {
            ECSComponent c = (ECSComponent) get.invokeExact((Object) e);
            if (c != null && c.getECSOwnerEntity() == e) return c;
            ECSComponent found = (ECSComponent) map.invokeExact(e);
            if (found != null) set.invokeExact((Object) e, found);
            return found;
        }
        return (ECSComponent) map.invokeExact(e);
    }

    /** Subclass lookup (e.g. NetworkZombieComponent on pzb$net): checks cached root field and narrows with literal.isInstance. */
    static ECSComponent cachedSub(MethodHandle get, MethodHandle set, MethodHandle map, Class<?> literal, ECSEntity e) throws Throwable {
        if (e instanceof zombie.characters.IsoGameCharacter) {
            ECSComponent c = (ECSComponent) get.invokeExact((Object) e);
            if (c != null && c.getECSOwnerEntity() == e) {
                if (literal.isInstance(c)) return c;
            }
            ECSComponent found = (ECSComponent) map.invokeExact(e);
            if (found != null) set.invokeExact((Object) e, found);
            return found;
        }
        return (ECSComponent) map.invokeExact(e);
    }

    private static final String ENTITY = "zombie/characters/ecs/ECSEntity", RESULT = "(Ljava/lang/Class;)Lzombie/characters/ecs/ECSComponent;";
    private static final byte[] NEEDLE_ECS = "ECSComponent".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] NEEDLE_CAST = "tryCastTo".getBytes(StandardCharsets.US_ASCII);

    /** Fast raw-byte scan to reject classes whose constant pool never mentions ECSComponent / tryCastTo before full ClassFile.parse. */
    private static boolean containsAscii(byte[] data, byte[] needle) {
        int n = data.length, m = needle.length;
        if (n < m) return false;
        byte first = needle[0];
        int limit = n - m;
        for (int i = 0; i <= limit; i++) {
            if (data[i] != first) continue;
            int j = 1;
            while (j < m && data[i + j] == needle[j]) j++;
            if (j == m) return true;
        }
        return false;
    }

    private static boolean methodMatches(MethodModel x, boolean entity) {
        if (x.code().isEmpty()) return false;
        CodeElement before = null;
        for (var e : x.code().get()) {
            if (isLookup(e) && literal(before) != null || entity && isCast(e)) return true;
            before = e;
        }
        return false;
    }

    /** Replaces each literal-class lookup (and, in ECSEntity itself, the cast helper call). Null when the class has neither. */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        if (!containsAscii(classFile, NEEDLE_ECS) && !containsAscii(classFile, NEEDLE_CAST)) {
            return pzbutter.Miss.because("EcsFast.rewrite: !any");
        }
        var m = ClassFile.of().parse(classFile);
        boolean entity = m.thisClass().asInternalName().equals(ENTITY);
        java.util.IdentityHashMap<MethodModel, Boolean> dirty = null;
        for (var x : m.methods()) {
            if (methodMatches(x, entity)) {
                if (dirty == null) dirty = new java.util.IdentityHashMap<>();
                dirty.put(x, Boolean.TRUE);
            }
        }
        if (dirty == null) return pzbutter.Miss.because("EcsFast.rewrite: !any");
        final var targets = dirty;
        CodeTransform ct = CodeTransform.ofStateful(() -> new CodeTransform() {
            CodeElement held;   // a class literal not yet written: the next element decides what becomes of it
            @Override public void accept(java.lang.classfile.CodeBuilder cb, CodeElement e) {
                if (held != null) {
                    ClassDesc lit = literal(held);
                    if (isLookup(e)) {
                        cb.invokedynamic(DynamicCallSiteDesc.of(BSM, ((InvokeInstruction) e).name().stringValue(), SITE_DESC, lit));
                        held = null;
                        return;
                    }
                    cb.with(held);
                    held = null;
                }
                if (literal(e) != null) held = e;
                else if (entity && isCast(e)) cb.invokestatic(SELF_DESC, "castOrNull", CAST_DESC);
                else cb.with(e);
            }
        });
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(targets::containsKey, ct));
    }

    private static ClassDesc literal(CodeElement e) {
        return e instanceof ConstantInstruction c && c.constantValue() instanceof ClassDesc d ? d : null;
    }

    private static boolean isLookup(CodeElement e) {
        return e instanceof InvokeInstruction i && (i.name().equalsString("tryGetECSComponent") || i.name().equalsString("getECSComponent"))
            && i.type().equalsString(RESULT);
    }

    private static boolean isCast(CodeElement e) {
        return e instanceof InvokeInstruction i && i.owner().asInternalName().equals("zombie/util/Type") && i.name().equalsString("tryCastTo");
    }

    /** The same answer as the game's ECSComponent.getECSClass(Class). */
    public static Class<?> root(Class<?> c) {
        if (c == null) return null;
        Class<?> r = ROOT.get(c);
        return r == void.class ? null : r;
    }
}
