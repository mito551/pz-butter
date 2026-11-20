import zvffix.Cone;
import zvffix.Rays;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Plan 21 Task 1: the zvffix geometry and cone must reproduce the target mod's own
 * Lua exactly (== on doubles, no tolerance). The golden files hold the inputs and
 * the results the mod's lines produced under luajit.
 */
public class GoldenTest {
    static final Path GOLDEN = Paths.get("tools/java/test/golden");
    static final int W = 12;

    static List<String> lines(String name) throws Exception {
        return Files.readAllLines(GOLDEN.resolve(name), StandardCharsets.UTF_8);
    }

    /** TileSource over a case's 12x12 grid: -1 = no square, else 0..4. Row-major, cell (x, y). */
    static Rays.TileSource grid(String[] c, int off) {
        int[] f = new int[W * W];
        for (int i = 0; i < W * W; i++) f[i] = Integer.parseInt(c[off + i]);
        return (x, y, z, key) -> x >= 0 && x < W && y >= 0 && y < W ? f[y * W + x] : -1;
    }

    static void expect(String line, double got, String want) {
        if (want.equals("clear")) {
            assert Double.isNaN(got) : line + " -> expected clear, got " + got;
        } else {
            double w = Double.parseDouble(want);
            assert got == w : line + " -> expected " + w + ", got " + got;
        }
    }

    public static void main(String[] args) throws Exception {
        int n = 0;

        for (String line : lines("subtile.txt")) {
            String[] c = line.split("\t");
            double got = Rays.subtile(Double.parseDouble(c[0]), Double.parseDouble(c[1]),
                Double.parseDouble(c[2]), Double.parseDouble(c[3]), Integer.parseInt(c[4]), grid(c, 5));
            expect(line, got, c[5 + W * W]);
            n++;
        }

        for (String line : lines("hard.txt")) {
            String[] c = line.split("\t");
            boolean got = Rays.hardMode(Double.parseDouble(c[0]), Double.parseDouble(c[1]),
                Double.parseDouble(c[2]), Double.parseDouble(c[3]), Integer.parseInt(c[4]),
                Double.parseDouble(c[5]), Double.parseDouble(c[6]), Double.parseDouble(c[7]), grid(c, 8));
            assert got == c[8 + W * W].equals("true") : line + " -> got " + got;
            n++;
        }

        for (String line : lines("stairs.txt")) {
            String[] c = line.split("\t");
            int kind = Integer.parseInt(c[0]), x = Integer.parseInt(c[1]), y = Integer.parseInt(c[2]);
            int m = Integer.parseInt(c[3]);
            Map<Long, Integer> map = new HashMap<>();
            for (int i = 0; i < m; i++) {
                long k = ((long) Integer.parseInt(c[4 + 3 * i]) << 32)
                    | (Integer.parseInt(c[5 + 3 * i]) & 0xffffffffL);
                map.put(k, Integer.parseInt(c[6 + 3 * i]));
            }
            int[] out8 = new int[8];
            Rays.stairBounds(kind, x, y, (sx, sy) -> {
                Integer v = map.get(((long) sx << 32) | (sy & 0xffffffffL));
                return v != null && v == kind;
            }, out8);
            for (int i = 0; i < 8; i++) {
                assert out8[i] == Integer.parseInt(c[4 + 3 * m + i]) : line + " -> out8[" + i + "] " + out8[i];
            }
            n++;
        }

        for (String line : lines("cone.txt")) {
            String[] c = line.split("\t");
            double got = Cone.cone(c[0].equals("1"), Double.parseDouble(c[1]), c[2].equals("1"),
                Integer.parseInt(c[3]), Double.parseDouble(c[4]), Integer.parseInt(c[5]),
                Double.parseDouble(c[6]), c[7].equals("1"), Double.parseDouble(c[8]),
                c[9].equals("1"), c[10].equals("1"), c[11].equals("1"), Double.parseDouble(c[12]));
            assert got == Double.parseDouble(c[13]) : line + " -> got " + got;
            n++;
        }

        System.out.println("GoldenTest ok (" + n + " cases)");
    }
}
