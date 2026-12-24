package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.IdentityHashMap;
import java.util.List;

/**
 * lightCheckFast (audit R-12, light half): LightingJNI.checkLights prunes its list of lights known to the lighting library with
 * {@code lights.contains(x)} on the synchronized lamppost Stack, once per known light: N x M scans each taking the stack lock. The
 * Stack is not changed by that loop, so the answer comes from an identity set of it, built on the first question of a call
 * (IsoLightSource has no equals, so contains is identity).
 */
@On(Threads.Kind.ANY)
public final class LightCheckFast {
    private LightCheckFast() {}

    static final String CLS = "zombie/iso/LightingJNI";
    public static final Guard guard = new Guard("lightCheckFast");
    private static final IdentityHashMap<Object, Boolean> set = new IdentityHashMap<>();
    private static boolean built;
    private static final java.util.concurrent.atomic.LongAdder WORK = Work.counter("lightCheckFast");

    @Guarded("guard")
    public static void init() { guard.arm(); WorldExit.join("lightCheckFast", LightCheckFast::reset); }   // the set holds lights, each holding its chunk

    /** Start of checkLights: the set of the last call is stale. */
    public static synchronized void reset() { built = false; set.clear(); }

    /** {@code list.contains(o)} for a list this call does not change. */
    public static synchronized boolean has(List<?> list, Object o) {
        if (!guard.on) return list.contains(o);
        WORK.increment();
        if (!built) { set.clear(); for (Object x : list.toArray()) set.put(x, Boolean.TRUE); built = true; }   // toArray: one locked copy, nulls allowed
        return set.containsKey(o);
    }

    private static boolean contains(CodeElement e) {
        return e instanceof InvokeInstruction i && i.name().equalsString("contains") && i.typeSymbol().descriptorString().equals("(Ljava/lang/Object;)Z")
            && (i.owner().asInternalName().equals("java/util/Stack") || i.owner().asInternalName().equals("java/util/Vector"));
    }

    /** Null unless checkLights has exactly one Stack.contains call and is not rewritten yet. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, CLS);
        if (m == null || Rewrites.count(m, LightCheckFast::contains) != 1) return pzbutter.Miss.because("LightCheckFast.rewrite: m == null || Rewrites.count(m, LightCheckFast::contains) != 1");
        var ck = Rewrites.method(m, "checkLights", "()V");   // the one call must be in checkLights, which the transform below touches
        if (ck == null || ck.code().isEmpty() || ck.code().get().elementList().stream().noneMatch(LightCheckFast::contains)) return pzbutter.Miss.because("LightCheckFast.rewrite: ck == null || ck.code().isEmpty() || ck.code().get().elementList().stream().noneMatch(Ligh");
        ClassDesc me = ClassDesc.of("pzbutter.LightCheckFast");
        return Rewrites.apply(m, loader, x -> x.methodName().equalsString("checkLights"), new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) { cb.invokestatic(me, "reset", MethodTypeDesc.of(ConstantDescs.CD_void)); }
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (contains(e)) cb.invokestatic(me, "has", MethodTypeDesc.of(ConstantDescs.CD_boolean, ClassDesc.of("java.util.List"), ConstantDescs.CD_Object));
                else cb.with(e);
            }
        });
    }
}
