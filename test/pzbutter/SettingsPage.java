package pzbutter;

import java.util.ArrayList;
import java.util.List;

/** SETTINGS.md rendered from Keys itself (replaces tools/doc_row.py): the key tables between the keys:begin and keys:end markers. */
final class SettingsPage {
    private SettingsPage() {}

    static final String BEGIN = "<!-- keys:begin -->", END = "<!-- keys:end -->";

    private static String cell(String s) { return s.replace("|", "\\|"); }

    /** What the key does, as one line: the registered text without its leading "name: ". */
    private static String what(Keys.Key k) {
        String t = k.doc().replace("\n", " ");
        return cell(t.startsWith(k.name() + ":") ? t.substring(k.name().length() + 1).stripLeading() : t);
    }

    static String tables() {
        List<Keys.Key> ks = new ArrayList<>();
        for (Keys.Key k : Keys.BY_NAME.values()) if (k.doc() != null) ks.add(k);
        StringBuilder b = new StringBuilder("## The file\n\n"
            + "`PZButter.properties` holds the master switch, one switch per group, the trade-offs you may want to choose one by one, "
            + "and one `overrides` line for every other setting: `+id` (on), `-id` (off) or `id=value`, separated by spaces. "
            + "A group switch set to `false` puts every setting of its group back to the game's own behaviour, whatever `overrides` says. "
            + "A line for an id that no longer exists is dropped when the game starts.\n\n"
            + "| Key | Default | What it does |\n|---|---|---|\n");
        for (Keys.Group g : Keys.Group.values())
            for (Keys.Key k : ks)
                if (k.group() == g && Keys.visible(k) && (g == Keys.Group.TOP || k.kind() == Keys.Kind.TRADEOFF))
                    b.append("| `").append(k.name()).append("` | `").append(k.dflt()).append("` | ").append(what(k)).append(" |\n");
        b.append("\n## Every setting, by group\n\n"
            + "Kind: speedup (only cost changes), trade-off (you could notice something besides speed), diagnostic (logs and files only), "
            + "dev (developer tools). Default `always on`: a fix, applied whatever the file says. Where: `line` = its own line in the file, "
            + "`overrides` = set it in the overrides line, `its unit` = follows the unit's switch, `fixed` = not settable (a line for it is dropped).\n\n");
        for (Keys.Group g : Keys.Group.values()) {
            if (g == Keys.Group.TOP) continue;
            List<Keys.Key> rows = new ArrayList<>();
            for (Keys.Key k : ks) if (k.group() == g) rows.add(k);
            if (rows.isEmpty()) continue;
            String sw = g == Keys.Group.DIAG || g == Keys.Group.DEV ? "" : " (switch: `" + Overrides.groupSwitch(g) + "`)";
            b.append("### ").append(Keys.groupTitle(g)).append(sw).append("\n\n| Id | Kind | Default | Where | What it does |\n|---|---|---|---|---|\n");
            for (Keys.Key k : rows) {
                String where = Keys.visible(k) ? "line" : switch (k.role()) { case PART -> "its unit"; case PARAM, FIX -> "fixed"; default -> "overrides"; };
                String dflt = k.role() == Keys.Role.FIX ? "always on" : "`" + k.dflt() + "`";
                b.append("| `").append(k.name()).append("` | ").append(k.kind().name().toLowerCase()).append(" | ").append(dflt)
                    .append(" | ").append(where).append(" | ").append(what(k)).append(" |\n");
            }
            b.append('\n');
        }
        return b.toString().stripTrailing() + "\n";
    }

    /** The whole SETTINGS.md: the prose around the markers stays, the tables are replaced. */
    static String render(String md) {
        int a = md.indexOf(BEGIN), e = md.indexOf(END, a < 0 ? 0 : a);
        if (a < 0 || e < 0) throw new IllegalStateException("SETTINGS.md has no " + BEGIN + " / " + END + " markers");
        return md.substring(0, a) + BEGIN + "\n" + tables() + md.substring(e);
    }
}
