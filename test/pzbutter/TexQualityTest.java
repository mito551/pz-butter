package pzbutter;

/** O9: a solid block is exact, noise is far below the bar, and the third poor texture ends compression. Run with -ea. */
final class TexQualityTest {
    private TexQualityTest() {}

    private static byte[] encode(byte[] rgba, int w, int h) {
        byte[] out = new byte[Bc3.encodedSize(w, h)];
        Bc3.encodeTo(rgba, w, h, out);
        return out;
    }

    static void run() {
        byte[] red = new byte[8 * 8 * 4];
        for (int i = 0; i < red.length; i += 4) { red[i] = (byte) 255; red[i + 3] = (byte) 255; }
        assert TexQuality.psnrDb(red, encode(red, 8, 8), 8, 8) == Double.POSITIVE_INFINITY;
        byte[] noise = new byte[64 * 64 * 4];
        new java.util.Random(1).nextBytes(noise);
        byte[] packed = encode(noise, 64, 64);
        double db = TexQuality.psnrDb(noise, packed, 64, 64);
        assert db < TexQuality.MIN_DB : db;
        boolean was = TexQuality.guard.on;
        try {
            TexQuality.guard.on = true;
            TexQuality.rejected.set(0);
            for (int i = 0; i < TexQuality.LATCH; i++) assert !TexQuality.latched() && !TexQuality.accept(noise, packed, 64, 64);
            assert TexQuality.latched();
        } finally { TexQuality.guard.on = was; TexQuality.rejected.set(0); }
    }
}
