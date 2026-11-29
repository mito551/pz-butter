package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;

final class PstateGovernorTest {
    private PstateGovernorTest() {}

    static void run() throws Exception {
        abi();
        ring();
        ladder();
        nodes();
        forceUp();
    }

    static void abi() {
        assert AmdCtx.ioctlNumber() == 0xC0106442L : "DRM_IOCTL_AMDGPU_CTX = _IOWR('d', 0x42, 16): " + Long.toHexString(AmdCtx.ioctlNumber());
        byte[] b = AmdCtx.in(AmdCtx.OP_SET_STABLE_PSTATE, 4, 7);
        assert b.length == 16 && b[0] == 6 && b[4] == 4 && b[8] == 7 && b[12] == 0 : "op, flags, ctx_id, priority, little endian";
        assert AmdCtx.ctxIdOut(new byte[] { 9, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0 }) == 9;
    }

    static void ring() {
        float[] r = new float[8];
        assert PstateGovernor.p90(r, 0) == -1 : "no samples";
        for (int i = 0; i < 10; i++) r[i & 7] = i + 1;   // 10 written: the newest 8 are 3..10
        assert PstateGovernor.p90(r, 10) == 10 : "p90 of 3..10 is its top: " + PstateGovernor.p90(r, 10);
        float[] r2 = new float[8];
        for (int i = 0; i < 4; i++) r2[i] = 10 * (i + 1);
        assert PstateGovernor.p90(r2, 4) == 40 : "four samples: the highest";
    }

    static void ladder() {
        double iv = 16.0;
        var g = new PstateGovernor();
        assert g.next(5, iv, false, false, false) == 1 : "from auto: the middle rung";
        assert g.next(15, iv, false, false, false) == 2 : "p90 above 85 %: up";
        assert g.next(15, iv, false, false, false) == 2 : "at the top it stays";
        for (int i = 0; i < 2; i++) assert g.next(4, iv, false, false, false) == 2 : "calm, not long enough yet";
        assert g.next(4, iv, false, false, false) == 1 : "three calm windows and 4 ms * 1.6 fits: down";
        assert g.next(14, iv, false, false, false) == 2 : "it did not hold (14 ms where 4 were): up again, the rung below is marked failed (3.5 x slower)";
        for (int i = 0; i < 5; i++) assert g.next(3, iv, false, false, false) == 2 : "calm but the failed rung waits: window " + i;
        assert g.next(4, iv, false, false, false) == 2 : "waited 6 windows, but 4 ms * 3.5 = 14 ms does not fit under 13.6: not entered";
        assert g.next(3, iv, false, false, false) == 1 : "3 ms * 3.5 = 10.5 fits: tried again";
        assert g.next(14, iv, false, false, false) == 2 : "failed again";
        for (int i = 0; i < 11; i++) assert g.next(2, iv, false, false, false) == 2 : "now it waits 12 windows: window " + i;
        assert g.next(2, iv, false, false, false) == 1 : "after 12: 2 ms * 4.7 fits";
        // forced auto
        assert g.next(5, iv, true, false, false) == -1 : "uncapped";
        assert g.next(5, iv, false, false, false) == 1 : "capped again: the middle rung";
        assert g.next(5, iv, false, true, false) == -1 : "loading";
        assert g.next(5, iv, false, false, true) == -1 : "VRR";
        assert g.next(-1, iv, false, false, false) == -1 : "no samples: auto";
    }

    static void nodes() throws Exception {
        Path root = Files.createTempDirectory("drm");
        for (String[] n : new String[][] { { "card0", "x" }, { "renderD128", "0x10de" }, { "renderD129", "0x1002" } }) {
            Path d = Files.createDirectories(root.resolve(n[0]).resolve("device"));
            if (!n[1].equals("x")) Files.writeString(d.resolve("vendor"), n[1] + "\n");
        }
        assert "/dev/dri/renderD129".equals(AmdCtx.renderNode(root)) : "the AMD node, not the NVIDIA one";
        assert AmdCtx.renderNode(Files.createTempDirectory("drm2")) == null;
    }

    static void forceUp() {
        var g = new PstateGovernor();
        g.next(10, 16.7, false, false, false);                   // auto -> rung 1
        g.forceUp();
        assert g.rung == 2 : "the caller's raise is followed";
        g.forceUp();
        assert g.rung == 2 : "top stays";
    }
}
