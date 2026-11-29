package pzbutter;

/**
 * luaTickInputWake: is there anything a key or button query could answer differently this frame? True while any key or mouse button is
 * down, on the frame one is released, while the wheel moves, and whenever a controller is assigned to a player (its axes move without
 * a button). Read once a frame, after the game has polled its input. Game thread only.
 */
final class InputWake {
    private InputWake() {}

    private static final int KEYS = 256, BUTTONS = 3;
    private static final boolean[] was = new boolean[KEYS + BUTTONS];
    private static long frame = -1;
    private static boolean active;

    /** The state of key or button i (buttons after the keys). */
    interface Down { boolean at(int i); }

    static boolean active() {
        long f = LuaTick.frame();
        if (f != frame) {
            frame = f;
            try {
                active = changedOrDown(was, i -> i < KEYS ? zombie.input.GameKeyboard.isKeyDown(i) : zombie.input.Mouse.isButtonDown(i - KEYS))
                    || zombie.input.Mouse.getWheelState() != 0 || controller();
            } catch (Throwable t) {
                LuaTick.guard.fail(t);
                active = true;   // not knowing means running
            }
        }
        return active;
    }

    /** True when any is down now, or was at the last read (its release is an input too). Remembers this read. */
    static boolean changedOrDown(boolean[] last, Down now) {
        boolean any = false;
        for (int i = 0; i < last.length; i++) {
            boolean d = now.at(i);
            any |= d | last[i];
            last[i] = d;
        }
        return any;
    }

    private static boolean controller() {
        for (zombie.characters.IsoPlayer p : zombie.characters.IsoPlayer.players)
            if (p != null && p.getJoypadBind() != -1) return true;
        return false;
    }
}
