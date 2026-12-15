package pzbutter;

import java.util.Arrays;
import java.util.List;

/** Plan 38 Task 1: every key carries a group, a kind, its range, its stock value and the keys it needs, from one META table. */
final class KeysMetaTest {
    private KeysMetaTest() {}

    static void run() throws Exception {
        for (Keys.Key k : Keys.BY_NAME.values()) {
            assert k.group() != null && k.kind() != null : k.name();
            assert (k.kind() == Keys.Kind.DEV) == k.name().startsWith("dev") : k.name();
            assert (k.kind() == Keys.Kind.DEV) == (k.group() == Keys.Group.DEV) : k.name();
            assert (k.kind() == Keys.Kind.DIAG) == (k.group() == Keys.Group.DIAG) : k.name();
            for (String n : k.needs()) assert Keys.BY_NAME.containsKey(n) : k.name() + " needs " + n;
            // C-222: a param is a constant (Settings.text / num / mode ignore the file for it): a settable TRADEOFF must be an option
            if (k.kind() == Keys.Kind.TRADEOFF && k.role() == Keys.Role.PARAM)
                assert !k.needs().isEmpty() && k.type() != Keys.Type.MODE && k.type() != Keys.Type.TEXT : k.name() + " is a TRADEOFF param that nothing can set";
        }
        assert Keys.BY_NAME.get("enabled").kind() == Keys.Kind.TOP;
        assert Keys.BY_NAME.get("treesInChunkTexture").kind() == Keys.Kind.TRADEOFF;
        assert Keys.BY_NAME.get("cutawayFast").kind() == Keys.Kind.SPEEDUP;
        assert Keys.BY_NAME.get("bakeFrameBudget").needs().equals(List.of("bakeScheduler"));
        assert Keys.BY_NAME.get("gpuMaxFrames").stockValue().equals("0");
        assert Keys.BY_NAME.get("driveTreeCutaway").stockValue().equals("true");
        // every old range survives exactly
        for (String line : ArchTest.golden("ranges-before-38.txt").split("\n")) {
            if (line.isBlank()) continue;
            String[] p = line.split(" ");
            assert Arrays.equals(Keys.RANGE.get(p[0]), new int[] { Integer.parseInt(p[1]), Integer.parseInt(p[2]) }) : p[0];
        }
        assert Keys.RANGE.size() == ArchTest.golden("ranges-before-38.txt").split("\n").length : "range count";
        // Plan 38 T7: only visible keys get a line in the template, and the overrides line is there
        String t = Keys.template();
        for (Keys.Key k : Keys.BY_NAME.values())
            assert t.contains("\n" + k.name() + "=") == Keys.visible(k) : k.name();
        assert SelfTest.dflt("overrides=");
        // every setting on the options page has a human name in Options.lua's TEXT table
        String lua = java.nio.file.Files.readString(java.nio.file.Path.of("mod/PZButter/42/media/lua/client/PZButter/Options.lua"));
        int onPage = 0;
        for (String row : Keys.pageRows().split("\n")) {
            String[] f = row.split("\t");
            if (f[0].equals("title")) continue;
            onPage++;
            assert lua.contains("\n\t" + f[1] + " = { \"") : "no page name for " + f[1];
        }
        // the 100-row cap was removed by the user 2026-12-09 (C-222 made about 22 tuning keys visible); to be gone over again once the needed configuration is clearer
        assert onPage > 0;
        // user rule 2026-12-07: under 50 option switches that do not depend on another key (an option with needs= is a sub-line of its parent; unit and group switches are not options)
        long free = Keys.BY_NAME.values().stream().filter(k -> Keys.visible(k) && k.role() == Keys.Role.OPTION && k.needs().isEmpty()).count();
        assert free > 0;   // the 50-switch cap was removed with the row cap (user 2026-12-09); see above
        // the page shows the master switch, the group switches and trade-off parents only: no dev, diagnostic or parameter key
        // bootScreen is the one conditional row: shown only while Lugli Fast Loading is installed (hermetic pin: none)
        LugliCoord.installedMemo = java.util.Set.of();
        java.util.Set<String> page = new java.util.HashSet<>();
        for (String row : Keys.pageRows().split("\n")) { String[] f = row.split("\t"); if (!f[0].equals("title")) page.add(f[1]); }
        for (Keys.Key k : Keys.BY_NAME.values()) {
            boolean want = (k.name().equals("enabled") || k.name().equals("horde")   // horde: the one mod-options switch of the crowd engine (Ruling T2)
                || k.name().endsWith("Features") && k.kind() == Keys.Kind.TOP
                || Keys.visible(k) && k.kind() == Keys.Kind.TRADEOFF && k.type() != Keys.Type.TEXT)
                && !(k.name().equals("bootScreen") && !LugliCoord.flInstalled()) && !(k.name().equals("luajitMode") && !LuajitCoord.present())
                && !(k.name().startsWith("horde") && !k.name().equals("horde"));   // horde sub-keys: properties only (Ruling T2)
            assert page.contains(k.name()) == want : k.name() + (want ? " missing from" : " should not be on") + " the page";
        }
    }
}
