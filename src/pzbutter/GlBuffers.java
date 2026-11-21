package pzbutter;

/**
 * Which upload strategy owns each GL buffer name (OWN 7.3): the first feature to claim an id keeps it. persistentVbo gives a buffer
 * immutable storage, which the game's glBufferData (and vboSizeClasses' re-specification) would turn into a GL error. Render thread
 * only; ids are small ints, the table doubles as needed.
 */
final class GlBuffers {
    private GlBuffers() {}

    static final int STOCK = 0, PERSISTENT = 1, SUBDATA = 2;
    private static final byte OWNER = 3, IMMUTABLE = 4, TOLD = 8;

    private static byte[] state = new byte[1024];
    private static int persistent, subdata;

    private static void room(int id) {
        if (id >= state.length) state = java.util.Arrays.copyOf(state, Math.max(state.length << 1, id + 1));
    }

    /** True when id is now (or already was) owned by this strategy; false when another strategy owns it. PERSISTENT also marks it immutable. */
    static boolean own(int id, int strategy) {
        if (id < 0) return false;
        room(id);
        int cur = state[id] & OWNER;
        if (cur == strategy) return true;
        if (cur != STOCK) return false;
        state[id] = (byte) ((state[id] & ~OWNER) | strategy | (strategy == PERSISTENT ? IMMUTABLE : 0));
        if (strategy == PERSISTENT) persistent++; else subdata++;
        return true;
    }

    static int owner(int id) { return id >= 0 && id < state.length ? state[id] & OWNER : STOCK; }

    static boolean immutable(int id) { return id >= 0 && id < state.length && (state[id] & IMMUTABLE) != 0; }

    static void deleted(int id) {
        if (id < 0 || id >= state.length) return;
        int cur = state[id] & OWNER;
        if (cur == PERSISTENT) persistent--; else if (cur == SUBDATA) subdata--;
        state[id] = 0;
    }

    /** False (counted, one log line per id) when id's storage is immutable: the caller must not re-specify it. */
    static boolean respec(int id) {
        if (!immutable(id)) return true;
        GlCounts.C[GlCounts.RESPEC_IMMUTABLE]++;
        if ((state[id] & TOLD) == 0) {
            state[id] |= TOLD;
            Log.say("buffer " + id + " has immutable storage; a re-specification was refused");
        }
        return false;
    }

    static String summary() { return "buffers: " + persistent + " persistent, " + subdata + " subdata"; }
}
