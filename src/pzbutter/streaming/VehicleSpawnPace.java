package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ArrayDeque;
import java.util.function.Consumer;
import java.util.function.Predicate;

import zombie.characters.IsoPlayer;
import zombie.iso.IsoChunk;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.vehicles.BaseVehicle;
import zombie.vehicles.VehiclesDB2;

/**
 * P6.3 ({@code vehicleSpawnPace}): while driving fast (&gt; {@value #DRIVE_PACE_KMH} km/h), spreads additional parked
 * vehicle {@link BaseVehicle#addToWorld()} spawns from arriving chunks across subsequent frames (1 per frame while
 * driving, 4 per frame once slowed) instead of creating every Bullet rigid body, mesh, and pathfinder obstacle inside
 * a single chunk-join lock.
 * <p>
 * The first vehicle of every chunk, any occupied vehicle, and any {@code sqlId == -1} vehicle always spawn immediately.
 * Queued vehicles flush synchronously on {@code OnSave}, drop cleanly if their chunk unloads before their turn, and
 * clear on {@link WorldExit}.
 */
@On(Threads.Kind.MAIN)
public final class VehicleSpawnPace {
    private VehicleSpawnPace() {}

    static final String ISO_CHUNK = "zombie/iso/IsoChunk";
    static final float DRIVE_PACE_KMH = 30.0f;
    static final float CATCHUP_SPEED_KMH = 15.0f;
    static final int MAX_QUEUE = 64;

    public static final Guard guard = Guard.auto("vehicleSpawnPace");

    record Pending(Object vehicle, Object chunk) {}

    private static final ArrayDeque<Pending> queue = new ArrayDeque<>(32);
    private static Object lastChunk;
    private static long lastChunkFrame = -1L;
    private static int spawnedInChunk;

    static {
        FrameEnd.join(guard, now -> drainStep());
        WorldExit.join("vehicleSpawnPace", VehicleSpawnPace::clear).beforeToo().holds(VehicleSpawnPace::queuedCount);
    }

    static int queuedCount() { return queue.size(); }

    static void clear() {
        queue.clear();
        lastChunk = null;
        lastChunkFrame = -1L;
        spawnedInChunk = 0;
    }

    /** Pure decision: defer only 2nd+ unoccupied saved parked vehicles when driving fast and queue has headroom. */
    static boolean shouldDefer(boolean enabled, boolean drivingFast, boolean occupied, boolean hasSqlId,
            int spawnedInThisChunk, int queueSize) {
        return enabled && drivingFast && !occupied && hasSqlId && spawnedInThisChunk > 0 && queueSize < MAX_QUEUE;
    }

    /** Pure enqueue helper for tests. */
    static void enqueueForTest(Object vehicle, Object chunk) {
        queue.addLast(new Pending(vehicle, chunk));
    }

    /** Pure drain step: spawns up to {@code maxSpawn} valid queued vehicles, skipping unloaded/stale entries. */
    static int drainBatch(int maxSpawn, Predicate<Pending> stillValid, Consumer<Object> spawner) {
        int spawned = 0;
        while (!queue.isEmpty() && spawned < maxSpawn) {
            Pending p = queue.pollFirst();
            if (!stillValid.test(p)) continue;
            spawner.accept(p.vehicle());
            spawned++;
        }
        return spawned;
    }

    /** Called from {@code IsoChunk.doLoadGridsquare()} in place of {@code BaseVehicle.addToWorld()}. */
    public static void addOrDefer(BaseVehicle v, IsoChunk chunk) {
        if (v == null) return;
        if (!guard.on || GameServer.server || GameClient.client || chunk == null) {
            v.addToWorld();
            return;
        }
        try {
            if (v.addedToWorld) return;
            long fn = FrameClock.frameNo;
            if (chunk != lastChunk || fn != lastChunkFrame) {
                lastChunk = chunk;
                lastChunkFrame = fn;
                spawnedInChunk = 0;
            }
            boolean occupied = v.getDriver() != null || v.hasPassenger();
            boolean defer = shouldDefer(true, maxLocalDriveSpeed() > DRIVE_PACE_KMH, occupied, v.sqlId != -1,
                spawnedInChunk, queue.size());
            spawnedInChunk++;
            if (defer) {
                queue.addLast(new Pending(v, chunk));
            } else {
                v.addToWorld();
            }
        } catch (Throwable t) {
            guard.fail(t);
            v.addToWorld();
        }
    }

    /** Called from {@code LuaPatches.TriggerEvent} on world-level events ({@code OnSave} flushes queued vehicles). */
    @Guarded("guard")
    public static void onEvent(String event) {
        if (!queue.isEmpty() && "OnSave".equals(event)) flushAll();
    }

    private static void drainStep() {
        if (queue.isEmpty()) return;
        if (!guard.on) {
            flushAll();
            return;
        }
        try {
            int budget = maxLocalDriveSpeed() < CATCHUP_SPEED_KMH ? 4 : 1;
            drainBatch(budget, VehicleSpawnPace::isLiveValid, o -> ((BaseVehicle) o).addToWorld());
        } catch (Throwable t) {
            guard.fail(t);
            flushAll();
        }
    }

    static void flushAll() {
        try {
            drainBatch(Integer.MAX_VALUE, VehicleSpawnPace::isLiveValid, o -> ((BaseVehicle) o).addToWorld());
        } catch (Throwable t) {
            guard.fail(t);
        } finally {
            queue.clear();
        }
    }

    /** Pure validity check for a deferred vehicle before calling {@code addToWorld()}. */
    static boolean isChunkStillLive(boolean addedToWorld, boolean removedFromWorld, boolean chunkLoaded,
            boolean chunkHasRefs, boolean inChunkVehicles, boolean squareMatchesChunk, boolean alreadyLoadedInDb) {
        return !addedToWorld && !removedFromWorld && chunkLoaded && chunkHasRefs
            && inChunkVehicles && squareMatchesChunk && !alreadyLoadedInDb;
    }

    private static boolean isLiveValid(Pending p) {
        BaseVehicle v = (BaseVehicle) p.vehicle();
        IsoChunk c = (IsoChunk) p.chunk();
        boolean hasRefs = c.refs != null && !c.refs.isEmpty();
        boolean inVehicles = c.vehicles != null && c.vehicles.contains(v);
        boolean sqMatches = v.square == null || v.square.chunk == c;
        boolean loadedInDb = VehiclesDB2.instance != null && VehiclesDB2.instance.isVehicleLoaded(v);
        return isChunkStillLive(v.addedToWorld, v.removedFromWorld, c.loaded, hasRefs, inVehicles, sqMatches, loadedInDb);
    }

    private static float maxLocalDriveSpeed() {
        IsoPlayer[] players = IsoPlayer.players;
        if (players == null) return 0f;
        float max = 0f;
        for (int i = 0; i < players.length; i++) {
            IsoPlayer p = players[i];
            if (p == null) continue;
            BaseVehicle v = p.getVehicle();
            if (v != null) {
                float s = Math.abs(v.getCurrentSpeedKmHour());
                if (s > max) max = s;
            }
        }
        return max;
    }

    /** Rewrites {@code IsoChunk.doLoadGridsquare()} to route {@code BaseVehicle.addToWorld()} through {@link #addOrDefer}. */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel cm = ClassFile.of().parse(classFile);
        if (!cm.thisClass().asInternalName().equals(ISO_CHUNK))
            return Miss.because("VehicleSpawnPace.rewrite: wrong class");
        int calls = 0;
        for (MethodModel m : cm.methods()) {
            CodeModel code = m.code().orElse(null);
            if (code == null || !m.methodName().equalsString("doLoadGridsquare") || !m.methodType().equalsString("()V")) continue;
            for (CodeElement e : code) if (isVehicleAddToWorld(e)) calls++;
        }
        if (calls != 1) return Miss.because("VehicleSpawnPace.rewrite: BaseVehicle.addToWorld calls=" + calls);
        ClassDesc me = ClassDesc.of("pzbutter.VehicleSpawnPace");
        ClassDesc veh = ClassDesc.of("zombie.vehicles.BaseVehicle");
        ClassDesc chunk = ClassDesc.of("zombie.iso.IsoChunk");
        return FastTransform.classFile(loader).transformClass(cm, ClassTransform.transformingMethodBodies(
            m -> m.methodName().equalsString("doLoadGridsquare") && m.methodType().equalsString("()V"),
            (cb, e) -> {
                if (isVehicleAddToWorld(e)) {
                    cb.aload(0);
                    cb.invokestatic(me, "addOrDefer", MethodTypeDesc.of(ConstantDescs.CD_void, veh, chunk));
                } else {
                    cb.with(e);
                }
            }));
    }

    private static boolean isVehicleAddToWorld(CodeElement e) {
        return e instanceof InvokeInstruction i
            && i.owner().asInternalName().equals("zombie/vehicles/BaseVehicle")
            && i.name().equalsString("addToWorld")
            && i.type().equalsString("()V");
    }

    static void resetForTest() {
        clear();
        guard.on = false;
    }
}
