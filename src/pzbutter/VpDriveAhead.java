package pzbutter;

import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

import zombie.characters.IsoPlayer;
import zombie.vehicles.BaseVehicle;

/**
 * P7.1 ({@code vpDriveAhead}): fixes Viewpoint's {@code viewpoint.world.WalkAhead.track} zeroing its velocity estimate
 * during fast driving or frame hitches (stock's {@code 2500.0f} squared-speed teleport cutoff triggers at 50 tiles/s =
 * 180 km/h or any brief frame-time squeeze) and seeds {@code WalkAhead.velocityX/Y} from
 * {@link BaseVehicle#jniLinearVelocity} so Viewpoint's near-mesh look-ahead stays locked onto the road ahead.
 */
@On(Threads.Kind.MAIN)
public final class VpDriveAhead {
    private VpDriveAhead() {}

    static final String CLS = "viewpoint/world/WalkAhead";
    static final float STOCK_CUTOFF_SQ = 2500.0f;
    static final float DRIVE_CUTOFF_SQ = 10000.0f;
    static final float SEED_MIN_KMH = 5.0f;

    public static final Guard guard = Guard.auto("vpDriveAhead");

    /** Shared local-player vehicle lookup reused by Phase 4 Viewpoint driving guards. */
    static BaseVehicle localVehicle() {
        try {
            IsoPlayer p = IsoPlayer.getInstance();
            return p != null ? p.getVehicle() : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    static float cutoffSq(boolean enabled, boolean driving) {
        return enabled && driving ? DRIVE_CUTOFF_SQ : STOCK_CUTOFF_SQ;
    }

    /** Replaces the hardcoded {@code 2500.0f} teleport cutoff in {@code WalkAhead.track}. */
    public static float cutoffSq() {
        if (!guard.on) return STOCK_CUTOFF_SQ;
        try {
            return cutoffSq(true, localVehicle() != null);
        } catch (Throwable t) {
            guard.fail(t);
            return STOCK_CUTOFF_SQ;
        }
    }

    static float blendVelocity(float current, float vehicleVel, float speedKmh) {
        if (Math.abs(speedKmh) < SEED_MIN_KMH || !Float.isFinite(vehicleVel)) return current;
        return current * 0.25f + vehicleVel * 0.75f;
    }

    public static float seedVx(float current) {
        if (!guard.on) return current;
        try {
            BaseVehicle v = localVehicle();
            if (v == null || v.jniLinearVelocity == null) return current;
            return blendVelocity(current, v.jniLinearVelocity.x, v.getCurrentSpeedKmHour());
        } catch (Throwable t) {
            guard.fail(t);
            return current;
        }
    }

    public static float seedVy(float current) {
        if (!guard.on) return current;
        try {
            BaseVehicle v = localVehicle();
            if (v == null || v.jniLinearVelocity == null) return current;
            return blendVelocity(current, v.jniLinearVelocity.z, v.getCurrentSpeedKmHour());
        } catch (Throwable t) {
            guard.fail(t);
            return current;
        }
    }

    /** Rewrites {@code WalkAhead.track(Frame, long)} cutoff constant and seeds velocityX/Y before return. */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassDesc me = ClassDesc.of("pzbutter.VpDriveAhead");
        ClassDesc wa = ClassDesc.ofInternalName(CLS);
        MethodTypeDesc f0 = MethodTypeDesc.of(ConstantDescs.CD_float);
        MethodTypeDesc f1 = MethodTypeDesc.of(ConstantDescs.CD_float, ConstantDescs.CD_float);
        return Edit.in(classFile, loader, CLS, "track(Lviewpoint/core/Frame;J)V",
            Edit.at(1, Edit.constant(STOCK_CUTOFF_SQ), (cb, _, _) -> cb.invokestatic(me, "cutoffSq", f0)),
            Edit.at(1, new Edit.Spot("return", e -> e instanceof ReturnInstruction),
                (cb, e, _) -> cb.getstatic(wa, "velocityX", ConstantDescs.CD_float)
                    .invokestatic(me, "seedVx", f1)
                    .putstatic(wa, "velocityX", ConstantDescs.CD_float)
                    .getstatic(wa, "velocityY", ConstantDescs.CD_float)
                    .invokestatic(me, "seedVy", f1)
                    .putstatic(wa, "velocityY", ConstantDescs.CD_float)
                    .with(e)));
    }

    static void resetForTest() {
        guard.on = false;
    }
}
