package pzbutter;

import java.util.List;

/** jvmJson: the launcher-file rewrite. The cores are pure; apply() is exercised through them. */
final class JvmJsonTest {
    private JvmJsonTest() {}

    static final String STOCK = """
        {
          "mainClass" : "zombie/gameStates/MainScreenState",
          "classpath" : [ ".", "projectzomboid.jar" ],
          "vmArgs" : [
          "-agentlib:zbNative",
          "-Xmx8192m",
          "-XX:+UseZGC",
          "-XX:+ZGenerational",
          "-Djava.library.path=win64/;.",
          "-Djava.class.path=S:\\\\steamapps\\\\common\\\\ProjectZomboid\\\\projectzomboid.jar"
        ],
          "windows" : {
            "10.0.17134" : {
              "vmArgs" : [ "-XX:+UseZGC", "-XX:-Foo" ]
            }
          }
        }
        """;

    static JvmJson.Plan plan(int pct, long ramMb, String aot, boolean exists) { return new JvmJson.Plan(true, pct, ramMb, aot, exists); }

    static void run() {
        stockGetsG1AndHalfTheMemory();
        userHeapIsKept();
        otherCollectorIsKept();
        nestedArraysOnlyLoseZgc();
        aotRecordsThenUses();
        foreignAotIsReplacedOrLeftAlone();
        rewriteIsIdempotentAndKeepsLayout();
        crlfStaysCrlf();
        heapBounds();
        noVmArgsIsNull();
    }

    static void stockGetsG1AndHalfTheMemory() {
        String out = JvmJson.rewrite(STOCK, plan(50, 32768, null, false));
        assert out.contains("\"-Xmx16384m\"") && !out.contains("8192m") : out;
        assert !out.contains("ZGC") && !out.contains("ZGenerational") : out;
        assert out.contains("\"-XX:+UseG1GC\"") && out.contains("\"-XX:MaxGCPauseMillis=5\"") && out.contains("\"-XX:G1HeapRegionSize=8m\"")
            && out.contains("\"-XX:InitiatingHeapOccupancyPercent=15\"") && out.contains("\"-XX:G1MixedGCCountTarget=4\"") : out;
        assert out.contains(JvmJson.MARKER);
        assert out.contains("S:\\\\steamapps\\\\common\\\\ProjectZomboid\\\\projectzomboid.jar") : out;   // backslashes survive the round trip
        assert out.contains("\"-XX:-Foo\"");
    }

    static void userHeapIsKept() {
        String user = STOCK.replace("-Xmx8192m", "-Xmx12g");
        String out = JvmJson.rewrite(user, plan(50, 32768, null, false));
        assert out.contains("\"-Xmx12g\"") && !out.contains("-Xmx16384m") : out;
        for (String other : new String[] {"-Xms4g", "-XX:MaxRAMPercentage=40", "-XX:MaxHeapSize=6g"}) {
            String o = JvmJson.rewrite(STOCK.replace("\"-Xmx8192m\"", "\"" + other + "\""), plan(50, 32768, null, false));
            assert o.contains("\"" + other + "\"") && !o.contains("-Xmx") : other + "\n" + o;     // no second heap switch next to theirs
        }
        String none = JvmJson.rewrite(STOCK.replace("  \"-Xmx8192m\",\n", ""), plan(50, 32768, null, false));
        assert none.contains("\"-Xmx16384m\"") : none;                                              // no heap switch at all: one is added
        String zero = JvmJson.rewrite(STOCK, plan(0, 32768, null, false));
        assert zero.contains("\"-Xmx8192m\"") : zero;                                              // percent 0: the heap stays
        assert JvmJson.xmxMb("-Xmx8g") == 8192 && JvmJson.xmxMb("-Xmx512m") == 512 && JvmJson.xmxMb("-Xmx1048576k") == 1024 && JvmJson.xmxMb("-Xms1g") == -1;
    }

    static void otherCollectorIsKept() {
        String par = STOCK.replace("\"-XX:+UseZGC\"", "\"-XX:+UseParallelGC\"");
        String out = JvmJson.rewrite(par, plan(50, 32768, null, false));
        assert !out.contains("G1") && out.contains("UseParallelGC") && !out.contains("\"-XX:+UseZGC\"") : out;
        String g1 = STOCK.replace("\"-XX:+UseZGC\"", "\"-XX:+UseG1GC\"");
        String o2 = JvmJson.rewrite(g1, plan(50, 32768, null, false));
        assert !o2.contains("MaxGCPauseMillis") : o2;                                               // their G1 is theirs: no pause target added
    }

    static void nestedArraysOnlyLoseZgc() {
        String out = JvmJson.rewrite(STOCK, plan(50, 32768, null, false));
        int nested = out.indexOf("\"10.0.17134\"");
        String tail = out.substring(nested);
        assert !tail.contains("ZGC") && tail.contains("\"-XX:-Foo\"") && !tail.contains("G1") && !tail.contains("-Xmx") && !tail.contains(JvmJson.MARKER) : tail;
    }

    static void aotRecordsThenUses() {
        String rec = JvmJson.rewrite(STOCK, plan(50, 32768, "C:\\users\\steamuser\\Zomboid\\PZButter\\aot\\client-ab.aot", false));
        assert rec.contains("\"-XX:AOTCacheOutput=C:\\\\users\\\\steamuser\\\\Zomboid\\\\PZButter\\\\aot\\\\client-ab.aot\"") && rec.contains("-XX:-AOTClassLinking") : rec;
        assert !rec.contains("AOTCache=") && !rec.contains("AOTMode");
        String use = JvmJson.rewrite(rec, plan(50, 32768, "C:\\users\\steamuser\\Zomboid\\PZButter\\aot\\client-ab.aot", true));
        assert use.contains("\"-XX:AOTMode=auto\"") && use.contains("\"-XX:AOTCache=C:") && !use.contains("AOTCacheOutput") : use;
    }

    static void foreignAotIsReplacedOrLeftAlone() {
        String pzo = STOCK.replace("  \"-agentlib:zbNative\",\n", "  \"-agentlib:zbNative\",\n  \"-XX:-AOTClassLinking\",\n  \"-Dpzoptpreloader.aotManaged=true\",\n"
            + "  \"-Xlog:aot=info\",\n  \"-XX:AOTMode=auto\",\n  \"-XX:AOTCache=C:\\\\pzo.aot\",\n");
        String ours = JvmJson.rewrite(pzo, plan(50, 32768, "C:\\own.aot", false));
        assert !ours.contains("pzo") && !ours.contains("aotManaged") && !ours.contains("-Xlog:aot") && ours.contains("AOTCacheOutput=C:\\\\own.aot") : ours;
        String left = JvmJson.rewrite(pzo, plan(50, 32768, null, false));
        assert left.contains("AOTCache=C:\\\\pzo.aot") && left.contains("aotManaged=true") && left.contains("-Xlog:aot=info") : left;   // PZO manages it: untouched
    }

    static void rewriteIsIdempotentAndKeepsLayout() {
        JvmJson.Plan p = plan(50, 32768, "C:\\own.aot", true);
        String once = JvmJson.rewrite(STOCK, p);
        assert JvmJson.rewrite(once, p).equals(once);
        assert once.contains("\"classpath\" : [ \".\", \"projectzomboid.jar\" ]") : once;       // arrays this does not edit are untouched
        assert once.contains("\n  \"-agentlib:zbNative\",\n") : once;                    // one element a line at the first element's indent
        assert once.contains("\n],\n") : once;                // the closing bracket keeps its place
        assert once.contains("[ \"-XX:-Foo\" ]") : once;                                          // a one-line array stays on one line
    }

    static void crlfStaysCrlf() {
        String out = JvmJson.rewrite(STOCK.replace("\n", "\r\n"), plan(50, 32768, null, false));
        assert out.contains("\"-Xmx16384m\",\r\n") && !out.replace("\r\n", "").contains("\n") : out;
    }

    static void heapBounds() {
        assert JvmJson.heapMb(4096, 50) == 3072;       // the floor
        assert JvmJson.heapMb(16384, 50) == 8192;
        assert JvmJson.heapMb(131072, 50) == 30720;    // under the compressed-pointer limit
    }

    static void noVmArgsIsNull() {
        assert JvmJson.rewrite("{ \"mainClass\" : \"x\" }", plan(50, 16384, null, false)) == null;
        assert JvmJson.rewrite("{ \"vmArgs\" : [ 1, 2 ] }", plan(50, 16384, null, false)) == null;   // not strings: left as it is
        assert List.of("a").size() == 1;
    }
}
