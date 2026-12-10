package pzbutter;

import java.io.File;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.lwjgl.PointerBuffer;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWNativeGLX;
import org.lwjgl.glfw.GLFWNativeX11;
import org.lwjgl.glfw.GLFWVidMode;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLXNVDelayBeforeSwap;
import org.lwjgl.opengl.WGL;
import org.lwjgl.opengl.WGLNVDelayBeforeSwap;
import org.lwjglx.opengl.Display;
import zombie.core.Core;
import zombie.core.PerformanceSettings;

import static java.lang.foreign.ValueLayout.ADDRESS;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import static java.lang.foreign.ValueLayout.JAVA_LONG;

/**
 * Unified display policy (SPEC 3.8, 3.12): owns the single set of PerformanceSettings/Display cap VarHandles
 * (shared by DeliveryPatches and ClockPatches), monitor refresh polling, VRR probe + borderlessFullscreen
 * transitions, adaptive vsync swap interval, and vblankLock / vblankLockFrame delay-before-swap behind one
 * narrow {@link DisplayPort} seam at the LWJGL/GLX/WGL/libdrm edge.
 */
final class DisplayPolicy {
    private DisplayPolicy() {}

    static final int PLATFORM_X11 = GLFW.GLFW_PLATFORM_X11, PLATFORM_WIN32 = GLFW.GLFW_PLATFORM_WIN32;

    record Monitor(long handle, int x, int y, int width, int height, int refreshHz) {
        int[] rect() { return new int[] {x, y, width, height}; }
    }

    record WindowRect(int x, int y, int width, int height) {}

    /** Seam at the LWJGL / GLX / WGL / libdrm / X11 display boundary. */
    interface DisplayPort {
        Monitor[] monitors();
        long primaryMonitor();
        Monitor monitorMode(long handle);
        WindowRect windowRect();
        boolean isBorderlessWindow();
        boolean isFullscreen();
        boolean extensionSupported(String name);
        void swapInterval(int interval);
        int platform();
        boolean initDelayBeforeSwap(int platform, boolean wantOmlSync);
        void delayBeforeSwap(float seconds);
        long lastOmlVblankNs();
        void setAutoIconify(boolean on);
        boolean setX11Bypass();
        void setWindowMonitor(long monitor, int x, int y, int w, int h, int refreshHz);
        void setWindowPos(int x, int y);
        int[][] probeDrm();
    }

    private static final DisplayPort LIVE_PORT = new DisplayPort() {
        private long glxDisplay, glxDrawable, wglDc;
        private boolean wgl;

        @Override public Monitor[] monitors() {
            PointerBuffer mons = GLFW.glfwGetMonitors();
            if (mons == null) return null;
            int n = mons.remaining();
            Monitor[] out = new Monitor[n];
            int[] px = new int[1], py = new int[1];
            for (int i = 0; i < n; i++) {
                long id = mons.get(mons.position() + i);
                GLFW.glfwGetMonitorPos(id, px, py);
                GLFWVidMode v = GLFW.glfwGetVideoMode(id);
                out[i] = v == null ? new Monitor(id, 0, 0, 0, 0, 0)
                    : new Monitor(id, px[0], py[0], v.width(), v.height(), v.refreshRate());
            }
            return out;
        }

        @Override public long primaryMonitor() { return GLFW.glfwGetPrimaryMonitor(); }

        @Override public Monitor monitorMode(long handle) {
            GLFWVidMode v = GLFW.glfwGetVideoMode(handle);
            return v == null ? null : new Monitor(handle, 0, 0, v.width(), v.height(), v.refreshRate());
        }

        @Override public WindowRect windowRect() {
            int[] x = new int[1], y = new int[1], w = new int[1], h = new int[1];
            long win = Display.getWindow();
            GLFW.glfwGetWindowPos(win, x, y);
            GLFW.glfwGetWindowSize(win, w, h);
            return new WindowRect(x[0], y[0], w[0], h[0]);
        }

        @Override public boolean isBorderlessWindow() { return Display.isBorderlessWindow(); }
        @Override public boolean isFullscreen() { return Core.getInstance().isFullScreen(); }
        @Override public boolean extensionSupported(String name) { return GLFW.glfwExtensionSupported(name); }
        @Override public void swapInterval(int interval) { GLFW.glfwSwapInterval(interval); }
        @Override public int platform() { return GLFW.glfwGetPlatform(); }

        @Override public boolean initDelayBeforeSwap(int platform, boolean wantOmlSync) {
            wgl = false;
            if (platform == PLATFORM_X11) {
                long dpy = GLFWNativeX11.glfwGetX11Display();
                boolean ext = dpy != 0 && GL.createCapabilitiesGLX(dpy).GLX_NV_delay_before_swap;
                if (ext) {
                    glxDisplay = dpy;
                    glxDrawable = GLFWNativeGLX.glfwGetGLXWindow(Display.getWindow());
                    if (wantOmlSync) OmlSync.init(dpy, glxDrawable);
                }
                return ext;
            }
            if (platform == PLATFORM_WIN32) {   // Proton: Wine's WGL_NV_delay_before_swap
                boolean ext = GL.createCapabilitiesWGL().WGL_NV_delay_before_swap;
                wglDc = ext ? WGL.wglGetCurrentDC() : 0;
                wgl = true;
                return ext && wglDc != 0;
            }
            return false;
        }

        @Override public void delayBeforeSwap(float seconds) {
            if (wgl) WGLNVDelayBeforeSwap.wglDelayBeforeSwapNV(wglDc, seconds);
            else GLXNVDelayBeforeSwap.glXDelayBeforeSwapNV(glxDisplay, glxDrawable, seconds);
        }

        @Override public long lastOmlVblankNs() { return OmlSync.ok ? OmlSync.lastVblankNs() : 0; }
        @Override public void setAutoIconify(boolean on) { GLFW.glfwSetWindowAttrib(Display.getWindow(), GLFW.GLFW_AUTO_ICONIFY, on ? GLFW.GLFW_TRUE : GLFW.GLFW_FALSE); }
        @Override public boolean setX11Bypass() { return X11Hint.setBypass(GLFWNativeX11.glfwGetX11Display(), GLFWNativeX11.glfwGetX11Window(Display.getWindow()), true); }
        @Override public void setWindowMonitor(long monitor, int x, int y, int w, int h, int refreshHz) { GLFW.glfwSetWindowMonitor(Display.getWindow(), monitor, x, y, w, h, refreshHz); }
        @Override public void setWindowPos(int x, int y) { GLFW.glfwSetWindowPos(Display.getWindow(), x, y); }
        @Override public int[][] probeDrm() { return probeDrmLib("libdrm.so.2"); }
    };

    static volatile DisplayPort port = LIVE_PORT;

    // ---- Shared cap VarHandles (PerformanceSettings + Display) ----

    private static VarHandle lockFpsField, uncappedField, vsyncField;
    private static volatile boolean capsBound;

    static boolean bindCaps() {
        if (!capsBound) {
            lockFpsField = Game.staticField(PerformanceSettings.class, "lockFps", int.class);
            uncappedField = Game.staticField(PerformanceSettings.class, "uncappedFps", boolean.class);
            vsyncField = Game.staticField(Display.class, "vsyncEnabled", boolean.class);
            capsBound = true;
        }
        return lockFpsField != null && uncappedField != null && vsyncField != null;
    }

    static int rawLockFps() { return bindCaps() ? (int) lockFpsField.get() : 0; }
    static boolean rawUncapped() { return bindCaps() && (boolean) uncappedField.get(); }
    static boolean vsyncEnabled() { return bindCaps() && (boolean) vsyncField.get(); }

    // ---- Caps, VRR, borderlessFullscreen, vblankLock state ----

    static final Guard capsGuard = new Guard("frame caps");
    static final Guard vrrGuard = new Guard("vrr");
    static final Guard vblankGuard = new Guard("vblankLock");
    static final Guard vblankFrameGuard = new Guard("vblankLockFrame");

    static volatile boolean vrrCap, reflex, adaptive;
    static final class Cfg { static final int REFLEX_CAP_FPS = Settings.num("reflexCapFps"); }
    static volatile int refreshHz;
    static volatile int[] monitorRect;
    static volatile boolean saving;

    static volatile String vrrMode = "off", fullscreenWindow = "off";
    static volatile Boolean probed;
    static volatile boolean fullscreenWindowApplied;

    static final long VBLANK_MARGIN_NS = 500_000L, FRAME_MARGIN_NS = 1_000_000L;
    static volatile long smoothedSwapNs;
    static final VblankLearner vblankLearner = new VblankLearner();
    static final VblankLearner releaseLearner = new VblankLearner();
    static volatile long releaseWindowNs;
    static boolean vblankWaited;
    static long vblankReleaseNs;

    private static final AtomicBoolean probing = new AtomicBoolean();
    private static boolean vsyncSaid, vblankChecked, bypassSet;
    private static long lastRefreshNs, windowMonitor;
    private static int refreshCount;
    private static final int[] savedRect = new int[4];

    static void init() {
        vrrMode = Settings.mode("vrr");
        fullscreenWindow = Settings.mode("borderlessFullscreen");
        vrrGuard.on = !vrrMode.equals("off") || !fullscreenWindow.equals("off");

        vrrCap = Settings.flag("vrrCap");
        reflex = Settings.flag("reflexSleep");
        adaptive = Settings.flag("vsyncAdaptive");
        capsGuard.on = vrrCap || reflex || adaptive;

        vblankGuard.arm();
        vblankFrameGuard.arm();
        if (vblankGuard.on) PresentLog.guard.on = true;
        releaseLearner.reset();
        releaseWindowNs = 0;
        vblankWaited = false;
        vblankReleaseNs = 0;
    }

    static void resetForTest() {
        port = LIVE_PORT;
        capsGuard.on = vrrGuard.on = vblankGuard.on = vblankFrameGuard.on = false;
        vrrCap = reflex = adaptive = saving = false;
        refreshHz = 0;
        monitorRect = null;
        vrrMode = fullscreenWindow = "off";
        probed = null;
        fullscreenWindowApplied = false;
        smoothedSwapNs = 0;
        vblankLearner.reset();
        releaseLearner.reset();
        releaseWindowNs = 0;
        vblankWaited = false;
        vblankReleaseNs = 0;
        vsyncSaid = vblankChecked = bypassSet = false;
        lastRefreshNs = windowMonitor = 0;
        refreshCount = 0;
        java.util.Arrays.fill(savedRect, 0);
        probing.set(false);
    }

    // ---- Caps & swap interval ----

    static int vrrCapFps(int hz) { return (hz * 3600 - hz * hz) / 3600; }

    static int overrideFps(int stock, int cap, boolean isSaving) { return isSaving || cap <= 0 ? stock : cap; }

    static boolean overrideUncapped(boolean stock, int cap, boolean isSaving) { return isSaving || cap <= 0 ? stock : false; }

    /** The cap to use instead of the game's, or 0 to keep the game's. */
    static int capFor(int lockFps, boolean uncapped, int hz, boolean vrrOn, boolean vsyncOn, boolean reflexOn, int reflexCapFps) {
        if (hz <= 0) return 0;
        if (vrrOn) {
            int c = vrrCapFps(hz);
            if (uncapped || lockFps > hz) return c;
        }
        if (reflexOn && vsyncOn) {
            int c = reflexCapFps > 0 ? reflexCapFps : vrrCapFps(hz);
            if (uncapped || lockFps > c) return c;
        }
        return 0;
    }

    static int capNow() {
        if (!bindCaps()) { capsGuard.on = false; return 0; }
        return capFor((int) lockFpsField.get(), (boolean) uncappedField.get(), refreshHz,
            vrrCap && Boolean.TRUE.equals(vrrActive()), (boolean) vsyncField.get(), reflex, Cfg.REFLEX_CAP_FPS);
    }

    static int capLockFps(int stock) {
        if (!capsGuard.on || saving) return stock;
        try { return overrideFps(stock, capNow(), saving); }
        catch (Throwable t) { capsGuard.fail(t); return stock; }
    }

    static boolean capUncapped(boolean stock) {
        if (!capsGuard.on || !stock || saving) return stock;
        try { return overrideUncapped(stock, capNow(), saving); }
        catch (Throwable t) { capsGuard.fail(t); return stock; }
    }

    static int swapInterval(boolean vsync, boolean adapt, boolean tearSupported) {
        if (!vsync) return 0;
        return adapt && tearSupported ? -1 : 1;
    }

    static void onVsyncSet(boolean enabled) {
        if (!capsGuard.on || !adaptive) return;
        try {
            DisplayPort p = port;
            boolean tear = p.extensionSupported("GLX_EXT_swap_control_tear") || p.extensionSupported("WGL_EXT_swap_control_tear");
            if (enabled && !vsyncSaid) {
                vsyncSaid = true;
                Log.say(tear ? "vsyncAdaptive: active, swap interval -1" : "vsyncAdaptive: no swap_control_tear, swap interval stays 1");
            }
            if (swapInterval(enabled, true, tear) == -1) p.swapInterval(-1);
        } catch (Throwable t) { capsGuard.fail(t); }
    }

    /** The index of the rectangle {x, y, w, h} that holds (cx, cy), or -1. */
    static int monitorAt(int[][] rects, int cx, int cy) {
        for (int i = 0; i < rects.length; i++) {
            int[] r = rects[i];
            if (cx >= r[0] && cx < r[0] + r[2] && cy >= r[1] && cy < r[1] + r[3]) return i;
        }
        return -1;
    }

    /** Render thread, at most once a second: refresh rate, monitor rectangle, VRR probe, and borderless enforcement. */
    static void updateRefresh(long nowNs) {
        if (lastRefreshNs != 0 && nowNs - lastRefreshNs < 1_000_000_000L) return;
        lastRefreshNs = nowNs;
        try {
            DisplayPort p = port;
            Monitor[] mons = p.monitors();
            if (mons == null) return;
            int[][] rects = new int[mons.length][];
            for (int i = 0; i < mons.length; i++) rects[i] = mons[i].rect();
            WindowRect w = p == LIVE_PORT
                ? new WindowRect(Display.getX(), Display.getY(), Display.getWidth(), Display.getHeight())
                : p.windowRect();
            int idx = monitorAt(rects, w.x() + w.width() / 2, w.y() + w.height() / 2);
            windowMonitor = idx >= 0 ? mons[idx].handle() : p.primaryMonitor();
            Monitor mode = idx >= 0 ? mons[idx] : p.monitorMode(windowMonitor);
            if (mode != null && mode.refreshHz() > 0) refreshHz = mode.refreshHz();
            monitorRect = idx >= 0 ? rects[idx] : null;
            if (vrrGuard.on && refreshCount++ % 5 == 0) {
                updateVrr(monitorRect, refreshHz);
                applyFullscreenWindow(p.isFullscreen());
                replaceOffOrigin();
            }
        } catch (Throwable t) { capsGuard.fail(t); }
    }

    // ---- VRR & borderlessFullscreen ----

    static Boolean vrrActive() { return vrrResolve(vrrMode, probed); }

    static Boolean vrrResolve(String mode, Boolean probe) {
        switch (mode) {
            case "on": return Boolean.TRUE;
            case "auto": return probe;
            default: return Boolean.FALSE;
        }
    }

    /** outputs: {w, h, refresh, vrr_capable, VRR_ENABLED}. VRR for the monitor of that size and refresh, or null. */
    static Boolean vrrPick(int[][] outputs, int w, int h, int hz) {
        Boolean found = null;
        boolean any = false;
        for (int[] o : outputs) {
            if (o[0] != w || o[1] != h) continue;
            if (hz > 0 && o[2] > 0 && Math.abs(o[2] - hz) > 1) continue;
            boolean v = o[3] != 0 && o[4] != 0;
            if (any && found != v) return null;
            any = true;
            found = v;
        }
        return found;
    }

    static String vrrDescribe(int[][] outputs, int w, int h, int hz) {
        StringBuilder b = new StringBuilder("window ").append(w).append('x').append(h).append('@').append(hz).append("; ");
        if (outputs == null) return b.append("libdrm not readable").toString();
        b.append("outputs");
        for (int i = 0; i < outputs.length; i++) {
            int[] o = outputs[i];
            b.append(i == 0 ? " " : ", ").append(o[0]).append('x').append(o[1]).append('@').append(o[2])
                .append(" capable=").append(o[3]).append(" enabled=").append(o[4]);
        }
        return b.toString();
    }

    static boolean wantFullscreenWindow(String mode, Boolean vrr, boolean borderless, boolean fullscreen) {
        if (!borderless || fullscreen) return false;
        return mode.equals("on") || mode.equals("auto") && Boolean.TRUE.equals(vrr);
    }

    static boolean wantDetach(boolean applied, boolean wanted) { return applied && !wanted; }

    static boolean offOrigin(int winX, int winY, int monX, int monY) { return winX != monX || winY != monY; }

    /** Render thread: triggers an asynchronous libdrm VRR probe (at most one in flight). */
    static void updateVrr(int[] rect, int hz) {
        if (!vrrMode.equals("auto") || rect == null || !probing.compareAndSet(false, true)) return;
        DisplayPort p = port;
        Thread t = Threads.daemon(() -> {
            try {
                int[][] o = p.probeDrm();
                Boolean v = o == null ? null : vrrPick(o, rect[2], rect[3], hz);
                if (v != probed) Log.say("vrr: " + (v == null ? "unknown" : v ? "active" : "not active")
                    + " (" + vrrDescribe(o, rect[2], rect[3], hz) + ")");
                probed = v;
            } catch (Throwable e) {
                probed = null;
            } finally {
                probing.set(false);
            }
        }, "PZButter vrr probe");
        t.start();
    }

    static void onDisplayModeSet(boolean fullscreen) {
        if (GlCounts.guard.on) GlPatches.onInvalidate();
        if (!vrrGuard.on) return;
        try {
            boolean wanted = wantFullscreenWindow(fullscreenWindow, vrrActive(), port.isBorderlessWindow(), fullscreen);
            if (wantDetach(fullscreenWindowApplied, wanted)) detachFullscreenWindow();
        } catch (Throwable t) { vrrGuard.fail(t); }
        fullscreenWindowApplied = false;
        bypassSet = false;
        applyFullscreenWindow(fullscreen);
    }

    private static void detachFullscreenWindow() {
        DisplayPort p = port;
        p.setWindowMonitor(0L, savedRect[0], savedRect[1], savedRect[2], savedRect[3], GLFW.GLFW_DONT_CARE);
        p.setAutoIconify(true);
        fullscreenWindowApplied = false;
        Log.say("borderlessFullscreen: the window is a plain window again");
    }

    @Guarded("vrrGuard")
    static void applyFullscreenWindow(boolean fullscreen) {
        DisplayPort p = port;
        if (fullscreenWindowApplied
            || !wantFullscreenWindow(fullscreenWindow, vrrActive(), p.isBorderlessWindow(), fullscreen)) return;
        long m = windowMonitor != 0 ? windowMonitor : p.primaryMonitor();
        Monitor v = p.monitorMode(m);
        if (v == null) return;
        p.setAutoIconify(false);
        if (Settings.flag("borderlessBypass") && p.platform() == PLATFORM_X11) {
            if (!bypassSet) {
                bypassSet = p.setX11Bypass();
                Log.say(bypassSet ? "borderlessFullscreen: compositor bypass hint set, the window stays a plain borderless window"
                    : "borderlessFullscreen: the bypass hint could not be set");
            }
            return;
        }
        WindowRect wr = p.windowRect();
        savedRect[0] = wr.x(); savedRect[1] = wr.y(); savedRect[2] = wr.width(); savedRect[3] = wr.height();
        p.setWindowMonitor(m, 0, 0, v.width(), v.height(), v.refreshHz());
        fullscreenWindowApplied = true;
        Log.say("borderlessFullscreen: fullscreen window at " + v.width() + "x" + v.height() + "@" + v.refreshHz());
    }

    @Guarded("vrrGuard")
    static void replaceOffOrigin() {
        DisplayPort p = port;
        if (!vrrGuard.on || fullscreenWindowApplied || !p.isBorderlessWindow() || monitorRect == null) return;
        WindowRect wr = p.windowRect();
        int[] r = monitorRect;
        if (offOrigin(wr.x(), wr.y(), r[0], r[1])) p.setWindowPos(r[0], r[1]);
    }

    static boolean reportFullscreen(boolean stock) { return stock && !fullscreenWindowApplied; }

    // ---- vblankLock & vblankLockFrame ----

    static boolean vblankAvailable(boolean hasExtension, int platform, int x11Platform, int win32Platform) {
        return hasExtension && (platform == x11Platform || platform == win32Platform);
    }

    static float vblankSeconds(long swapNs) { return (swapNs + VBLANK_MARGIN_NS) / 1e9f; }

    static long vblankFrameWaitNs(long nowNs, long anchorNs, long periodNs, long windowNs) {
        if (periodNs <= 0 || windowNs <= 0 || anchorNs <= 0) return 0;
        long w = OmlSync.nextVblank(anchorNs, nowNs, periodNs) - windowNs - nowNs;
        return w > 0 && w < periodNs ? w : 0;
    }

    /** Render thread: vblankLockFrame wait before acquiring a frame state. */
    static void onAcquireEnter(Runnable serveInput) {
        if (!vblankFrameGuard.on || !vblankGuard.on || vblankWaited) return;
        try {
            vblankWaited = true;
            int hz = refreshHz;
            long oml = port.lastOmlVblankNs();
            long w = vblankFrameWaitNs(System.nanoTime(), oml > 0 ? oml : PresentLog.lastSwapEndNs,
                hz > 0 ? 1_000_000_000L / hz : 0, releaseWindowNs);
            if (w > 0) FramePacer.waitPrecise(w, serveInput);
        } catch (Throwable t) { vblankFrameGuard.fail(t); }
    }

    static void onAcquireGotState() {
        if (vblankFrameGuard.on) vblankReleaseNs = System.nanoTime();
    }

    /** Render thread, before Display.swapBuffers: learns release->swap window and executes delay-before-swap. */
    static void onSwapStartVblank() {
        if (vblankFrameGuard.on && vblankReleaseNs > 0) try {
            long p95 = releaseLearner.add(System.nanoTime() - vblankReleaseNs, -1);
            if (p95 > 0) releaseWindowNs = p95 + FRAME_MARGIN_NS;
            vblankReleaseNs = 0;
        } catch (Throwable t) { vblankFrameGuard.fail(t); }
        if (vblankGuard.on) vblankWait();
    }

    @Guarded("vblankGuard")
    private static void vblankWait() {
        vblankWait(vsyncEnabled());
    }

    @Guarded("vblankGuard")
    static void vblankWait(boolean vsyncOn) {
        DisplayPort p = port;
        if (!vblankChecked) {
            vblankChecked = true;
            int platform = p.platform();
            boolean ext = (platform == PLATFORM_X11 || platform == PLATFORM_WIN32)
                && p.initDelayBeforeSwap(platform, vblankFrameGuard.on);
            if (!vblankAvailable(ext, platform, PLATFORM_X11, PLATFORM_WIN32)) {
                vblankGuard.on = false;
                Log.say("vblankLock off: needs GLFW on X11 or Win32 and the delay-before-swap extension (GLX_NV / WGL_NV)");
                return;
            }
            Log.say("vblankLock: " + (platform == PLATFORM_WIN32 ? "wglDelayBeforeSwapNV" : "glXDelayBeforeSwapNV"));
        }
        if (!vsyncOn) return;
        p.delayBeforeSwap(vblankSeconds(smoothedSwapNs));
    }

    /** Render thread, after Display.swapBuffers: updates swap-duration p95. */
    static void onSwapEndVblank(long lastSwapNs) {
        vblankWaited = false;
        if (vblankGuard.on) {
            long ewma = FramePacer.ewma(smoothedSwapNs, lastSwapNs);
            smoothedSwapNs = vblankLearner.add(lastSwapNs, ewma);
        }
    }

    /** The newest 120 swap durations; answers their 95th percentile once 20 are in. */
    static final class VblankLearner {
        static final int SIZE = 128, WINDOW = 120, MIN = 20;
        private final long[] ring = new long[SIZE];
        private long count;

        long add(long swapNs, long smoothedNs) {
            ring[(int) (count++ & (SIZE - 1))] = swapNs;
            if (count < MIN) return smoothedNs;
            int n = (int) Math.min(count, WINDOW);
            long[] a = new long[n];
            for (int i = 0; i < n; i++) a[i] = ring[(int) ((count - 1 - i) & (SIZE - 1))];
            java.util.Arrays.sort(a);
            return a[(int) Math.ceil(0.95 * n) - 1];
        }

        void reset() { count = 0; }
    }

    // ---- libdrm VRR probe (Linux) ----

    private static final int OBJ_CRTC = 0xcccccccc, OBJ_CONNECTOR = 0xc0c0c0c0, O_RDONLY_CLOEXEC = 0x80000;
    private static String handlesLib;
    private static MethodHandle open, close;
    private static Drm drm;

    /** Every connected output of every /dev/dri/card*, or null when libdrm can't be used. Handles are built once. */
    static synchronized int[][] probeDrmLib(String lib) {
        try {
            if (!lib.equals(handlesLib)) {
                Linker l = Linker.nativeLinker();
                SymbolLookup d = SymbolLookup.libraryLookup(lib, Arena.global());
                SymbolLookup libc = l.defaultLookup();
                open = l.downcallHandle(libc.find("open").orElseThrow(), FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT));
                close = l.downcallHandle(libc.find("close").orElseThrow(), FunctionDescriptor.of(JAVA_INT, JAVA_INT));
                drm = new Drm(l, d);
                handlesLib = lib;
            }
            Drm d = drm;
            File[] cards = new File("/dev/dri").listFiles((dir, n) -> n.startsWith("card"));
            if (cards == null) return null;
            List<int[]> out = new ArrayList<>();
            for (File card : cards) {
                try (Arena ar = Arena.ofConfined()) {
                    int fd = (int) open.invokeExact(ar.allocateFrom(card.getPath()), O_RDONLY_CLOEXEC);
                    if (fd < 0) continue;
                    try { d.outputs(fd, out); } finally { int ignored = (int) close.invokeExact(fd); }
                }
            }
            return out.toArray(new int[0][]);
        } catch (Throwable t) {
            return null;
        }
    }

    private static final class Drm {
        final MethodHandle getRes, getConn, getEnc, getCrtc, getProps, getProp, freeRes, freeConn, freeEnc, freeCrtc, freeProps, freeProp;

        Drm(Linker l, SymbolLookup drm) {
            getRes = h(l, drm, "drmModeGetResources", FunctionDescriptor.of(ADDRESS, JAVA_INT));
            getConn = drm.find("drmModeGetConnectorCurrent").isPresent()
                ? h(l, drm, "drmModeGetConnectorCurrent", FunctionDescriptor.of(ADDRESS, JAVA_INT, JAVA_INT))
                : h(l, drm, "drmModeGetConnector", FunctionDescriptor.of(ADDRESS, JAVA_INT, JAVA_INT));
            getEnc = h(l, drm, "drmModeGetEncoder", FunctionDescriptor.of(ADDRESS, JAVA_INT, JAVA_INT));
            getCrtc = h(l, drm, "drmModeGetCrtc", FunctionDescriptor.of(ADDRESS, JAVA_INT, JAVA_INT));
            getProps = h(l, drm, "drmModeObjectGetProperties", FunctionDescriptor.of(ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT));
            getProp = h(l, drm, "drmModeGetProperty", FunctionDescriptor.of(ADDRESS, JAVA_INT, JAVA_INT));
            freeRes = h(l, drm, "drmModeFreeResources", FunctionDescriptor.ofVoid(ADDRESS));
            freeConn = h(l, drm, "drmModeFreeConnector", FunctionDescriptor.ofVoid(ADDRESS));
            freeEnc = h(l, drm, "drmModeFreeEncoder", FunctionDescriptor.ofVoid(ADDRESS));
            freeCrtc = h(l, drm, "drmModeFreeCrtc", FunctionDescriptor.ofVoid(ADDRESS));
            freeProps = h(l, drm, "drmModeFreeObjectProperties", FunctionDescriptor.ofVoid(ADDRESS));
            freeProp = h(l, drm, "drmModeFreeProperty", FunctionDescriptor.ofVoid(ADDRESS));
        }

        private static MethodHandle h(Linker l, SymbolLookup lib, String name, FunctionDescriptor fd) {
            return l.downcallHandle(lib.find(name).orElseThrow(), fd);
        }

        void outputs(int fd, List<int[]> out) throws Throwable {
            MemorySegment res = (MemorySegment) getRes.invokeExact(fd);
            if (res.equals(MemorySegment.NULL)) return;
            try {
                res = res.reinterpret(64);
                int n = res.get(JAVA_INT, 32);
                MemorySegment ids = res.get(ADDRESS, 40).reinterpret(4L * n);
                for (int i = 0; i < n; i++) {
                    int cid = ids.getAtIndex(JAVA_INT, i);
                    MemorySegment c = (MemorySegment) getConn.invokeExact(fd, cid);
                    if (c.equals(MemorySegment.NULL)) continue;
                    try {
                        c = c.reinterpret(80);
                        int encId = c.get(JAVA_INT, 4);
                        if (c.get(JAVA_INT, 16) != 1 || encId == 0) continue;
                        int crtcId = crtcOf(fd, encId);
                        if (crtcId == 0) continue;
                        MemorySegment cr = (MemorySegment) getCrtc.invokeExact(fd, crtcId);
                        if (cr.equals(MemorySegment.NULL)) continue;
                        try {
                            cr = cr.reinterpret(120);
                            if (cr.get(JAVA_INT, 24) == 0) continue;
                            out.add(new int[] {cr.get(JAVA_INT, 16), cr.get(JAVA_INT, 20), cr.get(JAVA_INT, 52),
                                (int) prop(fd, cid, OBJ_CONNECTOR, "vrr_capable"), (int) prop(fd, crtcId, OBJ_CRTC, "VRR_ENABLED")});
                        } finally { freeCrtc.invokeExact(cr); }
                    } finally { freeConn.invokeExact(c); }
                }
            } finally { freeRes.invokeExact(res); }
        }

        private int crtcOf(int fd, int encId) throws Throwable {
            MemorySegment e = (MemorySegment) getEnc.invokeExact(fd, encId);
            if (e.equals(MemorySegment.NULL)) return 0;
            try { return e.reinterpret(20).get(JAVA_INT, 8); } finally { freeEnc.invokeExact(e); }
        }

        private long prop(int fd, int obj, int type, String name) throws Throwable {
            MemorySegment ps = (MemorySegment) getProps.invokeExact(fd, obj, type);
            if (ps.equals(MemorySegment.NULL)) return 0;
            try {
                ps = ps.reinterpret(24);
                int n = ps.get(JAVA_INT, 0);
                MemorySegment ids = ps.get(ADDRESS, 8).reinterpret(4L * n), vals = ps.get(ADDRESS, 16).reinterpret(8L * n);
                for (int i = 0; i < n; i++) {
                    MemorySegment p = (MemorySegment) getProp.invokeExact(fd, ids.getAtIndex(JAVA_INT, i));
                    if (p.equals(MemorySegment.NULL)) continue;
                    try { if (p.reinterpret(40).getString(8).equals(name)) return vals.getAtIndex(JAVA_LONG, i); }
                    finally { freeProp.invokeExact(p); }
                }
                return 0;
            } finally { freeProps.invokeExact(ps); }
        }
    }
}
