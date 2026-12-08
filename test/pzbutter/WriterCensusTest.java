package pzbutter;

/** devWriterCensus (C-191): the rewrite hooks the listed writers and verifies; hits split by thread name. */
final class WriterCensusTest {
    private WriterCensusTest() {}

    static void run() throws Exception {
        check(WriterCensus.LIST.size() > 50, "the writer list loads: " + WriterCensus.LIST.size() + " classes");
        int hooked = 0;
        var cl = ClassLoader.getSystemClassLoader();
        for (String cls : WriterCensus.LIST.keySet()) {
            byte[] in;
            try { in = FastTest.bytes(cls + ".class"); } catch (RuntimeException | AssertionError e) { continue; }
            byte[] out = WriterCensus.rewrite(in, cl);
            if (out == null) continue;
            hooked++;
            check(FastTransform.verifyError(out, cl) == null, cls + " verifies: " + FastTransform.verifyError(out, cl));
        }
        check(hooked > 50, "most listed classes are hooked: " + hooked);
        WriterCensus.hit("T.main");
        Thread w = new Thread(() -> WriterCensus.hit("T.worker"), "PZButter-frame-9");
        w.start();
        w.join();
        String t = WriterCensus.table();
        check(t.contains("T.worker | 1 | 0") && t.contains("T.main | 0 | 1"), t);
        Thread g = new Thread(() -> WriterCensus.hit("PathfindNative.cancelRequest"), "PZButter-frame-8");
        g.start();
        g.join();
        t = WriterCensus.table();
        check(t.contains("PathfindNative.cancelRequest | 1 | 0 | guarded: ") && t.contains("reached by a frame worker 2 (1 unguarded = races)"), t);
        System.out.println("ok writerCensus (" + hooked + " classes hooked)");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }
}
