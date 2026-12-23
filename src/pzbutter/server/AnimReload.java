package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import me.zed_0xff.zombie_buddy.Patch;

/** animReloadOnce: a starting server refreshes the animation sets once more before its loop, which loads every animation file a second time. In that first refresh files that are already loaded stay as they are. */
@On(Threads.Kind.ANY)
public final class AnimReload {
    private AnimReload() {}

    public static final Guard guard = new Guard("animReloadOnce");

    @Guarded("guard")
    static void init() { guard.arm(); }

    static final String CLS = "zombie/Lua/LuaManager$GlobalObject";
    private static volatile Thread booting;
    private static boolean done;
    private static long kept;

    static boolean skip(boolean ready, boolean booting, boolean sameThread) { return ready && booting && sameThread; }

    @Guarded(value = "guard", check = true)
    public static void begin() { if (!done && zombie.network.GameServer.server) { booting = Thread.currentThread(); kept = 0; } }

    @Guarded("guard")
    public static void end() {
        if (booting != Thread.currentThread()) return;
        booting = null;
        done = true;
        Log.say("animReloadOnce: " + kept + " loaded animation files kept");
    }

    /** In place of the refresh's reload(asset). Public: the rewritten class calls it. */
    public static void reload(zombie.core.skinnedmodel.advancedanimation.AnimNodeAssetManager m, zombie.asset.Asset a) {
        Thread b = booting;
        if (b != null && skip(a.isReady(), true, b == Thread.currentThread())) { kept++; return; }
        m.reload(a);
    }

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(classFile, CLS);
        if (m == null) return Miss.because("AnimReload.rewrite: not GlobalObject");
        int[] hits = {0};
        CodeTransform ct = (cb, e) -> {
            if (e instanceof InvokeInstruction i && i.name().equalsString("reload") && i.type().equalsString("(Lzombie/asset/Asset;)V")) {
                hits[0]++;
                cb.invokestatic(ClassDesc.of("pzbutter.AnimReload"), "reload", MethodTypeDesc.ofDescriptor("(Lzombie/core/skinnedmodel/advancedanimation/AnimNodeAssetManager;Lzombie/asset/Asset;)V"));
            } else cb.with(e);
        };
        byte[] out = Rewrites.apply(m, loader, x -> x.methodName().equalsString("refreshAnimSets"), ct);
        return hits[0] == 1 ? out : Miss.because("AnimReload.rewrite: expected 1 call(s), found " + hits[0]);
    }

    @Patch(className = "zombie.Lua.LuaManager$GlobalObject", methodName = "refreshAnimSets")
    @Uses({"animReloadOnce"})
    public static class Refresh {
        @Patch.OnEnter
        public static void enter() { begin(); }

        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() { end(); }
    }
}
