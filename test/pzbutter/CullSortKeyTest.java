package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Random;

/** zombieCullSortFast on packed keys: the head is stock's stable sort, the tail is stock's tail in any order. */
final class CullSortKeyTest {
    static void run() throws Exception {
        try { runAll(); } catch (Exception e) { throw e; } catch (Throwable t) { throw new AssertionError(t); }
    }

    static void runAll() throws Throwable {
        headMatchesStableSort();
        nanLeavesTheListAlone();
        rewriteRedirectsTheOneSort();
    }

    private static void headMatchesStableSort() throws Throwable {
        Random r = new Random(33);
        for (int run = 0; run < 400; run++) {
            int n = run < 20 ? run : run % 3 == 0 ? 500 + r.nextInt(30) : r.nextInt(3000);
            List<Object> list = new ArrayList<>(n);
            java.util.IdentityHashMap<Object, Float> sc = new java.util.IdentityHashMap<>();
            for (int i = 0; i < n; i++) {
                Object o = new int[]{i};
                float f = switch (r.nextInt(6)) { case 0 -> 0f; case 1 -> -0f; case 2 -> (float) r.nextInt(4) - 2f; case 3 -> Float.MIN_VALUE;
                    case 4 -> -r.nextFloat(); default -> r.nextFloat() * 100f; };
                if (run % 9 == 0) f = 1f;                       // all ties
                if (run % 11 == 0) f = i;                       // worst order for a naive pivot
                list.add(o);
                sc.put(o, f);
            }
            List<Object> stock = new ArrayList<>(list);
            stock.sort((x, y) -> CullSort.compareScores(sc.get(x), sc.get(y)));
            int[] calls = {0};
            check(CullSort.sortByKey(list, z -> { calls[0]++; return sc.get(z); }), "sorted, run " + run);
            int head = Math.min(n, CullSort.HEAD);
            check(list.subList(0, head).equals(stock.subList(0, head)), "head is stock's, run " + run + " n " + n);
            check(new HashSet<>(list.subList(head, n)).equals(new HashSet<>(stock.subList(head, n))) && list.size() == n, "same tail, run " + run);
            check(calls[0] == (n < 2 ? 0 : n), "one score each, run " + run);
        }
    }

    private static void nanLeavesTheListAlone() throws Throwable {
        List<Object> list = new ArrayList<>(List.of("a", "b", "c"));
        check(!CullSort.sortByKey(list, z -> z.equals("c") ? Float.NaN : 1f), "NaN: stock sorts");
        check(list.equals(List.of("a", "b", "c")), "untouched");
    }

    private static void rewriteRedirectsTheOneSort() {
        byte[] stock = FastTest.bytes("zombie/iso/IsoWorld.class");
        ClassLoader l = ClassLoader.getSystemClassLoader();
        byte[] out = CullSort.rewrite(stock, l);
        check(out != null, "the installed game has the known shape");
        check(FastTransform.verifyError(out, l) == null, "verifies: " + FastTransform.verifyError(out, l));
        List<String> a = calls(stock), b = calls(out);
        check(b.equals(a.stream().map(c -> c.equals("java/util/List.sort") ? "pzbutter/CullSort.sort" : c).toList()) && !a.equals(b), "only the sort changed");
        check(CullSort.rewrite(out, l) == null, "no stock sort left: left alone");
        check(CullSort.rewrite(FastTest.bytes("zombie/GameWindow.class"), l) == null, "another class");
        List<Object> list = new ArrayList<>(List.of("b", "a"));
        @SuppressWarnings("unchecked") Comparator<Object> natural = (Comparator<Object>) (Comparator<?>) Comparator.<String>naturalOrder();
        CullSort.sort(list, natural);
        check(list.equals(List.of("a", "b")), "outside a cull: the plain sort");
    }

    private static List<String> calls(byte[] cf) {
        List<String> out = new ArrayList<>();
        for (var m : ClassFile.of().parse(cf).methods())
            if (m.methodName().equalsString("sceneCullZombies"))
                for (var e : m.code().orElseThrow())
                    if (e instanceof InvokeInstruction i) out.add(i.owner().asInternalName() + "." + i.name().stringValue());
        return out;
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("CullSortKeyTest: " + what); }
}
