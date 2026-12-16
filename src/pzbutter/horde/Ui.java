package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import zombie.GameWindow;
import zombie.core.Core;

/** The UI draws into its own texture no more often than uiRenderFPS (the game's setting, 10-120). If it eats more than BUDGET ms
 *  per frame, the rate comes down gently, but never below MIN. */
public final class Ui {
    private Ui() {}

    static final float BUDGET = 2f, MIN = 30f;
    static long t0; static float ms;
    public static float cap = 120f; static boolean in;

    public static int fps(Core c) {
        int o = c.getOptionUIRenderFPS();
        if (!Sched.perfOn || !pzbutter.Settings.flag("hordeTab") || o <= MIN) return o;
        return Math.min(o, (int) cap);
    }

    public static boolean begin(boolean r, Core c) {
        if (r && zombie.gameStates.IngameState.instance != null && GameWindow.states.current == zombie.gameStates.IngameState.instance) { t0 = System.nanoTime(); in = true; }
        return r;
    }

    public static void end(Core c) {
        if (!in) return;
        in = false;
        float d = (System.nanoTime() - t0) / 1e6f; if (d > 50f) d = 50f;
        ms += (d - ms) * .05f;
        float w = ms < .1f ? 120f : GameWindow.averageFPS * BUDGET / ms;
        w = w < MIN ? MIN : w > 120f ? 120f : w;
        cap += (w - cap) * .05f;
    }
}
