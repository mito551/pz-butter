package pzbutter;

import java.io.File;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.function.IntFunction;

/**
 * devChunkDump (dev): once per world, when the chunk queue has been empty and the streamer idle for 3 s, writes one line per square of the loaded grid
 * ("x y z flags", sorted) to Zomboid/pzbutter/chunkdump-p&lt;parallel&gt;w&lt;workers&gt;.out. Diff the files of two runs on one save and spawn (parallel off vs on):
 * a worker that wrote shared data wrongly raises no exception, only a different flag here.
 */
public final class ChunkDump {
    private ChunkDump() {}

    static volatile boolean on;
    static { FrameEnd.join(new Guard("devChunkDump"), now -> tick()); }
    static void init() { on = Settings.flag("devChunkDump"); reset(); WorldExit.join("devChunkDump", ChunkDump::reset).off(() -> on = false); }

    private static boolean done;
    private static long quietSince;
    static long quietNs = 3_000_000_000L;

    static void reset() { done = false; quietSince = 0; }

    /** The flags written per square, in this order (bit i = flag i). Part of the file format. */
    static final String[] FLAGS = {"collideN", "collideW", "canPathN", "canPathW", "blocksight", "solid", "solidtrans", "exterior",
        "transparentN", "transparentW", "HoppableN", "HoppableW", "solidfloor"};

    /** Frame end (game thread). */
    static void tick() {
        try {
            if (!on || done) return;
            var w = zombie.iso.IsoWorld.instance;
            if (w == null || w.currentCell == null || zombie.characters.IsoPlayer.getInstance() == null) { quietSince = 0; return; }
            boolean busy = !zombie.iso.IsoChunk.loadGridSquare.isEmpty() || zombie.iso.WorldStreamer.instance.isBusy();
            long now = System.nanoTime();
            if (busy) { quietSince = 0; return; }
            if (quietSince == 0) quietSince = now;
            if (now - quietSince < quietNs) return;
            done = true;
            write(w.currentCell.getChunkMap(0));
        } catch (Throwable t) {
            done = true;
            Log.say("chunkDump: " + t);
        }
    }

    private static void write(zombie.iso.IsoChunkMap map) throws Exception {
        var types = new zombie.iso.SpriteDetails.IsoFlagType[] {zombie.iso.SpriteDetails.IsoFlagType.collideN, zombie.iso.SpriteDetails.IsoFlagType.collideW,
            zombie.iso.SpriteDetails.IsoFlagType.canPathN, zombie.iso.SpriteDetails.IsoFlagType.canPathW, zombie.iso.SpriteDetails.IsoFlagType.blocksight,
            zombie.iso.SpriteDetails.IsoFlagType.solid, zombie.iso.SpriteDetails.IsoFlagType.solidtrans, zombie.iso.SpriteDetails.IsoFlagType.exterior,
            zombie.iso.SpriteDetails.IsoFlagType.transparentN, zombie.iso.SpriteDetails.IsoFlagType.transparentW, zombie.iso.SpriteDetails.IsoFlagType.HoppableN,
            zombie.iso.SpriteDetails.IsoFlagType.HoppableW, zombie.iso.SpriteDetails.IsoFlagType.solidfloor};
        java.util.List<zombie.iso.IsoChunk> chunks = new java.util.ArrayList<>();
        int w = zombie.iso.IsoChunkMap.chunkGridWidth;
        for (int y = 0; y < w; y++) for (int x = 0; x < w; x++) { var c = map.getChunk(x, y); if (c != null && c.loaded) chunks.add(c); }
        chunks.sort(java.util.Comparator.<zombie.iso.IsoChunk>comparingInt(c -> c.wx).thenComparingInt(c -> c.wy));
        File f = Dirs.out("chunkdump-p" + (Settings.flag("parallel") ? 1 : 0) + "w" + Settings.num("workers") + ".out");
        f.getParentFile().mkdirs();
        try (PrintWriter out = new PrintWriter(f, StandardCharsets.UTF_8)) {
            for (var c : chunks) {
                for (int z = c.getMinLevel(); z <= c.getMaxLevel(); z++)
                    for (int y = 0; y < 8; y++)
                        for (int x = 0; x < 8; x++) {
                            var sq = c.getGridSquare(x, y, z);
                            if (sq == null) continue;
                            var p = sq.getProperties();
                            int bits = 0;
                            for (int i = 0; i < types.length; i++) if (p.has(types[i])) bits |= 1 << i;
                            if (sq.haveRoof) bits |= 1 << 20;
                            out.println((c.wx * 8 + x) + " " + (c.wy * 8 + y) + " " + z + " " + Integer.toHexString(bits));
                        }
            }
        }
        Log.say("chunkDump: " + chunks.size() + " chunks written to " + f);
    }
}
