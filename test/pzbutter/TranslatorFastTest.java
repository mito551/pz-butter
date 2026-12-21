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
        System.out.println("TranslatorFastTest ok");
    }
}
