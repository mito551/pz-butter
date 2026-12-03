package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.PoolEntry;
import java.util.Map;
import java.util.Properties;

/** Plan 38 Task 5: values resolve through group switches and the overrides line; resolving loads no game class. */
final class ResolveTest {
    private ResolveTest() {}

    static Properties props(String text) {
        Properties p = new Properties();
        try { p.load(new java.io.StringReader(text)); } catch (java.io.IOException e) { throw new RuntimeException(e); }
        return p;
    }

    static boolean noGameClassReferences(Class<?>... cs) throws Exception {
        for (Class<?> c : cs)
            try (var in = c.getResourceAsStream(c.getSimpleName() + ".class")) {
                for (PoolEntry e : ClassFile.of().parse(in.readAllBytes()).constantPool())
                    if (e instanceof ClassEntry ce && ce.asInternalName().startsWith("zombie/")) return false;
            }
        return true;
    }

    static void run() throws Exception {
        Map<String, String> r = Overrides.resolve(props("renderFeatures=false\noverrides=+cutawayFast\ntreesInChunkTexture=true\n"));
        assert r.get("cutawayFast").equals("false");            // group off beats an override (Review Focus 4)
        assert r.get("treesInChunkTexture").equals("false");    // group off beats a visible trade-off
        assert r.get("driveTreeCutaway").equals("true");        // stockOn key: its stock value is true
        assert r.get("limiterSleep").equals("true");            // FRAME group still on: default
        r = Overrides.resolve(props("overrides=+cutawayFast bakeFrameBudget=4\n"));
        assert r.get("cutawayFast").equals("true") && r.get("bakeFrameBudget").equals("4");
        assert r.get("limiterSleep").equals("true");            // default
        r = Overrides.resolve(props("frameFeatures=false\n"));
        assert r.get("limiterSleep").equals("false") && r.get("gpuMaxFrames").equals("0");   // stock values, stock= honoured
        assert r.get("frameLog").equals("false") && r.get("enabled").equals("true");         // DIAG and TOP keys: no switch
        r = Overrides.resolve(props("overrides=-limiterSleep\nlimiterSleep=true\n"));
        assert r.get("limiterSleep").equals("false");           // overrides beat a key's own line
        // through Settings: a loaded file reads the resolved values
        Settings.load(SelfTest.write("enabled=true\nrenderFeatures=false\ncutawayFast=true\noverrides=bakeFrameBudget=7\n"));
        assert !Settings.flag("cutawayFast") && Settings.num("bakeFrameBudget") == 8;   // group off: stock / default
        Settings.load(SelfTest.write("enabled=true\noverrides=+cutawayFast bakeFrameBudget=7\n"));
        assert Settings.flag("cutawayFast") && Settings.num("bakeFrameBudget") == 7;
        Settings.load(SelfTest.write("enabled=true\n"));
        // early reads (Review Focus 3): resolving loads no game class
        assert noGameClassReferences(Overrides.class, Keys.class);
        System.out.println("[ResolveTest] ok");
    }
}
