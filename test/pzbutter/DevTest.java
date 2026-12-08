package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;

final class DevTest {
    private DevTest() {}

    static void run() throws Exception {
        markNames();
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
        sceneGuardTripEnds();
        autoContinueOnce();
        devKeysDefaults();
        routeParse();
        routeBlankIsEmpty();
        routeBadIsNull();
        walkNextWaypoint();
        walkFailedEndsScene();
        walkHops();
        walkEndsWhenStuck();
        virtualKeyHold();
        virtualKeysReleasedOnEnd();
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
        Settings.load(SelfTest.write("enabled=true\n"));
        DevMarks.resetForTest();
        DevMarks.init();
        DevMarks.keyboardReads = 0;
        DevMarks.poll();
        assert DevMarks.keyboardReads == 0;
        Settings.load(SelfTest.write("enabled=false\n"));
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
        Settings.load(SelfTest.write("enabled=true\ndevScene=stand\n"));
        SceneDriver.resetForTest();
        SceneDriver.init();
        Path f = SelfTest.tmp("scene/marks.out").toPath();
        SceneDriver.marksFile = f;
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
        Settings.load(SelfTest.write("enabled=true\n"));
        SceneDriver.resetForTest();
    }

    static void sceneUnsetIdle() {
        Settings.load(SelfTest.write("enabled=true\ndevScene=off\n"));
        SceneDriver.resetForTest();
        SceneDriver.init();
        SceneDriver.onWorldReady();
        SceneDriver.tick(0);
        SceneDriver.tick(100_000);
        assert SceneDriver.phase() == SceneDriver.Phase.IDLE;
        Settings.load(SelfTest.write("enabled=true\n"));
        SceneDriver.resetForTest();
    }

    static void sceneEndEarly() throws Exception {
        Settings.load(SelfTest.write("enabled=true\ndevScene=stand\n"));
        SceneDriver.resetForTest();
        SceneDriver.init();
        Path f = SelfTest.tmp("scene/early.out").toPath();
        SceneDriver.marksFile = f;
        SceneDriver.onWorldReady();
        SceneDriver.tick(1_000);
        SceneDriver.tick(1_000 + 20_000); // window
        SceneDriver.end("player dead");
        int before = java.nio.file.Files.exists(f) ? java.nio.file.Files.readAllLines(f).size() : 0;
        assert before == 4 : before;
        SceneDriver.tick(1_000 + 80_000); // DONE now writes nothing
        int after = java.nio.file.Files.readAllLines(f).size();
        assert after == before : after;
        Settings.load(SelfTest.write("enabled=true\n"));
        SceneDriver.resetForTest();
    }

    static void sceneSecondLoadResets() throws Exception {
        Settings.load(SelfTest.write("enabled=true\ndevScene=stand\ndevSceneQuit=true\n"));
        SceneDriver.resetForTest();
        SceneDriver.init();
        final int[] quits = {0};
        SceneDriver.quit = () -> quits[0]++;
        Path f = SelfTest.tmp("scene/second.out").toPath();
        SceneDriver.marksFile = f;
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
        assert quits[0] == 0 : quits[0];
        Settings.load(SelfTest.write("enabled=true\n"));
        SceneDriver.resetForTest();
    }

    static void sceneGuardTripEnds() throws Exception {
        // I1: the guard switching off mid-scene still ends the scene, releases keys and quits
        Settings.load(SelfTest.write("enabled=true\ndevScene=stand\ndevSceneQuit=true\n"));
        SceneDriver.resetForTest();
        SceneDriver.init();
        final int[] quits = {0};
        SceneDriver.quit = () -> quits[0]++;
        Path f = SelfTest.tmp("scene/trip.out").toPath();
        SceneDriver.marksFile = f;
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
        assert quits[0] == 0 : quits[0];
        SceneDriver.tick(25_000);
        assert quits[0] == 1 : quits[0];
        SceneDriver.tick(30_000);
        assert Files.readAllLines(f).size() == 4;
        Settings.load(SelfTest.write("enabled=true\n"));
        SceneDriver.resetForTest();
    }

    static void sceneQuitTiming() throws Exception {
        final int[] quits = {0};
        // normal end: quit 3 s after scene.end, once, on the main thread's tick
        Settings.load(SelfTest.write("enabled=true\ndevScene=stand\ndevSceneQuit=true\n"));
        SceneDriver.resetForTest();
        SceneDriver.init();
        SceneDriver.quit = () -> quits[0]++;
        SceneDriver.marksFile = SelfTest.tmp("scene/quit.out").toPath();
        SceneDriver.onWorldReady();
        SceneDriver.tick(1000);
        SceneDriver.tick(21_000);
        SceneDriver.tick(81_000); // scene.end
        SceneDriver.tick(83_999);
        assert quits[0] == 0 : quits[0];
        SceneDriver.tick(84_000);
        SceneDriver.tick(90_000);
        assert quits[0] == 1 : quits[0];
        // early end (R2): quit 3 s after end(reason)
        SceneDriver.onWorldReady();
        SceneDriver.tick(100_000);
        SceneDriver.tick(120_000);
        SceneDriver.end("player dead", 130_000);
        SceneDriver.tick(132_999);
        assert quits[0] == 1 : quits[0];
        SceneDriver.tick(133_000);
        assert quits[0] == 2 : quits[0];
        // devSceneQuit=false: never
        Settings.load(SelfTest.write("enabled=true\ndevScene=stand\n"));
        SceneDriver.resetForTest();
        SceneDriver.init();
        SceneDriver.quit = () -> quits[0]++;
        SceneDriver.marksFile = SelfTest.tmp("scene/quit2.out").toPath();
        SceneDriver.onWorldReady();
        SceneDriver.tick(1000);
        SceneDriver.tick(21_000);
        SceneDriver.tick(81_000);
        SceneDriver.tick(200_000);
        assert quits[0] == 2 : quits[0];
        Settings.load(SelfTest.write("enabled=true\n"));
        SceneDriver.resetForTest();
    }

    static void autoContinueOnce() {
        Settings.load(SelfTest.write("enabled=true\ndevAutoContinue=true\n"));
        SceneDriver.init();
        assert SceneDriver.autoContinue() && SceneDriver.autoGuard.on; // the tick returns at once while the guard is off
        Settings.load(SelfTest.write("enabled=true\n"));
        SceneDriver.init();
        assert !SceneDriver.autoContinue() && !SceneDriver.autoGuard.on;
        assert SceneDriver.shouldContinue(true, false);
        assert !SceneDriver.shouldContinue(true, true);
        assert !SceneDriver.shouldContinue(false, false);
        assert !SceneDriver.shouldContinue(false, true);
    }

    static void devKeysDefaults() {
        Settings.load(SelfTest.write("enabled=true\n"));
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
        Settings.load(SelfTest.write("enabled=true\ndevScene=walk\ndevRoute=1,0\n"));
        SceneDriver.resetForTest();
        SceneDriver.init();
        SceneWalk.Fake fake = new SceneWalk.Fake(SceneWalk.Result.FAILED);
        SceneDriver.action = new SceneWalk(fake);
        Path f = SelfTest.tmp("scene/walkfail.out").toPath();
        SceneDriver.marksFile = f;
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
        Settings.load(SelfTest.write("enabled=true\n"));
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
        Settings.load(SelfTest.write("enabled=true\ndevScene=walk\ndevRoute=100,0;0,0\n"));
        SceneWalk.Fake fake = new SceneWalk.Fake(SceneWalk.Result.SUCCEEDED);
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
        SceneWalk.Fake no = new SceneWalk.Fake(SceneWalk.Result.FAILED);
        SceneWalk v = new SceneWalk(no);
        v.start();
        assert no.lastX == 30 : no.lastX;
        v.frame(2_000); assert no.lastX == 15 : no.lastX;
        v.frame(2_016); assert no.lastX == 7 : no.lastX;
        v.frame(2_032); assert no.lastX == 3 : no.lastX;
        v.frame(2_048); // counted: on to waypoint 2 (0,0), which is the start square itself
        assert no.lastX == 0 && no.lastY == 0 : no.lastX + "," + no.lastY;
        Settings.load(SelfTest.write("enabled=true\n"));
    }

    static void walkEndsWhenStuck() throws Exception {
        assert SceneWalk.stuck(0.9, 3_000);
        assert !SceneWalk.stuck(1.0, 3_000);
        assert !SceneWalk.stuck(0.5, 2_000); // window not elapsed yet
        // a frozen position for 3000 ms ends the scene with reason stuck
        Settings.load(SelfTest.write("enabled=true\ndevScene=walk\ndevRoute=1,0\n"));
        SceneDriver.resetForTest();
        SceneDriver.init();
        SceneWalk.Fake fake = new SceneWalk.Fake(SceneWalk.Result.RUNNING);
        SceneDriver.action = new SceneWalk(fake);
        Path f = SelfTest.tmp("scene/walkstuck.out").toPath();
        SceneDriver.marksFile = f;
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
        Settings.load(SelfTest.write("enabled=true\n"));
        SceneDriver.resetForTest();
        // walking 1.5 tiles per second never gets stuck; the scene ends normally
        Settings.load(SelfTest.write("enabled=true\ndevScene=walk\ndevRoute=1,0\n"));
        SceneDriver.resetForTest();
        SceneDriver.init();
        SceneWalk.Fake mover = new SceneWalk.Fake(SceneWalk.Result.RUNNING);
        SceneDriver.action = new SceneWalk(mover);
        Path g = SelfTest.tmp("scene/walkmove.out").toPath();
        SceneDriver.marksFile = g;
        SceneDriver.onWorldReady();
        SceneDriver.tick(1_000);
        SceneDriver.tick(21_000);
        for (int i = 1; i <= 60; i++) {
            mover.x = 1.5 * i;
            SceneDriver.tick(21_000 + i * 1_000L);
        }
        lines = java.nio.file.Files.readAllLines(g);
        assert lines.get(1).contains("failed: stuck") == false : lines.get(1);
        Settings.load(SelfTest.write("enabled=true\n"));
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
        Settings.load(SelfTest.write("enabled=true\ndevScene=stand\n"));
        SceneDriver.resetForTest();
        SceneDriver.init();
        VirtualKeys.hold(5);
        SceneDriver.onWorldReady();
        assert VirtualKeys.heldCount == 0;
        VirtualKeys.hold(5);
        Path f = SelfTest.tmp("scene/vk.out").toPath();
        SceneDriver.marksFile = f;
        SceneDriver.onWorldReady();
        SceneDriver.tick(1_000);
        SceneDriver.tick(1_000 + 20_000); // window
        VirtualKeys.hold(6);
        SceneDriver.end("player dead");
        assert VirtualKeys.heldCount == 0;
        // quit path
        VirtualKeys.hold(7);
        Settings.load(SelfTest.write("enabled=true\ndevScene=stand\ndevSceneQuit=true\n"));
        SceneDriver.resetForTest();
        SceneDriver.init();
        SceneDriver.quit = () -> { };
        SceneDriver.marksFile = SelfTest.tmp("scene/vk2.out").toPath();
        SceneDriver.onWorldReady();
        SceneDriver.tick(1_000);
        SceneDriver.tick(21_000);
        SceneDriver.tick(81_000);
        VirtualKeys.hold(8);
        SceneDriver.tick(84_000);
        assert VirtualKeys.heldCount == 0;
        Settings.load(SelfTest.write("enabled=true\n"));
        SceneDriver.resetForTest();
        VirtualKeys.releaseAll();
    }

    static void steerChoice() {
        assert SceneDrive.steer(0, 0, 0, 60) == SceneDrive.FORWARD;
        assert SceneDrive.steer(0, 45, 0, 60) == (SceneDrive.FORWARD | SceneDrive.RIGHT);
        assert SceneDrive.steer(0, -45, 0, 60) == (SceneDrive.FORWARD | SceneDrive.LEFT);
        assert SceneDrive.steer(0, 2, 0, 60) == SceneDrive.FORWARD;
        assert SceneDrive.steer(0, 5, 0, 60) == (SceneDrive.FORWARD | SceneDrive.RIGHT);
        assert SceneDrive.steer(0, 0, 100, 60) == 0;
    }

    static void driveNoCarEndsScene() throws Exception {
        Settings.load(SelfTest.write("enabled=true\ndevScene=drive\ndevRoute=1,0\n"));
        SceneDriver.resetForTest();
        SceneDriver.init();
        SceneDrive.Fake fake = new SceneDrive.Fake();
        fake.vehicle = null;
        SceneDriver.action = new SceneDrive(fake);
        Path f = SelfTest.tmp("scene/drivenocar.out").toPath();
        SceneDriver.marksFile = f;
        SceneDriver.onWorldReady();
        SceneDriver.tick(1_000);
        SceneDriver.tick(1_000 + 20_000);
        java.util.List<String> lines = java.nio.file.Files.readAllLines(f);
        assert lines.size() == 2 : lines;
        assert lines.get(1).startsWith("mark scene.end ") : lines.get(1);
        Settings.load(SelfTest.write("enabled=true\n"));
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
        int[][] rp = SceneDriver.ringPoints(25, 10, 16, 100, 200);
        for (int[] p : rp) {
            double d = Math.sqrt((p[0] - 100.0) * (p[0] - 100.0) + (p[1] - 200.0) * (p[1] - 200.0));
            assert Math.abs(d - 16.0) <= 1.0 : d;
        }
    }

    static void populationOnce() {
        Settings.load(SelfTest.write("enabled=true\ndevScene=stand\ndevPopulation=25\n"));
        SceneDriver.resetForTest();
        SceneDriver.init();
        final int[] calls = {0};
        SceneDriver.Spawner fake = (x, y, z, c) -> { calls[0]++; return true; };
        SceneDriver.spawner = fake;
        Path f = SelfTest.tmp("pop/once.out").toPath();
        SceneDriver.marksFile = f;
        SceneDriver.onWorldReady();
        SceneDriver.tick(1_000); // settle start -> spawn
        int afterFirst = calls[0];
        assert afterFirst == 3 : afterFirst; // 25 → batches 10, 10, 5
        SceneDriver.tick(1_010);
        assert calls[0] == afterFirst : calls[0];
        SceneDriver.tick(1_000 + 20_000); // window
        SceneDriver.onWorldReady(); // new world load
        SceneDriver.tick(2_000);
        assert calls[0] == 6 : calls[0];
        Settings.load(SelfTest.write("enabled=true\n"));
        SceneDriver.resetForTest();
    }

    static void populationOffNoSpawn() {
        Settings.load(SelfTest.write("enabled=true\ndevScene=stand\ndevPopulation=0\n"));
        SceneDriver.resetForTest();
        SceneDriver.init();
        final int[] calls = {0};
        SceneDriver.Spawner fake = (x, y, z, c) -> { calls[0]++; return true; };
        SceneDriver.spawner = fake;
        SceneDriver.onWorldReady();
        SceneDriver.tick(1_000);
        assert calls[0] == 0 : calls[0];
        Settings.load(SelfTest.write("enabled=true\n"));
        SceneDriver.resetForTest();
    }

    /** Records what apply() called, never touching the game. */
    static final class FakeWeather implements SceneWeather.Weather {
        int storms, hours, fogs, puddles;
        float lastFog = -1f, lastPuddles = -1f;
        int lastHour = -99;

        public void storm() { storms++; }
        public void fog(float v) { fogs++; lastFog = v; }
        public void puddles(float v) { puddles++; lastPuddles = v; }
        public void setHour(int h) { hours++; lastHour = h; }
    }

    static void weatherOffCallsNothing() {
        FakeWeather w = new FakeWeather();
        String t = SceneWeather.apply("off", -1, w);
        assert w.storms == 0 && w.hours == 0 : w.storms + "," + w.hours;
        assert t.equals("") : t;
        Settings.load(SelfTest.write("enabled=true\n"));
        SceneDriver.resetForTest();
    }

    static void stormAndHourSetOnce() {
        FakeWeather w = new FakeWeather();
        String t = SceneWeather.apply("storm", 22, w);
        assert w.storms == 1 : w.storms;
        assert w.hours == 1 : w.hours;
        assert w.lastHour == 22 : w.lastHour;
        assert t.contains("storm") && t.contains("22") : t;
        Settings.load(SelfTest.write("enabled=true\n"));
        SceneDriver.resetForTest();
    }

    /** devWeather=fog holds the fog intensity at 1 once; storm is not triggered. */
    static void fogKindHoldsFog() {
        FakeWeather w = new FakeWeather();
        String t = SceneWeather.apply("fog", 10, w);
        assert w.fogs == 1 && w.lastFog == 1.0f : w.fogs + "," + w.lastFog;
        assert w.storms == 0 : w.storms;
        assert t.contains("fog") && t.contains("10") : t;
        Settings.load(SelfTest.write("enabled=true\n"));
        SceneDriver.resetForTest();
    }

    /** devWeather=puddles holds puddle size and wet ground at 1 once (C-104); an unknown kind names the three built ones. */
    static void puddlesKindHoldsPuddles() {
        FakeWeather w = new FakeWeather();
        String t = SceneWeather.apply("puddles", -1, w);
        assert w.puddles == 1 && w.lastPuddles == 1.0f && w.storms == 0 && w.fogs == 0 : w.puddles + "," + w.lastPuddles;
        assert t.equals("puddles") : t;
        assert SceneWeather.apply("rain", -1, w).endsWith("(only storm, fog and puddles are built)");
    }

    static void hourOutOfRangeIgnored() {
        FakeWeather w = new FakeWeather();
        String t = SceneWeather.apply("off", 24, w);
        assert w.storms == 0 && w.hours == 0 : w.storms + "," + w.hours;
        assert t.contains("24") && t.contains("ignored") : t;
        Settings.load(SelfTest.write("enabled=true\n"));
        SceneDriver.resetForTest();
    }

    static void weatherAppliedOnce() throws Exception {
        // the scene driver applies the hour/weather once per scene, at the settle-start hook
        Settings.load(SelfTest.write("enabled=true\ndevScene=stand\ndevHour=22\n"));
        SceneDriver.resetForTest();
        SceneDriver.init();
        final int[] calls = {0};
        SceneWeather.weather = new SceneWeather.Weather() {
            public void storm() { }
            public void setHour(int h) { calls[0]++; }
        };
        Path f = SelfTest.tmp("scene/wx.out").toPath();
        SceneDriver.marksFile = f;
        SceneDriver.onWorldReady();
        SceneDriver.tick(1_000);
        int afterFirst = calls[0];
        assert afterFirst == 1 : afterFirst;
        SceneDriver.tick(1_010);
        SceneDriver.tick(1_000 + 20_000);
        SceneDriver.tick(1_000 + 80_000);
        // a second world load is a new scene: the hour is applied again, once
        SceneDriver.onWorldReady();
        SceneDriver.tick(2_000);
        assert calls[0] == 2 : calls[0];
        Settings.load(SelfTest.write("enabled=true\n"));
        SceneDriver.resetForTest();
    }
}
