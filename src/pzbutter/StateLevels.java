package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/**
 * stateMachineNoIter (Plan 34 Z-SM): StateMachine.getMinimumSimulationLevel, asked for every zombie every frame, walked the
 * substates with an iterator, one allocation a call. It now walks them by index. Only the method body changes: the game loads
 * StateMachine before premain, so a rewrite that adds a field (the earlier kept minimum) never applied in game.
 */
final class StateLevels {
    private StateLevels() {}

    static final String OWNER = "zombie/ai/StateMachine", SLOT = "zombie/ai/StateMachine$SubstateSlot";
    private static final String GET = "()Lzombie/UpdateSchedulerSimulationLevel;";

    /** Null unless the class has the method and the two fields it reads. */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(OWNER)) return pzbutter.Miss.because("StateLevels.rewrite: !m.thisClass().asInternalName().equals(OWNER)");
        if (m.fields().stream().filter(x -> x.fieldName().equalsString("currentState") || x.fieldName().equalsString("subStates")).count() != 2) return pzbutter.Miss.because("StateLevels.rewrite: m.fields().stream().filter(x -> x.fieldName().equalsString(\"currentState\") || x.fieldName(");
        var method = Rewrites.method(m, "getMinimumSimulationLevel", GET);
        // already rewritten (or another shape): stock walks the substates through an iterator
        if (method == null || method.code().isEmpty() || method.code().get().elementList().stream().noneMatch(e ->
                e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("iterator"))) return pzbutter.Miss.because("StateLevels.rewrite: e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString(");
        ClassDesc self = ClassDesc.ofInternalName(OWNER), slot = ClassDesc.ofInternalName(SLOT), state = ClassDesc.of("zombie.ai.State"),
            level = ClassDesc.of("zombie.UpdateSchedulerSimulationLevel"), list = ClassDesc.of("java.util.List");
        return FastTransform.replaceBody(m, loader, "getMinimumSimulationLevel", GET, cb -> walk(cb, self, slot, state, level, list, MethodTypeDesc.of(level)));
    }

    private static void walk(CodeBuilder cb, ClassDesc self, ClassDesc slot, ClassDesc state, ClassDesc level, ClassDesc list, MethodTypeDesc get) {
        var rooted = cb.newLabel();
        var loop = cb.newLabel();
        var next = cb.newLabel();
        var done = cb.newLabel();
        cb.aload(0).getfield(self, "currentState", state).dup().ifnonnull(rooted)
          .pop().invokestatic(level, "minimum", get).areturn()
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
          .labelBinding(done).aload(1).areturn();
    }
}
