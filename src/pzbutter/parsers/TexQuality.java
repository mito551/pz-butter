package pzbutter;

/** texCompressQualityGate (O9): how far a BC3 encoding is from its source, as PSNR over the whole level. */
final class TexQuality {
    private TexQuality() {}

    static final double MIN_DB = 28;
    static final int LATCH = 3;
    static final java.util.concurrent.atomic.AtomicInteger rejected = new java.util.concurrent.atomic.AtomicInteger();
    static final Guard guard = Guard.auto("texCompressQualityGate");

    /** After {@link #LATCH} poor textures the session compresses no more. */
    static boolean latched() { return guard.on && rejected.get() >= LATCH; }

    private static volatile boolean said;

    static boolean accept(byte[] rgba, byte[] bc3, int w, int h) {
        if (!guard.on) return true;
        if (!said) { said = true; Log.say("texCompressQualityGate: checking compressed textures"); }
        if (psnrDb(rgba, bc3, w, h) >= MIN_DB) return true;
        if (rejected.incrementAndGet() == LATCH) Log.say("texCompressQualityGate: " + LATCH + " textures below " + MIN_DB + " dB, no more compression this session");
        return false;
    }

    /** Colour of fully transparent source pixels is not counted: it is never seen. Infinite when nothing differs. */
    static double psnrDb(byte[] rgba, byte[] bc3, int w, int h) {
        long sum = 0, samples = 0;
        int[] alpha = new int[8], colour = new int[12];
        int d = 0;
        for (int by = 0; by < h; by += 4) {
            for (int bx = 0; bx < w; bx += 4, d += 16) {
                int a0 = bc3[d] & 255, a1 = bc3[d + 1] & 255;
                alpha[0] = a0;
                alpha[1] = a1;
                if (a0 > a1) for (int k = 1; k < 7; k++) alpha[k + 1] = ((7 - k) * a0 + k * a1) / 7;
                else {
                    for (int k = 1; k < 5; k++) alpha[k + 1] = ((5 - k) * a0 + k * a1) / 5;
                    alpha[6] = 0;
                    alpha[7] = 255;
                }
                long alphaBits = 0;
                for (int i = 0; i < 6; i++) alphaBits |= (long) (bc3[d + 2 + i] & 255) << (8 * i);
                rgb565(colour, 0, (bc3[d + 8] & 255) | (bc3[d + 9] & 255) << 8);
                rgb565(colour, 3, (bc3[d + 10] & 255) | (bc3[d + 11] & 255) << 8);
                for (int c = 0; c < 3; c++) {
                    colour[6 + c] = (2 * colour[c] + colour[3 + c]) / 3;
                    colour[9 + c] = (colour[c] + 2 * colour[3 + c]) / 3;
                }
                for (int y = 0; y < 4 && by + y < h; y++) {
                    for (int x = 0; x < 4 && bx + x < w; x++) {
                        int i = 4 * y + x, at = ((by + y) * w + bx + x) * 4;
                        int sa = rgba[at + 3] & 255;
                        int diff = sa - alpha[(int) (alphaBits >>> (3 * i)) & 7];
                        sum += (long) diff * diff;
                        samples++;
                        if (sa == 0) continue;
                        int pick = ((bc3[d + 12 + y] & 255) >>> (2 * x)) & 3;
                        for (int c = 0; c < 3; c++) {
                            diff = (rgba[at + c] & 255) - colour[3 * pick + c];
                            sum += (long) diff * diff;
                        }
                        samples += 3;
                    }
                }
            }
        }
        return sum == 0 ? Double.POSITIVE_INFINITY : 10 * Math.log10(255.0 * 255.0 * samples / sum);
    }

    private static void rgb565(int[] out, int at, int v) {
        int r = (v >>> 11) & 31, g = (v >>> 5) & 63, b = v & 31;
        out[at] = (r << 3) | (r >>> 2);
        out[at + 1] = (g << 2) | (g >>> 4);
        out[at + 2] = (b << 3) | (b >>> 2);
    }
}
