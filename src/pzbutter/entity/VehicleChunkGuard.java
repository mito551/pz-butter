package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.IdentityHashMap;

import zombie.core.math.PZMath;
import zombie.core.physics.WorldSimulation;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoMetaGrid;
import zombie.iso.IsoWorld;
import zombie.network.GameClient;
import zombie.network.GameServer;
import zombie.vehicles.BaseVehicle;

/**
 * P3.1 ({@code vehicleChunkGuard}): prevents physics freezes on trailing-edge chunks during fast driving and hoists
 * {@link BaseVehicle#checkSurroundingChunks()} out of Bullet's multi-substep loop so each vehicle checks once per
 * physics frame unless it crosses a chunk boundary.
 * <p>
 * Directional rule: when a local/SP vehicle moves faster than {@value #MIN_SPEED_KMH} km/h with a valid horizontal
 * velocity vector, require its current chunk plus every valid neighbor in the forward velocity half-space
 * ({@code dx * nx + dy * nz >= -0.15f}); strictly rear trailing-edge chunks do not freeze physics. Stationary or slow
 * vehicles keep the stock 3x3 check, and an unloaded current chunk always freezes physics.
 */
@On(Threads.Kind.MAIN)
public final class VehicleChunkGuard {
    private VehicleChunkGuard() {}

    static final String WORLD_SIM = "zombie/core/physics/WorldSimulation";
    static final String BASE_VEHICLE = "zombie/vehicles/BaseVehicle";
    static final float MIN_SPEED_KMH = 5.0f;
    static final float MIN_VEL_SQ = 0.25f;
    static final float HALF_SPACE_DOT = -0.15f;
    private static final int MAX_TRACKED = 512;

    public static final Guard guard = Guard.auto("vehicleChunkGuard");

    private static int physFrameSeq;
    // ponytail: per-vehicle [frameSeq, packedChunk] in an IdentityHashMap capped at 512 entries;
    // upgrade to a field on BaseVehicle if tracked vehicles ever exceed 512 in a single cell.
    private static final IdentityHashMap<Object, long[]> lastChecked = new IdentityHashMap<>(64);

    static {
        WorldExit.join("vehicleChunkGuard", VehicleChunkGuard::clear).holds(VehicleChunkGuard::trackedCount);
    }

    static int trackedCount() { return lastChecked.size(); }

    static void clear() {
        lastChecked.clear();
        physFrameSeq = 0;
    }

    /** Called at entry of {@code WorldSimulation.updatePhysic()}. */
    public static void beginFrame() {
        physFrameSeq++;
    }

    static long packChunk(int wx, int wy) {
        return (((long) wx) << 32) | (wy & 0xFFFF_FFFFL);
    }

    /** Pure substep hoist decision: true when this vehicle was already checked in {@code frameSeq} at {@code packedChunk}. */
    static boolean shouldSkipCheck(Object vehicle, int frameSeq, long packedChunk) {
        long[] slot = lastChecked.get(vehicle);
        if (slot != null) {
            if (slot[0] == frameSeq && slot[1] == packedChunk) return true;
            slot[0] = frameSeq;
            slot[1] = packedChunk;
            return false;
        }
        if (lastChecked.size() >= MAX_TRACKED) lastChecked.clear();
        lastChecked.put(vehicle, new long[] { frameSeq, packedChunk });
        return false;
    }

    /** Called from {@code WorldSimulation.updateVehiclePhysics()} in place of {@code BaseVehicle.checkSurroundingChunks()}. */
    public static void checkIfNeeded(BaseVehicle v) {
        if (v == null) return;
        if (!guard.on) {
            v.checkSurroundingChunks();
            return;
        }
        try {
            WorldSimulation ws = WorldSimulation.instance;
            if (ws != null && v.jniTransform != null && v.jniTransform.origin != null) {
                int wx = PZMath.fastfloor(v.jniTransform.origin.x + ws.offsetX) / 8;
                int wy = PZMath.fastfloor(v.jniTransform.origin.z + ws.offsetY) / 8;
                if (shouldSkipCheck(v, physFrameSeq, packChunk(wx, wy))) return;
            }
            v.checkSurroundingChunks();
        } catch (Throwable t) {
            guard.fail(t);
            v.checkSurroundingChunks();
        }
    }

    /** Pure neighbor requirement: center is always required; moving vehicles require the forward + lateral half-space. */
    static boolean needNeighbor(int dx, int dy, boolean directional, float nx, float nz) {
        if (dx == 0 && dy == 0) return true;
        if (!directional) return true;
        return dx * nx + dy * nz >= HALF_SPACE_DOT;
    }

    /** Pure corridor check (for unit testing the full rule without constructing game objects). */
    static boolean evalCorridor(int wx, int wy, float speedKmh, float vx, float vz, boolean localPhysics,
            java.util.function.BiPredicate<Integer, Integer> valid,
            java.util.function.BiPredicate<Integer, Integer> loaded) {
        if (valid.test(wx, wy) && !loaded.test(wx, wy)) return false;
        boolean directional = false;
        float nx = 0f, nz = 0f;
        if (localPhysics && Math.abs(speedKmh) > MIN_SPEED_KMH) {
            float v2 = vx * vx + vz * vz;
            if (v2 > MIN_VEL_SQ) {
                float inv = (float) (1.0 / Math.sqrt(v2));
                nx = vx * inv;
                nz = vz * inv;
                directional = true;
            }
        }
        for (int dy = -1; dy <= 1; dy++) {
            for (int dx = -1; dx <= 1; dx++) {
                if (dx == 0 && dy == 0) continue;
                if (!needNeighbor(dx, dy, directional, nx, nz)) continue;
                int cx = wx + dx, cy = wy + dy;
                if (!valid.test(cx, cy)) continue;
                if (!loaded.test(cx, cy)) return false;
            }
        }
        return true;
    }

    /** Called from {@code BaseVehicle.checkSurroundingChunks()} in place of {@code BaseVehicle.hasChunksAllAround()}. */
    public static boolean hasChunks(BaseVehicle v) {
        if (v == null) return true;
        try {
            WorldSimulation ws = WorldSimulation.instance;
            IsoWorld world = IsoWorld.instance;
            if (ws == null || world == null || world.currentCell == null || v.jniTransform == null || v.jniTransform.origin == null) return true;
            IsoMetaGrid meta = world.getMetaGrid();
            IsoCell cell = world.currentCell;
            if (meta == null) return true;
            int wx = PZMath.fastfloor(v.jniTransform.origin.x + ws.offsetX) / 8;
            int wy = PZMath.fastfloor(v.jniTransform.origin.z + ws.offsetY) / 8;
            if (meta.isValidChunk(wx, wy)) {
                IsoChunk center = cell.getChunk(wx, wy);
                if (center == null || !center.loaded) return false;
            }
            boolean directional = false;
            float nx = 0f, nz = 0f;
            if (guard.on && ((!GameClient.client && !GameServer.server) || v.isLocalPhysicSim())) {
                float spd = Math.abs(v.getCurrentSpeedKmHour());
                if (spd > MIN_SPEED_KMH && v.jniLinearVelocity != null) {
                    float vx = v.jniLinearVelocity.x, vz = v.jniLinearVelocity.z;
                    float v2 = vx * vx + vz * vz;
                    if (v2 > MIN_VEL_SQ) {
                        float inv = (float) (1.0 / Math.sqrt(v2));
                        nx = vx * inv;
                        nz = vz * inv;
                        directional = true;
                    }
                }
            }
            for (int dy = -1; dy <= 1; dy++) {
                for (int dx = -1; dx <= 1; dx++) {
                    if (dx == 0 && dy == 0) continue;
                    if (!needNeighbor(dx, dy, directional, nx, nz)) continue;
                    int cx = wx + dx, cy = wy + dy;
                    if (!meta.isValidChunk(cx, cy)) continue;
                    IsoChunk ch = cell.getChunk(cx, cy);
                    if (ch == null || !ch.loaded) return false;
                }
            }
            return true;
        } catch (Throwable t) {
            guard.fail(t);
            return true;
        }
    }

    /** Rewrites {@code WorldSimulation.updatePhysic} (entry hook) and {@code updateVehiclePhysics} (check hoist). */
    static byte[] rewriteWorldSim(byte[] classFile, ClassLoader loader) {
        ClassModel cm = ClassFile.of().parse(classFile);
        if (!cm.thisClass().asInternalName().equals(WORLD_SIM))
            return Miss.because("VehicleChunkGuard.rewriteWorldSim: wrong class");
        boolean hasUpdatePhysic = false;
        int checkCalls = 0;
        for (MethodModel m : cm.methods()) {
            CodeModel code = m.code().orElse(null);
            if (code == null) continue;
            if (m.methodName().equalsString("updatePhysic") && m.methodType().equalsString("()V")) hasUpdatePhysic = true;
            else if (m.methodName().equalsString("updateVehiclePhysics") && m.methodType().equalsString("()V")) {
                for (CodeElement e : code) if (isCheckSurrounding(e)) checkCalls++;
            }
        }
        if (!hasUpdatePhysic || checkCalls != 1)
            return Miss.because("VehicleChunkGuard.rewriteWorldSim: updatePhysic=" + hasUpdatePhysic + ", checkCalls=" + checkCalls);
        ClassDesc me = ClassDesc.of("pzbutter.VehicleChunkGuard");
        ClassDesc veh = ClassDesc.of("zombie.vehicles.BaseVehicle");
        ClassTransform t = (cb, ce) -> {
            if (ce instanceof MethodModel m && m.methodType().equalsString("()V")) {
                if (m.methodName().equalsString("updatePhysic")) {
                    cb.transformMethod(m, java.lang.classfile.MethodTransform.transformingCode(new java.lang.classfile.CodeTransform() {
                        @Override public void atStart(CodeBuilder b) {
                            b.invokestatic(me, "beginFrame", MethodTypeDesc.of(ConstantDescs.CD_void));
                        }
                        @Override public void accept(CodeBuilder b, CodeElement e) { b.with(e); }
                    }));
                    return;
                }
                if (m.methodName().equalsString("updateVehiclePhysics")) {
                    cb.transformMethod(m, java.lang.classfile.MethodTransform.transformingCode((b, e) -> {
                        if (isCheckSurrounding(e)) b.invokestatic(me, "checkIfNeeded", MethodTypeDesc.of(ConstantDescs.CD_void, veh));
                        else b.with(e);
                    }));
                    return;
                }
            }
            cb.with(ce);
        };
        return FastTransform.classFile(loader).transformClass(cm, t);
    }

    /** Rewrites {@code BaseVehicle.checkSurroundingChunks()} to route {@code hasChunksAllAround()} through {@link #hasChunks}. */
    static byte[] rewriteVehicle(byte[] classFile, ClassLoader loader) {
        ClassModel cm = ClassFile.of().parse(classFile);
        if (!cm.thisClass().asInternalName().equals(BASE_VEHICLE))
            return Miss.because("VehicleChunkGuard.rewriteVehicle: wrong class");
        int calls = 0;
        for (MethodModel m : cm.methods()) {
            CodeModel code = m.code().orElse(null);
            if (code == null || !m.methodName().equalsString("checkSurroundingChunks") || !m.methodType().equalsString("()V")) continue;
            for (CodeElement e : code) if (isHasChunksAllAround(e)) calls++;
        }
        if (calls != 1) return Miss.because("VehicleChunkGuard.rewriteVehicle: hasChunksAllAround calls=" + calls);
        ClassDesc me = ClassDesc.of("pzbutter.VehicleChunkGuard");
        ClassDesc veh = ClassDesc.of("zombie.vehicles.BaseVehicle");
        return FastTransform.classFile(loader).transformClass(cm, ClassTransform.transformingMethodBodies(
            m -> m.methodName().equalsString("checkSurroundingChunks") && m.methodType().equalsString("()V"),
            (cb, e) -> {
                if (isHasChunksAllAround(e)) cb.invokestatic(me, "hasChunks", MethodTypeDesc.of(ConstantDescs.CD_boolean, veh));
                else cb.with(e);
            }));
    }

    private static boolean isCheckSurrounding(CodeElement e) {
        return e instanceof InvokeInstruction i
            && i.owner().asInternalName().equals(BASE_VEHICLE)
            && i.name().equalsString("checkSurroundingChunks")
            && i.type().equalsString("()V");
    }

    private static boolean isHasChunksAllAround(CodeElement e) {
        return e instanceof InvokeInstruction i
            && i.owner().asInternalName().equals(BASE_VEHICLE)
            && i.name().equalsString("hasChunksAllAround")
            && i.type().equalsString("()Z");
    }

    static void resetForTest() {
        clear();
        guard.on = false;
    }
}
