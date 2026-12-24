package pzbutter;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.file.Files;

import me.zed_0xff.zombie_buddy.Patch;

/** Run with java -ea. No framework: each check is a static method, failures are AssertionErrors. */
public final class SelfTest {
    private static final File DIR;
    static {
        try { DIR = Files.createTempDirectory("pzbutter-test").toFile(); }
        catch (IOException e) { throw new RuntimeException(e); }
    }

    /**
     * The slowest test classes (53 of the 80 seconds of the whole run). build.sh runs everything else with --skip-heavy and each of these in its
     * own JVM at the same time (SelfTest <Class>); without arguments this runs them all in one JVM, as before. --heavy prints the names.
     */
    static final String[] HEAVY = {"LuaJitTest", "WovenJarTest", "LuaVmTest", "PipeTest", "RewriteChainTest", "RewriteLinkTest", "LootOddsTest"};

    public static void main(String[] args) throws Exception {
        boolean ea = false;
        assert ea = true;
        if (!ea) throw new IllegalStateException("run with -ea");
        if (args.length == 1 && args[0].equals("--heavy")) { System.out.println(String.join(" ", HEAVY)); return; }

        var flags = java.util.List.of(args);
        lean = flags.contains("--lean");
        if (args.length > 0 && !args[0].startsWith("--")) {   // one heavy class on its own
            if (!java.util.Arrays.asList(HEAVY).contains(args[0])) throw new IllegalArgumentException("not a heavy test: " + args[0]);
            var m = Class.forName("pzbutter." + args[0]).getDeclaredMethod("run");
            m.setAccessible(true);
            m.invoke(null);
            System.out.println("[SelfTest] " + args[0] + " ok");
            return;
        }
        boolean skipHeavy = flags.contains("--skip-heavy"), keepGoing = flags.contains("--keep-going");
        int failed = 0;
        for (String check : new String[] {"settingsDefaultsWritten", "settingsRead", "settingsGarbage", "revisionGatesOnKnownRevisions", "setFromUiValid", "setFromUiRejects", "setFromUiUnknownKey", "setValueFromUiNumber", "setValueFromUiMode", "rangesMatchSource", "settingsCache", "settingsMemoSeesPageWrite", "settingsEntry", "frameEnd", "frameInterval", "frameEnterTwice", "exitAdviceSuppresses", "openLogUnwritable", "frameLogRotates", "frameFailureDisables"}) {   // order matters: the last one switches the clock off
            var m = SelfTest.class.getDeclaredMethod(check);
            m.setAccessible(true);
            failed += step(check, m, keepGoing);
        }
        var manifest = new java.util.HashSet<String>();   // "class NetStats.java", without its folder
        if (lean) for (String l : Files.readAllLines(java.nio.file.Path.of("tools/dev-manifest.txt"))) manifest.add(l.strip().replaceAll("^class .*/", "class "));
        for (Class<?> test : testClasses()) {
            if (developerOnly(test, manifest)) { System.out.println("[SelfTest] " + test.getSimpleName() + ": developer code, not in this version"); continue; }
            if (skipHeavy && java.util.Arrays.asList(HEAVY).contains(test.getSimpleName())) continue;
            var m = test.getDeclaredMethod("run");
            m.setAccessible(true);
            failed += step(test.getSimpleName(), m, keepGoing);
        }
        delete(DIR);
        if (failed > 0) { System.out.println(failed + " failed"); System.exit(1); }
        System.out.println("ok");
    }

    /** --lean: the tests run on the player's version, where the developer code is taken out. */
    static boolean lean;

    /** The names this version has: a list of keys, or of key=value lines, without the developer keys taken out of the lean tree. */
    static String[] known(String... names) {
        return java.util.Arrays.stream(names).filter(n -> !lean || Keys.BY_NAME.containsKey(n.replaceAll("=.*", ""))).toArray(String[]::new);
    }

    /** The class this test is named after is developer code (tools/dev-manifest.txt): the lean tree has nothing to test. */
    private static boolean developerOnly(Class<?> test, java.util.Set<String> manifest) {
        return manifest.contains("class " + test.getSimpleName().replaceAll("Test$", ".java"));
    }

    private static int step(String name, java.lang.reflect.Method m, boolean keepGoing) throws Exception {
        try { m.invoke(null); return 0; }
        catch (java.lang.reflect.InvocationTargetException e) {
            Throwable t = e.getCause();
            if (!keepGoing) {
                if (t instanceof Error x) throw x;
                throw (Exception) t;
            }
            System.out.println("FAILED " + name + ": " + t + " @ " + java.util.Arrays.stream(t.getStackTrace()).limit(3).map(String::valueOf).collect(java.util.stream.Collectors.joining(" < ")));
            return 1;
        }
    }

    /** Every *Test class with a static run() in this build's pzbutter and pzbutter.horde, by name: a new test needs no list. */
    private static java.util.List<Class<?>> testClasses() throws Exception {
        var root = java.nio.file.Path.of(SelfTest.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        var found = new java.util.TreeMap<String, Class<?>>();
        for (String pkg : new String[] {"pzbutter", "pzbutter.horde"}) {
            try (var files = Files.list(root.resolve(pkg.replace('.', '/')))) {
                for (var f : files.toList()) {
                    String file = f.getFileName().toString();
                    if (!file.endsWith("Test.class") || file.equals("SelfTest.class")) continue;
                    Class<?> c = Class.forName(pkg + "." + file.substring(0, file.length() - 6), false, SelfTest.class.getClassLoader());
                    if (java.util.Arrays.stream(c.getDeclaredMethods()).anyMatch(x -> x.getName().equals("run") && x.getParameterCount() == 0
                            && java.lang.reflect.Modifier.isStatic(x.getModifiers()))) found.put(c.getName(), c);
                }
            }
        }
        return java.util.List.copyOf(found.values());
    }

    static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { throw new RuntimeException(e); }
    }

    static void delete(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) delete(k);
        f.delete();
    }

    static File tmp(String name) {
        File f = new File(DIR, name);
        f.getParentFile().mkdirs();
        return f;
    }

    /** "key=value": the key exists and value is its default (Plan 38: most keys have no template line, so tests ask Keys). */
    static boolean dflt(String kv) {
        int e = kv.indexOf('=');
        Keys.Key k = Keys.BY_NAME.get(kv.substring(0, e));
        return k != null && k.dflt().equals(kv.substring(e + 1));
    }

    /** A settings file under the unit rules: every PART, PARAM and FIX key is pinned as a dev value (its line, else its default), so a test can set one part. */
    public static File write(String text) {
        var p = new java.util.Properties();
        try { p.load(new java.io.StringReader(text)); } catch (IOException e) { throw new RuntimeException(e); }
        var lines = new java.util.HashMap<String, String>();
        for (String n : p.stringPropertyNames()) lines.put(n, p.getProperty(n));
        lines.putAll(Overrides.resolve(p));   // every declared default, so a test sees each part as declared; writeRaw for unit following
        lines.keySet().removeIf(n -> {
            Keys.Key k = Keys.BY_NAME.get(n);
            return k == null || k.role() != Keys.Role.PART && k.role() != Keys.Role.PARAM && k.role() != Keys.Role.FIX;
        });
        File f = writeRaw(text);
        Settings.devValuesForTest(lines);
        return f;
    }

    public static void load(String text) { Settings.load(write(text)); }

    /** The player's rules: the file as it is, and the last test's dev values dropped. */
    public static File writeRaw(String text) {
        Settings.devValuesForTest(java.util.Map.of());
        File f = tmp("s" + System.nanoTime() + ".properties");
        try (FileWriter w = new FileWriter(f)) { w.write(text); }
        catch (IOException e) { throw new RuntimeException(e); }
        return f;
    }

    // missing file: written, mod on, frame log off
    static void settingsDefaultsWritten() {
        File f = tmp("missing.properties"); f.delete();
        Settings.load(f);
        assert f.exists() && Settings.enabled && !Settings.frameLog;
        load("enabled=false\n");
        assert !Settings.enabled;
    }

    static void settingsRead() {
        File f = write("enabled=true\nframeLog=yes\n");
        Settings.load(f);
        assert Settings.enabled && Settings.frameLog;
    }

    // a directory where the file should be: no throw, all off
    static void settingsGarbage() {
        load("enabled=on\n");
        File d = tmp("dir.properties"); d.mkdirs();
        Settings.load(d);
        assert !Settings.enabled && !Settings.frameLog;
    }

    // the revision gate consults Settings.VERIFIED_REVISIONS: the 42.21 and 42.22 revisions are both
    // verified in this source tree (both censuses ship), anything else keeps the gate closed.
    static void revisionGatesOnKnownRevisions() {
        java.util.Set<String> saved = Settings.VERIFIED_REVISIONS;
        load("enabled=true\ntexCompress=true\n");
        try {
            assert Settings.flag("texCompress") : "42.21 revision (the test jar) is verified";
            Settings.VERIFIED_REVISIONS = java.util.Set.of();
            assert !Settings.flag("texCompress") : "an unverified revision keeps the gate closed";
            Settings.VERIFIED_REVISIONS = java.util.Set.of("4a0e9546ec", "3d39148846", "bda9fe80f6");
            assert Settings.flag("texCompress") : "42.21 and 42.22 are both verified";
        } finally {
            Settings.VERIFIED_REVISIONS = saved;
        }
    }

    static String read(File f) {
        try { return new String(Files.readAllBytes(f.toPath()), java.nio.charset.StandardCharsets.ISO_8859_1); }
        catch (IOException e) { throw new RuntimeException(e); }
    }

    // Settings parses the same bytes once and memoises each key; a different file, forcedOff and the page's write must show through
    static void settingsCache() {
        File f = write("enabled=true\nuiRetained=true\nbakeFrameBudget=5\nzoomEase=0.1,0.2,0.3,0.4\n");
        Settings.load(f);
        assert Settings.flag("uiRetained") && Settings.num("bakeFrameBudget") == 5;
        Settings.load(f);   // same bytes: same answers
        assert Settings.flag("uiRetained") && Settings.num("bakeFrameBudget") == 5;
        Settings.force(java.util.List.of("uiRetained"));   // ModCompat changes forcedOff after a load
        assert !Settings.flag("uiRetained");
        Settings.load(f);   // a load clears forcedOff; the same bytes still give the value
        assert Settings.flag("uiRetained");
        try (FileWriter w = new FileWriter(f)) { w.write("enabled=true\nuiRetained=false\nbakeFrameBudget=99\n"); }
        catch (IOException e) { throw new RuntimeException(e); }
        Settings.devValuesForTest(java.util.Map.of("uiRetained", "false", "bakeFrameBudget", "99"));
        Settings.load(f);   // other bytes: parsed again
        assert !Settings.flag("uiRetained") && Settings.num("bakeFrameBudget") == 99;
        load("enabled=true\n");
        assert Settings.num("bakeFrameBudget") == 8 && Settings.text("zoomEase").equals("0.25,0.1,0.25,1.0");
    }

    // the options page writes into the loaded properties: a key read before the write must answer the new value after it
    static void settingsMemoSeesPageWrite() {
        File f = write("enabled=true\nuiTiming=false\n");
        Settings.load(f);
        assert !Settings.flag("uiTiming");
        assert "true".equals(Settings.setFromUi("uiTiming", "true"));
        assert Settings.flag("uiTiming") : "the memo kept the old answer after setFromUi";
    }

    // Plan 19 Task 6: a valid page write is stored and the file updated, atomically (no .tmp left behind)
    static void setFromUiValid() {
        File f = write("enabled=true\nuiTiming=false\n");
        Settings.load(f);
        String r = Settings.setFromUi("uiTiming", "true");
        assert "true".equals(r) && "true".equals(Settings.raw("uiTiming")) && !new File(f.getPath() + ".tmp").exists();
        assert read(f).contains("\noverrides=+uiTiming\n");   // a key without a line of its own is written into overrides (Plan 38 T6)
        Settings.load(f);   // the written file loads it back
        assert "true".equals(Settings.raw("uiTiming"));
    }

    // "yes" is not the page's currency (Focus 4): the old value is returned and the file is unchanged
    static void setFromUiRejects() {
        File f = write("enabled=true\nuiTiming=false\n");
        Settings.load(f);
        String before = read(f);
        String r = Settings.setFromUi("uiTiming", "yes");
        assert "false".equals(r) && "false".equals(Settings.raw("uiTiming")) && before.equals(read(f));
    }

    // a non-boolean key is rejected too: nothing stored, nothing written
    static void setFromUiUnknownKey() {
        File f = write("enabled=true\nuiTiming=false\n");
        Settings.load(f);
        String before = read(f);
        String r = Settings.setFromUi("gpuMaxFrames", "true");
        assert "false".equals(r) && before.equals(read(f));
    }

    // the page's number write: digits are clamped to Keys.RANGE and stored; anything else keeps the old value and the file
    static void setValueFromUiNumber() {
        File f = write("enabled=true\nsoundTickHz=30\n");
        Settings.load(f);
        assert "30".equals(Settings.uiValue("soundTickHz"));
        assert "240".equals(Settings.setValueFromUi("soundTickHz", "9999999999999999999999")) : "past long, above the range";
        assert "240".equals(Settings.raw("soundTickHz")) && read(f).contains("soundTickHz=240");
        assert "0".equals(Settings.setValueFromUi("soundTickHz", " -5 ")) : "below the range, trimmed";
        String before = read(f);
        assert "0".equals(Settings.setValueFromUi("soundTickHz", "abc")) && before.equals(read(f)) : "garbage keeps the old value";
        assert "-12".equals(Settings.setValueFromUi("audioLimiterCeilingDb", "-40")) : "a range below zero";
        assert Settings.uiValue("uiTiming") == null : "a boolean key is not a number or mode key";
    }

    // the page's mode write: only the key's own choices; modCompat says report where the others say on
    static void setValueFromUiMode() {
        File f = write("enabled=true\nvrr=off\n");
        Settings.load(f);
        assert "auto".equals(Settings.setValueFromUi("vrr", "AUTO")) && "auto".equals(Settings.uiValue("vrr"));
        String before = read(f);
        assert "auto".equals(Settings.setValueFromUi("vrr", "report")) && before.equals(read(f)) : "report is modCompat's word";
        assert "report".equals(Settings.setValueFromUi("modCompat", "report"));
        assert "report".equals(Settings.setValueFromUi("modCompat", "on")) : "on is not a modCompat choice: the stored report stays";
    }

    // Keys.RANGE: every number key (defaultsRev is internal) has one holding its default. Code reads Settings.num(key), which clamps
    // to the same range, so the page clamps exactly as the game does (Plan 38 T2 removed the source scan: nothing restates it now)
    static void rangesMatchSource() {
        for (Keys.Key k : Keys.BY_NAME.values()) {
            if (k.type() != Keys.Type.NUM || k.name().equals("defaultsRev")) continue;
            int[] r = Keys.RANGE.get(k.name());
            assert r != null : "no range for " + k.name();
            int d = Integer.parseInt(k.dflt());
            assert r[0] <= d && d <= r[1] : k.name() + " default " + d + " outside " + r[0] + ".." + r[1];
        }
        for (String name : Keys.RANGE.keySet()) assert Keys.BY_NAME.get(name).type() == Keys.Type.NUM : name + " has a range but is not a number key";
    }

    static void settingsEntry() {
        // entry() writes plain text the way Properties.store does, and falls back to it for the rest
        String[] samples = {"0", "0.25,0.1,0.25,1.0", "a b", "k=v", "t\tx", "u\u00e9", "#c", "", "ObjectTooltip,ISToolTip"};
        for (String s : samples) {   // every value reads back as written (entry may skip escapes Properties.load does not need)
            java.util.Properties p = new java.util.Properties();
            try { p.load(new java.io.StringReader(Settings.entry("key", s) + "\n")); } catch (IOException e) { throw new RuntimeException(e); }
            assert s.equals(p.getProperty("key")) : s;
        }
        for (String line : Settings.render(new java.util.Properties()).split("\n")) {
            int eq = line.indexOf('=');
            if (eq > 0 && !line.startsWith("#"))
                assert Settings.entry(line.substring(0, eq), line.substring(eq + 1)).equals(Settings.entrySlow(line.substring(0, eq), line.substring(eq + 1))) : line;
        }
    }

    // 16.667 ms since the last frame started, 4.2 ms inside frameStep, 3.5 ms CPU
    static void frameEnd() {
        FrameClock.on = true;
        long n = FrameClock.frameNo;
        FrameClock.end(16_667_000L, 4_200_000L, 3_500_000L);
        assert FrameClock.frameNo == n + 1 && Math.abs(FrameClock.intervalMs - 16.667) < 1e-9
            && Math.abs(FrameClock.stepMs - 4.2) < 1e-9 && FrameClock.cpuMs == 3.5;
    }

    // the interval spans the wait outside frameStep; the step does not
    static void frameInterval() {
        FrameClock.enter(); FrameClock.exit();
        sleep(30);
        FrameClock.enter(); FrameClock.exit();
        assert FrameClock.intervalMs >= 30 && FrameClock.stepMs < 30;
    }

    // enter, (no exit), enter, exit: one frame, step measured from the second enter
    static void frameEnterTwice() {
        FrameClock.enter(); sleep(80); FrameClock.enter(); long n = FrameClock.frameNo; FrameClock.exit();
        assert FrameClock.frameNo == n + 1 && FrameClock.stepMs < 50;
        FrameClock.exit();   // no start stored: no frame
        assert FrameClock.frameNo == n + 1;
    }

    // unwritable path: no log, clock stays on, nothing thrown
    static void openLogUnwritable() {
        FrameClock.openLog(new File("/proc/pzbutter-no/frames.out"));
        assert FrameClock.on && FrameClock.log == null;
    }

    // limit lowered to 1 KB: frames.out.1 appears, frames.out restarts small
    static void frameLogRotates() {
        File f = tmp("log/frames.out"); FrameClock.logLimit = 1024; FrameClock.openLog(f);
        for (int i = 0; i < 200; i++) FrameClock.end(16_000_000L, 8_000_000L, 8_000_000L);
        FrameClock.flush();
        assert new File(f.getPath() + ".1").exists() && f.length() > 0 && f.length() < 1024;
        FrameClock.logLimit = 50L << 20;
    }

    // writer closed under it: IOExceptions -> clock off after 5 failures, nothing thrown
    static void frameFailureDisables() throws RuntimeException {
        FrameClock.openLog(tmp("fail/frames.out"));
        FrameClock.guard.on = true;   // the trip is the guard's: the test sets the clock on directly, so arm the guard too
        try { FrameClock.log.close(); } catch (IOException e) { throw new RuntimeException(e); }
        for (int i = 0; i < 5; i++) FrameClock.end(1_000_000L, 1_000_000L, 1_000_000L);
        assert !FrameClock.on;
    }

    // ByteBuddy inlines advice into frameStep; an exception from the exit advice must not reach the game
    static void exitAdviceSuppresses() {
        try {
            Patch.OnExit a = Patches.Frame.class.getMethod("exit").getAnnotation(Patch.OnExit.class);
            assert a.suppress() == Throwable.class && a.onThrowable() == Throwable.class;
        } catch (NoSuchMethodException e) { throw new AssertionError(e); }
    }

}
