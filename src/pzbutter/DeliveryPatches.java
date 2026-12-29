package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;

import me.zed_0xff.zombie_buddy.Patch;
import org.lwjgl.glfw.GLFW;
import org.lwjglx.opengl.Display;
import zombie.GameWindow;
import zombie.core.Core;
import zombie.core.PerformanceSettings;
import zombie.core.SpriteRenderer;
import zombie.core.sprite.GenericSpriteRenderState;
import zombie.core.textures.TextureDraw;
import zombie.input.GameKeyboard;
import zombie.input.KeyboardState;
import zombie.input.KeyboardStateCache;
import zombie.input.MouseState;
import zombie.input.MouseStateCache;

/**
 * One patch holder per hooked game method; each calls the frame-delivery features in a fixed order
 * (ZombieBuddy gives no order between separate advices on one method). ZombieBuddy inlines advice into the
 * game class, so each advice is one call to a public static method here; those do the work and catch Throwable.
 */
@On(Threads.Kind.ANY)
public final class DeliveryPatches {
    private DeliveryPatches() {}

    /** Lazy static-final holders so C2 folds every VarHandle/MethodHandle without VarHandleGuards. */
    private static final class MainHandles {
        static final VarHandle CURRENT_TIME = Game.staticLong(GameWindow.class, "currentTime");
        static final VarHandle ACCUMULATOR = Game.staticLong(GameWindow.class, "accumulator");
        static final boolean OK = CURRENT_TIME != null && ACCUMULATOR != null;
    }

    /** GameWindow.mainThreadStep entry (game thread, between frames too). */
    public static void onMainThreadStep() {
        if (!FramePacer.limiterGuard.on && !FramePacer.reflexSleepGuard.on && !SlackWork.guard.on) return;
        try {
            if (!MainHandles.OK) { FramePacer.limiterGuard.on = false; return; }
            int fps = PerformanceSettings.getLockFPS();
            if (!FramePacer.limiterActive(PerformanceSettings.instance.isFramerateUncapped(), fps)) { SlackWork.uncapped(); return; }
            long period = 1_000_000_000L / fps;
            long now = System.nanoTime();
            if (SlackWork.guard.on) {   // the step deadline is when the accumulator reaches the period
                try { SlackWork.run(now + period - (long) MainHandles.ACCUMULATOR.get() - (now - (long) MainHandles.CURRENT_TIME.get()), period); }
                catch (Throwable t) { SlackWork.guard.fail(t); }
                now = System.nanoTime();
            }
            long s = FramePacer.limiterSleepNanos(now, (long) MainHandles.CURRENT_TIME.get(), (long) MainHandles.ACCUMULATOR.get(),
                period, FramePacer.LIMITER_SPIN_NS);
            long extra = FramePacer.reflexSleepGuard.on ? FramePacer.takeReflex(s, period) : 0;   // asked while the limiter waits too: that is the free idle
            if (FramePacer.limiterGuard.on && s > 0) { FramePacer.parkLimiter(s); return; }
            if (extra > 0) FramePacer.parkLimiter(Math.min(extra, period));
        } catch (Throwable t) { FramePacer.limiterGuard.fail(t); }
    }

    // ---- input (InputLatch) ----

    private static final class InputHandles {
        static final VarHandle KB_CACHE = Game.staticField(GameKeyboard.class, "s_keyboardStateCache", KeyboardStateCache.class);
        static final VarHandle MOUSE_CACHE = Game.staticField(zombie.input.Mouse.class, "s_mouseStateCache", MouseStateCache.class);
        static final VarHandle KB_LOCK = Game.field(KeyboardStateCache.class, "lock", Object.class);
        static final VarHandle MOUSE_LOCK = Game.field(MouseStateCache.class, "lock", Object.class);
        static final VarHandle KEY_DOWN = Game.field(KeyboardState.class, "keyDownStates", boolean[].class);
        static final VarHandle MOUSE_BUTTONS = Game.field(MouseState.class, "buttonDownStates", boolean[].class);
        static final VarHandle WHEEL = Game.field(MouseState.class, "wheelDelta", int.class);
        static final MethodHandle KB_POLLING = Game.method(KeyboardStateCache.class, "getStatePolling", MethodType.methodType(KeyboardState.class));
        static final MethodHandle MOUSE_POLLING = Game.method(MouseStateCache.class, "getStatePolling", MethodType.methodType(MouseState.class));
        static final boolean OK = KB_CACHE != null && MOUSE_CACHE != null && KB_LOCK != null && MOUSE_LOCK != null && KEY_DOWN != null
            && MOUSE_BUTTONS != null && WHEEL != null && KB_POLLING != null && MOUSE_POLLING != null;
    }

    private static long lastKeyboardReadPollNs = -1;   // poll time of the state GameKeyboard.update read
    private static final boolean[] keysBefore = new boolean[256], buttonsBefore = new boolean[16];

    private static boolean bindInput() {
        if (!InputHandles.OK) { FramePacer.inputGuard.on = false; return false; }
        return true;
    }

    private static final class GateHandles {
        static final VarHandle RENDERER_STATES = Game.field(SpriteRenderer.class, "states", zombie.core.sprite.SpriteRendererStates.class);
        static {
            if (RENDERER_STATES == null) { FramePacer.gate = false; Log.say("frameStartGate off: states field not found"); }
        }
    }

    /** Binds SpriteRenderer.states; a failure switches only the gate off. */
    private static boolean bindGate() { return GateHandles.RENDERER_STATES != null; }

    private static boolean readySlotTaken() {
        return ((zombie.core.sprite.SpriteRendererStates) GateHandles.RENDERER_STATES.get(SpriteRenderer.instance)).getReady() != null;
    }

    /** frameStep entry, before FrameClock.enter (game thread): frameStartGate. */
    public static void onFrameGate() {
        if (!FramePacer.inputGuard.on || !FramePacer.gate) return;
        try {
            long want = FrameClock.frameNo, prevStart = FrameClock.frameStartNs;
            if (want <= 0 || prevStart == 0 || !bindGate()) return;
            int fps = PerformanceSettings.getLockFPS();
            long period = PerformanceSettings.instance.isFramerateUncapped() || fps <= 0
                ? Math.min(Parker.MAX_NS, (long) (FrameClock.intervalMs * 1e6)) : 1_000_000_000L / fps;
            long w;
            while ((w = FramePacer.gateWaitNs(System.nanoTime(), readySlotTaken(), prevStart, period)) > 0)
                FramePacer.parkGate(w);
        } catch (Throwable t) { FramePacer.inputGuard.fail(t); }
    }

    /** frameStep entry, after FrameClock.enter (game thread): the input age of this frame. */
    public static void onFrameStarted() {
        if (!FramePacer.inputGuard.on || !FrameStamps.guard.on) return;
        try { FrameStamps.pendingInputAgeNs = FramePacer.ageFrom(lastKeyboardReadPollNs, FrameClock.frameStartNs); }
        catch (Throwable t) { FramePacer.inputGuard.fail(t); }
    }

    /** GameKeyboard.update entry (game thread): keyboardFresh swaps first; remember which state update reads. */
    @Guarded(value = "FramePacer.inputGuard", check = true)
    public static void onKeyboardUpdate() {
        if (!bindInput()) return;
        KeyboardStateCache c = (KeyboardStateCache) InputHandles.KB_CACHE.get();
        if (FramePacer.fresh) c.swap();
        lastKeyboardReadPollNs = FramePacer.pollTimeOf(c.getState());
    }

    /** True while Input.updateGameThread reads a controller state swapped in at its start. Game thread only. */
    private static boolean controllerSwapped;

    private static final class ControllerHandle {
        static final VarHandle CACHE = Game.field(zombie.core.input.Input.class, "controllerStateCache", zombie.input.ControllerStateCache.class);
    }

    /** Input.updateGameThread entry (game thread). */
    @Guarded(value = "FramePacer.inputGuard", check = true)
    public static void onControllerUpdate(zombie.core.input.Input in) {
        if (ControllerHandle.CACHE != null) onControllerUpdate((zombie.input.ControllerStateCache) ControllerHandle.CACHE.get(in));
    }

    /**
     * keyboardFresh for the controller: the game reads the state first and swaps afterwards, so a step acts on the poll of the step before.
     * The swap moves to the front instead of being done twice: with two, a state polled in between would be dropped unread, and a short press with it.
     */
    static void onControllerUpdate(zombie.input.ControllerStateCache c) {
        if (!FramePacer.fresh || !c.getState().isCreated()) return;   // not created: the game only swaps, at once
        c.swap();
        controllerSwapped = true;
    }

    /** ControllerStateCache.swap entry: the swap at the end of an update that swapped at its start is left out. */
    public static boolean controllerSwapped() { return controllerSwapped; }

    /** Input.updateGameThread exit, also when it threw. */
    public static void onControllerUpdated() { controllerSwapped = false; }

    /** KeyboardStateCache.swap / MouseStateCache.swap entry (game thread): inputLatch's fresh poll, once a frame. */
    public static void onInputSwap() {
        if (!FramePacer.inputGuard.on || !FramePacer.latch) return;
        try {
            if (!FramePacer.wantPoll(FrameClock.frameNo)) return;
            SpriteRenderer.instance.notifyRenderStateQueue();   // wakes a render thread waiting for a frame
            FramePacer.wakeSwapHold();                          // or one sitting in the swap hold
            int fps = PerformanceSettings.getLockFPS();
            boolean uncapped = PerformanceSettings.instance.isFramerateUncapped() || fps <= 0;
            FramePacer.awaitServed(FramePacer.waitBoundNs(uncapped ? 0 : 1_000_000_000L / fps));
        } catch (Throwable t) { FramePacer.inputGuard.fail(t); }
    }

    /** RenderThread.flushInvokeQueue entry (render thread, every loop pass and every wake while waiting). */
    public static void onRenderFlush() {
        InvokeQueueStats.sample(InvokeQueueStats.RENDER);   // @dev
        if (Cores.guard.on) try { Cores.pinOnce(); } catch (Throwable t) { Cores.guard.fail(t); }
        try {
            if (!FramePacer.inputGuard.on || !FramePacer.latch || !FramePacer.pending()) return;
            serveInputRequest();
        } catch (Throwable t) { FramePacer.inputGuard.fail(t); }
    }

    /** Render thread: pump events and re-poll keyboard and mouse (merged), then mark the request served. */
    static void serveInputRequest() {
        try {
            if (!bindInput()) return;
            Display.processMessages();
            KeyboardStateCache kc = (KeyboardStateCache) InputHandles.KB_CACHE.get();
            synchronized (InputHandles.KB_LOCK.get(kc)) {
                KeyboardState s = (KeyboardState) InputHandles.KB_POLLING.invokeExact(kc);
                boolean[] a = (boolean[]) InputHandles.KEY_DOWN.get(s);
                boolean again = FramePacer.shouldRepoll(s.wasPolled(), true) && a != null;
                if (again) System.arraycopy(a, 0, keysBefore, 0, Math.min(a.length, keysBefore.length));
                s.poll();
                if (again) FramePacer.mergeDown((boolean[]) InputHandles.KEY_DOWN.get(s), keysBefore);
            }
            MouseStateCache mc = (MouseStateCache) InputHandles.MOUSE_CACHE.get();
            synchronized (InputHandles.MOUSE_LOCK.get(mc)) {
                MouseState s = (MouseState) InputHandles.MOUSE_POLLING.invokeExact(mc);
                boolean[] b = (boolean[]) InputHandles.MOUSE_BUTTONS.get(s);
                boolean again = FramePacer.shouldRepoll(s.wasPolled(), true) && b != null;
                int wheelBefore = (int) InputHandles.WHEEL.get(s);
                if (again) System.arraycopy(b, 0, buttonsBefore, 0, Math.min(b.length, buttonsBefore.length));
                s.poll();
                if (again) {
                    FramePacer.mergeDown((boolean[]) InputHandles.MOUSE_BUTTONS.get(s), buttonsBefore);
                    InputHandles.WHEEL.set(s, FramePacer.mergeWheel(wheelBefore, (int) InputHandles.WHEEL.get(s)));
                }
            }
        } catch (Throwable t) { FramePacer.inputGuard.fail(t); }
        finally { FramePacer.markServed(); }
    }

    /** KeyboardState.poll entry (render thread): when this state's input was read. */
    @Guarded(value = "FramePacer.inputGuard", check = true)
    public static void onKeyboardPolled(Object state) {
        FramePacer.notePoll(state, System.nanoTime());
    }

    /** MainThread.invokeOnMainThread / invokeQueryOnMainThread / queueInvokeOnMainThread entry (any thread). */
    @Guarded("FramePacer.limiterGuard")
    public static void onMainQueue() {
        FramePacer.wakeLimiter();
    }

    /** IngameState.enter exit (game thread): reflexBoost. */
    public static void onWorldEnter() { ReflexBoost.enterWorld(); }

    /** Scene end (the harness quits before the world-exit report): the input latch line, C-030 / R-196. */
    public static void reportInputLatch() { try { FramePacer.reportInputLatch(); } catch (Throwable t) { /* a log line only */ } }

    /** SpriteRenderer.pushFrameDown entry (game thread). */
    @Guarded(value = "FrameStamps.guard", check = true)
    public static void onPush() {
        FrameStamps.onPush(SpriteRenderer.instance.getPopulatingState());
    }

    /** SpriteRenderer.acquireStateForRendering entry (render thread). */
    public static void onAcquireEnter() {
        try { FramePacer.renderIdle(true); } catch (Throwable t) { FramePacer.inputGuard.fail(t); }
        DisplayPolicy.onAcquireEnter(DeliveryPatches::serveInputRequest);
    }

    /** viewpoint.FrameBetween.play entry (render thread): it draws, so inputLatch must not wait for it. */
    public static void onBetweenDraw() {
        try { FramePacer.renderIdle(false); } catch (Throwable t) { FramePacer.inputGuard.fail(t); }
    }

    public static void onAcquire(Object state) {
        if (state != null) FramePacer.renderIdle(false);   // null: still waiting for a frame, so still idle
        if (state == null) { parkIdle(); return; }
        FramePacer.wakeShown();   // render thread just popped ready slot: wake frameStartGate immediately
        if (GpuTimer.renderMode) GpuTimer.renderBegin(System.nanoTime());
        issue();
        DisplayPolicy.onAcquireGotState();
        FrameStamps.onAcquire(state);
    }

    @Guarded(value = "FramePacer.renderIdleGuard", check = true)
    private static void parkIdle() { FramePacer.parkRenderIdle(FramePacer.RENDER_IDLE_WAIT_NS); }

    @Guarded(value = "FramePacer.reflexSleepGuard", check = true)
    private static void issue() { FramePacer.onIssue(); }

    /** SpriteRenderer.postRender entry (render thread): the cursor move. */
    public static void onPostRenderStart() {
        if (Telemetry.guard.on) try { Telemetry.postRender(); } catch (Throwable t) { Telemetry.guard.fail(t); }
        GpuPatches.onRenderFrameStart();
        if (CursorLatch.guard.on) moveCursor();
    }

    // ---- cursorLatch, aimHoldMs ----

    static final Guard aimGuard = new Guard("aimHoldMs");
    private static int aimHoldMs = 150;
    private static int cursorSpritesBefore = -1;
    private static final double[] cursorX = new double[1], cursorY = new double[1];
    private static VarHandle timeRightPressed;
    private static boolean aimBound;

    static void initAimHold() {
        aimHoldMs = Settings.num("aimHoldMs");
        aimGuard.on = Settings.enabled && aimHoldMs != 150;
    }

    static boolean aimDelayed(boolean uiCaptured, boolean rightDown, float heldSeconds, int holdMs) {
        return !uiCaptured && rightDown && heldSeconds >= holdMs / 1000f;
    }

    /** Mouse.renderCursorTexture entry (game thread). */
    public static void onCursorRecordStart() {
        if (!CursorLatch.guard.on) return;
        try { cursorSpritesBefore = SpriteRenderer.instance.states.getPopulatingActiveState().numSprites; }
        catch (Throwable t) { cursorSpritesBefore = -1; CursorLatch.guard.fail(t); }
    }

    /** Mouse.renderCursorTexture exit (game thread): the quad it added is this frame's cursor. */
    public static void onCursorRecordEnd() {
        if (!CursorLatch.guard.on || cursorSpritesBefore < 0) return;
        try {
            GenericSpriteRenderState s = SpriteRenderer.instance.states.getPopulatingActiveState();
            if (s.numSprites == cursorSpritesBefore + 1)
                CursorLatch.record(FrameClock.frameNo + 1, s.sprite[s.numSprites - 1], zombie.input.Mouse.getXA(), zombie.input.Mouse.getYA());
        } catch (Throwable t) { CursorLatch.guard.fail(t); }
        cursorSpritesBefore = -1;
    }

    @Guarded("CursorLatch.guard")
    private static void moveCursor() {
        CursorLatch.Snapshot cursor = CursorLatch.find(FrameStamps.renderFrameNo);
        if (cursor == null) return;
        GLFW.glfwGetCursorPos(Display.getWindow(), cursorX, cursorY);   // asks the window system: fresher than the event queue
        int nx = (int) cursorX[0];
        int ny = Core.getInstance().getScreenHeight() - (Display.getHeight() - (int) cursorY[0]) - 1;   // as Mouse.update
        float dx = nx - cursor.x, dy = ny - cursor.y;
        if (dx == 0 && dy == 0) return;
        TextureDraw d = (TextureDraw) cursor.draw;
        d.x0 += dx; d.x1 += dx; d.x2 += dx; d.x3 += dx;
        d.y0 += dy; d.y1 += dy; d.y2 += dy; d.y3 += dy;
    }

    /** Mouse.isRightDelay exit: the hold before aiming, from aimHoldMs. */
    public static boolean aimDelay(boolean stock) {
        if (!aimGuard.on) return stock;
        try {
            if (!aimBound) { aimBound = true; timeRightPressed = Game.staticField(zombie.input.Mouse.class, "timeRightPressed", float.class); }
            if (timeRightPressed == null) { aimGuard.on = false; return stock; }
            boolean[] b = zombie.input.Mouse.buttonDownStates, ui = zombie.input.Mouse.uiCaptured;
            return aimDelayed(ui != null && ui.length > 1 && ui[1], b != null && b.length > 1 && b[1],
                (float) timeRightPressed.get(), aimHoldMs);
        } catch (Throwable t) { aimGuard.fail(t); return stock; }
    }

    /** SpriteRenderer / RenderThread notifyRenderStateQueue exit (any thread). */
    public static void onRenderNotify() {
        try { FramePacer.wakeRenderIdle(); } catch (Throwable t) { FramePacer.renderIdleGuard.fail(t); }
        try { FramePacer.wakeShown(); } catch (Throwable t) { FramePacer.inputGuard.fail(t); }
    }

    /** Display.swapBuffers entry (render thread): GPU queue limit, the hold, then the swap timing. */
    public static void onSwapStart() {
        Thread me = Thread.currentThread();
        if (PresentLog.renderThread == null) PresentLog.renderThread = me;
        else if (PresentLog.renderThread != me) return;
        Telemetry.swapBegin();
        if (GpuTimer.renderMode) GpuTimer.renderEnd(System.nanoTime());   // before the queue wait and the holds
        BakeFence.swapStart();
        GpuPatches.onSwapBegin();
        GpuQueue.beforeSwap();
        if (AtlasBatch.flushOn) AtlasBatch.settle();
        if (FramePacer.swapHoldGuard.on) holdSwap();
        DisplayPolicy.onSwapStartVblank();
        PresentLog.swapStart();
    }

    @Guarded("FramePacer.swapHoldGuard")
    private static void holdSwap() {
        if (!FramePacer.holding() || FrameStamps.renderFrameNo < 0) return;
        int fps = PerformanceSettings.getLockFPS();
        int cap = PerformanceSettings.instance.isFramerateUncapped() ? 0 : fps;
        if (cap <= 0) return;
        long period = 1_000_000_000L / cap, start = FrameStamps.renderFrameStartNs, now = System.nanoTime();
        long ready = FramePacer.readySample(start, now);   // stamps this frame; the glFlush below submits the stamp
        long w = FramePacer.holdWaitNs(now, start, period, cap, FramePacer.swapLearner, FramePacer.swapConfig, ready);
        if (w > 0) {
            org.lwjgl.opengl.GL11.glFlush();   // the GPU works on the frame while its swap is held
            FramePacer.waitPrecise(w, DeliveryPatches::serveInputRequest);
        }
    }

    /** Display.swapBuffers exit (render thread). */
    public static void onSwapEnd() {
        if (!Threads.render()) return;
        glSwap();
        spanUpload();
        Telemetry.onSwap();
        PresentLog.swapEnd();
        if (FramePacer.reflexSleepGuard.on) FramePacer.onSwap(PresentLog.lastSwapNs);
        DisplayPolicy.onSwapEndVblank(PresentLog.lastSwapNs);
        GpuQueue.afterSwap();
        if (DisplayPolicy.capsGuard.on || DisplayPolicy.vrrGuard.on || Quality.guard.on) DisplayPolicy.updateRefresh(System.nanoTime());
        if (RenderPrewarm.on) RenderPrewarm.afterSwap();
        GpuPatches.onSwapDone();
    }

    @Guarded(value = "GlCounts.guard", check = true)
    private static void glSwap() { GlCounts.swap(); GlStats.tick(); GlShadow.invalidate(); }

    @Guarded(value = "Spans.guard", check = true)
    private static void spanUpload() {
        long[] c = GlCounts.last();
        long bytes = c[GlCounts.BUFDATA_BYTES] + c[GlCounts.SUBDATA_BYTES] + c[GlCounts.MAP_BYTES];
        Spans.upload(bytes, FrameStamps.renderFrameStartNs, System.nanoTime());
    }

    // ---- DisplayPolicy adapters (caps, vsync, borderlessFullscreen) ----

    /** PerformanceSettings.getLockFPS exit: the cap the game runs at. */
    public static int capLockFps(int stock) { return DisplayPolicy.capLockFps(stock); }

    /** PerformanceSettings.isFramerateUncapped exit: a cap applied by DisplayPolicy means not uncapped. */
    public static boolean capUncapped(boolean stock) { return DisplayPolicy.capUncapped(stock); }

    /** Core.addFakeOptionsForWriting entry / exit: the options file gets the game's own cap. */
    public static void onOptionsWriteStart() { DisplayPolicy.saving = true; }

    public static void onOptionsWriteEnd() { DisplayPolicy.saving = false; }

    /** Display.setVSyncEnabled exit (the thread with the GL context): vsyncAdaptive. */
    public static void onVsyncSet(boolean enabled) { DisplayPolicy.onVsyncSet(enabled); }

    /** Display.setDisplayModeAndFullscreenInternal exit (render thread). */
    public static void onDisplayModeSet(boolean fullscreen) { DisplayPolicy.onDisplayModeSet(fullscreen); }

    /** Display.isFullscreen exit: the window made fullscreen by borderlessFullscreen is still borderless to the game. */
    public static boolean reportFullscreen(boolean stock) { return DisplayPolicy.reportFullscreen(stock); }

    @Patch(className = "zombie.GameWindow", methodName = "mainThreadStep")
    @Uses({"present", "slackWork"})
    public static class Step {
        @Patch.OnEnter
        public static void enter() { onMainThreadStep(); }
    }

    // anything queued for the main thread wakes the limiter, so callers that wait for it are not held a frame
    @Patch(className = "zombie.MainThread", methodName = "invokeOnMainThread")
    @Uses({"present"})
    public static class InvokeWake {
        @Patch.OnEnter
        public static void enter() { onMainQueue(); }
    }

    @Patch(className = "zombie.MainThread", methodName = "invokeQueryOnMainThread")
    @Uses({"present"})
    public static class QueryWake {
        @Patch.OnEnter
        public static void enter() { onMainQueue(); }
    }

    @Patch(className = "zombie.MainThread", methodName = "queueInvokeOnMainThread")
    @Uses({"present"})
    public static class QueueWake {
        @Patch.OnEnter
        public static void enter() { onMainQueue(); }
    }

    @Patch(className = "zombie.core.SpriteRenderer", methodName = "pushFrameDown")
    @Uses({"present"})
    public static class Push {
        @Patch.OnEnter
        public static void enter() { onPush(); }
    }

    @Patch(className = "zombie.core.SpriteRenderer", methodName = "acquireStateForRendering")
    @Uses({"present", "bakes"})
    public static class Acquire {
        @Patch.OnEnter
        public static void enter() { onAcquireEnter(); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.Return Object state) { onAcquire(state); }
    }

    @Patch(className = "zombie.input.GameKeyboard", methodName = "update")
    @Uses({"present"})
    public static class KeyboardUpdate {
        @Patch.OnEnter
        public static void enter() { onKeyboardUpdate(); }
    }

    @Patch(className = "zombie.core.input.Input", methodName = "updateGameThread")
    @Uses({"present"})
    public static class ControllerUpdate {
        @Patch.OnEnter
        public static void enter(@Patch.This zombie.core.input.Input self) { onControllerUpdate(self); }

        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() { onControllerUpdated(); }
    }

    @Patch(className = "zombie.core.Core", methodName = "saveOptions")
    @Uses({"present"})
    public static class SaveOptions {
        @Patch.OnEnter
        public static void enter() { Quality.beforeSave(); }

        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() { Quality.afterSave(); }
    }

    @Patch(className = "zombie.input.ControllerStateCache", methodName = "swap")
    @Uses({"present"})
    public static class ControllerSwap {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter() { return controllerSwapped(); }
    }

    @Patch(className = "zombie.input.KeyboardStateCache", methodName = "swap")
    @Uses({"present"})
    public static class KeyboardSwap {
        @Patch.OnEnter
        public static void enter() { onInputSwap(); }
    }

    @Patch(className = "zombie.input.MouseStateCache", methodName = "swap")
    @Uses({"present"})
    public static class MouseSwap {
        @Patch.OnEnter
        public static void enter() { onInputSwap(); }
    }

    @Patch(className = "zombie.core.opengl.RenderThread", methodName = "flushInvokeQueue")
    @Uses({"present", "corePlacement"})
    public static class RenderFlush {
        @Patch.OnEnter
        public static void enter() { onRenderFlush(); }
    }

    @Patch(className = "zombie.MainThread", methodName = "flushInvokeQueue")   // @dev-begin
    @Uses({"present"})
    public static class MainFlush {
        @Patch.OnEnter
        public static void enter() { InvokeQueueStats.sample(InvokeQueueStats.MAIN); }
    }   // @dev-end

    @Patch(className = "zombie.input.KeyboardState", methodName = "poll")
    @Uses({"present"})
    public static class KeyboardPolled {
        @Patch.OnEnter
        public static void enter(@Patch.This Object state) { onKeyboardPolled(state); }
    }

    @Patch(className = "zombie.input.Mouse", methodName = "renderCursorTexture")
    @Uses({"present"})
    public static class CursorRecord {
        @Patch.OnEnter
        public static void enter() { onCursorRecordStart(); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { onCursorRecordEnd(); }
    }

    @Patch(className = "zombie.input.Mouse", methodName = "isRightDelay")
    @Uses({"present"})
    public static class RightDelay {
        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) boolean ret) { ret = aimDelay(ret); }
    }

    @Patch(className = "zombie.core.SpriteRenderer", methodName = "postRender")
    @Uses({"present", "bakes", "power", "telemetryLevel"})
    public static class PostRender {
        @Patch.OnEnter
        public static void enter() { onPostRenderStart(); }
    }

    // the game's own wake-up for a waiting render thread also ends renderIdleWait's park
    @Patch(className = "zombie.core.SpriteRenderer", methodName = "notifyRenderStateQueue")
    @Uses({"present"})
    public static class SpriteNotify {
        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { onRenderNotify(); }
    }

    @Patch(className = "zombie.core.opengl.RenderThread", methodName = "notifyRenderStateQueue")
    @Uses({"present"})
    public static class RenderNotify {
        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { onRenderNotify(); }
    }

    // a thread that wants the GL context waits for RenderThread.m_contextLock, which renderIdleWait's park
    // holds; waking the park first lets the render thread finish its pass and release the lock, as the spin does
    @Patch(className = "zombie.core.opengl.RenderThread", methodName = "acquireContextReentrant")
    @Uses({"present"})
    public static class ContextWake {
        @Patch.OnEnter
        public static void enter() { onRenderNotify(); }
    }

    @Patch(className = "zombie.gameStates.IngameState", methodName = "enter")
    @Uses({"present"})
    public static class WorldEnter {
        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { onWorldEnter(); }
    }

    @Patch(className = "zombie.core.Core", methodName = "addFakeOptionsForWriting")
    @Uses({"present"})
    public static class OptionsWrite {
        @Patch.OnEnter
        public static void enter() { onOptionsWriteStart(); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { onOptionsWriteEnd(); }
    }

    @Patch(className = "zombie.core.PerformanceSettings", methodName = "getLockFPS")
    @Uses({"present"})
    public static class LockFps {
        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) int ret) { ret = capLockFps(ret); }
    }

    @Patch(className = "zombie.core.PerformanceSettings", methodName = "isFramerateUncapped")
    @Uses({"present"})
    public static class Uncapped {
        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) boolean ret) { ret = capUncapped(ret); }
    }

    @Patch(className = "org.lwjglx.opengl.Display", methodName = "setVSyncEnabled")
    @Uses({"present"})
    public static class Vsync {
        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.Argument(0) boolean enabled) { onVsyncSet(enabled); }
    }

    @Patch(className = "org.lwjglx.opengl.Display", methodName = "setDisplayModeAndFullscreenInternal")
    @Uses({"present", "glCounters", "vrr"})
    public static class DisplayModeSet {
        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.Argument(1) boolean fullscreen) { onDisplayModeSet(fullscreen); }
    }

    @Patch(className = "org.lwjglx.opengl.Display", methodName = "isFullscreen")
    @Uses({"present"})
    public static class IsFullscreen {
        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) boolean ret) { ret = reportFullscreen(ret); }
    }

    @Patch(className = "org.lwjglx.opengl.Display", methodName = "swapBuffers")
    @Uses({"present", "gpu", "bakes", "power", "glCounters", "telemetryLevel", "spikeSpans", "characters", "gpuStats", "shaderBinaryCache", "vrr"})
    @On(Threads.Kind.RENDER)
    public static class Swap {
        @Patch.OnEnter
        public static void enter() { onSwapStart(); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { onSwapEnd(); }
    }

    // zombieFirstSightSprite (Plan 34 Z-SIGHT): the clothing composite of a model, built on the render thread in the frame it is first drawn.
    @Patch(className = "zombie.core.skinnedmodel.model.ModelInstanceTextureCreator", methodName = "render")
    @Uses({"characters"})
    @On(Threads.Kind.RENDER)
    public static class Composite {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.This Object self) {
            ZombieSight.t0 = 0;
            if (!ZombieSight.guard.on || !Threads.render()) return false;
            if (ZombieSight.hold(self)) return true;
            ZombieSight.t0 = System.nanoTime();
            return false;
        }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.This Object self) {
            long t0 = ZombieSight.t0;
            ZombieSight.t0 = 0;
            if (t0 != 0 && ZombieSight.guard.on) ZombieSight.done(self, System.nanoTime() - t0);
        }
    }

    // zombieFirstSightSprite: a reset model instance goes back to the pool, so what it wore is forgotten.
    @Patch(className = "zombie.core.skinnedmodel.model.ModelInstance", methodName = "reset")
    @Uses({"characters"})
    public static class CompositeReset {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { ZombieSight.forget(self); }
    }

    // devCompositeCensus counts and compositeReuse serves; both combine overloads match, only the command list one is used.
    // A texture served from the cache skips the draw; the exit then returns it. The census sees the call either way.
    @Patch(className = "zombie.core.textures.TextureCombiner", methodName = "combine")
    @Uses({"devCompositeCensus", "bakes"})
    @On(Threads.Kind.RENDER)
    public static class CompositeBlend {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object commands, @Patch.Local("r") zombie.core.textures.Texture r) {
            CompositeCensus.before(commands);   // @dev
            r = (zombie.core.textures.Texture) CompositeReuse.serve(commands);
            return r != null;
        }

        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Return(readOnly = false) zombie.core.textures.Texture ret, @Patch.Local("r") zombie.core.textures.Texture r) {
            if (r != null) { ret = r; return; }
            CompositeCensus.after(ret);   // @dev
            CompositeReuse.built(ret);
        }
    }

    // compositeReuse and itemTexKept: a texture one of them keeps is not given back to the game's pool, whoever asks (Viewpoint draws and returns item pictures itself).
    @Patch(className = "zombie.core.textures.TextureCombiner", methodName = "releaseTexture")
    @Uses({"bakes", "itemTexKept"})
    @On(Threads.Kind.ANY)
    public static class CompositeRelease {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) zombie.core.textures.Texture texture) { return ItemTexCache.isOwned(texture) || CompositeReuse.swallow(texture); }
    }
}
