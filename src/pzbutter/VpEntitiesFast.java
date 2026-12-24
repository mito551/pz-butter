package pzbutter;

import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import org.lwjgl.system.MemoryUtil;

/**
 * Three small things in Viewpoint's per-frame code: the tangents of the two head lamp settings are kept, a corpse out of reach needs no root of its
 * distance, and an FMOD effect's name is compared where it lies instead of becoming a String first.
 * Held (off): {@code -Dpzbutter.vp.entitiesFast=true} or {@code overrides=+vp.entitiesFast}.
 */
public final class VpEntitiesFast {
    private VpEntitiesFast() {}

    static final String HEADLIGHTS = "viewpoint/light/Headlights", CORPSES = "viewpoint/models/Corpses", SOUND = "viewpoint/sound/Spatializers";

    private static double degA = Double.NaN, tanA, degB = Double.NaN, tanB;   // main thread
    private static boolean second;
    /** Test probe. */
    static int tangents;

    public static double tanDeg(double deg) {
        if (deg == degA) return tanA;
        if (deg == degB) return tanB;
        double t = Math.tan(Math.toRadians(deg));
        tangents++;
        if (second) { degB = deg; tanB = t; } else { degA = deg; tanA = t; }
        second = !second;
        return t;
    }

    /** The root of a distance that is compared with a limit of at most 40. */
    public static double corpseRoot(double square) { return square > 1601 ? square : Math.sqrt(square); }

    /** "FMOD Pan" and the byte that ends it, in a name buffer of 32 bytes. */
    public static boolean isFmodPan(long name) { return MemoryUtil.memGetLong(name) == 0x6E615020444F4D46L && MemoryUtil.memGetByte(name + 8) == 0; }

    private static final ClassDesc SELF = ClassDesc.of("pzbutter.VpEntitiesFast");
    private static final ClassDesc D = ConstantDescs.CD_double;

    static byte[] rewriteHeadlights(byte[] bytes, ClassLoader loader) {
        for (String method : new String[] {"write", "mapView"}) {
            int n = method.equals("write") ? 2 : 1;
            bytes = Edit.in(bytes, loader, HEADLIGHTS, method, Edit.at(n, Edit.call("java/lang/Math", "toRadians", null), (cb, e, k) -> {}),
                Edit.at(n, Edit.call("java/lang/Math", "tan", null), (cb, e, k) -> cb.invokestatic(SELF, "tanDeg", MethodTypeDesc.of(D, D))));
        }
        return bytes;
    }

    static byte[] rewriteCorpses(byte[] bytes, ClassLoader loader) {
        return Edit.in(bytes, loader, CORPSES, "listed", Edit.at(1, Edit.call("java/lang/Math", "sqrt", null), (cb, e, n) -> cb.invokestatic(SELF, "corpseRoot", MethodTypeDesc.of(D, D))));
    }

    static byte[] rewriteSound(byte[] bytes, ClassLoader loader) {
        return Edit.in(bytes, loader, SOUND, "visit", Edit.at(1, Edit.call("org/lwjgl/system/MemoryUtil", "memUTF8", "(J)Ljava/lang/String;"), (cb, e, n) -> {}),
            Edit.at(1, Edit.constant("FMOD Pan"), (cb, e, n) -> {}),
            Edit.at(1, Edit.call("java/lang/String", "equals", null), (cb, e, n) -> cb.invokestatic(SELF, "isFmodPan", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_long))));
    }
}
