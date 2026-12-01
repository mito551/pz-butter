package vp.perf;

import java.lang.invoke.MethodHandles;
import java.nio.ByteOrder;

public class TiersTest {
    public static void main(String[] args) throws Exception {
        T.check(Tiers.ram(8192) == 0 && Tiers.ram(10752) == 1 && Tiers.ram(16384) == 2 && Tiers.ram(23040) == 3 && Tiers.ram(36864) == 4, "RAM tiers at 10.5/14.5/22.5/36 GiB");
        T.check(Tiers.vram(0) == 0 && Tiers.vram(4096) == 0 && Tiers.vram(4710) == 1 && Tiers.vram(8192) == 2 && Tiers.vram(12288) == 3 && Tiers.vram(16384) == 4, "VRAM tiers at 4.6/6.6/9.6/14.8 GiB; unknown is 0");
        T.check(Tiers.cpu(4) == 0 && Tiers.cpu(6) == 1 && Tiers.cpu(8) == 2 && Tiers.cpu(12) == 3 && Tiers.cpu(32) == 4, "CPU tiers by hardware threads");
        T.check(Tiers.pick(-1, 5, 8, 10, 12, 15) == 5 && Tiers.pick(9, 5, 8, 10, 12, 15) == 15, "pick clamps");
        T.check(Vram.floorMib(0) == 450 && Vram.floorMib(4) == 1500, "pressure floor 450..1500");
        T.check(Vram.pressure(false, 400, 450, 0) && !Vram.pressure(false, 800, 450, 0), "below the floor");
        T.check(Vram.pressure(false, 5000, 450, 1), "new evictions");
        T.check(Vram.pressure(true, 700, 450, 0) && !Vram.pressure(true, 751, 450, 0), "ends above floor + 300");

        Cell c = new Cell();
        Swap sw = new Swap(MethodHandles.lookup().findVarHandle(Cell.class, "v", float.class), c);
        sw.write(0.25f);
        T.check(c.v == 0.25f && sw.active(), "written");
        Swap.restoreAll();
        T.check(Float.floatToRawIntBits(c.v) == Float.floatToRawIntBits(-0.0f) && !sw.active(), "restored bit for bit (a save sees the player's value)");

        Ladders l = new Ladders();
        T.check(l.throttle() == 0 && l.gpuScale() == 1 && l.rcpuScale() == 1 && !l.heavy(), "ladder stub: neutral values");
        System.out.println("TiersTest ok");
    }

    static class Cell {
        float v = -0.0f;
    }
}
