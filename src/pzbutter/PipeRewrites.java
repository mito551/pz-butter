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
        return synchronize(cf, loader, GROUPS, "update(Lzombie/characters/IsoZombie;)V", "findNearestGroup(FFF)Lzombie/characters/ZombieGroup;");
    }

    /**
     * entityUpdateParallel, BaseZombieSoundManager.addCharacter becomes synchronized: it does contains + add on a shared ArrayList, and a
     * walking zombie on a worker reaches it (MoveForward, IsoZombie.DoFootstepSound(F), listener within 15 tiles; batching starts past 12).
     * The managers' update() runs on the game thread outside the batch.
     */
    static byte[] soundQueueLock(byte[] cf, ClassLoader loader) {
        return synchronize(cf, loader, ZOMBIE_SOUNDS, "addCharacter(Lzombie/characters/IsoZombie;)V");
    }

    /** Adds ACC_SYNCHRONIZED to the named methods (name + descriptor) of owner. Null unless every one was found. */
    private static byte[] synchronize(byte[] cf, ClassLoader loader, String owner, String... methods) {
        try {
            ClassModel m = ClassFile.of().parse(cf);
            if (!m.thisClass().asInternalName().equals(owner)) return null;
            var wanted = java.util.Set.of(methods);
            int[] n = {0};
            ClassTransform t = (cb, e) -> {
                if (e instanceof MethodModel mm && wanted.contains(mm.methodName().stringValue() + mm.methodType().stringValue())) {
                    n[0]++;
                    cb.withMethod(mm.methodName(), mm.methodType(), mm.flags().flagsMask() | ClassFile.ACC_SYNCHRONIZED,
                        mb -> mm.forEach(el -> { if (!(el instanceof java.lang.classfile.AccessFlags)) mb.with(el); }));
                } else cb.with(e);
            };
            byte[] out = WorkerTransform.classFile(loader).transformClass(m, t);
            return n[0] == methods.length ? out : null;
        } catch (Throwable t) {
            return null;
        }
    }

    static final String LCC = "zombie/pathfind/LineClearCollideMain";
    /** The LineClearCollideMain methods PolygonalMap2 calls on its one lccMain (line-clear, stand-at, collide-point tests). */
    static final java.util.Set<String> LCC_ENTRIES = java.util.Set.of("isNotClear", "canStandAtOld", "canStandAtClipper", "getCollidepoint");

    /**
     * entityUpdateParallel, LineClearCollideMain: every non-private instance method becomes synchronized. PolygonalMap2 has one
     * instance (lccMain) for the game thread; its point pool (an ArrayDeque), point list, scratch shapes and PolygonalMap2's
     * collideWithObstaclesPoly (only called from here) are shared by every zombie that tests a line or a stand-at on a worker
     * (seen: NoSuchElementException in PointPool.alloc from ZombieIdleState). Null unless the four entry methods were found.
     */
    static byte[] lccLock(byte[] cf, ClassLoader loader) {
        try {
            ClassModel m = ClassFile.of().parse(cf);
            if (!m.thisClass().asInternalName().equals(LCC)) return null;
            int[] entries = {0};
            ClassTransform t = (cb, e) -> {
                if (e instanceof MethodModel mm && mm.code().isPresent() && !mm.methodName().stringValue().startsWith("<")
                        && (mm.flags().flagsMask() & (ClassFile.ACC_STATIC | ClassFile.ACC_PRIVATE | ClassFile.ACC_SYNCHRONIZED)) == 0) {
                    if (LCC_ENTRIES.contains(mm.methodName().stringValue())) entries[0]++;
                    cb.withMethod(mm.methodName(), mm.methodType(), mm.flags().flagsMask() | ClassFile.ACC_SYNCHRONIZED,
                        mb -> mm.forEach(el -> { if (!(el instanceof java.lang.classfile.AccessFlags)) mb.with(el); }));
                } else cb.with(e);
            };
            byte[] out = WorkerTransform.classFile(loader).transformClass(m, t);
            return entries[0] == LCC_ENTRIES.size() ? out : null;
        } catch (Throwable t) {
            return null;
        }
    }

    static final String EVENTS = "zombie/Lua/LuaEventManager";
    private static final ClassDesc UB = ClassDesc.of("pzbutter.UpdateBatch");

    /** The nine plain overloads triggerEvent(String, Object x 0..8): name only (Garbage and Unique variants are other names). */
    private static boolean plainTrigger(MethodModel m) {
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
            if (!m.thisClass().asInternalName().equals(EVENTS)) return null;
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
            byte[] out = WorkerTransform.classFile(loader).transformClass(m, t);
            return n[0] == 9 ? out : null;
        } catch (Throwable t) {
            return null;
        }
    }
}
