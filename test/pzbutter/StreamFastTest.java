package pzbutter;

import java.util.ArrayList;
import java.util.List;

final class StreamFastTest {
    private StreamFastTest() {}

    static void run() throws Exception {
        canPlaceSameAsStock();
        canPlaceThreadSafe();
        canPlaceRewrite();
    }

    /** The stock loop of WorldGenUtils.canPlace, from its bytecode. */
    static boolean stockCanPlace(List<String> globs, String floor) {
        boolean r = false;
        for (String g : globs) {
            boolean positive = true;
            if (g.startsWith("!")) { positive = false; g = g.substring(1); }
            String s = "^" + g;
            s = s.replace(".", "\\.");
            s = s.replace("*", ".*");
            s = s.replace("?", ".?");
            if (floor.matches(s)) r = positive;
        }
        return r;
    }

    private static final String[] BITS = {"a", "b", "_", "/", ".", "*", "?", "!", "floors", "tiles", "x1", "-"};

    static List<String> globs(java.util.Random r) {
        List<String> l = new ArrayList<>();
        for (int n = r.nextInt(5); n > 0; n--) { StringBuilder sb = new StringBuilder(); for (int k = r.nextInt(6); k >= 0; k--) sb.append(BITS[r.nextInt(BITS.length)]); l.add(sb.toString()); }
        return l;
    }

    static void canPlaceSameAsStock() {
        var r = new java.util.Random(11);
        String[] floors = {"", "a", "ab", "floors_x1", "tiles/a.b", "a.b", "ab?", "_", "x1-a"};
        for (int i = 0; i < 20000; i++) {
            var g = globs(r);
            for (String f : floors) {
                String want, got;
                try { want = "" + stockCanPlace(g, f); } catch (Exception e) { want = e.getClass().getName(); }
                try { got = "" + StreamFast.canPlace(g, f); } catch (Exception e) { got = e.getClass().getName(); }
                assert want.equals(got) : g + " " + f + " stock " + want + " fast " + got;
            }
        }
    }

    static void canPlaceThreadSafe() {
        var g = List.of("floors*", "!floors_bad?", "*x1");
        boolean ok = java.util.stream.IntStream.range(0, 20000).parallel().allMatch(i -> StreamFast.canPlace(g, i % 2 == 0 ? "floors_x1" : "floors_bad1") == stockCanPlace(g, i % 2 == 0 ? "floors_x1" : "floors_bad1"));
        assert ok;
    }

    static void canPlaceRewrite() {
        byte[] orig = FastTest.bytes(StreamRewrites.WGU + ".class");
        byte[] tr = StreamRewrites.canPlace(orig, ClassLoader.getSystemClassLoader());
        assert tr != null && ZombieMemoTest.verified(tr);
        assert StreamRewrites.canPlace(FastTest.bytes("zombie/characters/IsoZombie.class"), ClassLoader.getSystemClassLoader()) == null;
    }
}
