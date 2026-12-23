package pzbutter.horde;

import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import pzbutter.Edit;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).

/**
 * The getECSComponent call inside IsoMovingObject.separate answers from the scheduler's cache first (pz-horde's Fast.ecs
 * call-site swap): no HashMap.get, no getECSClass, on every zombie pair.
 */
public final class HordeSchedRewrites {
    private HordeSchedRewrites() {}

    public static final String MOVING = "zombie/iso/IsoMovingObject";

    public static byte[] ecsSwap(byte[] cf, ClassLoader loader) {
        return Edit.in(cf, loader, MOVING, "separate", Edit.at(Edit.atLeast(1), Edit.call(MOVING, "getECSComponent", null),
            (cb, _, _) -> cb.invokestatic(ClassDesc.of("pzbutter.horde.Fast"), "ecs", MethodTypeDesc.ofDescriptor("(Lzombie/iso/IsoMovingObject;Ljava/lang/Class;)Lzombie/characters/ecs/ECSComponent;"))));
    }
}
