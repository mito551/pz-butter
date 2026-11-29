package pzbutter;

/** loaderCpuFixes' streamer wait: bounded, woken early, still the game's sleep when off; both rewrites verify. */
final class LoaderWaitTest {
    static void run() throws Exception {
        waits();
        rewrites();
    }

    private static void waits() throws Exception {
        boolean was = VehicleZones.guard.on;
        try {
            VehicleZones.guard.on = false;
            long t = System.nanoTime();
            LoaderWait.pause(30);
            check(System.nanoTime() - t >= 29_000_000, "off: the whole sleep");
            VehicleZones.guard.on = true;
            t = System.nanoTime();
            for (int i = 0; i < 20; i++) LoaderWait.pause(100);
            check(System.nanoTime() - t < 1_000_000_000, "on: nowhere near twenty 100 ms sleeps");
            LoaderWait.wake();   // nobody waiting
            Thread.currentThread().interrupt();
            boolean threw = false;
            try { LoaderWait.pause(100); } catch (InterruptedException e) { threw = true; }
            check(threw && !Thread.currentThread().isInterrupted(), "an interrupt ends it as it ends a sleep");
        } finally { VehicleZones.guard.on = was; }
    }

    private static void rewrites() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] world = LoaderWait.world(FastTest.bytes(LoaderWait.WORLD + ".class"), l);
        check(world != null && FastTransform.verifyError(world, l) == null, "IsoWorld verifies");
        check(LoaderWait.world(world, l) == null, "no sleep left after the busy test");
        byte[] streamer = LoaderWait.streamer(FastTest.bytes(LoaderWait.STREAMER + ".class"), l);
        check(streamer != null && FastTransform.verifyError(streamer, l) == null, "WorldStreamer verifies");
        check(LoaderWait.streamer(streamer, l) == null, "twice");
        check(LoaderWait.world(streamer, l) == null && LoaderWait.streamer(world, l) == null, "each its own class");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("LoaderWaitTest: " + what); }
}
