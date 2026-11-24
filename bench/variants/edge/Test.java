import java.util.*;
public class Test {
    static boolean ref(float x0, float y0, float x1, float y1, float px, float py, float qx, float qy) {
        return Math.max(x0, x1) + 1.0f < Math.min(px, qx) || Math.min(x0, x1) - 1.0f > Math.max(px, qx)
            || Math.max(y0, y1) + 1.0f < Math.min(py, qy) || Math.min(y0, y1) - 1.0f > Math.max(py, qy);
    }
    public static void main(String[] a) {
        Random r = new Random(5);
        int outside = 0;
        for (int i = 0; i < 4_000_000; i++) {
            float s = r.nextBoolean() ? 30f : 8000f;
            float x0 = r.nextInt(12000), y0 = r.nextInt(12000), x1 = r.nextBoolean() ? x0 + 8 : x0, y1 = x1 == x0 ? y0 + 8 : y0;
            float px = x0 + (r.nextFloat() - 0.5f) * s, py = y0 + (r.nextFloat() - 0.5f) * s, qx = x0 + (r.nextFloat() - 0.5f) * s, qy = y0 + (r.nextFloat() - 0.5f) * s;
            if (i % 5 == 0) { px = Math.round(px); qx = Math.round(qx); py = Math.round(py); qy = Math.round(qy); }   // boundary cases
            boolean w = ref(x0, y0, x1, y1, px, py, qx, qy);
            if (w != Impl.edgeOutside(x0, y0, x1, y1, px, py, qx, qy)) throw new AssertionError(x0 + "," + y0 + " " + x1 + "," + y1 + " " + px + "," + py + " " + qx + "," + qy);
            if (w) outside++;
        }
        if (outside < 100_000) throw new AssertionError("corpus too easy: " + outside);
        System.out.println("edge tests ok, outside " + outside);
    }
}
