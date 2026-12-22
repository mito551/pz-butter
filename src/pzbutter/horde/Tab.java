package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import se.krka.kahlua.j2se.KahluaTableImpl;
import zombie.core.Core;

/** Reading a Lua table: the game looks the key up twice (containsKey, then get); here once. The same answer. */
public final class Tab {
    private Tab() {}

    public static final Object NO = new Object();

    /** Cached from Settings.flag("hordeTab") in HordeCore.init() and Sched.gates() so rawget never queries Settings. */
    public static volatile boolean on;

    public static void refresh() { on = pzbutter.Settings.flag("hordeTab") && !pzbutter.LuajitCoord.active(); }

    /** NO = let the game's code look. Iterative over KahluaTableImpl metatables to avoid recursive rawget re-entry. */
    public static Object get(KahluaTableImpl t, Object k) {
        if (!on || k == null || Core.debug) return NO;
        for (int depth = 0; depth < 64; depth++) {
            if (t.reloadReplace != null) return depth == 0 ? NO : t.rawget(k);
            Object v = t.delegate.get(k);
            if (v != null) return v;
            var mt = t.metatable;
            if (mt == null) return null;
            if (t.delegate.containsKey(k)) return null;
            if (!(mt instanceof KahluaTableImpl next)) return mt.rawget(k);
            t = next;
        }
        return NO;
    }

    /** At the start of rawget(Object): r=Tab.get(this,k); if(r!=NO) return r; */
    public static byte[] patch(byte[] cf, ClassLoader loader) {
        try {
            var m = java.lang.classfile.ClassFile.of().parse(cf);
            if (!m.thisClass().asInternalName().equals("se/krka/kahlua/j2se/KahluaTableImpl")) return pzbutter.Miss.because("Tab.patch: !m.thisClass().asInternalName().equals(\"se/krka/kahlua/j2se/KahluaTableImpl\")");
            var me = java.lang.constant.ClassDesc.of("pzbutter.horde.Tab");
            var O = java.lang.constant.ConstantDescs.CD_Object;
            var T = java.lang.constant.ClassDesc.of("se.krka.kahlua.j2se.KahluaTableImpl");
            var get = java.lang.constant.MethodTypeDesc.of(O, T, O);
            int[] n = {0};
            return pzbutter.FastTransform.classFile(loader).transformClass(m, java.lang.classfile.ClassTransform.transformingMethodBodies(
                x -> x.methodName().equalsString("rawget") && x.methodType().equalsString("(Ljava/lang/Object;)Ljava/lang/Object;"),
                java.lang.classfile.CodeTransform.ofStateful(() -> new java.lang.classfile.CodeTransform() {
                    public void atStart(java.lang.classfile.CodeBuilder c) {
                        int s = c.allocateLocal(java.lang.classfile.TypeKind.REFERENCE);
                        var go = c.newLabel();
                        c.aload(0).aload(1).invokestatic(me, "get", get).astore(s)
                            .aload(s).getstatic(me, "NO", O).if_acmpeq(go).aload(s).areturn().labelBinding(go);
                        n[0]++;
                    }

                    public void accept(java.lang.classfile.CodeBuilder c, java.lang.classfile.CodeElement e) { c.with(e); }
                })));
        } catch (Throwable t) {
            if (System.getProperty("pzb.dbg") != null) t.printStackTrace();
            return pzbutter.Miss.because("Tab.patch: catch (Throwable t)");
        }
    }
}
