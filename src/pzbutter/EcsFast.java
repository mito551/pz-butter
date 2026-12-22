package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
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

    /**
     * Bootstrap of a rewritten {@code entity.tryGetECSComponent(Literal.class)} or {@code getECSComponent}: a constant site holding
     * the literal and its root. {@code name} is the stock method, which still answers whenever there is nothing to return.
     */
    public static CallSite bootstrap(MethodHandles.Lookup caller, String name, MethodType type, Class<?> literal) throws ReflectiveOperationException {
        MethodHandles.Lookup here = MethodHandles.lookup();
        @SuppressWarnings({"unchecked", "rawtypes"})
        Class<?> root = ECSComponent.getECSClass((Class) literal);
        boolean must = name.equals("getECSComponent");
        MethodHandle h = MethodHandles.insertArguments(here.findStatic(EcsFast.class, "component",
            MethodType.methodType(ECSComponent.class, Class.class, Class.class, boolean.class, ECSEntity.class)), 0, root, literal, must);
        if (literal == zombie.characters.component.StateMachineComponent.class) {
            try {   // the field ecsLookupFast adds to IsoGameCharacter; without it, the map as for every other component
                Class<?> character = zombie.characters.IsoGameCharacter.class;
                MethodHandle field = here.findGetter(character, "pzb$sm", literal).asType(MethodType.methodType(Object.class, Object.class));
                h = MethodHandles.insertArguments(here.findStatic(EcsFast.class, "stateMachine",
                    MethodType.methodType(ECSComponent.class, MethodHandle.class, MethodHandle.class, ECSEntity.class)), 0, field, h);
            } catch (NoSuchFieldException ignored) {}
        }
        return new ConstantCallSite(h.asType(type));
    }

    /** The game's lookup with the root known: the map entry when it is of the asked class. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    static ECSComponent component(Class<?> root, Class<?> literal, boolean must, ECSEntity e) {
        java.util.Map<?, ?> map = e.getECSComponentMap();
        Object c = map == null ? null : map.get(root);
        if (literal.isInstance(c)) return (ECSComponent) c;
        if (map != null && !must) return null;
        return must ? e.getECSComponent((Class) literal) : e.tryGetECSComponent((Class) literal);   // throws as stock does
    }

    /** The character's cached component while it is still the character's, else the map. */
    static ECSComponent stateMachine(MethodHandle field, MethodHandle map, ECSEntity e) throws Throwable {
        if (e instanceof zombie.characters.IsoGameCharacter && (Object) field.invokeExact((Object) e) instanceof ECSComponent c
                && c.getECSOwnerEntity() == e) return c;
        return (ECSComponent) map.invoke(e);
    }

    private static final String ENTITY = "zombie/characters/ecs/ECSEntity", RESULT = "(Ljava/lang/Class;)Lzombie/characters/ecs/ECSComponent;";

    /** Replaces each literal-class lookup (and, in ECSEntity itself, the cast helper call). Null when the class has neither. */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        var m = ClassFile.of().parse(classFile);
        boolean entity = m.thisClass().asInternalName().equals(ENTITY);
        boolean any = false;
        for (var x : m.methods()) {
            if (x.code().isEmpty()) continue;
            CodeElement before = null;
            for (var e : x.code().get()) {
                if (isLookup(e) && literal(before) != null || entity && isCast(e)) any = true;
                before = e;
            }
        }
        if (!any) return pzbutter.Miss.because("EcsFast.rewrite: !any");
        CodeTransform ct = CodeTransform.ofStateful(() -> new CodeTransform() {
            CodeElement held;   // a class literal not yet written: the next element decides what becomes of it
            @Override public void accept(java.lang.classfile.CodeBuilder cb, CodeElement e) {
                if (held != null) {
                    ClassDesc lit = literal(held);
                    if (isLookup(e)) {
                        DirectMethodHandleDesc bsm = MethodHandleDesc.ofMethod(DirectMethodHandleDesc.Kind.STATIC, ClassDesc.of("pzbutter.EcsFast"), "bootstrap",
                            MethodTypeDesc.of(ClassDesc.of("java.lang.invoke.CallSite"), ConstantDescs.CD_MethodHandles_Lookup, ConstantDescs.CD_String,
                                ConstantDescs.CD_MethodType, ConstantDescs.CD_Class));
                        cb.invokedynamic(DynamicCallSiteDesc.of(bsm, ((InvokeInstruction) e).name().stringValue(),
                            MethodTypeDesc.of(ClassDesc.of("zombie.characters.ecs.ECSComponent"), ClassDesc.of("zombie.characters.ecs.ECSEntity")), lit));
                        held = null;
                        return;
                    }
                    cb.with(held);
                    held = null;
                }
                if (literal(e) != null) held = e;
                else if (entity && isCast(e)) cb.invokestatic(ClassDesc.of("pzbutter.EcsFast"), "castOrNull",
                    MethodTypeDesc.of(ConstantDescs.CD_Object, ConstantDescs.CD_Object, ConstantDescs.CD_Class));
                else cb.with(e);
            }
        });
        return FastTransform.classFile(loader).transformClass(m, java.lang.classfile.ClassTransform.transformingMethodBodies(ct));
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
