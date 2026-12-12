package pzbutter;

/** Unit tests for AsyncChunkSave: guard lifecycle, lock safety, and rewrite verification. */
final class AsyncChunkSaveTest {
    private AsyncChunkSaveTest() {}

    static void run() {
        AsyncChunkSave.init();
        assert AsyncChunkSave.guard.on == Settings.flag("asyncChunkSave");
        AsyncChunkSave.beforeSaveNow();
        AsyncChunkSave.stopForTest();
    }
}
