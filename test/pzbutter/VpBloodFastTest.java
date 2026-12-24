package pzbutter;

/** VpBloodFast: the same chunks in the same order, the same fading, and levels whose arrays come with the first splat. */
public final class VpBloodFastTest {
    public static void run() throws Exception {
        sameChunksInTheSameOrder();
        fadingAsBefore();
        installedMod();
        System.out.println("VpBloodFastTest ok");
    }

    static void sameChunksInTheSameOrder() {
        var want = new java.util.ArrayList<String>();
        var got = new java.util.ArrayList<String>();
        int cx = -3, cy = 11, asked = 0;
        for (int r = 0; r <= 5; r++) for (int y = cy - r; y <= cy + r; y++) {
            for (int x = cx - r; x <= cx + r; x++) if (Math.max(Math.abs(x - cx), Math.abs(y - cy)) == r) want.add(x + "," + y);
            for (int x = cx - r; x <= cx + r; x = VpBloodFast.next(x, cx, y - cy, r)) { asked++; if (Math.max(Math.abs(x - cx), Math.abs(y - cy)) == r) got.add(x + "," + y); }
        }
        assert want.equals(got) && want.size() == 121 && asked == 121 : got;
    }

    static void fadingAsBefore() {
        for (float s = 0; s <= 1600; s += 0.13f) {
            float is = Math.min(1f, (40f - (float) VpBloodFast.root(s)) / 10f), was = Math.min(1f, (40f - (float) Math.sqrt(s)) / 10f);
            assert is == was : s;
        }
        for (float s : new float[] {900, Math.nextDown(900f), Math.nextUp(900f)}) assert Math.min(1f, (40f - (float) VpBloodFast.root(s)) / 10f) == Math.min(1f, (40f - (float) Math.sqrt(s)) / 10f) : s;
    }

    static void installedMod() throws Exception {
        if (VpJar.missing("VpBloodFastTest")) return;
        try (var l = new VpJar.Loader().with(VpBloodFast.CLS, VpBloodFast::rewrite).with(VpBloodFast.LEVEL, VpBloodFast::rewriteLevel)) {
            Class<?> blood = l.load(VpBloodFast.CLS), level = l.load(VpBloodFast.LEVEL);
            var make = level.getDeclaredConstructor();
            make.setAccessible(true);
            var values = VpJar.field(level, "values");
            assert ((float[]) values.get(make.newInstance())).length == 100 : "as the mod does it until Blood itself says otherwise";
            VpBloodFast.begin();
            Object a = make.newInstance(), b = make.newInstance();
            assert ((float[]) values.get(a)).length == 0 && values.get(a) == values.get(b);
            var held = VpJar.field(blood, "held");
            var bytes = VpJar.method(level, "bytes");
            held.setLong(null, (long) bytes.invoke(a));
            var decal = (float[]) VpJar.field(blood, "decal").get(null);
            var add = VpJar.method(blood, "add", level, zombie.core.textures.Texture.class);
            for (int i = 0; i < 9; i++) {
                java.util.Arrays.fill(decal, i + 1);
                add.invoke(null, a, null);
                assert held.getLong(null) == (long) bytes.invoke(a) : "the pool counts what is there";
            }
            float[] v = (float[]) values.get(a);
            for (int i = 0; i < 9 * 25; i++) assert v[i] == i / 25 + 1 : i;
            assert VpJar.field(level, "count").getInt(a) == 9 && ((float[]) values.get(b)).length == 0 && VpJar.field(level, "count").getInt(b) == 0 : "the empty one stays empty";
        }
    }
}
