package pzbutter;

/** applianceIdle: when a machine is idle. */
public final class ApplianceIdleTest {
    private ApplianceIdleTest() {}

    public static void run() throws Exception {
        assert ApplianceIdle.idle(false, -1, -1f) : "off, silent, closed";
        assert !ApplianceIdle.idle(true, -1, -1f) && !ApplianceIdle.idle(false, 7, -1f) && !ApplianceIdle.idle(false, -1, 3f) : "anything left to do runs";
    }
}
