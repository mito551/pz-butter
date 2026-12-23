package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.TypeKind;
import java.lang.classfile.instruction.InvokeInstruction;

/**
 * uiUpdateOnce: every window and every button in it looks for its Lua function "update" twice on each tick, once to see that it exists and once
 * to call it. The second look is dropped and the first answer called. Nothing runs between the two, so it is the same function.
 */
@On(Threads.Kind.ANY)
public final class UiUpdateOnce {
    private UiUpdateOnce() {}

    public static final Guard guard = new Guard("uiUpdateOnce");

    @Guarded("guard")
    static void init() { guard.arm(); }

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(classFile, FastTransform.UI_ELEMENT);
        if (m == null) return Miss.because("UiUpdateOnce.rewrite: not UIElement");
        int[] looks = {0};
        byte[] out = Rewrites.apply(m, loader, x -> x.methodName().equalsString("update") && x.methodType().equalsString("()V"), CodeTransform.ofStateful(() -> new CodeTransform() {
            int found = -1;
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (!(e instanceof InvokeInstruction i) || !i.name().equalsString("tableget")) { cb.with(e); return; }
                looks[0]++;
                if (found < 0) {
                    cb.with(e);
                    found = cb.allocateLocal(TypeKind.REFERENCE);
                    cb.dup().astore(found);
                } else cb.pop2().aload(found);
            }
        }));
        return looks[0] == 2 ? out : Miss.because("UiUpdateOnce.rewrite: expected 2 looks, found " + looks[0]);
    }
}
