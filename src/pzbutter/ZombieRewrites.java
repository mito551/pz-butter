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
}
