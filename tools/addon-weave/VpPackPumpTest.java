package pzbutter;

final class VpPackPumpTest {
    public static void main(String[] args) {
        VpT.check(VpPackPump.workers(0) == 2 && VpPackPump.workers(2) == 4 && VpPackPump.workers(4) == 8, "2,3,4,6,8 by CPU tier");
        VpT.check(VpPackPump.inFlightCap(0, false) == 12 && VpPackPump.inFlightCap(4, false) == 48 && VpPackPump.inFlightCap(4, true) == 8, "12..48; 8 throttled");
        VpT.near(VpPackPump.uploadMs(144, 2, false), 0.8, 1e-9, ">= 110 fps: 0.8 ms");
        VpT.near(VpPackPump.uploadMs(60, 0, false), 1.6 * 0.8, 1e-9, ">= 55 fps: 1.6 ms x CPU factor 0.8 at tier 0");
        VpT.near(VpPackPump.uploadMs(40, 4, false), 2.2 * 1.25, 1e-9, "below 55: 2.2 ms x 1.25 at tier 4");
        VpT.check(VpPackPump.uploadMs(144, 4, true) == 0.5 && VpPackPump.uploadBytes(144, true) == 1L << 20, "stutter: 0.5 ms, 1 MiB");
        VpT.check(VpPackPump.uploadBytes(80, false) == 3L << 19 && VpPackPump.uploadBytes(30, false) == 3L << 20, "1 / 1.5 / 2 / 3 MiB");
        VpT.check(VpPackPump.ceilingMib(0) == 192 && VpPackPump.ceilingMib(4) == 1024, "pool ceiling by VRAM tier");

        try { Class.forName("viewpoint.packs.PackLoads"); VpPackPump.bind(); } catch (ReflectiveOperationException ignored) { }
        System.out.println("PackPumpTest ok");
    }
}
