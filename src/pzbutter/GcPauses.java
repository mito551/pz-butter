package pzbutter;

/** The JFR GC pause stream (ZF 13.6): pauses of 25 ms or more, one line each. JFR classes load only inside startStream(). */
final class GcPauses {
    private GcPauses() {}

    private static volatile Object stream;

    static boolean running() { return stream != null; }

    static boolean start() {
        if (stream != null) return true;
        if (!Settings.flag("gcPauseStream") && Telemetry.level < 2) return false;   // the key, or telemetryLevel full
        try {
            Class.forName("jdk.jfr.consumer.RecordingStream");
        } catch (Throwable t) {
            Log.say("gc pause stream off: no jdk.jfr in this runtime");
            return false;
        }
        try { return startStream(); }
        catch (Throwable t) { Log.say("gc pause stream off: " + t); return false; }
    }

    private static boolean startStream() {
        jdk.jfr.consumer.RecordingStream rs = new jdk.jfr.consumer.RecordingStream();
        rs.enable("jdk.GCPhasePause").withThreshold(java.time.Duration.ofMillis(25)).withoutStackTrace();
        rs.setMaxAge(java.time.Duration.ofSeconds(30));
        rs.setMaxSize(4L << 20);
        rs.onEvent("jdk.GCPhasePause", e -> {
            try {
                Log.say("gc pause start_ms=" + e.getStartTime().toEpochMilli() + " end_ms=" + e.getEndTime().toEpochMilli()
                    + " duration_ms=" + e.getDuration().toMillis() + " gc_id=" + e.getLong("gcId") + " name=" + e.getString("name"));
            } catch (Throwable t) { Log.say("gc pause stream off: " + t); stop(); }
        });
        rs.onError(t -> { Log.say("gc pause stream off: " + t); stop(); });
        Thread th = new Thread(() -> {   // a stop() before the thread runs closes rs, and start() then throws
            try { rs.start(); } catch (Throwable t) { if (stream == rs) { Log.say("gc pause stream off: " + t); stop(); } }
        }, "PZ Butter GC pauses");
        th.setDaemon(true);
        stream = rs;
        th.start();
        return true;
    }

    static void stop() {
        Object s = stream;
        stream = null;
        if (s instanceof jdk.jfr.consumer.RecordingStream rs) try { rs.close(); } catch (Throwable ignored) { }
    }
}
