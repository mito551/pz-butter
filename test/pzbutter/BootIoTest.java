package pzbutter;

/** Plan boot-io-wine (C-290, C-291): Wine path mapping, the canonical-path cache, the native listing. */
final class BootIoTest {
    private BootIoTest() {}

    static void run() throws Exception {
        unixPathMapsZ();
        unixPathRejectsOtherDrivesAndQuotes();
        winPathRoundTrips();
        assert !Wine.detected() : "not Wine on the build host";
    }

    static void unixPathMapsZ() {
        assert "/home/u/a b".equals(Wine.unixPath("Z:\\home\\u\\a b")) : Wine.unixPath("Z:\\home\\u\\a b");
        assert "/home".equals(Wine.unixPath("z:\\home"));
        assert "/".equals(Wine.unixPath("Z:\\"));
    }

    static void unixPathRejectsOtherDrivesAndQuotes() {
        assert Wine.unixPath("C:\\users\\steamuser") == null;
        assert Wine.unixPath("Z:\\home\\it's") == null : "a quote would break the shell line";
        assert Wine.unixPath("\\\\server\\share") == null;
        assert Wine.unixPath(null) == null;
    }

    static void winPathRoundTrips() {
        assert "Z:\\home\\u\\x".equals(Wine.winPath("/home/u/x"));
        assert "/home/u/x".equals(Wine.unixPath(Wine.winPath("/home/u/x")));
    }
}
