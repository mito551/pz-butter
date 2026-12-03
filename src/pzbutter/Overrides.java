package pzbutter;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;

/**
 * The overrides line of PZButter.properties: "+id" (true), "-id" (false) or "id=value", separated by whitespace (a value may hold commas: uiRetainExclude=A,B).
 * The last token for an id wins. Unknown ids (add-on ids such as vp.fboRelease) are ordinary tokens.
 */
final class Overrides {
    private Overrides() {}

    static Map<String, String> parse(String line) {
        Map<String, String> m = new LinkedHashMap<>();
        if (line == null) return m;
        for (String t : line.trim().split("\\s+")) {
            if (t.isEmpty()) continue;
            int eq = t.indexOf('=');
            if (eq > 0) m.put(t.substring(0, eq), t.substring(eq + 1));
            else if (t.length() > 1 && t.charAt(0) == '+') m.put(t.substring(1), "true");
            else if (t.length() > 1 && t.charAt(0) == '-') m.put(t.substring(1), "false");
        }
        return m;
    }

    /** The switch key of a player group ("renderFeatures"), or null for TOP, DIAG and DEV, which no switch covers. */
    static String groupSwitch(Keys.Group g) {
        return switch (g) {
            case TOP, DIAG, DEV -> null;
            default -> g.name().toLowerCase(Locale.ROOT) + "Features";
        };
    }

    /**
     * The effective raw value of every registry id, from the file's properties alone (no game class: premain reads this
     * before Side resolves). First match wins: the id's group switch is false (its stock value), the overrides line holds
     * it, a line of its own, its default. enabled=false and ModCompat's forced-off stay with Settings.flag/num/text.
     */
    static Map<String, String> resolve(Properties p) {
        Map<String, String> ov = parse(p.getProperty("overrides"));
        Map<String, String> r = new LinkedHashMap<>();
        for (Keys.Key k : Keys.BY_NAME.values()) {
            String sw = groupSwitch(k.group());
            String v;
            if (sw != null && !Settings.bool(p.getProperty(sw), true)) v = k.stockValue();
            else if (ov.containsKey(k.name())) v = ov.get(k.name());
            else v = p.getProperty(k.name(), k.dflt());
            r.put(k.name(), v);
        }
        return r;
    }

    /** Ids sorted; "+id" for true, "-id" for false, "id=value" otherwise; one space between. */
    static String render(Map<String, String> m) {
        StringBuilder b = new StringBuilder();
        for (Map.Entry<String, String> e : new TreeMap<>(m).entrySet()) {
            if (b.length() > 0) b.append(' ');
            String v = e.getValue();
            if (v.equalsIgnoreCase("true")) b.append('+').append(e.getKey());
            else if (v.equalsIgnoreCase("false")) b.append('-').append(e.getKey());
            else b.append(e.getKey()).append('=').append(v);
        }
        return b.toString();
    }
}
