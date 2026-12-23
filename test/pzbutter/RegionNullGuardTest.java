package pzbutter;

/** regionNullGuard follows its switch. */
public final class RegionNullGuardTest {
    private RegionNullGuardTest() {}

    public static void run() throws Exception {
        boolean was = RegionNullGuard.guard.on;
        try {
            RegionNullGuard.guard.on = true;
            assert RegionNullGuard.none(null) && !RegionNullGuard.none("region") : "only a missing region is skipped";
            RegionNullGuard.guard.on = false;
            assert !RegionNullGuard.none(null) : "off: stock";
        } finally { RegionNullGuard.guard.on = was; }
    }
}
