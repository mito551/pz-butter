package pzbutter;

/** Unit and bytecode-verification tests for DriveCorridor (driveCorridorLead). */
final class DriveCorridorTest {
    private DriveCorridorTest() {}

    static void run() {
        freelookFollowsVelocityNotHead();
        reversingLeadsBackward();
        smallGridKeepsTwoChunksBehind();
        diagonalAlternatesAxesAndPreservesTeleports();
        comparatorLeadScalesWithVelocity();
        rewritesVerifyAndCompose();
        System.out.println("ok driveCorridor");
    }

    static void freelookFollowsVelocityNotHead() {
        // Driving north (-Y) at 108 km/h (30 tiles/s) while player/forward looks east (+X)
        boolean[] pref = {false};
        long p = DriveCorridor.targetChunk(800f, 800f, 0f, -30f, 1f, 0f, 108f, 100, 100, 19, 0, false, pref);
        int cx = DriveCorridor.unpackX(p), cy = DriveCorridor.unpackY(p);
        check(cx == 100, "no sideways X shift when driving straight north: " + cx);
        check(cy < 97, "strong north lead along velocity: " + cy);
    }

    static void reversingLeadsBackward() {
        // Reversing west (-X) at 36 km/h (10 tiles/s) while car faces east (+X)
        long p = DriveCorridor.targetChunk(800f, 800f, -10f, 0f, 1f, 0f, -36f, 100, 100, 15, 0, false, null);
        check(DriveCorridor.unpackX(p) < 100 && DriveCorridor.unpackY(p) == 100,
                "reverse shifts west: " + DriveCorridor.unpackX(p) + "," + DriveCorridor.unpackY(p));
    }

    static void smallGridKeepsTwoChunksBehind() {
        // gridWidth = 9 -> half = 4 -> maxChunkDelta = 2 (guarantees >= 2 chunks behind car)
        // Driving east at 200 km/h (55.6 tiles/s)
        long p = DriveCorridor.targetChunk(804f, 804f, 55.6f, 0f, 1f, 0f, 200f, 100, 100, 9, 0, false, null);
        int cx = DriveCorridor.unpackX(p);
        check(cx == 102, "clamped to carChunk + 2 on gridWidth=9: " + cx);
        // gridWidth = 5 -> half = 2 -> maxChunkDelta = 0 (never shifts car off center)
        long p5 = DriveCorridor.targetChunk(804f, 804f, 55.6f, 0f, 1f, 0f, 200f, 100, 100, 5, 0, false, null);
        check(DriveCorridor.unpackX(p5) == 100, "gridWidth=5 keeps center: " + DriveCorridor.unpackX(p5));
    }

    static void diagonalAlternatesAxesAndPreservesTeleports() {
        // Driving SE (+X, +Y) at 108 km/h from chunk (100,100)
        boolean[] pref = {false};
        long p1 = DriveCorridor.targetChunk(804f, 804f, 21f, 21f, 1f, 1f, 108f, 100, 100, 19, 0, pref[0], pref);
        check(DriveCorridor.unpackX(p1) > 100 && DriveCorridor.unpackY(p1) > 100, "step 1 lets X shift");
        check(pref[0], "step 1 flips preferY to true");
        // Next frame worldX moved to 101, still diagonal to target: must suppress X so Y shifts
        long p2 = DriveCorridor.targetChunk(804f, 804f, 21f, 21f, 1f, 1f, 108f, 101, 100, 19, 0, pref[0], pref);
        check(DriveCorridor.unpackX(p2) == 101 && DriveCorridor.unpackY(p2) > 100,
                "step 2 suppresses X so vanilla shifts Y: " + DriveCorridor.unpackX(p2) + "," + DriveCorridor.unpackY(p2));
        check(!pref[0], "step 2 flips preferY back to false");
        // Teleport (|dx| >= gridWidth): never suppressed even when preferY is true
        long tp = DriveCorridor.targetChunk(1600f, 1600f, 21f, 21f, 1f, 1f, 108f, 100, 100, 19, 0, true, pref);
        check(DriveCorridor.unpackX(tp) >= 200 && DriveCorridor.unpackY(tp) >= 200, "teleport never masked");
    }

    static void comparatorLeadScalesWithVelocity() {
        float[] out = new float[2];
        check(!DriveCorridor.comparatorLead(100f, 100f, 3f, 0f, 10f, 19, out), "slow speed left to stock");
        check(DriveCorridor.comparatorLead(100f, 100f, 30f, 0f, 108f, 19, out), "108 km/h leads forward");
        check(out[0] > 150f && Math.abs(out[1] - 100f) < 0.01f, "54 tiles ahead east: " + out[0] + "," + out[1]);
    }

    static void rewritesVerifyAndCompose() {
        ClassLoader cl = ClassLoader.getSystemClassLoader();
        byte[] cmRaw = FastTest.bytes(DriveCorridor.CHUNKMAP + ".class");
        byte[] cmOut = DriveCorridor.rewriteChunkMap(cmRaw, cl);
        check(cmOut != null && FastTransform.verifyError(cmOut, cl) == null, "DriveCorridor.rewriteChunkMap verifies");
        // Stacks cleanly after StreamRewrites.followView
        byte[] fv = StreamRewrites.followView(cmRaw, cl);
        check(fv != null, "followView ok");
        byte[] stacked = DriveCorridor.rewriteChunkMap(fv, cl);
        check(stacked != null && FastTransform.verifyError(stacked, cl) == null, "rewriteChunkMap composes after followView");
        // Comparator rewrite verifies and stacks cleanly after StreamRewrites.centerComparator
        byte[] compRaw = FastTest.bytes(DriveCorridor.COMPARATOR + ".class");
        byte[] compOut = DriveCorridor.rewriteComparator(compRaw, cl);
        check(compOut != null && FastTransform.verifyError(compOut, cl) == null, "DriveCorridor.rewriteComparator verifies");
        byte[] center = StreamRewrites.centerComparator(compRaw, cl);
        check(center != null, "centerComparator ok");
        byte[] compStacked = DriveCorridor.rewriteComparator(center, cl);
        check(compStacked != null && FastTransform.verifyError(compStacked, cl) == null, "rewriteComparator composes after centerComparator");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
}
