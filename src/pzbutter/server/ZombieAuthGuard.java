package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;

/** zombieAuthGuard: the server hands out all zombies to players in one loop; one zombie that throws ended it, and the rest got no owner. An error now costs that zombie only. */
@On(Threads.Kind.ANY)
public final class ZombieAuthGuard {
    private ZombieAuthGuard() {}

    public static final Guard guard = new Guard("zombieAuthGuard");

    @Guarded("guard")
    static void init() { guard.arm(); }

    static final String PACKER = "zombie/popman/NetworkZombiePacker", MANAGER = "zombie/popman/NetworkZombieManager";
    private static long errors;

    /** True when {@code r} ran through. With the key off its error comes out as in stock. */
    static boolean guarded(Runnable r) {
        try { r.run(); return true; }
        catch (RuntimeException e) { if (!guard.on) throw e; return false; }
    }

    /** Public: the rewritten classes call it. */
    public static void update(zombie.popman.NetworkZombieManager m, zombie.characters.IsoZombie z) {
        if (guarded(() -> m.updateAuth(z))) return;
        long n = ++errors;
        if (n <= 10 || n % 1000 == 0) Log.say("zombieAuthGuard: error " + n + ", zombie " + z.getOnlineID() + " at " + (int) z.getX() + "," + (int) z.getY() + "," + (int) z.getZ() + " skipped this time");
    }


    static byte[] rewritePacker(byte[] classFile, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(classFile, PACKER);
        if (m == null) return Miss.because("ZombieAuthGuard.rewritePacker: not NetworkZombiePacker");
        int[] hits = {0};
        CodeTransform ct = (cb, e) -> {
            if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals(MANAGER) && i.name().equalsString("updateAuth")) {
                hits[0]++;
                cb.invokestatic(ClassDesc.of("pzbutter.ZombieAuthGuard"), "update", MethodTypeDesc.ofDescriptor("(Lzombie/popman/NetworkZombieManager;Lzombie/characters/IsoZombie;)V"));
            } else cb.with(e);
        };
        byte[] out = Rewrites.apply(m, loader, null, ct);
        return hits[0] == 1 ? out : Miss.because("ZombieAuthGuard.rewritePacker: expected 1 call(s), found " + hits[0]);
    }

    static byte[] rewriteManager(byte[] classFile, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(classFile, MANAGER);
        if (m == null) return Miss.because("ZombieAuthGuard.rewriteManager: not NetworkZombieManager");
        int[] hits = {0};
        CodeTransform ct = (cb, e) -> {
            if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals(MANAGER) && i.name().equalsString("updateAuth")) {
                hits[0]++;
                cb.invokestatic(ClassDesc.of("pzbutter.ZombieAuthGuard"), "update", MethodTypeDesc.ofDescriptor("(Lzombie/popman/NetworkZombieManager;Lzombie/characters/IsoZombie;)V"));
            } else cb.with(e);
        };
        byte[] out = Rewrites.apply(m, loader, null, ct);
        return hits[0] == 1 ? out : Miss.because("ZombieAuthGuard.rewriteManager: expected 1 call(s), found " + hits[0]);
    }
}
