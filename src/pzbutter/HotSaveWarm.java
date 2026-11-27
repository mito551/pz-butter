package pzbutter;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.function.Consumer;

/**
 * hotsaveWarmup (Plan 34 S-WARM): the first hot save of a session runs the map metadata serialisers cold on the game thread.
 * Right after IsoWorld.init, still on the loading thread, the three that only read the world (map-meta grid, zones, animal zones)
 * run a few times into a private buffer that is then dropped; no file, no shared save buffer and no game state is written.
 * Single player only.
 */
@On(Threads.Kind.ANY)
public final class HotSaveWarm {
    private HotSaveWarm() {}

    static final Guard guard = new Guard("hotsaveWarmup");
    static final int PASSES = 3, BYTES = 16 << 20;

    static void init() {
        guard.on = Settings.enabled && Settings.flag("hotsaveWarmup");
    }

    /** IsoWorld.init exit. */
    public static void onWorldInit() {
        if (!guard.on) return;
        try {
            if (zombie.network.GameClient.client || zombie.network.GameServer.server) return;
            var grid = zombie.iso.IsoWorld.instance.getMetaGrid();
            long t0 = System.nanoTime();
            warm(List.of(grid::save, grid::saveZone, grid::saveAnimalZones), BYTES);
            Log.say("hot save warm-up: " + PASSES + " passes in " + (System.nanoTime() - t0) / 1_000_000 + " ms");
        } catch (Throwable t) {
            guard.fail(t);
        }
    }

    /** Each serialiser PASSES times, from the start of one scratch buffer. */
    static void warm(List<Consumer<ByteBuffer>> serialisers, int bytes) {
        ByteBuffer scratch = ByteBuffer.allocate(bytes);
        for (int pass = 0; pass < PASSES; pass++)
            for (Consumer<ByteBuffer> s : serialisers) {
                scratch.clear();
                s.accept(scratch);
            }
    }
}
