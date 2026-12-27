package pzbutter;

import java.lang.reflect.Field;
import java.util.Arrays;

import org.lwjglx.input.GamepadState;
import zombie.input.ControllerState;
import zombie.input.ControllerStateCache;

/** keyboardFresh for the controller: Input.updateGameThread reads first and swaps afterwards, so the game's step acts on the poll of the step before. */
final class ControllerFreshTest {
    private static Field polled, created, pads;

    static void run() throws Exception {
        polled = Game.fieldOf(ControllerState.class, "wasPolled");
        created = Game.fieldOf(ControllerState.class, "isCreated");
        pads = Game.fieldOf(ControllerState.class, "gamepadState");
        boolean fresh = FramePacer.fresh, guard = FramePacer.inputGuard.on;
        try {
            FramePacer.inputGuard.on = true;
            FramePacer.fresh = false;
            check("0 0 1 0 0", steps(false));   // the game: the press of poll 2 is seen in step 3
            FramePacer.fresh = true;
            check("0 1 0 0 0", steps(false));   // seen in its own step, once
            check("0 0 1 0 0", steps(true));    // polled while the step was reading: kept for the next one, not lost
            assert !DeliveryPatches.controllerSwapped() : "outside the update the game's swap works as always";
        } finally { FramePacer.fresh = fresh; FramePacer.inputGuard.on = guard; }
    }

    /** Five steps with a press in the second poll only; {@code late}: each poll arrives between the step's start and its end. What each step saw. */
    private static String steps(boolean late) throws Exception {
        ControllerStateCache c = new ControllerStateCache();
        poll(c, 0);
        c.swap();   // the game's first update: nothing polled so far
        StringBuilder saw = new StringBuilder();
        for (int step = 1; step <= 5; step++) {
            if (!late) poll(c, step == 2 ? 1 : 0);
            DeliveryPatches.onControllerUpdate(c);
            saw.append(((GamepadState[]) pads.get(c.getState()))[0].hatState).append(' ');
            if (late) poll(c, step == 2 ? 1 : 0);
            if (!DeliveryPatches.controllerSwapped()) c.swap();   // the game's own, at the end of its update
            DeliveryPatches.onControllerUpdated();
        }
        return saw.toString().trim();
    }

    /** ControllerStateCache.poll without a window: a state nobody has taken yet is not polled again. */
    private static void poll(ControllerStateCache c, int hat) throws Exception {
        Object[] states = (Object[]) Game.fieldOf(ControllerStateCache.class, "states").get(c);
        Object s = Arrays.stream(states).filter(x -> x != c.getState()).findFirst().orElseThrow();
        if (polled.getBoolean(s)) return;
        created.setBoolean(s, true);
        polled.setBoolean(s, true);
        ((GamepadState[]) pads.get(s))[0].hatState = hat;
    }

    private static void check(String want, String got) { assert want.equals(got) : "want " + want + ", got " + got; }
}
