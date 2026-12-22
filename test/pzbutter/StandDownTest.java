package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** modCompat=auto stands down across launches (C-444). */
final class StandDownTest {
    static void run() throws Exception {
        onlyAReplacedEditedMethodStandsDown();
        savedKeysRoundTrip();
        aUnitHoldingAnArmedRewriteWaits();
        System.out.println("[test] StandDownTest ok");
    }

    /** A class p.T with static int a() and b(). */
    private static byte[] cls(int a, int b) {
        return ClassFile.of().build(ClassDesc.of("p.T"), c -> {
            for (var m : new Object[][] {{"a", a}, {"b", b}})
                c.withMethodBody((String) m[0], MethodTypeDesc.of(ConstantDescs.CD_int), ClassFile.ACC_STATIC,
                    k -> k.loadConstant((int) m[1]).ireturn());
        });
    }

    private static void onlyAReplacedEditedMethodStandsDown() {
        var editsA = new Rewrites.R("windGate", "p/T", false, (in, loader) -> cls(9, 2), List.of("logoSkip"));
        var throwing = new Rewrites.R("windGate", "p/T", false, (in, loader) -> { throw new Rewrites.Mismatch("x"); }, List.of());
        var log = new ArrayList<String>();
        java.util.function.Function<List<ModCompat.Target>, Set<String>> on =
            theirs -> ModCompat.replacedRewrites(List.of(editsA), theirs, name -> cls(1, 2), log::add);
        assert on.apply(List.of(new ModCompat.Target("p.T", "a", true, "x.jar"))).equals(Set.of("windGate", "logoSkip"));
        assert log.size() == 1 && log.get(0).contains("x.jar") : log;
        assert on.apply(List.of(new ModCompat.Target("p.T", "b", true, "x.jar"))).isEmpty() : "a method we leave alone";
        assert on.apply(List.of(new ModCompat.Target("p.T", "a", false, "x.jar"))).isEmpty() : "observing composes";
        assert ModCompat.replacedRewrites(List.of(throwing), List.of(new ModCompat.Target("p.T", "b", true, "x.jar")), name -> cls(1, 2), log::add)
            .equals(Set.of("windGate")) : "cannot tell: stand down";
    }

    private static void aUnitHoldingAnArmedRewriteWaits() {
        boolean legacy = Settings.legacyLines;
        Settings.legacyLines = false;   // parts follow their unit, as in the game
        Settings.load(SelfTest.write("enabled=true\n"));
        var part = new Rewrites.R("zombieCullSortFast", "p/T", true, (in, loader) -> in, List.of());
        try {
            assert part.enabled() : "a part of the characters unit, on by default";
            var took = ModCompat.forceLate(Set.of("characters", "logs"), List.of(part));
            assert took.equals(Set.of("logs")) : took;
            assert part.enabled() && !Settings.forced("characters");
        } finally {
            Settings.legacyLines = legacy;
            Settings.load(SelfTest.write("enabled=true\n"));
        }
    }

    private static void savedKeysRoundTrip() throws Exception {
        Path f = Files.createTempDirectory("standdown").resolve("PZButter").resolve("stand-down.properties");
        assert ModCompat.readSaved(f).isEmpty() : "missing";
        ModCompat.writeSaved(f, Set.of("windGate", "logoSkip"));
        assert ModCompat.readSaved(f).equals(Set.of("windGate", "logoSkip"));
        Files.writeString(f, "not a key\nwindGate\n");
        assert ModCompat.readSaved(f).equals(Set.of("windGate")) : "unknown lines ignored";
        Files.write(f, new byte[] {(byte) 0xff, (byte) 0xfe, 0});
        assert ModCompat.readSaved(f).isEmpty() : "damaged";
        ModCompat.writeSaved(f, Set.of());
        assert !Files.exists(f) : "nothing left to stand down";
    }
}
