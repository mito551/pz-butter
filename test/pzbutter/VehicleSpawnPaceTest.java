package pzbutter;

import java.util.ArrayList;
import java.util.List;

/** Tests for Task 2.3c ({@link VehicleSpawnPace}). Run from SelfTest. */
final class VehicleSpawnPaceTest {
    private VehicleSpawnPaceTest() {}

    static void run() {
        deferDecisionRules();
        drainOnePerFrameSkipsUnloadedChunks();
        flushAllDrainsAllRemainingValid();
        worldExitClearsQueue();
        bytecodeRewriteVerifiesAndComposes();
        VehicleSpawnPace.resetForTest();
    }

    private static void deferDecisionRules() {
        check(!VehicleSpawnPace.shouldDefer(false, true, false, true, 1, 0), "off never defers");
        check(!VehicleSpawnPace.shouldDefer(true, false, false, true, 1, 0), "on-foot / slow never defers");
        check(!VehicleSpawnPace.shouldDefer(true, true, false, true, 0, 0), "first vehicle in chunk always spawns immediately");
        check(!VehicleSpawnPace.shouldDefer(true, true, true, true, 2, 0), "occupied vehicle never defers");
        check(!VehicleSpawnPace.shouldDefer(true, true, false, false, 2, 0), "sqlId==-1 vehicle never defers");
        check(!VehicleSpawnPace.shouldDefer(true, true, false, true, 2, VehicleSpawnPace.MAX_QUEUE), "full queue spawns inline");
        check(VehicleSpawnPace.shouldDefer(true, true, false, true, 1, 0), "2nd parked vehicle while driving fast defers");
    }

    private static void drainOnePerFrameSkipsUnloadedChunks() {
        VehicleSpawnPace.clear();
        Object chunkLive = new Object(), chunkDead = new Object();
        VehicleSpawnPace.enqueueForTest("v1", chunkDead);
        VehicleSpawnPace.enqueueForTest("v2", chunkLive);
        VehicleSpawnPace.enqueueForTest("v3", chunkLive);

        List<Object> spawned = new ArrayList<>();
        int n1 = VehicleSpawnPace.drainBatch(1, p -> p.chunk() == chunkLive, spawned::add);
        check(n1 == 1 && spawned.equals(List.of("v2")), "frame 1 skips dead chunk v1 and spawns v2: " + spawned);
        check(VehicleSpawnPace.queuedCount() == 1, "1 vehicle remains queued");

        int n2 = VehicleSpawnPace.drainBatch(1, p -> p.chunk() == chunkLive, spawned::add);
        check(n2 == 1 && spawned.equals(List.of("v2", "v3")), "frame 2 spawns v3: " + spawned);
        check(VehicleSpawnPace.queuedCount() == 0, "queue empty");

        // Chunk removed via removeFromWorld() still has loaded=true until resetForStore(), but refs is empty and sq.chunk cleared
        check(VehicleSpawnPace.isChunkStillLive(false, false, true, true, true, true, false), "live chunk passes");
        check(!VehicleSpawnPace.isChunkStillLive(false, false, true, false, true, true, false), "unloaded chunk with empty refs rejected even when loaded=true");
        check(!VehicleSpawnPace.isChunkStillLive(false, false, true, true, true, false, false), "cleared square chunk rejected");
    }

    private static void flushAllDrainsAllRemainingValid() {
        VehicleSpawnPace.clear();
        Object live = new Object();
        VehicleSpawnPace.enqueueForTest("a", live);
        VehicleSpawnPace.enqueueForTest("b", live);
        VehicleSpawnPace.enqueueForTest("c", live);
        List<Object> spawned = new ArrayList<>();
        int n = VehicleSpawnPace.drainBatch(Integer.MAX_VALUE, p -> true, spawned::add);
        check(n == 3 && spawned.equals(List.of("a", "b", "c")) && VehicleSpawnPace.queuedCount() == 0,
            "flush drains all queued in order: " + spawned);
    }

    private static void worldExitClearsQueue() {
        VehicleSpawnPace.clear();
        VehicleSpawnPace.enqueueForTest("x", new Object());
        check(VehicleSpawnPace.queuedCount() == 1, "enqueued 1");
        VehicleSpawnPace.clear();
        check(VehicleSpawnPace.queuedCount() == 0, "clear empties queue");
    }

    private static void bytecodeRewriteVerifiesAndComposes() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] stock = FastTest.bytes("zombie/iso/IsoChunk.class");
        byte[] out = VehicleSpawnPace.rewrite(stock, l);
        check(out != null && FastTransform.verifyError(out, l) == null,
            "IsoChunk rewrite verifies: " + (out == null ? "null" : FastTransform.verifyError(out, l)));
        check(VehicleSpawnPace.rewrite(out, l) == null, "already rewritten returns null");

        // Composes with StreamRewrites.joinChunk / joinFinish / ChunkPreRead
        byte[] chain = StreamRewrites.joinChunk(out, l);
        if (chain != null) check(FastTransform.verifyError(chain, l) == null, "VehicleSpawnPace -> joinChunk verifies");
        byte[] pre = ChunkPreRead.rewrite(out, l);
        if (pre != null) check(FastTransform.verifyError(pre, l) == null, "VehicleSpawnPace -> ChunkPreRead verifies");
    }

    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }
}
