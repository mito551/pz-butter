package pzbutter;

import java.util.HashMap;
import java.util.Objects;
import java.util.Random;

/** InOrderMap: the answers of a HashMap, in and out of order, with equal names that are other objects, after changes; and both classes that use it. */
final class InOrderMapTest {
    static void run() throws Exception {
        var ours = new InOrderMap<Integer>();
        var map = new HashMap<String, Integer>();
        String[] names = new String[60];
        for (int i = 0; i < names.length; i++) names[i] = "u" + i;
        Random r = new Random(3);
        for (int i = 0; i < 300_000; i++) {
            String n = r.nextInt(4) != 0 ? names[i % names.length] : names[r.nextInt(names.length)];
            if (r.nextInt(50) == 0) n = new String(n);
            assert Objects.equals(ours.get(n), map.get(n)) : n;
            assert Objects.equals(ours.getOrDefault(n, -1), map.getOrDefault(n, -1)) && ours.containsKey(n) == map.containsKey(n) : n;
            if (r.nextInt(40) == 0) { Integer v = r.nextInt(9) == 0 ? null : i; assert Objects.equals(ours.put(n, v), map.put(n, v)); }
            if (r.nextInt(300) == 0) assert Objects.equals(ours.remove(n), map.remove(n));
            if (r.nextInt(9_000) == 0) { ours.clear(); map.clear(); }
        }
        assert ours.equals(map) && ours.get(null) == null && ours.getOrDefault("never", 7) == 7;
        ours.clear();
        assert ours.get(null) == null && ours.isEmpty();

        byte[] parts = InOrderMap.parts(FastTest.bytes(InOrderMap.PARTS + ".class"), InOrderMapTest.class.getClassLoader());
        ZombieMemoTest.verified(parts);
        assert XmlShareTest.count(parts, "pzbutter/InOrderMap", "<init>") == 1 && XmlShareTest.count(parts, "java/util/HashMap", "<init>") == 0;
        assert InOrderMap.parts(FastTest.bytes("zombie/core/TilePropertyAliasMap.class"), InOrderMapTest.class.getClassLoader()) == null : "another class";
        Miss.take(null);

        if (VpJar.missing("InOrderMapTest")) return;
        try (var jar = new VpJar.Loader().with(InOrderMap.UNIFORMS, InOrderMap::uniforms)) {
            Class<?> c = jar.loadClass(InOrderMap.UNIFORMS.replace('/', '.'));
            var make = c.getDeclaredConstructor();
            make.setAccessible(true);
            var f = c.getDeclaredField("locations");
            f.setAccessible(true);
            assert f.get(make.newInstance()) instanceof InOrderMap;
        }
    }
}
