package pzbutter;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Random;

/** tileDepthCache: a page keeps every pixel of the filled tiles, survives packing, and a damaged file is refused. */
public final class DepthPagesTest {
    private DepthPagesTest() {}

    public static void run() throws Exception {
        int tw = 8, th = 16, w = 32, h = 48;
        Random r = new Random(1);
        ByteBuffer rgba = ByteBuffer.allocate(w * h * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            boolean tile = (x / tw + y / th) % 2 == 0;
            int b = r.nextInt(20) == 0 ? 0 : r.nextInt(256);
            rgba.putInt((y * w + x) * 4, !tile || r.nextInt(3) == 0 ? r.nextInt(256) << 16 : 0x80000000 | b << 16);   // colour under a see-through pixel does not count
        }
        var p = DepthPages.of(rgba, w, h, tw, th);
        assert p != null && p.cols() == 4 && p.rows() == 3 : "4 by 3 tiles";
        byte[] packed = DepthPages.pack(p);
        for (var q : new DepthPages.Page[] {p, DepthPages.unpack(packed, tw * th)}) {
            int at = 0, zero = 0;
            int[] got = new int[tw * th];
            for (int t = 0; t < 12; t++) {
                boolean any = false;
                if (q.full()[t]) zero = DepthPages.colours(q, at, zero, got);
                for (int i = 0; i < tw * th; i++) {
                    int v = rgba.getInt((((t / 4) * th + i / tw) * w + (t % 4) * tw + i % tw) * 4);
                    boolean solid = v >>> 24 != 0;
                    any |= solid;
                    if (q.full()[t]) assert got[i] >>> 24 != 0 == solid && (!solid || (got[i] >>> 16 & 255) == (v >>> 16 & 255)) : "tile " + t + " pixel " + i;
                }
                assert any == q.full()[t] : "tile " + t + " filled";
                if (any) at += tw * th;
            }
            assert zero == q.solidZero().length && zero > 0 : "solid pixels with value 0 are among them";
            assert at == q.pixels().length;
        }
        byte[] bad = packed.clone();
        bad[bad.length - 1] ^= 1;
        assert DepthPages.unpack(bad, tw * th) == null && DepthPages.unpack(Arrays.copyOf(packed, packed.length - 5), tw * th) == null : "damaged";
        assert DepthPages.unpack(new byte[3], tw * th) == null && DepthPages.unpack(packed, tw * th + 1) == null : "not a page of this size";
    }
}
