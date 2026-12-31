package pzbutter;

import zombie.UpdateSchedulerSimulationLevel;

/** Unit tests for G5: driving/horde automatic zombie simulation LOD. */
final class ZombieSimLodDriveTest {
    private ZombieSimLodDriveTest() {}

    static void run() {
        drivingAndHordeRadii();
        zombieOnlyAndQuarterCap();
        hysteresisAndModeTransitions();
        coarserOfStaticAndDrive();
        System.out.println("ok zombieSimLodDrive");
    }

    static void drivingAndHordeRadii() {
        // Driving (mode 2): <=16 FULL, >16 HALF, >32 QUARTER
        check(ZombieLod.lowerDrive(UpdateSchedulerSimulationLevel.FULL, 15f, 2, true) == UpdateSchedulerSimulationLevel.FULL, "drive <=16 untouched");
        check(ZombieLod.lowerDrive(UpdateSchedulerSimulationLevel.FULL, 20f, 2, true) == UpdateSchedulerSimulationLevel.HALF, "drive 20 -> HALF");
        check(ZombieLod.lowerDrive(UpdateSchedulerSimulationLevel.FULL, 35f, 2, true) == UpdateSchedulerSimulationLevel.QUARTER, "drive 35 -> QUARTER");
        // Horde (mode 1): <=22 FULL, >22 HALF, >45 QUARTER
        check(ZombieLod.lowerDrive(UpdateSchedulerSimulationLevel.FULL, 20f, 1, true) == UpdateSchedulerSimulationLevel.FULL, "horde <=22 untouched");
        check(ZombieLod.lowerDrive(UpdateSchedulerSimulationLevel.FULL, 30f, 1, true) == UpdateSchedulerSimulationLevel.HALF, "horde 30 -> HALF");
        check(ZombieLod.lowerDrive(UpdateSchedulerSimulationLevel.FULL, 50f, 1, true) == UpdateSchedulerSimulationLevel.QUARTER, "horde 50 -> QUARTER");
    }

    static void zombieOnlyAndQuarterCap() {
        // Non-zombie untouched
        check(ZombieLod.lowerDrive(UpdateSchedulerSimulationLevel.FULL, 100f, 2, false) == UpdateSchedulerSimulationLevel.FULL, "non-zombie untouched");
        // Already QUARTER or EIGHTH untouched (never coarser than QUARTER)
        check(ZombieLod.lowerDrive(UpdateSchedulerSimulationLevel.QUARTER, 100f, 2, true) == UpdateSchedulerSimulationLevel.QUARTER, "QUARTER stays QUARTER");
        check(ZombieLod.lowerDrive(UpdateSchedulerSimulationLevel.EIGHTH, 100f, 2, true) == UpdateSchedulerSimulationLevel.EIGHTH, "EIGHTH stays EIGHTH");
        // Respects min level via max()
        UpdateSchedulerSimulationLevel lo = ZombieLod.lowerDrive(UpdateSchedulerSimulationLevel.FULL, 40f, 2, true);
        check(lo.max(UpdateSchedulerSimulationLevel.HALF) == UpdateSchedulerSimulationLevel.HALF, "min simulation level respected");
    }

    static void hysteresisAndModeTransitions() {
        ZombieLod.resetDrive();
        try {
            // Fast frames -> off
            for (int i = 0; i < 20; i++) ZombieLod.updateDriveMode(12.0, 2);
            check(ZombieLod.driveMode == 0, "off at 12 ms");
            // Slow frames (>17.5 ms) -> engages driving mode 2
            for (int i = 0; i < 30; i++) ZombieLod.updateDriveMode(20.0, 2);
            check(ZombieLod.driveMode == 2, "engages driving mode >17.5 ms");
            // Switch to horde (mode 1) while still slow (15 ms stays in hysteresis band 13..17.5)
            for (int i = 0; i < 25; i++) ZombieLod.updateDriveMode(15.0, 1);
            check(ZombieLod.driveMode == 1, "hysteresis holds and tracks driving -> horde transition");
            // Release below 13 ms
            for (int i = 0; i < 30; i++) ZombieLod.updateDriveMode(10.0, 1);
            check(ZombieLod.driveMode == 0, "releases below 13 ms");
            // Wanted == 0 releases immediately
            for (int i = 0; i < 30; i++) ZombieLod.updateDriveMode(25.0, 2);
            check(ZombieLod.driveMode == 2, "re-engages");
            check(ZombieLod.updateDriveMode(25.0, 0) == 0, "wanted=0 releases immediately");
        } finally {
            ZombieLod.resetDrive();
        }
    }

    static void coarserOfStaticAndDrive() {
        ZombieLod.resetDrive();
        boolean prevStatic = ZombieLod.simGuard.on, prevDrive = ZombieLod.simDriveGuard.on;
        int prevTiles = ZombieLod.simTiles, prevSteps = ZombieLod.simSteps;
        try {
            ZombieLod.simGuard.on = true;
            ZombieLod.simTiles = 60;
            ZombieLod.simSteps = 1;
            ZombieLod.simDriveGuard.on = true;
            ZombieLod.driveMode = 2;
            // At 35 tiles: static says FULL, drive says QUARTER -> QUARTER wins
            check(ZombieLod.effectiveSimLevel(UpdateSchedulerSimulationLevel.FULL, 35f, true) == UpdateSchedulerSimulationLevel.QUARTER, "drive coarser wins at 35 tiles");
            // At 70 tiles with static tiles=15, steps=3 (15/30/60 -> EIGHTH) vs drive (QUARTER) -> EIGHTH wins
            ZombieLod.simTiles = 15;
            ZombieLod.simSteps = 3;
            check(ZombieLod.effectiveSimLevel(UpdateSchedulerSimulationLevel.FULL, 70f, true) == UpdateSchedulerSimulationLevel.EIGHTH, "static coarser wins at 70 tiles");
        } finally {
            ZombieLod.simGuard.on = prevStatic;
            ZombieLod.simDriveGuard.on = prevDrive;
            ZombieLod.simTiles = prevTiles;
            ZombieLod.simSteps = prevSteps;
            ZombieLod.resetDrive();
        }
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
}
