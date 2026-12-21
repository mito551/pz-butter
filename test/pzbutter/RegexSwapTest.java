package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.Random;

/** cutawayNoRegex: oracle (same string as replaceAll on random names) and probe (the rewritten class has no String.replaceAll left). */
public final class RegexSwapTest {
    static void run() throws Exception {
        for (String g : new String[]{"blends_natural_.*", ".*_grass_.*", "floors_.*_0"})
            for (String s : new String[]{"blends_natural_01_5", "d_grass_x", "floors_interior_0", "", "blends_natural_"})
                assert RegexSwap.matches(s, g) == s.matches(g) : g + " / " + s;
        for (String c : RegexSwap.GLOB_CLASSES) {
            byte[] in;
            try (var st = ClassLoader.getSystemResourceAsStream(c + ".class")) { in = st.readAllBytes(); }
            byte[] out = RegexSwap.rewriteMatches(in, ClassLoader.getSystemClassLoader(), c);
            assert out != null : c;
            assert java.lang.classfile.ClassFile.of().verify(out).isEmpty() : c;
            assert RegexSwap.rewriteMatches(out, ClassLoader.getSystemClassLoader(), c) == null : "already rewritten " + c;
        }
        sameAsStock();
        rewriteRemovesStockCalls();
        System.out.println("RegexSwapTest ok");
    }

    static void sameAsStock() {
        String[] fixed = {"", "_", "a_", "_a", "a_b_c", "location_community_medical_01_45", "walls_exterior_roofs_03_17", "noUnderscore", "x__", "a\nb_c", "a_b\r_c", "é_ü_9"};
        Random r = new Random(7);
        String alpha = "ab_1\n.";
        for (int n = 0; n < 2000; n++) {
            StringBuilder sb = new StringBuilder();
            for (int i = r.nextInt(12); i > 0; i--) sb.append(alpha.charAt(r.nextInt(alpha.length())));
            check(sb.toString());
        }
        for (String s : fixed) check(s);
        for (String p : new String[] {"", "a\\b", "\\\\x\\", "a/b\\c\\\\d", "no slash"}) assert RegexSwap.replaceAll(p, "\\\\", "/").equals(p.replaceAll("\\\\", "/")) : p;
        assert RegexSwap.replaceAll("a.b", "\\.", "-").equals("a-b");   // another pattern: stock
        assert RegexSwap.replaceAll("a_b", "(.*)_", "X").equals("a_b".replaceAll("(.*)_", "X"));
    }

    static void check(String s) { assert RegexSwap.replaceAll(s, "(.*)_", "").equals(s.replaceAll("(.*)_", "")) : s; }

    static void rewriteRemovesStockCalls() throws Exception {
        byte[] in;
        try (var s = ClassLoader.getSystemResourceAsStream(RegexSwap.CLS + ".class")) { in = s.readAllBytes(); }
        byte[] out = RegexSwap.rewrite(in, ClassLoader.getSystemClassLoader());
        assert out != null;
        int stock = 0, mine = 0;
        for (var mm : ClassFile.of().parse(out).methods()) if (mm.code().isPresent())
            for (var e : mm.code().get().elementList()) if (e instanceof InvokeInstruction i) {
                if (i.owner().asInternalName().equals("java/lang/String") && i.name().equalsString("replaceAll")) stock++;
                if (i.owner().asInternalName().equals("pzbutter/RegexSwap")) mine++;
            }
        assert stock == 0 && mine == 2 : stock + "/" + mine;
        assert RegexSwap.rewrite(out, ClassLoader.getSystemClassLoader()) == null;          // nothing left to swap
        assert RegexSwap.rewrite(RegexSwapTest.class.getResourceAsStream("RegexSwapTest.class").readAllBytes(), null) == null;
    }
}
