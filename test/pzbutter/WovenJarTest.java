package pzbutter;

import java.lang.instrument.ClassFileTransformer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import me.zed_0xff.zombie_buddy.Patch;

/** devWovenJar trial (Plan 33 I3): the saved jar, its manifest, what is left out of it, and what runs for a class served from it. */
final class WovenJarTest {
    static void run() throws Exception {
        manifestRoundTripAndStaleness();
        trialKeysDoNotMakeItStale();
        whatIsDumped();
        patchClassesFilteredWhenServed();
        weaversRunOnTheOriginalAndAreDiscarded();
        hookCallsCounted();
        WovenJar.reset();
    }

    private static void manifestRoundTripAndStaleness() throws Exception {
        Path dir = Files.createTempDirectory("pzbwoven");
        Path input = Files.write(dir.resolve("in.jar"), new byte[] {1, 2, 3});
        Path jar = dir.resolve("woven.jar"), list = dir.resolve("woven.txt");
        try {
            WovenJar.write(jar, list, Map.of("zombie/A", new byte[] {9}, "zombie/b/C", new byte[] {8, 7}), List.of("x.PatchOne"), List.of(input), null, input);
            var m = WovenJar.read(list);
            check(m.classes().equals(Set.of("zombie/A", "zombie/b/C")) && m.patches().equals(Set.of("x.PatchOne")) && m.game().equals(input), "read back: " + m);
            check(WovenJar.stale(m) == null, "fresh");
            try (var z = new java.util.jar.JarFile(jar.toFile())) {
                check(z.getEntry("zombie/b/C.class") != null && z.getInputStream(z.getEntry("zombie/A.class")).readAllBytes()[0] == 9, "jar entries");
            }
            Files.write(input, new byte[] {1, 2, 4});
            check(WovenJar.stale(m) != null, "a changed input, same size, is stale");
            Files.delete(input);
            check(WovenJar.stale(m) != null, "a missing input is stale");
            check(WovenJar.servedBy("C:\\x\\woven.jar;C:\\x\\game.jar", ";") && WovenJar.servedBy("/a/woven.jar:/a/game.jar", ":") && !WovenJar.servedBy("/a/game.jar:/a/woven.jar", ":") && !WovenJar.servedBy("", ":"), "only a first entry serves");
        } finally {
            for (Path p : List.of(jar, list, input)) Files.deleteIfExists(p);
            Files.delete(dir);
        }
    }

    /** The settings decide which rewrites apply, so they count; the two trial keys differ between the saving and the serving launch. */
    private static void trialKeysDoNotMakeItStale() throws Exception {
        Path dir = Files.createTempDirectory("pzbwovens");
        Path settings = Files.writeString(dir.resolve("PZButter.properties"), "enabled=true\nmapObjectsFast=true\ndevWovenDump=true\n");
        Path jar = dir.resolve("woven.jar"), list = dir.resolve("woven.txt");
        try {
            WovenJar.write(jar, list, Map.of("zombie/A", new byte[] {9}), List.of(), List.of(), settings, dir.resolve("game.jar"));
            var m = WovenJar.read(list);
            Files.writeString(settings, "enabled=true\nmapObjectsFast=true\ndevWovenDump=false\ndevWovenUse=true\n");
            check(WovenJar.stale(m) == null, "only the trial keys changed: " + WovenJar.stale(m));
            Files.writeString(settings, "enabled=true\nmapObjectsFast=false\ndevWovenUse=true\n");
            check(WovenJar.stale(m) != null, "a key that decides a rewrite changed");
        } finally {
            for (Path p : List.of(jar, list, settings)) Files.deleteIfExists(p);
            Files.delete(dir);
        }
    }

    @Patch(className = "zombie.A", methodName = "m")
    private static final class AdviceOnA {}

    @Patch(className = "zombie.B", methodName = "m", isAdvice = false)
    private static final class ReplaceB {}

    @Patch(className = "zombie.B", methodName = "n")
    private static final class AdviceOnB {}

    /** A delegating patch needs state set up at load, which a jar cannot carry: its class stays out, with every patch on it. */
    private static void whatIsDumped() {
        var plan = WovenJar.plan(List.of(AdviceOnA.class, ReplaceB.class, AdviceOnB.class), Set.of("zombie/D", "zombie/B", "me/zed_0xff/zombie_buddy/Loader", "java/lang/String", "pzbutter/X"));
        check(plan.classes().equals(Set.of("zombie/A", "zombie/D")), "classes: " + plan.classes());
        check(plan.patches().equals(Set.of(AdviceOnA.class.getName())), "patches: " + plan.patches());
    }

    private static void patchClassesFilteredWhenServed() {
        List<Class<?>> all = List.of(AdviceOnA.class, ReplaceB.class, AdviceOnB.class);
        check(WovenJar.without(all, Set.of(AdviceOnA.class.getName())).equals(List.of(ReplaceB.class, AdviceOnB.class)), "only the saved patches are left out, in order");
        check(WovenJar.without(all, Set.of()).equals(all), "nothing saved");
    }

    private static void weaversRunOnTheOriginalAndAreDiscarded() throws Exception {
        var seen = new ArrayList<String>();
        ClassFileTransformer weaver = new ClassFileTransformer() {
            @Override public byte[] transform(Module m, ClassLoader l, String name, Class<?> r, ProtectionDomain pd, byte[] bytes) {
                seen.add(name + ":" + bytes[0]);
                return new byte[] {42};
            }
        };
        ClassFileTransformer wrapped = WovenJar.wrap(weaver);
        WovenJar.reset();
        check(wrapped.transform(null, null, "zombie/A", null, null, new byte[] {1})[0] == 42 && WovenJar.changed.isEmpty(), "off: as it is");
        WovenJar.mode = WovenJar.Mode.DUMP;
        wrapped.transform(null, null, "zombie/A", null, null, new byte[] {1});
        check(WovenJar.changed.equals(Set.of("zombie/A")), "dump: what a weaver changed is noted");
        WovenJar.mode = WovenJar.Mode.SERVE;
        WovenJar.served = Set.of("zombie/A");
        WovenJar.originals = name -> new byte[] {5};
        seen.clear();
        check(wrapped.transform(null, null, "zombie/A", null, null, new byte[] {42}) == null && seen.equals(List.of("zombie/A:5")), "served: the weaver sees the original and its output is dropped: " + seen);
        check(wrapped.transform(null, null, "zombie/Other", null, null, new byte[] {3})[0] == 42, "a class not in the jar is woven as ever");
        check(WovenJar.redone.get() == 1 && WovenJar.redoNs.get() > 0, "the repeated work is timed: " + WovenJar.redone + " " + WovenJar.redoNs);
        WovenJar.originals = name -> null;
        seen.clear();
        check(wrapped.transform(null, null, "zombie/A", null, null, new byte[] {42}) == null && seen.isEmpty(), "no original: left alone, never woven twice");
        WovenJar.reset();
    }

    private static void hookCallsCounted() {
        byte[] stock = FastTest.bytes(MapGate.OBJECTS + ".class");
        byte[] woven = MapGate.rewrite(stock, ClassLoader.getSystemClassLoader());
        MapGate.guard.on = false;
        check(WovenJar.hookCalls(stock, Set.of()) == 0 && WovenJar.hookCalls(woven, Set.of()) == 3, "three calls into pzbutter: " + WovenJar.hookCalls(woven, Set.of()));
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("WovenJarTest: " + what); }
}
