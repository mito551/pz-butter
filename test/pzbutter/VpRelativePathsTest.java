package pzbutter;

import java.util.ArrayDeque;
import java.util.Locale;
import java.util.Objects;
import java.util.Random;

/** VpRelativePaths against what Viewpoint's RelativePaths.relative(String) is specified to do, and against that method itself where the mod is installed. */
public final class VpRelativePathsTest {
    private static final String[] EDGES = {null, "", "/", "\\", "C:/a.txt", "C:foo.txt", "a/.", "a/..", "a/...", "a/.../b.txt", "a/../../b.txt", "a/../b.txt", "../a.txt", "./a.txt",
        "media/lua/client/foo.lua", "Media\\Lua\\Client\\Foo.LUA", "Media\\Lua\\A/../B.lua", "media//lua/./client/../shared/X.txt", "dir/", "a/b/", "noext", ".hidden", "..hidden", "a/.hidden", "a//b.png",
        "a/b.c/d", "a/b..c", "a/b.", ".", "..", "...", "/a.txt", "\\a.txt", "media/\u00c4rger/\u0130tem.PNG", "a/\u212aey.txt", "a:b/c.txt", "a/b.txt:", "a/ .txt", "a/. .txt"};

    public static void run() throws Exception {
        matchesTheOracle();
        cleanNameIsTheAnswerItself();
        secondCallComputesNothing();
        installedMod();
        System.out.println("VpRelativePathsTest ok");
    }

    static String oracle(String s) {
        if (s == null || s.isEmpty() || s.indexOf(':') >= 0 || s.charAt(0) == '/' || s.charAt(0) == '\\') return null;
        String name = s.substring(Math.max(s.lastIndexOf('/'), s.lastIndexOf('\\')) + 1);
        if (name.indexOf('.') < 0 || name.chars().allMatch(c -> c == '.')) return null;
        var parts = new ArrayDeque<String>();
        for (String p : s.toLowerCase(Locale.ENGLISH).replace('\\', '/').split("/")) {
            if (p.equals("..")) { if (parts.pollLast() == null) return null; }
            else if (!p.isEmpty() && !p.equals(".")) parts.add(p);
        }
        return String.join("/", parts);
    }

    private static String random(Random r) {
        String few = "a/.\\B:/./..Zz\u00c9_";
        var s = new StringBuilder();
        for (int i = r.nextInt(14); i >= 0; i--) s.append(few.charAt(r.nextInt(few.length())));
        return s.toString();
    }

    static void matchesTheOracle() {
        for (String s : EDGES) assert Objects.equals(VpRelativePaths.normalize(s), oracle(s)) : s + " -> " + VpRelativePaths.normalize(s) + ", not " + oracle(s);
        var r = new Random(5);
        int names = 0;
        for (int i = 0; i < 200_000; i++) {
            String s = random(r), want = oracle(s);
            names += want == null ? 0 : 1;
            assert Objects.equals(VpRelativePaths.normalize(s), want) : s + " -> " + VpRelativePaths.normalize(s) + ", not " + want;
        }
        assert names > 5_000 : names;
    }

    static void cleanNameIsTheAnswerItself() {
        String s = "media/textures/item_axe.png";
        int before = VpRelativePaths.written;
        assert VpRelativePaths.normalize(s) == s && VpRelativePaths.written == before;
    }

    static void secondCallComputesNothing() {
        String s = "Media/Textures/Item_Axe.png";
        int before = VpRelativePaths.written;
        String a = VpRelativePaths.normalize(s), b = VpRelativePaths.normalize(s);
        assert a == b && a.equals("media/textures/item_axe.png") && VpRelativePaths.written == before + 1;
    }

    static void installedMod() throws Exception {
        if (VpJar.missing("VpRelativePathsTest")) return;
        try (var stock = new VpJar.Loader(); var ours = new VpJar.Loader().with(VpRelativePaths.CLS, VpRelativePaths::rewrite)) {
            var a = VpJar.method(stock.load(VpRelativePaths.CLS), "relative", String.class);
            var b = VpJar.method(ours.load(VpRelativePaths.CLS), "relative", String.class);
            var r = new Random(6);
            for (int i = 0; i < 20_000; i++) {
                String s = i < EDGES.length ? EDGES[i] : random(r);
                assert Objects.equals(a.invoke(null, s), b.invoke(null, s)) : s;
            }
            assert VpJar.calls(ours.own.get(VpRelativePaths.CLS), "relative", "java/lang/String", "split") == 0;
        }
    }
}
