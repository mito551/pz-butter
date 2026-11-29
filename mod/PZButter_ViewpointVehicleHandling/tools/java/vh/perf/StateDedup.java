package vh.perf;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * P3: `StructuralNetwork.capture(car)` feeds only the client Lua sender (every 125 ms per physics-owned car), which sends
 * only a string. Returning null for a state equal to this car's last sent one skips that send; a 2 s keep-alive still
 * reaches players who come into range (no receiver times a car out on silence, spec H4).
 */
public final class StateDedup {
    public static final Gate gate = new Gate("stateDedup");
    static final long KEEP_ALIVE_MS = 2000;

    private record Sent(String state, long at) {}

    /** Cars leave the world: let them go. */
    private static final Map<Object, Sent> last = new WeakHashMap<>();

    private StateDedup() {}

    public static synchronized String filter(Object car, String state, long nowMs) {
        Sent s = last.get(car);
        if (s != null && s.state.equals(state) && nowMs >= s.at && nowMs - s.at < KEEP_ALIVE_MS) return null;
        last.put(car, new Sent(state, nowMs));
        return state;
    }
}
