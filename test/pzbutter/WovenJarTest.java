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

/** wovenJar (Plan 33 I3): the saved jar and its list, what is left out of it, serving it, and the fallback to a normal start. */
final class WovenJarTest {
    static void run() throws Exception {
        pinsTheRealGameJar();
        WovenJar.verifyOthers = false;   // the tests feed fake bytes through wrap(); one case turns the check on
        manifestRoundTripAndStaleness();
        wovenJarCarriesLuaClasses();
        onlyTheCheckKeyDoesNotMakeItStale();
        onlyTheKeysItReadCount();
        modListAndRuntimeCount();
        freshJarIsServed();
        staleJarFallsBackToANormalStart();
        aStaleJarKeepsPzLuajitsClasses();
        anUpdateSendsBackTheUnwovenCopiesToo();
        ourClassWinsOverItsCopyForNewerJava();
        aModThatReadsAClassFileGetsTheOneThatRuns();
        anUpdatedModIsReadFromItsJar();
        keyOffOrBrokenListFallsBack();
        aLaunchThatDiedFallsBackAndIsNotSavedAgain();
        whenToSave();
        servedClassesAreNotRedefined();
        theLauncherEditTakesTheJar();
        onlyWhatArmsRunsAgain();
        aRealJvmServesAndFallsBack();
        theUnsignedSwitchRewritesTheLauncherAtOnce();
        whatIsDumped();
        patchClassesFilteredWhenServed();
        weaversRunOnTheOriginalAndAreDiscarded();
        hookCallsCounted();
        bothNamesAreWoven();
        manifestKeepsClassDeps();
        oldListReadsWithoutDeps();
        updatedModRecapturesOnlyItsClasses();
        mostlyStaleFallsBackWhole();
        rewriteTakesTheOtherNameAndServesNext();
        captureIsOneCall();
        unifiedJarMergesGameWovenAndSafeMods();
        pingPongLuaEntriesNeverOverwriteRunningJar();
        linkedCacheStamp();
        WovenJar.reset();
    }

    /** Plan lua-bake-cache task 6: Lua classes join the jar under `lua` list lines; the manifest still reads, serves only game classes, and stays fresh. */
    private static void wovenJarCarriesLuaClasses() throws Exception {
        Path dir = Files.createTempDirectory("pzbwoven-lua");
        Path input = Files.write(dir.resolve("in.jar"), new byte[] {1, 2, 3});
        Path jar = dir.resolve("woven.jar"), list = dir.resolve("woven.txt");
        WovenManifest.write(jar, list, Map.of("zombie/A", new byte[] {9}), List.of(), List.of(input), null, input, null);
        jar = WovenManifest.addLuaEntriesNext(jar, list, Map.of("pzbutter/LuaJitLaaaa", new byte[] {5}), null, false);
        list = dir.resolve("woven-2.txt");
        jar = WovenManifest.addLuaEntriesNext(jar, list, Map.of("pzbutter/LuaJitLbbbb", new byte[] {6}), null, false);
        list = dir.resolve("woven.txt");
        check(WovenManifest.luaClasses(list).equals(Set.of("pzbutter/LuaJitLaaaa", "pzbutter/LuaJitLbbbb")), "both Lua classes are named");
        var m = WovenManifest.read(list);
        check(m.classes().equals(Set.of("zombie/A")), "only the game class is served: " + m.classes());
        check(WovenManifest.stale(m) == null, "still fresh");
        jar = WovenManifest.addLuaEntriesNext(jar, list, Map.of("pzbutter/LuaJitLcccc", new byte[] {7}), null, true);
        list = dir.resolve("woven-2.txt");
        check(WovenManifest.luaClasses(list).equals(Set.of("pzbutter/LuaJitLcccc")), "dropOld: only the new compiler generation's class stays");
        try (var z = new java.util.jar.JarFile(jar.toFile())) {
            check(z.getEntry("pzbutter/LuaJitLaaaa.class") == null && z.getEntry("pzbutter/LuaJitLcccc.class") != null && z.getEntry("zombie/A.class") != null, "the game class stays, the old Lua classes are gone");
        }
        jar = WovenManifest.addLuaEntriesNext(jar, list, Map.of("pzbutter/LuaJitLaaaa", new byte[] {5}, "pzbutter/LuaJitLbbbb", new byte[] {6}), null, false);
        try (var z = new java.util.jar.JarFile(jar.toFile())) {
            check(z.getEntry("zombie/A.class") != null && z.getEntry("pzbutter/LuaJitLaaaa.class") != null && z.getEntry("pzbutter/LuaJitLbbbb.class") != null, "all three entries");
        }
    }

    /** C-294 (5): the save's capture retransforms every class in one JVM call (R-293: 596 calls, 31-61 s); a refused batch goes one by one. */
    private static void captureIsOneCall() throws Exception {
        for (boolean refuseBatch : new boolean[] {false, true}) {
            List<Integer> calls = new ArrayList<>();
            List<ClassFileTransformer> ts = new ArrayList<>();
            var fake = (java.lang.instrument.Instrumentation) java.lang.reflect.Proxy.newProxyInstance(WovenJarTest.class.getClassLoader(),
                new Class<?>[] {java.lang.instrument.Instrumentation.class}, (p, m, args) -> switch (m.getName()) {
                    case "isModifiableClass" -> true;
                    case "addTransformer" -> { ts.add((ClassFileTransformer) args[0]); yield null; }
                    case "removeTransformer" -> ts.remove(args[0]);
                    case "retransformClasses" -> {
                        Class<?>[] cs = (Class<?>[]) args[0];
                        calls.add(cs.length);
                        if (refuseBatch && cs.length > 1) throw new java.lang.instrument.UnmodifiableClassException("one of them");
                        for (Class<?> c : cs) for (var t : ts) t.transform(null, c.getClassLoader(), c.getName().replace('.', '/'), c, null, new byte[] {1});
                        yield null;
                    }
                    default -> null;
                });
            Map<String, byte[]> got = WovenJar.capture(fake, Set.of("pzbutter/WovenJarTest", "pzbutter/WovenJar", "pzbutter/Settings"));
            assert got.keySet().equals(Set.of("pzbutter/WovenJarTest", "pzbutter/WovenJar", "pzbutter/Settings")) : got.keySet();
            assert calls.equals(refuseBatch ? List.of(3, 1, 1, 1) : List.of(3)) : calls;
            assert ts.isEmpty() : "the capturing transformer is removed";
        }
    }

    // ---- C-292: per-class keys ----

    private static void bothNamesAreWoven() {
        check(WovenManifest.isWovenName("woven.jar") && WovenManifest.isWovenName("woven-2.jar") && !WovenManifest.isWovenName("woven-3.jar"), "names");
        check(WovenJar.servedBy("/z/woven-2.jar:/g/game.jar", ":"), "the second name is served too");
    }

    /** zombie/A patched from a.jar, zombie/B and zombie/C from b.jar; the game jar holds zombie/A (byte 5). */
    private static Path[] threeClasses(Tmp t) throws Exception {
        Path a = t.file("a.jar", "A1"), b = t.file("b.jar", "B1");
        WovenManifest.write(t.jar, t.list, Map.of("zombie/A", new byte[] {9}, "zombie/B", new byte[] {8}, "zombie/C", new byte[] {6}),
            Map.of("x.PA", "zombie/A", "x.PB", "zombie/B", "x.PC", "zombie/C"), List.of(t.game), null, t.game, null, Map.of(),
            Map.of("zombie/A", Set.of(a), "zombie/B", Set.of(b), "zombie/C", Set.of(b)), Set.of("r1|zombie/A", "r1|zombie/B"));
        return new Path[] {a, b};
    }

    private static void manifestKeepsClassDeps() throws Exception {
        try (var t = new Tmp()) {
            Path[] ab = threeClasses(t);
            var m = WovenManifest.read(t.list);
            check(m.deps().get("zombie/A").equals(Set.of(ab[0])) && m.deps().get("zombie/C").equals(Set.of(ab[1])), "deps: " + m.deps());
            check(m.targets().equals(Map.of("x.PA", "zombie/A", "x.PB", "zombie/B", "x.PC", "zombie/C")), "targets: " + m.targets());
            check(WovenManifest.stale(m) == null && WovenManifest.staleClasses(m).isEmpty(), "fresh");
            Files.writeString(ab[0], "A2");
            check(WovenManifest.stale(m) == null, "a mod jar is not a global input");
            check(WovenManifest.staleClasses(m).equals(Set.of("zombie/A")), "only what a.jar patches: " + WovenManifest.staleClasses(m));
            Files.delete(ab[1]);
            check(WovenManifest.staleClasses(m).equals(Set.of("zombie/A", "zombie/B", "zombie/C")), "an unreadable jar makes its classes stale");
        }
    }

    private static void oldListReadsWithoutDeps() throws Exception {
        try (var t = new Tmp()) {
            Path input = t.save();
            var m = WovenManifest.read(t.list);
            check(m.deps().isEmpty() && m.targets().isEmpty() && WovenManifest.staleClasses(m).isEmpty(), "an old list has no per-class keys");
            Files.writeString(input, "v2");
            check(WovenManifest.stale(m) != null, "its mod jars stay global inputs");
        }
    }

    private static void updatedModRecapturesOnlyItsClasses() throws Exception {
        try (var t = new Tmp()) {
            Path[] ab = threeClasses(t);
            Files.writeString(ab[0], "A2");
            t.start(true, true);
            check(WovenJar.mode == WovenJar.Mode.SERVE, "partial serving: " + WovenJar.mode);
            check(WovenJar.served.equals(Set.of("zombie/B", "zombie/C")), "served: " + WovenJar.served);
            check(WovenJar.recapture.equals(Set.of("zombie/A")), "recapture: " + WovenJar.recapture);
            check(WovenJar.savedPatches.equals(Set.of("x.PB", "x.PC")), "x.PA is woven again by ZombieBuddy: " + WovenJar.savedPatches);
            check(t.installed.size() == 1 && t.fallback("zombie/A")[0] == 5 && t.fallback("zombie/B") == null, "only the stale class gets the game's bytes");
            check(Files.exists(t.list), "the list stays: the jar is still in use");
            check(WovenJar.checked("zombie/B", () -> null) == null && !WovenJar.unverified, "served: no check");
            WovenJar.checked("zombie/A", () -> "bad");
            check(WovenJar.unverified, "a failed check on a class saved again stops the save");
        }
    }

    private static void mostlyStaleFallsBackWhole() throws Exception {
        try (var t = new Tmp()) {
            Path[] ab = threeClasses(t);
            Files.writeString(ab[1], "B2");
            t.start(true, true);
            check(WovenJar.mode == WovenJar.Mode.FALLBACK, "two of three stale: a normal start, as before: " + WovenJar.mode);
        }
    }

    private static void rewriteTakesTheOtherNameAndServesNext() throws Exception {
        try (var t = new Tmp()) {
            Path[] ab = threeClasses(t);
            Files.writeString(ab[0], "A2");
            t.start(true, true);
            Path next = WovenJar.writeNext(Map.of("zombie/A", new byte[] {7}), Map.of("zombie/A", Set.of(ab[0])), Map.of("x.PA", "zombie/A"));
            check(next.equals(t.dir.resolve("woven-2.jar")), "the other name: " + next);
            WovenJar.reachedFirstFrame();   // as atFirstFrame does right after the save
            try (var j = new java.util.jar.JarFile(next.toFile())) {
                check(j.getInputStream(j.getJarEntry("zombie/A.class")).read() == 7 && j.getInputStream(j.getJarEntry("zombie/B.class")).read() == 8
                    && j.getInputStream(j.getJarEntry("zombie/C.class")).read() == 6, "the recaptured class and the served ones");
            }
            check(!Files.exists(t.list) && Files.exists(t.jar), "the running pair loses its list, the jar stays while the JVM runs from it");
            check(next.equals(WovenManifest.usableJar(t.dir)), "the launcher takes the new one: " + WovenManifest.usableJar(t.dir));
            var m = WovenManifest.read(t.dir.resolve("woven-2.txt"));
            check(m.deps().get("zombie/A").equals(Set.of(ab[0])) && m.deps().get("zombie/B").equals(Set.of(ab[1])) && m.targets().size() == 3, "keys carried: " + m.deps());
            check(m.applied().equals(Set.of("r1|zombie/B")), "a served class keeps its applied rewrites, a class saved again takes this launch's: " + m.applied());
            WovenJar.reset();
            t.installed.clear();
            WovenJar.start(t.dir, next + ":" + t.game, ":", true, Set.of(), t.installed::add);
            check(WovenJar.mode == WovenJar.Mode.SERVE && WovenJar.served.size() == 3 && WovenJar.recapture.isEmpty(), "the next launch serves all: " + WovenJar.served);
            check(!Files.exists(t.jar), "and drops the old jar");
        }
    }

    private static void manifestRoundTripAndStaleness() throws Exception {
        Path dir = Files.createTempDirectory("pzbwoven");
        Path input = Files.write(dir.resolve("in.jar"), new byte[] {1, 2, 3});
        Path jar = dir.resolve("woven.jar"), list = dir.resolve("woven.txt");
        try {
            WovenManifest.write(jar, list, Map.of("zombie/A", new byte[] {9}, "zombie/b/C", new byte[] {8, 7}), List.of("x.PatchOne"), List.of(input), null, input, null);
            var m = WovenManifest.read(list);
            check(m.classes().equals(Set.of("zombie/A", "zombie/b/C")) && m.patches().equals(Set.of("x.PatchOne")) && m.game().equals(input), "read back: " + m);
            check(WovenManifest.stale(m) == null, "fresh");
            try (var z = new java.util.jar.JarFile(jar.toFile())) {
                check(z.getEntry("zombie/b/C.class") != null && z.getInputStream(z.getEntry("zombie/A.class")).readAllBytes()[0] == 9, "jar entries");
            }
            Files.write(input, new byte[] {1, 2, 4});
            check(WovenManifest.stale(m) != null, "a changed input, same size, is stale");
            Files.delete(input);
            check(WovenManifest.stale(m) != null, "a missing input is stale");
            check(WovenJar.servedBy("C:\\x\\woven.jar;C:\\x\\game.jar", ";") && WovenJar.servedBy("/a/woven.jar:/a/game.jar", ":") && !WovenJar.servedBy("/a/game.jar:/a/woven.jar", ":") && !WovenJar.servedBy("", ":"), "only a first entry serves");
        } finally {
            for (Path p : List.of(jar, list, input)) Files.deleteIfExists(p);
            Files.delete(dir);
        }
    }

    /** The settings decide which rewrites apply, so they count; the check key changes no class. */
    private static void onlyTheCheckKeyDoesNotMakeItStale() throws Exception {
        try (var t = new Tmp()) {
            Path settings = t.file("PZButter.properties", "enabled=true\nmapObjectsFast=true\ndevWovenCheck=true\n");
            WovenManifest.write(t.jar, t.list, Map.of("zombie/A", new byte[] {9}), List.of(), List.of(), settings, t.dir.resolve("game.jar"), null);
            var m = WovenManifest.read(t.list);
            Files.writeString(settings, "# a comment\nenabled=true\nmapObjectsFast=true\n");
            check(WovenManifest.stale(m) == null, "only the check key and a comment changed: " + WovenManifest.stale(m));
            Files.writeString(settings, "enabled=true\nmapObjectsFast=false\n");
            check(WovenManifest.stale(m) != null, "a key that decides a rewrite changed");
        }
    }

    /** C-280: a jar made with the keys it read is stale only when one of those answers differently; the rest of the file counts for nothing. */
    private static void onlyTheKeysItReadCount() throws Exception {
        try (var t = new Tmp()) {
            Path settings = t.file("PZButter.properties", "enabled=true\n");
            String now = Settings.effective("wovenJar");
            WovenManifest.write(t.jar, t.list, Map.of("zombie/A", new byte[] {9}), List.of(), List.of(), settings, t.dir.resolve("game.jar"), null, Map.of("wovenJar", now));
            var m = WovenManifest.read(t.list);
            check(m.keys().equals(Map.of("wovenJar", now)), "the keys round-trip through the list: " + m.keys());
            Files.writeString(settings, "enabled=true\nsomeOtherKey=1\n");
            check(WovenManifest.stale(m) == null, "the file changed, the keys did not: " + WovenManifest.stale(m));
            WovenManifest.write(t.jar, t.list, Map.of("zombie/A", new byte[] {9}), List.of(), List.of(), settings, t.dir.resolve("game.jar"), null, Map.of("wovenJar", "answered differently"));
            check(WovenManifest.stale(WovenManifest.read(t.list)) != null, "a key that answers differently makes it stale");
        }
    }

    /** A disabled mod leaves its jar unchanged, so the lists that load mods count; so does the JVM the bytes were made in. */
    private static void modListAndRuntimeCount() throws Exception {
        try (var t = new Tmp()) {
            Path zb = t.file("config.json", "{\"trusted\":1,\"preload_mods\":{\"B\":{\"jarPath\":\"b.jar\"},\"A\":{\"jarPath\":\"a.jar\"}}}");
            WovenManifest.write(t.jar, t.list, Map.of("zombie/A", new byte[] {9}), List.of(), List.of(), null, t.dir.resolve("game.jar"), zb);
            var m = WovenManifest.read(t.list);
            Files.writeString(zb, "{\"trusted\":2,\"preload_mods\":{\"A\":{\"jarPath\":\"a.jar\"},\"B\":{\"jarPath\":\"b.jar\"}}}");
            check(WovenManifest.stale(m) == null, "order and other settings of ZombieBuddy: " + WovenManifest.stale(m));
            Files.writeString(zb, "{\"preload_mods\":{\"A\":{\"jarPath\":\"a.jar\"}}}");
            check(WovenManifest.stale(m) != null, "a preload mod left");
            var other = new WovenManifest.Manifest(m.classes(), m.patches(), m.inputs(), m.settings(), m.game(), Map.of(), "another JVM");
            check(WovenManifest.stale(other) != null, "another JVM");
        }
    }

    /** A saved jar of zombie/A (woven byte 9) over a game jar whose zombie/A is byte 5. */
    private static final class Tmp implements AutoCloseable {
        final Path dir, jar, list, game;
        final List<ClassFileTransformer> installed = new ArrayList<>();
        Tmp() throws Exception {
            dir = Files.createTempDirectory("pzbwoven");
            jar = dir.resolve("woven.jar");
            list = dir.resolve("woven.txt");
            game = dir.resolve("game.jar");
            try (var out = new java.util.jar.JarOutputStream(Files.newOutputStream(game))) {
                out.putNextEntry(new java.util.jar.JarEntry("zombie/A.class"));
                out.write(5);
            }
        }
        Path file(String name, String text) throws Exception { return Files.writeString(dir.resolve(name), text); }
        Path save() throws Exception {
            Path input = file("mod.jar", "v1");
            WovenManifest.write(jar, list, Map.of("zombie/A", new byte[] {9}), List.of("x.PatchOne"), List.of(input, game), null, game, null);
            return input;
        }
        void start(boolean served, boolean asked) {
            WovenJar.reset();
            installed.clear();
            WovenJar.start(dir, (served ? jar + ":" : "") + game, ":", asked, Set.of("zombie/Early"), installed::add);
        }
        byte[] fallback(String name) throws Exception {
            return installed.isEmpty() ? null : installed.get(0).transform(null, ClassLoader.getSystemClassLoader(), name, null, null, new byte[] {9});
        }
        @Override public void close() throws Exception {
            WovenJar.reset();
            try (var all = Files.walk(dir)) { for (Path p : all.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(p); }
        }
    }

    /** A linked start cache has the saved classes loaded before premain: the stamp is what makes the JVM refuse it in time. */
    private static void linkedCacheStamp() throws Exception {
        try (var t = new Tmp()) {
            var classes = new java.util.HashMap<String, byte[]>();
            for (int i = 0; i < 101; i++) classes.put("zombie/C" + i, new byte[] {9});
            Path input = t.file("mod.jar", "v1");
            WovenManifest.write(t.jar, t.list, classes, List.of(), List.of(input, t.game), null, t.game, null);
            var m = WovenManifest.read(t.list);

            String cp = JvmFlags.watched(t.jar + java.io.File.pathSeparator + t.game.getFileName(), m, Path.of("x", WovenJar.STAMP));
            var entries = WovenManifest.parseClasspath(cp, java.io.File.pathSeparator);
            check(entries.contains(input.toString()) && entries.getLast().endsWith(WovenJar.STAMP), "the mod jar and the stamp are watched: " + cp);
            check(!entries.contains(t.game.toString()), "the game jar is there once: " + cp);

            t.start(true, true);
            WovenJar.putStamp();
            Path stamp = WovenJar.stamp();
            check(Files.exists(stamp) && Files.getLastModifiedTime(stamp).toMillis() == 946_684_800_000L, "put back with the same time every start");
            WovenJar.dropStampIfStale();
            check(Files.exists(stamp), "nothing changed: it stays");
            WovenJar.reachedFirstFrame();
            t.start(true, true);
            check(!Files.exists(stamp), "gone until the first frame");
            WovenJar.reachedFirstFrame();

            Files.writeString(input, "v2");
            WovenJar.putStamp();
            WovenJar.dropStampIfStale();
            check(!Files.exists(stamp), "a changed input at exit takes it away");
            WovenJar.reset();
            t.installed.clear();
            WovenJar.start(t.dir, t.jar + ":" + t.game, ":", true, classes.keySet(), t.installed::add);
            check(WovenJar.mode == WovenJar.Mode.SERVE && t.installed.isEmpty(), "already loaded by the cache: served, no fallback: " + WovenJar.mode);
        }
    }

    private static void freshJarIsServed() throws Exception {
        try (var t = new Tmp()) {
            t.save();
            t.start(true, true);
            check(WovenJar.mode == WovenJar.Mode.SERVE && WovenJar.served.equals(Set.of("zombie/A")), "serving: " + WovenJar.mode);
            check(t.installed.isEmpty(), "no fallback hook");
            check(WovenJar.originals.apply("zombie/A")[0] == 5, "originals are the game's");
            check(Files.exists(t.dir.resolve("serving")), "guard set until the first frame");
            WovenJar.reachedFirstFrame();
            check(!Files.exists(t.dir.resolve("serving")), "guard cleared");
        }
    }

    private static void pinsTheRealGameJar() throws Exception {
        var d = Files.createTempDirectory("pzbpin");
        var installed = Files.writeString(d.resolve("projectzomboid.jar"), "g").toFile();
        Files.createDirectories(d.resolve("woven"));
        var woven = Files.writeString(d.resolve("woven/woven.jar"), "w").toFile();
        check(VpPatches.pinJar(woven, installed) == installed, "served from woven.jar: pin the installed game");
        var woven2 = Files.writeString(d.resolve("woven/woven-2.jar"), "w").toFile();
        check(VpPatches.pinJar(woven2, installed) == installed, "the second name too (C-292)");
        check(VpPatches.pinJar(installed, woven) == installed, "a stock launch is left alone");
        installed.setLastModified(woven.lastModified() + 60_000);
        check(VpPatches.pinJar(woven, installed) == woven, "a game updated after the save still fails the pin");
    }

    /** After a mod update the saved copy of its class must not run: the fallback reads the mod's current jar. */
    private static void anUpdatedModIsReadFromItsJar() throws Exception {
        try (var t = new Tmp()) {
            Path mod = t.dir.resolve("viewpoint.jar");
            jarOf(mod, "viewpoint/X", new byte[] {1});
            WovenManifest.write(t.jar, t.list, Map.of("viewpoint/X", new byte[] {9}), List.of(), List.of(mod, t.game), null, t.game, null);
            jarOf(mod, "viewpoint/X", new byte[] {2, 2});
            t.start(true, true);
            check(WovenJar.mode == WovenJar.Mode.FALLBACK, "an updated mod jar makes it stale: " + WovenJar.mode);
            check(t.fallback("viewpoint/X")[0] == 2, "the mod class comes from the updated jar");
        }
    }

    private static void staleJarFallsBackToANormalStart() throws Exception {
        try (var t = new Tmp()) {
            Path input = t.save();
            Files.writeString(input, "v2");
            t.start(true, true);
            check(WovenJar.mode == WovenJar.Mode.FALLBACK && WovenJar.served.isEmpty(), "fallback: " + WovenJar.mode);
            check(!Files.exists(t.list) && Files.exists(t.jar), "never used again, but kept while the JVM runs from it");
            check(t.installed.size() == 1 && t.fallback("zombie/A")[0] == 5, "a class from the jar gets the game's bytes again");
            check(t.fallback("zombie/NotSaved") == null, "other classes are left alone");
            check(t.installed.get(0).transform(null, ClassLoader.getSystemClassLoader(), "zombie/A", Object.class, null, new byte[] {5}) == null, "a retransform already starts from them");
            t.start(false, false);
            check(!Files.exists(t.jar), "the next launch, off the class path, deletes it");
                    }
    }

    /** The one-file jar also holds plain copies of the game's and the merged mods' classes: after an update they are old, and no list names them. */
    private static void anUpdateSendsBackTheUnwovenCopiesToo() throws Exception {
        for (String updated : new String[] {"game", "mod", "nothing"}) try (var t = new Tmp()) {
            Path mod = t.dir.resolve("some-mod.jar");
            jarOf(t.game, "zombie/Plain", new byte[] {5});
            jarOf(mod, "mod/Plain", new byte[] {6});
            var res = WovenUnified.build(t.jar, t.game, Map.of("zombie/A", new byte[] {9}), List.of(mod));
            WovenManifest.write(t.jar, t.list, Map.of("zombie/A", new byte[] {9}), Map.of(), List.of(t.game), null, t.game, null, Map.of(), Map.of(), Set.of(),
                true, res.mergedModJars(), false);
            if (updated.equals("game")) jarOf(t.game, "zombie/Plain", new byte[] {7, 7});
            if (updated.equals("mod")) jarOf(mod, "mod/Plain", new byte[] {8, 8});
            t.start(true, !updated.equals("nothing"));
            check(WovenJar.mode == WovenJar.Mode.FALLBACK, updated + " updated: " + WovenJar.mode);
            byte[] game = t.fallback("zombie/Plain"), merged = t.fallback("mod/Plain");
            if (updated.equals("nothing")) check(game == null && merged == null, "key off, no update: the plain copies are still right");
            else check(game != null && game[0] == (updated.equals("game") ? 7 : 5) && merged != null && merged[0] == (updated.equals("mod") ? 8 : 6),
                updated + " updated: " + java.util.Arrays.toString(game) + ", " + java.util.Arrays.toString(merged));
        }
    }

    /** The game's jar holds LWJGL's MemoryUtil twice, for old Java and for Java 25: ours takes the place of both, and a hand-back gives the one the game runs. */
    private static void ourClassWinsOverItsCopyForNewerJava() throws Exception {
        try (var t = new Tmp()) {
            var mf = new java.util.jar.Manifest();
            mf.getMainAttributes().putValue("Manifest-Version", "1.0");
            mf.getMainAttributes().putValue("Multi-Release", "true");
            try (var out = new java.util.jar.JarOutputStream(Files.newOutputStream(t.game), mf)) {
                byte b = 1;
                for (String n : new String[] {"zombie/A", "META-INF/versions/9/zombie/A", "zombie/Plain", "META-INF/versions/9/zombie/Plain"}) {
                    out.putNextEntry(new java.util.jar.JarEntry(n + ".class"));
                    out.write(new byte[] {b++});
                }
            }
            var woven = Map.of("zombie/A", new byte[] {9});
            var res = WovenUnified.build(t.jar, t.game, woven, List.of());
            check(loaded(t.jar, "zombie/A") == 9, "the class loader takes ours: " + loaded(t.jar, "zombie/A"));
            check(loaded(t.jar, "zombie/Plain") == 4, "an unwoven class keeps its copy for newer Java: " + loaded(t.jar, "zombie/Plain"));
            Path next = t.jar.resolveSibling("woven-2.jar");
            WovenUnified.copyWithAdditions(t.jar, next, Map.of("zombie/Plain.class", new byte[] {8}), null);
            check(loaded(next, "zombie/Plain") == 8 && loaded(next, "zombie/A") == 9, "a class saved later wins, too: " + loaded(next, "zombie/Plain"));
            Files.delete(next);
            var url = WovenResources.redirect("zombie/A.class", java.net.URI.create("jar:" + t.jar.toUri() + "!/zombie/A.class").toURL(), List.of(t.game), new java.util.concurrent.ConcurrentHashMap<>());
            try (var in = url.openStream()) { check(in.read() == 2, "read as a resource it is the copy the game runs: " + url); }
            WovenManifest.write(t.jar, t.list, woven, Map.of(), List.of(t.game), null, t.game, null, Map.of(), Map.of(), Set.of(), true, res.mergedModJars(), false);
            t.start(true, false);
            check(WovenJar.mode == WovenJar.Mode.FALLBACK, "key off: " + WovenJar.mode);
            check(t.fallback("zombie/A")[0] == 2, "handed back is the copy the game runs: " + t.fallback("zombie/A")[0]);
        }
    }

    /** Only the saved jar is on the class path. A mod that redefines a class with the bytes it reads must get the unwoven ones exactly when the patches still come. */
    private static void aModThatReadsAClassFileGetsTheOneThatRuns() throws Exception {
        for (boolean asked : new boolean[] {true, false}) try (var t = new Tmp()) {
            jarOf(t.game, "zombie/A", new byte[] {1});
            var woven = Map.of("zombie/A", new byte[] {9});
            var res = WovenUnified.build(t.jar, t.game, woven, List.of());
            WovenManifest.write(t.jar, t.list, woven, Map.of(), List.of(t.game), null, t.game, null, Map.of(), Map.of(), Set.of(), true, res.mergedModJars(), false);
            WovenJar.reset();
            WovenJar.start(t.dir, t.jar.toString(), ":", asked, Set.of(), t.installed::add);
            check(WovenJar.mode == (asked ? WovenJar.Mode.SERVE : WovenJar.Mode.FALLBACK), "mode: " + WovenJar.mode);
            var url = WovenResources.redirect("zombie/A.class", java.net.URI.create("jar:" + t.jar.toUri() + "!/zombie/A.class").toURL(), List.of(), new java.util.concurrent.ConcurrentHashMap<>());
            try (var in = url.openStream()) { check(in.read() == (asked ? 9 : 1), "asked " + asked + ", read: " + url); }
        }
    }

    /** The first byte of a class as the JVM's class loader would read it. */
    private static int loaded(Path jar, String name) throws Exception {
        try (var j = new java.util.jar.JarFile(jar.toFile(), false, java.util.zip.ZipFile.OPEN_READ, Runtime.version()); var in = j.getInputStream(j.getJarEntry(name + ".class"))) { return in.read(); }
    }

    /** pz-luajit serves from the jar and swaps nothing: its verifier halts the game when one of its classes is the game's again. */
    private static void aStaleJarKeepsPzLuajitsClasses() throws Exception {
        String lua = "se/krka/kahlua/vm/KahluaThread", was = System.getProperty("pzluajit.mode");
        try {
            for (String mode : new String[] {"baked", "stock"}) for (String why : new String[] {"stale", "key off", "no list"}) try (var t = new Tmp()) {
                System.setProperty("pzluajit.mode", mode);
                jarOf(t.game, lua, new byte[] {5});
                WovenManifest.write(t.jar, t.list, Map.of(lua, new byte[] {9}, "zombie/A", new byte[] {9}), List.of(), List.of(t.game), null, t.game, null);
                if (why.equals("stale")) jarOf(t.game, lua, new byte[] {5, 5});
                if (why.equals("no list")) Files.delete(t.list);
                t.start(true, !why.equals("key off"));
                check(WovenJar.mode == WovenJar.Mode.FALLBACK, why + ": " + WovenJar.mode);
                byte[] back = t.fallback(lua);
                check(mode.equals("baked") ? back == null : back != null && back[0] == 5, why + ", pz-luajit " + mode + ": " + java.util.Arrays.toString(back));
            }
        } finally { if (was == null) System.clearProperty("pzluajit.mode"); else System.setProperty("pzluajit.mode", was); }
    }

    private static void keyOffOrBrokenListFallsBack() throws Exception {
        try (var t = new Tmp()) {
            t.save();
            t.start(true, false);
            check(WovenJar.mode == WovenJar.Mode.FALLBACK && t.fallback("zombie/A")[0] == 5, "key off with the jar on the class path");
        }
        try (var t = new Tmp()) {
            t.save();
            Files.delete(t.list);
            t.start(true, true);
            check(WovenJar.mode == WovenJar.Mode.FALLBACK && t.fallback("zombie/A")[0] == 5, "no list: the jar's own entries say what to replace");
        }
        try (var t = new Tmp()) {   // the game's jar is on no class path here, and the first of the two starts closed before the launcher file was written again
            t.save();
            for (int start = 1; start <= 2; start++) {
                WovenJar.reset();
                t.installed.clear();
                WovenJar.start(t.dir, t.jar.toString(), ":", false, Set.of(), t.installed::add);
                byte[] back = t.fallback("zombie/A");
                check(WovenJar.mode == WovenJar.Mode.FALLBACK && back != null && back[0] == 5, "start " + start + " with the key off: the game's bytes, not the patched ones again");
            }
            t.start(false, false);
            try (var left = Files.list(t.dir)) { check(left.noneMatch(f -> f.getFileName().toString().startsWith("woven")), "off the class path everything of it goes"); }
        }
        try (var t = new Tmp()) {   // the launcher still names a jar that is gone: the JVM skipped it
            t.start(true, true);
            check(WovenJar.mode != WovenJar.Mode.SERVE && WovenJar.mode != WovenJar.Mode.FALLBACK && t.installed.isEmpty(), "missing jar: " + WovenJar.mode);
        }
    }

    private static void aLaunchThatDiedFallsBackAndIsNotSavedAgain() throws Exception {
        try (var t = new Tmp()) {
            Path input = t.save();
            t.start(true, true);   // serves, then dies: no reachedFirstFrame
            t.start(true, true);
            check(WovenJar.mode == WovenJar.Mode.FALLBACK && t.fallback("zombie/A")[0] == 5, "second launch: " + WovenJar.mode);
            t.start(false, true);
            check(WovenJar.mode == WovenJar.Mode.OFF, "same inputs: not saved again, " + WovenJar.mode);
            Files.writeString(input, "v2");
            t.start(false, true);
            check(WovenJar.mode == WovenJar.Mode.DUMP, "an input changed: try again, " + WovenJar.mode);
        }
    }

    private static void whenToSave() throws Exception {
        try (var t = new Tmp()) {
            t.start(false, true);
            check(WovenJar.mode == WovenJar.Mode.DUMP, "no jar yet");
            t.start(false, false);
            check(WovenJar.mode == WovenJar.Mode.OFF, "not asked");
            Path input = t.save();
            t.start(false, true);
            check(WovenJar.mode == WovenJar.Mode.OFF && Files.exists(t.jar), "a good jar waiting for the launcher is kept");
            check(t.jar.equals(WovenManifest.usableJar(t.dir)), "and offered to the launcher edit");
            Files.writeString(input, "v2");
            check(WovenManifest.usableJar(t.dir) == null, "a stale one is not offered");
            t.start(false, true);
            check(WovenJar.mode == WovenJar.Mode.DUMP && !Files.exists(t.jar) && !Files.exists(t.list), "stale: deleted, saved anew");
        }
    }

    /** A redefined class never enters the AOT cache, so PZ Butter must not retransform what it serves. */
    private static void servedClassesAreNotRedefined() throws Exception {
        try (var t = new Tmp()) {
            t.save();
            t.start(true, true);
            check(WovenJar.keep("zombie/A") && !WovenJar.keep("zombie/B"), "served classes are kept");
            WovenJar.rewovenBy(List.of(AdviceOnA.class));
            check(!WovenJar.keep("zombie/A"), "a patch that is not in the jar still has to be woven");
        }
        WovenJar.reset();
        check(!WovenJar.keep("zombie/A"), "off: nothing is kept");
        var plan = WovenJar.plan(List.of(AdviceOnA.class), Set.of("zombie/Early", "zombie/D"), Set.of("zombie/Early", "zombie/A"));
        check(plan.classes().equals(Set.of("zombie/D")) && plan.patches().isEmpty(), "loaded before the preload: never saved, " + plan);
    }

    private static void theLauncherEditTakesTheJar() throws Exception {
        try (var t = new Tmp()) {   // Tmp's folder stands for Zomboid/pzbutter/woven, aot is its sibling
            check(JvmFlags.wovenFor(true, t.dir.resolve("aot")) == null, "no jar");
            t.save();
            Path nested = Files.createDirectories(t.dir.resolve("woven"));
            Files.copy(t.jar, nested.resolve("woven.jar"));
            Files.copy(t.list, nested.resolve("woven.txt"));
            check(nested.resolve("woven.jar").equals(JvmFlags.wovenFor(true, t.dir.resolve("aot"))), "a good jar");
            check(JvmFlags.wovenFor(false, t.dir.resolve("aot")) == null, "key off");

            // C-520: wovenJar with aotCache but without aotUnsigned: the jar was left out and saved again at every start
            Path game = Files.createDirectories(t.dir.resolve("g")).resolve("projectzomboid.jar");
            try (var out = new java.util.jar.JarOutputStream(Files.newOutputStream(game), new java.util.jar.Manifest())) {
                out.putNextEntry(new java.util.jar.JarEntry("META-INF/GAME.SF"));
                out.putNextEntry(new java.util.jar.JarEntry("zombie/A.class"));
                out.write(5);
            }
            Path unsigned = t.dir.resolve("aot").resolve("game-unsigned.jar");
            for (String keys : List.of("aotCache=true\nwovenJar=true", "aotCache=true\nwovenJar=true\naotUnsigned=true", "aotCache=false\nwovenJar=true")) {
                String cp = launcherClassPath(keys, t.dir.resolve("aot"), game);
                List<String> entries = List.of(cp.split(java.io.File.pathSeparator));
                check(entries.get(0).equals(nested.resolve("woven.jar").toString()), "the saved jar comes first with " + keys.replace('\n', ' ') + ": " + cp);
                check(entries.contains(unsigned.toString()) && entries.indexOf("projectzomboid.jar") != 1, "its classes sit beside the unsigned copy: " + cp);
            }
            check(!launcherClassPath("aotCache=true", t.dir.resolve("aot"), game).contains("unsigned"), "aotCache alone stays on the game's own jar");
            // C-521: wherever the launcher names the saved jar, the guard runs with it, with and without the start cache
            Path own = t.dir.resolve("mods/PZButter/42/media/java/common/PZButter.jar");
            Files.createDirectories(own.getParent());
            Files.writeString(own, "x");
            for (String keys : List.of("aotCache=true\nwovenJar=true", "aotCache=false\nwovenJar=true", "aotCache=true")) {
                Settings.load(SelfTest.writeRaw("enabled=true\njvmJson=true\n" + keys + "\n"));
                boolean guarded = JvmFlags.all("{\"classpath\": [\".\", \"projectzomboid.jar\"], \"vmArgs\": []}", true, new JvmFlags.AotPaths(t.dir.resolve("aot"), game, own))
                    .stream().anyMatch(e -> e.add().stream().anyMatch(a -> a.startsWith("-javaagent:pzbutter-guard.jar=")));
                check(guarded == keys.contains("wovenJar"), "the guard comes with the saved jar and only with it: " + keys.replace('\n', ' '));
            }
            check(Files.isRegularFile(game.resolveSibling("pzbutter-guard.jar")), "the guard sits in the game folder");
            Settings.load(SelfTest.writeRaw("enabled=true\njvmJson=true\naotCache=true\nwovenJar=true\n"));
            var linked = JvmFlags.all("{\"classpath\": [\".\", \"projectzomboid.jar\"], \"vmArgs\": []}", true, new JvmFlags.AotPaths(t.dir.resolve("aot"), game));
            check(linked.stream().noneMatch(e -> e.add().contains("-XX:-AOTClassLinking")), "the saved jar's cache is linked");
        } finally { Settings.load(SelfTest.writeRaw("enabled=true\n")); }
    }

    private static String launcherClassPath(String keys, Path aot, Path game) throws Exception {
        Settings.load(SelfTest.writeRaw("enabled=true\njvmJson=true\n" + keys + "\n"));
        String key = "-Djava.class.path=";
        for (var e : JvmFlags.all("{\"classpath\": [\".\", \"projectzomboid.jar\"], \"vmArgs\": []}", true, new JvmFlags.AotPaths(aot, game)))
            for (String a : e.add()) if (a.startsWith(key)) return a.substring(key.length());
        return "";
    }

    /** In child JVMs: woven.jar first on the class path, then the same with a changed input and the cache that holds the woven class. */
    private static void aRealJvmServesAndFallsBack() throws Exception {
        try (var t = new Tmp()) {
            jarOf(t.game, "wv/W", said("game"));
            Path input = t.file("mod.jar", "v1");
            WovenManifest.write(t.jar, t.list, Map.of("wv/W", said("woven")), List.of(), List.of(input, t.game), null, t.game, null);
            var manifest = new java.util.jar.Manifest();
            manifest.getMainAttributes().put(java.util.jar.Attributes.Name.MANIFEST_VERSION, "1.0");
            manifest.getMainAttributes().putValue("Multi-Release", "true");   // as the game's jar, whose manifest the saved one takes over
            try (var out = new java.util.jar.JarOutputStream(Files.newOutputStream(t.jar), manifest)) {
                out.putNextEntry(new java.util.jar.JarEntry("wv/W.class"));
                out.write(said("woven"));
            }
            manifest.getMainAttributes().remove(new java.util.jar.Attributes.Name("Multi-Release"));
            manifest.getMainAttributes().putValue("Premain-Class", Agent.class.getName());
            manifest.getMainAttributes().putValue("Can-Retransform-Classes", "true");
            manifest.getMainAttributes().putValue("Can-Redefine-Classes", "true");
            Path agent = t.dir.resolve("agent.jar"), cache = t.dir.resolve("c.aot"), log = t.dir.resolve("load.log");
            new java.util.jar.JarOutputStream(Files.newOutputStream(agent), manifest).close();

            String served = child(t, agent, "-XX:-AOTClassLinking", "-XX:AOTCacheOutput=" + cache);
            check(served.contains("who=woven") && Files.isRegularFile(cache), "served, and recorded: " + served);
            // the recording launch leaves BuiltinClassLoader alone (a redefined JDK class cannot be archived): a class file read as a resource is the woven one there
            check(served.contains("res=woven"), "the recording launch does not redirect resources: " + served);
            String cached = child(t, agent, "-XX:AOTCache=" + cache, "-Xlog:class+load:file=" + log);
            check(cached.contains("who=woven"), "served from the cache: " + cached);
            check(cached.contains("res=game") && cached.contains("all=game"), "a class file read as a resource, by getResource and getResources, is the game's: " + cached);
            check(Files.readString(log).contains("wv.W source: shared objects file"), "the cache holds the served class");

            // C-522: of a cached class from a multi-release jar the JVM gives the hooks what the class loader's getResourceAsByteArray answers
            String hooked = child(t, agent, "-XX:AOTCache=" + cache, "-Dtouch=true");
            check(hooked.contains("given=woven") && hooked.contains("who=woven") && hooked.contains("res=game"), "a hook on a cached class gets the saved bytes: " + hooked);

            Files.writeString(input, "v2");   // the jar itself is unchanged, so the JVM still accepts the cache
            String stale = child(t, agent, "-XX:AOTCache=" + cache, "-Dagain=true");
            check(stale.contains("who=game") && !stale.contains("who=woven"), "out of date: the game's class, also after a retransform: " + stale);
            check(!Files.exists(t.list) && Files.exists(t.jar), "marked unusable");
            String after = child(t, agent, "-XX:AOTCache=" + cache);
            check(after.contains("who=game"), "the launcher still names the unusable jar: " + after);
            // C-348: a class loaded before the hook keeps the saved copy until the first frame hands it back
            String missed = child(t, agent, "-Dmissed=true");
            check(missed.contains("who=woven") && missed.contains("after=game"), "a missed class gets the game's bytes back: " + missed);
            Files.delete(t.jar);   // what the player is told to do before removing PZ Butter
            String gone = child(t, agent, "-XX:AOTCache=" + cache);
            check(gone.contains("who=game"), "the launcher names a jar that is gone: " + gone);
        }
    }

    private static byte[] said(String what) {
        return java.lang.classfile.ClassFile.of().build(java.lang.constant.ClassDesc.of("wv.W"), c -> c.withFlags(java.lang.classfile.ClassFile.ACC_PUBLIC)
            .withMethodBody("who", java.lang.constant.MethodTypeDesc.of(java.lang.constant.ConstantDescs.CD_String),
                java.lang.classfile.ClassFile.ACC_PUBLIC | java.lang.classfile.ClassFile.ACC_STATIC, code -> code.ldc(what).areturn()));
    }

    private static void jarOf(Path jar, String name, byte[] bytes) throws Exception {
        try (var out = new java.util.jar.JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new java.util.jar.JarEntry(name + ".class"));
            out.write(bytes);
        }
    }

    private static String child(Tmp t, Path agent, String... flags) throws Exception {
        String sep = java.io.File.pathSeparator;
        var cmd = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-Duser.home=" + System.getProperty("user.home")));
        cmd.addAll(List.of(flags));
        // the cache needs jars only, so this run's class folders go in as one
        cmd.addAll(List.of("-javaagent:" + agent + "=" + t.dir, "-cp", t.jar + sep + t.game + sep + testClasspath(t.dir), Child.class.getName()));
        var p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        check(p.waitFor() == 0, "child failed: " + out);
        return out;
    }

    public static final class Agent {
        static java.lang.instrument.Instrumentation inst;
        public static void premain(String dir, java.lang.instrument.Instrumentation i) {
            inst = i;
            if (Boolean.getBoolean("missed")) try { Class.forName("wv.W", false, ClassLoader.getSystemClassLoader()); } catch (ClassNotFoundException x) { throw new AssertionError(x); }
            WovenJar.start(Path.of(dir), System.getProperty("java.class.path"), java.io.File.pathSeparator, true, Set.of(), t -> i.addTransformer(t, false));
            WovenResources.install(i, System.getProperty("java.class.path"), java.io.File.pathSeparator);
            if (Boolean.getBoolean("touch")) i.addTransformer(new java.lang.instrument.ClassFileTransformer() {
                @Override public byte[] transform(ClassLoader l, String name, Class<?> redefining, java.security.ProtectionDomain pd, byte[] bytes) {
                    if (!"wv/W".equals(name)) return null;
                    System.out.println("given=" + (new String(bytes, java.nio.charset.StandardCharsets.ISO_8859_1).contains("game") ? "game" : "woven"));
                    var cf = java.lang.classfile.ClassFile.of();
                    return cf.transformClass(cf.parse(bytes), java.lang.classfile.ClassTransform.endHandler(c -> c.withField("touched", java.lang.constant.ConstantDescs.CD_int, java.lang.classfile.ClassFile.ACC_STATIC)));
                }
            }, true);
        }
    }

    public static final class Child {
        public static void main(String[] args) throws Exception {
            Class<?> w = Class.forName("wv.W");
            System.out.println("who=" + w.getMethod("who").invoke(null));
            if (Boolean.getBoolean("missed")) { WovenJar.handBackMissed(Agent.inst); System.out.println("after=" + w.getMethod("who").invoke(null)); }
            // the game casts every system property to String as it lists them: one other value kills the launch
            for (var p : System.getProperties().entrySet()) { String k = (String) p.getKey(), v = (String) p.getValue(); }
            try (var in = Child.class.getClassLoader().getResourceAsStream("wv/W.class")) {   // a mod that reads a class file as a resource
                System.out.println("res=" + (in == null ? "none" : new String(in.readAllBytes(), java.nio.charset.StandardCharsets.ISO_8859_1).contains("game") ? "game" : "woven"));
            }
            var all = Child.class.getClassLoader().getResources("wv/W.class");   // getResources lists every jar's entry
            int n = 0; boolean game = true;
            while (all.hasMoreElements()) { n++; try (var in = all.nextElement().openStream()) { game &= new String(in.readAllBytes(), java.nio.charset.StandardCharsets.ISO_8859_1).contains("game"); } }
            System.out.println("all=" + (n > 0 && game ? "game" : "woven"));
            if (Boolean.getBoolean("again")) {   // never while recording: a redefined class is not cached
                Agent.inst.retransformClasses(w);
                System.out.println("who=" + w.getMethod("who").invoke(null));
            }
            WovenJar.reachedFirstFrame();
        }
    }

    /** This run's class path as jars only, which the cache needs: each class folder packed into one. */
    private static String testClasspath(Path dir) throws Exception {
        var out = new ArrayList<String>();
        for (String entry : System.getProperty("java.class.path").split(java.io.File.pathSeparator)) {
            Path from = Path.of(entry);
            if (!Files.isDirectory(from)) { out.add(entry); continue; }
            Path jar = dir.resolve("classes" + out.size() + ".jar");
            if (!Files.exists(jar)) try (var z = new java.util.jar.JarOutputStream(Files.newOutputStream(jar)); var all = Files.walk(from)) {
                for (Path f : all.filter(Files::isRegularFile).toList()) {
                    z.putNextEntry(new java.util.jar.JarEntry(from.relativize(f).toString().replace('\\', '/')));
                    Files.copy(f, z);
                }
            }
            out.add(jar.toString());
        }
        return String.join(java.io.File.pathSeparator, out);
    }

    /** Written only at the next start, switching the unsigned copy off would take two restarts to reach the signed jar. */
    private static void theUnsignedSwitchRewritesTheLauncherAtOnce() {
        Runnable stock = JvmJson.rewrite;
        int[] runs = {0};
        JvmJson.rewrite = () -> runs[0]++;
        try {
            JvmJson.afterUiWrite("frameLog");
            check(runs[0] == 0, "an unrelated key");
            JvmJson.afterUiWrite("aotUnsigned");
            check(runs[0] == 1, "the unsigned switch");
            JvmJson.afterUiWrite("jvmJson");
            JvmJson.afterUiWrite("aotCache");
            check(runs[0] == 3, "the launcher editor and the AOT cache switch too: unticking undoes our entries for the next start");
            JvmJson.afterUiWrite("wovenJar");
            check(runs[0] == 4, "unticking the saved jar takes it out of the launcher file for the next start");
            JvmFlags.recordCounted = false;
            check(JvmFlags.countRecord(0, JvmFlags.Aot.RECORD) == 1 && JvmFlags.countRecord(1, JvmFlags.Aot.RECORD) == 1,
                "three rewrites in one recording launch are one attempt, not the three that switch the cache off");
            JvmFlags.recordCounted = false;
            check(JvmFlags.countRecord(1, JvmFlags.Aot.USE) == 1, "a use launch records nothing");
        } finally { JvmJson.rewrite = stock; }
    }

    @Patch(className = "zombie.A", methodName = "m")
    private static final class AdviceOnA {}

    @Patch(className = "zombie.B", methodName = "m", isAdvice = false)
    private static final class ReplaceB {}

    @Patch(className = "zombie.B", methodName = "n")
    private static final class AdviceOnB {}

    /** A delegating patch needs state set up at load, which a jar cannot carry: its class stays out, with every patch on it. */
    private static void whatIsDumped() {
        var plan = WovenJar.plan(List.of(AdviceOnA.class, ReplaceB.class, AdviceOnB.class), Set.of("zombie/D", "zombie/B", "me/zed_0xff/zombie_buddy/Loader", "java/lang/String", "pzbutter/X"), Set.of());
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

    /** Serving redoes a transformer only for what its run switches on; the bytes are thrown away. */
    private static void onlyWhatArmsRunsAgain() throws Exception {
        var seen = new ArrayList<String>();
        var reads = new ArrayList<String>();
        ClassFileTransformer weaver = new ClassFileTransformer() {
            @Override public byte[] transform(Module m, ClassLoader l, String name, Class<?> r, ProtectionDomain pd, byte[] bytes) {
                seen.add(name);
                return new byte[] {42};
            }
        };
        WovenJar.reset();
        WovenJar.mode = WovenJar.Mode.SERVE;
        WovenJar.served = Set.of("zombie/A", "zombie/B");
        WovenJar.originals = name -> { reads.add(name); return new byte[] {5}; };
        try {
            var some = WovenJar.wrap(weaver, "zombie/B"::equals);
            some.transform(null, null, "zombie/A", null, null, new byte[] {1});
            some.transform(null, null, "zombie/B", null, null, new byte[] {1});
            check(seen.equals(List.of("zombie/B")) && reads.equals(List.of("zombie/B")), "an original is read only for the transformer that wants the class: " + seen + " " + reads);
            seen.clear();
            var pure = WovenJar.wrap(weaver, name -> false);
            check(pure.transform(null, null, "zombie/A", null, null, new byte[] {1}) == null && seen.isEmpty(), "a rewrite with no side effect does not run again");
            WovenJar.verifyOthers = true;
            check(pure.transform(null, null, "zombie/Other", null, null, new byte[] {1}) == null && !seen.isEmpty(), "and runs for what the jar does not hold, its result left stock when it does not verify (C-143)");
            WovenJar.verifyOthers = false;
            check(pure.transform(null, null, "zombie/Other", null, null, new byte[] {1})[0] == 42, "and weaves what the jar does not hold (check off)");

            check(WovenJar.checked("zombie/A", () -> "broken") == null, "bytes that are thrown away are not verified");
            check("broken".equals(WovenJar.checked("zombie/Other", () -> "broken")) && !WovenJar.unverified, "bytes the game gets are");
            WovenJar.mode = WovenJar.Mode.DUMP;
            check("broken".equals(WovenJar.checked("zombie/A", () -> "broken")) && WovenJar.unverified,
                "saving: a failure is remembered, because serving would not see it again");
        } finally { WovenJar.reset(); }
    }

    private static void hookCallsCounted() {
        byte[] stock = FastTest.bytes(MapGate.OBJECTS + ".class");
        byte[] woven = MapGate.rewrite(stock, ClassLoader.getSystemClassLoader());
        MapGate.guard.on = false;
        check(WovenJar.hookCalls(stock, Set.of()) == 0 && WovenJar.hookCalls(woven, Set.of()) == 3, "three calls into pzbutter: " + WovenJar.hookCalls(woven, Set.of()));
    }

    /** Unified jar merges game jar (unsigned) + woven overrides + safe mod jar + META-INF/services while keeping self-locating mod jars separate. */
    private static void unifiedJarMergesGameWovenAndSafeMods() throws Exception {
        Path dir = Files.createTempDirectory("pzbwoven-unified");
        Path game = dir.resolve("projectzomboid.jar");
        try (var out = new java.util.jar.JarOutputStream(Files.newOutputStream(game))) {
            out.putNextEntry(new java.util.jar.JarEntry("META-INF/CERT.SF")); out.write("sig".getBytes()); out.closeEntry();
            out.putNextEntry(new java.util.jar.JarEntry("zombie/Stock.class")); out.write(new byte[] {1}); out.closeEntry();
            out.putNextEntry(new java.util.jar.JarEntry("zombie/Overridden.class")); out.write(new byte[] {2}); out.closeEntry();
            out.putNextEntry(new java.util.jar.JarEntry("META-INF/services/test.Svc")); out.write("game.Impl\n".getBytes()); out.closeEntry();
        }
        Path safeMod = dir.resolve("safe-mod.jar");
        try (var out = new java.util.jar.JarOutputStream(Files.newOutputStream(safeMod))) {
            out.putNextEntry(new java.util.jar.JarEntry("mod/Safe.class")); out.write(new byte[] {3}); out.closeEntry();
            out.putNextEntry(new java.util.jar.JarEntry("module-info.class")); out.write(new byte[] {99}); out.closeEntry();
            out.putNextEntry(new java.util.jar.JarEntry("META-INF/services/test.Svc")); out.write("mod.Impl\n".getBytes()); out.closeEntry();
        }
        Path selfLocMod = dir.resolve("selfloc-mod.jar");
        try (var out = new java.util.jar.JarOutputStream(Files.newOutputStream(selfLocMod))) {
            out.putNextEntry(new java.util.jar.JarEntry("mod/SelfLoc.class")); out.write("...getCodeSource...".getBytes()); out.closeEntry();
        }
        Path unified = dir.resolve("woven.jar");
        WovenUnified.Result res = WovenUnified.build(unified, game, Map.of("zombie/Overridden", new byte[] {42}), List.of(safeMod, selfLocMod));
        check(res.mergedModJars().equals(Set.of(safeMod.toAbsolutePath())), "safe mod merged: " + res.mergedModJars());
        check(res.separateModJars().equals(List.of(selfLocMod.toAbsolutePath())), "self-locating mod kept separate: " + res.separateModJars());
        try (var jf = new java.util.jar.JarFile(unified.toFile())) {
            check(jf.getEntry("META-INF/CERT.SF") == null, "signature stripped");
            check(jf.getEntry("module-info.class") == null, "module-info dropped");
            check(jf.getEntry("mod/SelfLoc.class") == null, "self-locating mod absent from unified jar");
            check(jf.getEntry("mod/Safe.class") != null, "safe mod present");
            check(jf.getEntry("zombie/Stock.class") != null, "stock game class present");
            try (var in = jf.getInputStream(jf.getEntry("zombie/Overridden.class"))) {
                check(java.util.Arrays.equals(in.readAllBytes(), new byte[] {42}), "woven override takes precedence");
            }
            try (var in = jf.getInputStream(jf.getEntry("META-INF/services/test.Svc"))) {
                String svc = new String(in.readAllBytes());
                check(svc.contains("game.Impl") && svc.contains("mod.Impl"), "services concatenated: " + svc);
            }
        }
        Path list = dir.resolve("woven.txt");
        WovenManifest.write(unified, list, Map.of("zombie/Overridden", new byte[] {42}), Map.of(), List.of(game),
            null, game, null, Map.of(), Map.of(), Set.of(), true, res.mergedModJars(), true);
        var m = WovenManifest.read(list);
        check(m.unified() && m.luajitBaked() && m.mergedJars().containsKey(safeMod.toAbsolutePath()), "unified + luajitBaked manifest round-trip");
        check(WovenManifest.stale(m) == null, "unified manifest fresh");
    }

    /** Ping-pong save writes woven-2.jar while woven.jar stays open (Windows/Proton safe) and removes old list. */
    private static void pingPongLuaEntriesNeverOverwriteRunningJar() throws Exception {
        Path dir = Files.createTempDirectory("pzbwoven-pingpong");
        Path input = Files.write(dir.resolve("in.jar"), new byte[] {1, 2, 3});
        Path jar1 = dir.resolve("woven.jar"), list1 = dir.resolve("woven.txt");
        WovenManifest.write(jar1, list1, Map.of("zombie/A", new byte[] {9}), List.of(), List.of(input), null, input, null);
        try (var hold = new java.util.zip.ZipFile(jar1.toFile())) {
            Path jar2 = WovenManifest.addLuaEntriesNext(jar1, list1,
                Map.of("pzbutter/LuaBundle_1234", new byte[] {7}),
                Map.of("pzbutter/luabundle/index.tsv", "gen\tx\n".getBytes()), false);
            check(jar2.getFileName().toString().equals("woven-2.jar"), "switched to woven-2.jar: " + jar2);
            check(!Files.exists(list1) && Files.isRegularFile(dir.resolve("woven-2.txt")), "old list removed, new list active");
            try (var jf = new java.util.jar.JarFile(jar2.toFile())) {
                check(jf.getEntry("zombie/A.class") != null && jf.getEntry("pzbutter/LuaBundle_1234.class") != null
                    && jf.getEntry("pzbutter/luabundle/index.tsv") != null, "next jar carries game + lua bundle + index");
            }
        }
    }

    private static void check(boolean ok, String what) { if (!ok) throw new AssertionError("WovenJarTest: " + what); }
}
