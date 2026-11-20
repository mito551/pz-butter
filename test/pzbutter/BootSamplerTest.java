package pzbutter;

/** Plan 30 Task 2: the line format bootstacks.py reads. */
final class BootSamplerTest {
    private BootSamplerTest() {}

    static void run() throws Exception {
        linesParse();
        framesCapped();
    }

    static StackTraceElement f(String cls, String m) { return new StackTraceElement(cls, m, null, -1); }

    static void linesParse() {
        var st = new StackTraceElement[] { f("a.B", "wait"), f("a.C", "run") };
        assert BootSampler.sampleLine(1234, st).equals("s 1234 a.B.wait;a.C.run") : BootSampler.sampleLine(1234, st);
        assert BootSampler.markLine(77, "zb.loadMods").equals("m 77 zb.loadMods");
        assert BootSampler.sampleLine(5, new StackTraceElement[0]).equals("s 5 ");
    }

    static void framesCapped() {
        var st = new StackTraceElement[40];
        for (int i = 0; i < st.length; i++) st[i] = f("x.Y", "m" + i);
        String line = BootSampler.sampleLine(1, st);
        assert line.split(";").length == 24 && line.startsWith("s 1 x.Y.m0;") && line.endsWith("x.Y.m23") : line;
    }
}
