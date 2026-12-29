package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ConcurrentModificationException;
import java.util.concurrent.locks.LockSupport;
import zombie.tileDepth.TileDepthTextureAssignmentManager;
import zombie.tileDepth.TileDepthTextureManager;

/**
 * loaderCpuFixes, a fault of the game (C-519, C-550): when the last depth picture is loaded, the main thread walks all sprites to give
 * each its depth texture, while the loading thread may still add sprites. A walk then ended with an exception and the sprites behind
 * that point had no depth texture for the whole session. Here it starts again. There are two walks: the textures manager's own (it
 * clears all sprites first, so a new try is clean) and the assignment manager's (sprites that have theirs are skipped).
 */
@On(Threads.Kind.MAIN)
public final class DepthSprites {
    private DepthSprites() {}

    static final int TRIES = 200;   // 1 ms apart, while the loading screen is up

    /** Stands where the game called {@code manager.initSprites()}. */
    public static void initSprites(TileDepthTextureAssignmentManager manager) {
        if (VehicleZones.guard.on) untilDone(manager::initSprites);
        else manager.initSprites();
    }

    /** Stands where the game called {@code this.initSprites()}, just before the walk above. */
    public static void initSprites(TileDepthTextureManager manager) {
        if (VehicleZones.guard.on) untilDone(manager::initSprites);
        else manager.initSprites();
    }

    static void untilDone(Runnable walk) {
        for (int i = 1; ; i++) {
            try {
                walk.run();
                if (i > 1) Log.say("depth textures of the sprites: done at try " + i + ", the loading thread was adding sprites");
                return;
            } catch (ConcurrentModificationException e) {
                if (i == TRIES) throw e;   // what the game does at the first one
                LockSupport.parkNanos(1_000_000);
            }
        }
    }

    static final String OWNER = "zombie/tileDepth/TileDepthTextureManager";
    private static final ClassDesc MANAGER = ClassDesc.of("zombie.tileDepth.TileDepthTextureAssignmentManager");
    private static final ClassDesc TEXTURES = ClassDesc.of("zombie.tileDepth.TileDepthTextureManager");

    private static boolean isWalk(CodeElement e, String owner) {
        return e instanceof InvokeInstruction i && i.owner().asInternalName().equals(owner) && i.name().equalsString("initSprites") && i.type().equalsString("()V");
    }

    private static final String SPRITES_OF_ASSIGNMENTS = "zombie/tileDepth/TileDepthTextureAssignmentManager";

    /** Both walks at both places (last picture loaded, tile definitions loaded) go here. Null unless there are exactly two of each. */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(OWNER)) return Miss.because("DepthSprites: another class");
        var code = m.methods().stream().flatMap(x -> x.code().stream()).flatMap(c -> c.elementList().stream()).toList();
        for (String owner : new String[] {OWNER, SPRITES_OF_ASSIGNMENTS})
            if (code.stream().filter(e -> isWalk(e, owner)).count() != 2) return Miss.because("DepthSprites: sites != 2");
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies((cb, e) -> {
            if (isWalk(e, OWNER)) redirect(cb, TEXTURES);
            else if (isWalk(e, SPRITES_OF_ASSIGNMENTS)) redirect(cb, MANAGER);
            else cb.with(e);
        }));
    }

    private static void redirect(CodeBuilder cb, ClassDesc manager) {
        cb.invokestatic(ClassDesc.of("pzbutter.DepthSprites"), "initSprites", MethodTypeDesc.of(ConstantDescs.CD_void, manager));
    }
}
