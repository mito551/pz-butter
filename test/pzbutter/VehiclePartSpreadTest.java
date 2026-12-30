package pzbutter;

import java.util.concurrent.atomic.AtomicInteger;

/** Tests for Task 2.3a ({@link VehiclePartSpread}). Run from SelfTest. */
final class VehiclePartSpreadTest {
    private VehiclePartSpreadTest() {}

    static void run() {
        occupiedAndRunningNeverDeferred();
        parkedVehiclesSpreadEvenlyAcross16Slots();
        functionCacheHitsAndInvalidatesOnEnvReset();
        functionCacheDoesNotPinNullMisses();
        bytecodeRewriteVerifiesAndComposes();
        VehiclePartSpread.resetForTest();
    }

    private static void occupiedAndRunningNeverDeferred() {
        for (int f = 0; f < 32; f++) {
            check(VehiclePartSpread.shouldRunLuaUpdate(true, false, 7, f), "occupied car always runs on frame " + f);
            check(VehiclePartSpread.shouldRunLuaUpdate(false, true, 7, f), "engine-running car always runs on frame " + f);
        }
    }

    private static void parkedVehiclesSpreadEvenlyAcross16Slots() {
        int[] perFrame = new int[16];
        for (int vid = 0; vid < 160; vid++) {
            int ran = 0;
            for (int f = 0; f < 16; f++) {
                if (VehiclePartSpread.shouldRunLuaUpdate(false, false, vid, f)) {
                    perFrame[f]++;
                    ran++;
                }
            }
            check(ran == 1, "vehicle " + vid + " runs exactly once per 16 frames, got " + ran);
        }
        for (int f = 0; f < 16; f++) {
            check(perFrame[f] == 10, "frame slot " + f + " has exactly 10 of 160 cars, got " + perFrame[f]);
        }
    }

    private static void functionCacheHitsAndInvalidatesOnEnvReset() {
        VehiclePartSpread.clearCache();
        Object env1 = new Object(), env2 = new Object();
        Object fn1 = new Object(), fn2 = new Object();
        AtomicInteger loads = new AtomicInteger();

        Object a = VehiclePartSpread.lookupCached("Vehicles.Update.Battery", env1, k -> { loads.incrementAndGet(); return fn1; });
        Object b = VehiclePartSpread.lookupCached("Vehicles.Update.Battery", env1, k -> { loads.incrementAndGet(); return fn1; });
        check(a == fn1 && b == fn1 && loads.get() == 1, "second lookup hits cache (loads=" + loads.get() + ")");

        // New LuaManager.env identity invalidates the cache
        Object c = VehiclePartSpread.lookupCached("Vehicles.Update.Battery", env2, k -> { loads.incrementAndGet(); return fn2; });
        check(c == fn2 && loads.get() == 2, "env change invalidates cache (loads=" + loads.get() + ")");

        VehiclePartSpread.clearCache();
        check(VehiclePartSpread.cacheSize() == 0, "clearCache empties cache");
    }

    private static void functionCacheDoesNotPinNullMisses() {
        VehiclePartSpread.clearCache();
        Object env = new Object(), lateFn = new Object();
        AtomicInteger loads = new AtomicInteger();

        Object miss = VehiclePartSpread.lookupCached("Mod.LateFn", env, k -> { loads.incrementAndGet(); return null; });
        check(miss == null && loads.get() == 1, "miss returns null");
        Object found = VehiclePartSpread.lookupCached("Mod.LateFn", env, k -> { loads.incrementAndGet(); return lateFn; });
        check(found == lateFn && loads.get() == 2, "late-defined function is resolved and cached");
    }

    private static void bytecodeRewriteVerifiesAndComposes() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] stock = FastTest.bytes("zombie/vehicles/VehicleParts.class");
        byte[] out = VehiclePartSpread.rewrite(stock, l);
        check(out != null && FastTransform.verifyError(out, l) == null,
            "VehicleParts rewrite verifies: " + (out == null ? "null" : FastTransform.verifyError(out, l)));
        check(VehiclePartSpread.rewrite(out, l) == null, "rewritten class has no stock sites left");

        // Composes cleanly with InOrderMap.parts in both orders
        byte[] ordered = InOrderMap.parts(stock, l);
        if (ordered != null) {
            byte[] bothA = VehiclePartSpread.rewrite(ordered, l);
            check(bothA != null && FastTransform.verifyError(bothA, l) == null, "InOrderMap -> VehiclePartSpread verifies");
            byte[] bothB = InOrderMap.parts(out, l);
            check(bothB != null && FastTransform.verifyError(bothB, l) == null, "VehiclePartSpread -> InOrderMap verifies");
        }
    }

    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }
}
