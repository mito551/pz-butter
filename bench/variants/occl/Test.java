import java.util.*;
public class Test {
    static final int[][] OFF = {{0,0},{1,1},{2,2},{3,3},{1,0},{0,1},{2,1},{1,2},{3,2},{2,3}};
    static boolean cell(Impl.Grid g, int cx, int cy, int z) {
        int ix = cx - 3 * z - g.x1(), iy = cy - 3 * z - g.y1();
        if (ix < 0 || iy < 0 || ix > g.x2() - g.x1() || iy > g.y2() - g.y1()) return false;
        return g.cells()[ix + iy * (g.x2() - g.x1() + 1)] > z;
    }
    static int ref(Impl.Grid g, boolean cheap, int z0, int z1, Impl.Source src) {
        int n = 0;
        for (int z = z0; z <= z1; z++) {
            int[] xs = new int[64], ys = new int[64];
            int m = src.squares(z, xs, ys);
            for (int i = 0; i < m; i++) {
                boolean occ = true;
                for (int[] o : OFF) if (!cell(g, xs[i] - o[0], ys[i] - o[1], z)) { occ = false; break; }
                if (occ) continue;
                if (cheap) return 1;
                n++;
            }
        }
        return n;
    }
    public static void main(String[] a) {
        Random r = new Random(11);
        for (int round = 0; round < 3000; round++) {
            int x1 = r.nextInt(30) - 15, y1 = r.nextInt(30) - 15, w = 1 + r.nextInt(48), h = 1 + r.nextInt(48);
            int[] cells = new int[w * h];
            int mode = r.nextInt(3);
            for (int i = 0; i < cells.length; i++) cells[i] = mode == 0 ? r.nextInt(8) - 3 : mode == 1 ? 5 : (r.nextInt(5) == 0 ? -32 : 4);
            var g = new Impl.Grid(cells, x1, y1, x1 + w - 1, y1 + h - 1);
            int z0 = r.nextInt(4) - 1, z1 = z0 + r.nextInt(3);
            int[][] sx = new int[8][], sy = new int[8][];
            for (int z = 0; z < 8; z++) { int n = r.nextInt(65); sx[z] = new int[n]; sy[z] = new int[n]; for (int i = 0; i < n; i++) { sx[z][i] = x1 - 5 + r.nextInt(w + 20); sy[z][i] = y1 - 5 + r.nextInt(h + 20); } }
            Impl.Source src = (z, xs, ys) -> { int k = z + 1; int n = sx[k].length; System.arraycopy(sx[k], 0, xs, 0, n); System.arraycopy(sy[k], 0, ys, 0, n); return n; };
            for (boolean cheap : new boolean[] {false, true}) {
                int want = ref(g, cheap, z0, z1, src), got = Impl.count(g, cheap, z0, z1, src);
                if (want != got) { System.out.println("FAIL round " + round + " cheap=" + cheap + " want " + want + " got " + got); System.exit(1); }
            }
        }
        System.out.println("OK");
    }
}
