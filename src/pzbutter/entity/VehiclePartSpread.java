package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.MethodTransform;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.HashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import zombie.Lua.LuaManager;
import zombie.vehicles.BaseVehicle;
import zombie.vehicles.VehiclePart;
import zombie.vehicles.VehiclePartOwner;
import zombie.vehicles.VehicleParts;

/**
 * P6.1 ({@code vehiclePartSpread}): spreads per-minute Lua part updates for unoccupied, engine-off parked vehicles
 * evenly across 16 frame slots while preserving exact elapsed-time accounting, and caches
 * {@link LuaManager#getFunctionObject(String)} lookups inside {@link VehicleParts} per {@link LuaManager#env} instance.
 * <p>
 * Driven, passenger-occupied, or engine-running vehicles always run immediately, and {@code updateSignalDevice()} and
 * headlight state updates continue to run every frame for all vehicles.
 */
@On(Threads.Kind.ANY)
public final class VehiclePartSpread {
    private VehiclePartSpread() {}

    static final String CLS = "zombie/vehicles/VehicleParts";
    static final int SLOTS = 16;
    private static final int MASK = SLOTS - 1;
    private static final int MAX_CACHE = 512;

    public static final Guard guard = Guard.auto("vehiclePartSpread");

    // ponytail: plain HashMap owned by the single claimed main/server tick thread; off-thread calls fall through to stock lookup.
    private static final HashMap<String, Object> fnCache = new HashMap<>(64);
    private static Object cachedEnv;
    private static final AtomicReference<Thread> cacheThread = new AtomicReference<>();

    static {
        WorldExit.join("vehiclePartSpread", VehiclePartSpread::clearCache).holds(VehiclePartSpread::cacheSize);
    }

    static int cacheSize() { return fnCache.size(); }

    static void clearCache() {
        cacheThread.set(null);
        fnCache.clear();
        cachedEnv = null;
    }

    /** Pure slot gate: occupied or running vehicles always run; parked ones run on 1 of 16 frame slots. */
    static boolean shouldRunLuaUpdate(boolean occupied, boolean engineRunning, int vehicleKey, long frameTick) {
        if (occupied || engineRunning) return true;
        return (frameTick & MASK) == (vehicleKey & MASK);
    }

    /** Called from {@code VehicleParts.updatePart(VehiclePart)} in place of {@code part.getLuaFunction("update")}. */
    public static String updateFunction(VehiclePart part, String key, VehicleParts parts) {
        if (part == null) return null;
        if (!guard.on || parts == null) return part.getLuaFunction(key);
        try {
            VehiclePartOwner owner = parts.getOwner();
            if (owner instanceof BaseVehicle v) {
                boolean occupied = v.getDriver() != null || v.hasPassenger();
                boolean running = v.isEngineRunning();
                if (!occupied && !running) {
                    int id = v.getId();
                    int vKey = id >= 0 ? id : System.identityHashCode(v);
                    long tick = FrameClock.frameNo != 0L ? FrameClock.frameNo : (System.nanoTime() >>> 24);
                    if (!shouldRunLuaUpdate(false, false, vKey, tick)) return null;
                }
            }
            return part.getLuaFunction(key);
        } catch (Throwable t) {
            guard.fail(t);
            return part.getLuaFunction(key);
        }
    }

    /** Pure cache lookup invalidated whenever {@code env} identity changes; only caches non-null resolutions. */
    static Object lookupCached(String name, Object env, Function<String, Object> loader) {
        if (name == null || env == null) return loader.apply(name);
        if (env != cachedEnv) {
            fnCache.clear();
            cachedEnv = env;
        }
        Object hit = fnCache.get(name);
        if (hit != null) return hit;
        Object loaded = loader.apply(name);
        if (loaded != null && fnCache.size() < MAX_CACHE) fnCache.put(name, loaded);
        return loaded;
    }

    /** Called from {@code VehicleParts.callLuaVoid/callLuaBoolean} in place of {@code LuaManager.getFunctionObject}. */
    public static Object getFunction(String name) {
        if (!guard.on || name == null) return LuaManager.getFunctionObject(name);
        try {
            Thread cur = Thread.currentThread();
            Thread owner = cacheThread.get();
            if (owner == null) {
                if (!cacheThread.compareAndSet(null, cur)) return LuaManager.getFunctionObject(name);
            } else if (cur != owner) {
                return LuaManager.getFunctionObject(name);
            }
            return lookupCached(name, LuaManager.env, LuaManager::getFunctionObject);
        } catch (Throwable t) {
            guard.fail(t);
            return LuaManager.getFunctionObject(name);
        }
    }

    /** Rewrites {@code VehicleParts.updatePart} and the 5 {@code callLua*} lookup sites. */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel cm = ClassFile.of().parse(classFile);
        if (!cm.thisClass().asInternalName().equals(CLS))
            return Miss.because("VehiclePartSpread.rewrite: wrong class");
        int partCalls = 0, fnCalls = 0;
        for (MethodModel m : cm.methods()) {
            CodeModel code = m.code().orElse(null);
            if (code == null) continue;
            boolean isUpdatePart = m.methodName().equalsString("updatePart")
                && m.methodType().equalsString("(Lzombie/vehicles/VehiclePart;)Z");
            for (CodeElement e : code) {
                if (isUpdatePart && isGetLuaFunction(e)) partCalls++;
                if (isGetFunctionObject(e)) fnCalls++;
            }
        }
        if (partCalls != 1 || fnCalls != 5)
            return Miss.because("VehiclePartSpread.rewrite: partCalls=" + partCalls + ", fnCalls=" + fnCalls);
        ClassDesc me = ClassDesc.of("pzbutter.VehiclePartSpread");
        ClassDesc vp = ClassDesc.of("zombie.vehicles.VehiclePart");
        ClassDesc vps = ClassDesc.of("zombie.vehicles.VehicleParts");
        ClassTransform t = (cb, ce) -> {
            if (ce instanceof MethodModel m && m.code().isPresent()) {
                boolean isUpdatePart = m.methodName().equalsString("updatePart")
                    && m.methodType().equalsString("(Lzombie/vehicles/VehiclePart;)Z");
                cb.transformMethod(m, MethodTransform.transformingCode((b, e) -> {
                    if (isUpdatePart && isGetLuaFunction(e)) {
                        b.aload(0);
                        b.invokestatic(me, "updateFunction", MethodTypeDesc.of(ConstantDescs.CD_String, vp, ConstantDescs.CD_String, vps));
                    } else if (isGetFunctionObject(e)) {
                        b.invokestatic(me, "getFunction", MethodTypeDesc.of(ConstantDescs.CD_Object, ConstantDescs.CD_String));
                    } else {
                        b.with(e);
                    }
                }));
                return;
            }
            cb.with(ce);
        };
        return FastTransform.classFile(loader).transformClass(cm, t);
    }

    private static boolean isGetLuaFunction(CodeElement e) {
        return e instanceof InvokeInstruction i
            && i.owner().asInternalName().equals("zombie/vehicles/VehiclePart")
            && i.name().equalsString("getLuaFunction")
            && i.type().equalsString("(Ljava/lang/String;)Ljava/lang/String;");
    }

    private static boolean isGetFunctionObject(CodeElement e) {
        return e instanceof InvokeInstruction i
            && i.owner().asInternalName().equals("zombie/Lua/LuaManager")
            && i.name().equalsString("getFunctionObject")
            && i.type().equalsString("(Ljava/lang/String;)Ljava/lang/Object;");
    }

    static void resetForTest() {
        clearCache();
        guard.on = false;
    }
}
