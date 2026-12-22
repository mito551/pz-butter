package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;

/**
 * The getECSComponent call inside IsoMovingObject.separate answers from the scheduler's cache first (pz-horde's Fast.ecs
 * call-site swap): no HashMap.get, no getECSClass, on every zombie pair.
 */
public final class HordeSchedRewrites {
    private HordeSchedRewrites() {}

    public static final String MOVING = "zombie/iso/IsoMovingObject";

    public static byte[] ecsSwap(byte[] cf, ClassLoader loader) {
        try {
            ClassModel m = ClassFile.of().parse(cf);
            if (!m.thisClass().asInternalName().equals(MOVING)) return pzbutter.Miss.because("HordeSchedRewrites.ecsSwap: !m.thisClass().asInternalName().equals(MOVING)");
            int[] n = {0};
            MethodTypeDesc ecs = MethodTypeDesc.of(
                ClassDesc.of("zombie.characters.ecs.ECSComponent"),
                ClassDesc.of("zombie.iso.IsoMovingObject"), ClassDesc.of("java.lang.Class"));
            byte[] out = pzbutter.FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
                x -> x.methodName().equalsString("separate") && x.code().isPresent(),
                (b, e) -> {
                    if (e instanceof InvokeInstruction i && i.name().stringValue().equals("getECSComponent")
                        && i.owner().asInternalName().equals(MOVING)) {
                        n[0]++;
                        b.invokestatic(ClassDesc.of("pzbutter.horde.Fast"), "ecs", ecs, false);
                    } else b.with(e);
                }));
            return n[0] > 0 ? out : null;
        } catch (Throwable t) {
            if (System.getProperty("pzb.dbg") != null) t.printStackTrace();
            return pzbutter.Miss.because("HordeSchedRewrites.ecsSwap: catch (Throwable t)");
        }
    }
}
