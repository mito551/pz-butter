package pzbutter;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.LinkedBlockingQueue;

import zombie.network.ClientChunkRequest;

/** Tests for Task 3.2a ({@link ServerDownloadPipe}). Run from SelfTest. */
final class ServerDownloadPipeTest {
    private ServerDownloadPipeTest() {}

    static void run() {
        forwardCorridorRangeRules();
        chunkPriorityOrdersAheadFirst();
        doubleBufferDispatchGate();
        cancelledSyncIsExact();
        bytecodeRewritesVerifyAndComposeWithExistingServerRewrites();
        ServerDownloadPipe.resetForTest();
    }

    private static void forwardCorridorRangeRules() {
        // Player at (800, 800) moving East at 30 tiles/s (108 km/h), radius = 160 tiles.
        // Forward anchor = (800 + 120, 800) = (920, 800). Chunk at (1060, 800) is 260 tiles from player (>160)
        // but 140 tiles from anchor (<=160) -> accepted!
        check(ServerDownloadPipe.inForwardCorridor(1060f, 800f, 800f, 800f, 30f, 0f, 160f),
            "forward chunk in 4s driving corridor is accepted");
        // Chunk behind at (540, 800) is 380 tiles from anchor -> rejected.
        check(!ServerDownloadPipe.inForwardCorridor(540f, 800f, 800f, 800f, 30f, 0f, 160f),
            "rear chunk outside corridor is rejected");
        // Slow vehicle (36 km/h = 10 tiles/s < 50 km/h) -> rejected.
        check(!ServerDownloadPipe.inForwardCorridor(1060f, 800f, 800f, 800f, 10f, 0f, 160f),
            "slow car does not extend range");
    }

    private static void chunkPriorityOrdersAheadFirst() {
        ClientChunkRequest req = new ClientChunkRequest();
        ClientChunkRequest.Chunk rear = req.getChunk(); rear.wx = 95; rear.wy = 100;
        ClientChunkRequest.Chunk side = req.getChunk(); side.wx = 102; side.wy = 105;
        ClientChunkRequest.Chunk ahead = req.getChunk(); ahead.wx = 106; ahead.wy = 100;
        List<ClientChunkRequest.Chunk> list = new ArrayList<>(List.of(rear, side, ahead));
        // Anchor at chunk (106, 100) = tile (852, 804)
        ServerDownloadPipe.sortChunksByAnchor(list, 852f, 804f);
        check(list.get(0) == ahead && list.get(1) == side && list.get(2) == rear,
            "sorted ahead -> side -> rear: " + list.get(0).wx + "," + list.get(1).wx + "," + list.get(2).wx);
    }

    private static void doubleBufferDispatchGate() {
        ServerDownloadPipe.clearWorkers();
        Object worker = new Object();
        LinkedBlockingQueue<Object> cmdQ = new LinkedBlockingQueue<>();
        ClientChunkRequest normal = new ClientChunkRequest();
        normal.largeArea = false;
        ClientChunkRequest large = new ClientChunkRequest();
        large.largeArea = true;

        ServerDownloadPipe.guard.on = false;
        check(ServerDownloadPipe.canDispatch(worker, true, cmdQ, List.of(normal)), "ready=true always dispatches");
        check(!ServerDownloadPipe.canDispatch(worker, false, cmdQ, List.of(normal)), "off never double-buffers");

        ServerDownloadPipe.guard.on = true;
        // Batch 1 dispatched -> inFlight=1; worker popped cmdQ -> cmdQ empty -> 2nd normal batch allowed
        ServerDownloadPipe.onEnqueue(worker, normal);
        check(ServerDownloadPipe.canDispatch(worker, false, cmdQ, List.of(normal)), "on with inFlight=1 and empty commandQ allows 2nd batch");
        check(!ServerDownloadPipe.canDispatch(worker, false, cmdQ, List.of(large)), "largeArea batch never double-buffered");
        check(!ServerDownloadPipe.canDispatch(worker, false, cmdQ, List.of()), "empty ccrWaiting does not bypass ready");

        // Batch 2 dispatched -> inFlight=2; even if cmdQ emptied, 3rd batch must NOT dispatch
        ServerDownloadPipe.onEnqueue(worker, normal);
        check(!ServerDownloadPipe.canDispatch(worker, false, cmdQ, List.of(normal)), "inFlight=2 caps double-buffering even if cmdQ empty");
        // Batch 1 finishes -> ready stays false while Batch 2 is still in flight
        check(!ServerDownloadPipe.onFinish(worker), "onFinish keeps ready=false while 2nd batch remains");
        // Batch 2 finishes -> ready returns true
        check(ServerDownloadPipe.onFinish(worker), "onFinish restores ready=true when inFlight reaches 0");

        // Large-area active blocks double-buffering of subsequent normal batches until it finishes
        ServerDownloadPipe.onEnqueue(worker, large);
        check(!ServerDownloadPipe.canDispatch(worker, false, cmdQ, List.of(normal)), "active largeArea blocks concurrent normal batch");
        check(ServerDownloadPipe.onFinish(worker), "largeArea completion restores ready=true");

        // Non-empty commandQ blocks double-buffering
        ServerDownloadPipe.onEnqueue(worker, normal);
        cmdQ.add(new Object());
        check(!ServerDownloadPipe.canDispatch(worker, false, cmdQ, List.of(normal)), "non-empty commandQ caps in-flight");
        ServerDownloadPipe.clearWorkers();
    }

    private static void cancelledSyncIsExact() {
        ConcurrentLinkedQueue<Integer> q = new ConcurrentLinkedQueue<>();
        HashSet<Integer> set = new HashSet<>();
        LinkedBlockingQueue<Object> cmdQ = new LinkedBlockingQueue<>();
        q.add(42);
        q.add(99);
        check(!ServerDownloadPipe.isCancelled(q, set, 7), "7 not cancelled");
        check(ServerDownloadPipe.isCancelled(q, set, 42), "42 cancelled once");
        check(!ServerDownloadPipe.isCancelled(q, set, 42), "42 consumed on match");
        // Busy worker must NOT wipe cancelled set (99 stays until idle)
        ServerDownloadPipe.clearCancelled(set, false, cmdQ);
        check(set.contains(99), "clearCancelled does not wipe while worker busy");
        cmdQ.add(new Object());
        ServerDownloadPipe.clearCancelled(set, true, cmdQ);
        check(set.contains(99), "clearCancelled does not wipe while commandQ non-empty");
        cmdQ.clear();
        ServerDownloadPipe.clearCancelled(set, true, cmdQ);
        check(set.isEmpty(), "clearCancelled empties set when worker idle and commandQ empty");
    }

    private static void bytecodeRewritesVerifyAndComposeWithExistingServerRewrites() {
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] pds = FastTest.bytes("zombie/network/PlayerDownloadServer.class");
        byte[] out = ServerDownloadPipe.rewriteServer(pds, l);
        check(out != null && FastTransform.verifyError(out, l) == null,
            "PlayerDownloadServer rewrite verifies: " + (out == null ? "null" : FastTransform.verifyError(out, l)));

        // Composes cleanly with DownloadDedupe, DownloadOneCopy, DownloadDestroy
        byte[] c1 = DownloadDedupe.rewrite(out, l);
        check(c1 != null && FastTransform.verifyError(c1, l) == null, "-> DownloadDedupe verifies");
        byte[] c2 = DownloadOneCopy.rewrite(c1, l);
        check(c2 != null && FastTransform.verifyError(c2, l) == null, "-> DownloadOneCopy verifies");
        byte[] c3 = DownloadDestroy.rewrite(c2, l);
        check(c3 != null && FastTransform.verifyError(c3, l) == null, "-> DownloadDestroy verifies");

        byte[] wt = FastTest.bytes("zombie/network/PlayerDownloadServer$WorkerThread.class");
        byte[] wtOut = ServerDownloadPipe.rewriteWorker(wt, l);
        check(wtOut != null && FastTransform.verifyError(wtOut, l) == null,
            "WorkerThread rewrite verifies: " + (wtOut == null ? "null" : FastTransform.verifyError(wtOut, l)));
        // Composes with DownloadDeflate and ServerLeakFixes
        byte[] w1 = DownloadDeflate.rewrite(wtOut, l);
        check(w1 != null && FastTransform.verifyError(w1, l) == null, "-> DownloadDeflate verifies");
        byte[] w2 = ServerLeakFixes.stripFreeBuffersClear(w1, l);
        check(w2 != null && FastTransform.verifyError(w2, l) == null, "-> ServerLeakFixes verifies");
    }

    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }
}
