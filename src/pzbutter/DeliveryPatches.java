package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;

import me.zed_0xff.zombie_buddy.Patch;
import org.lwjgl.PointerBuffer;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWNativeGLX;
import org.lwjgl.glfw.GLFWNativeX11;
import org.lwjgl.glfw.GLFWVidMode;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLXNVDelayBeforeSwap;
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

    private static VarHandle currentTime, accumulator;
    private static boolean bound;

    /** GameWindow.mainThreadStep entry (game thread, between frames too). */
    public static void onMainThreadStep() {
        if (!LimiterSleep.guard.on && !Reflex.sleepGuard.on && !SlackWork.guard.on) return;
        try {
            if (!bound) {   // GameWindow is loaded by now; binding at mod load would load it early
                currentTime = Game.staticLong(GameWindow.class, "currentTime");
                accumulator = Game.staticLong(GameWindow.class, "accumulator");
                bound = true;
            }
            if (currentTime == null || accumulator == null) { LimiterSleep.guard.on = false; return; }
            int fps = PerformanceSettings.getLockFPS();
            if (!LimiterSleep.active(PerformanceSettings.instance.isFramerateUncapped(), fps)) { SlackWork.uncapped(); return; }
            long period = 1_000_000_000L / fps;
            long now = System.nanoTime();
            if (SlackWork.guard.on) {   // the step deadline is when the accumulator reaches the period
                try { SlackWork.run(now + period - (long) accumulator.get() - (now - (long) currentTime.get()), period); }
                catch (Throwable t) { SlackWork.guard.fail(t); }
                now = System.nanoTime();
            }
            long s = LimiterSleep.sleepNanos(now, (long) currentTime.get(), (long) accumulator.get(),
                period, LimiterSleep.SPIN_NS);
            long extra = Reflex.sleepGuard.on ? Reflex.take(s, period) : 0;   // asked while the limiter waits too: that is the free idle
            if (LimiterSleep.guard.on && s > 0) { LimiterSleep.park(s); return; }
            if (extra > 0) LimiterSleep.park(Math.min(extra, period));
        } catch (Throwable t) { LimiterSleep.guard.fail(t); }
    }

    /** GameWindow.frameStep exit (game thread), after FrameClock.exit. */
    public static void onFrameEnd() { ChunkDump.tick(); PresentLog.tick(); SlackWork.frameEnd(); if (LuaTick.guard.on) try { LuaTick.frameEnd(System.nanoTime()); } catch (Throwable t) { LuaTick.guard.fail(t); } }

    // ---- input (InputLatch) ----

    private static VarHandle kbCache, mouseCache, kbLock, mouseLock, keyDown, mouseButtons, wheel;
    private static MethodHandle kbPolling, mousePolling;
    private static volatile boolean inputBound;
    private static long lastKeyboardReadPollNs = -1;   // poll time of the state GameKeyboard.update read
    private static final boolean[] keysBefore = new boolean[256], buttonsBefore = new boolean[16];

    private static boolean bindInput() {
        if (!inputBound) {
            kbCache = Game.staticField(GameKeyboard.class, "s_keyboardStateCache", KeyboardStateCache.class);
            mouseCache = Game.staticField(zombie.input.Mouse.class, "s_mouseStateCache", MouseStateCache.class);
            kbLock = Game.field(KeyboardStateCache.class, "lock", Object.class);
            mouseLock = Game.field(MouseStateCache.class, "lock", Object.class);
            keyDown = Game.field(KeyboardState.class, "keyDownStates", boolean[].class);
            mouseButtons = Game.field(MouseState.class, "buttonDownStates", boolean[].class);
            wheel = Game.field(MouseState.class, "wheelDelta", int.class);
            kbPolling = Game.method(KeyboardStateCache.class, "getStatePolling", MethodType.methodType(KeyboardState.class));
            mousePolling = Game.method(MouseStateCache.class, "getStatePolling", MethodType.methodType(MouseState.class));
            inputBound = true;
        }
        boolean ok = kbCache != null && mouseCache != null && kbLock != null && mouseLock != null && keyDown != null
            && mouseButtons != null && wheel != null && kbPolling != null && mousePolling != null;
        if (!ok) InputLatch.guard.on = false;
        return ok;
    }

    private static VarHandle rendererStates;
    private static boolean gateBound;

    /** Binds SpriteRenderer.states; a failure switches only the gate off. */
    private static boolean bindGate() {
        if (!gateBound) {
            gateBound = true;
            rendererStates = Game.field(SpriteRenderer.class, "states", zombie.core.sprite.SpriteRendererStates.class);
            if (rendererStates == null) { InputLatch.gate = false; Log.say("frameStartGate off: states field not found"); }
        }
        return rendererStates != null;
    }

    private static boolean readySlotTaken() {
        return ((zombie.core.sprite.SpriteRendererStates) rendererStates.get(SpriteRenderer.instance)).getReady() != null;
    }

    /** frameStep entry, before FrameClock.enter (game thread): frameStartGate. */
    public static void onFrameGate() {
        if (!InputLatch.guard.on || !InputLatch.gate) return;
        try {
            long want = FrameClock.frameNo, prevStart = FrameClock.frameStartNs;
            if (want <= 0 || prevStart == 0 || !bindGate()) return;
            int fps = PerformanceSettings.getLockFPS();
            long period = PerformanceSettings.instance.isFramerateUncapped() || fps <= 0
                ? Math.min(Parker.MAX_NS, (long) (FrameClock.intervalMs * 1e6)) : 1_000_000_000L / fps;
            long w;
            while ((w = InputLatch.gateWaitNs(System.nanoTime(), readySlotTaken(), prevStart, period)) > 0)
                InputLatch.waitShown.park(w);
        } catch (Throwable t) { InputLatch.guard.fail(t); }
    }

    /** frameStep entry, after FrameClock.enter (game thread): the input age of this frame. */
    public static void onFrameStarted() {
        if (!InputLatch.guard.on || !FrameStamps.guard.on) return;
        try { FrameStamps.pendingInputAgeNs = InputLatch.ageFrom(lastKeyboardReadPollNs, FrameClock.frameStartNs); }
        catch (Throwable t) { InputLatch.guard.fail(t); }
    }

    /** GameKeyboard.update entry (game thread): keyboardFresh swaps first; remember which state update reads. */
    public static void onKeyboardUpdate() {
        if (!InputLatch.guard.on) return;
        try {
            if (!bindInput()) return;
            KeyboardStateCache c = (KeyboardStateCache) kbCache.get();
            if (InputLatch.fresh) c.swap();
            lastKeyboardReadPollNs = InputLatch.pollTimeOf(c.getState());
        } catch (Throwable t) { InputLatch.guard.fail(t); }
    }

    /** KeyboardStateCache.swap / MouseStateCache.swap entry (game thread): inputLatch's fresh poll, once a frame. */
    public static void onInputSwap() {
        if (!InputLatch.guard.on || !InputLatch.latch) return;
        try {
            if (!InputLatch.wantPoll(FrameClock.frameNo)) return;
            SpriteRenderer.instance.notifyRenderStateQueue();   // wakes a render thread waiting for a frame
            SwapHold.wakeForRequest();                          // or one sitting in the swap hold
            int fps = PerformanceSettings.getLockFPS();
            boolean uncapped = PerformanceSettings.instance.isFramerateUncapped() || fps <= 0;
            InputLatch.awaitServed(InputLatch.waitBoundNs(uncapped ? 0 : 1_000_000_000L / fps));
        } catch (Throwable t) { InputLatch.guard.fail(t); }
    }

    /** RenderThread.flushInvokeQueue entry (render thread, every loop pass and every wake while waiting). */
    public static void onRenderFlush() {
        if (Cores.guard.on) try { Cores.pinOnce(); } catch (Throwable t) { Cores.guard.fail(t); }
        try {
            if (!InputLatch.guard.on || !InputLatch.latch || !InputLatch.pending()) return;
            serveInputRequest();
        } catch (Throwable t) { InputLatch.guard.fail(t); }
    }

    /** Render thread: pump events and re-poll keyboard and mouse (merged), then mark the request served. */
    static void serveInputRequest() {
        try {
            if (!bindInput()) return;
            Display.processMessages();
            KeyboardStateCache kc = (KeyboardStateCache) kbCache.get();
            synchronized (kbLock.get(kc)) {
                KeyboardState s = (KeyboardState) kbPolling.invoke(kc);
                boolean[] a = (boolean[]) keyDown.get(s);
                boolean again = InputLatch.shouldRepoll(s.wasPolled(), true) && a != null;
                if (again) System.arraycopy(a, 0, keysBefore, 0, Math.min(a.length, keysBefore.length));
                s.poll();
                if (again) InputLatch.mergeDown((boolean[]) keyDown.get(s), keysBefore);
            }
            MouseStateCache mc = (MouseStateCache) mouseCache.get();
            synchronized (mouseLock.get(mc)) {
                MouseState s = (MouseState) mousePolling.invoke(mc);
                boolean[] b = (boolean[]) mouseButtons.get(s);
                boolean again = InputLatch.shouldRepoll(s.wasPolled(), true) && b != null;
                int wheelBefore = (int) wheel.get(s);
                if (again) System.arraycopy(b, 0, buttonsBefore, 0, Math.min(b.length, buttonsBefore.length));
                s.poll();
                if (again) {
                    InputLatch.mergeDown((boolean[]) mouseButtons.get(s), buttonsBefore);
                    wheel.set(s, InputLatch.mergeWheel(wheelBefore, (int) wheel.get(s)));
                }
            }
        } catch (Throwable t) { InputLatch.guard.fail(t); }
        finally { InputLatch.markServed(); }
    }

    /** KeyboardState.poll entry (render thread): when this state's input was read. */
    public static void onKeyboardPolled(Object state) {
        if (!InputLatch.guard.on) return;
        try { InputLatch.notePoll(state, System.nanoTime()); } catch (Throwable t) { InputLatch.guard.fail(t); }
    }

    /** MainThread.invokeOnMainThread / invokeQueryOnMainThread / queueInvokeOnMainThread entry (any thread). */
    public static void onMainQueue() { try { LimiterSleep.wake(); } catch (Throwable t) { LimiterSleep.guard.fail(t); } }

    /** IngameState.enter exit / exit entry (game thread): reflexBoost. */
    public static void onWorldEnter() { Reflex.enterWorld(); }

    /** One world-exit reset: a throw here must not skip the others (stale per-world state would carry into the next world). */
    private static void quiet(Runnable r) { try { r.run(); } catch (Throwable t) { /* optimisation only */ } }

    public static void onWorldExit() { quiet(ChunkSlack::reset); quiet(DrawRecorder::report); quiet(InputLatch::report); quiet(LuaZombie::reportReadSkip); quiet(CenterFirst::reset); quiet(JoinSteps::reset); quiet(ChunkDump::reset); quiet(LightQueue::reset); quiet(ZoomRetain::reset); quiet(TreeLazy::reset); quiet(WindGate::reset); quiet(PuddleCache::reset); quiet(RenderPrep::reset); quiet(AtlasBatch::reset); quiet(RenderPrewarm::reset); try { SlackWork.reset(); } catch (Throwable t) { SlackWork.guard.fail(t); } try { Reflex.exitWorld(); } catch (Throwable t) { Reflex.boostGuard.fail(t); } Quality.onMainMenu(); MemoryCare.onWorldExit(); quiet(ChunkSave::report); quiet(PathCase::report); quiet(MeshFree::report); quiet(LoaderMips::report); quiet(TexDiskCache::report); }

    /** SpriteRenderer.pushFrameDown entry (game thread). */
    public static void onPush() {
        if (!FrameStamps.guard.on) return;
        try { FrameStamps.onPush(SpriteRenderer.instance.getPopulatingState()); }
        catch (Throwable t) { FrameStamps.guard.fail(t); }
    }

    /** SpriteRenderer.acquireStateForRendering exit (render thread), with the state it returns. */
    public static void onAcquireEnter() {
        try { InputLatch.renderIdle(true); } catch (Throwable t) { InputLatch.guard.fail(t); }
        if (VblankLock.frameGuard.on && VblankLock.guard.on && !VblankLock.waited) try {
            VblankLock.waited = true;
            int hz = Caps.refreshHz;
            long oml = OmlSync.ok ? OmlSync.lastVblankNs() : 0;
            long w = VblankLock.frameWaitNs(System.nanoTime(), oml > 0 ? oml : PresentLog.lastSwapEndNs, hz > 0 ? 1_000_000_000L / hz : 0, VblankLock.releaseWindowNs);
            if (w > 0) SwapHold.waitPrecise(w);
        } catch (Throwable t) { VblankLock.frameGuard.fail(t); }
    }

    public static void onAcquire(Object state) {
        if (state != null) InputLatch.renderIdle(false);   // null: still waiting for a frame, so still idle
        if (state == null) {
            if (RenderIdle.guard.on) try { RenderIdle.park(RenderIdle.WAIT_NS); } catch (Throwable t) { RenderIdle.guard.fail(t); }
            return;
        }
        if (GpuTimer.renderMode) GpuTimer.renderBegin(System.nanoTime());
        if (Reflex.sleepGuard.on) try { Reflex.onIssue(); } catch (Throwable t) { Reflex.sleepGuard.fail(t); }
        if (VblankLock.frameGuard.on) VblankLock.releaseNs = System.nanoTime();
        if (!FrameStamps.guard.on) return;
        try { FrameStamps.onAcquire(state); }
        catch (Throwable t) { FrameStamps.guard.fail(t); }
    }

    /** SpriteRenderer.postRender entry (render thread): the cursor move. */
    public static void onPostRenderStart() {
        if (Telemetry.guard.on) try { Telemetry.postRender(); } catch (Throwable t) { Telemetry.guard.fail(t); }
        GpuPatches.onRenderFrameStart();
        if (CursorLatch.guard.on) moveCursor();
    }

    // ---- cursorLatch, aimHoldMs ----

    private static int cursorSpritesBefore = -1;
    private static final double[] cursorX = new double[1], cursorY = new double[1];
    private static VarHandle timeRightPressed;
    private static boolean aimBound;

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

    private static void moveCursor() {
        try {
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
        } catch (Throwable t) { CursorLatch.guard.fail(t); }
    }

    /** Mouse.isRightDelay exit: the hold before aiming, from aimHoldMs. */
    public static boolean aimDelay(boolean stock) {
        if (!AimHold.guard.on) return stock;
        try {
            if (!aimBound) { aimBound = true; timeRightPressed = Game.staticField(zombie.input.Mouse.class, "timeRightPressed", float.class); }
            if (timeRightPressed == null) { AimHold.guard.on = false; return stock; }
            boolean[] b = zombie.input.Mouse.buttonDownStates, ui = zombie.input.Mouse.uiCaptured;
            return AimHold.delayed(ui != null && ui.length > 1 && ui[1], b != null && b.length > 1 && b[1],
                (float) timeRightPressed.get(), AimHold.holdMs);
        } catch (Throwable t) { AimHold.guard.fail(t); return stock; }
    }

    /** SpriteRenderer / RenderThread notifyRenderStateQueue exit (any thread). */
    public static void onRenderNotify() {
        try { RenderIdle.wake(); } catch (Throwable t) { RenderIdle.guard.fail(t); }
        try { InputLatch.waitShown.wake(); } catch (Throwable t) { InputLatch.guard.fail(t); }
    }

    /** Display.swapBuffers entry (render thread): GPU queue limit, the hold, then the swap timing. */
    public static void onSwapStart() {
        Thread me = Thread.currentThread();
        if (PresentLog.renderThread == null) PresentLog.renderThread = me;
        else if (PresentLog.renderThread != me) return;
        if (Telemetry.guard.on) try { Telemetry.swapBegin(); } catch (Throwable t) { Telemetry.guard.fail(t); }
        if (GpuTimer.renderMode) GpuTimer.renderEnd(System.nanoTime());   // before the queue wait and the holds
        if (BakeFence.guard.on) try { BakeFence.swapStart(); } catch (Throwable t) { BakeFence.guard.fail(t); }
        GpuPatches.onSwapBegin();
        if (GpuQueue.guard.on) try { GpuQueue.beforeSwap(); } catch (Throwable t) { GpuQueue.guard.fail(t); }
        if (AtlasBatch.flushOn) AtlasBatch.settle();
        if (SwapHold.guard.on) holdSwap();
        if (VblankLock.frameGuard.on && VblankLock.releaseNs > 0) try {   // release -> here is what the frame lock has to leave before the flip
            long p95 = VblankLock.releaseLearner.add(System.nanoTime() - VblankLock.releaseNs, -1);   // -1 until 20 are seen
            if (p95 > 0) VblankLock.releaseWindowNs = p95 + VblankLock.FRAME_MARGIN_NS;
            VblankLock.releaseNs = 0;
        } catch (Throwable t) { VblankLock.frameGuard.fail(t); }
        if (VblankLock.guard.on) vblankWait();
        if (!PresentLog.guard.on) return;
        try { PresentLog.swapStart(); } catch (Throwable t) { PresentLog.guard.fail(t); }
    }

    private static void holdSwap() {
        try {
            if (!SwapHold.holding() || FrameStamps.renderFrameNo < 0) return;
            int fps = PerformanceSettings.getLockFPS();
            int cap = PerformanceSettings.instance.isFramerateUncapped() ? 0 : fps;
            if (cap <= 0) return;
            long period = 1_000_000_000L / cap, start = FrameStamps.renderFrameStartNs, now = System.nanoTime();
            long ready = SwapHold.readySample(start, now);   // stamps this frame; the glFlush below submits the stamp
            long w = SwapHold.holdWaitNs(now, start, period, cap, SwapHold.learner, SwapHold.config, ready);
            if (w > 0) {
                org.lwjgl.opengl.GL11.glFlush();   // the GPU works on the frame while its swap is held
                SwapHold.waitPrecise(w);
            }
        } catch (Throwable t) { SwapHold.guard.fail(t); }
    }

    /** Display.swapBuffers exit (render thread). */
    public static void onSwapEnd() {
        if (!Threads.render()) return;
        if (GlCounts.guard.on) try { GlCounts.swap(); GlStats.tick(); GlShadow.invalidate(); } catch (Throwable t) { GlCounts.guard.fail(t); }
        if (Spans.guard.on) try {
            long[] c = GlCounts.last();
            long bytes = c[GlCounts.BUFDATA_BYTES] + c[GlCounts.SUBDATA_BYTES] + c[GlCounts.MAP_BYTES];
            Spans.upload(bytes, FrameStamps.renderFrameStartNs, System.nanoTime());
        } catch (Throwable t) { Spans.guard.fail(t); }
        if (Telemetry.guard.on) try { Telemetry.onSwap(); } catch (Throwable t) { Telemetry.guard.fail(t); }
        if (PresentLog.guard.on) try { PresentLog.swapEnd(); } catch (Throwable t) { PresentLog.guard.fail(t); }
        VblankLock.waited = false;
        if (Reflex.sleepGuard.on) Reflex.onSwap(PresentLog.lastSwapNs);
        if (VblankLock.guard.on) {
            long ewma = Reflex.ewma(VblankLock.smoothedSwapNs, PresentLog.lastSwapNs);
            VblankLock.smoothedSwapNs = VblankLock.learner.add(PresentLog.lastSwapNs, ewma);   // p95 of the last 120 swaps once 20 are seen
        }
        if (GpuQueue.guard.on) try { GpuQueue.afterSwap(); } catch (Throwable t) { GpuQueue.guard.fail(t); }
        if (Caps.guard.on || Vrr.guard.on || Quality.guard.on) updateRefresh();   // the governor's budget needs it too
        if (RenderPrewarm.on) RenderPrewarm.afterSwap();
        GpuPatches.onSwapDone();
    }

    // ---- vblankLock ----

    private static long glxDisplay, glxDrawable, wglDc;
    private static boolean vblankChecked, vblankWgl;

    private static void vblankWait() {
        try {
            if (!vblankChecked) {
                vblankChecked = true;
                int platform = GLFW.glfwGetPlatform();
                boolean ext = false;
                if (platform == GLFW.GLFW_PLATFORM_X11) {
                    long dpy = GLFWNativeX11.glfwGetX11Display();
                    ext = dpy != 0 && GL.createCapabilitiesGLX(dpy).GLX_NV_delay_before_swap;
                    if (ext) { glxDisplay = dpy; glxDrawable = GLFWNativeGLX.glfwGetGLXWindow(Display.getWindow()); if (VblankLock.frameGuard.on) OmlSync.init(dpy, glxDrawable); }
                } else if (platform == GLFW.GLFW_PLATFORM_WIN32) {   // Proton: Wine's WGL_NV_delay_before_swap
                    ext = GL.createCapabilitiesWGL().WGL_NV_delay_before_swap;
                    wglDc = ext ? org.lwjgl.opengl.WGL.wglGetCurrentDC() : 0;
                    ext = ext && wglDc != 0;
                    vblankWgl = true;
                }
                if (!VblankLock.available(ext, platform, GLFW.GLFW_PLATFORM_X11, GLFW.GLFW_PLATFORM_WIN32)) {
                    VblankLock.guard.on = false;
                    Log.say("vblankLock off: needs GLFW on X11 or Win32 and the delay-before-swap extension (GLX_NV / WGL_NV)");
                    return;
                }
                Log.say("vblankLock: " + (vblankWgl ? "wglDelayBeforeSwapNV" : "glXDelayBeforeSwapNV"));
            }
            if (!vsyncOn()) return;
            float seconds = VblankLock.seconds(VblankLock.smoothedSwapNs);
            if (vblankWgl) org.lwjgl.opengl.WGLNVDelayBeforeSwap.wglDelayBeforeSwapNV(wglDc, seconds);
            else GLXNVDelayBeforeSwap.glXDelayBeforeSwapNV(glxDisplay, glxDrawable, seconds);
        } catch (Throwable t) { VblankLock.guard.fail(t); }
    }

    // ---- caps (Caps) ----

    private static VarHandle lockFpsField, uncappedField, vsyncField;
    private static volatile boolean capsBound;
    private static long lastRefreshNs;

    private static void bindCaps() {
        if (capsBound) return;
        lockFpsField = Game.staticField(PerformanceSettings.class, "lockFps", int.class);
        uncappedField = Game.staticField(PerformanceSettings.class, "uncappedFps", boolean.class);
        vsyncField = Game.staticField(Display.class, "vsyncEnabled", boolean.class);
        capsBound = true;
    }

    private static boolean vsyncOn() {
        bindCaps();
        return vsyncField != null && (boolean) vsyncField.get();
    }

    private static int capNow() {
        bindCaps();
        if (lockFpsField == null || uncappedField == null || vsyncField == null) { Caps.guard.on = false; return 0; }
        return Caps.capFor((int) lockFpsField.get(), (boolean) uncappedField.get(), Caps.refreshHz,
            Caps.vrrCap && Boolean.TRUE.equals(Vrr.active()), (boolean) vsyncField.get(), Caps.reflex, Caps.reflexCapFps);
    }

    /** PerformanceSettings.getLockFPS exit: the cap the game runs at. */
    public static int capLockFps(int stock) {
        if (!Caps.guard.on || Caps.saving) return stock;
        try { return Caps.overrideFps(stock, capNow(), Caps.saving); }
        catch (Throwable t) { Caps.guard.fail(t); return stock; }
    }

    /** PerformanceSettings.isFramerateUncapped exit: a cap applied by Caps means not uncapped. */
    public static boolean capUncapped(boolean stock) {
        if (!Caps.guard.on || !stock || Caps.saving) return stock;
        try { return Caps.overrideUncapped(stock, capNow(), Caps.saving); }
        catch (Throwable t) { Caps.guard.fail(t); return stock; }
    }

    /** Core.addFakeOptionsForWriting entry / exit: the options file gets the game's own cap. */
    public static void onOptionsWriteStart() { Caps.saving = true; }

    public static void onOptionsWriteEnd() { Caps.saving = false; }

    /** The status line goes out once; render thread only. */
    private static boolean vsyncSaid;

    /** Display.setVSyncEnabled exit (the thread with the GL context): vsyncAdaptive. */
    public static void onVsyncSet(boolean enabled) {
        if (!Caps.guard.on || !Caps.adaptive) return;
        try {
            boolean tear = GLFW.glfwExtensionSupported("GLX_EXT_swap_control_tear") || GLFW.glfwExtensionSupported("WGL_EXT_swap_control_tear");
            if (enabled && !vsyncSaid) {
                vsyncSaid = true;
                Log.say(tear ? "vsyncAdaptive: active, swap interval -1" : "vsyncAdaptive: no swap_control_tear, swap interval stays 1");
            }
            if (Caps.swapInterval(enabled, true, tear) == -1) GLFW.glfwSwapInterval(-1);
        } catch (Throwable t) { Caps.guard.fail(t); }
    }

    /** Render thread, at most once a second: the refresh rate and rectangle of the window's monitor. */
    private static void updateRefresh() {
        long now = System.nanoTime();
        if (lastRefreshNs != 0 && now - lastRefreshNs < 1_000_000_000L) return;
        lastRefreshNs = now;
        try {
            PointerBuffer mons = GLFW.glfwGetMonitors();
            if (mons == null) return;
            int n = mons.remaining();
            long[] ids = new long[n];
            int[][] rects = new int[n][];
            int[] px = new int[1], py = new int[1];
            for (int i = 0; i < n; i++) {
                ids[i] = mons.get(mons.position() + i);
                GLFW.glfwGetMonitorPos(ids[i], px, py);
                GLFWVidMode v = GLFW.glfwGetVideoMode(ids[i]);
                rects[i] = v == null ? new int[4] : new int[] {px[0], py[0], v.width(), v.height()};
            }
            int i = Caps.monitorAt(rects, Display.getX() + Display.getWidth() / 2, Display.getY() + Display.getHeight() / 2);
            windowMonitor = i >= 0 ? ids[i] : GLFW.glfwGetPrimaryMonitor();
            GLFWVidMode v = GLFW.glfwGetVideoMode(windowMonitor);
            if (v != null) Caps.refreshHz = v.refreshRate();
            Caps.monitorRect = i >= 0 ? rects[i] : null;
            if (Vrr.guard.on && refreshCount++ % 5 == 0) {
                Vrr.update(Caps.monitorRect, Caps.refreshHz);
                applyFullscreenWindow(Core.getInstance().isFullScreen());
                replaceOffOrigin();
            }
        } catch (Throwable t) { Caps.guard.fail(t); }
    }

    private static long windowMonitor;
    private static int refreshCount;

    // ---- borderlessFullscreen (Vrr) ----

    /** Display.setDisplayModeAndFullscreenInternal exit (render thread). */
    public static void onDisplayModeSet(boolean fullscreen) {
        if (GlCounts.guard.on) GlPatches.onInvalidate();
        if (!Vrr.guard.on) return;
        try {
            boolean wanted = Vrr.wantFullscreenWindow(Vrr.fullscreenWindow, Vrr.active(), Display.isBorderlessWindow(), fullscreen);
            if (Vrr.wantDetach(Vrr.fullscreenWindowApplied, wanted)) detachFullscreenWindow();   // a mode change: back to a plain window first
        } catch (Throwable t) { Vrr.guard.fail(t); }
        Vrr.fullscreenWindowApplied = false;
        bypassSet = false;
        applyFullscreenWindow(fullscreen);
    }

    private static final int[] savedRect = new int[4];
    private static boolean bypassSet;

    private static void detachFullscreenWindow() {
        long w = Display.getWindow();
        GLFW.glfwSetWindowMonitor(w, 0L, savedRect[0], savedRect[1], savedRect[2], savedRect[3], GLFW.GLFW_DONT_CARE);
        GLFW.glfwSetWindowAttrib(w, GLFW.GLFW_AUTO_ICONIFY, GLFW.GLFW_TRUE);
        Vrr.fullscreenWindowApplied = false;
        Log.say("borderlessFullscreen: the window is a plain window again");
    }

    private static void applyFullscreenWindow(boolean fullscreen) {
        try {
            if (Vrr.fullscreenWindowApplied
                || !Vrr.wantFullscreenWindow(Vrr.fullscreenWindow, Vrr.active(), Display.isBorderlessWindow(), fullscreen)) return;
            long m = windowMonitor != 0 ? windowMonitor : GLFW.glfwGetPrimaryMonitor();
            GLFWVidMode v = GLFW.glfwGetVideoMode(m);
            if (v == null) return;
            // a GLFW fullscreen window iconifies on focus loss by default; a borderless window must not
            GLFW.glfwSetWindowAttrib(Display.getWindow(), GLFW.GLFW_AUTO_ICONIFY, GLFW.GLFW_FALSE);
            if (Settings.flag("borderlessBypass") && GLFW.glfwGetPlatform() == GLFW.GLFW_PLATFORM_X11) {   // F7 Beat: no mode switch, only the hint
                if (!bypassSet) {
                    bypassSet = X11Hint.setBypass(GLFWNativeX11.glfwGetX11Display(), GLFWNativeX11.glfwGetX11Window(Display.getWindow()), true);
                    Log.say(bypassSet ? "borderlessFullscreen: compositor bypass hint set, the window stays a plain borderless window" : "borderlessFullscreen: the bypass hint could not be set");
                }
                return;
            }
            int[] x = new int[1], y = new int[1], ww = new int[1], hh = new int[1];
            GLFW.glfwGetWindowPos(Display.getWindow(), x, y);
            GLFW.glfwGetWindowSize(Display.getWindow(), ww, hh);
            savedRect[0] = x[0]; savedRect[1] = y[0]; savedRect[2] = ww[0]; savedRect[3] = hh[0];
            GLFW.glfwSetWindowMonitor(Display.getWindow(), m, 0, 0, v.width(), v.height(), v.refreshRate());
            Vrr.fullscreenWindowApplied = true;
            Log.say("borderlessFullscreen: fullscreen window at " + v.width() + "x" + v.height() + "@" + v.refreshRate());
        } catch (Throwable t) { Vrr.guard.fail(t); }
    }

    /** A borderless window the desktop moved off its monitor's origin goes back to it (rate-limited by updateRefresh's second). */
    private static void replaceOffOrigin() {
        try {
            if (!Vrr.guard.on || Vrr.fullscreenWindowApplied || !Display.isBorderlessWindow() || Caps.monitorRect == null) return;
            int[] x = new int[1], y = new int[1];
            GLFW.glfwGetWindowPos(Display.getWindow(), x, y);
            int[] r = Caps.monitorRect;
            if (Vrr.offOrigin(x[0], y[0], r[0], r[1])) GLFW.glfwSetWindowPos(Display.getWindow(), r[0], r[1]);
        } catch (Throwable t) { Vrr.guard.fail(t); }
    }

    /** Display.isFullscreen exit: the window made fullscreen by borderlessFullscreen is still borderless to the game. */
    public static boolean reportFullscreen(boolean stock) { return stock && !Vrr.fullscreenWindowApplied; }

    @Patch(className = "zombie.GameWindow", methodName = "mainThreadStep")
    @Uses({"limiterSleep", "reflexSleep", "slackWork"})
    public static class Step {
        @Patch.OnEnter
        public static void enter() { onMainThreadStep(); }
    }

    // anything queued for the main thread wakes the limiter, so callers that wait for it are not held a frame
    @Patch(className = "zombie.MainThread", methodName = "invokeOnMainThread")
    @Uses({"limiterSleep", "reflexSleep"})
    public static class InvokeWake {
        @Patch.OnEnter
        public static void enter() { onMainQueue(); }
    }

    @Patch(className = "zombie.MainThread", methodName = "invokeQueryOnMainThread")
    @Uses({"limiterSleep", "reflexSleep"})
    public static class QueryWake {
        @Patch.OnEnter
        public static void enter() { onMainQueue(); }
    }

    @Patch(className = "zombie.MainThread", methodName = "queueInvokeOnMainThread")
    @Uses({"limiterSleep", "reflexSleep"})
    public static class QueueWake {
        @Patch.OnEnter
        public static void enter() { onMainQueue(); }
    }

    @Patch(className = "zombie.core.SpriteRenderer", methodName = "pushFrameDown")
    @Uses({"frameStartGate", "presentPacing", "cursorLatch", "driveLookSmooth", "reflexSleep"})
    public static class Push {
        @Patch.OnEnter
        public static void enter() { onPush(); }
    }

    @Patch(className = "zombie.core.SpriteRenderer", methodName = "acquireStateForRendering")
    @Uses({"renderIdleWait", "frameStartGate", "vblankLockFrame", "presentPacing", "cursorLatch", "driveLookSmooth", "bakeBudgetAdaptive", "reflexSleep"})
    public static class Acquire {
        @Patch.OnEnter
        public static void enter() { onAcquireEnter(); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.Return Object state) { onAcquire(state); }
    }

    @Patch(className = "zombie.input.GameKeyboard", methodName = "update")
    @Uses({"inputLatch", "keyboardFresh", "frameStartGate"})
    public static class KeyboardUpdate {
        @Patch.OnEnter
        public static void enter() { onKeyboardUpdate(); }
    }

    @Patch(className = "zombie.input.KeyboardStateCache", methodName = "swap")
    @Uses({"inputLatch"})
    public static class KeyboardSwap {
        @Patch.OnEnter
        public static void enter() { onInputSwap(); }
    }

    @Patch(className = "zombie.input.MouseStateCache", methodName = "swap")
    @Uses({"inputLatch"})
    public static class MouseSwap {
        @Patch.OnEnter
        public static void enter() { onInputSwap(); }
    }

    @Patch(className = "zombie.core.opengl.RenderThread", methodName = "flushInvokeQueue")
    @Uses({"inputLatch"})
    public static class RenderFlush {
        @Patch.OnEnter
        public static void enter() { onRenderFlush(); }
    }

    @Patch(className = "zombie.input.KeyboardState", methodName = "poll")
    @Uses({"inputLatch", "keyboardFresh", "frameStartGate"})
    public static class KeyboardPolled {
        @Patch.OnEnter
        public static void enter(@Patch.This Object state) { onKeyboardPolled(state); }
    }

    @Patch(className = "zombie.input.Mouse", methodName = "renderCursorTexture")
    @Uses({"cursorLatch"})
    public static class CursorRecord {
        @Patch.OnEnter
        public static void enter() { onCursorRecordStart(); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { onCursorRecordEnd(); }
    }

    @Patch(className = "zombie.input.Mouse", methodName = "isRightDelay")
    @Uses({"aimHoldMs"})
    public static class RightDelay {
        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) boolean ret) { ret = aimDelay(ret); }
    }

    @Patch(className = "zombie.core.SpriteRenderer", methodName = "postRender")
    @Uses({"cursorLatch", "bakeBudgetGpu", "bakeBudgetPriced", "gpuPstate", "gpuPstateCtx"})
    public static class PostRender {
        @Patch.OnEnter
        public static void enter() { onPostRenderStart(); }
    }

    // the game's own wake-up for a waiting render thread also ends renderIdleWait's park
    @Patch(className = "zombie.core.SpriteRenderer", methodName = "notifyRenderStateQueue")
    @Uses({"renderIdleWait"})
    public static class SpriteNotify {
        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { onRenderNotify(); }
    }

    @Patch(className = "zombie.core.opengl.RenderThread", methodName = "notifyRenderStateQueue")
    @Uses({"renderIdleWait"})
    public static class RenderNotify {
        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { onRenderNotify(); }
    }

    // a thread that wants the GL context waits for RenderThread.m_contextLock, which renderIdleWait's park
    // holds; waking the park first lets the render thread finish its pass and release the lock, as the spin does
    @Patch(className = "zombie.core.opengl.RenderThread", methodName = "acquireContextReentrant")
    @Uses({"renderIdleWait"})
    public static class ContextWake {
        @Patch.OnEnter
        public static void enter() { onRenderNotify(); }
    }

    @Patch(className = "zombie.gameStates.IngameState", methodName = "enter")
    @Uses({"reflexBoost"})
    public static class WorldEnter {
        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { onWorldEnter(); }
    }

    @Patch(className = "zombie.gameStates.IngameState", methodName = "exit")
    @Uses({"reflexBoost", "qualityGovernor", "slackWork", "softHeapAdaptive", "gcForced"})
    public static class WorldExit {
        @Patch.OnEnter
        public static void enter() { onWorldExit(); }
    }

    @Patch(className = "zombie.core.Core", methodName = "addFakeOptionsForWriting")
    @Uses({"vrrCap", "reflexSleep", "vsyncAdaptive"})
    public static class OptionsWrite {
        @Patch.OnEnter
        public static void enter() { onOptionsWriteStart(); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { onOptionsWriteEnd(); }
    }

    @Patch(className = "zombie.core.PerformanceSettings", methodName = "getLockFPS")
    @Uses({"vrrCap", "reflexSleep", "vsyncAdaptive"})
    public static class LockFps {
        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) int ret) { ret = capLockFps(ret); }
    }

    @Patch(className = "zombie.core.PerformanceSettings", methodName = "isFramerateUncapped")
    @Uses({"vrrCap", "reflexSleep", "vsyncAdaptive"})
    public static class Uncapped {
        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) boolean ret) { ret = capUncapped(ret); }
    }

    @Patch(className = "org.lwjglx.opengl.Display", methodName = "setVSyncEnabled")
    @Uses({"vsyncAdaptive"})
    public static class Vsync {
        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.Argument(0) boolean enabled) { onVsyncSet(enabled); }
    }

    @Patch(className = "org.lwjglx.opengl.Display", methodName = "setDisplayModeAndFullscreenInternal")
    @Uses({"borderlessFullscreen", "glCounters"})
    public static class DisplayModeSet {
        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit(@Patch.Argument(1) boolean fullscreen) { onDisplayModeSet(fullscreen); }
    }

    @Patch(className = "org.lwjglx.opengl.Display", methodName = "isFullscreen")
    @Uses({"borderlessFullscreen"})
    public static class IsFullscreen {
        @Patch.OnExit
        public static void exit(@Patch.Return(readOnly = false) boolean ret) { ret = reportFullscreen(ret); }
    }

    @Patch(className = "org.lwjglx.opengl.Display", methodName = "swapBuffers")
    @Uses({"gpuMaxFrames", "gpuWaitAfterSwap", "presentPacing", "vblankLock", "frameStartGate", "reflexSleep", "vrrCap", "vsyncAdaptive", "vrr", "borderlessFullscreen", "persistentVbo", "bakeNoSync", "bakeBudgetGpu", "bakeBudgetAdaptive", "bakeBudgetFence", "bakeBudgetPriced", "gpuPstate", "glCounters", "telemetryLevel", "spikeSpans", "renderPrewarm", "driveLookSmooth"})
    @On(Threads.Kind.RENDER)
    public static class Swap {
        @Patch.OnEnter
        public static void enter() { onSwapStart(); }

        @Patch.OnExit(onThrowable = Throwable.class, suppress = Throwable.class)
        public static void exit() { onSwapEnd(); }
    }

    // zombieFirstSightSprite (Plan 34 Z-SIGHT): the clothing composite of a model, built on the render thread in the frame it is first drawn.
    @Patch(className = "zombie.core.skinnedmodel.model.ModelInstanceTextureCreator", methodName = "render")
    @Uses({"zombieFirstSightSprite"})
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
    @Uses({"zombieFirstSightSprite"})
    public static class CompositeReset {
        @Patch.OnEnter
        public static void enter(@Patch.This Object self) { ZombieSight.forget(self); }
    }

    // devCompositeCensus counts and compositeReuse serves; both combine overloads match, only the command list one is used.
    // A texture served from the cache skips the draw; the exit then returns it. The census sees the call either way.
    @Patch(className = "zombie.core.textures.TextureCombiner", methodName = "combine")
    @Uses({"devCompositeCensus", "compositeReuse"})
    @On(Threads.Kind.RENDER)
    public static class CompositeBlend {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object commands, @Patch.Local("r") zombie.core.textures.Texture r) {
            CompositeCensus.before(commands);
            r = (zombie.core.textures.Texture) CompositeReuse.serve(commands);
            return r != null;
        }

        @Patch.OnExit(suppress = Throwable.class)
        public static void exit(@Patch.Return(readOnly = false) zombie.core.textures.Texture ret, @Patch.Local("r") zombie.core.textures.Texture r) {
            if (r != null) { ret = r; return; }
            CompositeCensus.after(ret);
            CompositeReuse.built(ret);
        }
    }

    // compositeReuse: a texture the cache owns is not given back to the game's pool while another blend still shares it.
    @Patch(className = "zombie.core.textures.TextureCombiner", methodName = "releaseTexture")
    @Uses({"compositeReuse"})
    @On(Threads.Kind.ANY)
    public static class CompositeRelease {
        @Patch.OnEnter(skipOn = true)
        public static boolean enter(@Patch.Argument(0) Object texture) { return CompositeReuse.swallow(texture); }
    }
}
