import java.util.HashMap;
public class Test {
    static void check(boolean c, String m) { if (!c) { System.out.println("FAIL " + m); System.exit(1); } }
    public static void main(String[] a) {
        HashMap<String, Integer> map = new HashMap<>();
        String[] names = new String[20];
        for (int i = 0; i < 20; i++) { names[i] = "Bip01_" + i; map.put(names[i], i + 100); }
        Impl m = new Impl();
        for (int r = 0; r < 3; r++) for (int i = 0; i < 20; i++) check(m.index(map, names[i], -1) == i + 100, "hit " + i);
        check(m.index(map, new String("Bip01_3"), -1) == 103, "equal but not identical");
        check(m.index(map, "nope", -7) == -7, "miss returns default");
        map.put("nope", 5);
        check(m.index(map, "nope", -7) == 5, "a miss is not remembered");
        check(m.index(map, null, -2) == -2, "null name");
        map.put(null, 9);
        check(m.index(map, null, -2) == 9, "null key present in map: stock answer");
        check(m.index(null, "x", -3) == -3, "null map");
        HashMap<String, Integer> other = new HashMap<>(); other.put(names[0], 1);
        check(m.index(other, names[0], -1) == 1, "new map forgets");
        check(m.index(other, names[1], -1) == -1, "new map forgets names it lacks");
        java.util.Random r = new java.util.Random(4);
        for (int i = 0; i < 100000; i++) { String n = r.nextInt(5) == 0 ? "zz" + r.nextInt(3) : names[r.nextInt(20)]; Integer v = map.get(n);
            check(m.index(map, n, -1) == (v == null ? -1 : v), "random " + n); }
        System.out.println("OK");
    }
}
