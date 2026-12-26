package pzbutter;

import java.lang.ref.WeakReference;
import java.nio.ByteBuffer;
import java.util.ArrayList;

/**
 * C-301, on by default: Viewpoint reads a car's lamp texture back from the graphics card into a new byte array (4 to 16 MB) for every request, and an
 * add-on asks once per part of a car, 20 times a second, always for the same texture. Its one worker is slower than that, so 1 to 1.7 GB of equal
 * copies waited in its line and the heap ran full: a stop of about a second, five times in 4 of 8 drives on the full mod list (2026-12-26, stock too).
 * An equal copy that is still in use is handed out again. The bytes are compared, so nothing depends on texture numbers; no reader writes into them.
 * The references are weak: this keeps no memory. Off: {@code overrides=-vp.lampCopies}.
 */
public final class VpLampCopies {
    private VpLampCopies() {}

    public static final AddonGate gate = AddonGate.shipped(Addons.VP, "lampCopies");
    static final int MIN_BYTES = 1 << 18;   // smaller ones do not hurt the heap
    private static final ArrayList<WeakReference<byte[]>> made = new ArrayList<>();
    static long shared, sharedBytes, fresh;

    /** LampReadbacks.copy entry: an earlier array equal to bytes from..to, or null (Viewpoint makes a new one). */
    public static synchronized byte[] same(ByteBuffer bytes, long from, long to) {
        long n = to - from;
        if (!gate.on || n < MIN_BYTES) return null;
        ByteBuffer want = bytes.slice((int) from, (int) n);
        for (int i = made.size() - 1; i >= 0; i--) {
            byte[] b = made.get(i).get();
            if (b == null) made.remove(i);
            else if (b.length == n && want.mismatch(ByteBuffer.wrap(b)) < 0) {
                sharedBytes += n;
                if (++shared % 100 == 0) Log.say("lampCopies: " + shared + " copies shared (" + (sharedBytes >> 20) + " MB not taken from the heap), " + fresh + " made");
                return b;
            }
        }
        return null;
    }

    /** LampReadbacks.copy exit: Viewpoint's own new array. */
    public static synchronized void made(byte[] b) {
        if (!gate.on || b == null || b.length < MIN_BYTES) return;
        fresh++;
        made.add(new WeakReference<>(b));
    }

    static void reset() { made.clear(); shared = sharedBytes = fresh = 0; }
}
