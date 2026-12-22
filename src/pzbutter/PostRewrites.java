package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.Set;

/**
 * Phase K8, {@code postupdateParallel}: class rewrite of {@code zombie.iso.IsoMovingObject}.
 * <ul>
 * <li>{@code pzb$move()} is a copy of {@code postupdate()} (the movement body) in which the shared static scratch vector
 * ({@code tempo}) is read through {@link PostBatch#tempo()} (one per thread), the collision result goes into
 * {@link PostBatch#collideOut()}, {@code setMovingSquare} bails only when it would change a list, and a {@link PostBatch#hazard()} call
 * stands before every other call that leaves the zombie's own fields (virtualising the zombie, camera changes). Collision resolution
 * runs on a task under {@code PipeRewrites.collisionLock}; {@link #collisionHazards} stops it at a vehicle.</li>
 * <li>{@code DoCollide(int)}, {@code checkHitWall()} and {@code ensureOnTile()} get the same hazard call before their own shared-state
 * calls (special-object collide hooks, fence hop and climb, vaulting, removing the object from the cell's lists).</li>
 * </ul>
 * A hazard call does nothing off a batch task, so the stock methods keep their stock behaviour on the game thread.
 */
final class PostRewrites {
    private PostRewrites() {}

    static final String IMO = "zombie/iso/IsoMovingObject";
    static final String PB = "pzbutter.PostBatch";
    static final String MOVE = "pzb$move";
    static final String CWO = "zombie/pathfind/CollideWithObstacles";
    private static final String MAP2 = "zombie/pathfind/PolygonalMap2", VECTOR2F = "org/joml/Vector2f", SQUARE = "zombie.iso.IsoGridSquare";

    /** Method names whose call ends a batch task (any owner). */
    static final Set<String> HAZARDS = Set.of("Collided", "checkHitHoppable", "checkBreakHoppable", "checkVaultOver", "setMovingSquare",
        "virtualizeZombie", "virtualizeAnimal", "resolveCollision", "setInstance", "setCameraCharacter", "Remove");

    private static boolean call(CodeElement e, java.util.function.Predicate<InvokeInstruction> p) { return e instanceof InvokeInstruction i && p.test(i); }

    private static CodeTransform hazards(boolean listRemove, boolean tempo) {
        ClassDesc pb = ClassDesc.of(PB);
        return (cb, e) -> {
            if (e instanceof FieldInstruction w && w.opcode() == Opcode.PUTFIELD && w.owner().asInternalName().equals("zombie/iso/IsoCell") && w.name().equalsString("lightUpdateCount"))
                cb.invokestatic(pb, "hazard", MethodTypeDesc.of(ConstantDescs.CD_void));   // a cell-wide counter: not for a worker
            // the move between squares' lists runs on every update and usually changes nothing: it is a hazard only when it would
            if (e instanceof InvokeInstruction i && i.name().equalsString("setMovingSquare")) {
                cb.invokestatic(pb, "setMovingSquare", MethodTypeDesc.of(ConstantDescs.CD_void, ClassDesc.of("zombie.iso.IsoMovingObject"), ClassDesc.of(SQUARE)));
                return;
            }
            // the collision call's result vector is one shared static of the game
            if (tempo && e instanceof FieldInstruction f && f.opcode() == Opcode.GETSTATIC && f.name().equalsString("vector2f") && f.type().equalsString("L" + VECTOR2F + ";")) {
                cb.invokestatic(pb, "collideOut", MethodTypeDesc.of(ClassDesc.of("org.joml.Vector2f")));
                return;
            }
            // PolygonalMap2.resolveCollision is locked (collisionLock), so a task may run it
            if (call(e, i -> !i.owner().asInternalName().equals(MAP2) || !i.name().equalsString("resolveCollision")) && call(e, i -> HAZARDS.contains(i.name().stringValue()) || (listRemove && i.owner().asInternalName().equals("java/util/ArrayList") && i.name().equalsString("remove"))))
                cb.invokestatic(pb, "hazard", MethodTypeDesc.of(ConstantDescs.CD_void));
            if (tempo && e instanceof FieldInstruction f && f.opcode() == Opcode.GETSTATIC && f.owner().asInternalName().equals(IMO) && f.name().equalsString("tempo")) {
                cb.invokestatic(pb, "tempo", MethodTypeDesc.of(ClassDesc.of("zombie.iso.Vector2")));
                return;
            }
            cb.with(e);
        };
    }

    static byte[] move(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(IMO) || m.methods().stream().anyMatch(x -> x.methodName().equalsString(MOVE))) return pzbutter.Miss.because("PostRewrites.move: !m.thisClass().asInternalName().equals(IMO) || m.methods().stream().anyMatch(x -> x.method");
        MethodModel post = Rewrites.method(m, "postupdate", "()V");
        MethodModel collide = Rewrites.method(m, "DoCollide", "(I)Z"), hit = Rewrites.method(m, "checkHitWall", "()V"), ensure = Rewrites.method(m, "ensureOnTile", "()V");
        if (post == null || collide == null || hit == null || ensure == null || post.code().isEmpty()) return pzbutter.Miss.because("PostRewrites.move: post == null || collide == null || hit == null || ensure == null || post.code().isEmpty()");
        // with frame workers on, WorkerTransform has already made tempo per-thread (Scratch.get): that read stays as it is
        if (!new WorkerTransform.StaticRead(IMO, "tempo", "Lzombie/iso/Vector2;").in(post)) return pzbutter.Miss.because("PostRewrites.move: !new WorkerTransform.StaticRead(IMO, \"tempo\", \"Lzombie/iso/Vector2;\").in(post)");
        ClassFile cf = FastTransform.classFile(loader);
        MethodTypeDesc v = MethodTypeDesc.of(ConstantDescs.CD_void);
        // pass 1: the copy (the original postupdate is untouched)
        byte[] one = cf.transformClass(m, ClassTransform.endHandler(cb -> cb.withMethod(MOVE, v, ClassFile.ACC_PUBLIC | ClassFile.ACC_SYNTHETIC,
            mb -> mb.withCode(code -> code.transform(post.code().get(), hazards(false, true))))));
        // pass 2 (a second method-body transform in one chain would restore the originals): hazards inside the callees
        ClassModel m2 = cf.parse(one);
        byte[] two = cf.transformClass(m2, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("DoCollide") && x.methodType().equalsString("(I)Z")
            || x.methodName().equalsString("checkHitWall") && x.methodType().equalsString("()V"), hazards(false, false)));
        ClassModel m3 = cf.parse(two);
        byte[] three = cf.transformClass(m3, ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("ensureOnTile") && x.methodType().equalsString("()V"), hazards(true, false)));
        // getFeelerTile (called by DoCollide) writes the shared static scratch vector: the per-thread one on a task, the stock one elsewhere
        return cf.transformClass(cf.parse(three), ClassTransform.transformingMethodBodies(x -> x.methodName().equalsString("getFeelerTile"), hazards(false, true)));
    }

    /**
     * CollideWithObstacles (reached under {@code PipeRewrites.collisionLock}): a hazard before each read of a vehicle's outline,
     * which rebuilds it when the vehicle moved. A zombie near a vehicle runs the stock body; the next call releases what the
     * stopped one had collected ({@code cleanupLastCall}). Null when the class reads no outline.
     */
    static byte[] collisionHazards(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(CWO)) return pzbutter.Miss.because("PostRewrites.collisionHazards: !m.thisClass().asInternalName().equals(CWO)");
        int[] n = {0};
        ClassDesc pb = ClassDesc.of(PB);
        byte[] out = FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies((cb, e) -> {
            if (e instanceof InvokeInstruction i && i.name().equalsString("getPolyPlusRadius")) {
                n[0]++;
                cb.invokestatic(pb, "hazard", MethodTypeDesc.of(ConstantDescs.CD_void));
            }
            cb.with(e);
        }));
        return n[0] > 0 ? out : null;
    }

}
