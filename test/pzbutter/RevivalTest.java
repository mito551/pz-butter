package pzbutter;

/** Plan 39 C9: the REVIVAL zombie-update call (was PZButter_Revival's ZombiesTest). */
final class RevivalTest {
    private RevivalTest() {}

    static void run() {
        assert RevivalZombies.keepTarget(true, null);
        assert RevivalZombies.keepTarget(true, Boolean.FALSE);
        assert !RevivalZombies.keepTarget(true, Boolean.TRUE);
        assert !RevivalZombies.keepTarget(true, "x");
        assert !RevivalZombies.keepTarget(false, null);
        assert !RevivalZombies.broken();
        System.out.println("[RevivalTest] ok");
    }
}
