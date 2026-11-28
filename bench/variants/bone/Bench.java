import java.util.HashMap;
public class Bench {
    static int sink;
    static long run(Impl m, HashMap<String, Integer> map, String[] hot, int calls) {
        long t = System.nanoTime(); int s = 0;
        for (int i = 0; i < calls; i++) s += m.index(map, hot[i & 7], -1);
        sink += s; return System.nanoTime() - t;
    }
    static long median(long[] v) { java.util.Arrays.sort(v); return v[v.length / 2]; }
    public static void main(String[] a) {
        HashMap<String, Integer> map = new HashMap<>(); String[] all = new String[40];
        for (int i = 0; i < 40; i++) { all[i] = "Bip01_Bone" + i; map.put(all[i], i); }
        String[] hot = new String[8]; for (int i = 0; i < 8; i++) hot[i] = all[i * 5];
        String[] eq = new String[8]; for (int i = 0; i < 8; i++) eq[i] = new String(hot[i]);
        String[] nine = new String[16]; for (int i = 0; i < 16; i++) nine[i] = all[i];
        int N = 2_000_000;
        for (int w = 0; w < 5; w++) { run(new Impl(), map, hot, N); run(new Impl(), map, eq, N); }
        for (String[] sc : new String[][] {hot, eq}) {
            long[] t = new long[7]; for (int r = 0; r < 7; r++) t[r] = run(new Impl(), map, sc, N);
            System.out.println("scenario=" + (sc == hot ? "identity8" : "equals8") + " ns_per_call=" + (median(t) / (double) N));
        }
        long[] t = new long[7];
        for (int r = 0; r < 7; r++) { Impl m = new Impl(); long x = System.nanoTime(); int s = 0; for (int i = 0; i < N; i++) s += m.index(map, nine[i & 15], -1); sink += s; t[r] = System.nanoTime() - x; }
        System.out.println("scenario=sixteen_names ns_per_call=" + (median(t) / (double) N));
    }
}
