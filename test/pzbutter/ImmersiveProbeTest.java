package pzbutter;

/** C-372 task 1: the probe's log line, and that a missing mod leaves it off without an exception. */
final class ImmersiveProbeTest {
    static void run() throws Exception {
        String l = ImmersiveProbe.line(100, 300, 150, 120, 4, 7, 900, 90);
        assert l.equals("immersiveProbe: 100 frames, per frame rigs 3.00 awake 1.50 awake-no-driver 1.20, idle resets with driver 4 without 7, est. substeps 900 (per frame 9.00, frames stepping 90)") : l;
        assert ImmersiveProbe.line(0, 0, 0, 0, 0, 0, 0, 0).contains("0 frames, per frame rigs 0.00") : "no division by zero";
        Settings.load(SelfTest.write("enabled=true\ndevImmersiveProbe=true\n"));
        ImmersiveProbe.after(0.016);   // wt.immersive is not on the test classpath: the probe turns itself off
        ImmersiveProbe.after(0.016);   // and stays quiet
        System.out.println("ImmersiveProbeTest ok");
    }
}
