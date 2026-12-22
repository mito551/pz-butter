package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.Opcode;

/**
 * luaFrameKeep (F-015): on every Lua RETURN, Coroutine.setCallFrameStackTop calls callFrameStackClear, which nulls the popped frames'
 * closure and javaFunction. Nothing reads a frame above callFrameTop (stack traces, getParent*, stackCopy all stop at the top), and
 * pushNewCallFrame's LuaCallFrame.setup writes both fields again before the frame is used, so the nulling only frees those two objects
 * for the GC sooner. This empties it: a popped frame keeps its two references until the frame is reused or the coroutine dies.
 * ponytail: retention is bounded by the deepest call stack each live coroutine reached (one closure per frame slot).
 */
final class LuaFrameKeep {
    private LuaFrameKeep() {}

    static final String COROUTINE = "se/krka/kahlua/vm/Coroutine", FRAME = "se/krka/kahlua/vm/LuaCallFrame";

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(COROUTINE)) return pzbutter.Miss.because("LuaFrameKeep.rewrite: !m.thisClass().asInternalName().equals(COROUTINE)");
        var mm = Rewrites.method(m, "callFrameStackClear", "(II)V");
        if (mm == null || mm.code().isEmpty()) return pzbutter.Miss.because("LuaFrameKeep.rewrite: mm == null || mm.code().isEmpty()");
        int nulls = 0;
        for (var e : mm.code().get().elementList()) {
            if (e instanceof InvokeInstruction) return pzbutter.Miss.because("LuaFrameKeep.rewrite: e instanceof InvokeInstruction");   // stock body calls nothing
            if (e instanceof FieldInstruction f && f.opcode() == Opcode.PUTFIELD) {
                String n = f.name().stringValue();
                if (!f.owner().asInternalName().equals(FRAME) || !(n.equals("closure") || n.equals("javaFunction"))) return pzbutter.Miss.because("LuaFrameKeep.rewrite: !f.owner().asInternalName().equals(FRAME) || !(n.equals(\"closure\") || n.equals(\"javaFuncti");
                nulls++;
            }
        }
        if (nulls != 2) return pzbutter.Miss.because("LuaFrameKeep.rewrite: nulls != 2");   // stock: closure = null, javaFunction = null; anything else is another shape
        return FastTransform.replaceBody(m, loader, "callFrameStackClear", "(II)V", cb -> cb.return_());
    }
}
