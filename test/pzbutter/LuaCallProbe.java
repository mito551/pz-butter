package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeModel;
import java.lang.classfile.MethodModel;
import java.lang.constant.ConstantDescs;
import java.util.Map;
import java.util.Set;

/**
 * Cheat-ladder probes for the F-015 hunt (findings/2026-12-18-hunt-luacall.md): -Dpzb.probe=a,b empties void methods of
 * the game's Coroutine so LuaBench can size one stage of a Lua call at a time. Results may be wrong; only the time counts.
 */
final class LuaCallProbe {
    private LuaCallProbe() {}

    /** probe name -> Coroutine method emptied. */
    static final Map<String, String> COROUTINE = Map.of(
        "noclear", "stackClear",            // the register nulling on shrink (RETURN) and missing params
        "nocfclear", "callFrameStackClear", // nulling closure/javaFunction of popped frames
        "noupval", "closeUpvalues");        // the upvalue scan on RETURN

    static byte[] apply(String className, byte[] b) {
        String p = System.getProperty("pzb.probe", "");
        if (p.isEmpty() || !className.equals("se.krka.kahlua.vm.Coroutine")) return b;
        Set<String> empty = new java.util.HashSet<>();
        for (String s : p.split(",")) { String m = COROUTINE.get(s.trim()); if (m != null) empty.add(m); }
        if (empty.isEmpty()) return b;
        ClassFile cf = ClassFile.of();
        ClassModel cm = cf.parse(b);
        return cf.transformClass(cm, ClassTransform.transformingMethods(
            (MethodModel m) -> empty.contains(m.methodName().stringValue()) && m.methodTypeSymbol().returnType().equals(ConstantDescs.CD_void),
            (mb, me) -> { if (me instanceof CodeModel) mb.withCode(cb -> cb.return_()); else mb.with(me); }));
    }
}
