package pzbutter;

/** Unit tests for AsyncChunkSave and 42.23 rewrite anchors (WorldStreamer, IndieFileLoader, IsoWorld, IsoMovingObject). */
final class AsyncChunkSaveTest {
    private AsyncChunkSaveTest() {}

    static void run() {
        AsyncChunkSave.init();
        assert AsyncChunkSave.guard.on == Settings.flag("asyncChunkSave");
        AsyncChunkSave.beforeSaveNow();
        AsyncChunkSave.stopForTest();

        // a drained queue must not leave `saving` set: the streamer loops without sleeping while it is
        var worker = new zombie.iso.ChunkSaveWorker();
        AsyncChunkSave.init();
        worker.saving = true;
        AsyncChunkSave.onStreamerUpdate(worker, null);
        assert !worker.saving : "an empty queue clears saving";
        ClassLoader cl = ClassLoader.getSystemClassLoader();
        byte[] ws = FastTest.bytes("zombie/iso/WorldStreamer.class");
        byte[] acs = AsyncChunkSave.rewriteStreamer(ws, cl);
        assert acs != null && FastTransform.verifyError(acs, cl) == null : "asyncChunkSave rewrites 42.23 WorldStreamer";

        byte[] ifl = FastTest.bytes("zombie/core/IndieFileLoader.class");
        byte[] mp = ModMegapack.rewrite(ifl, cl);
        assert mp != null && FastTransform.verifyError(mp, cl) == null : "modMegapack rewrites 42.23 IndieFileLoader";

        // loaderCpuFixes must still apply to IsoWorld after centerFirstLoad rewrites isBusy -> CenterFirst.loadBusy
        byte[] iw = FastTest.bytes("zombie/iso/IsoWorld.class");
        boolean lwRan = false;
        for (Rewrites.R r : Rewrites.forClass("zombie/iso/IsoWorld")) {
            byte[] next = r.fn().apply(iw, cl);
            if (r.key().equals("loaderCpuFixes")) {
                assert next != null && FastTransform.verifyError(next, cl) == null : "loaderCpuFixes must chain cleanly on IsoWorld";
                lwRan = true;
            }
            if (next != null) iw = next;
        }
        assert lwRan : "loaderCpuFixes registered on IsoWorld";

        // hordeSched must run before ecsLookupFast on IsoMovingObject so both apply cleanly
        byte[] imo = FastTest.bytes("zombie/iso/IsoMovingObject.class");
        boolean hsOk = false, ecsOk = false;
        for (Rewrites.R r : Rewrites.forClass("zombie/iso/IsoMovingObject")) {
            byte[] next = r.fn().apply(imo, cl);
            if (r.key().equals("hordeSched")) {
                assert next != null && FastTransform.verifyError(next, cl) == null : "hordeSched must apply to IsoMovingObject";
                hsOk = true;
            }
            if (r.key().equals("ecsLookupFast")) {
                assert next != null && FastTransform.verifyError(next, cl) == null : "ecsLookupFast must apply to IsoMovingObject after hordeSched";
                ecsOk = true;
            }
            if (next != null) imo = next;
        }
        assert hsOk && ecsOk : "both hordeSched and ecsLookupFast ran on IsoMovingObject";
    }
}
