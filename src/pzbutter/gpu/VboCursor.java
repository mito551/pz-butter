package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.classfile.instruction.ThrowInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/**
 * vboQueueFast (audit R-03, queue half): VBORenderer replays its queued runs and their objects by taking them from the front of two
 * ArrayLists, which shifts the whole list each time (quadratic in the number of runs of one flush). With the key on both lists are
 * reversed for the replay and taken from the back, then reversed again, so the order and anything left over are unchanged.
 * The GL state half of R-03 (skipping repeated state per run) is not done.
 */
@On(Threads.Kind.ANY)
public final class VboCursor {
    private VboCursor() {}

    static final String RENDERER = "zombie/core/opengl/VBORenderer", COMMANDS = "zombie/core/opengl/VBORendererCommands";
    static final String[] CLASSES = {RENDERER, COMMANDS};

    private static boolean isList(InvokeInstruction i, String name) {
        return i.owner().asInternalName().equals("java/util/ArrayList") && i.name().equalsString(name) && i.type().equalsString("()Ljava/lang/Object;");
    }

    private static boolean isReplay(InvokeInstruction i) {
        return i.owner().asInternalName().equals(COMMANDS) && i.name().equalsString("invoke") && i.type().equalsString("()V");
    }

    /** Null unless every expected anchor is present, or when already rewritten. Both classes must rewrite or neither is safe: see the test. */
    static byte[] rewrite(byte[] bytes, ClassLoader loader, String cls) {
        ClassModel m = Rewrites.parseAs(bytes, cls);
        if (m == null) return null;
        boolean renderer = cls.equals(RENDERER);
        String list = renderer ? "runs" : "objects";
        int take = 0, peek = 0, replay = 0;
        for (var mm : m.methods()) {
            if (mm.code().isEmpty()) continue;
            for (var e : mm.code().get().elementList()) if (e instanceof InvokeInstruction i) {
                if (isList(i, "removeFirst")) take++;
                if (isList(i, "getFirst")) peek++;
                if (renderer && isReplay(i)) replay++;
                if (!renderer && mm.methodName().equalsString("invoke") && i.name().equalsString("invokeCommand")) replay++;
                if (i.owner().asInternalName().equals("java/util/Collections") && i.name().equalsString("reverse")) return null;
            }
        }
        // renderer: one take (renderNextRun), one peek (startNextRun), the replay calls in flush; commands: one take (getObject), one replay loop
        if (take != 1 || peek != (renderer ? 1 : 0) || replay < 1) return null;
        ClassDesc self = ClassDesc.ofInternalName(cls), arrayList = ClassDesc.of("java.util.ArrayList"), collections = ClassDesc.of("java.util.Collections");
        MethodTypeDesc reverse = MethodTypeDesc.of(ConstantDescs.CD_void, ClassDesc.of("java.util.List"));
        MethodTypeDesc takeType = MethodTypeDesc.of(ConstantDescs.CD_Object);
        byte[] out = Rewrites.apply(m, loader, x -> x.code().isPresent(), new CodeTransform() {
            private void flip(CodeBuilder cb) { cb.aload(0).getfield(self, list, arrayList).invokestatic(collections, "reverse", reverse); }
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (e instanceof InvokeInstruction i) {
                    if (isList(i, "removeFirst")) { cb.invokevirtual(arrayList, "removeLast", takeType); return; }
                    if (isList(i, "getFirst")) { cb.invokevirtual(arrayList, "getLast", takeType); return; }
                    if (renderer && isReplay(i)) { flip(cb); cb.with(e); flip(cb); return; }
                }
                cb.with(e);
            }
        });
        if (renderer || out == null) return out;
        // VBORendererCommands.invoke: reverse its objects on entry and again on every way out (return, or the finally's rethrow)
        return Rewrites.apply(Rewrites.parseAs(out, cls), loader, x -> x.methodName().equalsString("invoke"), new CodeTransform() {
            private void flip(CodeBuilder cb) { cb.aload(0).getfield(self, list, arrayList).invokestatic(collections, "reverse", reverse); }
            @Override public void atStart(CodeBuilder cb) { flip(cb); }
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (e instanceof ReturnInstruction || e instanceof ThrowInstruction) flip(cb);
                cb.with(e);
            }
        });
    }
}
