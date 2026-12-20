package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/**
 * cutawayNoRegex (audit S-09): IsoGridSquare.DoCutawayShaderSprite takes the number after the last '_' of a tile name with
 * String.replaceAll("(.*)_", ""), which compiles a Pattern on every medical or roof cutaway tile. Its replaceAll calls become
 * {@link #replaceAll}, which answers that one pattern with lastIndexOf and hands every other pattern to the stock call.
 */
public final class RegexSwap {
    private RegexSwap() {}

    static final String CLS = "zombie/iso/IsoGridSquare";

    /** Same result as s.replaceAll(regex, repl). Public: the rewritten class calls it. */
    public static String replaceAll(String s, String regex, String repl) {
        if (repl.isEmpty() && "(.*)_".equals(regex) && s.indexOf('\n') < 0 && s.indexOf('\r') < 0
            && s.indexOf('\u0085') < 0 && s.indexOf('\u2028') < 0 && s.indexOf('\u2029') < 0) {
            int i = s.lastIndexOf('_');
            return i < 0 ? s : s.substring(i + 1);   // greedy (.*)_ ends at the last '_'; the rest of the string is kept
        }
        return s.replaceAll(regex, repl);
    }

    private static boolean isReplaceAll(CodeElement e) {
        return e instanceof InvokeInstruction i && i.opcode() == Opcode.INVOKEVIRTUAL && i.owner().asInternalName().equals("java/lang/String")
            && i.name().equalsString("replaceAll");
    }

    /** Null when the class has no replaceAll call (changed game). */
    static byte[] rewrite(byte[] bytes, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(bytes);
        if (!m.thisClass().asInternalName().equals(CLS)) return null;
        boolean any = m.methods().stream().anyMatch(mm -> mm.code().isPresent() && mm.code().get().elementList().stream().anyMatch(RegexSwap::isReplaceAll));
        if (!any) return null;
        ClassDesc me = ClassDesc.of("pzbutter.RegexSwap");
        MethodTypeDesc t = MethodTypeDesc.of(ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String, ConstantDescs.CD_String);
        CodeTransform ct = (cb, e) -> { if (isReplaceAll(e)) cb.invokestatic(me, "replaceAll", t); else cb.with(e); };
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(ct));
    }
}
