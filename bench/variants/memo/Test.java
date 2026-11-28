import java.util.*;
public class Test {
    static void check(boolean c, String m) { if (!c) { System.out.println("FAIL " + m); System.exit(1); } }
    public static void main(String[] a) {
        TreeMap<String, String> tree = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (int i = 0; i < 300; i++) tree.put("Base.Item" + i, "path/" + i);
        int[] calls = {0};
        Map<String, String> t = new AbstractMap<>() { public String get(Object k) { calls[0]++; return tree.get(k); } public Set<Map.Entry<String, String>> entrySet() { return tree.entrySet(); } };
        Impl m = new Impl();
        String[] sp = {"Base.Item5", "base.item5", "BASE.ITEM5", "Base.Missing", "base.missing"};
        for (int r = 0; r < 4; r++) for (String s : sp) check(Objects.equals(m.get(t, s), tree.get(s)), "same as tree " + s);
        check(calls[0] == 5, "one tree call per distinct spelling: " + calls[0]);
        boolean npe = false; try { m.get(tree, null); } catch (NullPointerException e) { npe = true; }
        check(npe, "null key reaches the tree (which throws)");
        tree.put("Base.Missing", "now");
        check(m.get(t, "Base.Missing") == null, "a remembered miss stays until clear");
        m.clear();
        check("now".equals(m.get(t, "Base.Missing")), "clear forgets");
        Random r = new Random(9);
        for (int i = 0; i < 200000; i++) { String k = (r.nextBoolean() ? "Base.Item" : "base.ITEM") + r.nextInt(400); check(Objects.equals(m.get(t, k), tree.get(k)), "random " + k); }
        System.out.println("OK");
    }
}
