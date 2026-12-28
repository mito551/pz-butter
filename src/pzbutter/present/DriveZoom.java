package pzbutter;

import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.vehicles.BaseVehicle;

/**
 * driveZoomKmh, driveZoomCap: above that speed the view comes in to the cap, one zoom level at a time, because a wide view draws the most
 * and a fast drive loads the most map. Slower, out of the car or dead, the player's own level comes back the same way. The game's automatic
 * zoom rests meanwhile: only its working copy is touched, never the player's option, so nothing can leave the option changed. Player 1 only.
 */
final class DriveZoom {
    private DriveZoom() {}

    static final Guard guard = new Guard("driveZoomKmh");
    static { FrameEnd.join(guard, now -> onFrame()); }

    interface Cam {
        float target();
        void target(float level);
        /** One zoom level in (-1) or out (1), as the mouse wheel does it. */
        void scroll(int del);
        /** The player's option. */
        boolean auto();
        /** The automatic zoom rests, or follows the player's option again. */
        void rest(boolean on);
    }

    static int limit;
    static float cap;
    private static int frames;
    private static boolean active, chosen;   // chosen: the player zoomed during this drive, so their level stays
    private static float mine, players;      // the level after our last step; the one to go back to

    static void init() {
        limit = Settings.num("driveZoomKmh");
        cap = Settings.num("driveZoomCap") / 100f;
        guard.on = Settings.enabled && limit > 0;
        if (guard.on) WorldExit.join("driveZoomKmh", () -> leave(CORE)).beforeToo();
    }

    private static void onFrame() { if (guard.on && ++frames % 15 == 0) tick(speed(), CORE); }

    /** {@code kmh}: -1 when the player drives nothing. */
    static void tick(float kmh, Cam c) {
        boolean fast = kmh >= (active ? Math.max(0, limit - 10) : limit);
        if (!active) {
            if (!fast || c.target() <= cap) return;
            active = true;
            chosen = false;
            mine = players = c.target();
            c.rest(true);
        } else if (c.target() != mine) {
            chosen = true;
            mine = players = c.target();
        }
        if (fast) {
            if (!chosen && mine > cap) step(c, -1);
        } else if (c.auto() || mine >= players || !step(c, 1) || mine >= players) {
            active = false;
            c.rest(false);
        }
    }

    private static boolean step(Cam c, int del) {
        float was = mine;
        c.scroll(del);
        mine = c.target();
        return mine != was;
    }

    /** The world ends during a drive: everything back at once. */
    static void leave(Cam c) {
        if (!active) return;
        active = false;
        c.target(players);
        c.rest(false);
    }

    private static float speed() {
        IsoPlayer p = IsoPlayer.players[0];
        BaseVehicle v = p == null || p.isDead() ? null : p.getVehicle();
        return v == null ? -1f : Math.abs(v.getCurrentSpeedKmHour());
    }

    private static final Cam CORE = new Cam() {
        public float target() { return Core.getInstance().offscreenBuffer.getTargetZoom(0); }
        public void target(float level) { Core.getInstance().offscreenBuffer.setZoomAndTargetZoom(0, level); }
        public void scroll(int del) { Core.getInstance().doZoomScroll(0, del); }
        public boolean auto() { return Core.getInstance().getAutoZoom(0); }
        public void rest(boolean on) { Core.getInstance().offscreenBuffer.autoZoom[0] = !on && auto(); }
    };
}
