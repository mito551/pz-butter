package pzbutter;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * The overrides line of PZButter.properties: "+id" (true), "-id" (false) or "id=value", separated by whitespace or commas.
 * The last token for an id wins. Unknown ids (add-on ids such as vp.fboRelease) are ordinary tokens.
 */
final class Overrides {
    private Overrides() {}

    static Map<String, String> parse(String line) {
        Map<String, String> m = new LinkedHashMap<>();
        if (line == null) return m;
        for (String t : line.split("[\\s,]+")) {
            if (t.isEmpty()) continue;
            int eq = t.indexOf('=');
            if (eq > 0) m.put(t.substring(0, eq), t.substring(eq + 1));
            else if (t.length() > 1 && t.charAt(0) == '+') m.put(t.substring(1), "true");
            else if (t.length() > 1 && t.charAt(0) == '-') m.put(t.substring(1), "false");
        }
        return m;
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
