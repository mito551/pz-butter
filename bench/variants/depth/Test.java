import java.nio.ByteBuffer;
import java.util.*;
public class Test {
    static boolean ref(ByteBuffer buf, int stride, int left, int top, int w, int h, float[] out) {
        boolean empty = true;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int o = (top + y) * stride + (left + x) * 4;
            int al = buf.get(o + 3) & 255, b = buf.get(o + 2) & 255;
            out[x + y * w] = al == 0 ? -1.0f : b / 255.0f;
            if (al != 0) empty = false;
        }
        return empty;
    }
    public static void main(String[] a) {
        Random r = new Random(3);
        for (int round = 0; round < 600; round++) {
            int pw = 8 + r.nextInt(96), ph = 8 + r.nextInt(96), stride = pw * 4;
            byte[] page = new byte[stride * ph]; r.nextBytes(page);
            if (r.nextBoolean()) for (int i = 3; i < page.length; i += 4) if (r.nextInt(3) > 0) page[i] = 0;
            if (round % 7 == 0) for (int i = 3; i < page.length; i += 4) page[i] = 0;
            int w = 1 + r.nextInt(pw), h = 1 + r.nextInt(ph), left = r.nextInt(pw - w + 1), top = r.nextInt(ph - h + 1);
            ByteBuffer buf = round % 2 == 0 ? ByteBuffer.wrap(page) : ByteBuffer.allocateDirect(page.length).put(page);
            if (round % 2 == 1) buf.rewind();
            int pos = buf.position(), lim = buf.limit();
            float[] want = new float[w * h], got = new float[w * h];
            boolean we = ref(buf, stride, left, top, w, h, want), ge = Impl.depthTile(buf, stride, left, top, w, h, got);
            if (we != ge || !Arrays.equals(want, got)) throw new AssertionError("round " + round);
            if (buf.position() != pos || buf.limit() != lim) throw new AssertionError("position/limit changed");
        }
        System.out.println("depth tests ok");
    }
}
