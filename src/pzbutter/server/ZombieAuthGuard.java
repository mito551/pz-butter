package pzbutter;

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
        return Edit.in(classFile, loader, PACKER, null, Edit.at(1, Edit.call(MANAGER, "updateAuth", null),
            (cb, _, _) -> cb.invokestatic(ClassDesc.of("pzbutter.ZombieAuthGuard"), "update", MethodTypeDesc.ofDescriptor("(Lzombie/popman/NetworkZombieManager;Lzombie/characters/IsoZombie;)V"))));
    }

    static byte[] rewriteManager(byte[] classFile, ClassLoader loader) {
        return Edit.in(classFile, loader, MANAGER, null, Edit.at(1, Edit.call(MANAGER, "updateAuth", null),
            (cb, _, _) -> cb.invokestatic(ClassDesc.of("pzbutter.ZombieAuthGuard"), "update", MethodTypeDesc.ofDescriptor("(Lzombie/popman/NetworkZombieManager;Lzombie/characters/IsoZombie;)V"))));
    }
}
