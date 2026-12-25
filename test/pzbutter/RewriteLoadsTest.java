package pzbutter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What a rewrite must not load. Java shows a class that loads while another is being patched to no patcher: it stays the game's. If a rewrite
 * loads the very class it patches, that class is lost ("duplicate class definition", seen in the game 2026-12-25: autosave, menus and all
 * worker threads were off). If it loads a class that gets a field of ours, the field can never be added. Any other class is patched again
 * later (FastTransform.finish). Every rewrite runs here, the switched-off ones too; the fields are asked of a start with the default settings.
 */
public final class RewriteLoadsTest {
    private RewriteLoadsTest() {}

    static void run() throws Exception {
        int n = check(true);
        check(false);
        System.out.println("[test] RewriteLoadsTest ok, " + n + " classes");
    }

    private static int check(boolean all) throws Exception {
        var during = new String[1];   // the class being patched
        var loaded = new ArrayList<String[]>();
        var loader = new GameLoader((c, b) -> { if (during[0] != null) loaded.add(new String[] {c, during[0]}); return b; });
        @SuppressWarnings("unchecked")
        var fields = (Map<String, Boolean>) loader.loadClass(RewriteLoadsTest.class.getName()).getMethod("rewriteAll", String[].class, boolean.class).invoke(null, during, all);
        assert fields.size() > (all ? 150 : 60) : fields.size() + " classes were patched";
        var bad = new ArrayList<String>();
        for (String[] l : loaded) if (l[1].equals(l[0]) || !all && Boolean.TRUE.equals(fields.get(l[0]))) bad.add(l[0] + (l[1].equals(l[0]) ? " is lost: its own rewrite loads it" : " gets no field: loaded while " + l[1] + " is patched"));
        assert bad.isEmpty() : String.join("\n", bad);
        return fields.size();
    }

    /** Inside the loader: every class's rewrites, then the class itself, as FastTransform.predefine does. Returns the classes, true for one that gets a field. */
    public static Map<String, Boolean> rewriteAll(String[] during, boolean all) throws Exception {
        var loader = RewriteLoadsTest.class.getClassLoader();
        SelfTest.load("enabled=true\n");
        var fields = new LinkedHashMap<String, Boolean>();
        for (Rewrites.R r : Rewrites.ALL) if (all || r.enabled()) fields.merge(r.cls(), r.addsFields(), Boolean::logicalOr);
        for (String cls : List.copyOf(fields.keySet())) {
            byte[] b;
            try (var in = loader.getResourceAsStream(cls + ".class")) {
                if (in == null) { fields.remove(cls); continue; }   // a mod's class
                b = in.readAllBytes();
            }
            during[0] = cls;
            Side.enterTransform();
            try { for (Rewrites.R r : Rewrites.forClass(cls)) if (all || r.enabled()) try { r.fn().apply(b, loader); } catch (Throwable t) { /* what it makes is checked elsewhere */ } }
            finally { Side.exitTransform(); during[0] = null; }
            Class.forName(cls.replace('/', '.'), false, loader);
        }
        return fields;
    }
}
