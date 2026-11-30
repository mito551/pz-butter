import java.lang.classfile.ClassFile;
import pr.perf.Rates;

public class ReflectRatesTest {
    public static void main(String[] args) throws Exception {
        heldByDefault();
        ratesOnlyLower();
        targetsResolve(args[0]);
        System.out.println("ReflectRatesTest ok");
    }

    /** Both items change the picture: they stay off until their by-eye check. */
    static void heldByDefault() {
        assert !Rates.refreshOn && !Rates.backOn;
        assert Rates.refresh(1) == 1 && Rates.back(4) == 4 : "off: the target's own answer";
    }

    static void ratesOnlyLower() {
        Rates.refreshOn = true;
        Rates.backOn = true;
        assert Rates.refresh(1) == 2 : "all but the nearest reflection every second frame";
        assert Rates.refresh(3) == 3 : "a longer interval of the target's own stays";
        assert Rates.back(4) == 1 : "one cube face a frame";
        assert Rates.back(1) == 1 && Rates.back(0) == 0 : "never raised";
    }

    /** Both advised methods exist as static int() in the installed target (skipped without the jar). */
    static void targetsResolve(String jar) throws Exception {
        if (!new java.io.File(jar).isFile()) { System.out.println("targetsResolve skipped: no " + jar); return; }
        try (var zip = new java.util.zip.ZipFile(jar)) {
            var cm = ClassFile.of().parse(zip.getInputStream(zip.getEntry("prv2/Settings.class")).readAllBytes());
            for (String name : new String[] {"refreshEvery", "backEvery"})
                assert cm.methods().stream().anyMatch(m -> m.methodName().equalsString(name) && m.methodType().equalsString("()I")) : name;
        }
    }
}
