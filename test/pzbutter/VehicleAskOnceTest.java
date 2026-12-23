package pzbutter;

/** vehicleAskOnce: how often a position is asked for. */
public final class VehicleAskOnceTest {
    private VehicleAskOnceTest() {}

    public static void run() throws Exception {
        VehicleAskOnce.reset();
        try {
            short a = 1, b = 2, pos = 2, seats = 16384;
            assert VehicleAskOnce.ask(a, pos, 1000) && !VehicleAskOnce.ask(a, pos, 1349) : "asked once";
            assert VehicleAskOnce.ask(b, pos, 1100) : "another vehicle";
            assert VehicleAskOnce.ask(a, pos, 1350) : "and again after a while";
            assert VehicleAskOnce.ask(a, seats, 1351) && VehicleAskOnce.ask(a, seats, 1352) : "other questions pass";
        } finally { VehicleAskOnce.reset(); }
    }
}
