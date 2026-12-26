package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;

final class DevTest {
    private DevTest() {}

    static void run() throws Exception {
        markNames();
        sceneWorldSeam();
        markLine();
        markWriteAppends();
        devOffNothing();
        settleStable();
        settleSequence();
        settleTimeout();
        defaultsHaveKeys();
        scenePhases();
        autoPhaseWaitsForItsWindow();
        sceneMarksOnce();
        sceneUnsetIdle();
        sceneEndEarly();
        sceneSecondLoadResets();
        sceneQuitTiming();
        sceneReenter(); sceneGuardTripEnds();
        autoContinueOnce();
        devKeysDefaults();
        routeParse();
        routeBlankIsEmpty();
        routeBadIsNull();
        walkNextWaypoint();
        walkFailedEndsScene();
        walkRefusedBeforeFirstStepAsksAgain();
        standStillIsChosenByShotName();
        walkHops();
        walkEndsWhenStuck();
        virtualKeyHold();
        virtualKeysReleasedOnEnd();
        driveSpotKeepsClearOfCars();
        steerChoice();
        driveNoCarEndsScene();
        virtualKeysOffStock();
        ringBatches();
        ringOnCircle();
        populationOnce();
        populationOffNoSpawn();
        weatherOffCallsNothing();
        stormAndHourSetOnce();
        fogKindHoldsFog();
        puddlesKindHoldsPuddles();
        hourOutOfRangeIgnored();
        weatherAppliedOnce();
        panParse();
        panInterpolates();
        panDrivesCamera();
    }

    static void panParse() {
        java.util.List<double[]> path = ScenePan.parse("# route\n0 0 1 0\n10 0 2 5\n20 4 1 3\n");
        assert path.size() == 3 : path.size();
        assert path.get(2)[0] == 20 && path.get(2)[3] == 3 : java.util.Arrays.toString(path.get(2));
        try {
            ScenePan.parse("0 0 1 0\n1 1\n");
            assert false : "bad line accepted";
        } catch (IllegalArgumentException e) {
            assert e.getMessage().contains("line 2") : e.getMessage();
        }
    }

    static void panInterpolates() {
        java.util.List<double[]> path = ScenePan.parse("0 0 1 0\n10 0 2 5\n");
        double[] p = ScenePan.at(path, 2.5);
        assert Math.abs(p[0] - 5) < 1e-9 && Math.abs(p[2] - 1.5) < 1e-9 : java.util.Arrays.toString(p);
        p = ScenePan.at(path, 9);
        assert Math.abs(p[0] - 10) < 1e-9 && Math.abs(p[2] - 2) < 1e-9 : java.util.Arrays.toString(p);
        p = ScenePan.at(path, 99);
        assert Math.abs(p[0] - 10) < 1e-9 : java.util.Arrays.toString(p);
    }

    static void panDrivesCamera() {
        java.util.List<double[]> path = ScenePan.parse("0 0 1 0\n10 0 2 5\n");
        final java.util.List<double[]> seen = new java.util.ArrayList<>();
        ScenePan pan = new ScenePan(path, (x, y, zoom) -> seen.add(new double[] {x, y, zoom}));
        pan.startAt(1_000);
        pan.frame(1_000);
        pan.frame(3_500);
        pan.frame(6_000);
        assert seen.size() == 3 : seen.size();
        assert Math.abs(seen.get(1)[0] - 5) < 1e-9 && Math.abs(seen.get(1)[2] - 1.5) < 1e-9 : java.util.Arrays.toString(seen.get(1));
        assert Math.abs(seen.get(2)[0] - 10) < 1e-9 : java.util.Arrays.toString(seen.get(2));
    }

    static void markNames() {
        assert DevMarks.nextName(1).equals("w1.start");
        assert DevMarks.nextName(2).equals("w1.end");
        assert DevMarks.nextName(3).equals("w2.start");
        assert DevMarks.nextName(4).equals("w2.end");
    }

    static void markLine() {
        assert DevMarks.line("w1.start", 1700000000123L, null).equals("mark w1.start 1700000000123");
        assert DevMarks.line("scene.end", 5L, "failed: no car").equals("mark scene.end 5 failed: no car");
    }

    static void markWriteAppends() throws Exception {
        Path f = SelfTest.tmp("devmarks/x.out").toPath();
        DevMarks.write(f, "first");
        DevMarks.write(f, "second");
        java.util.List<String> lines = Files.readAllLines(f);
        assert lines.size() == 2 : lines.size();
        assert lines.get(0).equals("first") : lines.get(0);
        assert lines.get(1).equals("second") : lines.get(1);
    }

    static void devOffNothing() {
        SelfTest.load("enabled=true\n");
        DevMarks.resetForTest();
        DevMarks.init();
        DevMarks.keyboardReads = 0;
        DevMarks.poll();
        assert DevMarks.keyboardReads == 0;
        SelfTest.load("enabled=false\n");
        DevMarks.resetForTest();
    }

    static void settleStable() {
        FrameWindow.Stats ok = new FrameWindow.Stats(60, 16, 16, 17, 20, 25, 30, 18);
        assert Settle.stable(ok);
        assert !Settle.stable(new FrameWindow.Stats(60, 16, 16, 17, 30, 40, 50, 35));
        assert !Settle.stable(new FrameWindow.Stats(10, 16, 16, 17, 18, 20, 21, 19));
    }

    static void settleSequence() {
        for (int s = 1; s <= 4; s++) assert Settle.step(true, true, s, s) == Settle.WAIT : s;
        assert Settle.step(true, true, 5, 5) == Settle.SETTLED;
        assert Settle.step(true, true, 0, 6) == Settle.WAIT; // one unstable second restarts the count
        assert Settle.step(true, true, 5, 11) == Settle.SETTLED;
        assert Settle.step(false, true, 5, 12) == Settle.WAIT; // chunks still loading
    }

    static void settleTimeout() {
        assert Settle.step(false, false, 0, 60) == Settle.TIMEOUT;
        assert Settle.step(false, false, 0, 59) == Settle.WAIT;
    }

    static void defaultsHaveKeys() {
        String t = Settings.render(new java.util.Properties());
        assert SelfTest.dflt("devMark=false") : t;
        assert SelfTest.dflt("devMarkKey=F9") : t;
        assert SelfTest.dflt("devAutoContinue=false") : t;
        assert SelfTest.dflt("devScene=off") : t;
        assert SelfTest.dflt("devSceneSettleSec=20") : t;
        assert SelfTest.dflt("devSceneSec=60") : t;
        assert SelfTest.dflt("devSceneQuit=false") : t;
        assert SelfTest.dflt("devPopulation=0") : t;
        assert SelfTest.dflt("devRoute=") : t;
        assert SelfTest.dflt("devWeather=off") : t;
        assert SelfTest.dflt("devHour=-1") : t;
    }

    static void scenePhases() {
        assert SceneDriver.phaseAt(0, 20, 60) == SceneDriver.Phase.SETTLE;
        assert SceneDriver.phaseAt(19_999, 20, 60) == SceneDriver.Phase.SETTLE;
        assert SceneDriver.phaseAt(20_000, 20, 60) == SceneDriver.Phase.WINDOW;
        assert SceneDriver.phaseAt(79_999, 20, 60) == SceneDriver.Phase.WINDOW;
        assert SceneDriver.phaseAt(80_000, 20, 60) == SceneDriver.Phase.DONE;
    }

    /** The auto settle must not end the scene while its own window has not started yet. */
    static void autoPhaseWaitsForItsWindow() {
        assert SceneDriver.autoPhase(false, 0, 5_000, 60) == SceneDriver.Phase.SETTLE;
        assert SceneDriver.autoPhase(true, 0, 5_000, 60) == SceneDriver.Phase.SETTLE      // settled, window not started
                : "a settled scene with no window start yet stays in the settle";
        assert SceneDriver.autoPhase(true, 1_000, 60_999, 60) == SceneDriver.Phase.WINDOW;
        assert SceneDriver.autoPhase(true, 1_000, 61_000, 60) == SceneDriver.Phase.DONE;
    }

    static void sceneMarksOnce() throws Exception {
        SelfTest.load("enabled=true\ndevScene=stand\n");
        SceneDriver.resetForTest();
        SceneDriver.init();
        Path f = SelfTest.tmp("scene/marks.out").toPath();
        SceneDriver.world = new SceneFakes.FakeWorld(f);
        SceneDriver.onWorldReady();
        SceneDriver.tick(1_000); // settle
        SceneDriver.tick(1_000 + 20_000); // window -> start
        SceneDriver.tick(1_000 + 80_000); // done -> end
        java.util.List<String> lines = java.nio.file.Files.readAllLines(f);
        assert lines.size() == 4 : lines;
        assert lines.get(0).startsWith("mark measure.start ") : lines.get(0);
        assert lines.get(1).startsWith("mark scene.start ") : lines.get(1);
        assert lines.get(2).startsWith("mark measure.end ") : lines.get(2);
        assert lines.get(3).startsWith("mark scene.end ") : lines.get(3);
        SelfTest.load("enabled=true\n");
        SceneDriver.resetForTest();
    }

    static void sceneUnsetIdle() {
        SelfTest.load("enabled=true\ndevScene=off\n");
        SceneDriver.resetForTest();
        SceneDriver.init();
        SceneDriver.onWorldReady();
        SceneDriver.tick(0);
        SceneDriver.tick(100_000);
        assert SceneDriver.phase() == SceneDriver.Phase.IDLE;
        SelfTest.load("enabled=true\n");
        SceneDriver.resetForTest();
    }

    static void sceneEndEarly() throws Exception {
        SelfTest.load("enabled=true\ndevScene=stand\n");
        SceneDriver.resetForTest();
        SceneDriver.init();
        Path f = SelfTest.tmp("scene/early.out").toPath();
        SceneDriver.world = new SceneFakes.FakeWorld(f);
        SceneDriver.onWorldReady();
        SceneDriver.tick(1_000);
        SceneDriver.tick(1_000 + 20_000); // window
        SceneDriver.end("player dead");
        int before = java.nio.file.Files.exists(f) ? java.nio.file.Files.readAllLines(f).size() : 0;
        assert before == 4 : before;
        SceneDriver.tick(1_000 + 80_000); // DONE now writes nothing
        int after = java.nio.file.Files.readAllLines(f).size();
        assert after == before : after;
        SelfTest.load("enabled=true\n");
        SceneDriver.resetForTest();
    }

    /** Arch Task 11: zoom, unpause and protectPlayer go through SceneWorld, with no guard failures, and a reset leaves no state behind. */
    static void sceneWorldSeam() throws Exception {
        for (String devZoom : new String[] {"max", "1.5"}) {
            SelfTest.load("enabled=true\ndevScene=stand\ndevZoom=" + devZoom + "\n");
            SceneDriver.resetForTest();
            SceneDriver.init();
            SceneFakes.FakeWorld fw = new SceneFakes.FakeWorld(SelfTest.tmp("scene/seam.out").toPath());
            fw.zoom = new float[] {0.5f, 2.5f};
            SceneDriver.world = fw;
            SceneDriver.onWorldReady();
            SceneDriver.tick(1000);
            SceneDriver.tick(2500);
            assert fw.zoomSets >= 1 && fw.lastZoom == (devZoom.equals("max") ? 2.5f : 1.5f) : devZoom + " " + fw.zoomSets + " " + fw.lastZoom;
            assert fw.protects >= 1 && fw.unpauses >= 1 : "protectPlayer " + fw.protects + ", unpause " + fw.unpauses;
            assert SceneDriver.guard.on : "no guard failure on the fake seam";
            assert SceneDriver.clock().equals(", fake clock");
        }
        // a failing camera stops the hold; a reset then runs clean again (nextZoomMs and zoomLogged are part of the reset)
        SelfTest.load("enabled=true\ndevScene=stand\ndevZoom=max\n");
        SceneDriver.resetForTest();
        SceneDriver.init();
        SceneFakes.FakeWorld bad = new SceneFakes.FakeWorld(SelfTest.tmp("scene/seam2.out").toPath());
        bad.zoomFails = true;
        SceneDriver.world = bad;
        SceneDriver.onWorldReady();
        SceneDriver.tick(1000);
        SceneDriver.tick(5000);
        assert bad.zoomSets == 0;
        SceneDriver.resetForTest();
        SceneDriver.init();
        SceneFakes.FakeWorld ok = new SceneFakes.FakeWorld(SelfTest.tmp("scene/seam3.out").toPath());
        ok.zoom = new float[] {0.5f, 2.5f};
        SceneDriver.world = ok;
        SceneDriver.onWorldReady();
        SceneDriver.tick(1000);
        SceneDriver.tick(2500);
        assert ok.zoomSets >= 1 : "the reset cleared the stopped zoom hold";
        SelfTest.load("enabled=true\n");
        SceneDriver.resetForTest();
    }

    static void sceneSecondLoadResets() throws Exception {
        SelfTest.load("enabled=true\ndevScene=stand\ndevSceneQuit=true\n");
        SceneDriver.resetForTest();
        SceneDriver.init();
        Path f = SelfTest.tmp("scene/second.out").toPath();
        SceneFakes.FakeWorld fw = new SceneFakes.FakeWorld(f);
        SceneDriver.world = fw;
        SceneDriver.onWorldReady();
        SceneDriver.tick(1000);
        SceneDriver.tick(1000 + 20_000);
        SceneDriver.tick(1000 + 80_000);
        SceneDriver.onWorldReady();
        SceneDriver.tick(2000);
        SceneDriver.tick(2000 + 20_000);
        SceneDriver.tick(2000 + 80_000);
        java.util.List<String> lines = java.nio.file.Files.readAllLines(f);
        assert lines.size() == 8 : lines;
        assert lines.get(0).startsWith("mark measure.start ") : lines.get(0);
        assert lines.get(1).startsWith("mark scene.start ") : lines.get(1);
        assert lines.get(2).startsWith("mark measure.end ") : lines.get(2);
        assert lines.get(3).startsWith("mark scene.end ") : lines.get(3);
        assert lines.get(4).startsWith("mark measure.start ") : lines.get(4);
        assert lines.get(5).startsWith("mark scene.start ") : lines.get(5);
        assert lines.get(6).startsWith("mark measure.end ") : lines.get(6);
        assert lines.get(7).startsWith("mark scene.end ") : lines.get(7);
        // no quit from the first scene fires after the reset
        SceneDriver.tick(1000 + 80_000 + 3_000);
        assert fw.quits == 0 : fw.quits;
        SelfTest.load("enabled=true\n");
        SceneDriver.resetForTest();
    }

    static void sceneReenter() throws Exception {
        // devReenter: the first quit leaves to the menu instead; the second scene quits
        SelfTest.load("enabled=true\ndevScene=stand\ndevSceneQuit=true\ndevReenter=true\n");
        SceneDriver.resetForTest();
        SceneDriver.init();
        SceneFakes.FakeWorld fw = new SceneFakes.FakeWorld(Files.createTempFile("pzb-reenter", ".marks"));
        SceneDriver.world = fw;
        for (int scene = 0; scene < 2; scene++) {
            SceneDriver.onWorldReady();
            SceneDriver.tick(1_000);
            SceneDriver.end("player dead");
            SceneDriver.tick(System.currentTimeMillis() + 4_000);   // the quit is due 3 s after the end
            SceneDriver.onWorldExit();
        }
        assert fw.exits == 1 && fw.quits == 1 : fw.exits + " " + fw.quits;
        SelfTest.load("enabled=true\n");
        SceneDriver.resetForTest();
    }

    static void sceneGuardTripEnds() throws Exception {
        // I1: the guard switching off mid-scene still ends the scene, releases keys and quits
        SelfTest.load("enabled=true\ndevScene=stand\ndevSceneQuit=true\n");
        SceneDriver.resetForTest();
        SceneDriver.init();
        Path f = SelfTest.tmp("scene/trip.out").toPath();
        SceneFakes.FakeWorld fw = new SceneFakes.FakeWorld(f);
        SceneDriver.world = fw;
        SceneDriver.onWorldReady();
        SceneDriver.tick(1_000);
        SceneDriver.tick(21_000); // window
        VirtualKeys.hold(30);
        for (int i = 0; i < 5 && SceneDriver.guard.on; i++) SceneDriver.guard.fail(new RuntimeException("test"));
        assert !SceneDriver.guard.on;
        SceneDriver.tick(22_000);
        java.util.List<String> lines = Files.readAllLines(f);
        assert lines.size() == 4 : lines;
        assert lines.get(2).startsWith("mark measure.end 22000 failed: ") : lines.get(2);
        assert lines.get(3).startsWith("mark scene.end 22000 failed: ") : lines.get(3);
        assert VirtualKeys.heldCount == 0 : VirtualKeys.heldCount;
        SceneDriver.tick(24_999);
        assert fw.quits == 0 : fw.quits;
        SceneDriver.tick(25_000);
        assert fw.quits == 1 : fw.quits;
        SceneDriver.tick(30_000);
        assert Files.readAllLines(f).size() == 4;
        SelfTest.load("enabled=true\n");
        SceneDriver.resetForTest();
    }

    static void sceneQuitTiming() throws Exception {
        // normal end: quit 3 s after scene.end, once, on the main thread's tick
        SelfTest.load("enabled=true\ndevScene=stand\ndevSceneQuit=true\n");
        SceneDriver.resetForTest();
        SceneDriver.init();
        SceneFakes.FakeWorld fw = new SceneFakes.FakeWorld(SelfTest.tmp("scene/quit.out").toPath());
        SceneDriver.world = fw;
        SceneDriver.onWorldReady();
        SceneDriver.tick(1000);
        SceneDriver.tick(21_000);
        SceneDriver.tick(81_000); // scene.end
        SceneDriver.tick(83_999);
        assert fw.quits == 0 : fw.quits;
        SceneDriver.tick(84_000);
        SceneDriver.tick(90_000);
        assert fw.quits == 1 : fw.quits;
        // early end (R2): quit 3 s after end(reason)
        SceneDriver.onWorldReady();
        SceneDriver.tick(100_000);
        SceneDriver.tick(120_000);
        SceneDriver.end("player dead", 130_000);
        SceneDriver.tick(132_999);
        assert fw.quits == 1 : fw.quits;
        SceneDriver.tick(133_000);
        assert fw.quits == 2 : fw.quits;
        // devSceneQuit=false: never
        SelfTest.load("enabled=true\ndevScene=stand\n");
        SceneDriver.resetForTest();
        SceneDriver.init();
        SceneFakes.FakeWorld fw2 = new SceneFakes.FakeWorld(SelfTest.tmp("scene/quit2.out").toPath());
        SceneDriver.world = fw2;
        SceneDriver.onWorldReady();
        SceneDriver.tick(1000);
        SceneDriver.tick(21_000);
        SceneDriver.tick(81_000);
        SceneDriver.tick(200_000);
        assert fw2.quits == 0 : fw2.quits;
        SelfTest.load("enabled=true\n");
        SceneDriver.resetForTest();
    }

    static void autoContinueOnce() {
        SelfTest.load("enabled=true\ndevAutoContinue=true\ndevJoin=127.0.0.1:16261:u:p\n");
        DevAutoBoot.init();
        assert DevAutoBoot.active() && DevAutoBoot.guard.on;
        DevAutoBoot.resetForTest();
        assert !DevAutoBoot.active() && !DevAutoBoot.guard.on;
        SelfTest.load("enabled=true\n");
        DevAutoBoot.init();
        assert !DevAutoBoot.active() && !DevAutoBoot.guard.on;
        assert DevAutoBoot.shouldContinue(true, false);
        assert !DevAutoBoot.shouldContinue(true, true);
        assert !DevAutoBoot.shouldContinue(false, false);
        assert !DevAutoBoot.shouldContinue(false, true);
    }

    static void devKeysDefaults() {
        SelfTest.load("enabled=true\n");
        SceneDriver.init();
        assert !SceneDriver.guard.on;
    }

    static void routeParse() {
        int[][] r = SceneDriver.parseRoute("10,0;10,10;0,10");
        assert r != null && r.length == 3;
        assert r[0][0] == 10 && r[0][1] == 0;
        assert r[1][0] == 10 && r[1][1] == 10;
        assert r[2][0] == 0 && r[2][1] == 10;
    }

    static void routeBlankIsEmpty() {
        int[][] r = SceneDriver.parseRoute("");
        assert r != null && r.length == 0;
        int[][] r2 = SceneDriver.parseRoute("   ;  ");
        assert r2 != null && r2.length == 0;
    }

    static void routeBadIsNull() {
        assert SceneDriver.parseRoute("10,0;bad") == null;
        assert SceneDriver.parseRoute("1,2,3") == null;
    }

    static void walkNextWaypoint() {
        assert SceneWalk.next(0, 3) == 1;
        assert SceneWalk.next(2, 3) == 0;
        assert SceneWalk.next(0, 1) == 0;
    }

    static void walkFailedEndsScene() throws Exception {
        int tries = SceneWalk.SETTLE_TRIES;
        SceneWalk.SETTLE_TRIES = 0;
        try { walkFailedEndsScene0(); } finally { SceneWalk.SETTLE_TRIES = tries; }
    }

    /** A walker refused before its first step asks again after the settle wait, and a walker that never gets an answer still ends the scene. */
    static void walkRefusedBeforeFirstStepAsksAgain() throws Exception {
        SelfTest.load("enabled=true\ndevScene=walk\ndevRoute=1,0\n");
        SceneDriver.resetForTest();
        SceneDriver.init();
        SceneFakes.FakeWalk fake = new SceneFakes.FakeWalk(SceneWalk.Result.FAILED);
        SceneDriver.action = new SceneWalk(fake);
        Path f = SelfTest.tmp("scene/walksettle.out").toPath();
        SceneDriver.world = new SceneFakes.FakeWorld(f);
        SceneDriver.onWorldReady();
        SceneDriver.tick(1_000);
        SceneDriver.tick(1_000 + 20_000);
        SceneDriver.tick(1_000 + 20_016);   // refused: held for SETTLE_MS, no failure counted
        SceneDriver.tick(1_000 + 20_032);
        SceneDriver.tick(1_000 + 20_048);
        SceneDriver.tick(1_000 + 20_064);
        assert java.nio.file.Files.readAllLines(f).size() == 2 : "three refusals in a row inside the wait do not end the scene";
        // each settle wait ends in a new request (FakeWalk refuses it once more): 8 waits of 2.5 s, then a refusal counts
        for (long now = 20_100; now <= 37_000; now += 100) SceneDriver.tick(1_000 + now);
        assert java.nio.file.Files.readAllLines(f).size() == 2 : "still asking again while the settle tries last";
        for (long now = 37_100; now <= 50_000; now += 100) SceneDriver.tick(1_000 + now);
        java.util.List<String> lines = java.nio.file.Files.readAllLines(f);
        assert lines.size() == 4 && lines.get(3).contains("failed: path failed") : "after the settle tries the refusals count and end the scene: " + lines;
        SelfTest.load("enabled=true\n");
        SceneDriver.resetForTest();
    }

    /** devScene=stand with devSceneShotName takes the still scene; without it the stand scene stays a bare clock. */
    static void standStillIsChosenByShotName() {
        SelfTest.load("enabled=true\ndevScene=stand\ndevSceneShotName=pzb-test\n");
        SceneDriver.resetForTest();
        SceneDriver.init();
        assert SceneDriver.action instanceof SceneStill : SceneDriver.action;
        SelfTest.load("enabled=true\ndevScene=stand\n");
        SceneDriver.resetForTest();
        SceneDriver.init();
        assert SceneDriver.action == null;
        SceneDriver.resetForTest();
        SelfTest.load("enabled=true\n");
    }

    static void walkFailedEndsScene0() throws Exception {
        SelfTest.load("enabled=true\ndevScene=walk\ndevRoute=1,0\n");
        SceneDriver.resetForTest();
        SceneDriver.init();
        SceneFakes.FakeWalk fake = new SceneFakes.FakeWalk(SceneWalk.Result.FAILED);
        SceneDriver.action = new SceneWalk(fake);
        Path f = SelfTest.tmp("scene/walkfail.out").toPath();
        SceneDriver.world = new SceneFakes.FakeWorld(f);
        SceneDriver.onWorldReady();
        SceneDriver.tick(1_000);
        SceneDriver.tick(1_000 + 20_000);
        SceneDriver.tick(1_000 + 20_016); // fail 1: skip to the next waypoint
        SceneDriver.tick(1_000 + 20_032); // fail 2
        java.util.List<String> lines = java.nio.file.Files.readAllLines(f);
        assert lines.size() == 2 : lines;
        SceneDriver.tick(1_000 + 20_048); // fail 3 in a row: end
        lines = java.nio.file.Files.readAllLines(f);
        assert lines.size() == 4 : lines;
        assert lines.get(3).contains("failed: path failed") : lines.get(3);
        SelfTest.load("enabled=true\n");
        SceneDriver.resetForTest();
    }

    static void walkHops() {
        // an ended walk-to: at the target, or 2+ tiles of progress, succeeded; no progress failed
        assert SceneWalk.arrived(10.6, 10.4, 10, 10, 0, 0);
        assert SceneWalk.arrived(5.0, 0.0, 30, 0, 0, 0);     // stopped short at a fence, 5 tiles walked
        assert !SceneWalk.arrived(0.5, 0.5, 30, 0, 0, 0);    // did not move
        // a far waypoint is walked in hops of at most HOP_TILES toward it
        int[] h = SceneWalk.hop(0, 0, 100, 0, 30);
        assert h[0] == 30 && h[1] == 0 : java.util.Arrays.toString(h);
        h = SceneWalk.hop(10, 10, 10, -90, 30);
        assert h[0] == 10 && h[1] == -20 : java.util.Arrays.toString(h);
        h = SceneWalk.hop(0, 0, 20, 5, 30); // near: the waypoint itself
        assert h[0] == 20 && h[1] == 5 : java.util.Arrays.toString(h);
        // a hop that succeeds short of the waypoint keeps the waypoint; reaching it moves on
        SelfTest.load("enabled=true\ndevScene=walk\ndevRoute=100,0;0,0\n");
        SceneDriver.world = new SceneFakes.FakeWorld();
        SceneFakes.FakeWalk fake = new SceneFakes.FakeWalk(SceneWalk.Result.SUCCEEDED);
        SceneWalk w = new SceneWalk(fake);
        w.start();
        assert fake.lastX == 30 && fake.lastY == 0 : fake.lastX + "," + fake.lastY;
        fake.x = 30; w.frame(1_000);
        assert fake.lastX == 60 : fake.lastX;
        fake.x = 90; w.frame(1_016);
        assert fake.lastX == 100 : fake.lastX;
        fake.x = 100; w.frame(1_032); // waypoint 1 reached: toward 0,0
        assert fake.lastX == 70 : fake.lastX;
        assert w.report().equals("devScene walk: walked 70 tiles, 3 chunks entered") : w.report();   // from x=30: chunks 3, 11, 12
        // a failed far request retries closer (30, 15, 7, 3 tiles) before it counts and skips the waypoint
        SceneFakes.FakeWalk no = new SceneFakes.FakeWalk(SceneWalk.Result.FAILED);
        SceneWalk v = new SceneWalk(no);
        int tries = SceneWalk.SETTLE_TRIES;
        SceneWalk.SETTLE_TRIES = 0;   // this test is about the hop sizes, not the first-step wait
        v.start();
        assert no.lastX == 30 : no.lastX;
        v.frame(2_000); assert no.lastX == 15 : no.lastX;
        v.frame(2_016); assert no.lastX == 7 : no.lastX;
        v.frame(2_032); assert no.lastX == 3 : no.lastX;
        v.frame(2_048); // counted: on to waypoint 2 (0,0), which is the start square itself
        assert no.lastX == 0 && no.lastY == 0 : no.lastX + "," + no.lastY;
        SceneWalk.SETTLE_TRIES = tries;
        SceneDriver.resetForTest();
        SelfTest.load("enabled=true\n");
    }

    static void walkEndsWhenStuck() throws Exception {
        assert SceneWalk.stuck(0.9, 3_000);
        assert !SceneWalk.stuck(1.0, 3_000);
        assert !SceneWalk.stuck(0.5, 2_000); // window not elapsed yet
        // a frozen position for 3000 ms ends the scene with reason stuck
        SelfTest.load("enabled=true\ndevScene=walk\ndevRoute=1,0\n");
        SceneDriver.resetForTest();
        SceneDriver.init();
        SceneFakes.FakeWalk fake = new SceneFakes.FakeWalk(SceneWalk.Result.RUNNING);
        SceneDriver.action = new SceneWalk(fake);
        Path f = SelfTest.tmp("scene/walkstuck.out").toPath();
        SceneDriver.world = new SceneFakes.FakeWorld(f);
        SceneDriver.onWorldReady();
        SceneDriver.tick(1_000);
        SceneDriver.tick(21_000);
        for (long now = 21_100; now <= 30_900; now += 100) { // fake stands still at 0,0
            SceneDriver.tick(now);
        }
        // the first 10 s of a leg are the pathfinder's: no stuck verdict yet
        java.util.List<String> lines = java.nio.file.Files.readAllLines(f);
        assert lines.size() == 2 : lines;
        for (long now = 31_000; now <= 34_200; now += 100) SceneDriver.tick(now);
        lines = java.nio.file.Files.readAllLines(f);
        assert lines.get(3).contains("failed: stuck") : lines.get(3);
        SelfTest.load("enabled=true\n");
        SceneDriver.resetForTest();
        // walking 1.5 tiles per second never gets stuck; the scene ends normally
        SelfTest.load("enabled=true\ndevScene=walk\ndevRoute=1,0\n");
        SceneDriver.resetForTest();
        SceneDriver.init();
        SceneFakes.FakeWalk mover = new SceneFakes.FakeWalk(SceneWalk.Result.RUNNING);
        SceneDriver.action = new SceneWalk(mover);
        Path g = SelfTest.tmp("scene/walkmove.out").toPath();
        SceneDriver.world = new SceneFakes.FakeWorld(g);
        SceneDriver.onWorldReady();
        SceneDriver.tick(1_000);
        SceneDriver.tick(21_000);
        for (int i = 1; i <= 60; i++) {
            mover.x = 1.5 * i;
            SceneDriver.tick(21_000 + i * 1_000L);
        }
        lines = java.nio.file.Files.readAllLines(g);
        assert lines.get(1).contains("failed: stuck") == false : lines.get(1);
        SelfTest.load("enabled=true\n");
        SceneDriver.resetForTest();
    }

    static void virtualKeyHold() {
        VirtualKeys.releaseAll();
        assert VirtualKeys.heldCount == 0;
        VirtualKeys.hold(30);
        assert VirtualKeys.held(30);
        assert VirtualKeys.heldCount == 1;
        VirtualKeys.hold(30); // idempotent
        assert VirtualKeys.heldCount == 1;
        VirtualKeys.release(30);
        assert !VirtualKeys.held(30);
        assert VirtualKeys.heldCount == 0;
        VirtualKeys.release(30); // no negative
        assert VirtualKeys.heldCount == 0;
        VirtualKeys.hold(1); VirtualKeys.hold(2);
        VirtualKeys.releaseAll();
        assert !VirtualKeys.held(1) && !VirtualKeys.held(2);
        assert VirtualKeys.heldCount == 0;
    }

    static void virtualKeysReleasedOnEnd() {
        SelfTest.load("enabled=true\ndevScene=stand\n");
        SceneDriver.resetForTest();
        SceneDriver.init();
        VirtualKeys.hold(5);
        SceneDriver.onWorldReady();
        assert VirtualKeys.heldCount == 0;
        VirtualKeys.hold(5);
        Path f = SelfTest.tmp("scene/vk.out").toPath();
        SceneDriver.world = new SceneFakes.FakeWorld(f);
        SceneDriver.onWorldReady();
        SceneDriver.tick(1_000);
        SceneDriver.tick(1_000 + 20_000); // window
        VirtualKeys.hold(6);
        SceneDriver.end("player dead");
        assert VirtualKeys.heldCount == 0;
        // quit path
        VirtualKeys.hold(7);
        SelfTest.load("enabled=true\ndevScene=stand\ndevSceneQuit=true\n");
        SceneDriver.resetForTest();
        SceneDriver.init();
        SceneDriver.world = new SceneFakes.FakeWorld(SelfTest.tmp("scene/vk2.out").toPath());
        SceneDriver.onWorldReady();
        SceneDriver.tick(1_000);
        SceneDriver.tick(21_000);
        SceneDriver.tick(81_000);
        VirtualKeys.hold(8);
        SceneDriver.tick(84_000);
        assert VirtualKeys.heldCount == 0;
        SelfTest.load("enabled=true\n");
        SceneDriver.resetForTest();
        VirtualKeys.releaseAll();
    }

    // C-373: the drive scene's car must not land on a parked one
    static void driveSpotKeepsClearOfCars() {
        var cars = java.util.List.of(new float[] {13637.1f, 3070.4f});
        assert !SceneDrive.clearOfCars(13634, 3070, cars) && !SceneDrive.clearOfCars(13637, 3077, cars);
        assert SceneDrive.clearOfCars(13629, 3070, cars) && SceneDrive.clearOfCars(0, 0, java.util.List.of());
    }

    static void steerChoice() {
        // C-373: standing with the gas held for 2 s: back 3 s, pass 1.5 s, then on; the other side on the next try
        SceneDrive.Unstick u = new SceneDrive.Unstick();
        int gas = SceneDrive.FORWARD;
        assert u.bits(0, 50, gas) == gas && u.bits(1000, 0, gas) == gas && u.bits(2900, 0, gas) == gas && u.tries == 0;
        assert u.bits(3000, 0, gas) == (SceneDrive.BACK | SceneDrive.LEFT) && u.tries == 1 && u.bits(5999, 9, gas) == (SceneDrive.BACK | SceneDrive.LEFT);
        assert u.bits(6000, 0, gas) == (gas | SceneDrive.RIGHT) && u.bits(7499, 0, gas) == (gas | SceneDrive.RIGHT) && u.bits(7500, 20, gas) == gas;
        assert u.bits(8000, 0, gas) == gas && u.bits(9000, 5, gas) == gas && u.bits(10500, 0, gas) == gas : "moving in between starts the 2 s anew";
        assert u.bits(12500, 0, gas) == (SceneDrive.BACK | SceneDrive.RIGHT) && u.tries == 2;
        SceneDrive.Unstick roll = new SceneDrive.Unstick();
        assert roll.bits(0, 0, 0) == 0 && roll.bits(9000, 0, 0) == 0 && roll.tries == 0 : "without the gas wanted it is not stuck";
        int[] a = {0, 194}, b = {0, 284};
        assert SceneDrive.reached(3, 284, a, b) && SceneDrive.reached(10, 285, a, b) && !SceneDrive.reached(10, 280, a, b) && !SceneDrive.reached(20, 285, a, b);
        assert SceneDrive.steer(0, 0, 0, 60) == SceneDrive.FORWARD;
        assert SceneDrive.steer(0, 45, 0, 60) == (SceneDrive.FORWARD | SceneDrive.RIGHT);
        assert SceneDrive.steer(0, -45, 0, 60) == (SceneDrive.FORWARD | SceneDrive.LEFT);
        assert SceneDrive.steer(0, 2, 0, 60) == SceneDrive.FORWARD;
        assert SceneDrive.steer(0, 5, 0, 60) == (SceneDrive.FORWARD | SceneDrive.RIGHT);
        assert SceneDrive.steer(0, 0, 100, 60) == 0;
        int[][] road = {{0, 194}, {0, 284}, {38, 319}, {400, 319}, {900, 319}, {1328, 319}};   // C-373: the S5 road, 47 degree turn after 284 tiles
        assert SceneDrive.cap(0, 0, road, 0, 120) < 100 && SceneDrive.cap(0, 0, road, 0, 120) > 80 : "a turn is 284 tiles ahead";
        assert SceneDrive.cap(0, 280, road, 1, 120) < 35 : "at the turn";
        assert SceneDrive.cap(60, 319, road, 3, 120) == 120 : "a straight road";
    }

    static void driveNoCarEndsScene() throws Exception {
        SelfTest.load("enabled=true\ndevScene=drive\ndevRoute=1,0\n");
        SceneDriver.resetForTest();
        SceneDriver.init();
        SceneFakes.FakeDrive fake = new SceneFakes.FakeDrive();
        fake.vehicle = null;
        SceneDriver.action = new SceneDrive(fake);
        Path f = SelfTest.tmp("scene/drivenocar.out").toPath();
        SceneDriver.world = new SceneFakes.FakeWorld(f);
        SceneDriver.onWorldReady();
        SceneDriver.tick(1_000);
        SceneDriver.tick(1_000 + 20_000);
        java.util.List<String> lines = java.nio.file.Files.readAllLines(f);
        assert lines.size() == 2 : lines;
        assert lines.get(1).endsWith(" failed: no car: spawn") : lines.get(1);
        assert SceneDriver.guard.failures() == 0 : SceneDriver.guard.failures();
        SelfTest.load("enabled=true\n");
        SceneDriver.resetForTest();
    }

    static void virtualKeysOffStock() {
        VirtualKeys.releaseAll();
        assert VirtualKeys.heldCount == 0;
    }

    static void ringBatches() {
        int[][] rp = SceneDriver.ringPoints(25, 10, 16, 0, 0);
        assert rp.length == 3 : rp.length;
        assert rp[0][2] == 10 : rp[0][2];
        assert rp[1][2] == 10 : rp[1][2];
        assert rp[2][2] == 5 : rp[2][2];
    }

    static void ringOnCircle() {
        String w = SceneDriver.watchLine(new float[] {30, 5, 100, 16}, 2);
        assert w.equals("devPopulation: 4 zombies in the cell, 2 with a target; squares away: nearest 5.0, 10th -1.0, median 30.0; up to 12: 1, 24: 1, 48: 1, farther: 1") : w;
        assert SceneDriver.watchLine(new float[0], 0).contains("0 zombies") : "an empty cell";
        int[][] rp = SceneDriver.ringPoints(25, 10, 16, 100, 200);
        for (int[] p : rp) {
            double d = Math.sqrt((p[0] - 100.0) * (p[0] - 100.0) + (p[1] - 200.0) * (p[1] - 200.0));
            assert Math.abs(d - 16.0) <= 1.0 : d;
        }
    }

    static void populationOnce() {
        SelfTest.load("enabled=true\ndevScene=stand\ndevPopulation=25\n");
        SceneDriver.resetForTest();
        SceneDriver.init();
        SceneFakes.FakeWorld fw = new SceneFakes.FakeWorld(SelfTest.tmp("pop/once.out").toPath());
        SceneDriver.world = fw;
        SceneDriver.onWorldReady();
        SceneDriver.tick(1_000); // settle start -> spawn
        int afterFirst = fw.spawnCalls;
        assert afterFirst == 3 : afterFirst; // 25 -> batches 10, 10, 5
        SceneDriver.tick(1_010);
        assert fw.spawnCalls == afterFirst : fw.spawnCalls;
        SceneDriver.tick(1_000 + 20_000); // window
        SceneDriver.onWorldReady(); // new world load
        SceneDriver.tick(2_000);
        assert fw.spawnCalls == 6 : fw.spawnCalls;
        SelfTest.load("enabled=true\n");
        SceneDriver.resetForTest();
    }

    static void populationOffNoSpawn() {
        SelfTest.load("enabled=true\ndevScene=stand\ndevPopulation=0\n");
        SceneDriver.resetForTest();
        SceneDriver.init();
        SceneFakes.FakeWorld fw = new SceneFakes.FakeWorld();
        SceneDriver.world = fw;
        SceneDriver.onWorldReady();
        SceneDriver.tick(1_000);
        assert fw.spawnCalls == 0 : fw.spawnCalls;
        SelfTest.load("enabled=true\n");
        SceneDriver.resetForTest();
    }

    static void weatherOffCallsNothing() {
        SceneFakes.FakeWorld w = new SceneFakes.FakeWorld();
        String t = SceneDriver.applyWeather("off", -1, w);
        assert w.storms == 0 && w.hours == 0 : w.storms + "," + w.hours;
        assert t.equals("") : t;
        SelfTest.load("enabled=true\n");
        SceneDriver.resetForTest();
    }

    static void stormAndHourSetOnce() {
        SceneFakes.FakeWorld w = new SceneFakes.FakeWorld();
        String t = SceneDriver.applyWeather("storm", 22, w);
        assert w.storms == 1 : w.storms;
        assert w.hours == 1 : w.hours;
        assert w.lastHour == 22 : w.lastHour;
        assert t.contains("storm") && t.contains("22") : t;
        SelfTest.load("enabled=true\n");
        SceneDriver.resetForTest();
    }

    /** devWeather=fog holds the fog intensity at 1 once; storm is not triggered. */
    static void fogKindHoldsFog() {
        SceneFakes.FakeWorld w = new SceneFakes.FakeWorld();
        String t = SceneDriver.applyWeather("fog", 10, w);
        assert w.fogs == 1 && w.lastFog == 1.0f : w.fogs + "," + w.lastFog;
        assert w.storms == 0 : w.storms;
        assert t.contains("fog") && t.contains("10") : t;
        SelfTest.load("enabled=true\n");
        SceneDriver.resetForTest();
    }

    /** devWeather=puddles holds puddle size and wet ground at 1 once (C-104); an unknown kind names the three built ones. */
    static void puddlesKindHoldsPuddles() {
        SceneFakes.FakeWorld w = new SceneFakes.FakeWorld();
        String t = SceneDriver.applyWeather("puddles", -1, w);
        assert w.puddles == 1 && w.lastPuddles == 1.0f && w.storms == 0 && w.fogs == 0 : w.puddles + "," + w.lastPuddles;
        assert t.equals("puddles") : t;
        assert SceneDriver.applyWeather("rain", -1, w).endsWith("(only storm, fog and puddles are built)");
    }

    static void hourOutOfRangeIgnored() {
        SceneFakes.FakeWorld w = new SceneFakes.FakeWorld();
        String t = SceneDriver.applyWeather("off", 24, w);
        assert w.storms == 0 && w.hours == 0 : w.storms + "," + w.hours;
        assert t.contains("24") && t.contains("ignored") : t;
        SelfTest.load("enabled=true\n");
        SceneDriver.resetForTest();
    }

    static void weatherAppliedOnce() throws Exception {
        // the scene driver applies the hour/weather once per scene, at the settle-start hook
        SelfTest.load("enabled=true\ndevScene=stand\ndevHour=22\n");
        SceneDriver.resetForTest();
        SceneDriver.init();
        SceneFakes.FakeWorld fw = new SceneFakes.FakeWorld(SelfTest.tmp("scene/wx.out").toPath());
        SceneDriver.world = fw;
        SceneDriver.onWorldReady();
        SceneDriver.tick(1_000);
        int afterFirst = fw.hours;
        assert afterFirst == 1 : afterFirst;
        SceneDriver.tick(1_010);
        SceneDriver.tick(1_000 + 20_000);
        SceneDriver.tick(1_000 + 80_000);
        // a second world load is a new scene: the hour is applied again, once
        SceneDriver.onWorldReady();
        SceneDriver.tick(2_000);
        assert fw.hours == 2 : fw.hours;
        SelfTest.load("enabled=true\n");
        SceneDriver.resetForTest();
    }
}
