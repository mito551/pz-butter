package pzbutter;

/** logFileBuffer: order, close, and the rewrite. */
public final class LogBufferTest {
    private LogBufferTest() {}

    public static void run() throws Exception {
        boolean was = LogBuffer.guard.on;
        try {
            LogBuffer.guard.on = true;
            java.io.File f = java.io.File.createTempFile("pzblog", ".txt");
            java.io.PrintStream p = new java.io.PrintStream(LogBuffer.open(f));
            p.println("one");
            p.println("two");
            p.flush();
            LogBuffer.flushAll();
            assert java.nio.file.Files.readAllLines(f.toPath()).equals(java.util.List.of("one", "two")) : "in order";
            p.println("three");
            p.close();
            assert java.nio.file.Files.readAllLines(f.toPath()).equals(java.util.List.of("one", "two", "three")) : "closing writes the rest";
            LogBuffer.guard.on = false;
            assert LogBuffer.open(f) instanceof java.io.FileOutputStream : "off: a plain file";
            assert f.delete();
            ClassLoader cl = ClassLoader.getSystemClassLoader();
            byte[] out = LogBuffer.rewrite(FastTest.bytes(LogBuffer.CLS + ".class"), cl);
            assert out != null && FastTransform.verifyError(out, cl) == null : "rewrite fits the game class";
        } finally { LogBuffer.guard.on = was; }
    }
}
