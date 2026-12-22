package pzbutter;

import java.util.*;
import java.util.function.*;

/** LugliCoord: verdict table + wiring math, injected predicates (no real Lugli jars here). */
final class LugliCoordTest {
    static void run() throws Exception {
        playerSwitchedTheirsOff();
        tableCoversEveryVerdictRow();
        pzbRowWritesLugliOff();
        bootProgressOffReachesTheLauncher();
        ourPartOffKeepsLugliOn();
        lugliRowForcesOurKeys();
        lateSwitchYieldsOurSide();
        missingLugliFieldYields();
        onlyOptimizationsInstalled();
        clusterOverride();
        logoAlwaysKept();
        mipmapArraysYieldsToFastLoading();
        coordOffDoesNothing();
        genericScanSkipsLugliJars();
        forcedPartAnswersStock();
        bootChoiceMapsProgressRow();
        pageRowsShowsBootScreenOnlyWithLugli();
        bootYieldDefaultsToLoadParallelUnit();
        gameVersionIsMajorMinor();
        premainForcesLugliRows();
        workshopRootFromTheGameFolder();
        coordinationRunsWithModCompatOff();
        System.out.println("[test] LugliCoordTest ok");
    }

    /** C-243 / R-254e: default = the loadParallel unit only; boot=pzb keeps it; boot=lugli = whole boot group; no Fast Loading = nothing. */
    static void bootYieldDefaultsToLoadParallelUnit() {
        Set<String> fl = Set.of("fl");
        Set<String> def = LugliCoord.bootYield(fl, Map.of());
        assert !def.isEmpty() && def.contains("modScanWalk") && def.contains("bootPump") : "loadParallel keys yield: " + def;
        for (String k : def) assert Keys.BY_NAME.get(k).unit() == Unit.LOAD_PARALLEL : k + " is not a loadParallel key";
        assert !def.contains("bootScreen") && !def.contains("bootScreens") : "the boot screen keeps its own row";
        assert LugliCoord.bootYield(fl, Map.of("boot", LugliCoord.Side.PZB)).isEmpty() : "boot=pzb keeps every key";
        assert LugliCoord.bootYield(fl, Map.of("boot", LugliCoord.Side.LUGLI)).size() > def.size() : "boot=lugli yields the whole group";
        assert LugliCoord.bootYield(Set.of("opt"), Map.of()).isEmpty() : "Optimizations alone does not touch the boot group";
    }

    static LugliCoord.Row row(String prop) {
        for (LugliCoord.Row r : LugliCoord.TABLE) if (r.lugliProp().equals(prop)) return r;
        throw new AssertionError("no table row for " + prop);
    }

    static List<String> clusterP = List.of("fastloading.assets", "fastloading.assetcap", "fastloading.assetcapload",
        "fastloading.demandprio", "fastloading.vehtex");
    static List<String> clusterPKeys = List.of("fileThreads", "fileInflight", "textureBufferMb", "demandPrio", "vehicleWarm", "bootPump");

    static void tableCoversEveryVerdictRow() {
        Set<String> props = new TreeSet<>();
        for (LugliCoord.Row r : LugliCoord.TABLE) props.add(r.lugliProp());
        List<String> expect = List.of(
            "lugli.opt.windgate", "lugli.opt.roomindex", "lugli.opt.zextents", "lugli.opt.chunklua",
            "fastloading.assets", "fastloading.assetcap", "fastloading.assetcapload", "fastloading.demandprio", "fastloading.vehtex",
            "fastloading.modwalk", "fastloading.luascan", "fastloading.modinfo", "fastloading.progress", "fastloading.logo",
            "fastloading.dxtprep", "fastloading.pixelprep", "fastloading.paeth", "fastloading.parse",
            "fastloading.luaindex", "fastloading.luamatch", "fastloading.finditem", "fastloading.querycache",
            "fastloading.shadercache", "fastloading.tilejit", "fastloading.tilegeom", "fastloading.metaindex",
            "fastloading.vehiclezones");
        assert props.equals(new TreeSet<>(expect)) : props;
        for (LugliCoord.Row r : LugliCoord.TABLE) {
            assert r.offValue().equals("off") || r.offValue().equals("keep") : r;
            assert r.mod().equals("opt") == r.lugliProp().startsWith("lugli.opt.") : r;
            assert !r.ourKeys().isEmpty() || r.winner() == LugliCoord.Side.OFF : r;
        }
    }

    static void pzbRowWritesLugliOff() {
        Map<String, String> w = LugliCoord.premainWrites(Set.of("fl"), k -> k.equals("findItemOnce"), Map.of());
        assert w.get("fastloading.finditem").equals("off") : w;
    }

    static void bootProgressOffReachesTheLauncher() {
        assert LugliCoord.jsonFlags(true, "butter", true).equals(List.of("-Dfastloading.progress=off"));
        assert LugliCoord.jsonFlags(true, "off", false).size() == 1;
        assert LugliCoord.jsonFlags(true, "lugli", true).isEmpty() && LugliCoord.jsonFlags(false, "butter", true).isEmpty();
        assert LugliCoord.jsonFlags(true, "butter", false).isEmpty();
    }

    static void ourPartOffKeepsLugliOn() {
        Map<String, String> w = LugliCoord.premainWrites(Set.of("fl"), k -> false, Map.of());
        assert w.equals(Map.of("fastloading.logo", "keep")) : w;
    }

    static void lugliRowForcesOurKeys() {
        // LUGLI rows force unconditionally (brief line 13); with lugliPartOn=false only the PZB rows stay silent
        Set<String> f = LugliCoord.mainForces(Set.of("fl"), k -> false, p -> false, Map.of());
        assert f.equals(new TreeSet<>(Set.of("fileThreads", "fileInflight", "textureBufferMb", "demandPrio", "vehicleWarm", "bootPump",
            "modScanWalk", "modReadAhead", "luaListWalk", "modInfoPrefetch", "mipmapArrays", "pngPaethFast",
            "texCompress", "texCompressGpu", "texCompressDiskCache"))) : f;
    }

    static void lateSwitchYieldsOurSide() {
        // a PZB-winner row whose Lugli part is still on: our keys are forced off, Lugli's runs alone
        Set<String> f = LugliCoord.mainForces(Set.of("fl"), k -> true, p -> p.equals("lugli.fastloading.ItemLookup.ON"), Map.of());
        assert f.contains("findItemOnce") : f;
    }

    static void missingLugliFieldYields() {
        // unreadable Lugli field counts as Lugli on: yield (safe side, single work)
        Set<String> f = LugliCoord.mainForces(Set.of("fl"), k -> true, p -> null, Map.of());
        assert f.contains("findItemOnce") : f;
    }

    static void onlyOptimizationsInstalled() {
        Map<String, String> w = LugliCoord.premainWrites(Set.of("opt"), k -> true, Map.of());
        assert w.equals(Map.of("lugli.opt.chunklua", "off", "lugli.opt.roomindex", "off", "lugli.opt.zextents", "off")) : w;
        Set<String> f = LugliCoord.mainForces(Set.of("opt"), k -> true, p -> false, Map.of());
        assert f.equals(Set.of("windGate")) : f;
    }

    static void clusterOverride() {
        // devLugliSide P=pzb: every cluster-P Lugli part written off, no cluster-P key forced
        Map<String, String> w = LugliCoord.premainWrites(Set.of("fl"), k -> true, Map.of("P", LugliCoord.Side.PZB));
        for (String p : clusterP) assert w.get(p).equals("off") : w;
        Set<String> f = LugliCoord.mainForces(Set.of("fl"), k -> false, p -> false, Map.of("P", LugliCoord.Side.PZB));
        for (String k : clusterPKeys) assert !f.contains(k) : f;
        // P=lugli: no cluster-P writes, the cluster's keys are forced
        w = LugliCoord.premainWrites(Set.of("fl"), k -> true, Map.of("P", LugliCoord.Side.LUGLI));
        for (String p : clusterP) assert !w.containsKey(p) : w;
        f = LugliCoord.mainForces(Set.of("fl"), k -> true, p -> false, Map.of("P", LugliCoord.Side.LUGLI));
        for (String k : clusterPKeys) assert f.contains(k) : f;
    }

    static void logoAlwaysKept() {
        Map<String, String> on = LugliCoord.premainWrites(Set.of("fl"), k -> true, Map.of());
        Map<String, String> off = LugliCoord.premainWrites(Set.of("fl"), k -> false, Map.of());
        assert on.get("fastloading.logo").equals("keep") && off.get("fastloading.logo").equals("keep") : on + " / " + off;
        Set<String> f = LugliCoord.mainForces(Set.of("fl"), k -> true, p -> true, Map.of());
        assert !f.contains("logoSkip") : f;
    }

    static void mipmapArraysYieldsToFastLoading() {
        Set<String> f = LugliCoord.mainForces(Set.of("fl"), k -> true, p -> false, Map.of());
        assert f.contains("mipmapArrays") : f;
        Map<String, String> w = LugliCoord.premainWrites(Set.of("fl"), k -> true, Map.of());
        assert !w.containsKey("fastloading.pixelprep") : w;
    }

    static void coordOffDoesNothing() {
        boolean saved = Settings.enabled;
        try {
            Settings.enabled = false;
            assert !LugliCoord.coordOn() : "Settings disabled => coordination off";
            LugliCoord.premain();
            LugliCoord.main();
        } finally {
            Settings.enabled = saved;
        }
    }

    /**
     * R-294: PZ Butter installed under Zomboid/mods (not the Workshop) found no Lugli jar: its own jar has no content/108600
     * above it, and under Proton user.home is C:\\users\\steamuser. The game's folder sits in the same Steam library.
     */
    static void workshopRootFromTheGameFolder() throws Exception {
        java.nio.file.Path lib = java.nio.file.Files.createTempDirectory("lib");
        java.nio.file.Path game = java.nio.file.Files.createDirectories(lib.resolve("steamapps/common/ProjectZomboid"));
        java.nio.file.Path ws = java.nio.file.Files.createDirectories(lib.resolve("steamapps/workshop/content/108600"));
        java.nio.file.Path ownLocal = java.nio.file.Files.createDirectories(lib.resolve("Zomboid/mods/PZButter/42/media/java")).resolve("PZButter.jar");
        assert LugliCoord.workshopRoot(ownLocal, game.toString(), "/nowhere").equals(ws) : LugliCoord.workshopRoot(ownLocal, game.toString(), "/nowhere");
        java.nio.file.Path ownWs = ws.resolve("3611111111/mods/PZButter/42/media/java/PZButter.jar");
        assert LugliCoord.workshopRoot(ownWs, "/elsewhere", "/nowhere").equals(ws) : "the own jar's Workshop copy comes first";
        assert LugliCoord.workshopRoot(null, "/elsewhere", "/home/u").equals(java.nio.file.Path.of("/home/u/.local/share/Steam/steamapps/workshop/content/108600"));
    }

    /** R-295: keys of rows Lugli wins are forced at premain (before rewrites); rows PZ Butter wins wait for main. */
    static void premainForcesLugliRows() {
        Set<String> saved = LugliCoord.installedMemo;
        boolean en = Settings.enabled, wasW = Settings.forced("windGate"), wasR = Settings.forced("roomSquareIndex");
        try {
            Settings.enabled = true;
            LugliCoord.installedMemo = Set.of("opt");
            Settings.unforce("windGate");
            Settings.unforce("roomSquareIndex");
            LugliCoord.premain();
            assert Settings.forced("windGate") : "windgate is Lugli's: ours off at premain";
            assert !Settings.forced("roomSquareIndex") : "roomindex is ours: Lugli's part was switched off instead";
        } finally {
            for (LugliCoord.Row r : LugliCoord.TABLE) System.clearProperty(r.lugliProp());
            LugliCoord.installedMemo = saved;
            Settings.enabled = en;
            if (!wasW) Settings.unforce("windGate");
            if (!wasR) Settings.unforce("roomSquareIndex");
        }
    }

    /** R-294: the coordination checked "42.22" against GitVersion.REVISION, a git hash: it never ran. The installed game is 42.22 or 42.23. */
    static void gameVersionIsMajorMinor() {
        assert Preload.gameVersion().matches("42\\.\\d\\d") && Preload.coordVersion(Preload.gameVersion()) : Preload.gameVersion();   // 42.22 or 42.23, from Core.gameVersion, never the git hash
    }

    /** C-443: the player switched Lugli's winning part off, so ours runs; unset means theirs runs. */
    static void playerSwitchedTheirsOff() {
        assert LugliCoord.mainForces(Set.of("opt"), k -> true, f -> false, Map.of()).contains("windGate");
        System.setProperty("lugli.opt.windgate", "off");
        try {
            assert !LugliCoord.mainForces(Set.of("opt"), k -> true, f -> false, Map.of()).contains("windGate") : "ours runs";
        } finally {
            System.clearProperty("lugli.opt.windgate");
        }
    }

    /** R-294: modCompat=off (the default) returned before LugliCoord.main and ChadCoord.main, so neither ever ran for anyone. */
    static void coordinationRunsWithModCompatOff() {
        boolean en = Settings.enabled;
        java.io.PrintStream old = System.out;
        var buf = new java.io.ByteArrayOutputStream();
        try {
            Settings.enabled = true;
            Settings.load(SelfTest.write("enabled=true\ndefaultsRev=11\nmodCompat=off\n"));
            assert Settings.mode("modCompat").equals("off");
            System.setOut(new java.io.PrintStream(buf, true));
            ModCompat.init();
        } finally {
            System.setOut(old);
            Settings.enabled = en;
        }
        String out = buf.toString();
        assert out.contains("lugliCoord:") && out.contains("chadCoord:") : "both coordinations run with modCompat=off: " + out;
    }

    static void genericScanSkipsLugliJars() {
        // Lugli's own classes never reach the generic conflict scan: no overlap with our patch table
        List<ModCompat.Target> theirs = List.of(
            new ModCompat.Target("lugli.optimizations.WindGate", "gate", true, "opt.jar"),
            new ModCompat.Target("lugli.fastloading.AssetThrottle", "throttle", true, "fl.jar"));
        List<String> log = new ArrayList<>();
        assert ModCompat.apply("auto", ModCompat.ours(), theirs, log::add).isEmpty() && log.isEmpty() : log;
    }

    static void forcedPartAnswersStock() {
        Settings.unforce("fileInflight");
        Settings.unforce("texCompress");
        try {
            Settings.force(Set.of("fileInflight"));
            assert Settings.num("fileInflight") == 0 : "forced numeric answers the stock value 0, got " + Settings.num("fileInflight");
            assert Settings.forced("fileInflight");
            Settings.force(Set.of("texCompress"));
            assert !Settings.flag("texCompress") : "forced flag answers false";
        } finally {
            Settings.unforce("fileInflight");
        Settings.unforce("texCompress");
        }
    }

    static void bootChoiceMapsProgressRow() {
        String boot = BootScreen.COMPAT;
        // butter (default): our screen runs -> Lugli's progress written off; late switch forces ours off
        Map<String, String> w = LugliCoord.premainWrites(Set.of("fl"), k -> k.equals(boot), Map.of());
        assert w.get("fastloading.progress").equals("off") : w;
        Set<String> f = LugliCoord.mainForces(Set.of("fl"), k -> k.equals(boot), p -> false, Map.of());
        assert !f.contains(boot) : f;
        // lugli: override progress -> LUGLI: no write, our screen forced off
        Map<String, LugliCoord.Side> lugli = Map.of("progress", LugliCoord.Side.LUGLI);
        w = LugliCoord.premainWrites(Set.of("fl"), k -> true, lugli);
        assert !w.containsKey("fastloading.progress") : w;
        f = LugliCoord.mainForces(Set.of("fl"), k -> true, p -> false, lugli);
        assert f.contains(boot) : f;
        // off: override progress -> OFF: always written; main() itself forces the boot screen (wiring, not mainForces)
        Map<String, LugliCoord.Side> both = Map.of("progress", LugliCoord.Side.OFF);
        w = LugliCoord.premainWrites(Set.of("fl"), k -> false, both);
        assert w.get("fastloading.progress").equals("off") : w;
        f = LugliCoord.mainForces(Set.of("fl"), k -> false, p -> false, both);
        assert !f.contains(boot) : f;
    }

    static void pageRowsShowsBootScreenOnlyWithLugli() {
        Set<String> saved = LugliCoord.installedMemo;
        try {
            LugliCoord.installedMemo = Set.of();
            assert !Keys.pageRows().contains("mode\tbootScreen\t") : "hidden without Lugli Fast Loading";
            LugliCoord.installedMemo = Set.of("fl");
            assert Keys.pageRows().contains("mode\tbootScreen\tBOOT") : "shown with Lugli Fast Loading";
        } finally {
            LugliCoord.installedMemo = saved;
        }
    }
}
