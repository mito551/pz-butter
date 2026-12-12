package pzbutter;

/** Plan boot-io-wine (C-290, C-291): Wine path mapping, the canonical-path cache, the native listing. */
final class BootIoTest {
    private BootIoTest() {}

    static void run() throws Exception {
        unixPathMapsZ();
        unixPathRejectsOtherDrivesAndQuotes();
        winPathRoundTrips();
        assert !Wine.detected() : "not Wine on the build host";
        CanonCache.wineOnly = false;
        try {
            recordSaveLoadHits();
            touchedParentMisses();
            renamedAncestorMisses();
            unknownPathMisses();
            corruptFileIgnored();
            saveDropsUnused();
            fieldsMatchStock();
            guardOffIsStock();
        } finally { CanonCache.wineOnly = true; CanonCache.reset(); }
    }

    // ---- C-290 canonical-path cache ----

    record Tree(java.io.File root, java.io.File leaf, java.nio.file.Path file) {}

    /** root/a/B/c (a real folder) and a cache file elsewhere. */
    static Tree tree() throws Exception {
        java.io.File root = java.nio.file.Files.createTempDirectory("canon").toFile();
        java.io.File leaf = new java.io.File(root, "a/B/c");
        assert leaf.mkdirs();
        CanonCache.reset();
        return new Tree(root, leaf, java.nio.file.Files.createTempDirectory("canonfile").resolve("canon.tsv"));   // outside the tree: writing it changes a folder time
    }

    static void recordOne(Tree t) {
        String c = t.leaf().getPath();
        CanonCache.record(c + "/.", c, "file:" + c + "/", "file:" + c.toLowerCase() + "/");
    }

    /** What the next boot sees: a fresh memo, the saved file. */
    static void nextBoot(Tree t) { CanonCache.reset(); CanonCache.load(t.file()); }

    static void recordSaveLoadHits() throws Exception {
        Tree t = tree();
        recordOne(t);
        assert CanonCache.save(t.file());
        nextBoot(t);
        String c = t.leaf().getPath();
        assert new CanonCache.Hit(c, "file:" + c + "/", "file:" + c.toLowerCase() + "/").equals(CanonCache.hit(c + "/.")) : CanonCache.hit(c + "/.");
    }

    static void touchedParentMisses() throws Exception {
        Tree t = tree();
        recordOne(t);
        CanonCache.save(t.file());
        java.io.File parent = t.leaf().getParentFile();
        assert parent.setLastModified(parent.lastModified() + 5000);
        nextBoot(t);
        assert CanonCache.hit(t.leaf().getPath() + "/.") == null : "a changed parent folder: stock";
    }

    static void renamedAncestorMisses() throws Exception {
        Tree t = tree();
        recordOne(t);
        CanonCache.save(t.file());
        java.io.File a = new java.io.File(t.root(), "a");
        assert a.setLastModified(a.lastModified() + 5000) : "stands in for a rename inside a (its time changes, B's does not)";
        nextBoot(t);
        assert CanonCache.hit(t.leaf().getPath() + "/.") == null : "a changed ancestor two levels up: stock";
    }

    static void unknownPathMisses() throws Exception {
        Tree t = tree();
        recordOne(t);
        CanonCache.save(t.file());
        nextBoot(t);
        assert CanonCache.hit(t.root().getPath() + "/x") == null;
    }

    static void corruptFileIgnored() throws Exception {
        Tree t = tree();
        java.nio.file.Files.writeString(t.file(), "canon\t1\nP\tonly-two\tfields\n");
        nextBoot(t);
        assert CanonCache.hit("only-two") == null;
        java.nio.file.Files.writeString(t.file(), "canon\t0\n");
        nextBoot(t);
        assert CanonCache.hit("anything") == null : "another format version: empty";
    }

    static void saveDropsUnused() throws Exception {
        Tree t = tree();
        String c = t.leaf().getPath();
        recordOne(t);
        CanonCache.record(c + "/..", t.leaf().getParent(), "u1", "u2");
        CanonCache.save(t.file());
        nextBoot(t);
        assert CanonCache.hit(c + "/.") != null;   // used this boot; the other is not
        CanonCache.save(t.file());
        nextBoot(t);
        assert CanonCache.hit(c + "/.") != null;
        assert CanonCache.hit(c + "/..") == null : "not asked for in the last boot: dropped";
    }

    /** The hook fills a PZFolder exactly as the game's own set() would. */
    static void fieldsMatchStock() throws Exception {
        Tree t = tree();
        var stock = new zombie.ZomboidFileSystem.PZFolder();
        java.io.File f = new java.io.File(t.leaf(), "../c");
        stock.set(f);
        CanonCache.guard.on = true;
        try {
            BootDirPatches.canonSeen(stock);
            var ours = new zombie.ZomboidFileSystem.PZFolder();
            assert BootDirPatches.canonFill(ours, f) : "a hit";
            assert ours.absoluteFile.equals(stock.absoluteFile) && ours.canonicalFile.equals(stock.canonicalFile)
                && ours.canonicalUri.equals(stock.canonicalUri) && ours.lowercaseUri.equals(stock.lowercaseUri)
                : ours.canonicalFile + " " + ours.canonicalUri + " " + ours.lowercaseUri;
        } finally { CanonCache.guard.on = false; }
    }

    static void guardOffIsStock() throws Exception {
        Tree t = tree();
        var stock = new zombie.ZomboidFileSystem.PZFolder();
        stock.set(t.leaf());
        CanonCache.guard.on = false;
        BootDirPatches.canonSeen(stock);
        assert !BootDirPatches.canonFill(new zombie.ZomboidFileSystem.PZFolder(), t.leaf()) : "off: the game's code runs";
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
