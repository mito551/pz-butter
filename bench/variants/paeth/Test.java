import java.util.*;
public class Test {
    static void ref(byte[] cur, byte[] prev) {
        int bpp = 4, i = 1;
        for (; i <= bpp; i++) cur[i] = (byte) (cur[i] + prev[i]);
        int len = cur.length;
        for (; i < len; i++) {
            int a = cur[i - bpp] & 255, b = prev[i] & 255, c = prev[i - bpp] & 255;
            int p = a + b - c, pa = Math.abs(p - a), pb = Math.abs(p - b), pc = Math.abs(p - c);
            if (pa <= pb && pa <= pc) c = a; else if (pb <= pc) c = b;
            cur[i] = (byte) (cur[i] + (byte) c);
        }
    }
    public static void main(String[] args) {
        Random r = new Random(4);
        for (int round = 0; round < 20000; round++) {
            int len = 5 + r.nextInt(300);
            byte[] a = new byte[len], p = new byte[len];
            r.nextBytes(a); r.nextBytes(p);
            if (round % 5 == 0) Arrays.fill(p, (byte) 0);
            if (round % 11 == 0) { Arrays.fill(a, (byte) 7); Arrays.fill(p, (byte) 7); }
            byte[] b = a.clone();
            ref(a, p);
            Impl.paeth4(b, p, len);
            if (!Arrays.equals(a, b)) throw new AssertionError("len " + len + " round " + round);
        }
        boolean threw = false;
        try { Impl.paeth4(new byte[3], new byte[3], 3); } catch (ArrayIndexOutOfBoundsException e) { threw = true; }
        if (!threw) throw new AssertionError("a row shorter than 5 must throw like stock");
        System.out.println("paeth tests ok");
    }
}
