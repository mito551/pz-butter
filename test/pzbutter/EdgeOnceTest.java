package pzbutter;

import java.util.Random;
import zombie.iso.IsoGridSquare;
import zombie.iso.SpriteDetails.IsoFlagType;

/** wallTestOnce: the game's answer for every pair of squares near each other, with holes, on two levels, whoever asks. */
final class EdgeOnceTest {
    static void run() throws Exception {
        byte[] b = EdgeOnce.rewrite(FastTest.bytes("zombie/iso/IsoGridSquare.class"), EdgeOnceTest.class.getClassLoader());
        ZombieMemoTest.verified(b);
        assert XmlShareTest.count(b, "pzbutter/EdgeOnce", "between") == 1;

        final int n = 12;
        Random r = new Random(5);
        var map = new IsoGridSquare[2][n][n];
        for (int z = 0; z < 2; z++) for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
            if (r.nextInt(8) == 0) continue;
            var s = map[z][y][x] = new IsoGridSquare(null, null, x, y, z);
            if (r.nextInt(3) == 0) s.getProperties().set(IsoFlagType.collideN);
            if (r.nextInt(3) == 0) s.getProperties().set(IsoFlagType.collideW);
        }
        int[] asked = {0};
        IsoGridSquare.GetSquare at = (x, y, z) -> { asked[0]++; return x < 0 || y < 0 || z < 0 || x >= n || y >= n || z >= 2 ? null : map[z][y][x]; };
        boolean on = EdgeOnce.guard.on;
        int yes = 0, no = 0, game = 0;
        try {
            EdgeOnce.guard.on = true;
            for (int i = 0; i < 40_000; i++) {
                int x = r.nextInt(n), y = r.nextInt(n), z = r.nextInt(2);
                IsoGridSquare a = map[z][y][x], c = at.getGridSquare(x + r.nextInt(5) - 2, y + r.nextInt(5) - 2, r.nextInt(6) == 0 ? 1 - z : z);
                if (a == null) continue;
                asked[0] = 0;
                int got = EdgeOnce.between(a, c, IsoGridSquare::isWall, at);
                assert asked[0] == 0 : "no lookup";
                boolean want = a.isWallTo(c, at);
                assert got < 0 || got == 1 == want : a.x + "," + a.y + "," + a.z + " " + c.x + "," + c.y + "," + c.z + " " + got;
                if (got < 0) game++; else if (want) yes++; else no++;
            }
        } finally { EdgeOnce.guard.on = on; }
        assert yes > 500 && no > 500 && game > 5_000 : yes + " " + no + " " + game;
    }
}
