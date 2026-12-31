package pzbutter;

import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

import zombie.characters.IsoPlayer;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkMap;
import zombie.vehicles.BaseVehicle;

/**
 * P4.1 ({@code mpChunkPipeline}): raises the MP client chunk-request pipeline window in
 * {@code WorldStreamer.sendRequests} (refill low-water mark {@value #STOCK_REFILL} -&gt; {@value #PIPE_REFILL}, max
 * in-flight {@value #STOCK_MAX} -&gt; {@value #PIPE_MAX}) and widens {@code WorldStreamer.shouldSendChunk} along the
 * vehicle's forward velocity corridor by reusing {@link DriveCorridor#comparatorLead}.
 * <p>
 * Reuse notes: {@link AsyncChunkSave} already decouples {@code ChunkSaveWorker.Update} from {@code WorldStreamer}, and
 * {@link MpStreamWake} already wakes {@code WorldStreamer} on incoming chunk packets. {@code pendingRequests} holds at
 * most {@value #PIPE_MAX} items; linear scan of 64 ints takes ~30 ns (ponytail: no parallel map needed unless window
 * grows past ~256).
 */
@On(Threads.Kind.ANY)
public final class MpChunkPipeline {
    private MpChunkPipeline() {}

    static final String WORLD_STREAMER = "zombie/iso/WorldStreamer";
    static final int STOCK_REFILL = 20, PIPE_REFILL = 48;
    static final int STOCK_MAX = 40, PIPE_MAX = 64;
    static final int STOCK_RANGE = 10, MAX_CORRIDOR_DIST = 16;

    public static final Guard guard = Guard.auto("mpChunkPipeline");

    /** Replaces the hardcoded 20 low-water mark in {@code WorldStreamer.sendRequests}. */
    public static int refillFloor() {
        return guard.on ? PIPE_REFILL : STOCK_REFILL;
    }

    /** Replaces the hardcoded 40 max pending requests in {@code WorldStreamer.sendRequests}. */
    public static int maxPending() {
        return guard.on ? PIPE_MAX : STOCK_MAX;
    }

    /**
     * Pure forward-corridor acceptance check for chunks outside stock's {@code ±9}-chunk box.
     * Reuses {@link DriveCorridor#comparatorLead} so client chunk streaming and sort priority share one geometry.
     */
    static boolean inCorridor(int chunkWx, int chunkWy, float px, float py, float vx, float vy,
            float speedKmh, int gridWidth) {
        int pWx = (int) Math.floor(px / 8.0f);
        int pWy = (int) Math.floor(py / 8.0f);
        if (Math.abs(chunkWx - pWx) > MAX_CORRIDOR_DIST || Math.abs(chunkWy - pWy) > MAX_CORRIDOR_DIST) return false;
        float[] lead = new float[2];
        if (!DriveCorridor.comparatorLead(px, py, vx, vy, speedKmh, gridWidth, lead)) return false;
        int leadWx = (int) Math.floor(lead[0] / 8.0f);
        int leadWy = (int) Math.floor(lead[1] / 8.0f);
        return Math.abs(chunkWx - leadWx) < STOCK_RANGE && Math.abs(chunkWy - leadWy) < STOCK_RANGE;
    }

    /** Called only when stock {@code WorldStreamer.shouldSendChunk} would return {@code false} (WorldStreamer thread). */
    public static boolean inDriveCorridor(IsoChunk chunk) {
        if (!guard.on || chunk == null) return false;
        try {
            // Read fixed-size IsoPlayer.players[] (local players only) instead of GameClient.instance.getPlayers(),
            // which mutates an unsynchronized ArrayList on the main thread and includes remote players.
            IsoPlayer[] players = IsoPlayer.players;
            if (players == null) return false;
            int gw = IsoChunkMap.chunkGridWidth;
            for (int i = 0; i < players.length; i++) {
                IsoPlayer p = players[i];
                if (p == null) continue;
                BaseVehicle v = p.getVehicle();
                if (v == null || v.jniLinearVelocity == null) continue;
                if (inCorridor(chunk.wx, chunk.wy, p.getX(), p.getY(),
                        v.jniLinearVelocity.x, v.jniLinearVelocity.z, v.getCurrentSpeedKmHour(), gw)) {
                    return true;
                }
            }
            return false;
        } catch (Throwable t) {
            guard.fail(t);
            return false;
        }
    }

    /** Rewrites {@code WorldStreamer.sendRequests} (window limits) and {@code shouldSendChunk} (corridor fallback). */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassDesc me = ClassDesc.of("pzbutter.MpChunkPipeline");
        ClassDesc chunk = ClassDesc.of("zombie.iso.IsoChunk");
        byte[] out = Edit.in(classFile, loader, WORLD_STREAMER, "sendRequests()V",
            Edit.at(1, Edit.constant(STOCK_REFILL), (cb, _, _) -> cb.invokestatic(me, "refillFloor", MethodTypeDesc.of(ConstantDescs.CD_int))),
            Edit.at(1, Edit.constant(STOCK_MAX), (cb, _, _) -> cb.invokestatic(me, "maxPending", MethodTypeDesc.of(ConstantDescs.CD_int))));
        return Edit.in(out, loader, WORLD_STREAMER, "shouldSendChunk(Lzombie/iso/IsoChunk;)Z",
            Edit.at(1, Edit.constant(0), (cb, _, _) -> cb.aload(1).invokestatic(me, "inDriveCorridor", MethodTypeDesc.of(ConstantDescs.CD_boolean, chunk))));
    }

    static void resetForTest() {
        guard.on = false;
    }
}
