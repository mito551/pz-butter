package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.instruction.InvokeInstruction;

/**
 * F-028: Viewpoint's table read (without pz-luajit it answers every Lua read whose key is not a number) looks a key up a second time when the
 * first look found nothing and the table has a metatable: only a stored null could make the second look differ. A Lua table never holds one:
 * KahluaTableImpl.rawset, its only writer, removes the key instead. The second look is taken as "not there".
 * Off for a comparison: {@code -Dpzbutter.vp.tableMissOnce=false}.
 */
final class VpTableMiss {
    private VpTableMiss() {}

    static final String CLS = "viewpoint/game/TableReads";

    private static boolean map(CodeElement e, String name) {
        return e instanceof InvokeInstruction i && i.owner().asInternalName().equals("java/util/Map") && i.name().equalsString(name);
    }

    private static boolean read(java.lang.classfile.MethodModel m) { return m.methodName().equalsString("rawget"); }

    /** Null unless rawget has one get and, after it, one containsKey, or when already rewritten. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        if ("false".equalsIgnoreCase(System.getProperty("pzbutter.vp.tableMissOnce"))) return Miss.because("VpTableMiss.rewrite: switched off");
        ClassModel m = Rewrites.parseAs(bytes, CLS);
        if (m == null) return Miss.because("VpTableMiss.rewrite: m == null");
        StringBuilder looks = new StringBuilder();
        for (var mm : m.methods()) if (read(mm) && mm.code().isPresent())
            for (var e : mm.code().get().elementList()) looks.append(map(e, "get") ? "g" : map(e, "containsKey") ? "c" : "");
        if (!looks.toString().equals("gc")) return Miss.because("VpTableMiss.rewrite: another shape");
        return Rewrites.apply(m, loader, VpTableMiss::read, (cb, e) -> {
            if (map(e, "containsKey")) cb.pop2().iconst_0();
            else cb.with(e);
        });
    }
}
