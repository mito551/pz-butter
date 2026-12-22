package pzbutter;

/** glRestoreBatch: oracle (inside a character the first restore runs and the rest are held, one is owed at the end) and guard off. */
public final class GlRestoreBatchTest {
    static void run() {
        boolean was = GlRestoreBatch.guard.on;
        GlRestoreBatch.guard.on = true;
        try {
            assert !GlRestoreBatch.skip() : "outside a character: stock";
            GlRestoreBatch.begin();
            assert !GlRestoreBatch.skip() : "the first restore runs, as stock";
            for (int i = 0; i < 8; i++) assert GlRestoreBatch.skip() : "held";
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
