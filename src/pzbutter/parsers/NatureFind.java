package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.List;
import zombie.erosion.obj.ErosionObj;

/**
 * natureFindFast (audit S-10): NatureGeneric.replaceExistingObject finds the erosion object that knows a sprite name with
 * objs.stream().filter(o -> o.getEntry(name) != null).findFirst().orElse(null), once per grass tile of every chunk that loads.
 * That chain becomes {@link #find}, the same first-match scan without the stream, the lambda and the Optional.
 */
public final class NatureFind {
    private NatureFind() {}

    static final String CLS = "zombie/erosion/categories/NatureGeneric";

    private static final java.util.concurrent.atomic.LongAdder WORK = Work.counter("natureFindFast");

    /** The first object whose getEntry(name) is not null, or null. */
    public static ErosionObj find(List<ErosionObj> objs, String name) {
        WORK.increment();
        for (int i = 0, n = objs.size(); i < n; i++) {
            ErosionObj o = objs.get(i);
            if (o.getEntry(name) != null) return o;
        }
        return null;
    }

    private static boolean is(CodeElement e, String name) { return e instanceof InvokeInstruction i && i.name().equalsString(name); }

    /** Null unless the class holds exactly one findFirst (a changed game runs stock). */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(bytes, CLS);
        if (m == null || Rewrites.count(m, e -> is(e, "findFirst")) != 1 || Rewrites.count(m, e -> is(e, "stream")) != 1 || Rewrites.count(m, e -> is(e, "filter")) != 1 || Rewrites.count(m, e -> is(e, "orElse")) != 1) return pzbutter.Miss.because("NatureFind.rewrite: m == null || Rewrites.count(m, e -> is(e, \"findFirst\")) != 1 || Rewrites.count(m, e -> is(");
        ClassDesc me = ClassDesc.of("pzbutter.NatureFind");
        ClassDesc obj = ClassDesc.of("zombie.erosion.obj.ErosionObj");
        MethodTypeDesc t = MethodTypeDesc.of(obj, ConstantDescs.CD_List, ConstantDescs.CD_String);
        // [list.stream() , name , invokedynamic , filter , findFirst , aconst_null , orElse] -> [list , name , find]
        return Rewrites.apply(m, loader, null, new CodeTransform() {
            boolean inChain, afterFindFirst;   // inChain: from the class's one stream() to its one findFirst()
            @Override public void accept(java.lang.classfile.CodeBuilder cb, CodeElement e) {
                boolean skipNull = afterFindFirst && e instanceof java.lang.classfile.instruction.ConstantInstruction c && c.opcode() == Opcode.ACONST_NULL;
                afterFindFirst = false;
                if (skipNull) return;
                if (is(e, "stream")) { inChain = true; return; }
                if (inChain && (e instanceof InvokeDynamicInstruction || is(e, "filter"))) return;   // string concatenations elsewhere stay
                if (is(e, "findFirst")) { inChain = false; afterFindFirst = true; return; }
                if (is(e, "orElse")) { cb.invokestatic(me, "find", t); return; }
                cb.with(e);
            }
        });
    }
}
