package pzbutter;

import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.invoke.VarHandle;

/**
 * renderJobPace: between two frames the render thread works through queued jobs, mostly texture uploads, for up to 10 ms. While you play it
 * stops after 4 ms, later when many wait, so a batch of new textures spreads over more frames. Nothing shows up later than it is needed:
 * a texture that is drawn before its turn is uploaded at that moment, and jobs another thread waits for still all run.
 */
@On(Threads.Kind.ANY)
public final class RenderJobPace {
    private RenderJobPace() {}

    public static final Guard guard = new Guard("renderJobPace");
    static final String CLS = "zombie/core/opengl/RenderThread";
    static final double STOCK_NS = 1.0E7;
    private static VarHandle jobs;

    @Guarded("guard")
    static void init() { guard.arm(); }

    /** 4 ms, 8 ms from 64 waiting jobs, the game's 10 ms from 96. */
    static double limitNs(boolean playing, int waiting) { return !playing || waiting >= 96 ? STOCK_NS : waiting >= 64 ? 8.0E6 : 4.0E6; }

    /** In place of the constant, asked after each job. Public: the rewritten class calls it. */
    public static double limit() {
        if (!guard.on) return STOCK_NS;
        try {
            boolean playing = zombie.characters.IsoPlayer.getInstance() != null && zombie.gameStates.GameLoadingState.loader == null;
            if (jobs == null) jobs = Game.staticField(zombie.core.opengl.RenderThread.class, "invokeOnRenderQueue_Invoking", java.util.ArrayList.class);
            return limitNs(playing, ((java.util.Collection<?>) jobs.get()).size());
        } catch (Throwable t) { guard.fail(t); return STOCK_NS; }
    }

    static byte[] rewrite(byte[] classFile, ClassLoader loader) {
        return Edit.in(classFile, loader, CLS, "flushInvokeQueue", Edit.at(1, Edit.constant((double) STOCK_NS),
            (cb, _, _) -> cb.invokestatic(ClassDesc.of("pzbutter.RenderJobPace"), "limit", MethodTypeDesc.ofDescriptor("()D"))));
    }
}
