package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;
import java.util.regex.Pattern;

/** translatorFast: oracle (no '%' means the stock regex changes nothing; a root without the folder has no file) and probe (one stat per root and language). */
public final class TranslatorFastTest {
    static void run() throws Exception {
        Pattern token = Pattern.compile("%%|%([1-9])");
        Random r = new Random(3);
        String alpha = "ab %12$sx.\n";
        for (int n = 0; n < 3000; n++) {
            StringBuilder sb = new StringBuilder();
            for (int i = r.nextInt(20); i > 0; i--) sb.append(alpha.charAt(r.nextInt(alpha.length())));
            String s = sb.toString();
            if (TranslatorFast.unchanged(s)) assert token.matcher(s).replaceAll(m -> "x").equals(s) : s;
        }
        assert !TranslatorFast.unchanged(null) && !TranslatorFast.unchanged("50%");

        Path root = Files.createTempDirectory("tr");
        Files.createDirectories(root.resolve("media/lua/shared/Translate/EN"));
        int before = TranslatorFast.probes.get();
        for (int i = 0; i < 500; i++) {
            assert !TranslatorFast.noFolder(root.toString(), "EN");
            assert TranslatorFast.noFolder(root.toString(), "FR");
        }
        assert TranslatorFast.probes.get() - before == 2 : "two stats for 1,000 asks";
        assert !TranslatorFast.noFolder(null, "EN");
        // flat parser: what it accepts equals JSONObject's toMap, order included; the rest is stock's
        String[] bits = {"a", "Z", " ", "%1", "\\n", "\\t", "\\\"", "\\\\", "\\/", "\\u00e9", "\\b", "\\f", "\\r", "é", "\t", "{", "}", ",", ":", "/*"};
        for (int n = 0; n < 2000; n++) {
            StringBuilder doc = new StringBuilder("{\n");
            for (int i = 0, keys = r.nextInt(30); i < keys; i++) {
                doc.append(i == 0 ? "" : ",\r\n").append(" \"k").append(i).append(bits[r.nextInt(bits.length)]).append("\" : \"");
                for (int j = r.nextInt(8); j > 0; j--) doc.append(bits[r.nextInt(bits.length)]);
                doc.append('"');
            }
            String json = doc.append("\n}\n").toString();
            var mine = TranslatorFast.parseFlat(json);
            var stock = new org.json.JSONObject(json).toMap();
            assert mine != null && mine.equals(stock) : json;
            assert java.util.List.copyOf(mine.keySet()).equals(java.util.List.copyOf(stock.keySet())) : json;
        }
        for (String odd : new String[] {"", "[]", "{\"a\":1}", "{\"a\":null}", "{\"a\":{}}", "{a:\"b\"}", "{'a':'b'}", "{\"a\":\"b\",}", "{\"a\":\"b\",\"a\":\"c\"}",
                "{\"a\":\"b\"} x", "{\"a\":\"b\nc\"}", "{\"a\":\"\\q\"}", "{\"a\":\"\\u12\"}", "{\"a\":\"b", "//c\n{}", "\uFEFF{}"})
            assert TranslatorFast.parseFlat(odd) == null : odd;
        var into = new java.util.HashMap<String, String>(java.util.Map.of("keep", "old", "swap", "old"));
        TranslatorFast.merge(java.util.Map.of("keep", "", "swap", "new", "add", ""), into, v -> v);
        assert into.equals(java.util.Map.of("keep", "old", "swap", "new", "add", "")) : into;
        System.out.println("TranslatorFastTest ok");
    }
}
