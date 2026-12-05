package pzbutter;

import java.io.File;
import java.util.ArrayList;

/**
 * tileGeoPrefetch: media/tileGeometry.txt is parsed off the boot critical path. The file is
 * several megabytes and the engine parses it inline; it cannot be deferred forward because
 * TileDepthTextureAssignmentManager.init needs the result immediately, so it is started
 * earlier (GameWindow.initShared, the first point the mod tree is resolvable) and awaited
 * where the engine would have parsed it.
 */
public final class TileGeo {
    public static final Guard guard = new Guard("tileGeoPrefetch");

    static volatile Thread worker;
    static volatile boolean failed, consumed, served;
    static volatile long parseMs;

    public static void init() { guard.arm(); }

    public static void start() {
        if (!guard.on || worker != null || failed) return;

        // Hard dependency: the parse runs off the main thread, and ScriptParser is only thread
        // safe because ScriptComments strips and tokenises in one pass with its own buffer.
        if (!ScriptComments.guard.on) {
            failed = true;
            Log.say("tileGeoPrefetch not started: the thread-safe script parser is unavailable");
            return;
        }

        try {
            zombie.tileDepth.TileGeometryManager mgr = zombie.tileDepth.TileGeometryManager.getInstance();
            if (!mgr.getModIDs().isEmpty()) return;   // already initialised, do not touch it

            ArrayList<zombie.gameStates.ChooseGameInfo.Mod> mods = new ArrayList<>();
            for (String modID : zombie.ZomboidFileSystem.instance.getModIDs()) {
                zombie.gameStates.ChooseGameInfo.Mod mod = zombie.gameStates.ChooseGameInfo.getAvailableModDetails(modID);
                if (mod == null) continue;
                if (new File(mod.mediaFile.common.absoluteFile, "tileGeometry.txt").exists()) mods.add(mod);
            }

            Thread t = new Thread(() -> {
                long t0 = System.nanoTime();
                try {
                    mgr.initGameData();
                    for (int i = 0; i < mods.size(); i++) mgr.initModData(mods.get(i));
                } catch (Throwable e) {
                    failed = true;
                    Log.say("tileGeoPrefetch failed, the engine will parse normally: " + e);
                }
                parseMs = (System.nanoTime() - t0) / 1_000_000L;
            }, "pzbutter-tileGeometry");
            t.setDaemon(true);
            worker = t;
            t.start();
        } catch (Throwable e) {
            failed = true;
            Log.say("tileGeoPrefetch not started: " + e);
        }
    }

    /**
     * True tells the advice to skip the engine's parse because the worker already did it.
     * Uninterruptible on purpose: giving up on an interrupt would let the engine parse into
     * the manager while the worker is still adding to it, and a worker that failed part way
     * leaves some of its data in the manager, which is cleared before the stock parse.
     */
    @Guarded(value = "TileGeo.guard", orElse = "false", check = true)
    public static boolean join() {
        if (!guard.on || worker == null || consumed) return false;
        consumed = true;
        awaitWorker();
        if (!failed) {
            served = true;
            Log.say("tileGeoPrefetch: tileGeometry.txt parsed off the main thread in " + parseMs + " ms");
            return true;
        }
        try { zombie.tileDepth.TileGeometryManager.getInstance().Reset(); }
        catch (Throwable e) { Log.say("tileGeoPrefetch DEFECT: could not clear the failed prefetch: " + e); }
        return false;
    }

    static void awaitWorker() {
        boolean interrupted = false;
        while (true) {
            try { worker.join(); break; }
            catch (InterruptedException e) { interrupted = true; }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }

    /** Runs just after the engine's TileGeometryManager.init would have; if the prefetch was never
     * consumed the data would be duplicated, so throw it away and rebuild cleanly. */
    @Guarded(value = "TileGeo.guard", check = true)
    public static void verify() {
        if (!guard.on || worker == null || consumed) return;
        consumed = true;
        Log.say("tileGeoPrefetch DEFECT: prefetch was not consumed, rebuilding tile geometry cleanly");
        awaitWorker();
        try {
            zombie.tileDepth.TileGeometryManager mgr = zombie.tileDepth.TileGeometryManager.getInstance();
            mgr.Reset();
            mgr.init();
        } catch (Throwable e) {
            Log.say("tileGeoPrefetch rebuild failed: " + e);
        }
    }

    static void resetForTest() { worker = null; failed = consumed = served = false; parseMs = 0; guard.rearm(); }
}
