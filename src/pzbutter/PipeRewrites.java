package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.MethodModel;
import java.lang.classfile.MethodTransform;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;

/** Phase K (worker pipeline) body rewrites. Each returns null unless every anchor was found as expected. */
final class PipeRewrites {
    private PipeRewrites() {}

    static final String MODELINST = "zombie/core/skinnedmodel/model/ModelInstance";
    static final String LOCK_LITERAL = "ModelInstance Thread Lock";

    /**
     * modelLockPerInstance, ModelInstance.&lt;init&gt;: the lock field's interned string literal (one monitor for every instance)
     * becomes {@code new Object()}. The only consumer is ModelManager$ModelSlot.Update, which takes the field's value as it finds it.
     */
    static byte[] modelLock(byte[] cf, ClassLoader loader) {
        int[] found = {0};
        CodeTransform ct = (cb, e) -> {
            if (e instanceof ConstantInstruction.LoadConstantInstruction c && LOCK_LITERAL.equals(c.constantValue())) {
                found[0]++;
                cb.new_(ClassDesc.of("java.lang.Object")).dup().invokespecial(ConstantDescs.CD_Object, "<init>", MethodTypeDesc.of(ConstantDescs.CD_void));
            } else cb.with(e);
        };
        byte[] out = BakeRewrites.on(cf, loader, MODELINST, "<init>", "()V", ct);
        return found[0] == 1 ? out : null;
    }

    static final String GROUPS = "zombie/ai/ZombieGroupManager";

    static final String ZOMBIE_SOUNDS = "zombie/characters/BaseZombieSoundManager";

    /**
     * entityUpdateParallel, ZombieGroupManager: update(IsoZombie) and findNearestGroup(FFF) become synchronized (the group list, the free
     * deque and the scratch vectors are shared by every zombie that updates on a worker). Null unless both were found.
     */
    static byte[] groupLock(byte[] cf, ClassLoader loader) {
        return synchronize(cf, loader, GROUPS, java.util.Map.of("update", "(Lzombie/characters/IsoZombie;)V", "findNearestGroup", "(FFF)Lzombie/characters/ZombieGroup;"));
    }

    static final String MAP2 = "zombie/pathfind/PolygonalMap2";
    /** The PolygonalMap2 methods that use its one LineClearCollideMain, besides render (the game thread's debug drawing). */
    static final java.util.Map<String, String> LINE_CHECKS = java.util.Map.of(
        "lineClearCollide", "(FFFFILzombie/iso/IsoMovingObject;I)Z",
        "getCollidepoint", "(FFFFILzombie/iso/IsoMovingObject;I)Lzombie/iso/Vector2;",
        "canStandAt", "(FFILzombie/vehicles/BaseVehicle;I)Z");

    /**
     * The path requests (Plan 8b-2 S2-P2): addRequest fills a plain HashMap and, in the Java pathfinder, takes from an unlocked
     * pool; cancelRequest changes the same map. A calm zombie reaches both, and the caller writes into the returned request at
     * once, so they cannot be queued for the join. The other users of the map and the pool run outside the batch.
     */
    static final java.util.Map<String, String> PATH_REQUESTS = java.util.Map.of(
        "addRequest", "(Lzombie/pathfind/IPathfinder;Lzombie/ai/astar/Mover;FFFFFF)Lzombie/pathfind/PathFindRequest;",
        "cancelRequest", "(Lzombie/ai/astar/Mover;)V");
    static final String NATIVE = "zombie/pathfind/nativeCode/PathfindNative";
    static final java.util.Map<String, String> NATIVE_REQUESTS = java.util.Map.of(
        "addRequest", "(Lzombie/pathfind/IPathfinder;Lzombie/ai/astar/Mover;FFFFFFZ)Lzombie/pathfind/nativeCode/PathFindRequest;",
        "cancelRequest", "(Lzombie/ai/astar/Mover;)V");

    /** entityUpdateParallel, PathfindNative: the path requests (see {@link #PATH_REQUESTS}). Null unless both were found. */
    static byte[] nativeRequestLock(byte[] cf, ClassLoader loader) {
        return synchronize(cf, loader, NATIVE, NATIVE_REQUESTS);   // 42.21 has another addRequest and unaudited shared fields (PipeTest): no fit there, so the workers stay off
    }

    /**
     * entityUpdateParallel, PolygonalMap2: the checker keeps its point list, point pool, vectors and vehicle shapes in fields, so
     * two zombies must not check a line at once (2026-11-28: the pool's deque broke, and stayed broken for the game thread).
     * getCollidepoint returns one of those vectors; only the pathfinding classes call it. The same rewrite locks the path
     * requests ({@link #PATH_REQUESTS}). Null unless all five were found.
     */
    static byte[] lineCheckLock(byte[] cf, ClassLoader loader) {
        var all = new java.util.HashMap<>(LINE_CHECKS);
        all.putAll(PATH_REQUESTS);
        return synchronize(cf, loader, MAP2, all);
    }

    /**
     * postupdateParallel, PolygonalMap2: both resolveCollision methods go to one CollideWithObstacles, with its lists in fields
     * and its nodes, edges and outlines in static pools, and nothing else uses that class. The same monitor as the line checks.
     */
    static byte[] collisionLock(byte[] cf, ClassLoader loader) {
        byte[] one = synchronize(cf, loader, MAP2, java.util.Map.of("resolveCollision",
            "(Lzombie/characters/IsoGameCharacter;FFLorg/joml/Vector2f;)Lorg/joml/Vector2f;"));
        return one == null ? null : synchronize(one, loader, MAP2, java.util.Map.of("resolveCollision",
            "(Lzombie/characters/IsoGameCharacter;FLorg/joml/Vector2f;)Z"));
    }

    static final String PUDDLES = "zombie/iso/IsoPuddlesCompute";

    static final String PROPS = "zombie/core/properties/PropertyContainer", SQUARE = "zombie/iso/IsoGridSquare";

    /**
     * entityUpdateParallel (8b-2 F-SHARED): initSurface sets its ready bit before it computes the surface values, so a second
     * thread could read zeros. Every getter calls it first, so the lock also publishes the values to them. Null unless found.
     */
    static byte[] surfaceCacheLock(byte[] cf, ClassLoader loader) {
        return synchronize(cf, loader, PROPS, java.util.Map.of("initSurface", "()V"));
    }

    static final String WALK = "zombie/ai/states/WalkTowardState";
    /** Of {@link #STATE_TEMPS}, the classes calm zombies reach: needed even with entityUpdateSafeStates on. */
    static final java.util.Set<String> CALM_TEMPS = java.util.Set.of(WALK, "zombie/characters/IsoZombie");

    /** AI state class -> its temporaries -> the {@link WalkScratch} call each read goes through. Each is written before it is read. */
    static final java.util.Map<String, java.util.Map<String, String>> STATE_TEMPS = java.util.Map.of(
        WALK, java.util.Map.of("temp", "temp", "worldPos", "worldPos"),
        "zombie/characters/IsoZombie", java.util.Map.of("tempBodies", "corpses"),   // a static list: the corpse search clears and fills it
        "zombie/ai/states/LungeState", java.util.Map.of("temp", "lungeTemp"),
        "zombie/vehicles/AttackVehicleState", java.util.Map.of("worldPos", "vehicleSpot"),
        "zombie/ai/states/ZombieOnGroundState", java.util.Map.of("tempVector", "groundVector", "tempVectorBonePos", "groundBone"));

    /** entityUpdateParallel: each read of a {@link #STATE_TEMPS} field goes through its call. Null unless every listed field is read. */
    static byte[] stateTemps(byte[] cf, ClassLoader loader) {
        try {
            ClassModel m = ClassFile.of().parse(cf);
            String cls = m.thisClass().asInternalName();
            var fields = STATE_TEMPS.get(cls);
            if (fields == null) return pzbutter.Miss.because("PipeRewrites.stateTemps: fields == null");
            var seen = new java.util.HashSet<String>();
            CodeTransform t = (cb, e) -> {
                cb.with(e);
                if (e instanceof java.lang.classfile.instruction.FieldInstruction f
                        && (f.opcode() == java.lang.classfile.Opcode.GETFIELD || f.opcode() == java.lang.classfile.Opcode.GETSTATIC)
                        && f.owner().asInternalName().equals(cls) && fields.containsKey(f.name().stringValue())) {
                    ClassDesc type = f.typeSymbol();
                    cb.invokestatic(ClassDesc.of("pzbutter.WalkScratch"), fields.get(f.name().stringValue()), MethodTypeDesc.of(type, type));
                    seen.add(f.name().stringValue());
                }
            };
            byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(t));
            return seen.equals(fields.keySet()) ? out : null;
        } catch (Throwable t) {
            return pzbutter.Miss.because("PipeRewrites.stateTemps: catch (Throwable t)");
        }
    }

    static final String REGIONS = "zombie/iso/areas/isoregion/data/DataRoot";

    /**
     * entityUpdateParallel (8b-2 F-SHARED): DataRoot's square lookups put the position into one shared selection object and read it
     * back, so two threads could answer each other's square, and IsoGridSquare then keeps that region. Null unless found.
     */
    static byte[] regionSelectLock(byte[] cf, ClassLoader loader) {
        return synchronize(cf, loader, REGIONS, java.util.Map.of("getSquareFlags", "(III)B",
            "getIsoChunkRegion", "(III)Lzombie/iso/areas/isoregion/regions/IsoChunkRegion;",
            "getIsoWorldRegion", "(III)Lzombie/iso/areas/isoregion/regions/IsoWorldRegion;"));
    }

    /** The same for IsoGridSquare's "is free" cache: marked ready before the answer is stored, by isFree and isNotBlocked. */
    static byte[] freeCacheLock(byte[] cf, ClassLoader loader) {
        return synchronize(cf, loader, SQUARE, java.util.Map.of("isFree", "(Z)Z", "isNotBlocked", "(Z)Z"));
    }

    /**
     * entityUpdateParallel, IsoPuddlesCompute (census S2-0, F-PUTSTATIC; calm zombies reach it for their dirt): computePuddle,
     * the class's one way in, adds its temporaries to a plain static ArrayList that the next call releases and clears, and passes
     * the square's puddle directions to its helpers through statics. Null unless found.
     */
    static byte[] puddleLock(byte[] cf, ClassLoader loader) {
        return synchronize(cf, loader, PUDDLES, java.util.Map.of("computePuddle", "(Lzombie/iso/IsoGridSquare;)F"));
    }

    /**
     * entityUpdateParallel, BaseZombieSoundManager.addCharacter becomes synchronized: it does contains + add on a shared ArrayList, and a
     * walking zombie on a worker reaches it (MoveForward, IsoZombie.DoFootstepSound(F), listener within 15 tiles; batching starts past 12).
     * The managers' update() runs on the game thread outside the batch.
     */
    static byte[] soundQueueLock(byte[] cf, ClassLoader loader) {
        return synchronize(cf, loader, ZOMBIE_SOUNDS, java.util.Map.of("addCharacter", "(Lzombie/characters/IsoZombie;)V"));
    }

    private static byte[] synchronize(byte[] cf, ClassLoader loader, String cls, java.util.Map<String, String> methods) {
        try {
            ClassModel m = ClassFile.of().parse(cf);
            if (!m.thisClass().asInternalName().equals(cls)) return pzbutter.Miss.because("PipeRewrites.synchronize: !m.thisClass().asInternalName().equals(cls)");
            int[] n = {0};
            ClassTransform t = (cb, e) -> {
                if (e instanceof MethodModel mm && mm.methodType().equalsString(methods.getOrDefault(mm.methodName().stringValue(), ""))) {
                    n[0]++;
                    cb.withMethod(mm.methodName(), mm.methodType(), mm.flags().flagsMask() | ClassFile.ACC_SYNCHRONIZED,
                        mb -> mm.forEach(el -> { if (!(el instanceof java.lang.classfile.AccessFlags)) mb.with(el); }));
                } else cb.with(e);
            };
            byte[] out = FastTransform.classFile(loader).transformClass(m, t);
            return n[0] == methods.size() ? out : null;
        } catch (Throwable t) {
            return pzbutter.Miss.because("PipeRewrites.synchronize: catch (Throwable t)");
        }
    }


    static final String EVENTS = "zombie/Lua/LuaEventManager";
    private static final ClassDesc UB = ClassDesc.of("pzbutter.UpdateBatch");

    /** The nine plain overloads triggerEvent(String, Object x 0..8): name only (Garbage and Unique variants are other names). */
    static boolean plainTrigger(MethodModel m) {
        if (!m.methodName().equalsString("triggerEvent")) return false;
        var t = m.methodTypeSymbol();
        if (!t.returnType().equals(ConstantDescs.CD_void) || t.parameterCount() < 1 || !t.parameterType(0).equals(ConstantDescs.CD_String)) return false;
        for (int i = 1; i < t.parameterCount(); i++) if (!t.parameterType(i).equals(ConstantDescs.CD_Object)) return false;
        return true;
    }

    /**
     * entityUpdateParallel, LuaEventManager.triggerEvent (all nine plain overloads): before the first instruction,
     * {@code if (UpdateBatch.capturing()) { UpdateBatch.capture(new Object[] {event, args...}); return; }}. A task thread's event is
     * replayed on the game thread in queue order; every other call (one volatile read) runs stock.
     */
    static byte[] eventCapture(byte[] cf, ClassLoader loader) {
        try {
            ClassModel m = ClassFile.of().parse(cf);
            if (!m.thisClass().asInternalName().equals(EVENTS)) return pzbutter.Miss.because("PipeRewrites.eventCapture: !m.thisClass().asInternalName().equals(EVENTS)");
            int[] n = {0};
            ClassTransform t = (cb, e) -> {
                if (e instanceof MethodModel mm && plainTrigger(mm)) {
                    n[0]++;
                    int k = mm.methodTypeSymbol().parameterCount();
                    boolean[] first = {true};
                    cb.transformMethod(mm, MethodTransform.transformingCode((c, x) -> {
                        if (first[0]) {
                            first[0] = false;
                            var go = c.newLabel();
                            c.invokestatic(UB, "capturing", MethodTypeDesc.of(ConstantDescs.CD_boolean));
                            c.ifeq(go);
                            c.ldc(k);
                            c.anewarray(ConstantDescs.CD_Object);
                            for (int i = 0; i < k; i++) { c.dup(); c.ldc(i); c.aload(i); c.aastore(); }
                            c.invokestatic(UB, "capture", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object.arrayType()));
                            c.return_();
                            c.labelBinding(go);
                        }
                        c.with(x);
                    }));
                } else cb.with(e);
            };
            byte[] out = FastTransform.classFile(loader).transformClass(m, t);
            return n[0] == 9 ? out : null;
        } catch (Throwable t) {
            return pzbutter.Miss.because("PipeRewrites.eventCapture: catch (Throwable t)");
        }
    }

    /**
     * entityUpdatePipeline: every read of GameTime.perObjectMultiplier in the class (GameTime's getters, IsoZombie.allowsInvisibleAnimationSkips,
     * FrameDelay.update: R0 2026-12-03 scanned the jar, the bucket only writes it) becomes {@code UpdateBatch.pom(gameTime)}, which answers a worker's
     * task value or the shared field. Same stack shape (the GameTime is on the stack for the getfield). Null when the class has no read.
     */
    static byte[] pomReads(byte[] cf, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(cf);
        int[] found = {0};
        CodeTransform ct = (cb, e) -> {
            if (e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETFIELD
                    && f.owner().asInternalName().equals("zombie/GameTime") && f.name().equalsString("perObjectMultiplier")) {
                found[0]++;
                cb.invokestatic(ClassDesc.of("pzbutter.UpdateBatch"), "pom", MethodTypeDesc.of(ConstantDescs.CD_float, ClassDesc.of("zombie.GameTime")));
            } else cb.with(e);
        };
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(ct));
        return found[0] > 0 ? out : null;
    }
}
