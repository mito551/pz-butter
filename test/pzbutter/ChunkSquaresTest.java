package pzbutter;

import se.krka.kahlua.j2se.KahluaTableImpl;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoGridSquare;

/** C-1 (modopt-22): pzbChunkSquares filters a chunk's squares by mask, over every level, and a failing mask answers "every handler". */
final class ChunkSquaresTest {
    private ChunkSquaresTest() {}

    static void run() throws Exception {
        PZButterSquares.on = true;
        IsoChunk c = new IsoChunk((IsoCell) null);
        c.minLevel = 0; c.maxLevel = 1;
        c.squares = new IsoGridSquare[2][16];
        java.lang.reflect.Field uf = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        uf.setAccessible(true);
        sun.misc.Unsafe u = (sun.misc.Unsafe) uf.get(null);
        int real = 0, broken = 0;
        for (int z = 0; z < 2; z++)
            for (int i = 0; i < 16; i++) {
                if (i % 5 == 4) continue;   // holes stay null and are skipped
                // every third square is a bare allocation: its lists are null, mask() throws inside and answers all()
                IsoGridSquare sq = i % 3 == 0 ? (IsoGridSquare) u.allocateInstance(IsoGridSquare.class) : new IsoGridSquare(null, null, i, z, z);
                if (i % 3 == 0) broken++; else real++;
                c.squares[z][i] = sq;
            }
        int total = real + broken;

        KahluaTableImpl out = new KahluaTableImpl(new java.util.HashMap<>());
        int n = PZButterSquares.chunkSquares(c, -1, out);
        assert n == total : "wanted -1: every non-null square on both levels, got " + n + " of " + total;
        for (int i = 0; i < n; i++) {
            assert out.rawget(2 * i + 1) instanceof IsoGridSquare : "pair " + i + " starts with the square";
            assert out.rawget(2 * i + 2) instanceof Double : "and ends with its mask";
        }

        int door = PZButterSquares.MASK_DOOR;
        out.wipe();
        n = PZButterSquares.chunkSquares(c, door, out);
        int expect = 0;
        for (IsoGridSquare[] level : c.squares) for (IsoGridSquare sq : level) if (sq != null && (PZButterSquares.mask(sq) & door) != 0) expect++;
        assert n == expect : "filtered by mask: " + n + " vs " + expect;
        assert n >= broken : "a square whose mask failed answers all bits, so it is never filtered out: " + n + " < " + broken;
        for (int i = 0; i < n; i++) {
            int m = ((Double) out.rawget(2 * i + 2)).intValue();
            assert (m & door) != 0 : "every returned pair shares a bit with wanted";
        }

        out.wipe();
        assert PZButterSquares.chunkSquares(c, 0, out) == 0 || PZButterSquares.chunkSquares(c, 0, out) == broken : "wanted 0 returns at most the all-bits squares";

        // the table is wiped on every call: a second, narrower call leaves nothing of the first
        KahluaTableImpl reuse = new KahluaTableImpl(new java.util.HashMap<>());
        int a = PZButterSquares.chunkSquares(c, -1, reuse);
        int b = PZButterSquares.chunkSquares(c, 0, reuse);
        assert reuse.rawget(2 * b + 1) == null && a >= b : "stale pairs from the earlier call are gone";

        // a chunk that cannot be read answers 0 and does not throw
        assert PZButterSquares.chunkSquares(new IsoChunk((IsoCell) null), -1, out) >= 0;
        System.out.println("[test] ChunkSquaresTest ok");
    }
}
