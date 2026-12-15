package pzbutter;

/** Plan boot-io-wine (C-290, C-291): Wine path mapping, the canonical-path cache, the native listing. */
final class BootIoTest {
    private BootIoTest() {}

    static void run() throws Exception {
        driveFormMapsEveryDrive();
        driveFormRejectsUncAndLineBreaks();
        dosdevicesFromEnv();
        assert !Wine.detected() : "not Wine on the build host";
        CanonCache.wineOnly = false;
        try {
            recordSaveLoadHits();
            touchedParentMisses();
            renamedAncestorMisses();
            churnAboveParentStillHits();
            unknownPathMisses();
            corruptFileIgnored();
            saveDropsUnused();
            fieldsMatchStock();
            guardOffIsStock();
        } finally { CanonCache.wineOnly = true; CanonCache.reset(); }
        char sep = BootDirs.sep;
        BootDirs.sep = '\\';   // the tables as Wine builds them
        try {
            parseBuildsTablesInWineOrder();
            errorNamesRootFallsBack();
            scriptListsEveryRootInOneFind();
            truncatedRootFallsBack();
            linkTaintsRoot();
            foldedNamesTaintRoot();
            largeFolderLookups();
            otherDrivesAndUnc();
        } finally { BootDirs.sep = sep; }
        missingFileTimesOut();
        settingsMemoKeepsTypes();
        vpRealFromParentListing();
        premainLinesReplayed();
    }

    /** C-296: under Proton nothing printed at premain reaches the game's log (stdout.txt is empty); the lines are held and replayed. */
    static void premainLinesReplayed() {
        java.io.PrintStream old = System.out;
        var buf = new java.io.ByteArrayOutputStream();
        try {
            Log.holdEarly();
            System.setOut(new java.io.PrintStream(java.io.OutputStream.nullOutputStream()));
            Log.say("wovenJar: a saved jar waits");
            System.setOut(new java.io.PrintStream(buf, true));
            Log.replayEarly();
            Log.replayEarly();   // once only
            Log.say("later");
        } finally { System.setOut(old); }
        String out = buf.toString();
        assert out.contains("premain: wovenJar: a saved jar waits") : out;
        assert out.indexOf("premain: wovenJar") == out.lastIndexOf("premain: wovenJar") : "replayed once: " + out;
        assert !out.contains("premain: later") : "after the replay lines are not held";
    }

    /**
     * C-294 (1): Viewpoint's PackPath.real resolves every pack file through toRealPath (~62 s of Wine calls in R-293). With
     * bootDirCache's listing, a file's real path is its folder's real path plus the listed name; one stock answer teaches the folder.
     */
    static void vpRealFromParentListing() throws Exception {
        java.io.File root = java.nio.file.Files.createTempDirectory("vpreal").toFile().getCanonicalFile();
        java.io.File pack = new java.io.File(root, "media/viewpoint/pack");
        assert pack.mkdirs();
        for (String n : new String[] {"a.txt", "b.txt", "c.txt"}) java.nio.file.Files.writeString(new java.io.File(pack, n).toPath(), "x");
        BootDirs.guard.on = true;
        VpPatches.Memo.reset();
        BootDirs.start(java.util.List.of(root), 1);
        try {
            assert BootDirs.awaitAll(5000);
            java.nio.file.Path a = pack.toPath().resolve("a.txt"), b = pack.toPath().resolve("b.txt"), gone = pack.toPath().resolve("gone.txt");
            assert VpPatches.Memo.lookup(b) == null : "nothing known yet: stock";
            VpPatches.Memo.store(a, a.toRealPath());   // the stock answer for a; teaches the folder
            assert b.toRealPath().equals(VpPatches.Memo.lookup(b)) : VpPatches.Memo.lookup(b);
            assert gone.equals(VpPatches.Memo.lookup(gone)) : "a name the folder does not hold: the folder's real path plus the name, as stock";
            for (int i = 0; i < 200; i++) { var r = VpPatches.Memo.lookup(pack.toPath().resolve("c.txt")); if (r == null) VpPatches.Memo.store(pack.toPath().resolve("c.txt"), pack.toPath().resolve("c.txt").toRealPath()); }
            assert VpPatches.Memo.differ() == 0 : "checked answers match stock";
            String line = VpPatches.Memo.report("test");
            assert line.contains("derived 3") && line.contains("checked 3") && line.contains("differ 0") : line;   // b, gone, c; c checked every 64th hit (C-297)
            BootDirs.end("test");
            VpPatches.Memo.reset();
            VpPatches.Memo.store(a, a.toRealPath());
            assert VpPatches.Memo.lookup(b) == null : "no listing after the boot: stock";
        } finally { BootDirs.end("test"); BootDirs.guard.on = false; VpPatches.Memo.reset(); }
    }

    /**
     * C-293: Settings keeps one memo slot per key name. A flag() read of a text, mode or number key left a Boolean there; the
     * next text()/mode() read cast it to String (wovenJar's save died on it every launch: "Boolean cannot be cast to String")
     * and num() answered its default. Each getter must answer as if the other had never run.
     */
    static void settingsMemoKeepsTypes() {
        String props = "enabled=true\n";
        String mode = null, text = null, num = null;
        for (Keys.Key k : Keys.BY_NAME.values()) {
            if (mode == null && k.type() == Keys.Type.MODE) { mode = k.name(); props += mode + "=on\n"; }
            if (text == null && k.type() == Keys.Type.TEXT) { text = k.name(); props += text + "=x1\n"; }
            if (num == null && k.type() == Keys.Type.NUM && k.role() != Keys.Role.PARAM) num = k.name();
        }
        assert mode != null && text != null && num != null;
        java.io.File f = SelfTest.write(props);
        Settings.load(f);
        String m0 = Settings.mode(mode), t0 = Settings.text(text);
        String n0 = Settings.effective(num);
        Settings.load(SelfTest.write(props + "#\n"));   // a load that parses clears the memo
        Settings.flag(mode); Settings.flag(text); Settings.flag(num);
        assert m0.equals(Settings.mode(mode)) : mode;
        assert t0.equals(Settings.text(text)) : text;
        assert n0.equals(Settings.effective(num)) : num;
        Settings.load(SelfTest.write("enabled=true\n"));
    }

    // ---- C-291 native listing ----

    /** find's records: depth, tab, type, tab, path, NUL; then one "rc=N" record and find's error text. */
    static byte[] listing(String... recs) {
        var sb = new StringBuilder();
        for (String r : recs) sb.append(r).append(r.startsWith("find:") ? "\n" : "\0");
        return sb.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    /** A folder above the scan limit answers from its name index exactly as a small one answers from the scan. */
    static void largeFolderLookups() {
        for (int n : new int[] {3, 16, 17, 400}) {
            BootDirs.Table t = new BootDirs.Table();
            BootDirs.Entry[] es = new BootDirs.Entry[n];
            for (int i = 0; i < n; i++) es[i] = new BootDirs.Entry("File" + i + ".TXT", i % 2 == 1);
            t.dirs.put("z:/m", es);
            for (int i = 0; i < n; i++) assert t.find("z:/m", es, "file" + i + ".txt") == es[i] : n + " " + i;
            assert t.find("z:/m", es, "file" + n + ".txt") == null && t.find("z:/m", es, "File0.TXT") == null : "keys are folded, unknown names miss: " + n;
        }
    }

    static String names(BootDirs.Entry[] es) {
        var sb = new StringBuilder();
        for (BootDirs.Entry e : es) sb.append(e.name()).append(e.dir() ? "/ " : " ");
        return sb.toString().trim();
    }

    static void parseBuildsTablesInWineOrder() {
        var m = WineList.parse(listing("0\td\t/dd/z:/m", "1\tf\t/dd/z:/m/c", "1\td\t/dd/z:/m/A", "2\tf\t/dd/z:/m/A/Z.lua", "2\tf\t/dd/z:/m/A/y.lua", "1\tf\t/dd/z:/m/b.txt", "1\td\t/dd/z:/m/e", "rc=0"), java.util.List.of("Z:\\m"), "/dd");
        BootDirs.Table t = m.get("z:/m");
        assert t != null && !t.tainted : m;
        assert "A/ b.txt c e/".equals(names(t.dirs.get("z:/m"))) : names(t.dirs.get("z:/m"));
        assert "y.lua Z.lua".equals(names(t.dirs.get("z:/m/a"))) : names(t.dirs.get("z:/m/a"));
        assert t.dirs.get("z:/m/e").length == 0 : "an empty folder is in the table";
        assert t.dirs.size() == 3 : t.dirs.keySet();
    }

    /** One find lists every root: a root its errors name is walked in Java, the others are kept; a failure naming no root drops them all. */
    static void errorNamesRootFallsBack() {
        var m = WineList.parse(listing("0\td\t/dd/z:/m", "1\tf\t/dd/z:/m/x", "0\td\t/dd/z:/mods", "rc=1", "find: \u2018/dd/z:/m/x/y\u2019: Permission denied"), java.util.List.of("Z:\\m", "Z:\\mods"), "/dd");
        assert !m.containsKey("z:/m") : "find failed inside this root: the Java walk";
        assert m.containsKey("z:/mods") : "a root whose name only starts like it is fine";
        m = WineList.parse(listing("0\td\t/dd/z:/m", "rc=1", "xargs: something else"), java.util.List.of("Z:\\m"), "/dd");
        assert m.isEmpty() : "a failure that names no root: every root is walked";
        m = WineList.parse(listing("0\td\t/dd/z:/n", "rc=1", "find: '/dd/z:/m': No such file or directory"), java.util.List.of("Z:\\m", "Z:\\n"), "/dd");
        assert m.keySet().equals(java.util.Set.of("z:/n")) : "a missing root: " + m.keySet();
    }

    static void truncatedRootFallsBack() {
        var m = WineList.parse(listing("0\td\t/dd/z:/m", "1\tf\t/dd/z:/m/x"), java.util.List.of("Z:\\m"), "/dd");
        assert m.isEmpty() : "no rc record: incomplete";
    }

    static void linkTaintsRoot() {
        var m = WineList.parse(listing("0\td\t/dd/z:/m", "1\tl\t/dd/z:/m/x", "rc=0"), java.util.List.of("Z:\\m"), "/dd");
        assert m.get("z:/m").tainted;
    }

    static void foldedNamesTaintRoot() {
        var m = WineList.parse(listing("0\td\t/dd/z:/m", "1\td\t/dd/z:/m/Media", "1\td\t/dd/z:/m/media", "rc=0"), java.util.List.of("Z:\\m"), "/dd");
        assert m.get("z:/m").tainted;
    }

    /** The game's mod folders sit on S: (Steam library) and C: (the prefix user's Zomboid): every drive goes through dosdevices; a UNC root is walked in Java. */
    static void otherDrivesAndUnc() {
        assert WineList.driveRoots(java.util.List.of("\\\\srv\\x", "S:\\st\\m", "C:\\u\\Zomboid\\mods\\A")).equals(java.util.List.of("s:/st/m", "c:/u/Zomboid/mods/A"));
        var m = WineList.parse(listing("0\td\t/dd/s:/st/m", "1\tf\t/dd/s:/st/m/x", "rc=0"), java.util.List.of("\\\\srv\\x", "S:\\st\\m"), "/dd");
        assert m.keySet().equals(java.util.Set.of("s:/st/m")) : m.keySet();
        assert "x".equals(names(m.get("s:/st/m").dirs.get("s:/st/m")));
    }

    /** The real script under the host's sh: one find for every root, LD_PRELOAD dropped (Steam's overlay made 350 finds 4x slower). */
    static void scriptListsEveryRootInOneFind() throws Exception {
        var dd = java.nio.file.Files.createTempDirectory("wldd");
        var m1 = java.nio.file.Files.createDirectories(dd.resolve("z:/m/A"));
        java.nio.file.Files.writeString(m1.resolve("y.lua"), "");
        java.nio.file.Files.createDirectories(dd.resolve("z:/n"));
        var tmp = java.nio.file.Files.createTempDirectory("wl");
        var script = java.nio.file.Files.writeString(tmp.resolve("s.sh"), WineList.SCRIPT);
        var roots = java.nio.file.Files.writeString(tmp.resolve("r"), "z:/m\nz:/n\nz:/gone\n");
        var out = tmp.resolve("o.bin");
        new ProcessBuilder("/bin/sh", script.toString(), roots.toString(), out.toString(), dd.toString())
            .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start();
        byte[] got = WineList.await(out, 10_000);
        assert got != null : "no listing";
        var m = WineList.parse(got, java.util.List.of("Z:\\m", "Z:\\n", "Z:\\gone"), dd.toString());
        assert m.keySet().equals(java.util.Set.of("z:/m", "z:/n")) : m.keySet();
        assert "y.lua".equals(names(m.get("z:/m").dirs.get("z:/m/a"))) : m.get("z:/m").dirs;
    }

    static void missingFileTimesOut() throws Exception {
        var p = java.nio.file.Files.createTempDirectory("wl").resolve("never");
        long t0 = System.nanoTime();
        assert WineList.await(p, 50) == null;
        assert (System.nanoTime() - t0) / 1_000_000 < 2000 : "gives up near the timeout";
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
        assert a.renameTo(new java.io.File(t.root(), "a2")) && new java.io.File(t.root(), "a").mkdirs();   // a new, empty "a" where the old one was
        nextBoot(t);
        assert CanonCache.hit(t.leaf().getPath() + "/.") == null : "a renamed ancestor two levels up: the folder is gone, stock";
    }

    /** R-293: Steam and the game write into steamapps and Zomboid all the time; that churn above the parent must not make every entry miss. */
    static void churnAboveParentStillHits() throws Exception {
        Tree t = tree();
        recordOne(t);
        CanonCache.save(t.file());
        java.io.File a = new java.io.File(t.root(), "a");
        assert a.setLastModified(a.lastModified() + 5000) && t.root().setLastModified(t.root().lastModified() + 5000);
        nextBoot(t);
        assert CanonCache.hit(t.leaf().getPath() + "/.") != null : "files coming and going two levels up: still a hit";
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

    static void driveFormMapsEveryDrive() {
        assert "s:/steamapps/w x".equals(Wine.driveForm("S:\\steamapps\\w x")) : Wine.driveForm("S:\\steamapps\\w x");
        assert "z:/home".equals(Wine.driveForm("z:\\home"));
        assert "c:/users/it's".equals(Wine.driveForm("C:\\users\\it's")) : "no shell quoting: the path travels in a file";
    }

    static void driveFormRejectsUncAndLineBreaks() {
        assert Wine.driveForm("\\\\server\\share") == null;
        assert Wine.driveForm("Z:\\a\nb") == null;
        assert Wine.driveForm("Z:") == null;
        assert Wine.driveForm(null) == null;
    }

    static void dosdevicesFromEnv() {
        assert "/p/dosdevices".equals(Wine.dosdevices(java.util.Map.of("WINEPREFIX", "/p", "STEAM_COMPAT_DATA_PATH", "/c")::get));
        assert "/c/pfx/dosdevices".equals(Wine.dosdevices(java.util.Map.of("STEAM_COMPAT_DATA_PATH", "/c")::get));
        assert Wine.dosdevices(java.util.Map.<String, String>of()::get) == null;
    }
}
