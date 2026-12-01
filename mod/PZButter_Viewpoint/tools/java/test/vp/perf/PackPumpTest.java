package vp.perf;

public class PackPumpTest {
    public static void main(String[] args) {
        T.check(PackPump.workers(0) == 2 && PackPump.workers(2) == 4 && PackPump.workers(4) == 8, "2,3,4,6,8 by CPU tier");
        T.check(PackPump.inFlightCap(0, false) == 12 && PackPump.inFlightCap(4, false) == 48 && PackPump.inFlightCap(4, true) == 8, "12..48; 8 throttled");
        T.near(PackPump.uploadMs(144, 2, false), 0.8, 1e-9, ">= 110 fps: 0.8 ms");
        T.near(PackPump.uploadMs(60, 0, false), 1.6 * 0.8, 1e-9, ">= 55 fps: 1.6 ms x CPU factor 0.8 at tier 0");
        T.near(PackPump.uploadMs(40, 4, false), 2.2 * 1.25, 1e-9, "below 55: 2.2 ms x 1.25 at tier 4");
        T.check(PackPump.uploadMs(144, 4, true) == 0.5 && PackPump.uploadBytes(144, true) == 1L << 20, "stutter: 0.5 ms, 1 MiB");
        T.check(PackPump.uploadBytes(80, false) == 3L << 19 && PackPump.uploadBytes(30, false) == 3L << 20, "1 / 1.5 / 2 / 3 MiB");
        T.check(PackPump.ceilingMib(0) == 192 && PackPump.ceilingMib(4) == 1024, "pool ceiling by VRAM tier");

        try { Class.forName("viewpoint.packs.PackLoads"); PackPump.bind(); } catch (ReflectiveOperationException ignored) { }
        System.out.println("PackPumpTest ok");
    }
}
