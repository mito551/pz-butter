package ws.perf;

import java.util.function.LongSupplier;

/**
 * Viewpoint Wind Sway's WindSound.setLayer / setTree run every mix step (about 20 per second) for every layer and tree slot and always do
 * String.equals, an FMOD isPlaying query and an FMOD setVolume, although name and volume rarely change. A call is skipped when the slot's
 * name is the same as the last call that went through, its volume (and for a tree its position) is within 0.005 of that call, the volume
 * is above the stop threshold (0.002; the original stops the sound at or below it, so those calls always run), and the last call that went
 * through is less than RECHECK_MS old (so a sound that FMOD ended is restarted within that time). stopAll() forgets everything.
 */
public final class WindSound {
    private WindSound() {}

    public static final Gate gate = new Gate("windSound");
    static final float STOP = 0.002f;
    static final float STEP = 0.005f;
    static final long RECHECK_MS = 500;
    private static final long RECHECK_NS = RECHECK_MS * 1_000_000L;
    static final int SLOTS = 32;

    private static final LongSupplier DEFAULT_CLOCK = () -> System.nanoTime() / 1_000_000L;
    public static volatile LongSupplier clockMs = DEFAULT_CLOCK;

    private static final String[] layerName = new String[SLOTS];
    private static final float[] layerVol = new float[SLOTS];
    private static final long[] layerAt = new long[SLOTS];
    private static final String[] treeName = new String[SLOTS];
    private static final float[] treeVol = new float[SLOTS], treeX = new float[SLOTS], treeY = new float[SLOTS], treeZ = new float[SLOTS];
    private static final long[] treeAt = new long[SLOTS];

    public static boolean enabled() { return gate.on; }

    /** True when the original setLayer must be skipped. Records the call otherwise. */
    public static boolean skipLayer(int i, String name, float vol) {
        if (!gate.on || i < 0 || i >= SLOTS) return false;
        LongSupplier clk = clockMs;
        boolean def = clk == DEFAULT_CLOCK;
        long now = def ? System.nanoTime() : clk.getAsLong();
        long limit = def ? RECHECK_NS : RECHECK_MS;
        String prev = layerName[i];
        if (name != null && vol > STOP && (name == prev || name.equals(prev)) && Math.abs(vol - layerVol[i]) < STEP && now - layerAt[i] < limit) return true;
        layerName[i] = vol > STOP ? name : null;
        layerVol[i] = vol;
        layerAt[i] = now;
        return false;
    }

    public static boolean skipTree(int i, String name, float x, float y, float z, float vol) {
        if (!gate.on || i < 0 || i >= SLOTS) return false;
        LongSupplier clk = clockMs;
        boolean def = clk == DEFAULT_CLOCK;
        long now = def ? System.nanoTime() : clk.getAsLong();
        long limit = def ? RECHECK_NS : RECHECK_MS;
        String prev = treeName[i];
        if (name != null && vol > STOP && (name == prev || name.equals(prev)) && x == treeX[i] && y == treeY[i] && z == treeZ[i]
            && Math.abs(vol - treeVol[i]) < STEP && now - treeAt[i] < limit) return true;
        treeName[i] = vol > STOP ? name : null;
        treeVol[i] = vol; treeX[i] = x; treeY[i] = y; treeZ[i] = z;
        treeAt[i] = now;
        return false;
    }

    public static void forget() {
        java.util.Arrays.fill(layerName, null);
        java.util.Arrays.fill(treeName, null);
    }
}
