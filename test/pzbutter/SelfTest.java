package pzbutter;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.file.Files;

import me.zed_0xff.zombie_buddy.Patch;

/** Run with java -ea. No framework: each check is a static method, failures are AssertionErrors. */
public final class SelfTest {
    private static final File DIR;
    static {
        try { DIR = Files.createTempDirectory("pzbutter-test").toFile(); }
        catch (IOException e) { throw new RuntimeException(e); }
    }

    public static void main(String[] args) throws Exception {
        boolean ea = false;
        assert ea = true;
        if (!ea) throw new IllegalStateException("run with -ea");
        Settings.legacyLines = true;   // Plan 39: tests written before units isolate one feature by its own line; UnitTest turns it off for itself
        settingsDefaultsWritten();
        settingsRead();
        settingsGarbage();
        revisionGatesOnKnownRevisions();
        setFromUiValid();
        setFromUiRejects();
        setFromUiUnknownKey();
        setValueFromUiNumber();
        setValueFromUiMode();
        rangesMatchSource();
        settingsCache();
        settingsMemoSeesPageWrite();
        claims();
        claimsResolve();
        claimProtocol();
        FramePhase.run();
FrameFeedTest.run();
        GetterMemo.run();
        PZButterSquares.run();
        ChunkSquaresTest.run();
        settingsEntry();
        frameEnd();
        frameInterval();
        frameEnterTwice();
        exitAdviceSuppresses();
        openLogUnwritable();
        frameLogRotates();
        frameFailureDisables();   // last: it switches the clock off
        DeliveryTest.run();
        GuardTest.run();
        UnitTest.run();
        NearnessTest.run();
        BootScreenTest.run();
        LateGlobalsTest.run();
        CacheDirTest.run();
        SlackWorkTest.run();
        LuaTickTest.run();
        LuaTickScanTest.run();
        JvmJsonTest.run();
        CoreIsolateTest.run();
        NvmlTest.run();
        LuaFastCallTest.run();
        UiWritesTest.run();
        LuaIndexTest.run();
        ZombieSpawnTest.run();
        BlendCacheTest.run();
        PstateGovernorTest.run();
        ZbOrderTest.run();
        HotSaveStagesTest.run();
        HotSaveSlackTest.run();
        PhysicsStepTest.run();
        ShadowPrepTest.run();
        LazyPoseTest.run();
        PoolStatsTest.run();
        LightReadTest.run();
        CullSortKeyTest.run();
        VehicleNearTest.run();
        StateMachineFieldTest.run();
        EcsSitesTest.run();
        CondFastTest.run();
        LosFastTest.run();
        LoaderWaitTest.run();
        StateLevelsTest.run();
        ListenerGateTest.run();
        LuaLoadGateTest.run();
        LuaErrorThrottleTest.run();
        LuaOpCensusTest.run();
        LuaJitTest.run();
        WriterCensusTest.run();
        SeeThroughBehindTest.run();
        MapGateTest.run();
        WovenJarTest.run();
        TrainingTest.run();
        GpuSliceTest.run();
        BootPumpWideTest.run();
        InputSpinTest.run();
        ScriptPrepTest.run();
        CostShareTest.run();
        AnimalLosTest.run();
        ZombieExposureTest.run();
        HotSaveWarmTest.run();
        GridGateScansTest.run();
        ScriptTokensTest.run();
        JvmFlagsTest.run();
        ZombieMemoTest.run();
        InvokeQueueStatsTest.run();
        LuaDebugGateTest.run();
        LootTimingTest.run();
        ClassReadAheadTest.run();
        LuaVmTest.run();
        LuaZombieTest.run();
        StreamFastTest.run();
        RecalcPoolTest.run();
        CenterFirstTest.run();
        JoinStepsTest.run();
        LightQueueTest.run();
        BakeMiscTest.run();
        WindGateTest.run();
        RoomSquaresTest.run();
        WeatherTest.run();
        RenderPrepTest.run();
        HordeBatchTest.run();
        BootFastTest.run();
        TileDefsTest.run();
        ArgWritableTest.run();
        GridObjectsTest.run();
        GameFieldsTest.run();
        LuaBudgetTest.run();
        LuaAdviceTest.run();
        LuaBudgetAutoTest.run();
        LuaUiTest.run();
        UiRetainTest.run();
        PipeTest.run();
        PlayerLosTest.run();
        SkinPreTest.run();
        FrameBatchTest.run();
        GlShadowTest.run();
        SmTest.run();
        PrTest.run();
        RevivalTest.run();
        GsTest.run();
        VppPhysicsGateTest.run();
        VhGateTest.run();
        AtmGateTest.run();
        ShelfTest.run();
        VpMemoTest.run();
        VpGateTest.run();
        VpKnobsTest.run();
        VpArtBuildTest.run();
        VpDynResTest.run();
        VpLaddersTest.run();
        VpLodsTest.run();
        VpModelCacheFilesTest.run();
        VpModelCacheTest.run();
        SepBatchTest.run();
        PostBatchTest.run();
        RewriteChainTest.run();
        CallbackPurityTest.run();
        ActionBatchTest.run();
        SoundTest.run();
        EarlyZTest.run();
        WorldTest.run();
        WorldIoTest.run();
        ChunkTest.run();
        ChunkSaveTest.run();
        PathCaseTest.run();
        MeshFreeTest.run();
        LoaderMipsTest.run();
        TexDiskCacheTest.run();
        DrawRecorderTest.run();
        WindowTest.run();
        ModelTest.run();
        NetTest.run();
        TexTest.run();
        BodyLocTest.run();
        ScriptTest.run();
        EnumTest.run();
        ModScanTest.run();
        ModReadTest.run();
        WindowPumpTest.run();
        LightTest.run();
        LuaGateTest.run();
        LuaGlobalsTest.run();
        DevTest.run();
        SceneUiTest.run();
        SpikeTest.run();
        SpansTest.run();
        ChunkShimTest.run();
        FastTest.run();
        AnimTest.run();
        ZbTransformTest.run();
        BootSamplerTest.run();
        BootDirsTest.run();
        BootDirPatchesTest.run();
        ZbScanTest.run();
        ZbsKeysTest.run();
        KeysMetaTest.run();
        RewritesEnabledTest.run();
        OverridesTest.run();
        ResolveTest.run();
        FoldTest.run();
        GuardedTest.run();
        ModJarsTest.run();
        ModCallSitesTest.run();
        HookSafetyTest.run();
        FrameBudgetTest.run();
        LadderTest.run();
        WeatherFxScaleTest.run();
        BoostTest.run();
        CpuTest.run();
        ZombieTest.run();
        AnimSkipTest.run();
        PzvoYieldTest.run();
        MemoryCareTest.run();
        GpuMipsTest.run();
        Bc7Test.run();
        WorkerTest.run();
        RuntimeTest.run();
        CoresTest.run();
        CensusTest.run();
        GpuTest.run();
        Bc3Test.run();
        StreamTest.run();
        LoadTest.run();
        DemandPrioTest.run();
        VehicleWarmTest.run();
        SmallPartsTest.run();
        GpuPstateTest.run();
        SideTest.run();
        ServerTest.run();
        HostTest.run();
        MpClientTest.run();
        NetStatsTest.run();
        CellSpreadTest.run();
        ThirdPartyTest.run();
        TargetsTest.run();
        SquareQueueTest.run();
        SquareSchedulerTest.run();
        SquareDeferTest.run();
        TsarThrottleTest.run();
        CallbacksTest.run();
        DamnGateTest.run();
        PreloadSafetyTest.run();
        VehTrackTest.run();
        ArchTest.run();
        HookShapeTest.run();
        GlTest.run();
        TelemetryTest.run();
        GovernorTest.run();
        LugliCoordTest.run();
        ChadCoordTest.run();
        LuajitCoordTest.run();
        delete(DIR);
        System.out.println("ok");
    }

    static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { throw new RuntimeException(e); }
    }

    static void delete(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) delete(k);
        f.delete();
    }

    static File tmp(String name) {
        File f = new File(DIR, name);
        f.getParentFile().mkdirs();
        return f;
    }

    /** "key=value": the key exists and value is its default (Plan 38: most keys have no template line, so tests ask Keys). */
    static boolean dflt(String kv) {
        int e = kv.indexOf('=');
        Keys.Key k = Keys.BY_NAME.get(kv.substring(0, e));
        return k != null && k.dflt().equals(kv.substring(e + 1));
    }

    static File write(String text) {
        File f = tmp("s" + System.nanoTime() + ".properties");
        try (FileWriter w = new FileWriter(f)) { w.write(text); }
        catch (IOException e) { throw new RuntimeException(e); }
        return f;
    }

    // missing file: written, mod on, frame log off
    static void settingsDefaultsWritten() {
        File f = tmp("missing.properties"); f.delete();
        Settings.load(f);
        assert f.exists() && Settings.enabled && !Settings.frameLog;
        Settings.load(write("enabled=false\n"));
        assert !Settings.enabled;
    }

    static void settingsRead() {
        File f = write("enabled=true\nframeLog=yes\n");
        Settings.load(f);
        assert Settings.enabled && Settings.frameLog;
    }

    // a directory where the file should be: no throw, all off
    static void settingsGarbage() {
        Settings.load(write("enabled=on\n"));
        File d = tmp("dir.properties"); d.mkdirs();
        Settings.load(d);
        assert !Settings.enabled && !Settings.frameLog;
    }

    // the revision gate consults Settings.VERIFIED_REVISIONS: the 42.21 and 42.22 revisions are both
    // verified in this source tree (both censuses ship), anything else keeps the gate closed.
    static void revisionGatesOnKnownRevisions() {
        java.util.Set<String> saved = Settings.VERIFIED_REVISIONS;
        Settings.load(write("enabled=true\ntexCompress=true\n"));
        try {
            assert Settings.flag("texCompress") : "42.21 revision (the test jar) is verified";
            Settings.VERIFIED_REVISIONS = java.util.Set.of();
            assert !Settings.flag("texCompress") : "an unverified revision keeps the gate closed";
            Settings.VERIFIED_REVISIONS = java.util.Set.of("4a0e9546ec", "3d39148846");
            assert Settings.flag("texCompress") : "42.21 and 42.22 are both verified";
        } finally {
            Settings.VERIFIED_REVISIONS = saved;
        }
    }

    static String read(File f) {
        try { return new String(Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.ISO_8859_1); }
        catch (IOException e) { throw new RuntimeException(e); }
    }

    // Settings parses the same bytes once and memoises each key; a different file, forcedOff and the page's write must show through
    static void settingsCache() {
        File f = write("enabled=true\nuiRetained=true\nbakeFrameBudget=5\nzoomEase=0.1,0.2,0.3,0.4\n");
        Settings.load(f);
        assert Settings.flag("uiRetained") && Settings.num("bakeFrameBudget") == 5;
        Settings.load(f);   // same bytes: same answers
        assert Settings.flag("uiRetained") && Settings.num("bakeFrameBudget") == 5;
        Settings.force(java.util.List.of("uiRetained"));   // ModCompat changes forcedOff after a load
        assert !Settings.flag("uiRetained");
        Settings.load(f);   // a load clears forcedOff; the same bytes still give the value
        assert Settings.flag("uiRetained");
        try (FileWriter w = new FileWriter(f)) { w.write("enabled=true\nuiRetained=false\nbakeFrameBudget=99\n"); }
        catch (IOException e) { throw new RuntimeException(e); }
        Settings.load(f);   // other bytes: parsed again
        assert !Settings.flag("uiRetained") && Settings.num("bakeFrameBudget") == 99;
        Settings.load(write("enabled=true\n"));
        assert Settings.num("bakeFrameBudget") == 8 && Settings.text("zoomEase").equals("0.25,0.1,0.25,1.0");
    }

    // the options page writes into the loaded properties: a key read before the write must answer the new value after it
    static void settingsMemoSeesPageWrite() {
        File f = write("enabled=true\nuiTiming=false\n");
        Settings.load(f);
        assert !Settings.flag("uiTiming");
        assert "true".equals(Settings.setFromUi("uiTiming", "true"));
        assert Settings.flag("uiTiming") : "the memo kept the old answer after setFromUi";
    }

    // Plan 19 Task 6: a valid page write is stored and the file updated, atomically (no .tmp left behind)
    static void setFromUiValid() {
        File f = write("enabled=true\nuiTiming=false\n");
        Settings.load(f);
        String r = Settings.setFromUi("uiTiming", "true");
        assert "true".equals(r) && "true".equals(Settings.raw("uiTiming")) && !new File(f.getPath() + ".tmp").exists();
        assert read(f).contains("\noverrides=+uiTiming\n");   // a key without a line of its own is written into overrides (Plan 38 T6)
        Settings.load(f);   // the written file loads it back
        assert "true".equals(Settings.raw("uiTiming"));
    }

    // "yes" is not the page's currency (Focus 4): the old value is returned and the file is unchanged
    static void setFromUiRejects() {
        File f = write("enabled=true\nuiTiming=false\n");
        Settings.load(f);
        String before = read(f);
        String r = Settings.setFromUi("uiTiming", "yes");
        assert "false".equals(r) && "false".equals(Settings.raw("uiTiming")) && before.equals(read(f));
    }

    // a non-boolean key is rejected too: nothing stored, nothing written
    static void setFromUiUnknownKey() {
        File f = write("enabled=true\nuiTiming=false\n");
        Settings.load(f);
        String before = read(f);
        String r = Settings.setFromUi("gpuMaxFrames", "true");
        assert "false".equals(r) && before.equals(read(f));
    }

    // the page's number write: digits are clamped to Keys.RANGE and stored; anything else keeps the old value and the file
    static void setValueFromUiNumber() {
        File f = write("enabled=true\nlightingFps=30\n");
        Settings.load(f);
        assert "30".equals(Settings.uiValue("lightingFps"));
        assert "120".equals(Settings.setValueFromUi("lightingFps", "9999999999999999999999")) : "past long, above the range";
        assert "120".equals(Settings.raw("lightingFps")) && read(f).contains("lightingFps=120");
        assert "0".equals(Settings.setValueFromUi("lightingFps", " -5 ")) : "below the range, trimmed";
        String before = read(f);
        assert "0".equals(Settings.setValueFromUi("lightingFps", "abc")) && before.equals(read(f)) : "garbage keeps the old value";
        assert "-12".equals(Settings.setValueFromUi("audioLimiterCeilingDb", "-40")) : "a range below zero";
        assert Settings.uiValue("uiTiming") == null : "a boolean key is not a number or mode key";
    }

    // the page's mode write: only the key's own choices; modCompat says report where the others say on
    static void setValueFromUiMode() {
        File f = write("enabled=true\nvrr=off\n");
        Settings.load(f);
        assert "auto".equals(Settings.setValueFromUi("vrr", "AUTO")) && "auto".equals(Settings.uiValue("vrr"));
        String before = read(f);
        assert "auto".equals(Settings.setValueFromUi("vrr", "report")) && before.equals(read(f)) : "report is modCompat's word";
        assert "report".equals(Settings.setValueFromUi("modCompat", "report"));
        assert "report".equals(Settings.setValueFromUi("modCompat", "on")) : "on is not a modCompat choice: the stored report stays";
    }

    // Keys.RANGE: every number key (defaultsRev is internal) has one holding its default. Code reads Settings.num(key), which clamps
    // to the same range, so the page clamps exactly as the game does (Plan 38 T2 removed the source scan: nothing restates it now)
    static void rangesMatchSource() {
        for (Keys.Key k : Keys.BY_NAME.values()) {
            if (k.type() != Keys.Type.NUM || k.name().equals("defaultsRev")) continue;
            int[] r = Keys.RANGE.get(k.name());
            assert r != null : "no range for " + k.name();
            int d = Integer.parseInt(k.dflt());
            assert r[0] <= d && d <= r[1] : k.name() + " default " + d + " outside " + r[0] + ".." + r[1];
        }
        for (String name : Keys.RANGE.keySet()) assert Keys.BY_NAME.get(name).type() == Keys.Type.NUM : name + " has a range but is not a number key";
    }

    static void settingsEntry() {
        // entry() writes plain text the way Properties.store does, and falls back to it for the rest
        String[] samples = {"0", "0.25,0.1,0.25,1.0", "a b", "k=v", "t\tx", "u\u00e9", "#c", "", "ObjectTooltip,ISToolTip"};
        for (String s : samples) {   // every value reads back as written (entry may skip escapes Properties.load does not need)
            java.util.Properties p = new java.util.Properties();
            try { p.load(new java.io.StringReader(Settings.entry("key", s) + "\n")); } catch (IOException e) { throw new RuntimeException(e); }
            assert s.equals(p.getProperty("key")) : s;
        }
        for (String line : Settings.render(new java.util.Properties()).split("\n")) {
            int eq = line.indexOf('=');
            if (eq > 0 && !line.startsWith("#"))
                assert Settings.entry(line.substring(0, eq), line.substring(eq + 1)).equals(Settings.entrySlow(line.substring(0, eq), line.substring(eq + 1))) : line;
        }
    }

    // claim protocol: 3 claims in every order -> same winner; single installs; late never evicts; tie -> smaller id
    static void claims() { runClaimChecks(); }
    static void claimsResolve() { runClaimChecks(); }
    static void claimProtocol() { runClaimChecks(); }

    static void runClaimChecks() {
        // tie -> smaller mod id
        PZBClaim.resetForTest();
        int[] inst = { 0, 0 };
        PZBClaim.claim("s", "b", 5, () -> inst[1]++, w -> {});
        PZBClaim.claim("s", "a", 5, () -> inst[0]++, w -> {});
        PZBClaim.resolve();
        assert "a".equals(PZBClaim.owner("s")) : "tie winner";
        // single claim installs
        PZBClaim.resetForTest();
        int[] n = { 0 };
        PZBClaim.claim("s2", "m", 1, () -> n[0]++, w -> {});
        PZBClaim.resolve();
        assert n[0] == 1;
        // 3 claims in all 6 orders -> same winner (core beats xeg beats vqol)
        java.util.List<String> mods = java.util.Arrays.asList("core", "xeg", "vqol");
        int[] prio = { 100, 60, 40 };
        // map mods to priorities fixed
        java.util.Map<String, Integer> pm = new java.util.HashMap<>();
        pm.put("core", 100); pm.put("xeg", 60); pm.put("vqol", 40);
        for (int i = 0; i < 6; i++) {
            PZBClaim.resetForTest();
            int[] calls = new int[3];
            int[] downs = new int[3];
            int idx = 0;
            String[] order = mods.toArray(new String[0]);
            // simple permutation by i
            if (i == 1) { order = new String[]{"core","vqol","xeg"}; }
            if (i == 2) { order = new String[]{"xeg","core","vqol"}; }
            if (i == 3) { order = new String[]{"xeg","vqol","core"}; }
            if (i == 4) { order = new String[]{"vqol","core","xeg"}; }
            if (i == 5) { order = new String[]{"vqol","xeg","core"}; }
            for (String m : order) {
                final int j = mods.indexOf(m);
                PZBClaim.claim("sec", m, pm.get(m), () -> calls[j]++, w -> downs[j]++);
            }
            PZBClaim.resolve();
            assert "core".equals(PZBClaim.owner("sec")) : "winner " + i;
            assert calls[0] == 1 && calls[1] == 0 && calls[2] == 0 : "install counts " + i;
        }
        // late claim never evicts
        PZBClaim.resetForTest();
        int[] a = { 0 }, b = { 0 };
        int[] downB = { 0 };
        PZBClaim.claim("late", "a", 10, () -> a[0]++, w -> {});
        PZBClaim.resolve();
        assert "a".equals(PZBClaim.owner("late"));
        PZBClaim.claim("late", "b", 1, () -> b[0]++, w -> { downB[0]++; });
        assert "a".equals(PZBClaim.owner("late"));
        assert a[0] == 1 && b[0] == 0;
        assert downB[0] == 1;
    }

    // 16.667 ms since the last frame started, 4.2 ms inside frameStep, 3.5 ms CPU
    static void frameEnd() {
        FrameClock.on = true;
        long n = FrameClock.frameNo;
        FrameClock.end(16_667_000L, 4_200_000L, 3_500_000L);
        assert FrameClock.frameNo == n + 1 && Math.abs(FrameClock.intervalMs - 16.667) < 1e-9
            && Math.abs(FrameClock.stepMs - 4.2) < 1e-9 && FrameClock.cpuMs == 3.5;
    }

    // the interval spans the wait outside frameStep; the step does not
    static void frameInterval() {
        FrameClock.enter(); FrameClock.exit();
        sleep(30);
        FrameClock.enter(); FrameClock.exit();
        assert FrameClock.intervalMs >= 30 && FrameClock.stepMs < 30;
    }

    // enter, (no exit), enter, exit: one frame, step measured from the second enter
    static void frameEnterTwice() {
        FrameClock.enter(); sleep(80); FrameClock.enter(); long n = FrameClock.frameNo; FrameClock.exit();
        assert FrameClock.frameNo == n + 1 && FrameClock.stepMs < 50;
        FrameClock.exit();   // no start stored: no frame
        assert FrameClock.frameNo == n + 1;
    }

    // unwritable path: no log, clock stays on, nothing thrown
    static void openLogUnwritable() {
        FrameClock.openLog(new File("/proc/pzbutter-no/frames.out"));
        assert FrameClock.on && FrameClock.log == null;
    }

    // limit lowered to 1 KB: frames.out.1 appears, frames.out restarts small
    static void frameLogRotates() {
        File f = tmp("log/frames.out"); FrameClock.logLimit = 1024; FrameClock.openLog(f);
        for (int i = 0; i < 200; i++) FrameClock.end(16_000_000L, 8_000_000L, 8_000_000L);
        FrameClock.flush();
        assert new File(f.getPath() + ".1").exists() && f.length() > 0 && f.length() < 1024;
        FrameClock.logLimit = 50L << 20;
    }

    // writer closed under it: IOExceptions -> clock off after 5 failures, nothing thrown
    static void frameFailureDisables() throws RuntimeException {
        FrameClock.openLog(tmp("fail/frames.out"));
        FrameClock.guard.on = true;   // the trip is the guard's: the test sets the clock on directly, so arm the guard too
        try { FrameClock.log.close(); } catch (IOException e) { throw new RuntimeException(e); }
        for (int i = 0; i < 5; i++) FrameClock.end(1_000_000L, 1_000_000L, 1_000_000L);
        assert !FrameClock.on;
    }

    // ByteBuddy inlines advice into frameStep; an exception from the exit advice must not reach the game
    static void exitAdviceSuppresses() {
        try {
            Patch.OnExit a = Patches.Frame.class.getMethod("exit").getAnnotation(Patch.OnExit.class);
            assert a.suppress() == Throwable.class && a.onThrowable() == Throwable.class;
        } catch (NoSuchMethodException e) { throw new AssertionError(e); }
    }

}
