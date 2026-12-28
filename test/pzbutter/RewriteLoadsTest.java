package pzbutter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What a rewrite must not load. Java shows a class that loads while another is being patched to no patcher: it stays the game's. If a rewrite
 * loads the very class it patches, that class is lost ("duplicate class definition", seen in the game 2026-12-25: autosave, menus and all
 * worker threads were off). If it loads a class that gets a field of ours, the field can never be added. Any other class is patched again
 * later (FastTransform.finish). Every rewrite runs here, the switched-off ones too; the fields are asked of a player's start with every option on
 * (a part follows its unit there, not its own default: CarSearch, 2026-12-28), and no class is defined in between, so none hides another's load.
 * A class that another one's turn loaded shows nothing in its own turn, and the game asks for the classes in another order (IsoChunk,
 * 2026-12-28: all worker threads were off): each of those runs once more, alone in a loader of its own.
 */
public final class RewriteLoadsTest {
    private RewriteLoadsTest() {}

    static void run() throws Exception {
        int n = check(true);
        check(false);
        System.out.println("[test] RewriteLoadsTest ok, " + n + " classes");
    }

    private static int check(boolean all) throws Exception {
        var early = new java.util.LinkedHashSet<String>();
        int n = check(all, null, early);
        var bad = new ArrayList<String>();
        if (all) for (String cls : early) try { check(true, cls, new java.util.HashSet<>()); } catch (AssertionError e) { bad.add(e.getMessage()); }
        assert bad.isEmpty() : String.join("\n", bad);
        return n;
    }

    /** only: this class alone, or null for every one. early: gets the classes that were loaded before their own turn. */
    private static int check(boolean all, String only, java.util.Set<String> early) throws Exception {
        var during = new String[2];   // the class being patched; the one that loads after its patches
        var loaded = new ArrayList<String[]>();
        var loader = new GameLoader((c, b) -> { if (during[0] != null) loaded.add(new String[] {c, during[0]}); if (!c.equals(during[1])) early.add(c); return b; });
        @SuppressWarnings("unchecked")
        var fields = (Map<String, Boolean>) loader.loadClass(RewriteLoadsTest.class.getName()).getMethod("rewriteAll", String[].class, boolean.class, String.class).invoke(null, during, all, only);
        early.retainAll(fields.keySet());
        assert only != null || fields.size() > (all ? 150 : 60) : fields.size() + " classes were patched";
        var bad = new ArrayList<String>();
        for (String[] l : loaded) if (l[1].equals(l[0]) || !all && Boolean.TRUE.equals(fields.get(l[0]))) bad.add(l[0] + (l[1].equals(l[0]) ? " is lost: its own rewrite loads it" : " gets no field: loaded while " + l[1] + " is patched"));
        assert bad.isEmpty() : String.join("\n", bad);
        return fields.size();
    }

    /** Inside the loader: every class's rewrites, then the class itself, as FastTransform.predefine does. Returns the classes, true for one that gets a field. */
    public static Map<String, Boolean> rewriteAll(String[] during, boolean all, String only) throws Exception {
        var loader = RewriteLoadsTest.class.getClassLoader();
        if (all) SelfTest.load("enabled=true\n");
        else {
            var on = new StringBuilder("enabled=true\n");
            for (Keys.Key k : Keys.BY_NAME.values()) if (k.role() == Keys.Role.OPTION && k.type() == Keys.Type.FLAG) on.append(k.name()).append("=true\n");
            Settings.load(SelfTest.writeRaw(on.toString()));
        }
        var fields = new LinkedHashMap<String, Boolean>();
        for (Rewrites.R r : Rewrites.ALL) if ((all || r.enabled()) && (only == null || only.equals(r.cls()))) fields.merge(r.cls(), r.addsFields(), Boolean::logicalOr);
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
            if (!all) continue;
            during[1] = cls;
            Class.forName(cls.replace('/', '.'), false, loader);
        }
        return fields;
    }
}
