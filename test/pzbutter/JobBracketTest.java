package pzbutter;

import java.util.ArrayList;
import java.util.List;

/** chunkJobsOnce: jobs in a row on one chunk share a pass; every other call, its order and its values are the game's. */
public final class JobBracketTest {
    private JobBracketTest() {}

    private static final class Log implements JobBracket.Passes {
        final List<String> l = new ArrayList<>();
        public void leaveFrame() { l.add("leave"); }
        public void flippedFrame(int w, int h, float z, int p) { l.add("flip " + w + "x" + h + " " + z + " " + p); }
        public void begin(Object c, boolean clear) { l.add("begin " + c); }
        public void end(Object c) { l.add("end " + c); }
        public void frame(int w, int h, float z, int p) { l.add("frame " + w + "x" + h + " " + z + " " + p); }
    }

    private static List<String> play(boolean on, Object... chunks) {
        Log log = new Log();
        JobBracket.passes = log;
        JobBracket.guard.on = on;
        JobBracket.enter();
        for (Object c : chunks) {   // the game's update(), one job after another
            JobBracket.endFrame(null);
            JobBracket.startFlipped(null, c.hashCode() & 255, 7, 1f, 0);
            JobBracket.beginAny(c, false);
            log.l.add("draw " + c);
            JobBracket.endAny(c);
            JobBracket.endFrame(null);
            JobBracket.startFrame(null, 1920, 1080, 1.5f, 0);
        }
        JobBracket.exit();
        return log.l;
    }

    public static void run() throws Exception {
        boolean was = JobBracket.guard.on;
        try {
            String a = "A", b = "B", fa = "flip " + ("A".hashCode() & 255) + "x7 1.0 0", fb = "flip " + ("B".hashCode() & 255) + "x7 1.0 0", f = "frame 1920x1080 1.5 0";
            List<String> one = List.of("leave", fa, "begin A", "draw A", "end A", "leave", f);
            assert play(false, a, a).equals(java.util.stream.Stream.concat(one.stream(), one.stream()).toList()) : "off: the game's calls";
            assert play(true, a).equals(one) && play(true).isEmpty() : "a single job is the same as before";
            assert play(true, a, a, a, b, a).equals(List.of("leave", fa, "begin A", "draw A", "draw A", "draw A", "end A", "leave", f,
                "leave", fb, "begin B", "draw B", "end B", "leave", f, "leave", fa, "begin A", "draw A", "end A", "leave", f)) : play(true, a, a, a, b, a).toString();
            ClassLoader cl = JobBracketTest.class.getClassLoader();
            var cf = FastTransform.classFile(cl);
            for (String c : JobBracket.CLASSES) {
                byte[] out = JobBracket.rewrite(cl.getResourceAsStream(c + ".class").readAllBytes(), cl, c);
                assert out != null && cf.verify(out).isEmpty() : c;
                assert JobBracket.rewrite(out, cl, c) == null : "once";
            }
        } finally { JobBracket.passes = JobBracket.GAME; JobBracket.guard.on = was; }
    }
}
