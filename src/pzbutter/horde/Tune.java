package pzbutter.horde;

// Adapted from pz-horde (MIT License, Copyright (c) 2026 holydrug).
import zombie.GameWindow;
import zombie.core.PerformanceSettings;
import zombie.core.SpriteRenderer;

/**
 * The scheduler's auto-tune with NEGATIVE feedback: as load grows load grows (1.0 -> 3.5) and far periods STRETCH instead of
 * squeezing toward 1 (that removes the death spiral). q: 0 = maximum unload, 1 = maximum smoothness. The nearest Cfg.near
 * (24..60) and striking zombies always run every frame.
 */
public final class Tune {
    private Tune() {}

    /** near: run every frame; full: drawn as a real model; the rest draw as impostors. */
    static volatile int near = 40, full = 150, targetFps = 60;
    /** Fewer zombies than this: run everyone every frame. */
    static volatile int crowd = 60;

    static float q = 0.5f, f = full, work = 12, wait, load = 1f;
    static int r2 = near * 5 / 2, r4 = near * 13 / 2, r8 = 260, touch = 60;
    static boolean was, far;
    static float hold, calm, max = 130;

    static void frame(float frameMs) {
        float w = SpriteRenderer.getWaitTime() / 1e6f, g = GameWindow.getUpdateTime() / 1e6f - w;
        if (g > 0 && g < 500) work += (g - work) * 0.08f;
        wait += (w - wait) * 0.08f;
        boolean tune = pzbutter.Settings.hordeArmed("hordeTune");
        if (!tune || !Sched.on) {
            if (was || !tune) { was = false; load = 1f; set(0.5f, full); }
            return;
        }
        if (!was) { was = true; q = 0.5f; f = full; load = 1f; hold = 0; calm = 0; }
        float dt = Math.min(0.1f, frameMs / 1000f);
        float T = 1000f / Math.max(30, Math.min(targetFps, PerformanceSettings.getLockFPS()));
        // Negative feedback on the game thread (work vs 70..85 % of the budget T):
        if (work > T * 0.85f) {
            float over = work / T - 0.85f;
            q -= dt * Math.min(1.8f, over * 3.0f + 0.15f);
            load += dt * Math.min(2.0f, over * 2.5f + 0.20f);
        } else if (work < T * 0.70f) {
            q += dt * 0.15f;
            load -= dt * 0.35f;
        }
        q = q < 0f ? 0f : q > 1f ? 1f : q;
        load = load < 1f ? 1f : load > 3.5f ? 3.5f : load;
        // Render thread: when the game waits for it and the frame runs long, the 3D-model count comes down gently.
        if (wait > 0.7f && frameMs > T * 1.06f) { f -= dt * 35f; calm = 0; }
        else if (wait < 0.4f || frameMs < T * 0.9f) { if ((calm += dt) > 4f) f += dt * 8f; }
        else calm = 0;
        float fMin = Math.min(40, full);
        f = f < fMin ? fMin : f > full * 2 ? full * 2 : f;
        if ((hold -= dt) <= 0) { hold = 0.25f; set(q, (int) f); }
    }

    static void set(float q, int full) {
        boolean nearBit = pzbutter.Settings.flag("hordeNear"), farBit = pzbutter.Settings.flag("hordeFar");
        int nMin = nearBit ? 20 : 24;
        far = farBit;
        touch = nearBit ? 25 : 48;
        near = nMin + (int) (q * 36);   // the 24..60 nearest always run every frame
        Tune.full = full;
        if (far) {
            r2 = 45 + (int) (q * 180); r4 = 100 + (int) (q * 380); r8 = 240 + (int) (q * 500);
            max = 55 + q * 165;   // hard ceiling of unforced updates per frame: 55..220
        } else {
            r2 = 60 + (int) (q * 200); r4 = 140 + (int) (q * 420); r8 = 300 + (int) (q * 500);
            max = 65 + q * 155;
        }
    }
}
