package pzbutter;

import jdk.jfr.Enabled;
import jdk.jfr.Event;
import jdk.jfr.Label;
import jdk.jfr.Name;

/**
 * JFR events for people who run a recording (OWN 2.7): one frame event, the GPU segments and the GL counters, committed once per frame
 * only while a recording has the event type enabled. This class is loaded only where jdk.jfr exists; callers reach it through frame().
 */
final class TelemetryEvents {
    private TelemetryEvents() {}

    @Name("pzbutter.Frame")
    @Label("PZ Butter frame")
    @Enabled(false)
    static final class FrameEvent extends Event {
        @Label("Frame number") long frameNo;
        @Label("Interval (ms)") double intervalMs;
        @Label("Main work (ms)") double mainMs;
    }

    @Name("pzbutter.GpuSegments")
    @Label("PZ Butter GPU segments")
    @Enabled(false)
    static final class SegmentsEvent extends Event {
        @Label("Segment 1 (ms)") double seg1Ms;
        @Label("Segment 2 (ms)") double seg2Ms;
        @Label("Segment 3 (ms)") double seg3Ms;
        @Label("Span (ms)") double spanMs;
    }

    @Name("pzbutter.GlCounters")
    @Label("PZ Butter GL counters")
    @Enabled(false)
    static final class GlEvent extends Event {
        @Label("Draw calls") long draws;
        @Label("Vertices") long vertices;
        @Label("Program switches") long programs;
        @Label("Texture binds") long textureBinds;
        @Label("Upload bytes") long uploadBytes;
    }

    /** True when a recording has any of the three event types enabled: the per-frame gate. */
    static boolean enabled() {
        return new FrameEvent().isEnabled() || new SegmentsEvent().isEnabled() || new GlEvent().isEnabled();
    }

    /** gl: draws, vertices, program switches, texture binds, upload bytes for the frame. Costs one isEnabled() test with no recording running. */
    static void frame(long frameNo, double intervalMs, double mainMs, double[] seg, double spanMs, long[] gl) {
        FrameEvent f = new FrameEvent();
        if (f.isEnabled()) { f.frameNo = frameNo; f.intervalMs = intervalMs; f.mainMs = mainMs; f.commit(); }
        SegmentsEvent s = new SegmentsEvent();
        if (s.isEnabled()) { s.seg1Ms = seg[0]; s.seg2Ms = seg[1]; s.seg3Ms = seg[2]; s.spanMs = spanMs; s.commit(); }
        GlEvent g = new GlEvent();
        if (g.isEnabled()) { g.draws = gl[0]; g.vertices = gl[1]; g.programs = gl[2]; g.textureBinds = gl[3]; g.uploadBytes = gl[4]; g.commit(); }
    }
}
