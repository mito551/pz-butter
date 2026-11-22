package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** FastTransform bodies for the Plan 31 zombie features. Each returns null for another class shape. */
final class ZombieRewrites {
    private ZombieRewrites() {}

    static final String ZOMBIE = "zombie/characters/IsoZombie";

    private static boolean isGetActionGroup(java.lang.classfile.CodeElement e) {
        return e instanceof InvokeInstruction i && i.opcode() == java.lang.classfile.Opcode.INVOKESTATIC
            && i.owner().asInternalName().equals("zombie/characters/action/ActionGroup") && i.name().equalsString("getActionGroup")
            && i.type().equalsString("(Ljava/lang/String;)Lzombie/characters/action/ActionGroup;");
    }

    /** B1: every ActionGroup.getActionGroup(String) in IsoZombie becomes ZombieMemo.actionGroup + a cast. */
    static byte[] actionGroup(byte[] classFile, ClassLoader loader) {
        ClassModel m = java.lang.classfile.ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ZOMBIE)) return null;
        long sites = m.methods().stream().flatMap(mm -> mm.code().stream()).flatMap(c -> c.elementList().stream()).filter(ZombieRewrites::isGetActionGroup).count();
        if (sites == 0) return null;
        ClassDesc memo = ClassDesc.of("pzbutter.ZombieMemo"), ag = ClassDesc.of("zombie.characters.action.ActionGroup");
        CodeTransform ct = (cb, e) -> {
            if (!isGetActionGroup(e)) { cb.with(e); return; }
            cb.invokestatic(memo, "actionGroup", MethodTypeDesc.of(ConstantDescs.CD_Object, ConstantDescs.CD_String)).checkcast(ag);
        };
        return WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(ct));
    }

    private static boolean isParamUpdate(java.lang.classfile.CodeElement e) {
        return e instanceof InvokeInstruction i && i.opcode() == java.lang.classfile.Opcode.INVOKEVIRTUAL
            && i.owner().asInternalName().equals("zombie/audio/FMODParameterList") && i.name().equalsString("update") && i.type().equalsString("()V");
    }

    /** B10: updateEmitter's parameter-list update becomes ZombiePatches.onParams(list, this); the rest of the body is stock. */
    static byte[] emitterParams(byte[] classFile, ClassLoader loader) {
        ClassModel m = java.lang.classfile.ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals("zombie/characters/IsoGameCharacter")) return null;
        var mm = m.methods().stream().filter(x -> x.methodName().equalsString("updateEmitter") && x.methodType().equalsString("()V")).findFirst().orElse(null);
        if (mm == null || mm.code().isEmpty() || mm.code().get().elementList().stream().filter(ZombieRewrites::isParamUpdate).count() != 1) return null;
        ClassDesc list = ClassDesc.of("zombie.audio.FMODParameterList"), chr = ClassDesc.of("zombie.characters.IsoGameCharacter");
        CodeTransform ct = (cb, e) -> {
            if (!isParamUpdate(e)) { cb.with(e); return; }
            cb.aload(0).invokestatic(ClassDesc.of("pzbutter.ZombiePatches"), "onParams", MethodTypeDesc.of(ConstantDescs.CD_void, list, chr));
        };
        return WorkerTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("updateEmitter") && x.methodType().equalsString("()V"), ct));
    }
}
