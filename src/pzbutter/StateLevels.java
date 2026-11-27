package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.Opcode;
import java.lang.classfile.TypeKind;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/**
 * stateMachineNoIter (Plan 34 Z-SM): StateMachine.getMinimumSimulationLevel, asked for every zombie every frame, walked the
 * substates with an iterator. It now walks them by index, and keeps the answer in the field pzb$min until the root state or a
 * substate changes: every state in the game answers this with a constant, so the minimum changes only with the set of states.
 * The field is cleared right after each write (the root state, a slot's state, a new slot), so a read in the middle of a change
 * never sees an old answer.
 */
final class StateLevels {
    private StateLevels() {}

    static final String OWNER = "zombie/ai/StateMachine", SLOT = "zombie/ai/StateMachine$SubstateSlot";
    private static final String GET = "()Lzombie/UpdateSchedulerSimulationLevel;";

    private static boolean isRootWrite(CodeElement e) {
        return e instanceof FieldInstruction f && f.opcode() == Opcode.PUTFIELD && f.owner().asInternalName().equals(OWNER) && f.name().equalsString("currentState");
    }

    private static boolean isSlotWrite(CodeElement e) {
        return e instanceof InvokeInstruction i && i.owner().asInternalName().equals(SLOT) && i.name().equalsString("setState");
    }

    private static boolean isListAdd(CodeElement e) {
        return e instanceof InvokeInstruction i && i.owner().asInternalName().equals("java/util/List") && i.name().equalsString("add");
    }

    /** Null unless the three kinds of writes and the method are all there. Adds a field: needs a signed preload start. */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(OWNER)) return null;
        if (m.fields().stream().anyMatch(x -> x.fieldName().equalsString("pzb$min"))) return null;
        if (m.methods().stream().noneMatch(x -> x.methodName().equalsString("getMinimumSimulationLevel") && x.methodType().equalsString(GET))) return null;
        var code = m.methods().stream().filter(x -> !x.methodName().equalsString("<init>")).flatMap(x -> x.code().stream())
            .flatMap(c -> c.elementList().stream()).toList();
        if (code.stream().noneMatch(StateLevels::isRootWrite) || code.stream().noneMatch(StateLevels::isSlotWrite)
                || code.stream().filter(StateLevels::isListAdd).count() != 1) return null;
        ClassDesc self = ClassDesc.ofInternalName(OWNER), slot = ClassDesc.ofInternalName(SLOT), state = ClassDesc.of("zombie.ai.State"),
            level = ClassDesc.of("zombie.UpdateSchedulerSimulationLevel"), list = ClassDesc.of("java.util.List");
        MethodTypeDesc get = MethodTypeDesc.of(level);
        byte[] cleared = WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> !x.methodName().equalsString("<init>"), (cb, e) -> {
                cb.with(e);
                // the write leaves nothing on the stack, or (List.add) its boolean, which clearing leaves in place
                if (isRootWrite(e) || isSlotWrite(e) || isListAdd(e)) cb.aload(0).aconst_null().putfield(self, "pzb$min", level);
            }));
        if (cleared == null) return null;
        byte[] body = FastTransform.replaceBody(ClassFile.of().parse(cleared), loader, "getMinimumSimulationLevel", GET, cb -> compute(cb, self, slot, state, level, list, get));
        if (body == null) return null;
        return WorkerTransform.classFile(loader).transformClass(ClassFile.of().parse(body), ClassTransform.endHandler(cb ->
            cb.withField("pzb$min", level, ClassFile.ACC_PRIVATE | ClassFile.ACC_TRANSIENT | ClassFile.ACC_SYNTHETIC)));
    }

    private static void compute(CodeBuilder cb, ClassDesc self, ClassDesc slot, ClassDesc state, ClassDesc level, ClassDesc list, MethodTypeDesc get) {
        var work = cb.newLabel();
        var rooted = cb.newLabel();
        var loop = cb.newLabel();
        var next = cb.newLabel();
        var done = cb.newLabel();
        var keep = cb.newLabel();
        cb.aload(0).getfield(self, "pzb$min", level).dup().ifnull(work).areturn()
          .labelBinding(work).pop()
          .aload(0).getfield(self, "currentState", state).dup().ifnonnull(rooted)
          .pop().invokestatic(level, "minimum", get).goto_(keep)
          .labelBinding(rooted).invokevirtual(state, "getMinimumSimulationLevel", get).astore(1)
          .aload(0).getfield(self, "subStates", list).astore(2)
          .aload(2).invokeinterface(list, "size", MethodTypeDesc.of(ConstantDescs.CD_int)).istore(3)
          .iconst_0().istore(4)
          .labelBinding(loop).iload(4).iload(3).if_icmpge(done)
          .aload(2).iload(4).invokeinterface(list, "get", MethodTypeDesc.of(ConstantDescs.CD_Object, ConstantDescs.CD_int)).checkcast(slot).astore(5)
          .aload(5).invokevirtual(slot, "isEmpty", MethodTypeDesc.of(ConstantDescs.CD_boolean)).ifne(next)
          .aload(1).aload(5).invokevirtual(slot, "getState", MethodTypeDesc.of(state)).invokevirtual(state, "getMinimumSimulationLevel", get)
          .invokevirtual(level, "max", MethodTypeDesc.of(level, level)).astore(1)
          .labelBinding(next).iinc(4, 1).goto_(loop)
          .labelBinding(done).aload(1)
          .labelBinding(keep).dup().aload(0).swap().putfield(self, "pzb$min", level).areturn();
    }
}
