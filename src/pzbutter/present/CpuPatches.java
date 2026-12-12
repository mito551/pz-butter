package pzbutter;

import me.zed_0xff.zombie_buddy.Patch;

/**
 * lowerCpuMode (SPEC 3.x): sleep after each main, lighting and render pass while the window
 * is not in front or the game is paused. Modes: 1 = paused or inactive; 2 = only when paused
 * AND inactive; 3 = always, frame cap by sleeping 1000/fps - spent - 2 ms (at least 1 ms);
 * 4 = never. A fully inactive game sleeps 32 ms (main), 100 ms (lighting), 16 ms (render);
 * otherwise 1 ms. lowerCpuMode = 0 / anything unreadable = stock.
 */
@Uses({"present"})
@On(Threads.Kind.ANY)
public final class CpuPatches {
    public static final Guard guard = new Guard("lowerCpuMode");

    public static final int MAIN = 0, RENDER = 1, LIGHT = 2;
    public static final int MAIN_DEEP_MS = 32, LIGHT_DEEP_MS = 100, RENDER_DEEP_MS = 16;
    public static final long SLEEP_MS = 1, CAP_SLACK_MS = 2;

    CpuPatches() {}

    /** lowerCpuMode, read at init: mode() runs after every main, lighting and render pass. */
    private static volatile int mode;

    @Guarded("guard")
    static void init() {
        mode = Settings.num("lowerCpuMode");
        guard.on = mode >= 1 && mode <= 3;
    }

    public static java.util.function.BooleanSupplier PAUSED = () -> zombie.GameTime.isGamePaused();
    public static java.util.function.BooleanSupplier ACTIVE = () -> org.lwjglx.opengl.Display.isActive();
    /** True during boot or world loading: lowerCpuMode must never sleep 32 ms/step while pumping boot assets. */
    public static java.util.function.BooleanSupplier LOADING = () -> {
        try {
            var states = zombie.GameWindow.states;
            if (states == null || states.current == null) return true;
            return !(states.current instanceof zombie.gameStates.MainScreenState || states.current instanceof zombie.gameStates.IngameState);
        } catch (Throwable t) { return false; }
    };
    public static java.util.function.IntSupplier FPS = () -> zombie.core.PerformanceSettings.getLockFPS();
    public static java.util.function.LongConsumer SLEEP = ms -> {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    };

    public static int mode() { return mode; }

    private static long deepMs(int thread) {
        return thread == MAIN ? MAIN_DEEP_MS : thread == LIGHT ? LIGHT_DEEP_MS : RENDER_DEEP_MS;
    }

    /** ms to sleep after one pass; 0 = stock (never). Modes 1/2 never sleep in an active unpaused window or while booting/loading. */
    public static long sleepMs(int thread, long spentMs) {
        int m = mode();
        if (m <= 0 || m == 4) return 0;
        if (LOADING.getAsBoolean()) return 0;
        boolean paused = PAUSED.getAsBoolean();
        boolean active = ACTIVE.getAsBoolean();
        if (!active) {
            if (m == 2) return paused ? SLEEP_MS : 0;
            return deepMs(thread);
        }
        if (m == 3) {
            int fps = FPS.getAsInt();
            if (fps <= 0) return SLEEP_MS;
            return Math.max(SLEEP_MS, (1000 / fps) - spentMs - CAP_SLACK_MS);
        }
        return paused ? SLEEP_MS : 0;
    }

    public static long spent(long enterNs) {
        return Math.max(0, (System.nanoTime() - enterNs) / 1_000_000L);
    }

    public static long mainEnterNs, renderEnterNs, lightEnterNs;

    @Patch(className = "zombie.GameWindow", methodName = "mainThreadStep")
    public static class MainPass {
        @Patch.OnEnter
        public static void enter() {
            mainEnterNs = System.nanoTime();
        }

        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() {
            if (!guard.on) return;
            try {
                long ms = sleepMs(MAIN, spent(mainEnterNs));
                if (ms > 0) SLEEP.accept(ms);
            } catch (Throwable t) {
                guard.fail(t);
            }
        }
    }

    @Patch(className = "zombie.core.opengl.RenderThread", methodName = "renderStep")
    public static class RenderPass {
        @Patch.OnEnter
        public static void enter() {
            renderEnterNs = System.nanoTime();
        }

        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() {
            if (!guard.on) return;
            try {
                long ms = sleepMs(RENDER, spent(renderEnterNs));
                if (ms > 0) SLEEP.accept(ms);
            } catch (Throwable t) {
                guard.fail(t);
            }
        }
    }

    @Patch(className = "zombie.iso.LightingThread", methodName = "runInner")
    public static class LightPass {
        @Patch.OnEnter
        public static void enter() {
            lightEnterNs = System.nanoTime();
        }

        @Patch.OnExit(onThrowable = Throwable.class)
        public static void exit() {
            if (!guard.on) return;
            try {
                long ms = sleepMs(LIGHT, spent(lightEnterNs));
                if (ms > 0) SLEEP.accept(ms);
            } catch (Throwable t) {
                guard.fail(t);
            }
        }
    }
}
