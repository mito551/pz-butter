package pzbutter;

/** checksumReadOnce: copies, changes, and the rewrite. */
public final class ChecksumFilesTest {
    private ChecksumFilesTest() {}

    public static void run() throws Exception {
        boolean was = ChecksumFiles.guard.on;
        try {
            ChecksumFiles.guard.on = true;
            ChecksumFiles.resetForTest();
            java.nio.file.Path f = java.nio.file.Files.createTempFile("pzbsum", ".lua");
            java.nio.file.Files.writeString(f, "a = 1\r\n");
            byte[] one = ChecksumFiles.keep(f), two = ChecksumFiles.keep(f);
            assert one != two && java.util.Arrays.equals(one, two) && ChecksumFiles.reused == 1 : "the second pass gets a copy";
            two[0] = 'x';
            assert ChecksumFiles.keep(f)[0] == 'a' : "what the game does to its copy stays there";
            java.nio.file.Files.writeString(f, "changed = 2\n");
            assert new String(ChecksumFiles.keep(f)).equals("changed = 2\n") : "a changed file is read again";
            java.nio.file.Files.delete(f);
            ChecksumFiles.resetForTest();
            ClassLoader cl = ClassLoader.getSystemClassLoader();
            byte[] out = ChecksumFiles.rewrite(FastTest.bytes(ChecksumFiles.CLS + ".class"), cl);
            assert out != null && FastTransform.verifyError(out, cl) == null : "rewrite fits the game class";
        } finally { ChecksumFiles.guard.on = was; }
    }
}
