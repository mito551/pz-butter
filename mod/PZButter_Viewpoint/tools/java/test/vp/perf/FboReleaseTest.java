package vp.perf;

public class FboReleaseTest {
    public static void main(String[] args) {
        FboRelease.Stay s = new FboRelease.Stay();
        T.check(!s.step(true, 40, 0, 0, false) && !s.step(true, 40, 4_999, 0, false) && s.step(true, 40, 5_000, 0, false), "tier 0 waits 5 s");
        T.check(!s.step(true, 40, 60_000, 0, false), "once per stay");
        s.step(false, 0, 61_000, 0, false);
        T.check(!s.step(true, 40, 61_100, 4, false) && s.step(true, 40, 76_100, 4, false), "2D rearms; tier 4 waits 15 s");
        s.reset();
        T.check(s.step(true, 40, 0, 2, true), "VRAM pressure releases at once");
        T.check(!new FboRelease.Stay().step(true, 0, 99_000, 0, false), "nothing held, nothing to release");
        System.out.println("FboReleaseTest ok");
    }
}
