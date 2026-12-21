package pzbutter;

/** glRestoreBatch: oracle (restores are held only inside a character, one is owed at the end) and guard off. */
public final class GlRestoreBatchTest {
    static void run() {
        boolean was = GlRestoreBatch.guard.on;
        GlRestoreBatch.guard.on = true;
        try {
            assert !GlRestoreBatch.skip() : "outside a character: stock";
            GlRestoreBatch.begin();
            for (int i = 0; i < 9; i++) assert GlRestoreBatch.skip() : "held";
            assert GlRestoreBatch.end() : "one restore owed";
            assert !GlRestoreBatch.skip() : "cleared";
            GlRestoreBatch.begin();
            assert !GlRestoreBatch.end() : "nothing held, nothing owed";
            GlRestoreBatch.guard.on = false;
            GlRestoreBatch.begin();
            assert !GlRestoreBatch.skip() : "guard off: stock";
        } finally { GlRestoreBatch.end(); GlRestoreBatch.guard.on = was; }
        System.out.println("GlRestoreBatchTest ok");
    }
}
