package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Label;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;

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
 *       worker thread deflates &amp; transmits the current batch (at most 2 in-flight total, 1 queued in
 *       {@code commandQ}), synchronizing {@code WorkerThread.cancelled} and per-connection packet buffer access
 *       ({@code sendChunk}/{@code sendNotRequired} on {@code PlayerDownloadServer.this}) across threads.</li>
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

    private static final class WorkerState {
        final AtomicInteger inFlight = new AtomicInteger();
        volatile boolean largeActive;
    }

    private static final WeakHashMap<Object, WorkerState> WORKERS = new WeakHashMap<>();

    static {
        WorldExit.join("serverDownloadPriority", ServerDownloadPipe::clearWorkers).holds(ServerDownloadPipe::workerCount);
    }

    static int workerCount() {
        synchronized (WORKERS) { return WORKERS.size(); }
    }

    static void clearWorkers() {
        synchronized (WORKERS) { WORKERS.clear(); }
    }

    private static WorkerState stateOf(Object worker, boolean create) {
        if (worker == null) return null;
        synchronized (WORKERS) {
            WorkerState s = WORKERS.get(worker);
            if (s == null && create) {
                s = new WorkerState();
                WORKERS.put(worker, s);
            }
            return s;
        }
    }

    /** Called at entry of {@code WorkerThread.putCommand(EThreadCommand, ClientChunkRequest)}. */
    public static void onEnqueue(Object worker, ClientChunkRequest ccr) {
        if (worker == null || ccr == null) return;
        WorkerState s = stateOf(worker, true);
        if (ccr.largeArea) s.largeActive = true;
        s.inFlight.incrementAndGet();
    }

    /**
     * Called in {@code WorkerThread.runInner()} in place of {@code this.ready = true}.
     * Keeps {@code ready == false} while a double-buffered second batch is still queued/running.
     */
    public static boolean onFinish(Object worker) {
        WorkerState s = stateOf(worker, false);
        if (s == null) return true;
        if (s.inFlight.decrementAndGet() <= 0) {
            s.inFlight.set(0);
            s.largeActive = false;
            return true;
        }
        return false;
    }

    /** Thread-safe replacement for {@code WorkerThread.isRequestCancelled(int)} so main and worker threads never race. */
    public static boolean isCancelled(ConcurrentLinkedQueue<Integer> cancelQ, HashSet<Integer> cancelled, int requestNumber) {
        synchronized (cancelled) {
            for (Integer n = cancelQ.poll(); n != null; n = cancelQ.poll()) cancelled.add(n);
            return cancelled.remove(requestNumber);
        }
    }

    /** Thread-safe clear for {@code WorkerThread.cancelled} inside {@code PlayerDownloadServer.update()}; skipped while worker is busy. */
    public static void clearCancelled(HashSet<Integer> cancelled, boolean ready, LinkedBlockingQueue<?> commandQ) {
        if (!ready || (commandQ != null && !commandQ.isEmpty())) return;
        synchronized (cancelled) {
            cancelled.clear();
        }
    }

    /**
     * Double-buffer gate replacing {@code workerThread.ready} in {@code PlayerDownloadServer.update()}.
     * Allows preparing one extra non-{@code largeArea} batch while the worker is busy (total in-flight capped at 2),
     * never overlapping a {@code largeArea} request.
     */
    public static boolean canDispatch(Object worker, boolean ready, LinkedBlockingQueue<?> commandQ, List<ClientChunkRequest> ccrWaiting) {
        if (ready) return true;
        if (!guard.on || commandQ == null || ccrWaiting == null || ccrWaiting.isEmpty()) return false;
        try {
            WorkerState s = stateOf(worker, false);
            if (s != null && (s.largeActive || s.inFlight.get() > 1)) return false;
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
                (cb, e, _) -> cb.dup().dup()
                    .with(e)
                    .swap()
                    .getfield(worker, "commandQ", lbq)
                    .aload(0).getfield(pds, "ccrWaiting", list)
                    .invokestatic(me, "canDispatch", MethodTypeDesc.of(ConstantDescs.CD_boolean,
                        ConstantDescs.CD_Object, ConstantDescs.CD_boolean, lbq, list))),
            Edit.at(1, Edit.call(PDS, "removeOlderDuplicateRequests", "()V"),
                (cb, e, _) -> cb.with(e)
                    .aload(0).getfield(pds, "ccrWaiting", list)
                    .aload(0).getfield(pds, "connection", conn)
                    .invokestatic(me, "prioritize", MethodTypeDesc.of(ConstantDescs.CD_void, list, conn))),
            Edit.at(1, Edit.call("java/util/HashSet", "clear", "()V"),
                (cb, _, _) -> cb.aload(0).getfield(pds, "workerThread", worker).dup()
                    .getfield(worker, "ready", ConstantDescs.CD_boolean)
                    .swap()
                    .getfield(worker, "commandQ", lbq)
                    .invokestatic(me, "clearCancelled", MethodTypeDesc.of(ConstantDescs.CD_void,
                        hashSet, ConstantDescs.CD_boolean, lbq))));
    }

    private static CodeTransform syncOnOwner(ClassDesc worker, ClassDesc pds) {
        return CodeTransform.ofStateful(() -> new CodeTransform() {
            Label start, end, handler;
            @Override public void atStart(CodeBuilder cb) {
                start = cb.newLabel();
                end = cb.newLabel();
                handler = cb.newLabel();
                cb.aload(0).getfield(worker, "this$0", pds).monitorenter();
                cb.labelBinding(start);
            }
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (e instanceof ReturnInstruction) {
                    cb.labelBinding(end);
                    cb.aload(0).getfield(worker, "this$0", pds).monitorexit();
                }
                cb.with(e);
            }
            @Override public void atEnd(CodeBuilder cb) {
                cb.labelBinding(handler);
                cb.aload(0).getfield(worker, "this$0", pds).monitorexit();
                cb.athrow();
                cb.exceptionCatchAll(start, end, handler);
            }
        });
    }

    /**
     * Rewrites {@code PlayerDownloadServer$WorkerThread}:
     * <ul>
     *   <li>{@code isRequestCancelled(int)}: synchronized on {@code cancelled}.</li>
     *   <li>{@code putCommand}: tracks in-flight count and {@code largeArea} state.</li>
     *   <li>{@code runInner}: sets {@code ready} via {@link #onFinish} so {@code ready} stays {@code false} while a
     *       second double-buffered batch is still pending.</li>
     *   <li>{@code sendNotRequired} and {@code sendChunk}: synchronized on {@code PlayerDownloadServer.this} so main
     *       and worker threads never race on {@code bb}/{@code sb}/{@code bbw}.</li>
     * </ul>
     */
    static byte[] rewriteWorker(byte[] classFile, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(classFile, WORKER);
        if (m == null) return Miss.because("ServerDownloadPipe.rewriteWorker: wrong class");
        if (Rewrites.method(m, "isRequestCancelled", "(I)Z") == null)
            return Miss.because("ServerDownloadPipe.rewriteWorker: no isRequestCancelled(I)Z");
        String sendNotReqDesc = "(ILzombie/network/packets/NotRequiredInZipPacket$Result;)V";
        String sendChunkDesc = "(Lzombie/network/ClientChunkRequest$Chunk;)V";
        String putCmdDesc = "(Lzombie/network/PlayerDownloadServer$EThreadCommand;Lzombie/network/ClientChunkRequest;)V";
        var snr = Rewrites.method(m, "sendNotRequired", sendNotReqDesc);
        var sc = Rewrites.method(m, "sendChunk", sendChunkDesc);
        if (snr == null || snr.code().isEmpty() || sc == null || sc.code().isEmpty())
            return Miss.because("ServerDownloadPipe.rewriteWorker: missing sendNotRequired/sendChunk");
        long snrRet = snr.code().get().elementList().stream().filter(e -> e instanceof ReturnInstruction).count();
        long scRet = sc.code().get().elementList().stream().filter(e -> e instanceof ReturnInstruction).count();
        if (snrRet != 1 || scRet != 1)
            return Miss.because("ServerDownloadPipe.rewriteWorker: unexpected returns snr=" + snrRet + " sc=" + scRet);

        ClassDesc me = ClassDesc.of("pzbutter.ServerDownloadPipe");
        ClassDesc pds = ClassDesc.ofInternalName(PDS);
        ClassDesc worker = ClassDesc.ofInternalName(WORKER);
        ClassDesc clq = ClassDesc.of("java.util.concurrent.ConcurrentLinkedQueue");
        ClassDesc hashSet = ClassDesc.of("java.util.HashSet");
        ClassDesc ccr = ClassDesc.of("zombie.network.ClientChunkRequest");

        byte[] out = Rewrites.apply(m, loader, mm -> mm.methodName().equalsString("isRequestCancelled") && mm.methodType().equalsString("(I)Z"),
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
        out = Edit.in(out, loader, WORKER, "putCommand" + putCmdDesc,
            Edit.start(cb -> cb.aload(0).aload(2).invokestatic(me, "onEnqueue",
                MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object, ccr))));
        out = Edit.in(out, loader, WORKER, "runInner()V",
            Edit.at(4, Edit.field(Opcode.PUTFIELD, WORKER, "ready"),
                (cb, e, _) -> cb.pop().aload(0)
                    .invokestatic(me, "onFinish", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object))
                    .with(e)));
        if (out == null) return null;
        ClassModel m2 = Rewrites.parseAs(out, WORKER);
        return Rewrites.apply(m2, loader,
            mm -> (mm.methodName().equalsString("sendNotRequired") && mm.methodType().equalsString(sendNotReqDesc))
               || (mm.methodName().equalsString("sendChunk") && mm.methodType().equalsString(sendChunkDesc)),
            syncOnOwner(worker, pds));
    }

    static void resetForTest() {
        clearWorkers();
        guard.on = false;
    }
}
