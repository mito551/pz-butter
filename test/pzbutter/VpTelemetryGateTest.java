package pzbutter;

/** VpTelemetryGate: Viewpoint's timers run while something shows them and 60 frames longer. */
public final class VpTelemetryGateTest {
    private static boolean open, idle;
    private static final java.util.List<Boolean> told = new java.util.ArrayList<>();

    public static void run() throws Exception {
        assert !VpTelemetryGate.gate.on : "held without its property";
        var idleWas = VpLuaGate.idle;
        boolean samplingWas = VpLuaGate.sampling;
        try {
            opensImmediatelyAndHolds60Frames();
            defersDisableUntilIdle();
            reportAskWakesTelemetry();
            luaEventSkipTracksBothGates();
            gpuTimersSwitchOnlyBetweenFrames();
            offAgainRecordsAgain();
            assert VpTelemetryGate.beginSkipReturn() == -1;
            readsTheInstalledMod();
        } finally {
            VpTelemetryGate.gate.on = false;
            VpTelemetryGate.reset();
            VpLuaGate.idle = idleWas;
            VpLuaGate.sampling = samplingWas;
        }
        System.out.println("VpTelemetryGateTest ok");
    }

    private static void fresh() {
        VpTelemetryGate.reset();
        VpTelemetryGate.gate.on = true;
        VpTelemetryGate.signal = () -> open;
        VpTelemetryGate.record = told::add;
        VpLuaGate.idle = () -> idle;
        VpLuaGate.sampling = false;
        told.clear();
        open = false;
        idle = true;
    }

    private static void frames(int n) { for (int i = 0; i < n; i++) VpTelemetryGate.frame(); }

    static void opensImmediatelyAndHolds60Frames() {
        fresh();
        frames(1);
        assert !VpTelemetryGate.isActive() && VpTelemetryGate.skipGpu() && told.equals(java.util.List.of(false)) : told;
        open = true;
        frames(1);
        assert VpTelemetryGate.isActive() && !VpTelemetryGate.skipGpu() && told.equals(java.util.List.of(false, true)) : told;
        open = false;
        frames(60);
        assert VpTelemetryGate.isActive() : "60 frames longer";
        frames(1);
        assert !VpTelemetryGate.isActive() && told.equals(java.util.List.of(false, true, false)) : told;
    }

    static void defersDisableUntilIdle() {
        fresh();
        open = true; frames(1); open = false; idle = false;
        frames(200);
        assert VpTelemetryGate.isActive() : "an event is running";
        idle = true;
        frames(1);
        assert !VpTelemetryGate.isActive();
    }

    static void reportAskWakesTelemetry() {
        fresh();
        frames(5);
        VpTelemetryGate.asked();
        assert VpTelemetryGate.isActive() && !VpTelemetryGate.timing() : "timers of this frame have started with 0";
        frames(60);
        assert VpTelemetryGate.isActive() && VpTelemetryGate.timing();
        frames(1);
        assert !VpTelemetryGate.isActive() && !VpTelemetryGate.timing();
    }

    static void luaEventSkipTracksBothGates() {
        fresh();
        frames(1);
        assert VpTelemetryGate.skipLuaEvent();
        VpLuaGate.sampling = true;
        assert !VpTelemetryGate.skipLuaEvent() : "the overlay's Lua row reads them";
        VpLuaGate.sampling = false;
        VpTelemetryGate.asked();
        assert !VpTelemetryGate.skipLuaEvent();
        VpTelemetryGate.gate.on = false;
        assert !VpTelemetryGate.skipLuaEvent() && !VpTelemetryGate.skipGpu() && VpTelemetryGate.isActive() : "off: as Viewpoint does it";
    }

    /** OwnerTimers.begin throws when the span before never ended. */
    static void gpuTimersSwitchOnlyBetweenFrames() {
        fresh();
        assert !VpTelemetryGate.gpuSkipped() : "before the first frame has ended: stock";
        frames(1);
        assert !VpTelemetryGate.gpuSkipped() : "in the middle of a drawn frame";
        VpTelemetryGate.gpuFrameEnded();
        assert VpTelemetryGate.gpuSkipped();
        VpTelemetryGate.asked();
        assert VpTelemetryGate.gpuSkipped();
        VpTelemetryGate.gpuFrameEnded();
        assert !VpTelemetryGate.gpuSkipped();
    }

    static void offAgainRecordsAgain() {
        fresh();
        frames(1);
        VpTelemetryGate.gate.on = false;
        frames(2);
        assert told.equals(java.util.List.of(false, true)) && VpTelemetryGate.timing() : told;
    }

    /** Viewpoint's own switches: "Off" is the last overlay mode, not the first; rings start empty. */
    static void readsTheInstalledMod() throws Exception {
        if (VpJar.missing("VpTelemetryGateTest")) return;
        try (var l = new VpJar.Loader()) {
            var modes = l.load("viewpoint/platform/PerformanceOverlay$Mode").getEnumConstants();
            assert ((Enum<?>) modes[modes.length - 1]).name().equals("OFF") : java.util.Arrays.toString(modes);
            var thread = Thread.currentThread();
            var was = thread.getContextClassLoader();
            thread.setContextClassLoader(l);   // AddonGate.cls looks here
            try {
                VpTelemetryGate.reset();
                VpTelemetryGate.gate.on = true;
                var scopes = l.load("viewpoint/platform/Scopes");
                var group = l.load("viewpoint/platform/Scopes$Group");
                int id = (int) VpJar.method(scopes, "register", String.class, group).invoke(null, "test", group.getEnumConstants()[0]);
                var begin = VpJar.method(scopes, "begin", int.class);
                var end = VpJar.method(scopes, "end", int.class);
                var recording = VpJar.field(scopes, "recording");
                var published = VpJar.method(l.load("viewpoint/platform/ScopeRing"), "published");
                java.util.function.Supplier<Long> events = () -> {
                    try { long n = 0; for (Object r : (java.util.List<?>) VpJar.method(scopes, "rings").invoke(null)) n += (long) published.invoke(r); return n; }
                    catch (Exception e) { throw new AssertionError(e); }
                };
                begin.invoke(null, id); end.invoke(null, id);
                assert events.get() == 2 && recording.getBoolean(null);
                begin.invoke(null, id);   // still open when the recording stops
                frames(1);
                assert VpTelemetryGate.gate.on && !recording.getBoolean(null) : "nothing is shown";
                begin.invoke(null, id); end.invoke(null, id);
                VpTelemetryGate.asked();
                frames(1);
                assert recording.getBoolean(null) && events.get() == 0 : "starts empty, " + events.get();
                begin.invoke(null, id); end.invoke(null, id);
                assert events.get() == 2 : events.get();
            } finally { thread.setContextClassLoader(was); }
        }
    }
}
