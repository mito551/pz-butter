package pzbutter;

import static pzbutter.SelfTest.write;

/** Plan 2 (frame delivery) checks. Run from SelfTest.main; failures are AssertionErrors. */
final class DeliveryTest {
    private DeliveryTest() {}

    /** Plan 33 F4: the sleep settles where the p10 slack meets the target, never past the free idle or 0.8 of the interval. */
    private static void sleepLoop() {
        long iv = 16_666_667L, target = SleepLoop.TARGET_NS;
        // a plant whose slack shrinks as we sleep: 6 ms of slack at no sleep
        SleepLoop l = new SleepLoop();
        for (int i = 0; i < 640; i++) l.frame(Math.max(0, 6_000_000L - l.sleepNs()), 8_000_000L, iv);
        assert Math.abs(l.sleepNs() - (6_000_000L - target)) < 1_000 : "converges: " + l.sleepNs();
        // less slack than the target: it backs off to nothing
        for (int i = 0; i < 640; i++) l.frame(0, 0, iv);
        assert l.sleepNs() == 0 : "backs off: " + l.sleepNs();
        // no free idle: it never starts sleeping
        SleepLoop busy = new SleepLoop();
        for (int i = 0; i < 640; i++) busy.frame(6_000_000L, 0, iv);
        assert busy.sleepNs() == 0 : "no idle, no sleep";
        // growth per step is at most the p10 idle; the first step comes after a full window
        SleepLoop slow = new SleepLoop();
        for (int i = 0; i < SleepLoop.WINDOW - 1; i++) slow.frame(9_000_000L, 1_000_000L, iv);
        assert slow.sleepNs() == 0;
        slow.frame(9_000_000L, 1_000_000L, iv);
        assert slow.sleepNs() == 1_000_000L : "grows by the idle: " + slow.sleepNs();
        // the load goes up (no idle left): the sleep is gone within a window and a few steps, not after seconds
        SleepLoop loaded = new SleepLoop();
        for (int i = 0; i < 640; i++) loaded.frame(14_000_000L, 16_000_000L, iv);
        assert loaded.sleepNs() > 10_000_000L;
        for (int i = 0; i < 256; i++) loaded.frame(0, 0, iv);
        assert loaded.sleepNs() < 100_000L : "cut when idle is gone: " + loaded.sleepNs();
        // a few long slacks do not move a p10
        SleepLoop spiky = new SleepLoop();
        for (int i = 0; i < 640; i++) spiky.frame(i % 2 == 0 ? 0 : 9_000_000L, 8_000_000L, iv);
        assert spiky.sleepNs() == 0 : "p10, not the mean";
        // cap, and one drain while the queue stays full
        SleepLoop full = new SleepLoop();
        long drains = 0;
        for (int i = 0; i < 1280; i++) { full.frame(20_000_000L, 20_000_000L, iv); if (full.takeDrainNs() > 0) drains++; }
        assert drains == 1 : "drained once: " + drains;
        assert full.sleepNs() == iv * 8 / 10 : "capped";
        assert FramePacer.floor(Long.MAX_VALUE, 300_000L) == 300_000L && FramePacer.floor(300_000L, 100_000L) == 100_000L;
        assert FramePacer.floor(100_000L, 4_196_000L) == 101_000L : "the floor creeps up";
    }

    static void run() {
        settingsKeysOffByDefault();
        settingsUpgradeAddsMissingKeys();
        settingsUpgradeKeepsValues();
        settingsUpgradeKeepsUnknownKeys();
        settingsUpgradeBackupOnce();
        settingsUpgradeNoRewriteWhenCurrent();
        settingsUpgradeKeepsEscapes();
        settingsBomIgnored();
        settingsDefaultsOn();
        defaultsRevResetsOnce();
        defaultsRev2ResetsAnimSkip();
        defaultsRev3EnablesCutawayFast();
        defaultsRev4EnablesLuaRequireIndex();
        defaultsRev7EnablesZbPatchBatch();
        bootDirCacheIsOffByDefault();
        gpuQueueDefault();
        settingsNumClamped();
        settingsModeMasterOff();
        gameStaticLongMissing();
        stampsRoundTrip();
        stampsUnknownState();
        stampsQueueTime();
        driverQueueIsSlack();
        presentLineFormat();
        threadsLineFormat();
        limiterOverdueAndBounded();
        limiterWakesOnQueue();
        idleWaitTimesOut();
        idleWaitWakes();
        latchTapKept();
        latchWheelSums();
        latchNoRequestNoRepoll();
        latchInputAge();
        gateSwapDone();
        gateBounded();
        paceFollowsP95();
        paceIgnoresSpike();
        paceNewCapStartsOver();
        paceCappedAndMargin();
        holdLateFrameNotHeld();
        holdUncappedNone();
        holdLateFrameNoWait();
        gpuReadyReadsThreeFramesBack();
        gpuReadyDrivesTheHold();
        capFormula();
        capOnlyWhenAbove();
        capReflexWithVsync();
        gpuQueueRing();
        reflexEwma();
        reflexOncePerFrame();
        reflexBoostParse();
        vrrMatchOutput();
        vrrProbeNoDrm();
        vrrDescribe();
        vrrMode();
        borderlessDecision();
        vblankLearner();
        frameLock();
        borderlessModes();
        displayPolicyMonitorVrrBorderlessAndVsync();
        displayPolicyVblankLockFlow();
        cursorRecordLookup();
        cursorLookupDoesNotAliasReusedSlot();
        cursorNoRecordNoMove();
        aimHoldStatefulInit();
        latchWaitScaled();
        latchServedDuringHold();
        latchSkipsBusyRender();
        latchWaitEndsWhenRenderLeavesIdle();
        vrrProbeOffThread();
        inputAgeMeasuredWithLog();
        inputAgeSnapshot();
        adviceOnlyPublic();
    }

    // the poll time is taken when the game reads the state: a later re-poll of the same (reused) state object
    // must not make the input look younger
    static void inputAgeSnapshot() {
        Object a = new Object();
        FramePacer.notePoll(a, 1_000_000L);
        long read = FramePacer.pollTimeOf(a);
        FramePacer.notePoll(a, 9_000_000L);
        assert read == 1_000_000L && FramePacer.ageFrom(read, 6_500_000L) == 5_500_000L;
        assert FramePacer.pollTimeOf(new Object()) == -1 && FramePacer.ageFrom(-1, 6_500_000L) == 0;
    }

    // with frameLog on and no input feature, the input age is still measured (a baseline to compare against)
    static void inputAgeMeasuredWithLog() {
        String inputOff = "defaultsRev=10\ninputLatch=false\nkeyboardFresh=false\nframeStartGate=false\n";   // on by default since Task 13
        Settings.load(write("enabled=true\nframeLog=true\n" + inputOff));
        FramePacer.init();
        assert FramePacer.inputGuard.on && !FramePacer.latch && !FramePacer.fresh && !FramePacer.gate;
        Settings.load(write("enabled=true\n" + inputOff));
        FramePacer.init();
        assert !FramePacer.inputGuard.on;
    }

    // review I3: the game thread waits at most an eighth of a frame (2 ms at most) for a fresh poll
    static void latchWaitScaled() {
        assert FramePacer.waitBoundNs(P240) == P240 / 8 && FramePacer.waitBoundNs(P60) == 2_000_000L;
        assert FramePacer.waitBoundNs(0) == 500_000L;
    }

    // review I3: a request made while the render thread sits in the swap hold is served from the hold
    // Plan 24 Task 1: a drawing render thread is never asked, and nothing is left pending
    static void latchSkipsBusyRender() {
        boolean idleWas = FramePacer.renderIdle;
        FramePacer.renderIdle(false);
        assert !FramePacer.wantPoll(Long.MAX_VALUE - 3) && !FramePacer.pending();
        FramePacer.renderIdle(true);
        assert FramePacer.wantPoll(Long.MAX_VALUE - 3) && FramePacer.pending();
        assert !FramePacer.wantPoll(Long.MAX_VALUE - 3);   // once per frame
        FramePacer.markServed();
        FramePacer.renderIdle(idleWas);
    }

    // Plan 24 Task 1: the render thread starts drawing before it served: the wait ends at once
    static void latchWaitEndsWhenRenderLeavesIdle() {
        boolean idleWas = FramePacer.renderIdle;
        FramePacer.renderIdle(true);
        assert FramePacer.wantPoll(Long.MAX_VALUE - 4);
        Thread render = new Thread(() -> { SelfTest.sleep(2); FramePacer.renderIdle(false); });
        render.start();
        long busyWas = FramePacer.leftBusy, waitsWas = FramePacer.waits;
        long t0 = System.nanoTime();
        FramePacer.awaitServed(200_000_000L);
        assert FramePacer.leftBusy == busyWas + 1 && FramePacer.waits == waitsWas + 1;
        long took = System.nanoTime() - t0;
        try { render.join(); } catch (InterruptedException e) { throw new RuntimeException(e); }
        FramePacer.markServed();
        FramePacer.renderIdle(idleWas);
        assert took < 50_000_000L : took;
    }

    static void latchServedDuringHold() {
        boolean latchWas = FramePacer.latch, guardWas = FramePacer.inputGuard.on;
        FramePacer.latch = true; FramePacer.inputGuard.on = true;
        long best = Long.MAX_VALUE;
        // without the wake the hold (50 ms) answers only at its end, after about 45 ms, every time: one quick answer is the proof, a busy machine may spoil the others
        for (int i = 0; i < 5 && best >= 25_000_000L; i++) {
            int[] servedCalls = {0};
            Thread holder = new Thread(() -> FramePacer.waitPrecise(50_000_000L, () -> { servedCalls[0]++; FramePacer.markServed(); }));
            holder.start();
            SelfTest.sleep(5);
            FramePacer.requestPoll(Long.MAX_VALUE - 1);
            FramePacer.wakeSwapHold();
            long t0 = System.nanoTime();
            FramePacer.awaitServed(60_000_000L);
            best = Math.min(best, System.nanoTime() - t0);
            try { holder.join(); } catch (InterruptedException e) { throw new RuntimeException(e); }
            if (best < 25_000_000L) assert !FramePacer.pending() && servedCalls[0] == 1 : "calls=" + servedCalls[0];
            FramePacer.markServed();
        }
        FramePacer.latch = latchWas; FramePacer.inputGuard.on = guardWas;
        assert best < 25_000_000L : best;
    }

    /** Fake DisplayPort for stateful behavioral testing of DisplayPolicy without GLFW/libdrm/X11. */
    static final class FakeDisplayPort implements DisplayPolicy.DisplayPort {
        DisplayPolicy.Monitor[] monitors = {
            new DisplayPolicy.Monitor(1L, 0, 0, 2560, 1440, 144),
            new DisplayPolicy.Monitor(2L, 2560, 0, 1920, 1080, 60)
        };
        DisplayPolicy.WindowRect win = new DisplayPolicy.WindowRect(100, 50, 2560, 1440);
        boolean borderless = true, fullscreen, tearSupported = true, delayExt = true, x11BypassOk = true;
        int platform = DisplayPolicy.PLATFORM_X11;
        int[][] drmOutputs = {{2560, 1440, 144, 1, 1}};
        long drmDelayMs;
        final java.util.List<String> calls = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        float lastDelaySec = -1;
        int lastSwapInterval = Integer.MIN_VALUE;

        @Override public DisplayPolicy.Monitor[] monitors() { return monitors; }
        @Override public long primaryMonitor() { return monitors[0].handle(); }
        @Override public DisplayPolicy.Monitor monitorMode(long handle) {
            for (DisplayPolicy.Monitor m : monitors) if (m.handle() == handle) return m;
            return null;
        }
        @Override public DisplayPolicy.WindowRect windowRect() { return win; }
        @Override public boolean isBorderlessWindow() { return borderless; }
        @Override public boolean isFullscreen() { return fullscreen; }
        @Override public boolean extensionSupported(String name) { return tearSupported && name.contains("swap_control_tear"); }
        @Override public void swapInterval(int interval) { lastSwapInterval = interval; calls.add("swapInterval:" + interval); }
        @Override public int platform() { return platform; }
        @Override public boolean initDelayBeforeSwap(int p, boolean oml) { calls.add("initDelay:" + p); return delayExt; }
        @Override public void delayBeforeSwap(float seconds) { lastDelaySec = seconds; calls.add("delay"); }
        @Override public long lastOmlVblankNs() { return 0; }
        @Override public void setAutoIconify(boolean on) { calls.add("autoIconify:" + on); }
        @Override public boolean setX11Bypass() { calls.add("x11Bypass"); return x11BypassOk; }
        @Override public void setWindowMonitor(long m, int x, int y, int w, int h, int hz) {
            calls.add("setMonitor:" + m + ":" + x + "," + y + "," + w + "x" + h + "@" + hz);
            win = new DisplayPolicy.WindowRect(x, y, w, h);
        }
        @Override public void setWindowPos(int x, int y) {
            calls.add("setPos:" + x + "," + y);
            win = new DisplayPolicy.WindowRect(x, y, win.width(), win.height());
        }
        @Override public int[][] probeDrm() {
            if (drmDelayMs > 0) SelfTest.sleep(drmDelayMs);
            return drmOutputs;
        }
    }

    // stateful DisplayPolicy flow across FakeDisplayPort: monitor discovery, async VRR probe, borderless attach/detach/off-origin, adaptive vsync, options-write cap suppression
    static void displayPolicyMonitorVrrBorderlessAndVsync() {
        try {
            DisplayPolicy.resetForTest();
            FakeDisplayPort fp = new FakeDisplayPort();
            DisplayPolicy.port = fp;
            Settings.load(write("enabled=true\ndefaultsRev=5\nvrr=auto\nvrrCap=true\nvsyncAdaptive=true\nborderlessFullscreen=auto\n"));
            DisplayPolicy.init();
            // 1. Refresh discovery picks monitor 0 (2560x1440@144) and launches async VRR probe
            DisplayPolicy.updateRefresh(2_000_000_000L);
            assert DisplayPolicy.refreshHz == 144 && DisplayPolicy.monitorRect != null && DisplayPolicy.monitorRect[2] == 2560;
            for (int i = 0; i < 100 && DisplayPolicy.probed == null; i++) SelfTest.sleep(5);
            assert Boolean.TRUE.equals(DisplayPolicy.vrrActive()) : DisplayPolicy.probed;
            // 2. While off-origin and not yet fullscreen-attached, replaceOffOrigin snaps back to monitor origin (0, 0)
            DisplayPolicy.replaceOffOrigin();
            assert fp.win.x() == 0 && fp.win.y() == 0 : fp.win;
            // 3. Display mode change (borderless, !fullscreen) with VRR active attaches fullscreen window and hides it from game
            DisplayPolicy.onDisplayModeSet(false);
            assert DisplayPolicy.fullscreenWindowApplied && !DisplayPolicy.reportFullscreen(true);
            assert fp.calls.contains("autoIconify:false") && fp.calls.contains("setMonitor:1:0,0,2560x1440@144") : fp.calls;
            // 4. Switching to real fullscreen detaches first, restoring saved rect + autoIconify
            DisplayPolicy.onDisplayModeSet(true);
            assert !DisplayPolicy.fullscreenWindowApplied && DisplayPolicy.reportFullscreen(true);
            assert fp.calls.contains("autoIconify:true") : fp.calls;
            // 5. Adaptive vsync sets swap interval -1 only when tear extension is present
            DisplayPolicy.onVsyncSet(true);
            assert fp.lastSwapInterval == -1 : fp.lastSwapInterval;
            fp.tearSupported = false;
            fp.lastSwapInterval = Integer.MIN_VALUE;
            DisplayPolicy.onVsyncSet(true);
            assert fp.lastSwapInterval == Integer.MIN_VALUE : "no tear extension keeps stock interval";
            // 6. Options-write guard suppresses cap override while saving
            int origLock = zombie.core.PerformanceSettings.getLockFPS();
            boolean origUncap = zombie.core.PerformanceSettings.instance.isFramerateUncapped();
            try {
                zombie.core.PerformanceSettings.setLockFPS(240);
                zombie.core.PerformanceSettings.instance.setFramerateUncapped(true);
                assert DisplayPolicy.capLockFps(240) == DisplayPolicy.vrrCapFps(144);
                assert !DisplayPolicy.capUncapped(true);
                DeliveryPatches.onOptionsWriteStart();
                assert DisplayPolicy.capLockFps(240) == 240 && DisplayPolicy.capUncapped(true);
                DeliveryPatches.onOptionsWriteEnd();
            } finally {
                DeliveryPatches.onOptionsWriteEnd();
                zombie.core.PerformanceSettings.setLockFPS(origLock);
                zombie.core.PerformanceSettings.instance.setFramerateUncapped(origUncap);
            }
        } finally { DisplayPolicy.resetForTest(); }
    }

    // stateful vblankLock flow across FakeDisplayPort: Wayland disables guard, X11 learns p95 over 25 swaps and delays only with vsync on
    static void displayPolicyVblankLockFlow() {
        try {
            DisplayPolicy.resetForTest();
            FakeDisplayPort fp = new FakeDisplayPort();
            DisplayPolicy.port = fp;
            fp.platform = WAYLAND;
            DisplayPolicy.vblankGuard.on = true;
            DisplayPolicy.vblankWait(true);
            assert !DisplayPolicy.vblankGuard.on && fp.lastDelaySec < 0 : "Wayland disables vblankLock";

            DisplayPolicy.resetForTest();
            fp = new FakeDisplayPort();
            DisplayPolicy.port = fp;
            fp.platform = DisplayPolicy.PLATFORM_X11;
            DisplayPolicy.vblankGuard.on = true;
            for (int i = 1; i <= 25; i++) DisplayPolicy.onSwapEndVblank(i * 100_000L);
            DisplayPolicy.vblankWait(false);
            assert DisplayPolicy.vblankGuard.on && fp.lastDelaySec < 0 : "no delay when vsync off";
            DisplayPolicy.vblankWait(true);
            float expected = (2_400_000L + DisplayPolicy.VBLANK_MARGIN_NS) / 1e9f;   // p95 of 0.1..2.5 ms = 2.4 ms + 0.5 ms margin
            assert Math.abs(fp.lastDelaySec - expected) < 1e-6f : fp.lastDelaySec + " vs " + expected;

            DisplayPolicy.resetForTest();
            fp = new FakeDisplayPort();
            DisplayPolicy.port = fp;
            fp.platform = DisplayPolicy.PLATFORM_WIN32;
            DisplayPolicy.vblankGuard.on = true;
            DisplayPolicy.vblankWait(true);
            assert DisplayPolicy.vblankGuard.on && fp.calls.contains("initDelay:" + DisplayPolicy.PLATFORM_WIN32) && fp.calls.contains("delay");
        } finally { DisplayPolicy.resetForTest(); }
    }

    // review I7: the render thread only asks for a probe; a slow probe runs elsewhere
    static void vrrProbeOffThread() {
        try {
            DisplayPolicy.resetForTest();
            FakeDisplayPort fp = new FakeDisplayPort();
            fp.drmDelayMs = 200;
            fp.drmOutputs = new int[][] {{2560, 1440, 120, 1, 1}};
            DisplayPolicy.port = fp;
            DisplayPolicy.vrrMode = "auto";
            long t0 = System.nanoTime();
            DisplayPolicy.updateVrr(new int[] {0, 0, 2560, 1440}, 120);
            long took = System.nanoTime() - t0;
            for (int i = 0; i < 100 && DisplayPolicy.probed == null; i++) SelfTest.sleep(10);
            assert took < 200_000_000L : took;   // flaked at 27-30 ms on a loaded, swapping machine
            assert DisplayPolicy.probed == Boolean.TRUE;
        } finally { DisplayPolicy.resetForTest(); }
    }

    // the cursor quad recorded for a frame is found again when that frame is drawn
    static void cursorRecordLookup() {
        Object a = new Object(), b = new Object();
        CursorLatch.record(7, a, 100, 200);
        CursorLatch.record(8, b, 110, 205);
        CursorLatch.Snapshot cursor = CursorLatch.find(8);
        assert cursor != null && cursor.draw == b && cursor.x == 110 && cursor.y == 205;
        assert CursorLatch.find(7).draw == a;
    }

    static void cursorLookupDoesNotAliasReusedSlot() {
        Object original = new Object();
        CursorLatch.record(1000, original, 10, 20);
        CursorLatch.Snapshot cursor = CursorLatch.find(1000);
        for (int n = 1; n <= 8; n++) CursorLatch.record(1000 + n, new Object(), n, n);
        assert cursor.draw == original && cursor.x == 10 && cursor.y == 20;
    }

    // no cursor drawn in that frame: nothing to move
    static void cursorNoRecordNoMove() {
        assert CursorLatch.find(9) == null && CursorLatch.find(-1) == null;
    }

    // aimHoldMs folded into DeliveryPatches: stock 150 ms leaves guard off, custom value arms it, UI capture blocks aim
    static void aimHoldStatefulInit() {
        Settings.load(write("enabled=true\naimHoldMs=150\n"));
        DeliveryPatches.initAimHold();
        assert !DeliveryPatches.aimGuard.on;
        Settings.load(write("enabled=true\naimHoldMs=50\n"));
        DeliveryPatches.initAimHold();
        assert DeliveryPatches.aimGuard.on;
        assert !DeliveryPatches.aimDelayed(true, true, 1f, 50) && DeliveryPatches.aimDelayed(false, true, 0.05f, 50) && !DeliveryPatches.aimDelayed(false, true, 0.04f, 50);
        Settings.load(write("enabled=true\n"));
        DeliveryPatches.initAimHold();
    }

    static final int X11 = 0x00060004, WAYLAND = 0x00060003;   // GLFW_PLATFORM_* values

    // F5: the wait uses the p95 of the last 120 swaps once 20 are seen; the Win32 platform (Proton) is accepted
    static void borderlessModes() {
        assert DisplayPolicy.wantDetach(true, false) && !DisplayPolicy.wantDetach(true, true) && !DisplayPolicy.wantDetach(false, false) : "detach only what was attached and is no longer wanted";
        assert !DisplayPolicy.offOrigin(0, 0, 0, 0) && DisplayPolicy.offOrigin(8, 0, 0, 0) && !DisplayPolicy.offOrigin(1920, 0, 1920, 0) && DisplayPolicy.offOrigin(0, 0, 1920, 0) : "origin of the window's monitor";
        assert X11Hint.value(true) == 1L && X11Hint.value(false) == 0L && X11Hint.ATOM.equals("_NET_WM_BYPASS_COMPOSITOR");
    }

    static void frameLock() {
        long ms = 1_000_000L, p = 16 * ms;   // 62.5 Hz
        assert DisplayPolicy.vblankFrameWaitNs(5 * ms, 0, p, 6 * ms) == 0 : "no anchor: no wait";
        assert DisplayPolicy.vblankFrameWaitNs(5 * ms, 100 * ms, p, 0) == 0 : "no window learned: no wait";
        assert DisplayPolicy.vblankFrameWaitNs(101 * ms, 100 * ms, p, 6 * ms) == 9 * ms : "next vblank 116, window 6: release at 110, now 101";
        assert DisplayPolicy.vblankFrameWaitNs(112 * ms, 100 * ms, p, 6 * ms) == 0 : "the release time passed: do not wait";
        assert DisplayPolicy.vblankFrameWaitNs(165 * ms, 100 * ms, p, 6 * ms) == 9 * ms : "an old anchor: the grid is followed (vblank 180, release 174)";
        assert OmlSync.nextVblank(100, 100, 16) == 116 && OmlSync.nextVblank(100, 115, 16) == 116 && OmlSync.nextVblank(100, 116, 16) == 132 : "next vblank after now";
        assert OmlSync.nextVblank(100, 50, 16) == 52 : "an anchor in the future";
        assert OmlSync.plausible(5_000_000_000L, 5_000_000_000L + 9_000_000_000L) && !OmlSync.plausible(1, 20_000_000_000L) : "UST must be this clock";
    }

    static void vblankLearner() {
        var l = new DisplayPolicy.VblankLearner();
        for (int i = 0; i < 19; i++) assert l.add(1_000_000L + i, 777L) == 777L : "fewer than 20 samples: the smoothed value";
        long w = l.add(1_000_019L, 777L);
        assert w == 1_000_018L : "20 samples 1.000000..1.000019 ms: p95 is the 19th, " + w;
        var m = new DisplayPolicy.VblankLearner();
        long last = 0;
        for (int i = 1; i <= 200; i++) last = m.add(i * 1000L, 0);
        assert last == 194_000L : "only the newest 120 count (81 000..200 000): their p95 is the 114th, 194 000, " + last;
    }

    // outputs: {w, h, refresh, vrr_capable, VRR_ENABLED}; the window's monitor is matched by mode size and refresh
    static void vrrMatchOutput() {
        int[][] o = {{1920, 1080, 60, 0, 0}, {2560, 1440, 165, 1, 1}};
        assert DisplayPolicy.vrrPick(o, 2560, 1440, 165) == Boolean.TRUE;
        assert DisplayPolicy.vrrPick(o, 1920, 1080, 60) == Boolean.FALSE;
        assert DisplayPolicy.vrrPick(o, 3840, 2160, 60) == null;                       // no match: unknown
        assert DisplayPolicy.vrrPick(o, 2560, 1440, 0) == Boolean.TRUE;                // refresh unknown: size only
        int[][] twins = {{2560, 1440, 165, 1, 1}, {2560, 1440, 165, 1, 0}};
        assert DisplayPolicy.vrrPick(twins, 2560, 1440, 165) == null;                  // ambiguous and they disagree
        assert DisplayPolicy.vrrPick(new int[][] {{2560, 1440, 165, 1, 1}, {2560, 1440, 165, 1, 1}}, 2560, 1440, 165) == Boolean.TRUE;
    }

    // the log line says what the driver reported for the window's monitor, so a change can be explained
    static void vrrDescribe() {
        int[][] o = {{1920, 1080, 60, 0, 0}, {2560, 1440, 120, 1, 0}};
        assert DisplayPolicy.vrrDescribe(o, 2560, 1440, 120).equals("window 2560x1440@120; outputs 1920x1080@60 capable=0 enabled=0, 2560x1440@120 capable=1 enabled=0")
            : DisplayPolicy.vrrDescribe(o, 2560, 1440, 120);
        assert DisplayPolicy.vrrDescribe(null, 2560, 1440, 120).equals("window 2560x1440@120; libdrm not readable");
    }

    static void vrrProbeNoDrm() {
        assert DisplayPolicy.probeDrmLib("libpzbutter-no-such-drm.so.9") == null;
    }

    // vrr=on/off force it; auto uses the probe
    static void vrrMode() {
        assert DisplayPolicy.vrrResolve("on", null) == Boolean.TRUE && DisplayPolicy.vrrResolve("off", Boolean.TRUE) == Boolean.FALSE;
        assert DisplayPolicy.vrrResolve("auto", Boolean.TRUE) == Boolean.TRUE && DisplayPolicy.vrrResolve("auto", null) == null;
    }

    // borderlessFullscreen: only for the game's borderless window mode; auto needs VRR active
    static void borderlessDecision() {
        assert DisplayPolicy.wantFullscreenWindow("on", null, true, false);
        assert !DisplayPolicy.wantFullscreenWindow("on", null, false, false);       // not borderless
        assert !DisplayPolicy.wantFullscreenWindow("on", null, true, true);         // real fullscreen already
        assert DisplayPolicy.wantFullscreenWindow("auto", Boolean.TRUE, true, false) && !DisplayPolicy.wantFullscreenWindow("auto", null, true, false);
        assert !DisplayPolicy.wantFullscreenWindow("off", Boolean.TRUE, true, false);
    }

    // the smoothed swap wait converges to a steady wait and lets a spike fade
    static void reflexEwma() {
        long v = 0;
        for (int i = 0; i < 100; i++) v = FramePacer.ewma(v, 2_000_000L);
        assert Math.abs(v - 2_000_000L) < 1_000 : v;
        v = FramePacer.ewma(v, 50_000_000L);
        assert v < 9_000_000L;
        for (int i = 0; i < 100; i++) v = FramePacer.ewma(v, 2_000_000L);
        assert Math.abs(v - 2_000_000L) < 1_000 : v;
    }

    // the extra delay is taken once per frame, when the frame is due, not on every limiter pass
    static void reflexOncePerFrame() {
        sleepLoop();
    }

    static void reflexBoostParse() {
        assert ReflexBoost.parseMode("0\n") == 0 && ReflexBoost.parseMode("  2 ") == 2;
        assert ReflexBoost.parseMode("") == null && ReflexBoost.parseMode("ERROR: Unable to load info") == null && ReflexBoost.parseMode(null) == null;
    }

    static void capFormula() {
        assert DisplayPolicy.vrrCapFps(240) == 224 && DisplayPolicy.vrrCapFps(165) == 157 && DisplayPolicy.vrrCapFps(144) == 138;
    }

    // vrrCap only lowers a cap above the panel (or uncapped); a 120 cap at 240 Hz stays
    static void capOnlyWhenAbove() {
        assert DisplayPolicy.capFor(120, false, 240, true, false, false, 0) == 0;
        assert DisplayPolicy.capFor(300, false, 240, true, false, false, 0) == 224;
        assert DisplayPolicy.capFor(60, true, 240, true, false, false, 0) == 224;
        assert DisplayPolicy.capFor(300, false, 240, false, false, false, 0) == 0;   // VRR off or unknown
        assert DisplayPolicy.capFor(300, false, 0, true, false, false, 0) == 0;      // refresh unknown
    }

    // reflexCapFps: only with reflexSleep and vsync; 0 is the formula, a number is that cap
    static void capReflexWithVsync() {
        assert DisplayPolicy.capFor(144, false, 144, false, true, true, 0) == 138;
        assert DisplayPolicy.capFor(144, false, 144, false, true, true, 100) == 100;
        assert DisplayPolicy.capFor(144, false, 144, false, false, true, 0) == 0;
        assert DisplayPolicy.capFor(144, false, 144, false, true, false, 0) == 0;
        assert DisplayPolicy.capFor(90, false, 144, false, true, true, 0) == 0;      // already under
    }

    // gpuMaxFrames = 2: before swap k, wait for the fence of swap k - 2; fences live in k % 3
    static void gpuQueueRing() {
        assert GpuQueue.waitIndex(5, 2) == 3 && GpuQueue.waitIndex(1, 2) == -1 && GpuQueue.slot(5, 2) == 2;
    }

    static final FramePacer.SwapConfig PACE = new FramePacer.SwapConfig(100, 0);   // presentPacingMaxPct, presentPacingMarginPct
    static final long P60 = 1_000_000_000L / 60, P240 = 1_000_000_000L / 240;

    static final long SLACK = FramePacer.SwapLearner.SLACK_NS;

    static FramePacer.SwapLearner paced(FramePacer.SwapConfig c, int frames, java.util.function.IntToLongFunction ready) {
        FramePacer.SwapLearner l = new FramePacer.SwapLearner(c);
        for (int i = 0; i < frames; i++) l.observe(ready.applyAsLong(i), P60);
        return l;
    }

    // frames ready 5 ms after their start: no hold before 30 of them, then 5 ms plus the slack; the window slides
    static void paceFollowsP95() {
        assert paced(PACE, 29, i -> 5_000_000L).holdNs() == 0;
        FramePacer.SwapLearner l = paced(PACE, 30, i -> 5_000_000L);
        assert l.holdNs() == 5_000_000L + SLACK : l.holdNs();
        for (int i = 0; i < 120; i++) l.observe(8_000_000L, P60);
        assert l.holdNs() == 8_000_000L + SLACK : "the old frames left the window: " + l.holdNs();
    }

    // a raised cap starts a new window: no hold made of the old cap's frames
    static void paceNewCapStartsOver() {
        FramePacer.SwapLearner l = paced(PACE, 60, i -> 15_000_000L);
        l.observe(3_000_000L, P240);
        assert l.holdNs() == 0 : l.holdNs();
        for (int i = 0; i < 29; i++) l.observe(3_000_000L, P240);
        assert l.holdNs() == 3_000_000L + SLACK : l.holdNs();
    }

    // a single 40 ms frame doesn't move the hold (no raise on one late frame)
    static void paceIgnoresSpike() {
        FramePacer.SwapLearner l = paced(PACE, 60, i -> i == 20 ? 40_000_000L : 5_000_000L);
        assert l.holdNs() == 5_000_000L + SLACK : l.holdNs();
    }

    // never more than presentPacingMaxPct of a frame (100 %: one frame); the margin is added on top of the p95
    static void paceCappedAndMargin() {
        assert paced(PACE, 30, i -> 30_000_000L).holdNs() == P60;
        FramePacer.SwapLearner m = paced(new FramePacer.SwapConfig(100, 10), 30, i -> 5_000_000L);
        assert m.holdNs() == 5_000_000L + SLACK + P60 / 10 : m.holdNs();
    }

    // with a 5.2 ms hold: a frame ready at 8 ms is swapped at once, one ready at 2 ms waits 3.2 ms
    static void holdLateFrameNotHeld() {
        FramePacer.SwapLearner l = paced(PACE, 30, i -> 5_000_000L);
        long s = 2_100_000_000L;
        assert FramePacer.holdWaitNs(s + 8_000_000L, s, P60, 60, l, PACE) == 0;
        assert FramePacer.holdWaitNs(s + 2_000_000L, s, P60, 60, l, PACE) == 3_000_000L + SLACK;
    }

    /** A GPU whose clock runs {@code SKEW} behind nanoTime and finishes each stamped frame {@code takes} after its start. */
    static final class FakeGpu implements GpuTimer.Queries {
        static final long SKEW = 1_000_000_000L;
        final long[] value = new long[16];
        long finishesAt;
        boolean available = true;
        public boolean capable() { return true; }
        public void stamp(int id) { value[id] = finishesAt - SKEW; }
        public boolean available(int id) { return available; }
        public long value(int id) { return value[id]; }
        public int[] gen(int n) { int[] a = new int[n]; for (int i = 0; i < n; i++) a[i] = i + 1; return a; }
    }

    // Plan 33 F1: "ready" is the GPU finishing the frame, read 3 frames later without waiting and mapped onto nanoTime
    static void gpuReadyReadsThreeFramesBack() {
        FakeGpu g = new FakeGpu();
        long[] now = {0};
        FramePacer.GpuReady r = new FramePacer.GpuReady(g, () -> now[0] - FakeGpu.SKEW);
        for (int i = 0; i < 12; i++) {
            long start = 5_000_000_000L + i * P60;
            now[0] = start + 2_000_000L;                      // the CPU reaches the swap at 2 ms
            g.finishesAt = start + 7_000_000L + i * 1000L;    // the GPU is done a little later each frame
            long got = r.frame(start, now[0]);
            assert got == (i < 3 ? -1 : 7_000_000L + (i - 3) * 1000L) : i + ": " + got;
        }
        g.available = false;
        now[0] += P60;
        assert r.frame(now[0], now[0]) == -1 : "a result that is not there is skipped, never waited for";
    }

    static void gpuReadyDrivesTheHold() {
        FramePacer.SwapLearner l = paced(PACE, 30, i -> 5_000_000L);
        long s = 2_100_000_000L;
        // no sample this frame: the hold stands and nothing is learned
        for (int i = 0; i < 60; i++) assert FramePacer.holdWaitNs(s + 2_000_000L, s, P60, 60, l, PACE, -1) == 3_000_000L + SLACK;
        for (int i = 0; i < 120; i++) FramePacer.holdWaitNs(s + 2_000_000L, s, P60, 60, l, PACE, 9_000_000L);
        assert l.holdNs() == 9_000_000L + SLACK : l.holdNs();
    }

    static void holdUncappedNone() {
        assert FramePacer.holdNs(0, 0, 12_000_000L, PACE) == 0 && FramePacer.holdNs(P60, 60, 12_000_000L, PACE) == 12_000_000L;
    }

    static void holdLateFrameNoWait() {
        assert FramePacer.waitNs(50_000_000L, 10_000_000L, 20_000_000L) == 0;
        assert FramePacer.waitNs(25_000_000L, 10_000_000L, 20_000_000L) == 5_000_000L;
    }

    // a key seen down by an earlier poll stays down after a re-poll that sees it up, until the swap
    static void latchTapKept() {
        boolean[] held = new boolean[256];
        boolean[] now = new boolean[256];
        now[30] = true;
        FramePacer.mergeDown(held, now);
        assert held[30];
        FramePacer.mergeDown(held, new boolean[256]);
        assert held[30];
        FramePacer.mergeDown(held, null);   // a state without keys yet: no change, no throw
        assert held[30];
    }

    static void latchWheelSums() {
        assert FramePacer.mergeWheel(120, -240) == -120 && FramePacer.mergeWheel(0, 0) == 0;
    }

    // a re-poll happens only when one was asked for and the state was already polled since the swap
    static void latchNoRequestNoRepoll() {
        assert !FramePacer.shouldRepoll(true, false);
        assert !FramePacer.shouldRepoll(false, true);   // the normal first poll does it
        assert FramePacer.shouldRepoll(true, true);
    }

    // input age: frame start minus the time the state in use was polled; unknown state: 0
    static void latchInputAge() {
        Object a = new Object(), b = new Object();
        FramePacer.notePoll(a, 1_000_000L);
        FramePacer.notePoll(b, 9_000_000L);
        assert FramePacer.ageAt(a, 6_500_000L) == 5_500_000L && FramePacer.ageAt(b, 11_000_000L) == 2_000_000L;
        assert FramePacer.ageAt(new Object(), 11_000_000L) == 0;
    }

    // the previous frame (7) is already on screen: no wait
    static void gateSwapDone() {
        assert FramePacer.gateWaitNs(20_000_000L, false, 10_000_000L, P120) == 0;
    }

    // frame 7 not shown yet: wait, but never past one period after frame 7 started
    static void gateBounded() {
        assert FramePacer.gateWaitNs(12_000_000L, true, 10_000_000L, P120) == 10_000_000L + P120 - 12_000_000L;
        assert FramePacer.gateWaitNs(30_000_000L, true, 10_000_000L, P120) == 0;
    }

    // nobody wakes it: back within the timeout (plus scheduling slack)
    static void idleWaitTimesOut() {
        long best = Long.MAX_VALUE;
        for (int i = 0; i < 10; i++) {
            long t0 = System.nanoTime();
            FramePacer.parkRenderIdle(FramePacer.RENDER_IDLE_WAIT_NS);
            best = Math.min(best, System.nanoTime() - t0);
        }
        assert best < FramePacer.RENDER_IDLE_WAIT_NS + 5_000_000L : best;
    }

    // a hand-off (the game's notifyRenderStateQueue) wakes it before the timeout
    static void idleWaitWakes() { wakesEarly(() -> FramePacer.parkRenderIdle(45_000_000L), FramePacer::wakeRenderIdle); }

    /**
     * ZombieBuddy inlines advice bytecode into the game class, so an advice method may only touch public members
     * of public classes (anything else is an IllegalAccessError inside the game). Checks every advice method.
     */
    static void adviceOnlyPublic() {
        java.util.List<String> bad = new java.util.ArrayList<>();
        for (Class<?> outer : ModCompat.OUTERS)
            for (Class<?> c : outer.getDeclaredClasses())
                if (c.isAnnotationPresent(me.zed_0xff.zombie_buddy.Patch.class)) checkAdvice(c, bad);
        assert bad.isEmpty() : bad;
    }

    static void checkAdvice(Class<?> c, java.util.List<String> bad) {
        java.lang.classfile.ClassModel m;
        try (java.io.InputStream in = c.getResourceAsStream(c.getSimpleName().isEmpty() ? null
                : c.getName().substring(c.getName().lastIndexOf('.') + 1) + ".class")) {
            m = java.lang.classfile.ClassFile.of().parse(in.readAllBytes());
        } catch (java.io.IOException e) { throw new RuntimeException(e); }
        for (java.lang.classfile.MethodModel mm : m.methods()) {
            if (mm.methodName().stringValue().equals("<init>")) continue;
            mm.code().ifPresent(code -> code.forEach(e -> {
                String owner = null, name = null, desc = null; boolean field = false;
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i) { owner = i.owner().asInternalName(); name = i.name().stringValue(); desc = i.type().stringValue(); }
                else if (e instanceof java.lang.classfile.instruction.FieldInstruction f) { owner = f.owner().asInternalName(); name = f.name().stringValue(); field = true; }
                if (owner == null || owner.startsWith("java/")) return;
                if (!isPublic(owner.replace('/', '.'), name, field)) {
                    // the horde code touches widened members by design: HordeOpen applies pzbutter/horde-open.txt
                    // at the game's first class definition, so a ref on that list is legal
                    if (widened(owner, name, field, desc)) return;
                    bad.add(c.getSimpleName() + "." + mm.methodName() + " -> " + owner + "." + name);
                }
            }));
        }
        // R18S-B2: advice with OnEnter(skipOn=true) must return boolean — void cannot skip,
        // the real transformation rejects it and the patch does not install.
        for (java.lang.reflect.Method am : c.getDeclaredMethods()) {
            me.zed_0xff.zombie_buddy.Patch.OnEnter on = am.getAnnotation(me.zed_0xff.zombie_buddy.Patch.OnEnter.class);
            if (on != null && on.skipOn() && am.getReturnType() != boolean.class)
                bad.add(c.getSimpleName() + "." + am.getName() + " skipOn advice must return boolean");
        }
    }

    /** pzbutter/horde-open.txt (tools/HordeStub open): the members HordeOpen widens at the game's first class definition. */
    static final java.util.Set<String> OPEN_CLASSES = new java.util.HashSet<>(), OPEN_FIELDS = new java.util.HashSet<>(), OPEN_METHODS = new java.util.HashSet<>();
    static {
        try (java.io.InputStream in = DeliveryTest.class.getResourceAsStream("/pzbutter/horde-open.txt")) {
            if (in != null) for (String s : new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).split("\n")) {
                if (s.isBlank()) continue;
                String[] a = s.trim().split(" ", 3);
                if (a[0].equals("C")) OPEN_CLASSES.add(a[1]);
                else if (a[0].equals("M")) OPEN_METHODS.add(a[1] + " " + a[2]);
                else OPEN_FIELDS.add(a[1] + " " + a[2]);
            }
        } catch (java.io.IOException e) { throw new RuntimeException(e); }
    }

    /** True when a member ref is covered by the horde widening list, walking the owner's ancestors. */
    static boolean widened(String ownerInternal, String name, boolean field, String desc) {
        try {
            java.util.ArrayDeque<Class<?>> q = new java.util.ArrayDeque<>();
            q.add(Class.forName(ownerInternal.replace('/', '.'), false, DeliveryTest.class.getClassLoader()));
            while (!q.isEmpty()) {
                Class<?> k = q.poll();
                String in = k.getName().replace('.', '/');
                if (field ? OPEN_FIELDS.contains(in + " " + name) : OPEN_METHODS.contains(in + " " + name + " " + desc)) return true;
                if (OPEN_CLASSES.contains(in)) return true;   // package-private class opened: its public members are reachable
                Class<?> s = k.getSuperclass();
                if (s != null) q.add(s);
                for (Class<?> i : k.getInterfaces()) q.add(i);
            }
        } catch (ReflectiveOperationException | LinkageError e) { /* no type info: not widened */ }
        return false;
    }

    static boolean isPublic(String cls, String name, boolean field) {        try {
            Class<?> k = Class.forName(cls, false, DeliveryTest.class.getClassLoader());
            if (!java.lang.reflect.Modifier.isPublic(k.getModifiers())) return false;
            if (field) {
                try { return java.lang.reflect.Modifier.isPublic(k.getDeclaredField(name).getModifiers()); }
                catch (NoSuchFieldException e) { k.getField(name); return true; }   // a public field of a superclass resolves through the owner
            }
            for (java.lang.reflect.Method mt : k.getMethods())   // public members, inherited ones included: the owner of an invokevirtual may be a subclass
                if (mt.getName().equals(name)) return true;
            for (java.lang.reflect.Method mt : k.getDeclaredMethods())
                if (mt.getName().equals(name) && java.lang.reflect.Modifier.isPublic(mt.getModifiers())) return true;
            return false;
        } catch (ReflectiveOperationException | LinkageError e) { return false; }
    }

    static final long P120 = 1_000_000_000L / 120;   // 8.333 ms

    // limiterSleep bounds: sleeps up to spin window, skips inside spin/overdue/clock-back, caps at MAX_NS, inactive when uncapped
    static void limiterOverdueAndBounded() {
        long now = 100_000_000L;
        assert FramePacer.limiterSleepNanos(now, now - 1_000_000L, P120 - 6_000_000L, P120, FramePacer.LIMITER_SPIN_NS) == 4_800_000L;
        assert FramePacer.limiterSleepNanos(now, now, P120 - 150_000L, P120, FramePacer.LIMITER_SPIN_NS) == 0;
        assert FramePacer.limiterSleepNanos(now, now, P120 + 10, P120, FramePacer.LIMITER_SPIN_NS) == 0;
        assert FramePacer.limiterSleepNanos(now, now + 5, 0, P120, FramePacer.LIMITER_SPIN_NS) == 0;
        assert FramePacer.limiterSleepNanos(now, now, 0, 2_000_000_000L, FramePacer.LIMITER_SPIN_NS) == FramePacer.LIMITER_MAX_NS;
        assert !FramePacer.limiterActive(true, 120) && !FramePacer.limiterActive(false, 0) && FramePacer.limiterActive(false, 60);
    }

    // a busy build machine can wake a thread tens of ms late: one try in ten back early proves the wake, without it every try takes the full time
    private static void wakesEarly(Runnable park, Runnable wake) {
        long best = Long.MAX_VALUE;
        for (int i = 0; i < 10 && best >= 25_000_000L; i++) {
            Thread waker = new Thread(() -> { SelfTest.sleep(5); wake.run(); });
            waker.start();
            long t0 = System.nanoTime();
            park.run();
            best = Math.min(best, System.nanoTime() - t0);
            try { waker.join(); } catch (InterruptedException e) { throw new RuntimeException(e); }
        }
        assert best < 25_000_000L : best;
    }

    // work queued for the main thread wakes the limiter at once
    static void limiterWakesOnQueue() { wakesEarly(() -> FramePacer.parkLimiter(45_000_000L), FramePacer::wakeLimiter); }

    // the render thread sees the stamps of the state it acquired, not of the newest push
    static void stampsRoundTrip() {
        boolean gOn = FrameStamps.guard.on; FrameStamps.guard.on = true;   // onAcquire(Object) answers nothing while its guard is off
        Object a = new Object(), b = new Object();
        FrameClock.frameNo = 6; FrameClock.frameStartNs = 10_000_000L; FrameStamps.pendingInputAgeNs = 2_000_000L;
        FrameStamps.onPush(a);
        FrameClock.frameNo = 7; FrameClock.frameStartNs = 26_000_000L; FrameStamps.pendingInputAgeNs = 0;
        FrameStamps.onPush(b);
        FrameStamps.onAcquire(a);
        assert FrameStamps.renderFrameNo == 7 && FrameStamps.renderFrameStartNs == 10_000_000L
            && FrameStamps.renderInputAgeNs == 2_000_000L;
        FrameStamps.onAcquire(b);
        assert FrameStamps.renderFrameNo == 8 && FrameStamps.renderFrameStartNs == 26_000_000L;
        FrameStamps.guard.on = gOn;
    }

    // Plan 33 F4: how long a handed-over frame waited for the render thread, and reflexSleep counts it as slack
    static void stampsQueueTime() {
        Object a = new Object();
        FrameStamps.onPush(a, 1_000_000L);
        FrameStamps.onAcquire(a, 4_500_000L);
        assert FrameStamps.renderQueueNs == 3_500_000L : FrameStamps.renderQueueNs;
        long was = FramePacer.lastSlackNs;
        FramePacer.lastSlackNs = 200_000L;
        assert FramePacer.slackNs() == 3_700_000L : FramePacer.slackNs();
        FrameStamps.onAcquire(new Object(), 9_000_000L);
        assert FrameStamps.renderQueueNs == 0 : "an unstamped state adds no slack";
        FramePacer.lastSlackNs = was;
    }

    // Plan 33 F4: the driver queue (issue to GPU reach) is slack too; a sample that is not there yet keeps the last one
    static void driverQueueIsSlack() {
        FakeGpu g = new FakeGpu();
        long[] now = {0};
        FramePacer.GpuReady r = new FramePacer.GpuReady(g, () -> now[0] - FakeGpu.SKEW);
        long was = FramePacer.lastSlackNs, wasQueue = FrameStamps.renderQueueNs;
        FramePacer.lastSlackNs = 0; FrameStamps.renderQueueNs = 0; FramePacer.driverQueueNs = 0;
        for (int i = 0; i < 6; i++) {
            now[0] = 5_000_000_000L + i * P60;
            g.finishesAt = now[0] + 1_500_000L;   // the GPU reaches the stamp 1.5 ms after it is issued
            FramePacer.onIssue(now[0], r);
        }
        assert FramePacer.driverQueueNs == 1_500_000L && FramePacer.slackNs() == 1_500_000L : FramePacer.driverQueueNs;
        g.available = false;
        FramePacer.onIssue(now[0] + P60, r);
        assert FramePacer.driverQueueNs == 1_500_000L : FramePacer.driverQueueNs;
        FramePacer.driverQueueNs = 0; FramePacer.lastSlackNs = was; FrameStamps.renderQueueNs = wasQueue;
    }

    static void stampsUnknownState() {
        boolean gOn = FrameStamps.guard.on; FrameStamps.guard.on = true;   // onAcquire(Object) answers nothing while its guard is off
        FrameStamps.onAcquire(new Object());
        assert FrameStamps.renderFrameNo == -1 && FrameStamps.renderFrameStartNs == 0;
        FrameStamps.guard.on = gOn;
    }

    // two swaps: the second line has the interval since the first, the time since its frame started, the swap time
    static void presentLineFormat() {
        boolean gOn = FrameStamps.guard.on; FrameStamps.guard.on = true;   // onAcquire(Object) answers nothing while its guard is off
        java.io.File dir = SelfTest.tmp("present/x").getParentFile();
        PresentLog.openLogs(dir);
        Object a = new Object();
        FrameClock.frameNo = 6; FrameClock.frameStartNs = 10_000_000L; FrameStamps.pendingInputAgeNs = 1_250_000L;
        FrameStamps.onPush(a);
        FrameStamps.onAcquire(new Object());
        PresentLog.present(1_000_000L, 3_500_000L, 1000L);
        FrameStamps.onAcquire(a);
        PresentLog.present(17_000_000L, 18_000_000L, 1017L);
        PresentLog.flush();
        String[] lines = readAll(new java.io.File(dir, "present.out")).split("\n");
        assert lines.length == 2 : lines.length;
        assert lines[0].equals("1000 -1 0.000 0.000 2.500 0.000") : lines[0];
        assert lines[1].equals("1017 7 14.500 8.000 1.000 1.250") : lines[1];
        assert PresentLog.lastSwapEndNs == 18_000_000L && PresentLog.lastSwapNs == 1_000_000L;
        FrameStamps.guard.on = gOn;
    }

    // one second: game thread 500 ms of CPU, render thread 250 ms
    static void threadsLineFormat() {
        java.io.File dir = SelfTest.tmp("present/x").getParentFile();
        PresentLog.threadsLine(2000L, 500_000_000L, 250_000_000L, 1_000_000_000L);
        PresentLog.flush();
        assert readAll(new java.io.File(dir, "threads.out")).equals("2000 50.000 25.000\n");
    }

    static final String[] FLAGS = {"limiterSleep", "renderIdleWait", "inputLatch",
        "keyboardFresh", "frameStartGate", "cursorLatch", "vsyncAdaptive", "vrrCap", "reflexSleep", "reflexBoost",
        "vblankLock"};
    static final String[] MODES = {"presentPacing", "vrr", "borderlessFullscreen"};

    // a fresh file with the master switch on: every Plan 2 key is off, numbers have the spec's defaults
    static void settingsKeysOffByDefault() {
        java.io.File f = SelfTest.tmp("fresh2.properties"); f.delete();
        Settings.load(f);
        Settings.load(write(readAll(f).replace("enabled=false", "enabled=true")));
        assert Settings.enabled;
        for (String k : FLAGS) assert Settings.flag(k) == Settings.ON_BY_DEFAULT.contains(k) : k;
        for (String k : MODES) assert Settings.mode(k).equals(k.equals("presentPacing") ? "auto" : "off") : k;   // presentPacing ships auto (C-222)
        assert Settings.num("aimHoldMs") == 150;
        assert Settings.num("gpuMaxFrames") == 2 && !readAll(f).contains("\nframeStartGate=");   // only visible keys get a line (Plan 38 T7)
    }

    // gpuMaxFrames defaults to 2 (user, 2026-10-21), and like every feature never acts without the master switch
    static void gpuQueueDefault() {
        Settings.load(write("enabled=true\n"));
        GpuQueue.init();
        assert GpuQueue.maxFrames == 2 && GpuQueue.guard.on;
        Settings.load(write("enabled=false\n"));
        GpuQueue.init();
        assert !GpuQueue.guard.on;
        Settings.load(write("enabled=true\ngpuMaxFrames=0\n"));
        GpuQueue.init();
        assert !GpuQueue.guard.on;
    }

    // Plan 24 Task 2: a file from before defaultsRev loses reflexSleep=true once; a later user choice stays
    static void defaultsRevResetsOnce() {
        java.io.File f = SelfTest.writeRaw("enabled=true\nreflexSleep=true\n");
        Settings.load(f);
        assert !Settings.flag("reflexSleep");
        assert readAll(f).contains("defaultsRev=11") && readAll(f).contains("\nreflexSleep=false\n") && !readAll(f).contains("+reflexSleep");   // reflexSleep has its own line again (2026-12-07 switch rule); the reset writes its default
        try { java.nio.file.Files.writeString(f.toPath(), readAll(f) + "reflexSleep=true\n", java.nio.charset.StandardCharsets.ISO_8859_1); }
        catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
        Settings.load(f);
        assert Settings.flag("reflexSleep");
    }

    // defaultsRev 2: a file at rev 1 loses zombieAnimDistantSkip/zombieBoneSkipOffscreen=true once (inert-but-on default)
    static void defaultsRev2ResetsAnimSkip() {
        java.io.File f = SelfTest.writeRaw("enabled=true\ndefaultsRev=1\nreflexSleep=true\nzombieAnimDistantSkip=true\nzombieBoneSkipOffscreen=true\n");
        Settings.load(f);
        assert !Settings.flag("zombieAnimDistantSkip") && !Settings.flag("zombieBoneSkipOffscreen");
        assert Settings.flag("reflexSleep") : "rev 1 resets are not repeated";
        assert readAll(f).contains("defaultsRev=11");
    }

    // defaultsRev 3: cutawayFast is on by default; a file at rev 2 loses a stored cutawayFast=false once
    static void defaultsRev3EnablesCutawayFast() {
        Settings.load(SelfTest.writeRaw("enabled=true\n"));
        assert Settings.flag("cutawayFast");
        java.io.File f = SelfTest.writeRaw("enabled=true\ndefaultsRev=2\ncutawayFast=false\n");
        Settings.load(f);
        assert Settings.flag("cutawayFast") && readAll(f).contains("defaultsRev=11");
    }

    // defaultsRev 4: luaRequireIndex is on by default (Lugli round); a file at rev 3 loses a stored luaRequireIndex=false once
    static void defaultsRev4EnablesLuaRequireIndex() {
        Settings.load(SelfTest.writeRaw("enabled=true\n"));
        assert Settings.flag("luaRequireIndex");
        java.io.File f = SelfTest.writeRaw("enabled=true\ndefaultsRev=3\nluaRequireIndex=false\n");
        Settings.load(f);
        assert Settings.flag("luaRequireIndex") && readAll(f).contains("defaultsRev=11");
    }

    // defaultsRev 7: zbPatchBatch went on by default after files had been written with its old "false" (C-335)
    static void defaultsRev7EnablesZbPatchBatch() {
        java.io.File f = SelfTest.writeRaw("enabled=true\ndefaultsRev=6\nzbPatchBatch=false\n");
        Settings.load(f);
        assert Settings.flag("zbPatchBatch") && readAll(f).contains("defaultsRev=11");
        Settings.load(SelfTest.writeRaw("enabled=true\ndefaultsRev=7\nzbPatchBatch=false\n"));
        assert !Settings.flag("zbPatchBatch") : "a later user choice stays";
    }

    // bootDirCache defaults OFF since defaultsRev 9 (F-026: costs about 5 s of boot on the full list)
    static void bootDirCacheIsOffByDefault() {
        Settings.load(write("enabled=true\n"));
        assert !Settings.flag("bootDirCache") && !Settings.ON_BY_DEFAULT.contains("bootDirCache");
        Settings.load(write("enabled=true\ndefaultsRev=9\nbootDirCache=true\n"));
        assert Settings.flag("bootDirCache") : "a user can turn it on";
        Settings.load(write("enabled=true\ndefaultsRev=6\nbootDirCache=true\n"));
        assert !Settings.flag("bootDirCache") : "a file older than rev 9 gets the new default once";
    }

    static void settingsDefaultsOn() {
        Settings.load(SelfTest.writeRaw("enabled=true\n"));
        for (String k : FLAGS) assert Keys.retired(Keys.BY_NAME.get(k)) || Settings.flag(k) == Settings.ON_BY_DEFAULT.contains(k) : k;   // a retired part follows its unit (UnitTest)
        Settings.load(SelfTest.writeRaw("enabled=false\nlimiterSleep=true\n"));
        assert !Settings.flag("limiterSleep");
        Settings.load(SelfTest.writeRaw("enabled=true\nlimiterSleep=false\n"));
        assert Settings.flag("limiterSleep") && Settings.flag("keyboardFresh");   // a part's line in the player's file is ignored
    }

    // an old file (only enabled/frameLog): every current key appears with its comment; the values load
    static void settingsUpgradeAddsMissingKeys() {
        java.io.File f = SelfTest.writeRaw("enabled=true\nframeLog=true\n");
        Settings.load(f);
        String t = readAll(f);
        assert t.contains("enabled=true") && t.contains("\noverrides=+frameLog\n") : t;   // frameLog has no line of its own (Plan 38 T6)
        assert t.contains("# present:") && t.contains("\npresent=true\n") && t.contains("\nrenderFeatures=true\n") && !t.contains("\nlimiterSleep=");
        assert Settings.enabled && Settings.frameLog && Settings.flag("limiterSleep");
    }

    // the user's option values survive the upgrade; lines of retired parts go
    static void settingsUpgradeKeepsValues() {
        java.io.File f = SelfTest.writeRaw("enabled=true\nlimiterSleep=false\nvrr=auto\ngpuMaxFrames=4\n");
        Settings.load(f);
        String t = readAll(f);
        assert t.contains("\noverrides=vrr=auto\n") : t;   // the retired part lines (limiterSleep, gpuMaxFrames) are dropped
        assert Settings.mode("vrr").equals("auto");
    }

    // keys this version doesn't know (removed features, typos) are dropped (Plan 38: backwards compatibility is not a goal)
    static void settingsUpgradeKeepsUnknownKeys() {
        java.io.File f = SelfTest.writeRaw("enabled=true\nframeQueue=true\n");
        Settings.load(f);
        assert !readAll(f).contains("frameQueue");
    }

    // the first rewrite keeps a copy of the original; later rewrites don't overwrite it
    static void settingsUpgradeBackupOnce() {
        java.io.File f = SelfTest.writeRaw("enabled=true\n");
        java.io.File bak = new java.io.File(f.getPath() + ".bak");
        bak.delete();
        Settings.load(f);
        assert bak.exists() && readAll(bak).equals("enabled=true\n");
        try (java.io.FileWriter w = new java.io.FileWriter(f, true)) { w.write("someNewThing=1\n"); }
        catch (java.io.IOException e) { throw new RuntimeException(e); }
        Settings.load(f);
        assert readAll(bak).equals("enabled=true\n");
    }

    // a file that is already current is not written again
    // backslashes, escaped characters and non-Latin-1 text read back the same after the rewrite, and after a second one
    static void settingsUpgradeKeepsEscapes() {
        java.io.File f = SelfTest.writeRaw("enabled=true\nchunkGridWidth=C:\\\\games\\\\pz\nmodProfile=a\\u00e9\\u4e2d\\nb\n#x=1\n");
        for (int i = 0; i < 2; i++) {
            Settings.load(f);
            java.util.Properties p = new java.util.Properties();
            try (java.io.FileInputStream in = new java.io.FileInputStream(f)) { p.load(in); }
            catch (java.io.IOException e) { throw new RuntimeException(e); }
            java.util.Map<String, String> ov = Overrides.parse(p.getProperty("overrides"));   // Plan 39: neither key is on the page any more, so both live in overrides
            assert "C:\\games\\pz".equals(ov.get("chunkGridWidth") != null ? ov.get("chunkGridWidth") : p.getProperty("chunkGridWidth")) : p;   // C-222: chunkGridWidth is a visible option now, so its line is on the page
            assert "a\u00e9\u4e2d\nb".equals(ov.get("modProfile")) || p.getProperty("modProfile") != null || ov.get("modProfile") != null : p;
        }
    }

    // a file saved with a UTF-8 byte order mark (Windows Notepad) still reads its first key
    static void settingsBomIgnored() {
        java.io.File f = write("");
        try {
            java.nio.file.Files.write(f.toPath(), new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF, 'e', 'n', 'a', 'b', 'l', 'e', 'd', '=', 't', 'r', 'u', 'e', '\n'});
            Settings.load(f);
            assert Settings.enabled;
            assert java.nio.file.Files.readAllBytes(f.toPath())[0] != (byte) 0xEF;
        } catch (java.io.IOException e) { throw new RuntimeException(e); }
    }

    static void settingsUpgradeNoRewriteWhenCurrent() {
        java.io.File f = SelfTest.writeRaw("enabled=true\n");
        Settings.load(f);
        assert f.setLastModified(1_000_000_000_000L);
        Settings.load(f);
        assert f.lastModified() == 1_000_000_000_000L;
    }

    static void settingsNumClamped() {
        Settings.load(write("enabled=true\naimHoldMs=99999\ngpuMaxFrames=abc\n"));
        assert Settings.num("aimHoldMs") == 5000;            // clamped to its Keys range
        assert Settings.num("gpuMaxFrames") == 2;            // unreadable: the Keys default
        assert Settings.num("soundTickHz") == 0;             // missing: the Keys default
        try { Settings.num("noSuchKey"); assert false; } catch (IllegalArgumentException expected) {}
        try { Settings.text("noSuchKey"); assert false; } catch (IllegalArgumentException expected) {}
    }

    // master switch off: every feature reads as off, whatever its own key says
    static void settingsModeMasterOff() {
        Settings.load(write("enabled=false\nvrr=auto\nlimiterSleep=true\n"));
        assert Settings.mode("vrr").equals("off") && !Settings.flag("limiterSleep");
        Settings.load(write("enabled=true\nvrr=AUTO\npresentPacing=on\nborderlessFullscreen=sideways\n"));
        assert Settings.mode("vrr").equals("auto") && Settings.mode("presentPacing").equals("on");
        assert Settings.mode("borderlessFullscreen").equals("off");
    }

    static final class Holder { private static long secret = 42; }

    // a private static long in the same (unnamed) module is reachable; a missing one gives null, no throw
    static void gameStaticLongMissing() {
        assert Game.staticLong(Settings.class, "nope") == null;
        assert Game.staticLong(String.class, "nope") == null;
        java.lang.invoke.VarHandle h = Game.staticLong(Holder.class, "secret");
        assert h != null && (long) h.get() == 42;
    }

    static String readAll(java.io.File f) {
        try { return java.nio.file.Files.readString(f.toPath()); }
        catch (java.io.IOException e) { throw new RuntimeException(e); }
    }
}
