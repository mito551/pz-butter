package pzbutter;

import zombie.ui.TextManager;
import zombie.ui.UIFont;

/**
 * joinProgressBar (O2), the stall part: while a multiplayer join waits for the world and no chunk has arrived for 5 s although
 * the streamer is still asking, the loading screen says so.
 */
public final class JoinStall {
    private JoinStall() {}

    static final Guard guard = Guard.auto("joinProgressBar");
    static final long STALL_MS = 5_000;
    private static volatile long lastChunkMs;

    /** WorldStreamer received something (any thread). */
    public static void chunk() { if (guard.on) lastChunkMs = System.currentTimeMillis(); }

    /** Seconds of silence worth showing, or 0. {@code last} 0: nothing arrived yet, counted from {@code since}. */
    static long stalled(long now, long since, long last, boolean asking) {
        long quiet = now - Math.max(since, last);
        return asking && quiet >= STALL_MS ? quiet / 1000 : 0;
    }

    private static long sinceMs, seenMs;

    /** Core.EndFrameUI entry, game thread. */
    public static void draw() {
        if (!guard.on) return;
        try {
            if (!zombie.network.GameClient.client || !(zombie.GameWindow.states.current instanceof zombie.gameStates.GameLoadingState)) return;
            long now = System.currentTimeMillis();
            if (now - seenMs > 2_000) sinceMs = now;   // a new loading screen
            seenMs = now;
            long s = stalled(now, sinceMs, lastChunkMs, zombie.iso.WorldStreamer.instance.isBusy());
            if (s == 0) return;
            var core = zombie.core.Core.getInstance();
            TextManager.instance.DrawStringCentre(UIFont.Small, core.getScreenWidth() / 2.0, core.getScreenHeight() - 60.0,
                "The server has sent no map data for " + s + " s", 1, 0.8, 0.3, 1);
        } catch (Throwable t) { guard.fail(t); }
    }
}
