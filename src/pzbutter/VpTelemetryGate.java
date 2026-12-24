package pzbutter;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Viewpoint's profiler records all the time: every scope on every thread, some 100 GPU timer queries a frame, triangle counts, the time of each
 * addon's draws and of each Lua event. Nothing reads them unless one of its own displays is open. Here the recording runs only while one is, and
 * {@link #HOLD_FRAMES} frames longer. The profiler window therefore starts empty when it opens, and Viewpoint's 10-second report has no line of GPU parts.
 * Held (off): {@code -Dpzbutter.vp.telemetryGate=true} or {@code overrides=+vp.telemetryGate}.
 */
public final class VpTelemetryGate {
    private VpTelemetryGate() {}

    public static final AddonGate gate = AddonGate.held(Addons.VP, "telemetryGate");
    static final int HOLD_FRAMES = 60;

    private static volatile boolean active;
    private static volatile long askedAt = -HOLD_FRAMES - 1;
    private static volatile long frameCount;
    /** What Viewpoint was last told; it records from the start. Main thread. */
    private static boolean recording = true;
    /** {@link #isActive()} as of the last frame, so a timer that starts also stops. Main thread. */
    private static boolean timing = true;
    /** Render thread: changes only between two frames, so a begin that ran has its end. */
    private static boolean gpuSkipped;

    /** Test seams: is a display open, and the switch of Viewpoint's recording. */
    static volatile BooleanSupplier signal = VpTelemetryGate::liveSignal;
    static volatile Consumer<Boolean> record = VpTelemetryGate::liveRecord;

    private static MethodHandle profiler, settings, overlay, rings;
    private static VarHandle capture, server, scopes, head, depth, published;
    private static boolean bound;

    public static void bind() throws ReflectiveOperationException {
        if (bound) return;
        String p = "viewpoint.platform.";
        Class<?> window = AddonGate.cls(p + "ProfilerWindow"), mode = AddonGate.cls(p + "PerformanceOverlay$Mode"), ring = AddonGate.cls(p + "ScopeRing"), all = AddonGate.cls(p + "Scopes");
        profiler = call(window, "shown", boolean.class);
        settings = call(AddonGate.cls(p + "SettingsWindow"), "shown", boolean.class);
        overlay = call(AddonGate.cls(p + "PerformanceOverlay"), "mode", mode).asType(MethodType.methodType(Object.class));
        rings = call(all, "rings", List.class);
        capture = AddonGate.staticField(AddonGate.cls(p + "Capture"), "recording", boolean.class);
        server = AddonGate.staticField(AddonGate.cls(p + "ProfileServer"), "server", com.sun.net.httpserver.HttpServer.class);
        scopes = AddonGate.staticField(all, "recording", boolean.class);
        head = AddonGate.field(ring, "head", long.class);
        depth = AddonGate.field(ring, "depth", int.class);
        published = AddonGate.field(ring, "published", long.class);
        bound = true;
    }

    private static MethodHandle call(Class<?> owner, String name, Class<?> result) throws ReflectiveOperationException {
        return MethodHandles.privateLookupIn(owner, MethodHandles.lookup()).findStatic(owner, name, MethodType.methodType(result));
    }

    private static boolean liveSignal() {
        try {
            bind();
            return (boolean) profiler.invokeExact() || (boolean) settings.invokeExact() || !"OFF".equals(((Enum<?>) (Object) overlay.invokeExact()).name())
                || (boolean) capture.getVolatile() || server.getVolatile() != null;
        } catch (Throwable t) {
            gate.off("Viewpoint's displays are not where they were: " + t);
            return true;
        }
    }

    private static void liveRecord(boolean on) {
        try {
            bind();
            // spans left open when the recording stopped would never close: begin with empty rings (nobody writes to them now)
            if (on) for (Object ring : (List<?>) rings.invokeExact()) { published.setVolatile(ring, 0L); head.set(ring, 0L); depth.set(ring, 0); }
            scopes.setVolatile(on);
        } catch (Throwable t) { gate.off("Viewpoint's recording cannot be switched: " + t); }
    }

    /** Once a frame on the main thread, also in menus and while paused. */
    public static void frame() {
        if (!gate.on && !VpSkeletonNanos.gate.on) {
            timing = true;
            if (!recording) { recording = true; record.accept(true); }
            return;
        }
        frameCount++;
        if (signal.getAsBoolean()) asked();
        else if (active && frameCount - askedAt > HOLD_FRAMES && VpLuaGate.idle.getAsBoolean()) active = false;
        timing = active;
        boolean want = active || !gate.on;
        if (want != recording) { recording = want; record.accept(want); }
    }

    /** Someone reads the figures outside a display. Any thread; the recording itself starts with the next frame. */
    public static void asked() {
        askedAt = frameCount;
        active = true;
    }

    public static boolean isActive() { return !gate.on || active; }

    /** Main thread: SkeletonPort's timers run. */
    static boolean timing() { return timing; }

    public static boolean skipGpu() { return gate.on && !active; }

    /** Render thread: this frame's GPU timers stand still. */
    public static boolean gpuSkipped() { return gpuSkipped; }

    /** Render thread, after a frame's last timer. */
    public static void gpuFrameEnded() { gpuSkipped = skipGpu(); }

    /** What OwnerTimers.begin answers when it has no room: its end() then does nothing. */
    public static int beginSkipReturn() { return -1; }

    /** Turning on may fall into the middle of an event (its end then finds depth 0 and returns), turning off only happens at depth 0. */
    public static boolean skipLuaEvent() { return gate.on && !active && !VpLuaGate.sampling; }

    static void reset() {
        active = false; askedAt = -HOLD_FRAMES - 1; frameCount = 0; recording = true; timing = true; gpuSkipped = false;
        signal = VpTelemetryGate::liveSignal; record = VpTelemetryGate::liveRecord;
    }
}
