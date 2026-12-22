package pzbutter;

/** devVboRunCensus counts runs per flush; devGlAttribProbe names each changed state once. */
public final class GlProbeTest {
    static void run() {
        long f = VboRunCensus.flushes, r = VboRunCensus.runs, o = VboRunCensus.over16;
        VboRunCensus.note(3);
        VboRunCensus.note(40);
        assert VboRunCensus.flushes == f + 2 && VboRunCensus.runs == r + 43 && VboRunCensus.over16 == o + 1 && VboRunCensus.max >= 40
                : VboRunCensus.line();
        var seen = new java.util.HashSet<String>();
        String[] names = {"blend", "depthTest"};
        assert GlAttribProbe.changed(names, new int[] {0, 1}, new int[] {1, 1}, seen).equals(java.util.List.of("blend 0 -> 1"));
        assert GlAttribProbe.changed(names, new int[] {0, 0}, new int[] {1, 1}, seen).equals(java.util.List.of("depthTest 0 -> 1")) : "once per name";
        System.out.println("GlProbeTest ok");
    }
}
