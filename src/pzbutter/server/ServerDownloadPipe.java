package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.LinkedBlockingQueue;

import zombie.characters.IsoPlayer;
import zombie.core.raknet.UdpConnection;
import zombie.network.ClientChunkRequest;
import zombie.vehicles.BaseVehicle;

/**
 * P4.2 ({@code serverDownloadPriority}): server-side driving corridor prioritization, forward range allowance, and
 * thread-safe double-buffered chunk dispatch in {@code PlayerDownloadServer}.
 * <ul>
 *   <li>Extends {@code PlayerDownloadServer.isRequestInRange} along a driving player's 4-second velocity corridor
 *       (matching {@link CellsAhead}) so forward chunk requests from a fast client are not held in
 *       {@code outOfRangeRequests}.</li>
 *   <li>Prioritizes {@code ccrWaiting} batches and the head batch's chunks by squared distance to the driving player's
 *       1.5-second velocity anchor right after {@link DownloadDedupe} runs.</li>
 *   <li>Overlaps main-thread {@code SaveLoadedChunk} serialization of the next non-{@code largeArea} batch while the
 *       worker thread deflates &amp; transmits the current batch (at most 1 queued in {@code commandQ}), synchronizing
 *       {@code WorkerThread.cancelled} across all access sites.</li>
 * </ul>
 */
@On(Threads.Kind.ANY)
public final class ServerDownloadPipe {
    private ServerDownloadPipe() {}

    static final String PDS = DownloadDedupe.CLS;
    static final String WORKER = ServerLeakFixes.WORKER;

    /** Driving range-extension threshold matching {@link CellsAhead} (50 km/h in tiles/s). */
    static final float FAST = 50f / 3.6f, FAST_SQ = FAST * FAST;
    /** Priority sorting threshold (~15 km/h in tiles/s). */
    static final float SORT_MIN = 15f / 3.6f, SORT_MIN_SQ = SORT_MIN * SORT_MIN;
    static final float RANGE_LEAD_SEC = 4.0f;
    static final float PRIORITY_LEAD_SEC = 1.5f;

    public static final Guard guard = Guard.auto("serverDownloadPriority");

    /** Thread-safe replacement for {@code WorkerThread.isRequestCancelled(int)} so main and worker threads never race. */
    public static boolean isCancelled(ConcurrentLinkedQueue<Integer> cancelQ, HashSet<Integer> cancelled, int requestNumber) {
        synchronized (cancelled) {
            for (Integer n = cancelQ.poll(); n != null; n = cancelQ.poll()) cancelled.add(n);
            return cancelled.remove(requestNumber);
        }
    }

    /** Thread-safe clear for {@code WorkerThread.cancelled} inside {@code PlayerDownloadServer.update()}. */
    public static void clearCancelled(HashSet<Integer> cancelled) {
        synchronized (cancelled) {
            cancelled.clear();
        }
    }

    /**
     * Double-buffer gate replacing {@code workerThread.ready} in {@code PlayerDownloadServer.update()}.
     * Allows preparing one extra non-{@code largeArea} batch while the worker is busy, provided {@code commandQ} is empty.
     */
    public static boolean canDispatch(boolean ready, LinkedBlockingQueue<?> commandQ, List<ClientChunkRequest> ccrWaiting) {
        if (ready) return true;
        if (!guard.on || commandQ == null || ccrWaiting == null || ccrWaiting.isEmpty()) return false;
        try {
            ClientChunkRequest head = ccrWaiting.get(0);
            return head != null && !head.largeArea && commandQ.isEmpty();
        } catch (Throwable t) {
            guard.fail(t);
            return false;
        }
    }

    /** Pure forward-corridor range test: true when (tx, ty) lies within {@code radius} of the 4-second projected point. */
    static boolean inForwardCorridor(float tx, float ty, float px, float py, float vx, float vy, float radius) {
        float v2 = vx * vx + vy * vy;
        if (!(v2 > FAST_SQ)) return false;
        float speed = (float) Math.sqrt(v2);
        float lead = Math.min(speed * RANGE_LEAD_SEC, radius);
        float inv = 1.0f / speed;
        float ax = px + vx * inv * lead;
        float ay = py + vy * inv * lead;
        float dx = tx - ax, dy = ty - ay;
        return dx * dx + dy * dy <= radius * radius;
    }

    /** Replaces {@code connection.RelevantTo(x, y, radius)} in {@code PlayerDownloadServer.isRequestInRange}. */
    public static boolean inRange(UdpConnection conn, float x, float y, float radius) {
        if (conn == null) return false;
        if (conn.RelevantTo(x, y, radius)) return true;
        if (!guard.on) return false;
        try {
            IsoPlayer[] players = conn.players;
            if (players == null) return false;
            for (int i = 0; i < players.length; i++) {
                IsoPlayer p = players[i];
                if (p == null) continue;
                BaseVehicle v = p.getVehicle();
                if (v == null || v.jniLinearVelocity == null) continue;
                if (inForwardCorridor(x, y, p.getX(), p.getY(), v.jniLinearVelocity.x, v.jniLinearVelocity.z, radius))
                    return true;
            }
            return false;
        } catch (Throwable t) {
            guard.fail(t);
            return false;
        }
    }

    static float chunkDistSq(int wx, int wy, float ax, float ay) {
        float dx = (wx * 8 + 4.0f) - ax;
        float dy = (wy * 8 + 4.0f) - ay;
        return dx * dx + dy * dy;
    }

    /** Sorts chunks in ascending squared distance to the driving priority anchor (ax, ay). */
    static void sortChunksByAnchor(List<ClientChunkRequest.Chunk> chunks, float ax, float ay) {
        if (chunks == null || chunks.size() < 2) return;
        chunks.sort(Comparator.comparingDouble(c -> chunkDistSq(c.wx, c.wy, ax, ay)));
    }

    private static float batchBestDistSq(ClientChunkRequest req, float ax, float ay) {
        if (req == null) return Float.POSITIVE_INFINITY;
        if (req.largeArea) return -1.0f;   // never reorder a large-area join request behind normal batches
        List<ClientChunkRequest.Chunk> cs = req.chunks;
        if (cs == null || cs.isEmpty()) return Float.POSITIVE_INFINITY;
        float best = Float.POSITIVE_INFINITY;
        for (int i = 0, n = cs.size(); i < n; i++) {
            ClientChunkRequest.Chunk c = cs.get(i);
            float d = chunkDistSq(c.wx, c.wy, ax, ay);
            if (d < best) best = d;
        }
        return best;
    }

    /** Prioritizes waiting chunk batches and head-batch chunks toward the fastest driving player's forward anchor. */
    public static void prioritize(List<ClientChunkRequest> ccrWaiting, UdpConnection conn) {
        if (!guard.on || ccrWaiting == null || ccrWaiting.isEmpty() || conn == null) return;
        try {
            IsoPlayer[] players = conn.players;
            if (players == null) return;
            float bestV2 = SORT_MIN_SQ;
            float ax = 0f, ay = 0f;
            boolean found = false;
            for (int i = 0; i < players.length; i++) {
                IsoPlayer p = players[i];
                if (p == null) continue;
                BaseVehicle v = p.getVehicle();
                if (v == null || v.jniLinearVelocity == null) continue;
                float vx = v.jniLinearVelocity.x, vy = v.jniLinearVelocity.z;
                float v2 = vx * vx + vy * vy;
                if (v2 > bestV2) {
                    bestV2 = v2;
                    ax = p.getX() + vx * PRIORITY_LEAD_SEC;
                    ay = p.getY() + vy * PRIORITY_LEAD_SEC;
                    found = true;
                }
            }
            if (!found) return;
            final float anchorX = ax, anchorY = ay;
            if (ccrWaiting.size() > 1) {
                ccrWaiting.sort(Comparator.comparingDouble(r -> batchBestDistSq(r, anchorX, anchorY)));
            }
            ClientChunkRequest head = ccrWaiting.get(0);
            if (head != null && !head.largeArea) sortChunksByAnchor(head.chunks, anchorX, anchorY);
        } catch (Throwable t) {
            guard.fail(t);
        }
    }

    // ---- bytecode rewrites (body-only, addsFields = false) ----

    /** Rewrites {@code PlayerDownloadServer}: range corridor, double-buffered dispatch, priority sort, safe clear. */
    static byte[] rewriteServer(byte[] classFile, ClassLoader loader) {
        ClassDesc me = ClassDesc.of("pzbutter.ServerDownloadPipe");
        ClassDesc pds = ClassDesc.ofInternalName(PDS);
        ClassDesc worker = ClassDesc.ofInternalName(WORKER);
        ClassDesc conn = ClassDesc.of("zombie.core.raknet.UdpConnection");
        ClassDesc lbq = ClassDesc.of("java.util.concurrent.LinkedBlockingQueue");
        ClassDesc list = ClassDesc.of("java.util.List");
        ClassDesc hashSet = ClassDesc.of("java.util.HashSet");

        byte[] out = Edit.in(classFile, loader, PDS, "isRequestInRange(II)Z",
            Edit.at(1, Edit.call("zombie/core/raknet/UdpConnection", "RelevantTo", "(FFF)Z"),
                (cb, _, _) -> cb.invokestatic(me, "inRange",
                    MethodTypeDesc.of(ConstantDescs.CD_boolean, conn, ConstantDescs.CD_float, ConstantDescs.CD_float, ConstantDescs.CD_float))));

        return Edit.in(out, loader, PDS, "update()V",
            Edit.at(1, Edit.field(Opcode.GETFIELD, WORKER, "ready"),
                (cb, e, _) -> cb.dup()
                    .with(e)
                    .swap()
                    .getfield(worker, "commandQ", lbq)
                    .aload(0).getfield(pds, "ccrWaiting", list)
                    .invokestatic(me, "canDispatch", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_boolean, lbq, list))),
            Edit.at(1, Edit.call(PDS, "removeOlderDuplicateRequests", "()V"),
                (cb, e, _) -> cb.with(e)
                    .aload(0).getfield(pds, "ccrWaiting", list)
                    .aload(0).getfield(pds, "connection", conn)
                    .invokestatic(me, "prioritize", MethodTypeDesc.of(ConstantDescs.CD_void, list, conn))),
            Edit.at(1, Edit.call("java/util/HashSet", "clear", "()V"),
                (cb, _, _) -> cb.invokestatic(me, "clearCancelled", MethodTypeDesc.of(ConstantDescs.CD_void, hashSet))));
    }

    /** Rewrites {@code PlayerDownloadServer$WorkerThread.isRequestCancelled(int)} to synchronize on {@code cancelled}. */
    static byte[] rewriteWorker(byte[] classFile, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(classFile, WORKER);
        if (m == null) return Miss.because("ServerDownloadPipe.rewriteWorker: wrong class");
        if (Rewrites.method(m, "isRequestCancelled", "(I)Z") == null)
            return Miss.because("ServerDownloadPipe.rewriteWorker: no isRequestCancelled(I)Z");
        ClassDesc me = ClassDesc.of("pzbutter.ServerDownloadPipe");
        ClassDesc worker = ClassDesc.ofInternalName(WORKER);
        ClassDesc clq = ClassDesc.of("java.util.concurrent.ConcurrentLinkedQueue");
        ClassDesc hashSet = ClassDesc.of("java.util.HashSet");
        return Rewrites.apply(m, loader, mm -> mm.methodName().equalsString("isRequestCancelled") && mm.methodType().equalsString("(I)Z"),
            new CodeTransform() {
                @Override public void atStart(CodeBuilder cb) {
                    cb.aload(0).getfield(worker, "cancelQ", clq)
                        .aload(0).getfield(worker, "cancelled", hashSet)
                        .iload(1)
                        .invokestatic(me, "isCancelled", MethodTypeDesc.of(ConstantDescs.CD_boolean, clq, hashSet, ConstantDescs.CD_int))
                        .ireturn();
                }
                @Override public void accept(CodeBuilder cb, CodeElement e) { /* replaced body */ }
            });
    }

    static void resetForTest() {
        guard.on = false;
    }
}
