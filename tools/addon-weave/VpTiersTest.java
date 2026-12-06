package pzbutter;

import java.lang.invoke.MethodHandles;
import java.nio.ByteOrder;

final class VpTiersTest {
    public static void main(String[] args) throws Exception {
        VpT.check(VpTiers.ram(8192) == 0 && VpTiers.ram(10752) == 1 && VpTiers.ram(16384) == 2 && VpTiers.ram(23040) == 3 && VpTiers.ram(36864) == 4, "RAM tiers at 10.5/14.5/22.5/36 GiB");
        VpT.check(VpTiers.vram(0) == 0 && VpTiers.vram(4096) == 0 && VpTiers.vram(4710) == 1 && VpTiers.vram(8192) == 2 && VpTiers.vram(12288) == 3 && VpTiers.vram(16384) == 4, "VRAM tiers at 4.6/6.6/9.6/14.8 GiB; unknown is 0");
        VpT.check(VpTiers.cpu(4) == 0 && VpTiers.cpu(6) == 1 && VpTiers.cpu(8) == 2 && VpTiers.cpu(12) == 3 && VpTiers.cpu(32) == 4, "CPU tiers by hardware threads");
        VpT.check(VpTiers.pick(-1, 5, 8, 10, 12, 15) == 5 && VpTiers.pick(9, 5, 8, 10, 12, 15) == 15, "pick clamps");
        VpT.check(VpVram.floorMib(0) == 450 && VpVram.floorMib(4) == 1500, "pressure floor 450..1500");
        VpT.check(VpVram.pressure(false, 400, 450, 0) && !VpVram.pressure(false, 800, 450, 0), "below the floor");
        VpT.check(VpVram.pressure(false, 5000, 450, 1), "new evictions");
        VpT.check(VpVram.pressure(true, 700, 450, 0) && !VpVram.pressure(true, 751, 450, 0), "ends above floor + 300");

        Cell c = new Cell();
        VpSwap sw = new VpSwap(MethodHandles.lookup().findVarHandle(Cell.class, "v", float.class), c);
        sw.write(0.25f);
        VpT.check(c.v == 0.25f && sw.active(), "written");
        VpSwap.restoreAll();
        VpT.check(Float.floatToRawIntBits(c.v) == Float.floatToRawIntBits(-0.0f) && !sw.active(), "restored bit for bit (a save sees the player's value)");

        VpT.check(VpLadders.throttle() == 0 && VpLadders.gpuScale() == 1 && VpLadders.rcpuScale() == 1 && !VpLadders.heavy(), "ladders held off: neutral values");
        System.out.println("TiersTest ok");
    }

    static class Cell {
        float v = -0.0f;
    }
}
