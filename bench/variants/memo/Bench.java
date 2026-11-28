import java.util.*;
public class Bench {
    static int sink;
    static long median(long[] v) { Arrays.sort(v); return v[v.length / 2]; }
    public static void main(String[] a) {
        TreeMap<String, String> tree = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (int i = 0; i < 5000; i++) tree.put("Base.ClothingItem" + i, "media/clothing/item" + i + ".xml");
        String[] hit = new String[200], mixed = new String[200];
        for (int i = 0; i < 200; i++) { hit[i] = "Base.ClothingItem" + (i * 7); mixed[i] = (i % 3 == 0 ? "base.clothingitem" : i % 3 == 1 ? "Base.ClothingItem" : "BASE.CLOTHINGITEM") + (i % 5 == 0 ? 9000 + i : i * 7); }
        int N = 2_000_000;
        for (String[] ks : new String[][] {hit, mixed, hit, mixed}) run(ks, tree, N);
        for (int sc = 0; sc < 2; sc++) { String[] ks = sc == 0 ? hit : mixed; long[] t = new long[7];
            for (int r = 0; r < 7; r++) t[r] = run(ks, tree, N);
            System.out.println("scenario=" + (sc == 0 ? "hits200" : "mixed_case_and_misses") + " ns_per_call=" + (median(t) / (double) N)); }
        long[] t = new long[7];
        for (int r = 0; r < 7; r++) { long x = System.nanoTime(); for (int c = 0; c < 2000; c++) { Impl m = new Impl(); for (int i = 0; i < 200; i++) sink += Objects.hashCode(m.get(tree, hit[i])); } t[r] = System.nanoTime() - x; }
        System.out.println("scenario=cold_fill_200 ns_per_call=" + (median(t) / 400000.0));
    }
    static long run(String[] ks, Map<String, String> tree, int n) { Impl m = new Impl(); long t = System.nanoTime(); int s = 0; for (int i = 0; i < n; i++) { String v = m.get(tree, ks[i % 200]); s += v == null ? 1 : v.length(); } sink += s; return System.nanoTime() - t; }
}
