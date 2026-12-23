package pzbutter;

/** serverSaveNoPause follows its switch. */
public final class SaveNoPauseTest {
    private SaveNoPauseTest() {}

    public static void run() {
        boolean was = SaveNoPause.guard.on;
        try {
            SaveNoPause.guard.on = true;
            assert SaveNoPause.skip() : "on: players are not frozen";
            SaveNoPause.guard.on = false;
            assert !SaveNoPause.skip() : "off: stock";
        } finally { SaveNoPause.guard.on = was; }
    }
}
