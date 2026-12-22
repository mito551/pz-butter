package pzbutter;

import java.io.File;
import java.lang.reflect.Field;
import java.net.URI;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** Plan 30 Task 4: the game's folder questions answered from BootDirs equal the stock answers. */
final class BootDirPatchesTest {
    private BootDirPatchesTest() {}

    static void run() throws Exception {
        searchFoldersParityOutsideLoadMod();
        relParityAllCallers();
        luaListParity();
        canonicalFileParity();
        fileAfterWalkTakesStock();
        BootDirPatches.nativeFs = true;
        BootDirPatches.startWalk(List.of("PZButter", "a"), false);
        if (BootDirs.active()) throw new AssertionError("native Linux must not walk");
        BootDirPatches.nativeFs = false;
        startWalkRules();
        serverNeverStarts();
        needsPzButterInTheList();
        mainMenuEndsTable();
        luaLoadWalksAfresh();
        tableFailureCountsOnItsOwnGuard();
        keyOffIsStock();
        System.out.println("[BootDirPatchesTest] ok");
    }

    /** Lowercase names throughout, so the game's lowercased queries name real paths on a case-sensitive system. */
    static File tree() throws Exception {
        File base = Files.createTempDirectory("pzbdp").toFile();
        for (String r : new String[] {"a", "b"}) {
            File root = new File(base, "mods/" + r);
            for (String d : new String[] {"media/lua/client/deep", "media/lua/server", "media/maps/x/sub", "media/textures"}) new File(root, d).mkdirs();
            for (String f : new String[] {"mod.info", "media/lua/client/one.lua", "media/lua/client/Two.LUA", "media/lua/client/deep/three.lua", "media/lua/server/srv.lua",
                    "media/maps/x/map.info", "media/maps/x/sub/s.bin", "media/textures/t.png"})
                Files.writeString(new File(root, f).toPath(), r);
        }
        return base;
    }

    static List<File> roots(File base) { return List.of(new File(base, "mods/a"), new File(base, "mods/b")); }

    static void on(boolean bootDirCache) throws Exception {
        Settings.load(SelfTest.write("enabled=true\ndefaultsRev=9\nbootDirCache=" + bootDirCache + "\n"));
        BootDirs.guard.arm();
        ModScanPatches.init();
    }

    static void begin(File base) throws Exception {
        on(true);
        BootDirs.sep = File.separatorChar;
        BootDirs.start(roots(base), 2);
        assert BootDirs.awaitAll(5000);
    }

    static void finish() throws Exception { BootDirs.end("test"); on(false); }

    static Object bareFs() throws Exception {
        return ModScanTest.unsafe().allocateInstance(zombie.ZomboidFileSystem.class);
    }

    static void searchFoldersParityOutsideLoadMod() throws Exception {
        File base = tree();
        begin(base);
        try {
            zombie.ZomboidFileSystem self = (zombie.ZomboidFileSystem) bareFs();
            Field f = zombie.ZomboidFileSystem.class.getDeclaredField("loadList");
            f.setAccessible(true);
            List<String> loadList = new ArrayList<>();
            f.set(self, loadList);
            File root = new File(base, "mods/a");
            assert !ModScanPatches.loadModActive;
            assert ModScanPatches.searchFolders(self, root) : "the table answers outside loadMod too";
            List<String> want = ModScanTest.oracle(root);
            assert loadList.equals(want) : loadList + " vs " + want;
            assert ModScanPatches.relFor(null, "x") == null;
            assert !ModScanPatches.searchFolders(self, base) : "a folder above every root is stock";
        } finally { finish(); }
    }

    static void relParityAllCallers() throws Exception {
        File base = tree();
        begin(base);
        try {
            File root = new File(base, "mods/a");
            URI uriBase = new File(root.getPath()).toURI();
            int n = 0;
            for (String s : ModScanTest.oracle(root)) {
                for (String q : new String[] {s, s + "/"}) {
                    String r = ModScanPatches.relFor(uriBase, q);
                    if (r == null) continue;   // stock answers: fine, but the clean tree must hit
                    assert r.equals(new ModScanTestBare().rel(uriBase, q)) : q + " " + r;
                    n++;
                }
            }
            assert n >= 8 : "every caller outside the loadMod window is answered: " + n;
            assert ModScanPatches.relFor(uriBase, new File(base, "elsewhere/x.lua").getPath()) == null : "not under a walked root";
        } finally { finish(); }
    }

    static final class ModScanTestBare {
        String rel(URI b, String s) throws Exception { return ((zombie.ZomboidFileSystem) bareFs()).getRelativeFile(b, s); }
    }

    static void luaListParity() throws Exception {
        java.lang.reflect.Field instF = zombie.ZomboidFileSystem.class.getDeclaredField("instance");
        sun.misc.Unsafe u = ModScanTest.unsafe();
        Object real = zombie.ZomboidFileSystem.instance;   // put back: later tests (TileDefsTest) need the whole one
        u.putObject(u.staticFieldBase(instF), u.staticFieldOffset(instF), bareFs());
        File base = tree();
        File dir = new File(base, "mods/a/media/lua");
        zombie.Lua.LuaManager.loadList = new ArrayList<>();
        zombie.Lua.LuaManager.searchFolders(dir.toURI(), dir);
        List<String> stock = new ArrayList<>(zombie.Lua.LuaManager.loadList);
        assert stock.size() == 4 : stock;

        begin(base);
        try {
            zombie.Lua.LuaManager.loadList = new ArrayList<>();
            KahluaRuntime.walkFolders(dir.toURI(), dir, zombie.Lua.LuaManager.loadList);
            assert zombie.Lua.LuaManager.loadList.equals(stock) : "walkFolders over the table: " + zombie.Lua.LuaManager.loadList + " vs " + stock;
            List<String> only = new ArrayList<>();
            assert KahluaRuntime.tableWalkFolders(dir.toURI(), dir, only) && only.equals(stock) : "table-only walk: " + only;
            assert !KahluaRuntime.tableWalkFolders(dir.toURI(), base, new ArrayList<>()) : "above every root is stock";
        } finally { finish(); u.putObject(u.staticFieldBase(instF), u.staticFieldOffset(instF), real); }
    }

    static void canonicalFileParity() throws Exception {
        File base = tree();
        begin(base);
        try {
            zombie.ZomboidFileSystem bare = (zombie.ZomboidFileSystem) bareFs();
            File media = new File(base, "mods/a/media");
            for (String name : new String[] {"MEDIA", "lua", "LUA", "nothere"}) {
                File dir = name.equalsIgnoreCase("media") ? new File(base, "mods/a") : media;
                File got = BootDirPatches.canonical(dir, name);
                assert got != null && got.getPath().equals(bare.getCanonicalFile(dir, name).getPath()) : name + " " + got;
            }
            File file = new File(base, "mods/a/mod.info");
            assert BootDirPatches.canonical(file, "x").getPath().equals(bare.getCanonicalFile(file, "x").getPath()) : "a file as dir";
            assert BootDirPatches.canonical(base, "mods") == null : "above every root is stock";
        } finally { finish(); }
    }

    /** Accepted limit: until end() a non-verify call returns the walked list; the one-in-64 verify call sees the file. */
    static void fileAfterWalkTakesStock() throws Exception {
        File base = tree();
        begin(base);
        try {
            File dir = new File(base, "mods/a/media/lua/server");
            Files.writeString(new File(dir, "late.lua").toPath(), "x");
            for (int i = 1; i < 64; i++) assert BootDirs.list(dir).length == 1 : "the walk predates late.lua";
            String[] last = BootDirs.list(dir);   // the 64th answer asks the OS
            assert last.length == 2 && BootDirs.differ() == 1 : last.length;
        } finally { finish(); }
    }

    /** A live table is never restarted inside a phase (the game calls loadMods several times in one boot); a phase ends at the main menu, so the next entry walks afresh. */
    static void startWalkRules() throws Exception {
        File base = tree();
        on(true);
        BootDirs.sep = File.separatorChar;
        try {
            var seen = new ArrayList<String>();
            BootDirPatches.modDir = id -> { seen.add(id); return id.equals("gone") ? null : new File(base, "mods/" + id).getPath(); };
            BootDirPatches.startWalk(List.of("PZButter", "a", "gone", "b"), false);
            assert BootDirs.active() && BootDirs.awaitAll(5000);
            assert BootDirs.list(new File(base, "mods/a/media")) != null && BootDirs.list(new File(base, "mods/b/media")) != null;
            BootDirPatches.startWalk(List.of("PZButter", "a"), true);   // ZombieBuddy's entry: a table is live, no restart
            assert seen.size() == 4 : seen;
            assert BootDirs.list(new File(base, "mods/b/media")) != null : "the first walk is still there";
            File late = new File(base, "mods/a/media/lua/server/late.lua");
            Files.writeString(late.toPath(), "x");
            BootDirPatches.startWalk(List.of("PZButter", "a"), false);   // the game calls loadMods several times in one boot: the live table stays
            assert BootDirs.list(new File(base, "mods/b/media")) != null && seen.size() == 4 : "no restart inside a phase";
            BootDirPatches.onMainMenu();   // a phase ends at the main menu: the next entry (a mods apply, a download) walks afresh
            BootDirPatches.startWalk(List.of("PZButter", "a"), false);
            assert BootDirs.awaitAll(5000);
            assert BootDirs.list(new File(base, "mods/b/media")) == null : "b is not in the new list";
            assert java.util.Arrays.asList(BootDirs.list(new File(base, "mods/a/media/lua/server"))).contains("late.lua") : "the new file is seen";
        } finally { BootDirPatches.modDir = BootDirPatches.STOCK_MOD_DIR; finish(); }
    }

    /** A dedicated server asks too, before PZ Butter's Main re-arms the client-only guard: the walk never starts there. */
    static void serverNeverStarts() throws Exception {
        File base = tree();
        on(true);
        try {
            Side.forTest(true, false);
            BootDirPatches.modDir = id -> new File(base, "mods/" + id).getPath();
            BootDirPatches.startWalk(List.of("PZButter", "a"), false);
            assert !BootDirs.active() : "no table on a server";
        } finally { Side.forTest(false, false); BootDirPatches.modDir = BootDirPatches.STOCK_MOD_DIR; finish(); }
    }

    /** PZ Butter preloaded but not in the active list: its Main exits early and never ends the table, so none starts. */
    static void needsPzButterInTheList() throws Exception {
        File base = tree();
        on(true);
        try {
            BootDirPatches.modDir = id -> new File(base, "mods/" + id).getPath();
            BootDirPatches.startWalk(List.of("a", "b"), false);
            assert !BootDirs.active() : "PZButter is not in the list";
        } finally { BootDirPatches.modDir = BootDirPatches.STOCK_MOD_DIR; finish(); }
    }

    /** The table ends at the main menu: nothing is answered from a boot-time walk while the user changes mods or joins a server. */
    static void mainMenuEndsTable() throws Exception {
        File base = tree();
        begin(base);
        try {
            assert BootDirs.active();
            BootDirPatches.onMainMenu();
            assert !BootDirs.active() && BootDirs.list(new File(base, "mods/a/media")) == null;
        } finally { finish(); }
    }

    /**
     * The world load does not call loadMods again, but the table ended at the main menu: the Lua load (LuaManager.LoadDirBase) starts a fresh
     * walk of the last list, so its folder questions are answered from the disk as it is now, not from the boot-time walk.
     */
    static void luaLoadWalksAfresh() throws Exception {
        File base = tree();
        on(true);
        BootDirs.sep = File.separatorChar;
        try {
            BootDirPatches.modDir = id -> new File(base, "mods/" + id).getPath();
            BootDirPatches.lastIds = null;
            BootDirPatches.onLuaLoad();
            assert !BootDirs.active() : "no list yet: nothing to walk";
            BootDirPatches.startWalk(List.of("PZButter", "a"), false);
            assert BootDirs.awaitAll(5000);
            BootDirPatches.onMainMenu();
            assert !BootDirs.active();
            Files.writeString(new File(base, "mods/a/media/lua/server/later.lua").toPath(), "x");
            BootDirPatches.onLuaLoad();
            assert BootDirs.active() && BootDirs.awaitAll(5000);
            assert java.util.Arrays.asList(BootDirs.list(new File(base, "mods/a/media/lua/server"))).contains("later.lua") : "a fresh walk";
            Side.forTest(true, false);
            BootDirPatches.onMainMenu();
            BootDirPatches.onLuaLoad();
            assert !BootDirs.active() : "never on a server";
        } finally { Side.forTest(false, false); BootDirPatches.modDir = BootDirPatches.STOCK_MOD_DIR; finish(); }
    }

    /** A failure in the table route is counted on bootDirCache's own guard, so the default-on row can trip itself. */
    static void tableFailureCountsOnItsOwnGuard() throws Exception {
        File base = tree();
        begin(base);
        try {
            File bad = new File(new File(base, "mods/a").getPath()) { @Override public String getAbsolutePath() { throw new IllegalStateException("boom"); } };
            zombie.ZomboidFileSystem self = (zombie.ZomboidFileSystem) bareFs();
            Field f = zombie.ZomboidFileSystem.class.getDeclaredField("loadList");
            f.setAccessible(true);
            f.set(self, new ArrayList<String>());
            for (int i = 0; i < 5; i++) assert !ModScanPatches.searchFolders(self, bad) : "a failing table is stock";
            assert !BootDirs.guard.on : "five failures switch bootDirCache off";
        } finally { BootDirs.guard.rearm(); finish(); }
    }

    static void keyOffIsStock() throws Exception {
        File base = tree();
        on(false);
        BootDirPatches.startWalk(List.of("a"), false);
        assert !BootDirs.active() : "nothing starts with the key off";
        BootDirs.start(roots(base), 1);   // even a table that exists is not asked while the guard is off
        assert BootDirs.awaitAll(5000);
        try {
            zombie.ZomboidFileSystem self = (zombie.ZomboidFileSystem) bareFs();
            Field f = zombie.ZomboidFileSystem.class.getDeclaredField("loadList");
            f.setAccessible(true);
            f.set(self, new ArrayList<String>());
            assert !ModScanPatches.searchFolders(self, new File(base, "mods/a")) : "stock";
            assert ModScanPatches.relFor(new File(base, "mods/a").toURI(), new File(base, "mods/a/mod.info").getPath()) == null;
            assert BootDirPatches.canonical(new File(base, "mods/a"), "media") == null;
            assert !KahluaRuntime.tableWalkFolders(new File(base, "mods/a").toURI(), new File(base, "mods/a"), new ArrayList<>());
        } finally { BootDirs.end(null); }
    }
}
