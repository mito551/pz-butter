package pzbutter;

import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;

/** serverQuitFast: a stopping server always sleeps 5 s after it told the players to leave. With nobody connected it does not wait, otherwise one second. */
@On(Threads.Kind.ANY)
public final class ServerQuitFast {
    private ServerQuitFast() {}

    public static final Guard guard = new Guard("serverQuitFast");
    static final String CLS = "zombie/network/ServerMap";
    static final long WAIT_MS = 1000;

    @Guarded("guard")
    static void init() { guard.arm(); }

    /** players below 0: the count is unknown. */
    static long waitFor(long stock, int players) {
        return players < 0 ? stock : players == 0 ? 0 : Math.min(stock, WAIT_MS);
    }

    /** In place of QueuedQuit's Thread.sleep; an interrupt reaches the game as before. Public: the rewritten class calls it. */
    public static void sleep(long ms) throws InterruptedException {
        long wait = ms;
        int players = -1;
        if (guard.on) {
            try { players = zombie.network.GameServer.udpEngine.connections.size(); wait = waitFor(ms, players); }
            catch (Throwable t) { guard.fail(t); wait = ms; }
            Log.say("serverQuitFast: " + players + " connected, waiting " + wait + " ms");
        }
        if (wait > 0) Thread.sleep(wait);
    }

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        ClassModel m = Rewrites.parseAs(classFile, CLS);
        if (m == null) return Miss.because("ServerQuitFast.rewrite: not ServerMap");
        int[] hits = {0};
        CodeTransform ct = (cb, e) -> {
            if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("java/lang/Thread") && i.name().equalsString("sleep") && i.type().equalsString("(J)V")) {
                hits[0]++;
                cb.invokestatic(ClassDesc.of("pzbutter.ServerQuitFast"), "sleep", MethodTypeDesc.ofDescriptor("(J)V"));
            } else cb.with(e);
        };
        byte[] out = Rewrites.apply(m, loader, x -> x.methodName().equalsString("QueuedQuit"), ct);
        return hits[0] == 1 ? out : Miss.because("ServerQuitFast.rewrite: expected 1 sleep, found " + hits[0]);
    }
}
