package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;

/** vehicleCull's near list: every vehicle the segment's circle test keeps is in the walk; the radius covers any tilt. */
final class VehicleNearTest {
    static void run() throws Exception {
        walkHoldsEveryReachableVehicle();
        radiusCoversTheTiltedBox();
        rewriteChainsBothHalves();
    }

    private static void walkHoldsEveryReachableVehicle() {
        Random r = new Random(55);
        VehicleNear.Sorted s = new VehicleNear.Sorted();
        long walked = 0, all = 0;
        for (int run = 0; run < 300; run++) {
            int n = run < 5 ? run : r.nextInt(200);
            float tx = r.nextFloat() * 100, ty = r.nextFloat() * 100;
            float[] x = new float[n], y = new float[n], rad = new float[n];
            s.tx = tx;
            s.ty = ty;
            s.begin(n);
            for (int i = 0; i < n; i++) {
                x[i] = r.nextFloat() * 200 - 50;
                y[i] = r.nextFloat() * 200 - 50;
                rad[i] = r.nextInt(20) == 0 ? Float.NaN : 1 + r.nextFloat() * 4;
                s.add(i, x[i], y[i], rad[i]);
            }
            s.sort();
            for (int q = 0; q < 40; q++) {
                float zx = q == 0 ? tx : tx + r.nextFloat() * 60 - 30, zy = q == 0 ? ty : ty + r.nextFloat() * 60 - 30;
                Set<Object> got = new HashSet<>();
                for (var it = s.walk(zx, zy); it.hasNext(); ) check(got.add(it.next()), "no vehicle twice");
                for (int i = 0; i < n; i++)
                    if (rad[i] != rad[i] || !ZombieMemo.circleMissesSegment(x[i], y[i], rad[i], tx, ty, zx, zy))
                        check(got.contains(i), "vehicle " + i + " reaches the segment, run " + run);
                walked += got.size();
                all += n;
            }
        }
        check(walked < all / 6, "the walk is a few of the vehicles: " + walked + " of " + all);
    }

    /** Whatever way the box is turned, no corner is farther from the vehicle's position than the radius (less its one-tile margin). */
    private static void radiusCoversTheTiltedBox() {
        for (int i = 0; i < 719; i++) {   // the bearing grows with the angle, from -2 just above -180 degrees to 2
            double a = Math.toRadians(-179.75 + i * 0.5), b = a + Math.toRadians(0.25);
            check(VehicleNear.bearing((float) Math.cos(a), (float) Math.sin(a)) < VehicleNear.bearing((float) Math.cos(b), (float) Math.sin(b)), "monotone at " + i);
        }
        var ext = new org.joml.Vector3f(2f, 3f, 5f);
        var com = new org.joml.Vector3f(0.3f, 1.5f, -0.4f);
        float radius = ZombieMemo.vehicleRadius(ext, com) - 1f;
        for (int c = 0; c < 8; c++) {
            var p = new org.joml.Vector3f(com.x + ((c & 1) == 0 ? 1 : -1) * ext.x / 2, com.y + ((c & 2) == 0 ? 1 : -1) * ext.y / 2,
                                          com.z + ((c & 4) == 0 ? 1 : -1) * ext.z / 2);
            check(p.length() <= radius + 1e-4f, "corner " + c + " at " + p.length() + " > " + radius);
        }
    }

    private static void rewriteChainsBothHalves() {
        byte[] stock = FastTest.bytes("zombie/characters/IsoZombie.class");
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] out = ZombieRewrites.vehicleCull(stock, l);
        check(out != null && FastTransform.verifyError(out, l) == null, "rewritten and verifies");
        Set<String> calls = new HashSet<>();
        for (var m : ClassFile.of().parse(out).methods())
            if (m.methodName().equalsString("isVehicleBetween"))
                for (var e : m.code().orElseThrow()) if (e instanceof InvokeInstruction i) calls.add(i.name().stringValue());
        check(calls.contains("vehicleMisses") && calls.contains("iterator") && !calls.contains("getVehicles"), "both halves: " + calls);
        check(VehicleNear.rewrite(out, l) == null, "no stock walk left: left alone");
        check(VehicleNear.rewrite(FastTest.bytes("zombie/GameWindow.class"), l) == null, "another class");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("VehicleNearTest: " + what); }
}
