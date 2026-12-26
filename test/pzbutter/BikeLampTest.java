package pzbutter;

/** bikeLampHold: only a bike itself stops counting as a flashlight, and only while the switch is on. */
public final class BikeLampTest {
    private BikeLampTest() {}

    public static void run() throws Exception {
        assert BikeLamp.bike(true, "Bicycle.Bicycle_PoliceBrown") : "a ridden bike";
        assert !BikeLamp.bike(false, "Bicycle.Bicycle_Lamp") : "a loose bike lamp is a flashlight";
        assert !BikeLamp.bike(true, "Base.Pistol") && !BikeLamp.bike(true, null) : "other weapons";
        boolean was = BikeLamp.guard.on;
        try {
            BikeLamp.guard.on = false;
            assert !BikeLamp.held(null, true) : "off: the mod's own answer";
        } finally { BikeLamp.guard.on = was; }
    }
}
