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
    public static final Guard guard = Guard.auto("lightCheckFast");
    /** Immutable per-call snapshot: lock-free reads in has() eliminate per-check synchronized overhead. */
    private static final class Snap {
        final Object[] arr;
        final int len, mask;
        final boolean linear, hasNull;
        Snap(Object[] arr, int len, int mask, boolean linear, boolean hasNull) {
            this.arr = arr; this.len = len; this.mask = mask; this.linear = linear; this.hasNull = hasNull;
        }
    }
    private static final Snap EMPTY = new Snap(new Object[0], 0, 0, true, false);
    private static volatile Snap cur;
    private static final java.util.concurrent.atomic.LongAdder WORK = Work.counter("lightCheckFast");

    static { WorldExit.join("lightCheckFast", LightCheckFast::reset); }   // the set holds lights, each holding its chunk

    /** Start of checkLights: the set of the last call is stale. */
    public static void reset() {
        cur = null;
    }

    private static Snap build(List<?> list) {
        Object[] arr = list.toArray();
        int n = arr.length;
        if (n == 0) { cur = EMPTY; return EMPTY; }
        if (n <= 8) {
            Snap s = new Snap(arr, n, 0, true, false);
            cur = s;
            return s;
        }
        int cap = Integer.highestOneBit(Math.max(16, n * 2) - 1) << 1;
        int m = cap - 1;
        Object[] t = new Object[cap];
        boolean hasNull = false;
        for (int i = 0; i < n; i++) {
            Object x = arr[i];
            if (x == null) { hasNull = true; continue; }
            int h = System.identityHashCode(x);
            int slot = (h ^ (h >>> 16)) & m;
            while (t[slot] != null && t[slot] != x) slot = (slot + 1) & m;
            t[slot] = x;
        }
        Snap s = new Snap(t, n, m, false, hasNull);
        cur = s;
        return s;
    }

    /** {@code list.contains(o)} for a list this call does not change. */
    public static boolean has(List<?> list, Object o) {
        if (!guard.on) return list.contains(o);
        Snap s = cur;
        if (s == null) {
            WORK.increment();
            s = build(list);
        }
        if (s.linear) {
            Object[] a = s.arr;
            for (int i = 0, n = s.len; i < n; i++) if (a[i] == o) return true;
            return false;
        }
        if (o == null) return s.hasNull;
        Object[] t = s.arr;
        int m = s.mask;
        int h = System.identityHashCode(o);
        int slot = (h ^ (h >>> 16)) & m;
        Object e = t[slot];
        if (e == o) return true;
        while (e != null) {
            slot = (slot + 1) & m;
            e = t[slot];
            if (e == o) return true;
        }
        return false;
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
