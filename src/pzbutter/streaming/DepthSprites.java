package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeElement;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.util.ConcurrentModificationException;
import java.util.concurrent.locks.LockSupport;
import zombie.tileDepth.TileDepthTextureAssignmentManager;

/**
 * loaderCpuFixes, a fault of the game (C-519): when the last depth picture is loaded, the main thread walks all sprites to give each
 * its assigned depth texture, while the loading thread may still add sprites. The walk then ended with an exception and the sprites
 * behind that point had no depth texture for the whole session. Here it starts again; sprites that have theirs are skipped by the walk.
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

    private static boolean isWalk(CodeElement e) {
        return e instanceof InvokeInstruction i && i.owner().asSymbol().equals(MANAGER) && i.name().equalsString("initSprites") && i.type().equalsString("()V");
    }

    /** Both calls (last picture loaded, tile definitions loaded) go to {@link #initSprites}. Null unless there are exactly two. */
    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(OWNER)) return Miss.because("DepthSprites: another class");
        long sites = m.methods().stream().flatMap(x -> x.code().stream()).flatMap(c -> c.elementList().stream()).filter(DepthSprites::isWalk).count();
        if (sites != 2) return Miss.because("DepthSprites: sites != 2");
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies((cb, e) -> {
            if (isWalk(e)) cb.invokestatic(ClassDesc.of("pzbutter.DepthSprites"), "initSprites", MethodTypeDesc.of(ConstantDescs.CD_void, MANAGER));
            else cb.with(e);
        }));
    }
}
