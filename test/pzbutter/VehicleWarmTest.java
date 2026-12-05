package pzbutter;

import java.util.concurrent.atomic.AtomicLong;

final class VehicleWarmTest {
    static void run() {
        VehicleWarm.resetForTest();
        FileKnobs.resetForTest();
        pacingGate();
        backpressureStandsDown();
        earlyWindowThenFirstSlice();
        emptyScriptListIsDoneAndStaysDone();
        VehicleWarm.resetForTest();
        FileKnobs.resetForTest();
    }

    // A slice inside the 100 ms interval answers "pacing" and touches nothing stateful.
    private static void pacingGate() {
        VehicleWarm.lastSliceAt = 1000;
        AtomicLong ms = new AtomicLong(1050);
        VehicleWarm.clockMs = ms::get;
        assert "pacing".equals(VehicleWarm.warm()) : "inside the slice interval the call paces";
        assert !VehicleWarm.done : "a paced call is not done";
        VehicleWarm.clockMs = () -> System.nanoTime() / 1_000_000L;
        VehicleWarm.lastSliceAt = 0;
    }

    // Above 75 % of the buffer budget the warm stands down and never reaches the script list.
    private static void backpressureStandsDown() {
        FileKnobs.bytes = () -> 1L << 30;
        FileKnobs.nanos = new java.util.function.LongSupplier() { long t; public long getAsLong() { return t += 21_000_000L; } };
        AtomicLong ms = new AtomicLong(10_000);
        VehicleWarm.clockMs = ms::get;
        assert "waiting".equals(VehicleWarm.warm()) : "a full budget stands the warm down";
        assert !VehicleWarm.done && VehicleWarm.waits == 1 : "a backoff is a wait, not a stop";
        assert VehicleWarm.firstTickAt == 10_000 : "the delay window opens on the first tick";
    }

    // The 1.5 s delay window opens, expires, and the first real slice then runs (the test JVM has no
    // script manager, so the slice finds none and the warm is done).
    private static void earlyWindowThenFirstSlice() {
        VehicleWarm.resetForTest();
        FileKnobs.bytes = () -> 0L;
        FileKnobs.nanos = new java.util.function.LongSupplier() { long t; public long getAsLong() { return t += 21_000_000L; } };
        AtomicLong ms = new AtomicLong(10_000);
        VehicleWarm.clockMs = ms::get;
        assert "waiting".equals(VehicleWarm.warm()) : "inside the delay window the warm waits";
        ms.set(10_000 + VehicleWarm.WARM_DELAY_MS + 1);
        assert "done".equals(VehicleWarm.warm()) : "past the delay the first slice runs";
        assert VehicleWarm.done : "no vehicle scripts means done";
    }

    // Once done, every later call short-circuits.
    private static void emptyScriptListIsDoneAndStaysDone() {
        assert "done".equals(VehicleWarm.warm()) : "a done warm answers done at once";
    }
}
