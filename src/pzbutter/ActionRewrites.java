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
    static final String REST = "pzb$rest", EVAL = "pzb$eval", TAIL = "pzb$tail";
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

    static final String REST_A = "pzb$restA", ANIM = "pzb$anim", REST_B = "pzb$restB";

    /** Index of the first LoadInstruction at or after {@code from}; -1 when none. */
    private static int nextLoad(List<CodeElement> els, int from) {
        for (int k = from; k < els.size(); k++) if (els.get(k) instanceof LoadInstruction) return k;
        return -1;
    }

    /**
     * The three cut points of postUpdateAnimating: the second part (from the aload_0 before getActionContext().update()), the animator
     * call (from the aload_0 before getCurrentSquare() up to the label after AdvancedAnimator.update) and the last part (the first load
     * after that call). -1 entries when the shape is not found.
     */
    static int[] cuts(List<CodeElement> els) {
        int a = splitIndex(els);
        if (a < 0) return null;
        int upd = -1;
        for (int j = a; j < els.size(); j++)
            if (els.get(j) instanceof InvokeInstruction i && i.owner().asInternalName().endsWith("/AdvancedAnimator") && i.name().equalsString("update")) { upd = j; break; }
        if (upd < 0) return null;
        int sq = -1;
        for (int j = a; j < upd; j++) if (els.get(j) instanceof InvokeInstruction i && i.name().equalsString("getCurrentSquare")) { sq = j; break; }
        if (sq < 0) return null;
        int anim = sq - 1;
        while (anim >= a && !(els.get(anim) instanceof LoadInstruction)) anim--;
        int b = nextLoad(els, upd + 1);
        if (anim <= a || b < 0) return null;
        return new int[] {a, anim, b};
    }

    /** A method made of the elements [from, to) of the original body; the debug tables are dropped, a return ends it when asked. */
    private static CodeTransform range(int from, int to, boolean addReturn, boolean rereadPlayer, boolean catches) {
        return new CodeTransform() {
            int i;
            @Override public void atStart(CodeBuilder cb) {
                i = 0;
                if (rereadPlayer)   // local 1 (the animation player) was set by the first part and is read here: take it again
                    cb.aload(0).invokevirtual(ClassDesc.of("zombie.characters.IsoGameCharacter"), "getAnimationPlayer",
                        MethodTypeDesc.of(ClassDesc.of("zombie.core.skinnedmodel.animation.AnimationPlayer"))).astore(1);
            }
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                int n = i++;
                // the try-with-resources handlers of the original sit at the head of the element list but their code is in the last piece
                if (e instanceof ExceptionCatch) { if (catches) cb.with(e); return; }
                if (n >= from && n < to && !debug(e)) cb.with(e);
            }
            @Override public void atEnd(CodeBuilder cb) { if (addReturn) cb.return_(); }
        };
    }

    static byte[] split(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(IGC) || m.methods().stream().anyMatch(x -> x.methodName().equalsString(REST))) return null;
        MethodModel post = find(m, "postUpdateAnimating", "()V");
        if (post == null || post.code().isEmpty()) return null;
        List<CodeElement> els = post.code().get().elementList();
        int[] c = cuts(els);
        if (c == null) return null;
        int at = c[0], anim = c[1], last = c[2], end = els.size();
        ClassFile cf = WorkerTransform.classFile(loader);
        MethodTypeDesc v = MethodTypeDesc.of(ConstantDescs.CD_void);
        ClassDesc igc = ClassDesc.of("zombie.characters.IsoGameCharacter");
        int flags = ClassFile.ACC_PUBLIC | ClassFile.ACC_SYNTHETIC;
        byte[] one = cf.transformClass(m, ClassTransform.endHandler(cb -> {
            cb.withMethod(REST_A, v, flags, mb -> mb.withCode(code -> code.transform(post.code().get(), range(at, anim, true, false, false))));
            cb.withMethod(ANIM, v, flags, mb -> mb.withCode(code -> code.transform(post.code().get(), range(anim, last, true, false, false))));
            cb.withMethod(REST_B, v, flags, mb -> mb.withCode(code -> code.transform(post.code().get(), range(last, end, false, true, true))));
            cb.withMethod(REST, v, flags, mb -> mb.withCode(code -> code.aload(0).invokevirtual(igc, REST_A, v).aload(0).invokevirtual(igc, ANIM, v)
                .aload(0).invokevirtual(igc, REST_B, v).return_()));
        }));
        CodeTransform first = new CodeTransform() {
            int i;
            @Override public void atStart(CodeBuilder cb) { i = 0; }
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                int n = i++;
                if (n < at) { if (!debug(e) && !(e instanceof ExceptionCatch)) cb.with(e); return; }
                if (n > at) return;
                Label done = cb.newLabel();
                cb.aload(0).invokestatic(AB, "queue", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object))
                    .ifne(done).aload(0).invokevirtual(igc, REST, v).labelBinding(done).return_();
            }
        };
        byte[] two = cf.transformClass(cf.parse(one), ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("postUpdateAnimating") && x.methodType().equalsString("()V"), first));
        return tail(two, cf, v, igc, flags);
    }

    /**
     * postUpdateInternal runs clearHitInfo, clearAttackVars and the ballistics update right after postUpdateAnimating; a queued zombie's
     * second part still reads the hit and attack variables, so those three move into pzb$tail, which the batch runs after the second part
     * ({@code ActionBatch.deferredTail}) and which runs at once for every other character.
     */
    private static byte[] tail(byte[] cls, ClassFile cf, MethodTypeDesc v, ClassDesc igc, int flags) {
        ClassModel m = cf.parse(cls);
        if (find(m, "postUpdateInternal", "()V") == null || find(m, "clearHitInfo", "()V") == null || find(m, "clearAttackVars", "()V") == null
            || m.fields().stream().noneMatch(f -> f.fieldName().equalsString("ballisticsController"))) return null;
        ClassDesc ball = ClassDesc.of("zombie.core.physics.BallisticsController"), imo = ClassDesc.of("zombie.iso.IsoMovingObject");
        byte[] one = cf.transformClass(m, ClassTransform.endHandler(cb -> cb.withMethod(TAIL, v, flags, mb -> mb.withCode(code -> {
            Label none = code.newLabel();
            code.aload(0).invokevirtual(igc, "clearHitInfo", v).aload(0).invokevirtual(igc, "clearAttackVars", v)
                .aload(0).getfield(igc, "ballisticsController", ball).ifnull(none)
                .aload(0).getfield(igc, "ballisticsController", ball).invokevirtual(ball, "postUpdate", v)
                .labelBinding(none).return_();
        }))));
        CodeTransform body = new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) {
                Label done = cb.newLabel();
                cb.aload(0).invokespecial(imo, "postupdate", v).aload(0).invokevirtual(igc, "postUpdateAnimating", v)
                    .aload(0).invokestatic(AB, "deferredTail", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object)).ifne(done)
                    .aload(0).invokevirtual(igc, TAIL, v).labelBinding(done).return_();
            }
            @Override public void accept(CodeBuilder cb, CodeElement e) { }
        };
        return cf.transformClass(cf.parse(one), ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("postUpdateInternal") && x.methodType().equalsString("()V"), body));
    }

    /** IsoGameCharacter.OnAnimEvent(layer, track, event): on an animator task the call is recorded for the game thread instead of run. */
    static byte[] events(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        String d = "(Lzombie/core/skinnedmodel/advancedanimation/AnimLayer;Lzombie/core/skinnedmodel/animation/AnimationTrack;Lzombie/core/skinnedmodel/advancedanimation/AnimEvent;)V";
        if (!m.thisClass().asInternalName().equals(IGC) || find(m, "OnAnimEvent", d) == null) return null;
        CodeTransform first = new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) {
                Label go = cb.newLabel();
                cb.aload(0).aload(1).aload(2).aload(3).invokestatic(AB, "captureEvent",
                    MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object, ConstantDescs.CD_Object, ConstantDescs.CD_Object, ConstantDescs.CD_Object))
                    .ifeq(go).return_().labelBinding(go);
            }
            @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
        };
        return WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("OnAnimEvent") && x.methodType().stringValue().equals(d), first));
    }

    /** LiveAnimNode.generateId(): the unlocked static counter becomes a call of a static synchronized method (animators run on several threads). */
    static byte[] nodeIds(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        String self = "zombie/core/skinnedmodel/advancedanimation/LiveAnimNode";
        if (!m.thisClass().asInternalName().equals(self) || find(m, "generateId", "()V") == null || find(m, "pzb$nextId", "()I") != null) return null;
        ClassDesc live = ClassDesc.of("zombie.core.skinnedmodel.advancedanimation.LiveAnimNode");
        ClassFile cf = WorkerTransform.classFile(loader);
        byte[] one = cf.transformClass(m, ClassTransform.endHandler(cb -> cb.withMethod("pzb$nextId", MethodTypeDesc.of(ConstantDescs.CD_int),
            ClassFile.ACC_PRIVATE | ClassFile.ACC_STATIC | ClassFile.ACC_SYNCHRONIZED | ClassFile.ACC_SYNTHETIC,
            mb -> mb.withCode(code -> code.getstatic(live, "globalIdGenerator", ConstantDescs.CD_int).dup().iconst_1().iadd()
                .putstatic(live, "globalIdGenerator", ConstantDescs.CD_int).ireturn()))));
        return cf.transformClass(cf.parse(one), ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("generateId") && x.methodType().equalsString("()V"),
            new CodeTransform() {
                int i;
                @Override public void atStart(CodeBuilder cb) {
                    i = 0;
                    cb.aload(0).invokestatic(live, "pzb$nextId", MethodTypeDesc.of(ConstantDescs.CD_int)).putfield(live, "id", ConstantDescs.CD_int).return_();
                }
                @Override public void accept(CodeBuilder cb, CodeElement e) { }
            }));
    }

    /** AnimationVariableSlotCallback.getValue(): on an animator task a snapshot taken on the game thread is returned in place of a callback that must not run there. */
    static byte[] slotSnapshot(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(SLOT) || find(m, "getValue", "()Ljava/lang/Object;") == null) return null;
        CodeTransform first = new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) {
                Label go = cb.newLabel();
                cb.aload(0).invokestatic(AB, "snapshot", MethodTypeDesc.of(ConstantDescs.CD_Object, ConstantDescs.CD_Object)).dup().ifnull(go).areturn().labelBinding(go).pop();
            }
            @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
        };
        return WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("getValue") && x.methodType().equalsString("()Ljava/lang/Object;"), first));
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
