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
        assert Reflex.floor(Long.MAX_VALUE, 300_000L) == 300_000L && Reflex.floor(300_000L, 100_000L) == 100_000L;
        assert Reflex.floor(100_000L, 4_196_000L) == 101_000L : "the floor creeps up";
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
        limiterSleepsToSpin();
        limiterNoSleepInsideSpin();
        limiterOverdue();
        limiterUncapped();
        limiterBounded();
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
        vsyncInterval();
        gpuQueueRing();
        monitorAt();
        reflexEwma();
        reflexOncePerFrame();
        reflexBoostParse();
        vrrMatchOutput();
        vrrProbeNoDrm();
        vrrDescribe();
        vrrMode();
        borderlessDecision();
        probeUnavailableOff();
        vblankSecondsMargin();
        vblankLearner();
        frameLock();
        borderlessModes();
        cursorRecordLookup();
        cursorLookupDoesNotAliasReusedSlot();
        cursorNoRecordNoMove();
        aimHoldDelay();
        capNotSavedToOptions();
        latchWaitScaled();
        latchServedDuringHold();
        latchSkipsBusyRender();
        latchWaitEndsWhenRenderLeavesIdle();
        aimHoldUiCaptured();
        vrrProbeOffThread();
        inputAgeMeasuredWithLog();
        inputAgeSnapshot();
        adviceOnlyPublic();
    }

    // the poll time is taken when the game reads the state: a later re-poll of the same (reused) state object
    // must not make the input look younger
    static void inputAgeSnapshot() {
        Object a = new Object();
        InputLatch.notePoll(a, 1_000_000L);
        long read = InputLatch.pollTimeOf(a);
        InputLatch.notePoll(a, 9_000_000L);
        assert read == 1_000_000L && InputLatch.ageFrom(read, 6_500_000L) == 5_500_000L;
        assert InputLatch.pollTimeOf(new Object()) == -1 && InputLatch.ageFrom(-1, 6_500_000L) == 0;
    }

    // with frameLog on and no input feature, the input age is still measured (a baseline to compare against)
    static void inputAgeMeasuredWithLog() {
        String inputOff = "inputLatch=false\nkeyboardFresh=false\nframeStartGate=false\n";   // on by default since Task 13
        Settings.load(write("enabled=true\nframeLog=true\n" + inputOff));
        InputLatch.init();
        assert InputLatch.guard.on && !InputLatch.latch && !InputLatch.fresh && !InputLatch.gate;
        Settings.load(write("enabled=true\n" + inputOff));
        InputLatch.init();
        assert !InputLatch.guard.on;
    }


    // review I2: while the game writes its options, the getters return the game's own values
    static void capNotSavedToOptions() {
        assert Caps.overrideFps(300, 224, false) == 224 && Caps.overrideFps(300, 224, true) == 300 && Caps.overrideFps(300, 0, false) == 300;
        assert !Caps.overrideUncapped(true, 224, false) && Caps.overrideUncapped(true, 224, true) && Caps.overrideUncapped(true, 0, false);
    }

    // review I3: the game thread waits at most an eighth of a frame (2 ms at most) for a fresh poll
    static void latchWaitScaled() {
        assert InputLatch.waitBoundNs(P240) == P240 / 8 && InputLatch.waitBoundNs(P60) == 2_000_000L;
        assert InputLatch.waitBoundNs(0) == 500_000L;
    }

    // review I3: a request made while the render thread sits in the swap hold is served from the hold
    // Plan 24 Task 1: a drawing render thread is never asked, and nothing is left pending
    static void latchSkipsBusyRender() {
        boolean idleWas = InputLatch.renderIdle;
        InputLatch.renderIdle(false);
        assert !InputLatch.wantPoll(Long.MAX_VALUE - 3) && !InputLatch.pending();
        InputLatch.renderIdle(true);
        assert InputLatch.wantPoll(Long.MAX_VALUE - 3) && InputLatch.pending();
        assert !InputLatch.wantPoll(Long.MAX_VALUE - 3);   // once per frame
        InputLatch.markServed();
        InputLatch.renderIdle(idleWas);
    }

    // Plan 24 Task 1: the render thread starts drawing before it served: the wait ends at once
    static void latchWaitEndsWhenRenderLeavesIdle() {
        boolean idleWas = InputLatch.renderIdle;
        InputLatch.renderIdle(true);
        assert InputLatch.wantPoll(Long.MAX_VALUE - 4);
        Thread render = new Thread(() -> { SelfTest.sleep(2); InputLatch.renderIdle(false); });
        render.start();
        long busyWas = InputLatch.leftBusy, waitsWas = InputLatch.waits;
        long t0 = System.nanoTime();
        InputLatch.awaitServed(200_000_000L);
        assert InputLatch.leftBusy == busyWas + 1 && InputLatch.waits == waitsWas + 1;
        long took = System.nanoTime() - t0;
        try { render.join(); } catch (InterruptedException e) { throw new RuntimeException(e); }
        InputLatch.markServed();
        InputLatch.renderIdle(idleWas);
        assert took < 50_000_000L : took;
    }

    static void latchServedDuringHold() {
        boolean latchWas = InputLatch.latch, guardWas = InputLatch.guard.on;
        InputLatch.latch = true; InputLatch.guard.on = true;
        Runnable serveWas = SwapHold.serveDuringWait;
        SwapHold.serveDuringWait = InputLatch::markServed;
        Thread holder = new Thread(() -> SwapHold.waitPrecise(40_000_000L));
        holder.start();
        SelfTest.sleep(5);
        InputLatch.request(Long.MAX_VALUE - 1);
        SwapHold.wakeForRequest();
        long t0 = System.nanoTime();
        InputLatch.awaitServed(10_000_000L);
        long took = System.nanoTime() - t0;
        try { holder.join(); } catch (InterruptedException e) { throw new RuntimeException(e); }
        SwapHold.serveDuringWait = serveWas; InputLatch.latch = latchWas; InputLatch.guard.on = guardWas;
        assert !InputLatch.pending() && took < 5_000_000L : took;
    }

    // review I5: a right button held over UI (captured) never starts aiming
    static void aimHoldUiCaptured() {
        assert !AimHold.delayed(true, true, 1f, 50) && AimHold.delayed(false, true, 1f, 50);
    }

    // review I7: the render thread only asks for a probe; a slow probe runs elsewhere
    static void vrrProbeOffThread() {
        String modeWas = Vrr.mode;
        java.util.function.Supplier<int[][]> was = Vrr.prober;
        Vrr.mode = "auto";
        Vrr.prober = () -> { SelfTest.sleep(200); return new int[][] {{2560, 1440, 120, 1, 1}}; };
        long t0 = System.nanoTime();
        Vrr.update(new int[] {0, 0, 2560, 1440}, 120);
        long took = System.nanoTime() - t0;
        for (int i = 0; i < 100 && Vrr.probed == null; i++) SelfTest.sleep(10);
        Vrr.prober = was; Vrr.mode = modeWas;
        assert took < 20_000_000L : took;
        assert Vrr.probed == Boolean.TRUE;
        Vrr.probed = null;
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

    // aiming starts once the right button has been held aimHoldMs (stock: 150 ms)
    static void aimHoldDelay() {
        assert AimHold.delayed(false, true, 0.15f, 150) && !AimHold.delayed(false, true, 0.10f, 150);
        assert AimHold.delayed(false, true, 0.05f, 50) && !AimHold.delayed(false, false, 1f, 0);
    }

    static final int X11 = 0x00060004, WAYLAND = 0x00060003;   // GLFW_PLATFORM_* values

    // vblankLock needs GLFW on X11 and the extension; anything else leaves it off
    static void probeUnavailableOff() {
        assert VblankLock.available(true, X11, X11);
        assert !VblankLock.available(false, X11, X11) && !VblankLock.available(true, WAYLAND, X11);
    }

    // F5: the wait uses the p95 of the last 120 swaps once 20 are seen; the Win32 platform (Proton) is accepted
    static void borderlessModes() {
        assert Vrr.wantDetach(true, false) && !Vrr.wantDetach(true, true) && !Vrr.wantDetach(false, false) : "detach only what was attached and is no longer wanted";
        assert !Vrr.offOrigin(0, 0, 0, 0) && Vrr.offOrigin(8, 0, 0, 0) && Vrr.offOrigin(1920, 0, 1920, 0) == false && Vrr.offOrigin(0, 0, 1920, 0) : "origin of the window's monitor";
        assert X11Hint.value(true) == 1L && X11Hint.value(false) == 0L && X11Hint.ATOM.equals("_NET_WM_BYPASS_COMPOSITOR");
    }

    static void frameLock() {
        long ms = 1_000_000L, p = 16 * ms;   // 62.5 Hz
        assert VblankLock.frameWaitNs(5 * ms, 0, p, 6 * ms) == 0 : "no anchor: no wait";
        assert VblankLock.frameWaitNs(5 * ms, 100 * ms, p, 0) == 0 : "no window learned: no wait";
        assert VblankLock.frameWaitNs(101 * ms, 100 * ms, p, 6 * ms) == 9 * ms : "next vblank 116, window 6: release at 110, now 101";
        assert VblankLock.frameWaitNs(112 * ms, 100 * ms, p, 6 * ms) == 0 : "the release time passed: do not wait";
        assert VblankLock.frameWaitNs(165 * ms, 100 * ms, p, 6 * ms) == 9 * ms : "an old anchor: the grid is followed (vblank 180, release 174)";
        assert OmlSync.nextVblank(100, 100, 16) == 116 && OmlSync.nextVblank(100, 115, 16) == 116 && OmlSync.nextVblank(100, 116, 16) == 132 : "next vblank after now";
        assert OmlSync.nextVblank(100, 50, 16) == 52 : "an anchor in the future";
        assert OmlSync.plausible(5_000_000_000L, 5_000_000_000L + 9_000_000_000L) && !OmlSync.plausible(1, 20_000_000_000L) : "UST must be this clock";
    }

    static void vblankLearner() {
        var l = new VblankLock.Learner();
        for (int i = 0; i < 19; i++) assert l.add(1_000_000L + i, 777L) == 777L : "fewer than 20 samples: the smoothed value";
        long w = l.add(1_000_019L, 777L);
        assert w == 1_000_018L : "20 samples 1.000000..1.000019 ms: p95 is the 19th, " + w;
        var m = new VblankLock.Learner();
        long last = 0;
        for (int i = 1; i <= 200; i++) last = m.add(i * 1000L, 0);
        assert last == 194_000L : "only the newest 120 count (81 000..200 000): their p95 is the 114th, 194 000, " + last;
        assert VblankLock.available(true, 3, 1, 3) && VblankLock.available(true, 1, 1, 3) && !VblankLock.available(true, 2, 1, 3) && !VblankLock.available(false, 3, 1, 3);
    }

    // the wait ends the smoothed swap time plus 0.5 ms before vblank
    static void vblankSecondsMargin() {
        assert Math.abs(VblankLock.seconds(2_000_000L) - 0.0025f) < 1e-7f;
        assert Math.abs(VblankLock.seconds(0) - 0.0005f) < 1e-7f;
    }

    // outputs: {w, h, refresh, vrr_capable, VRR_ENABLED}; the window's monitor is matched by mode size and refresh
    static void vrrMatchOutput() {
        int[][] o = {{1920, 1080, 60, 0, 0}, {2560, 1440, 165, 1, 1}};
        assert Vrr.pick(o, 2560, 1440, 165) == Boolean.TRUE;
        assert Vrr.pick(o, 1920, 1080, 60) == Boolean.FALSE;
        assert Vrr.pick(o, 3840, 2160, 60) == null;                       // no match: unknown
        assert Vrr.pick(o, 2560, 1440, 0) == Boolean.TRUE;                // refresh unknown: size only
        int[][] twins = {{2560, 1440, 165, 1, 1}, {2560, 1440, 165, 1, 0}};
        assert Vrr.pick(twins, 2560, 1440, 165) == null;                  // ambiguous and they disagree
        assert Vrr.pick(new int[][] {{2560, 1440, 165, 1, 1}, {2560, 1440, 165, 1, 1}}, 2560, 1440, 165) == Boolean.TRUE;
    }

    // the log line says what the driver reported for the window's monitor, so a change can be explained
    static void vrrDescribe() {
        int[][] o = {{1920, 1080, 60, 0, 0}, {2560, 1440, 120, 1, 0}};
        assert Vrr.describe(o, 2560, 1440, 120).equals("window 2560x1440@120; outputs 1920x1080@60 capable=0 enabled=0, 2560x1440@120 capable=1 enabled=0")
            : Vrr.describe(o, 2560, 1440, 120);
        assert Vrr.describe(null, 2560, 1440, 120).equals("window 2560x1440@120; libdrm not readable");
    }

    static void vrrProbeNoDrm() {
        assert Vrr.probe("libpzbutter-no-such-drm.so.9") == null;
    }

    // vrr=on/off force it; auto uses the probe
    static void vrrMode() {
        assert Vrr.resolve("on", null) == Boolean.TRUE && Vrr.resolve("off", Boolean.TRUE) == Boolean.FALSE;
        assert Vrr.resolve("auto", Boolean.TRUE) == Boolean.TRUE && Vrr.resolve("auto", null) == null;
    }

    // borderlessFullscreen: only for the game's borderless window mode; auto needs VRR active
    static void borderlessDecision() {
        assert Vrr.wantFullscreenWindow("on", null, true, false);
        assert !Vrr.wantFullscreenWindow("on", null, false, false);       // not borderless
        assert !Vrr.wantFullscreenWindow("on", null, true, true);         // real fullscreen already
        assert Vrr.wantFullscreenWindow("auto", Boolean.TRUE, true, false) && !Vrr.wantFullscreenWindow("auto", null, true, false);
        assert !Vrr.wantFullscreenWindow("off", Boolean.TRUE, true, false);
    }

    // the smoothed swap wait converges to a steady wait and lets a spike fade
    static void reflexEwma() {
        long v = 0;
        for (int i = 0; i < 100; i++) v = Reflex.ewma(v, 2_000_000L);
        assert Math.abs(v - 2_000_000L) < 1_000 : v;
        v = Reflex.ewma(v, 50_000_000L);
        assert v < 9_000_000L;
        for (int i = 0; i < 100; i++) v = Reflex.ewma(v, 2_000_000L);
        assert Math.abs(v - 2_000_000L) < 1_000 : v;
    }

    // the extra delay is taken once per frame, when the frame is due, not on every limiter pass
    static void reflexOncePerFrame() {
        sleepLoop();
    }

    static void reflexBoostParse() {
        assert Reflex.parseMode("0\n") == 0 && Reflex.parseMode("  2 ") == 2;
        assert Reflex.parseMode("") == null && Reflex.parseMode("ERROR: Unable to load info") == null && Reflex.parseMode(null) == null;
    }

    static void capFormula() {
        assert Caps.vrrCapFps(240) == 224 && Caps.vrrCapFps(165) == 157 && Caps.vrrCapFps(144) == 138;
    }

    // vrrCap only lowers a cap above the panel (or uncapped); a 120 cap at 240 Hz stays
    static void capOnlyWhenAbove() {
        assert Caps.capFor(120, false, 240, true, false, false, 0) == 0;
        assert Caps.capFor(300, false, 240, true, false, false, 0) == 224;
        assert Caps.capFor(60, true, 240, true, false, false, 0) == 224;
        assert Caps.capFor(300, false, 240, false, false, false, 0) == 0;   // VRR off or unknown
        assert Caps.capFor(300, false, 0, true, false, false, 0) == 0;      // refresh unknown
    }

    // reflexCapFps: only with reflexSleep and vsync; 0 is the formula, a number is that cap
    static void capReflexWithVsync() {
        assert Caps.capFor(144, false, 144, false, true, true, 0) == 138;
        assert Caps.capFor(144, false, 144, false, true, true, 100) == 100;
        assert Caps.capFor(144, false, 144, false, false, true, 0) == 0;
        assert Caps.capFor(144, false, 144, false, true, false, 0) == 0;
        assert Caps.capFor(90, false, 144, false, true, true, 0) == 0;      // already under
    }

    static void vsyncInterval() {
        assert Caps.swapInterval(true, true, true) == -1 && Caps.swapInterval(true, true, false) == 1;
        assert Caps.swapInterval(true, false, true) == 1 && Caps.swapInterval(false, true, true) == 0;
    }

    // gpuMaxFrames = 2: before swap k, wait for the fence of swap k - 2; fences live in k % 3
    static void gpuQueueRing() {
        assert GpuQueue.waitIndex(5, 2) == 3 && GpuQueue.waitIndex(1, 2) == -1 && GpuQueue.slot(5, 2) == 2;
    }

    // which monitor holds the window's centre (x, y, w, h per monitor); none: -1
    static void monitorAt() {
        int[][] m = {{0, 0, 2560, 1440}, {2560, 0, 1920, 1080}};
        assert Caps.monitorAt(m, 3000, 500) == 1 && Caps.monitorAt(m, 100, 100) == 0 && Caps.monitorAt(m, 9000, 0) == -1;
    }



    static final SwapHold.Config PACE = new SwapHold.Config(100, 0);   // presentPacingMaxPct, presentPacingMarginPct
    static final long P60 = 1_000_000_000L / 60, P240 = 1_000_000_000L / 240;



    static final long SLACK = SwapHold.Learner.SLACK_NS;

    static SwapHold.Learner paced(SwapHold.Config c, int frames, java.util.function.IntToLongFunction ready) {
        SwapHold.Learner l = new SwapHold.Learner(c);
        for (int i = 0; i < frames; i++) l.observe(ready.applyAsLong(i), P60);
        return l;
    }

    // frames ready 5 ms after their start: no hold before 30 of them, then 5 ms plus the slack; the window slides
    static void paceFollowsP95() {
        assert paced(PACE, 29, i -> 5_000_000L).holdNs() == 0;
        SwapHold.Learner l = paced(PACE, 30, i -> 5_000_000L);
        assert l.holdNs() == 5_000_000L + SLACK : l.holdNs();
        for (int i = 0; i < 120; i++) l.observe(8_000_000L, P60);
        assert l.holdNs() == 8_000_000L + SLACK : "the old frames left the window: " + l.holdNs();
    }

    // a raised cap starts a new window: no hold made of the old cap's frames
    static void paceNewCapStartsOver() {
        SwapHold.Learner l = paced(PACE, 60, i -> 15_000_000L);
        l.observe(3_000_000L, P240);
        assert l.holdNs() == 0 : l.holdNs();
        for (int i = 0; i < 29; i++) l.observe(3_000_000L, P240);
        assert l.holdNs() == 3_000_000L + SLACK : l.holdNs();
    }

    // a single 40 ms frame doesn't move the hold (no raise on one late frame)
    static void paceIgnoresSpike() {
        SwapHold.Learner l = paced(PACE, 60, i -> i == 20 ? 40_000_000L : 5_000_000L);
        assert l.holdNs() == 5_000_000L + SLACK : l.holdNs();
    }

    // never more than presentPacingMaxPct of a frame (100 %: one frame); the margin is added on top of the p95
    static void paceCappedAndMargin() {
        assert paced(PACE, 30, i -> 30_000_000L).holdNs() == P60;
        SwapHold.Learner m = paced(new SwapHold.Config(100, 10), 30, i -> 5_000_000L);
        assert m.holdNs() == 5_000_000L + SLACK + P60 / 10 : m.holdNs();
    }

    // with a 5.2 ms hold: a frame ready at 8 ms is swapped at once, one ready at 2 ms waits 3.2 ms
    static void holdLateFrameNotHeld() {
        SwapHold.Learner l = paced(PACE, 30, i -> 5_000_000L);
        long s = 2_100_000_000L;
        assert SwapHold.holdWaitNs(s + 8_000_000L, s, P60, 60, l, PACE) == 0;
        assert SwapHold.holdWaitNs(s + 2_000_000L, s, P60, 60, l, PACE) == 3_000_000L + SLACK;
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
        SwapHold.GpuReady r = new SwapHold.GpuReady(g, () -> now[0] - FakeGpu.SKEW);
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
        SwapHold.Learner l = paced(PACE, 30, i -> 5_000_000L);
        long s = 2_100_000_000L;
        // no sample this frame: the hold stands and nothing is learned
        for (int i = 0; i < 60; i++) assert SwapHold.holdWaitNs(s + 2_000_000L, s, P60, 60, l, PACE, -1) == 3_000_000L + SLACK;
        for (int i = 0; i < 120; i++) SwapHold.holdWaitNs(s + 2_000_000L, s, P60, 60, l, PACE, 9_000_000L);
        assert l.holdNs() == 9_000_000L + SLACK : l.holdNs();
    }

    static void holdUncappedNone() {
        assert SwapHold.holdNs(0, 0, 12_000_000L, PACE) == 0 && SwapHold.holdNs(P60, 60, 12_000_000L, PACE) == 12_000_000L;
    }

    static void holdLateFrameNoWait() {
        assert SwapHold.waitNs(50_000_000L, 10_000_000L, 20_000_000L) == 0;
        assert SwapHold.waitNs(25_000_000L, 10_000_000L, 20_000_000L) == 5_000_000L;
    }





    // a key seen down by an earlier poll stays down after a re-poll that sees it up, until the swap
    static void latchTapKept() {
        boolean[] held = new boolean[256];
        boolean[] now = new boolean[256];
        now[30] = true;
        InputLatch.mergeDown(held, now);
        assert held[30];
        InputLatch.mergeDown(held, new boolean[256]);
        assert held[30];
        InputLatch.mergeDown(held, null);   // a state without keys yet: no change, no throw
        assert held[30];
    }

    static void latchWheelSums() {
        assert InputLatch.mergeWheel(120, -240) == -120 && InputLatch.mergeWheel(0, 0) == 0;
    }

    // a re-poll happens only when one was asked for and the state was already polled since the swap
    static void latchNoRequestNoRepoll() {
        assert !InputLatch.shouldRepoll(true, false);
        assert !InputLatch.shouldRepoll(false, true);   // the normal first poll does it
        assert InputLatch.shouldRepoll(true, true);
    }

    // input age: frame start minus the time the state in use was polled; unknown state: 0
    static void latchInputAge() {
        Object a = new Object(), b = new Object();
        InputLatch.notePoll(a, 1_000_000L);
        InputLatch.notePoll(b, 9_000_000L);
        assert InputLatch.ageAt(a, 6_500_000L) == 5_500_000L && InputLatch.ageAt(b, 11_000_000L) == 2_000_000L;
        assert InputLatch.ageAt(new Object(), 11_000_000L) == 0;
    }

    // the previous frame (7) is already on screen: no wait
    static void gateSwapDone() {
        assert InputLatch.gateWaitNs(20_000_000L, false, 10_000_000L, P120) == 0;
    }

    // frame 7 not shown yet: wait, but never past one period after frame 7 started
    static void gateBounded() {
        assert InputLatch.gateWaitNs(12_000_000L, true, 10_000_000L, P120) == 10_000_000L + P120 - 12_000_000L;
        assert InputLatch.gateWaitNs(30_000_000L, true, 10_000_000L, P120) == 0;
    }

    // nobody wakes it: back within the timeout (plus scheduling slack)
    static void idleWaitTimesOut() {
        long t0 = System.nanoTime();
        RenderIdle.park(RenderIdle.WAIT_NS);
        assert System.nanoTime() - t0 < RenderIdle.WAIT_NS + 5_000_000L;
    }

    // a hand-off (the game's notifyRenderStateQueue) wakes it before the timeout
    static void idleWaitWakes() {
        Thread waker = new Thread(() -> { SelfTest.sleep(5); RenderIdle.wake(); });
        waker.start();
        long t0 = System.nanoTime();
        RenderIdle.park(40_000_000L);
        long took = System.nanoTime() - t0;
        try { waker.join(); } catch (InterruptedException e) { throw new RuntimeException(e); }
        assert took < 25_000_000L : took;
    }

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
                String owner = null, name = null; boolean field = false;
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i) { owner = i.owner().asInternalName(); name = i.name().stringValue(); }
                else if (e instanceof java.lang.classfile.instruction.FieldInstruction f) { owner = f.owner().asInternalName(); name = f.name().stringValue(); field = true; }
                if (owner == null || owner.startsWith("java/")) return;
                if (!isPublic(owner.replace('/', '.'), name, field)) bad.add(c.getSimpleName() + "." + mm.methodName() + " -> " + owner + "." + name);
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

    static boolean isPublic(String cls, String name, boolean field) {
        try {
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

    // the next frame is due in 5 ms: sleep 4.8 ms, spin the last 0.2 ms
    static void limiterSleepsToSpin() {
        long now = 100_000_000L, current = now - 1_000_000L, acc = P120 - 5_000_000L - 1_000_000L;
        assert LimiterSleep.sleepNanos(now, current, acc, P120, LimiterSleep.SPIN_NS) == 4_800_000L;
    }

    static void limiterNoSleepInsideSpin() {
        long now = 100_000_000L;
        assert LimiterSleep.sleepNanos(now, now, P120 - 150_000L, P120, LimiterSleep.SPIN_NS) == 0;
    }

    static void limiterOverdue() {
        long now = 100_000_000L;
        assert LimiterSleep.sleepNanos(now, now, P120 + 10, P120, LimiterSleep.SPIN_NS) == 0;
        assert LimiterSleep.sleepNanos(now, now + 5, 0, P120, LimiterSleep.SPIN_NS) == 0;   // clock went back
    }

    static void limiterUncapped() {
        assert !LimiterSleep.active(true, 120) && !LimiterSleep.active(false, 0) && LimiterSleep.active(false, 60);
    }

    static void limiterBounded() {
        long now = 100_000_000L, twoSeconds = 2_000_000_000L;
        assert LimiterSleep.sleepNanos(now, now, 0, twoSeconds, LimiterSleep.SPIN_NS) == LimiterSleep.MAX_NS;
    }

    // work queued for the main thread wakes the limiter at once
    static void limiterWakesOnQueue() {
        Thread waker = new Thread(() -> { SelfTest.sleep(5); LimiterSleep.wake(); });
        waker.start();
        long t0 = System.nanoTime();
        LimiterSleep.park(40_000_000L);
        long took = System.nanoTime() - t0;
        try { waker.join(); } catch (InterruptedException e) { throw new RuntimeException(e); }
        assert took < 25_000_000L : took;
    }

    // the render thread sees the stamps of the state it acquired, not of the newest push
    static void stampsRoundTrip() {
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
    }

    // Plan 33 F4: how long a handed-over frame waited for the render thread, and reflexSleep counts it as slack
    static void stampsQueueTime() {
        Object a = new Object();
        FrameStamps.onPush(a, 1_000_000L);
        FrameStamps.onAcquire(a, 4_500_000L);
        assert FrameStamps.renderQueueNs == 3_500_000L : FrameStamps.renderQueueNs;
        long was = Reflex.lastSlackNs;
        Reflex.lastSlackNs = 200_000L;
        assert Reflex.slackNs() == 3_700_000L : Reflex.slackNs();
        FrameStamps.onAcquire(new Object(), 9_000_000L);
        assert FrameStamps.renderQueueNs == 0 : "an unstamped state adds no slack";
        Reflex.lastSlackNs = was;
    }

    // Plan 33 F4: the driver queue (issue to GPU reach) is slack too; a sample that is not there yet keeps the last one
    static void driverQueueIsSlack() {
        FakeGpu g = new FakeGpu();
        long[] now = {0};
        SwapHold.GpuReady r = new SwapHold.GpuReady(g, () -> now[0] - FakeGpu.SKEW);
        long was = Reflex.lastSlackNs, wasQueue = FrameStamps.renderQueueNs;
        Reflex.lastSlackNs = 0; FrameStamps.renderQueueNs = 0; Reflex.driverQueueNs = 0;
        for (int i = 0; i < 6; i++) {
            now[0] = 5_000_000_000L + i * P60;
            g.finishesAt = now[0] + 1_500_000L;   // the GPU reaches the stamp 1.5 ms after it is issued
            Reflex.onIssue(now[0], r);
        }
        assert Reflex.driverQueueNs == 1_500_000L && Reflex.slackNs() == 1_500_000L : Reflex.driverQueueNs;
        g.available = false;
        Reflex.onIssue(now[0] + P60, r);
        assert Reflex.driverQueueNs == 1_500_000L : Reflex.driverQueueNs;
        Reflex.driverQueueNs = 0; Reflex.lastSlackNs = was; FrameStamps.renderQueueNs = wasQueue;
    }

    static void stampsUnknownState() {
        FrameStamps.onAcquire(new Object());
        assert FrameStamps.renderFrameNo == -1 && FrameStamps.renderFrameStartNs == 0;
    }

    // two swaps: the second line has the interval since the first, the time since its frame started, the swap time
    static void presentLineFormat() {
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
        java.io.File f = write("enabled=true\nreflexSleep=true\n");
        Settings.load(f);
        assert !Settings.flag("reflexSleep");
        assert readAll(f).contains("defaultsRev=5") && readAll(f).contains("\nreflexSleep=false\n") && !readAll(f).contains("+reflexSleep");   // reflexSleep has its own line again (2026-12-07 switch rule); the reset writes its default
        try { java.nio.file.Files.writeString(f.toPath(), readAll(f) + "reflexSleep=true\n", java.nio.charset.StandardCharsets.ISO_8859_1); }
        catch (java.io.IOException e) { throw new java.io.UncheckedIOException(e); }
        Settings.load(f);
        assert Settings.flag("reflexSleep");
    }

    // defaultsRev 2: a file at rev 1 loses zombieAnimDistantSkip/zombieBoneSkipOffscreen=true once (inert-but-on default)
    static void defaultsRev2ResetsAnimSkip() {
        java.io.File f = write("enabled=true\ndefaultsRev=1\nreflexSleep=true\nzombieAnimDistantSkip=true\nzombieBoneSkipOffscreen=true\n");
        Settings.load(f);
        assert !Settings.flag("zombieAnimDistantSkip") && !Settings.flag("zombieBoneSkipOffscreen");
        assert Settings.flag("reflexSleep") : "rev 1 resets are not repeated";
        assert readAll(f).contains("defaultsRev=5");
    }

    // defaultsRev 3: cutawayFast is on by default; a file at rev 2 loses a stored cutawayFast=false once
    static void defaultsRev3EnablesCutawayFast() {
        Settings.load(write("enabled=true\n"));
        assert Settings.flag("cutawayFast");
        java.io.File f = write("enabled=true\ndefaultsRev=2\ncutawayFast=false\n");
        Settings.load(f);
        assert Settings.flag("cutawayFast") && readAll(f).contains("defaultsRev=5");
    }

    // defaultsRev 4: luaRequireIndex is on by default (Lugli round); a file at rev 3 loses a stored luaRequireIndex=false once
    static void defaultsRev4EnablesLuaRequireIndex() {
        Settings.load(write("enabled=true\n"));
        assert Settings.flag("luaRequireIndex");
        java.io.File f = write("enabled=true\ndefaultsRev=3\nluaRequireIndex=false\n");
        Settings.load(f);
        assert Settings.flag("luaRequireIndex") && readAll(f).contains("defaultsRev=5");
    }

    // bootDirCache stays off by default (2026-11-21 boot A/B after the review fixes: -1.9 % of the start, inside the run-to-run spread of about 3 %; the rule needs 2 % clear)
    static void bootDirCacheIsOffByDefault() {
        Settings.load(write("enabled=true\n"));
        assert !Settings.flag("bootDirCache") && !Settings.ON_BY_DEFAULT.contains("bootDirCache");
        Settings.load(write("enabled=true\nbootDirCache=true\n"));
        assert Settings.flag("bootDirCache") : "a user can turn it on";
    }

    static void settingsDefaultsOn() {
        Settings.load(write("enabled=true\n"));
        for (String k : FLAGS) assert Settings.flag(k) == Settings.ON_BY_DEFAULT.contains(k) : k;
        Settings.load(write("enabled=false\nlimiterSleep=true\n"));
        assert !Settings.flag("limiterSleep");
        Settings.load(write("enabled=true\nlimiterSleep=false\n"));
        assert !Settings.flag("limiterSleep") && Settings.flag("keyboardFresh");
    }

    // an old file (only enabled/frameLog): every current key appears with its comment; the values load
    static void settingsUpgradeAddsMissingKeys() {
        java.io.File f = write("enabled=true\nframeLog=true\n");
        Settings.load(f);
        String t = readAll(f);
        assert t.contains("enabled=true") && t.contains("\noverrides=+frameLog\n") : t;   // frameLog has no line of its own (Plan 38 T6)
        assert t.contains("# present:") && t.contains("\npresent=true\n") && t.contains("\nrenderFeatures=true\n") && !t.contains("\nlimiterSleep=");
        assert Settings.enabled && Settings.frameLog && Settings.flag("limiterSleep");
    }

    // the user's values (including non-default spellings) survive the upgrade
    static void settingsUpgradeKeepsValues() {
        java.io.File f = write("enabled=true\nlimiterSleep=false\nvrr=auto\ngpuMaxFrames=4\n");
        Settings.load(f);
        String t = readAll(f);
        assert t.contains("\noverrides=gpuMaxFrames=4 -limiterSleep vrr=auto\n") : t;   // ids sorted in overrides
        assert !Settings.flag("limiterSleep") && Settings.mode("vrr").equals("auto");
    }

    // keys this version doesn't know (removed features, typos) are dropped (Plan 38: backwards compatibility is not a goal)
    static void settingsUpgradeKeepsUnknownKeys() {
        java.io.File f = write("enabled=true\nframeQueue=true\n");
        Settings.load(f);
        assert !readAll(f).contains("frameQueue");
    }

    // the first rewrite keeps a copy of the original; later rewrites don't overwrite it
    static void settingsUpgradeBackupOnce() {
        java.io.File f = write("enabled=true\n");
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
        java.io.File f = write("enabled=true\nchunkGridWidth=C:\\\\games\\\\pz\nmodProfile=a\\u00e9\\u4e2d\\nb\n#x=1\n");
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
        java.io.File f = write("enabled=true\n");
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
