package pzbutter;

import java.lang.classfile.ClassFile;

/** Plan 39 C9: the Project Reflections patch (was PZButter_ProjectReflections' ReflectRatesTest). */
final class PrTest {
    private PrTest() {}

    static void run() throws Exception {
        try {
            heldByDefault();
            ratesOnlyLower();
            targetsResolve();
        } finally { PrRates.refreshOn = PrRates.backOn = false; }
        System.out.println("[PrTest] ok");
    }

    /** Both items change the picture: they stay off until their by-eye check. */
    static void heldByDefault() {
        assert !PrRates.refreshOn && !PrRates.backOn;
        assert PrRates.refresh(1) == 1 && PrRates.back(4) == 4 : "off: the target's own answer";
    }

    static void ratesOnlyLower() {
        PrRates.refreshOn = true;
        PrRates.backOn = true;
        assert PrRates.refresh(1) == 2 : "all but the nearest reflection every second frame";
        assert PrRates.refresh(3) == 3 : "a longer interval of the target's own stays";
        assert PrRates.back(4) == 1 : "one cube face a frame";
        assert PrRates.back(1) == 1 && PrRates.back(0) == 0 : "never raised";
    }

    /** Both advised methods exist as static int() in the installed target (skipped without the jar). */
    static void targetsResolve() throws Exception {
        java.io.File jar = new java.io.File(System.getenv().getOrDefault("PR_JAR", System.getProperty("user.home")
            + "/.local/share/Steam/steamapps/workshop/content/108600/3835034413/mods/ProjectReflectionsV2/42/media/java/client/ProjectReflectionsV2.jar"));
        if (!jar.isFile()) { System.out.println("[PrTest] targetsResolve skipped: no " + jar); return; }
        try (var zip = new java.util.zip.ZipFile(jar)) {
            var cm = ClassFile.of().parse(zip.getInputStream(zip.getEntry("prv2/Settings.class")).readAllBytes());
            for (String name : new String[] {"refreshEvery", "backEvery"})
                assert cm.methods().stream().anyMatch(m -> m.methodName().equalsString(name) && m.methodType().equalsString("()I")) : name;
        }
    }
}
