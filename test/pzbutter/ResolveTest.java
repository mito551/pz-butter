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
        Map<String, String> r = Overrides.resolve(props("renderFeatures=false\noverrides=+renderLastFast\ntreesInChunkTexture=true\n"));
        assert r.get("renderLastFast").equals("false");            // group off beats an override (Review Focus 4)
        assert r.get("treesInChunkTexture").equals("false");    // group off beats a visible trade-off
        assert r.get("driveTreeCutaway").equals("true");        // stockOn key: its stock value is true
        assert r.get("limiterSleep").equals("true");            // FRAME group still on: default
        r = Overrides.resolve(props("overrides=+renderLastFast bakeFrameBudget=4\n"));
        assert r.get("renderLastFast").equals("true") && r.get("bakeFrameBudget").equals("4");
        assert r.get("limiterSleep").equals("true");            // default
        r = Overrides.resolve(props("frameFeatures=false\n"));
        assert r.get("limiterSleep").equals("false") && r.get("gpuMaxFrames").equals("0");   // stock values, stock= honoured
        assert r.get("frameLog").equals("false") && r.get("enabled").equals("true");         // DIAG and TOP keys: no switch
        r = Overrides.resolve(props("bootFeatures=false\n"));
        assert r.get("fileThreads").equals("0") && r.get("fileInflight").equals("0") && r.get("textureBufferMb").equals("0");   // -1 means auto, 0 is stock
        r = Overrides.resolve(props("overrides=-limiterSleep\nlimiterSleep=true\n"));
        assert r.get("limiterSleep").equals("false");           // overrides beat a key's own line
        // through Settings: a loaded file reads the resolved values
        Settings.load(SelfTest.write("enabled=true\nrenderFeatures=false\nrenderLastFast=true\noverrides=bakeFrameBudget=7\n"));
        assert !Settings.flag("renderLastFast") && Settings.num("bakeFrameBudget") == 8;   // group off: stock / default
        Settings.load(SelfTest.write("enabled=true\noverrides=+renderLastFast bakeFrameBudget=7\n"));
        assert Settings.flag("renderLastFast") && Settings.num("bakeFrameBudget") == 7;
        // Review Focus 4 with a profile: a group switched off keeps its keys at stock whatever modProfile sets
        Settings.load(SelfTest.write("enabled=true\nmodProfile=performance\nmodsFeatures=false\nuiFeatures=false\n"));
        assert Settings.raw("modCompat").equals(Keys.BY_NAME.get("modCompat").stockValue()) : Settings.raw("modCompat");
        assert Settings.raw("uiRetainedMods").equals(Keys.BY_NAME.get("uiRetainedMods").stockValue()) : Settings.raw("uiRetainedMods");
        // a visible key written into overrides moves to its own line; a group switch there still switches the group
        Settings.load(SelfTest.write("enabled=true\noverrides=-renderFeatures -treesInChunkTexture\n"));
        assert !Settings.flag("renderFeatures") && !Settings.flag("renderLastFast") : "renderFeatures in overrides switches the group";
        Settings.load(SelfTest.write("enabled=true\n"));
        // early reads (Review Focus 3): resolving loads no game class
        assert noGameClassReferences(Overrides.class, Keys.class);
        System.out.println("[ResolveTest] ok");
    }
}
