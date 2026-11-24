package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Label;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.ExceptionCatch;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.LoadInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.List;
import java.util.Set;

/**
 * Phase K9, {@code actionEvalParallel}: class rewrites.
 * <ul>
 * <li>{@link #split}: {@code IsoGameCharacter.postUpdateAnimating()} is cut where it calls {@code ActionContext.update()}. The first
 * part (forward direction, aim angle, turning flags) stays; then {@code ActionBatch.queue(this)} may take the zombie, otherwise the
 * second part runs at once. The second part is the new method {@code pzb$rest()}.</li>
 * <li>{@link #context}: {@code ActionContext} gets {@code pzb$eval()} (the evaluation half of {@code updateInternal}: copy the current
 * state container into the next one and evaluate its transitions) and {@code updateInternal} first asks {@code ActionBatch.stamped(this)}:
 * a stamped context only transfers the evaluated state (the state change, history, enter/exit hooks stay on the game thread).</li>
 * <li>{@link #slots}: the value getters of the callback variable slots call {@code ActionBatch.callback(this)} first; on a batch task a
 * callback that is not a plain read sends the zombie back to the game thread. {@link #luaCall}: a Lua condition does the same.</li>
 * </ul>
 */
final class ActionRewrites {
    private ActionRewrites() {}

    static final String IGC = "zombie/characters/IsoGameCharacter", CTX = "zombie/characters/action/ActionContext", LUACALL = "zombie/characters/action/conditions/LuaCall";
    static final String SLOT = "zombie/core/skinnedmodel/advancedanimation/AnimationVariableSlotCallback";
    static final Set<String> SLOT_CLASSES = Set.of(SLOT, SLOT + "Bool", SLOT + "Float", SLOT + "Int", SLOT + "String");
    static final String REST = "pzb$rest", EVAL = "pzb$eval";
    private static final ClassDesc AB = ClassDesc.of("pzbutter.ActionBatch"), PB = ClassDesc.of("pzbutter.PostBatch");

    private static MethodModel find(ClassModel m, String name, String desc) {
        return m.methods().stream().filter(x -> x.methodName().equalsString(name) && x.methodType().equalsString(desc)).findFirst().orElse(null);
    }

    /** Index of the element where the second part starts: the aload_0 before getActionContext().update(); -1 when the shape is not found. */
    static int splitIndex(List<CodeElement> els) {
        for (int j = 0; j < els.size(); j++) {
            if (!(els.get(j) instanceof InvokeInstruction u) || !u.owner().asInternalName().equals(CTX) || !u.name().equalsString("update") || !u.type().equalsString("()V")) continue;
            int k = j - 1;
            if (k < 0 || !(els.get(k) instanceof InvokeInstruction g) || !g.name().equalsString("getActionContext")) return -1;
            k--;
            while (k >= 0 && !(els.get(k) instanceof LoadInstruction)) k--;
            return k;
        }
        return -1;
    }

    private static boolean debug(CodeElement e) {
        return e instanceof java.lang.classfile.instruction.LocalVariable || e instanceof java.lang.classfile.instruction.LocalVariableType
            || e instanceof java.lang.classfile.instruction.CharacterRange;
    }

    static byte[] split(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(IGC) || m.methods().stream().anyMatch(x -> x.methodName().equalsString(REST))) return null;
        MethodModel post = find(m, "postUpdateAnimating", "()V");
        if (post == null || post.code().isEmpty()) return null;
        List<CodeElement> els = post.code().get().elementList();
        int at = splitIndex(els);
        if (at < 0) return null;
        ClassFile cf = WorkerTransform.classFile(loader);
        MethodTypeDesc v = MethodTypeDesc.of(ConstantDescs.CD_void);
        CodeTransform second = new CodeTransform() {
            int i;
            @Override public void atStart(CodeBuilder cb) {
                i = 0;
                // local 1 (the animation player) was set by the first part and is read by the second: take it again
                ClassDesc ap = ClassDesc.of("zombie.core.skinnedmodel.animation.AnimationPlayer");
                cb.aload(0).invokevirtual(ClassDesc.of("zombie.characters.IsoGameCharacter"), "getAnimationPlayer", MethodTypeDesc.of(ap)).astore(1);
            }
            @Override public void accept(CodeBuilder cb, CodeElement e) { if (i++ >= at && !debug(e)) cb.with(e); }
        };
        byte[] one = cf.transformClass(m, ClassTransform.endHandler(cb -> cb.withMethod(REST, v, ClassFile.ACC_PUBLIC | ClassFile.ACC_SYNTHETIC,
            mb -> mb.withCode(code -> code.transform(post.code().get(), second)))));
        CodeTransform first = new CodeTransform() {
            int i;
            @Override public void atStart(CodeBuilder cb) { i = 0; }
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                int n = i++;
                if (n < at) { if (!debug(e) && !(e instanceof ExceptionCatch)) cb.with(e); return; }
                if (n > at) return;
                Label done = cb.newLabel();
                cb.aload(0).invokestatic(AB, "queue", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object))
                    .ifne(done).aload(0).invokevirtual(ClassDesc.of("zombie.characters.IsoGameCharacter"), REST, v).labelBinding(done).return_();
            }
        };
        return cf.transformClass(cf.parse(one), ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("postUpdateAnimating") && x.methodType().equalsString("()V"), first));
    }

    static byte[] context(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(CTX) || m.methods().stream().anyMatch(x -> x.methodName().equalsString(EVAL))) return null;
        MethodModel upd = find(m, "updateInternal", "()V"), transfer = find(m, "transferActionState", "(Lzombie/characters/action/ActionStateContainer;)V");
        if (upd == null || transfer == null || m.fields().stream().noneMatch(f -> f.fieldName().equalsString("nextActionStateContainer"))) return null;
        ClassDesc ctx = ClassDesc.of("zombie.characters.action.ActionContext"), cont = ClassDesc.of("zombie.characters.action.ActionStateContainer");
        MethodTypeDesc v = MethodTypeDesc.of(ConstantDescs.CD_void);
        ClassFile cf = WorkerTransform.classFile(loader);
        byte[] one = cf.transformClass(m, ClassTransform.endHandler(cb -> cb.withMethod(EVAL, v, ClassFile.ACC_PUBLIC | ClassFile.ACC_SYNTHETIC, mb -> mb.withCode(code ->
            code.aload(0).getfield(ctx, "nextActionStateContainer", cont).aload(0).getfield(ctx, "actionStateContainer", cont)
                .invokevirtual(cont, "set", MethodTypeDesc.of(ConstantDescs.CD_void, cont))
                .aload(0).getfield(ctx, "nextActionStateContainer", cont).aload(0).invokevirtual(cont, "evaluateCurrentState", MethodTypeDesc.of(ConstantDescs.CD_void, ctx))
                .return_()))));
        CodeTransform stamp = new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) {
                Label go = cb.newLabel();
                cb.aload(0).invokestatic(AB, "stamped", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object)).ifeq(go)
                    .aload(0).aload(0).getfield(ctx, "nextActionStateContainer", cont).invokevirtual(ctx, "transferActionState", MethodTypeDesc.of(ConstantDescs.CD_void, cont))
                    .return_().labelBinding(go);
            }
            @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
        };
        return cf.transformClass(cf.parse(one), ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("updateInternal") && x.methodType().equalsString("()V"), stamp));
    }

    /** The value getters (no argument, name getValue...) of one callback slot class call ActionBatch.callback(this) first. */
    static byte[] slots(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        String self = m.thisClass().asInternalName();
        if (!SLOT_CLASSES.contains(self)) return null;
        java.util.function.Predicate<MethodModel> target = x -> x.methodName().stringValue().startsWith("getValue") && x.methodType().stringValue().startsWith("()")
            && x.code().isPresent() && (x.flags().flagsMask() & (ClassFile.ACC_STATIC | ClassFile.ACC_BRIDGE)) == 0;
        if (m.methods().stream().noneMatch(target)) return null;
        CodeTransform first = new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) { cb.aload(0).invokestatic(AB, "callback", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object)); }
            @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
        };
        return WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(target::test, first));
    }

    static byte[] luaCall(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(LUACALL) || find(m, "passes", "(Lzombie/characters/action/ActionContext;Lzombie/characters/action/ActionState;)Z") == null) return null;
        CodeTransform first = new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) { cb.invokestatic(PB, "hazard", MethodTypeDesc.of(ConstantDescs.CD_void)); }
            @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
        };
        return WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("passes") && x.methodType().stringValue().endsWith(")Z"), first));
    }
}
