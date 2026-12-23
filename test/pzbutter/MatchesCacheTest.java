package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.Random;

/** worldGenRegexCache: oracle (same answer as String.matches on the glob patterns the game builds) and probe (one compile per pattern; the class loses its stock call). */
public final class MatchesCacheTest {
    static void run() throws Exception {
        String[] globs = {"^floors_*", "^walls_exterior_.*", "^blends_natural_01_?", "^a\\.b", "^", "^.*"};
        Random r = new Random(2);
        String alpha = "ab_.1\n*";
        int before = MatchesCache.compiled.get();
        for (int n = 0; n < 3000; n++) {
            StringBuilder sb = new StringBuilder();
            for (int i = r.nextInt(14); i > 0; i--) sb.append(alpha.charAt(r.nextInt(alpha.length())));
            for (String g : globs) assert MatchesCache.matches(sb.toString(), g) == sb.toString().matches(g) : g + " / " + sb;
        }
        for (int n = 0; n < 2; n++) for (String g : globs) for (String[] c : new String[][] {{".", "\\."}, {"*", ".*"}, {"?", ".?"}, {"a", "b"}})
            assert MatchesCache.replace(g, c[0], c[1]).equals(g.replace(c[0], c[1])) : g + " " + c[0];   // asked twice: kept, then answered
        assert MatchesCache.compiled.get() - before == globs.length : "one compile per pattern";
        try { MatchesCache.matches("x", "("); assert false; } catch (java.util.regex.PatternSyntaxException expected) { }
        for (String cls : MatchesCache.CLASSES) {
            byte[] in;
            try (var s = ClassLoader.getSystemResourceAsStream(cls + ".class")) { in = s.readAllBytes(); }
            byte[] out = MatchesCache.rewrite(in, ClassLoader.getSystemClassLoader(), cls);
            assert out != null : cls;
            int stock = 0, mine = 0;
            for (var mm : ClassFile.of().parse(out).methods()) if (mm.code().isPresent())
                for (var e : mm.code().get().elementList()) if (e instanceof InvokeInstruction i) {
                    if (i.owner().asInternalName().equals("java/lang/String") && (i.name().equalsString("matches") || i.name().equalsString("replace") && i.type().stringValue().contains("CharSequence"))) stock++;
                    if (i.owner().asInternalName().equals("pzbutter/MatchesCache")) mine++;
                }
            assert stock == 0 && mine >= 1 : stock + "/" + mine;   // WorldGenUtils has one call
            assert ClassFile.of().verify(out).isEmpty() : ClassFile.of().verify(out);
            assert MatchesCache.rewrite(out, ClassLoader.getSystemClassLoader(), cls) == null;
        }
        System.out.println("MatchesCacheTest ok");
    }
}
