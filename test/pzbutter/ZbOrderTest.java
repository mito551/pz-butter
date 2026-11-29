package pzbutter;

import java.nio.file.Files;
import java.nio.file.Path;

final class ZbOrderTest {
    static final String ES = "\"PZButter_ExpandedStorage\": {\n      \"infPath\": \"C:\\\\a\\\\mod.info\",\n      \"jarPath\": \"C:\\\\a\\\\E.jar\"\n    }";
    static final String US = "\"PZButter\": {\n      \"infPath\": \"C:\\\\{b}\\\\mod.info\",\n      \"jarPath\": \"C:\\\\b\\\\P.jar\"\n    }";
    static final String LL = "\"Other\": {}";

    static String cfg(String... mods) {
        return "{\n  \"trusted_authors\": [1, 2],\n  \"preload_mods\": {\n    " + String.join(",\n    ", mods) + "\n  },\n  \"auto_fix_mod_order\": true\n}\n";
    }

    static void run() throws Exception {
        check(cfg(US, ES, LL).equals(ZbOrder.first(cfg(ES, US, LL), "PZButter")), "ours moves first, the others keep their order and text");
        check(cfg(US, ES, LL).equals(ZbOrder.first(cfg(ES, LL, US), "PZButter")), "ours moves from last to first");
        check(ZbOrder.first(cfg(US, ES), "PZButter") == null, "already first: no change");
        check(ZbOrder.first(cfg(ES, LL), "PZButter") == null, "not registered: no change");
        check(ZbOrder.first(cfg(), "PZButter") == null, "empty preload_mods: no change");
        check(ZbOrder.first("{\"trusted_authors\": []}", "PZButter") == null, "no preload_mods: no change");
        check(ZbOrder.first("{\"preload_mods\": {\"a\": {", "PZButter") == null, "truncated: no change");
        check(ZbOrder.first("not json", "PZButter") == null, "not JSON: no change");

        Path dir = Files.createTempDirectory("pzb-zborder");
        Path f = dir.resolve("config.json");
        check(!ZbOrder.run(f), "missing file: nothing written");
        check(!Files.exists(f), "missing file stays missing");
        Files.writeString(f, cfg(ES, US));
        check(ZbOrder.run(f) && Files.readString(f).equals(cfg(US, ES)), "run rewrites the file");
        check(!ZbOrder.run(f), "second run: unchanged");
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("ZbOrderTest: " + what); }
}
