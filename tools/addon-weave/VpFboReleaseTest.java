package pzbutter;

final class VpFboReleaseTest {
    public static void main(String[] args) {
        VpFboRelease.Stay s = new VpFboRelease.Stay();
        VpT.check(!s.step(true, 40, 0, 0, false) && !s.step(true, 40, 4_999, 0, false) && s.step(true, 40, 5_000, 0, false), "tier 0 waits 5 s");
        VpT.check(!s.step(true, 40, 60_000, 0, false), "once per stay");
        s.step(false, 0, 61_000, 0, false);
        VpT.check(!s.step(true, 40, 61_100, 4, false) && s.step(true, 40, 76_100, 4, false), "2D rearms; tier 4 waits 15 s");
        s.reset();
        VpT.check(s.step(true, 40, 0, 2, true), "VRAM pressure releases at once");
        VpT.check(!new VpFboRelease.Stay().step(true, 0, 99_000, 0, false), "nothing held, nothing to release");
        System.out.println("FboReleaseTest ok");
    }
}
