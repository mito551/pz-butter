package pzbutter;

import java.util.Random;
import zombie.iso.IsoGridSquare;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.iso.SpriteDetails.IsoObjectType;

/** flatPairFast: on random neighbourhoods the game's own code (not patched here) says "nothing blocks" wherever the short way does. */
public final class FlatPairTest {
    private FlatPairTest() {}

    public static void run() throws Exception {
        Random r = new Random(7);
        var types = IsoGridSquare.class.getDeclaredField("hasTypes");
        types.setAccessible(true);
        IsoFlagType[] all = IsoFlagType.values();
        IsoObjectType[] stairs = {IsoObjectType.stairsTW, IsoObjectType.stairsTN, IsoObjectType.stairsMW, IsoObjectType.stairsMN, IsoObjectType.stairsBW, IsoObjectType.stairsBN, IsoObjectType.tree};
        IsoGridSquare[] cells = new IsoGridSquare[5 * 5 * 3];
        IsoGridSquare.GetSquare getter = (x, y, z) -> x < 0 || y < 0 || z < 0 || x > 4 || y > 4 || z > 2 ? null : cells[x + 5 * y + 25 * z];
        int walked = 0, seen = 0, asked = 0;
        for (int round = 0; round < 6000; round++) {
            int odd = r.nextInt(4);   // 0: nearly all squares plain, 3: a wild mix
            for (int i = 0; i < cells.length; i++) {
                if (r.nextInt(14) == 0 || i >= 50 && r.nextInt(3) > 0) { cells[i] = null; continue; }
                IsoGridSquare s = cells[i] = new IsoGridSquare(null, null, i % 5, i / 5 % 5, i / 25);
                if (r.nextInt(20) > 0) s.getProperties().set(IsoFlagType.solidfloor);
                for (int n = odd == 0 ? r.nextInt(8) / 7 : r.nextInt(odd + 1); n > 0; n--) {
                    IsoFlagType f = all[r.nextInt(all.length - 1)];
                    s.getProperties().set(f);
                }
                if (r.nextInt(25) == 0) types.setLong(s, 1L << stairs[r.nextInt(stairs.length)].index());
                s.solidFloorCached = r.nextInt(6) == 0;
                s.solidFloor = r.nextInt(4) > 0;
                s.propertiesDirty = false;
            }
            for (int k = 0; k < 40; k++) {
                IsoGridSquare a = getter.getGridSquare(1 + r.nextInt(3), 1 + r.nextInt(3), r.nextInt(3));
                if (a == null) continue;
                IsoGridSquare b = getter.getGridSquare(a.x + r.nextInt(3) - 1, a.y + r.nextInt(3) - 1, r.nextInt(5) == 0 ? a.z + r.nextInt(3) - 1 : a.z);
                asked++;
                boolean path = r.nextBoolean();
                if (FlatPair.walk(a, b, getter)) {
                    walked++;
                    assert !a.CalculateCollide(b, false, path, false, false, getter) : "round " + round + ": blocked, " + a.getProperties().getFlagsList() + " / " + b.getProperties().getFlagsList();
                    assert !a.CalculateCollide(b, true, path, true, true, getter) : "with the other switches";
                }
                if (FlatPair.see(a, b, getter)) { seen++; assert !a.CalculateVisionBlocked(b, getter) : "round " + round + ": sight blocked"; }
            }
        }
        assert walked > asked / 8 && seen > walked : walked + " and " + seen + " of " + asked;
        ClassLoader cl = FlatPairTest.class.getClassLoader();
        byte[] stock = cl.getResourceAsStream(FlatPair.CLS + ".class").readAllBytes();
        byte[] out = FlatPair.rewrite(stock, cl);
        assert out != null : "both methods are there";
        assert FastTransform.classFile(cl).verify(out).isEmpty() : FastTransform.classFile(cl).verify(out).toString();
        System.out.println("FlatPairTest: " + walked + " ways and " + seen + " sights of " + asked + " pairs");
    }
}
