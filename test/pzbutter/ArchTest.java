package pzbutter;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.Locale;
import java.util.Map;

/** Plan 23: the architecture owners (Log, Dirs, Fmt, Threads, Keys, Features, PatchTable). */
public final class ArchTest {
    private ArchTest() {}

    static void check(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    static String capture(Runnable r) {
        PrintStream old = System.out;
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        System.setOut(new PrintStream(b, true));
        try { r.run(); } finally { System.setOut(old); }
        return b.toString();
    }

    static void logSay() {
        check(capture(() -> Log.say("x")).equals("[PZButter] x" + System.lineSeparator()), "logSay");
    }

    static void logLine() { check(Log.line("a b").equals("[PZButter] a b"), "logLine"); }

    static void logFmtIgnoresDefaultLocale() {
        Locale old = Locale.getDefault();
        Locale.setDefault(Locale.GERMANY);
        try {
            check(capture(() -> Log.fmt("%.1f ms", 1.5)).equals("[PZButter] 1.5 ms" + System.lineSeparator()), "logFmtIgnoresDefaultLocale");
        } finally { Locale.setDefault(old); }
    }

    static void guardTripLine() {
        Guard g = new Guard("demo");
        g.on = true;
        String out = capture(() -> { for (int i = 0; i < 5; i++) g.fail(new RuntimeException("boom")); });
        check(out.equals("[PZButter] demo off after repeated failures: java.lang.RuntimeException: boom" + System.lineSeparator()), "guardTripLine: " + out);
        check(!g.on, "guard off");
    }

    static void dirsPaths() {
        check(Dirs.out("frames.out").getPath().endsWith("Zomboid/pzbutter/frames.out"), "out");
        check(Dirs.state("preload.log").getPath().endsWith("Zomboid/PZButter/preload.log"), "state");
        check(Dirs.settings().getPath().endsWith("Zomboid/PZButter.properties"), "settings");
        check(!Dirs.out("x").getParentFile().equals(Dirs.state("x").getParentFile()), "two dirs");
        check(Dirs.out("").getPath().endsWith("Zomboid/pzbutter"), "out dir");
    }

    /** C-560: the game's -cachedir= moves our files too, and the settings made before that come along once. */
    static void cacheDirFollowed() throws Exception {
        var abs = new java.io.File("rel").getAbsoluteFile();
        check(Dirs.cacheDir(java.util.List.of("-debug", "-cachedir=/games/my zomboid ")).getPath().equals("/games/my zomboid"), "custom folder");
        check(Dirs.cacheDir(java.util.List.of("-cachedir=/a", "-cachedir=rel")).equals(abs), "the last one counts, from the working folder");
        check(Dirs.cacheDir(java.util.List.of("-Dx=-cachedir=/a", "-cachedir=", "cachedir=/b")) == null, "none given");
        check(Dirs.split("\"C:\\Program Files\\PZ\\ProjectZomboid64.exe\"  -debug \"-cachedir=D:\\my games\\pz\"\t-x").equals(java.util.List.of(
            "C:\\Program Files\\PZ\\ProjectZomboid64.exe", "-debug", "-cachedir=D:\\my games\\pz", "-x")), "quotes round the argument");
        check(Dirs.split("pz.exe -cachedir=\"D:\\my games\\pz\"").equals(java.util.List.of("pz.exe", "-cachedir=D:\\my games\\pz")), "quotes round the folder");

        var base = java.nio.file.Files.createTempDirectory("pzbdirs");
        var from = base.resolve("home/Zomboid"); var to = base.resolve("my zomboid");
        java.nio.file.Files.createDirectories(from);
        java.nio.file.Files.writeString(from.resolve("PZButter.properties"), "enabled=false\n");
        capture(() -> Dirs.takeAlong(from.toFile(), to.toFile()));
        check(java.nio.file.Files.readString(to.resolve("PZButter.properties")).equals("enabled=false\n"), "settings come along");
        java.nio.file.Files.writeString(to.resolve("PZButter.properties"), "enabled=true\n");
        check(capture(() -> Dirs.takeAlong(from.toFile(), to.toFile())).isEmpty(), "only once");
        check(java.nio.file.Files.readString(to.resolve("PZButter.properties")).equals("enabled=true\n"), "newer settings stay");
        check(capture(() -> Dirs.takeAlong(from.toFile(), from.toFile())).isEmpty(), "same folder: nothing to do");

        var started = new ProcessBuilder(System.getProperty("java.home") + "/bin/java", "-Xmx64m", "-Duser.home=" + base.resolve("home"),
            "-cp", System.getProperty("java.class.path"), "pzbutter.ArchTest$Where", "-debug", "-cachedir=" + to).redirectErrorStream(true).start();
        String said = new String(started.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        check(said.contains("at " + to.resolve("PZButter.properties")), "a process started with -cachedir=: " + said);
        check(said.contains("told " + to), "the mod patches are told the folder: " + said);
    }

    static final class Where {
        public static void main(String[] args) { System.out.println("at " + Dirs.settings() + "\ntold " + System.getProperty("pzbutter.folder")); }
    }

    static void appendWrites() throws Exception {
        java.nio.file.Path d = java.nio.file.Files.createTempDirectory("pzbapp");
        java.io.File f = new java.io.File(new java.io.File(d.toFile(), "sub"), "x.out");
        LogSink.append(f, "a");
        LogSink.append(f, "b\nc");
        check(java.nio.file.Files.readString(f.toPath()).equals("a\nb\nc\n"), "appendWrites");
    }

    static void fmtValues() {
        check(Fmt.ms(1_500_000).equals("1.500"), "ms");
        check(Fmt.f1(2.25).equals("2.3"), "f1 " + Fmt.f1(2.25));
        check(Fmt.toMs(2_000_000) == 2.0, "toMs");
    }

    static void fmtIgnoresDefaultLocale() {
        Locale old = Locale.getDefault();
        Locale.setDefault(Locale.GERMANY);
        try { check(Fmt.ms(1_500_000).equals("1.500"), "fmtIgnoresDefaultLocale"); } finally { Locale.setDefault(old); }
    }

    static void threadsMain() throws Exception {
        Thread old = FrameClock.mainThread;
        try {
            FrameClock.mainThread = Thread.currentThread();
            check(Threads.main(), "main true");
            boolean[] other = {true};
            Thread t = new Thread(() -> other[0] = Threads.main());
            t.start(); t.join();
            check(!other[0], "main false elsewhere");
        } finally { FrameClock.mainThread = old; }
    }

    static void threadsUnset() {
        Thread old = FrameClock.mainThread;
        try {
            FrameClock.mainThread = null;
            check(!Threads.main(), "unset main false");
            Threads.assertMain("x");
        } finally { FrameClock.mainThread = old; }
    }

    static void threadsAssert() throws Exception {
        Thread old = FrameClock.mainThread;
        Thread other = new Thread(() -> { try { Thread.sleep(2000); } catch (InterruptedException e) { } });
        other.setDaemon(true);
        other.start();
        try {
            FrameClock.mainThread = other;
            try { Threads.assertMain("x"); check(false, "no throw"); }
            catch (AssertionError e) { check(e.getMessage() != null && e.getMessage().contains("x"), "message"); }
        } finally { FrameClock.mainThread = old; other.interrupt(); }
    }

    static void onTripOnce() {
        int[] n = {0};
        Guard g = new Guard("t1", () -> n[0]++);
        g.on = true;
        capture(() -> { for (int i = 0; i < 7; i++) g.fail(new RuntimeException("e")); });
        check(n[0] == 1 && !g.on, "onTripOnce " + n[0]);
    }

    static void onTripNotWhenOff() {
        int[] n = {0};
        Guard g = new Guard("t2", () -> n[0]++);
        capture(() -> { for (int i = 0; i < 7; i++) g.fail(new RuntimeException("e")); });
        check(n[0] == 0, "onTripNotWhenOff");
    }

    /** A batch task's early stop is control flow: a hook's catch may hand it to the guard, and it must not count. */
    static void batchBailIsNoFailure() {
        Guard g = new Guard("t-bail");
        g.on = true;
        capture(() -> { for (int i = 0; i < 7; i++) g.fail(PostBatch.BAIL); });
        check(g.on && g.failures() == 0, "batchBailIsNoFailure " + g.failures());
    }

    static void onTripThrowsIsSwallowed() {
        Guard g = new Guard("t3", () -> { throw new Error("bad"); });
        g.on = true;
        capture(() -> { for (int i = 0; i < 5; i++) g.fail(new RuntimeException("e")); });
        check(!g.on, "onTripThrowsIsSwallowed");
    }

    static void rearmCountsAgain() {
        Guard g = new Guard("t4");
        g.on = true;
        capture(() -> {
            for (int i = 0; i < 4; i++) g.fail(new RuntimeException("e"));
            g.rearm();
            for (int i = 0; i < 4; i++) g.fail(new RuntimeException("e"));
        });
        check(g.on, "still on");
        capture(() -> g.fail(new RuntimeException("e")));
        check(!g.on, "rearmCountsAgain off");
    }

    static void guardRegistered() {
        Guard g = new Guard("t5");
        check(Guard.ALL.contains(g), "guardRegistered");
    }

    static void forcedAnswers() {
        java.io.File f = SelfTest.write("enabled=true\ninputLatch=true\ngpuMaxFrames=3\nglassTilesPerFrame=false\nvrr=on\ncorePlacement=p\n");
        Settings.force(java.util.List.of("inputLatch", "gpuMaxFrames", "glassTilesPerFrame", "vrr", "corePlacement"));
        check(Settings.forced("inputLatch") && !Settings.flag("inputLatch"), "forced flag");
        check(Settings.flag("glassTilesPerFrame"), "stock-on");
        check(Settings.num("gpuMaxFrames") == 0, "num");   // forced off answers the declared stock value (the value at which the key changes nothing)
        check(Settings.mode("vrr").equals("off"), "mode");
        check(Settings.text("corePlacement").equals("false"), "text");
        check(!Settings.forced("frameLog"), "not forced");
        Settings.load(f);
        check(!Settings.forced("inputLatch"), "load clears");
        SelfTest.load("enabled=true\n");
    }

    static void keySetsOnlyNameTemplateKeys() {
        java.util.Set<String> t = new java.util.HashSet<>();   // every written key: a line of its own or an overrides id (Plan 38 T7)
        for (Keys.Key k : Keys.BY_NAME.values()) if (k.doc() != null) t.add(k.name());
        java.util.function.BiConsumer<String, java.util.Collection<String>> sub = (what, ks) -> {
            for (String k : ks) check(t.contains(k), what + " names a key the template lacks: " + k);
        };
        sub.accept("ON_BY_DEFAULT", Settings.ON_BY_DEFAULT);
        sub.accept("STOCK_ON", Settings.STOCK_ON);
        sub.accept("BOOLEAN_KEYS", Settings.BOOLEAN_KEYS);
        sub.accept("Keys.REVISION_GATED", Keys.REVISION_GATED);
        sub.accept("Keys.KNOWN_UNSAFE", Keys.KNOWN_UNSAFE);
        for (var e : Keys.DEFAULT_RESETS.entrySet()) sub.accept("Keys.DEFAULT_RESETS[" + e.getKey() + "]", e.getValue());
        sub.accept("Keys.PERFORMANCE", Keys.PERFORMANCE.keySet());
        sub.accept("Keys.COMPATIBILITY", Keys.COMPATIBILITY.keySet());
        for (String[] ks : ModCompat.KEYS.values()) for (String k : ks) if (!k.startsWith("mod:")) sub.accept("ModCompat.KEYS", java.util.List.of(k));
        java.util.Set<String> sides = new java.util.HashSet<>(Keys.keysOn(Keys.Where.SERVER));
        sides.addAll(Keys.keysOn(Keys.Where.BOTH));
        java.util.Set<String> reserved = new java.util.HashSet<>();
        for (Keys.Key k : Keys.BY_NAME.values()) if (k.doc() == null) reserved.add(k.name());
        sides.removeAll(reserved);
        sub.accept("Side", sides);
        for (String r : reserved) check(!t.contains(r), "RESERVED key now in the template, shrink RESERVED: " + r);
    }

    private static java.util.Set<String> sources;

    /** File names of every source under src/pzbutter, unit folders included. */
    static java.util.Set<String> sourceNames() throws java.io.IOException {
        if (sources == null) try (var w = java.nio.file.Files.walk(java.nio.file.Path.of("src/pzbutter"))) {
            sources = w.map(x -> x.getFileName().toString()).collect(java.util.stream.Collectors.toSet());
        }
        return sources;
    }

    static String golden(String name) throws Exception {
        try (java.io.InputStream in = SelfTest.class.getResourceAsStream("golden/" + name)) {
            return new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    static void templateGolden() throws Exception {
        check(Keys.template().equals(golden("defaults.properties")), "templateGolden");
    }

    static void upgradeGolden() throws Exception {
        java.io.File f = SelfTest.write(golden("upgrade-in.properties"));

        Settings.load(f);
        check(java.nio.file.Files.readString(f.toPath()).equals(golden("upgrade-out.properties")), "upgradeGolden");
        SelfTest.load("enabled=true\n");
    }

    static void keysDerivedSets() {
        java.util.Set<String> on = new java.util.TreeSet<>();
        for (Keys.Key k : Keys.BY_NAME.values()) if (k.type() == Keys.Type.FLAG && k.dflt().equals("true")) on.add(k.name());
        on.remove("enabled");
        check(on.equals(new java.util.TreeSet<>(Settings.ON_BY_DEFAULT)), "ON_BY_DEFAULT derived");
        check(Settings.STOCK_ON.equals(java.util.Set.of("driveTreeCutaway", "glassTilesPerFrame", "translucentLightsPerFrame")), "STOCK_ON");
    }

    static void everyReadKeyIsDeclared() {
        SelfTest.load("enabled=true\n");
        boolean threw = false;
        try { Settings.flag("noSuchKey"); } catch (AssertionError e) { threw = true; }
        check(threw, "undeclared key must assert under -ea");
        Settings.forced("mod:PZButter_Mods.list");
    }

    static void featuresAfter() {
        check(Features.ALL.get(0).name().equals("ModCompat"), "first row");
        check(Features.ALL.get(1).name().equals("Guard.armAll"), "second row: later inits may read any auto guard");
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Features.Feature f : Features.ALL) {
            for (String a : f.after()) check(seen.contains(a), f.name() + " is after " + a + " which is not earlier");
            seen.add(f.name());
        }
    }

    /**
     * A row whose init reads a static field of another row's class must name that row in {@code after} (C-440).
     * Direct reads only: a read inside a method the init calls is not seen. A Guard counts only when its {@code on} is read:
     * arming another class's guard needs nothing from that class's row.
     */
    static void featuresReadsDeclared() throws Exception {
        var features = classModel(Features.class);
        Map<String, String> rowOfClass = new java.util.HashMap<>();
        var impls = new java.util.LinkedHashMap<String, java.lang.constant.DirectMethodHandleDesc>();
        String name = null;
        for (var method : features.methods()) {
            if (!method.methodName().equalsString("<clinit>")) continue;
            for (var e : method.code().orElseThrow()) {
                if (name == null && e instanceof java.lang.classfile.instruction.ConstantInstruction c && c.constantValue() instanceof String t) name = t;
                if (e instanceof java.lang.classfile.instruction.InvokeDynamicInstruction d) {
                    impls.put(name, (java.lang.constant.DirectMethodHandleDesc) d.bootstrapArgs().get(1));
                }
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.name().equalsString("row")) name = null;
            }
        }
        check(impls.size() == Features.ALL.size(), "rows read " + impls.size() + " of " + Features.ALL.size());
        impls.forEach((row, h) -> { if (!internal(h).equals("pzbutter/ui/Features") && !internal(h).equals("pzbutter/Features")) rowOfClass.merge(internal(h), row, (a, b) -> a + "," + b); });
        java.util.List<String> missing = new java.util.ArrayList<>();
        for (Features.Feature f : Features.ALL) {
            var h = impls.get(f.name());
            var owner = classModel(Class.forName(internal(h).replace('/', '.'), false, ArchTest.class.getClassLoader()));
            for (var method : owner.methods()) {
                if (!method.methodName().equalsString(h.methodName())) continue;
                var code = method.code().orElseThrow().elementList().stream().filter(x -> x instanceof java.lang.classfile.Instruction).toList();
                // a guard this same init arms is its own, wherever the field lives
                var armed = new java.util.HashSet<String>();
                for (int i = 1; i < code.size(); i++)
                    if (code.get(i) instanceof java.lang.classfile.instruction.InvokeInstruction a && a.name().equalsString("arm")
                            && code.get(i - 1) instanceof java.lang.classfile.instruction.FieldInstruction g) armed.add(g.owner().asInternalName() + "." + g.name().stringValue());
                for (int i = 1; i < code.size(); i++)   // or whose `on` it assigns: the guard is the nearest Guard static loaded before the store
                    if (code.get(i) instanceof java.lang.classfile.instruction.FieldInstruction w && w.opcode() == java.lang.classfile.Opcode.PUTFIELD
                            && w.owner().asInternalName().equals("pzbutter/Guard") && w.name().equalsString("on"))
                        for (int j = i - 1; j >= 0; j--)
                            if (code.get(j) instanceof java.lang.classfile.instruction.FieldInstruction g && g.opcode() == java.lang.classfile.Opcode.GETSTATIC && g.type().equalsString("Lpzbutter/Guard;")) {
                                armed.add(g.owner().asInternalName() + "." + g.name().stringValue());
                                break;
                            }
                for (int i = 0; i < code.size(); i++) {
                    if (!(code.get(i) instanceof java.lang.classfile.instruction.FieldInstruction g) || g.opcode() != java.lang.classfile.Opcode.GETSTATIC) continue;
                    if (g.type().equalsString("Lpzbutter/Guard;") && !(i + 1 < code.size() && code.get(i + 1) instanceof java.lang.classfile.instruction.FieldInstruction next && next.name().equalsString("on"))) continue;
                    String read = g.owner().asInternalName(), rows = rowOfClass.get(read);
                    if (rows == null || read.equals(internal(h)) || armed.contains(read + "." + g.name().stringValue())) continue;
                    if (java.util.Arrays.stream(rows.split(",")).noneMatch(java.util.Arrays.asList(f.after())::contains))
                        missing.add(f.name() + " reads " + read + "." + g.name().stringValue() + " (row " + rows + ")");
                }
            }
        }
        check(missing.isEmpty(), "undeclared orderings: " + missing);
    }

    private static String internal(java.lang.constant.DirectMethodHandleDesc h) {
        String d = h.owner().descriptorString();
        return d.substring(1, d.length() - 1);
    }

    private static java.lang.classfile.ClassModel classModel(Class<?> c) throws java.io.IOException {
        try (var in = c.getResourceAsStream("/" + c.getName().replace('.', '/') + ".class")) {
            return java.lang.classfile.ClassFile.of().parse(in.readAllBytes());
        }
    }

    static void featureInitThrowsGuardOff() {
        Guard already = new Guard("already");
        already.on = true;
        Guard fresh = new Guard("fresh");
        boolean[] third = {false};
        String out = capture(() -> Features.start(java.util.List.of(
            new Features.Feature("first", () -> { }),
            new Features.Feature("second", () -> { fresh.on = true; throw new IllegalStateException("x"); }),
            new Features.Feature("third", () -> third[0] = true))));
        check(third[0], "third ran");
        check(!fresh.on && already.on, "guards");
        check(out.equals("[PZButter] second: init failed: java.lang.IllegalStateException: x" + System.lineSeparator()), "line: " + out);
        already.on = false;
    }

    /** Plan 23 deferred minor: a guard the failed init armed is switched off the way a trip does it, so its trip action runs. */
    static void featureInitFailureRunsTripActions() {
        boolean[] tripped = {false, false};
        Guard armed = new Guard("armed-by-the-init", () -> tripped[0] = true);
        Guard untouched = new Guard("on-before", () -> tripped[1] = true);
        untouched.on = true;
        capture(() -> check(!Features.run("boom", () -> { armed.on = true; throw new IllegalStateException("x"); }), "failed"));
        check(!armed.on && tripped[0], "the trip action runs for the guard this init armed");
        check(untouched.on && !tripped[1], "and for no other");
        untouched.on = false;
    }

    static void featureRunOk() {
        Guard g = new Guard("ok");
        check(Features.run("ok", () -> g.on = true) && g.on, "featureRunOk");
        g.on = false;
    }

    /** Own-vs-own overlaps, as PatchTable.report prints them (filled from the first real run). */
    static final java.util.Set<String> EXPECTED_OVERLAPS = java.util.Set.of(
        "patches: overlap zombie.characters.IsoGameCharacter.setSceneCulled: VpPatches.SceneCulled + ZombiePatches.SceneCulled (both)",
        "patches: overlap zombie.Lua.LuaEventManager.triggerEvent: LuaPatches.TriggerEvent + SquareDeferPatches.Event2 (one)",
        // shaderBinaryCache replaces glCompileShader and glLinkProgram when it holds the program; the probes and the GL-state tracker only observe
        "patches: overlap org.lwjgl.opengl.GL20.glCompileShader: DevPatches.ShaderCompile + ShaderBinaryPatches.Compile (one)",
        "patches: overlap org.lwjgl.opengl.GL20.glLinkProgram: DevPatches.ShaderLink + ShaderBinaryPatches.Link (one)",
        "patches: overlap org.lwjgl.opengl.GL20.glLinkProgram: GlPatches.LinkProgram + ShaderBinaryPatches.Link (one)",
        // the horde crowd's blood pack can replace renderOneLevel_Blood (it is folded into BloodBake); the run-count layer probe only observes
        "patches: overlap zombie.core.skinnedmodel.model.ModelSlotRenderData.performRenderCharacter: GlRestoreBatch.Character + HordeAnimPatches.Character (one)",
        // lootDefer queues the roll in place of fillContainer; devLootTiming's clock only observes
        "patches: overlap zombie.inventory.ItemPickerJava.fillContainer: DevPatches.LootRoll + LootDefer.Fill (one)",
        "patches: overlap zombie.iso.fboRenderChunk.FBORenderCell.renderOneLevel_Blood: ChunkPatches.BloodBake + DevPatches.LayerBlood (one)");

    static void patchTableOverlaps() {
        java.util.List<String> lines = ModCompat.patchReport();
        java.util.Set<String> got = new java.util.TreeSet<>();
        for (String l : lines) if (l.startsWith("patches: overlap ")) got.add(l);
        java.util.Set<String> want = new java.util.TreeSet<>(EXPECTED_OVERLAPS);
        if (SelfTest.lean) want.removeIf(l -> l.contains("DevPatches."));   // the developer probes are not in the player's version
        check(got.equals(want), "overlaps differ, got:\n" + String.join("\n", got));
    }

    static void patchTableCount() {
        java.util.List<String> lines = ModCompat.patchReport();
        String last = lines.get(lines.size() - 1);
        check(last.matches("patches: \\d+ targets \\(\\d+ on, \\d+ off, \\d+ yielded, \\d+ foreign\\), \\d+ overlaps"), "count line: " + last);
        check(last.startsWith("patches: " + ModCompat.ours().size() + " targets"), "N: " + last);
    }

    /** The start-up cost of reading our own patches, in this thread's CPU time: beside the other test JVMs the clock mostly measures waiting. */
    static void patchTableCost() {
        var cpu = java.lang.management.ManagementFactory.getThreadMXBean();
        ModCompat.resetOursForTest();
        long t0 = System.nanoTime(), c0 = cpu.getCurrentThreadCpuTime();
        ModCompat.ours();
        long ms = (cpu.getCurrentThreadCpuTime() - c0) / 1_000_000;
        System.out.println("[test] ModCompat.ours() cold: " + ms + " ms CPU, " + (System.nanoTime() - t0) / 1_000_000 + " ms by the clock");
        check(ms < 250, "ours() cold took " + ms + " ms of CPU time");
    }

    static void keysOfReadsOwnOrOuter() {
        // keysOf reads the holder's own @Uses, else its outer's
        for (Class<?> outer : ModCompat.OUTERS)
            for (Class<?> c : outer.getDeclaredClasses())
                if (c.isAnnotationPresent(me.zed_0xff.zombie_buddy.Patch.class))
                    check(java.util.Arrays.equals(ModCompat.keysOf(c), ModCompat.KEYS.get(outer.getSimpleName() + "." + c.getSimpleName())), "keysOf " + c);
    }

    // A skipping hook that keeps its answer in a Local must write it to the return, or the caller gets null/0/false (R-396: the crowd engine's
    // name cache). A skip with no Local means the default value is the answer.
    static void skippingAValueMethodWritesTheReturn() throws Exception {
        for (Class<?> outer : ModCompat.OUTERS)
            for (Class<?> c : outer.getDeclaredClasses()) {
                me.zed_0xff.zombie_buddy.Patch p = c.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
                if (p == null) continue;
                boolean skips = false, keeps = false, writes = false;
                for (java.lang.reflect.Method m : c.getDeclaredMethods()) {
                    me.zed_0xff.zombie_buddy.Patch.OnEnter en = m.getAnnotation(me.zed_0xff.zombie_buddy.Patch.OnEnter.class);
                    if (en != null && en.skipOn()) {
                        skips = true;
                        for (java.lang.annotation.Annotation[] as : m.getParameterAnnotations())
                            for (java.lang.annotation.Annotation a : as) if (a instanceof me.zed_0xff.zombie_buddy.Patch.Local) keeps = true;
                    }
                    for (java.lang.annotation.Annotation[] as : m.getParameterAnnotations())
                        for (java.lang.annotation.Annotation a : as)
                            if (a instanceof me.zed_0xff.zombie_buddy.Patch.Return r && !r.readOnly()) writes = true;
                }
                if (!skips || !keeps || writes) continue;
                Class<?> target;
                try { target = Class.forName(p.className(), false, ArchTest.class.getClassLoader()); }
                catch (ClassNotFoundException e) { continue; }   // another mod's class, not on the test classpath
                for (java.lang.reflect.Method m : target.getDeclaredMethods())
                    if (m.getName().equals(p.methodName()))
                        check(m.getReturnType() == void.class, c.getName() + " skips " + m + " and sets no return value");
            }
    }

    static void outersCoverEveryPatchFile() throws Exception {
        java.nio.file.Path dir = java.nio.file.Path.of(ModCompat.class.getResource("ModCompat.class").toURI()).getParent();
        java.util.Set<Class<?>> outers = new java.util.HashSet<>(java.util.Arrays.asList(ModCompat.OUTERS));
        try (java.util.stream.Stream<java.nio.file.Path> files = java.nio.file.Files.walk(dir)) {   // subpackages (horde) too: none escapes OUTERS
            for (java.nio.file.Path f : (Iterable<java.nio.file.Path>) files::iterator) {
                String n = f.getFileName().toString();
                if (!n.endsWith(".class") || n.contains("$")) continue;
                if (!sourceNames().contains(n.replace(".class", ".java"))) continue;   // test classes share the directory
                String rel = dir.relativize(f).toString().replace(java.io.File.separatorChar, '.');
                Class<?> c = Class.forName("pzbutter." + rel.substring(0, rel.length() - 6), false, ModCompat.class.getClassLoader());
                for (Class<?> nested : c.getDeclaredClasses())
                    if (nested.isAnnotationPresent(me.zed_0xff.zombie_buddy.Patch.class))
                        check(outers.contains(c), n + " has a @Patch holder but is not in ModCompat.OUTERS");
            }
        }
    }

    static ModCompat.Target target(String where) {
        for (ModCompat.Target t : ModCompat.ours()) if (t.where().equals(where)) return t;
        throw new AssertionError("no target " + where);
    }

    static void targetModes() {
        ModCompat.Target skip = target("ZombiePatches.ForwardDirection");
        check(skip.mode().equals("skip") && skip.replaces(), "ForwardDirection " + skip);
        ModCompat.Target exit = target("DeliveryPatches.SpriteNotify");
        check(exit.mode().equals("exit") && !exit.replaces(), "SpriteNotify " + exit);
        java.util.Set<String> modes = java.util.Set.of("replace", "skip", "enter", "exit", "enter+exit");
        for (ModCompat.Target t : ModCompat.ours()) {
            check(modes.contains(t.mode()), "mode of " + t);
            check(!t.owner().isEmpty(), "owner of " + t);
        }
    }

    static void deliveryWrongThreadIsNoop() throws Exception {
        Thread old = PresentLog.renderThread;
        boolean guardWas = PresentLog.guard.on;
        Thread other = new Thread(() -> { try { Thread.sleep(2000); } catch (InterruptedException e) { } });
        other.setDaemon(true);
        other.start();
        try {
            PresentLog.renderThread = other;
            PresentLog.guard.on = true;
            long before = PresentLog.lastSwapNs;
            DeliveryPatches.onSwapEnd();   // called from the test thread: not the render thread
            check(PresentLog.lastSwapNs == before, "deliveryWrongThreadIsNoop");
        } finally { PresentLog.renderThread = old; PresentLog.guard.on = guardWas; other.interrupt(); }
    }

    static void armReadsItsKey() {
        SelfTest.load("enabled=true\ncursorLatch=true\n");
        Guard g = new Guard("cursorLatch");
        check(g.arm() && g.on, "arm reads the key");
        Settings.force(java.util.List.of("cursorLatch"));
        check(!g.arm() && !g.on, "arm after force");
        SelfTest.load("enabled=true\n");
    }

    static void armRejectsNonKey() {
        boolean threw = false;
        try { new Guard("frame caps").arm(); } catch (AssertionError e) { threw = true; }
        check(threw, "armRejectsNonKey");
    }

    /** Guard.auto waits for armAll (ModCompat may still take keys back), then reads its key when it is built. */
    static void autoGuards() {
        SelfTest.load("enabled=true\ncursorLatch=true\n");
        var all = java.util.List.copyOf(Guard.ALL);
        var on = all.stream().filter(g -> g.on).toList();
        try {
            Guard early = Guard.auto("cursorLatch"), held = new Guard("cursorLatch");
            check(!early.on, "built before armAll: waits");
            Guard.armAll();
            check(early.on && !held.on, "armAll switches on the auto guard and leaves the held one");
            check(Guard.auto("cursorLatch").on, "built after armAll: on at once");
            Guard[] inside = new Guard[1];
            capture(() -> Features.run("boom", () -> { inside[0] = Guard.auto("cursorLatch"); throw new IllegalStateException("x"); }));
            check(inside[0].on, "a failing init leaves the guard of a class it only loaded");
            Settings.force(java.util.List.of("cursorLatch"));
            check(!Guard.auto("cursorLatch").on, "a key another mod took back stays off");
        } finally {
            Guard.notReady();
            for (Guard g : all) if (!on.contains(g)) g.on = false;
            Guard.ALL.retainAll(all);
            SelfTest.load("enabled=true\n");
        }
    }

    static void offGuardSaysRepeatedFailures() {
        Guard g = new Guard("counts only");
        String out = capture(() -> { for (int i = 0; i < 12; i++) g.fail(new RuntimeException("e")); });
        check(out.equals("[PZButter] counts only: repeated failures: java.lang.RuntimeException: e" + System.lineSeparator()), "one line, not silence: " + out);
        Guard.ALL.remove(g);
    }

    static void chunkPacerLineIgnoresLocale() {
        Locale old = Locale.getDefault();
        Locale.setDefault(Locale.GERMANY);
        try { check(ChunkPacer.drain().contains("mean 0.00 ms"), "chunkPacerLineIgnoresLocale: " + ChunkPacer.drain()); }
        finally { Locale.setDefault(old); }
    }

    static void emptyBlockHasNoBlankLine() {
        check(LogSink.block("# 1", java.util.List.of()).equals("# 1"), "empty block");
        check(LogSink.block("# 1", java.util.List.of("a", "b")).equals("# 1\na\nb"), "block");
    }

    static void stateRules() {
        SelfTest.load("enabled=true\ninputLatch=true\nkeyboardFresh=false\n");
        ModCompat.Target on = new ModCompat.Target("a.B", "m", true, "H.On", "skip", "inputLatch");
        ModCompat.Target off = new ModCompat.Target("a.B", "n", false, "H.Off", "enter", "reflexSleep");
        ModCompat.Target yielded = new ModCompat.Target("a.B", "o", false, "H.Yielded", "enter", "frameStartGate");
        ModCompat.Target foreign = new ModCompat.Target("c.D", "p", true, "H.Foreign", "skip", "driveTrace");
        ModCompat.Target theirs = new ModCompat.Target("c.D", "p", true, "x.jar");
        Settings.force(java.util.List.of("frameStartGate"));
        java.util.List<ModCompat.Target> none = java.util.List.of();
        check(ModCompat.patchState(on, none).equals("on"), "on " + ModCompat.patchState(on, none));
        check(ModCompat.patchState(off, none).equals("off"), "off");
        check(ModCompat.patchState(yielded, none).equals("yielded"), "yielded");
        check(ModCompat.patchState(foreign, java.util.List.of(theirs)).equals("foreign"), "foreign");
        SelfTest.load("enabled=true\n");
    }

    static void tableLineFormat() {
        SelfTest.load("enabled=true\ninputLatch=true\n");
        ModCompat.Target t = new ModCompat.Target("zombie.Foo", "bar", true, "H.X", "skip", "inputLatch");
        check(ModCompat.patchTable(java.util.List.of(t), java.util.List.of()).equals(java.util.List.of("patch: zombie.Foo.bar | skip | inputLatch | on")), "line");
        SelfTest.load("enabled=true\n");
    }

    /** C-247: ZbAccess is the single adapter reflecting on ZombieBuddy internal classes/fields. */
    static void zbAccessSingleOwner() throws Exception {
        java.nio.file.Path src = java.nio.file.Path.of("src", "pzbutter");
        if (!java.nio.file.Files.isDirectory(src)) return;
        java.util.List<String> bad = new java.util.ArrayList<>();
        try (var s = java.nio.file.Files.walk(src)) {
            for (java.nio.file.Path p : s.filter(x -> x.toString().endsWith(".java")).toList()) {
                if (p.getFileName().toString().equals("ZbAccess.java") || p.getFileName().toString().equals("ZbTransform.java")) continue;   // ZbTransform names the ZombieBuddy classes it patches (bytecode sites, no reflection)
                String text = java.nio.file.Files.readString(p);
                if (text.contains("\"me.zed_0xff.zombie_buddy.")
                        || text.contains("Class.forName(\"me.zed_0xff.zombie_buddy.")
                        || text.contains("zombie_buddy.Loader.class.getDeclared")
                        || text.contains("zombie_buddy.ZBSVerifier.class.getDeclared")
                        || text.contains("zombie_buddy.ZBSVerifier.class.getMethod(")) {
                    bad.add(src.relativize(p).toString());
                }
            }
        }
        check(bad.isEmpty(), "ZombieBuddy reflection outside ZbAccess: " + bad);
    }

    /** Log.say adds the prefix itself: a caller that adds Log.PREFIX too printed "[PZButter] [PZButter]" (the coordinators did). */
    static void noDoublePrefix() throws Exception {
        java.nio.file.Path src = java.nio.file.Path.of("src", "pzbutter");
        if (!java.nio.file.Files.isDirectory(src)) return;
        java.util.List<String> bad = new java.util.ArrayList<>();
        try (var s = java.nio.file.Files.walk(src)) {
            for (java.nio.file.Path p : s.filter(x -> x.toString().endsWith(".java")).toList())
                if (java.nio.file.Files.readString(p).contains("Log.say(Log.PREFIX")) bad.add(src.relativize(p).toString());
        }
        check(bad.isEmpty(), "Log.say(Log.PREFIX ...) doubles the prefix: " + bad);
    }

    static void rawgetOnlyObjectOverload() throws Exception {
        ModCompat.Target t = target("LuaPatches.Rawget");
        check(t.className().equals("se.krka.kahlua.j2se.KahluaTableImpl") && t.methodName().equals("rawget"), "target " + t);
        me.zed_0xff.zombie_buddy.Patch p = LuaPatches.Rawget.class.getAnnotation(me.zed_0xff.zombie_buddy.Patch.class);
        check(p.strictMatch(), "rawget holder must set strictMatch (rawget(int) is another overload)");
        java.lang.reflect.Method exit = LuaPatches.Rawget.class.getMethod("exit", Object.class, Object.class, Object.class);
        check(exit.getParameterTypes()[1] == Object.class, "argument 0 binds as Object");
    }

    /** Arch Task 4 (Review Focus 7): the coordination tables name only real Keys and never force a Key off for one side while another row needs it (replaces tools/compat_check.py). */
    static void coordTablesConsistent() {
        java.util.function.BiConsumer<String, String> known = (who, k) -> { assert k.startsWith("mod:") || Keys.BY_NAME.containsKey(k) : who + ": unknown key " + k; };
        java.util.Map<String, java.util.Set<ChadCoord.Side>> sides = new java.util.HashMap<>();
        java.util.Set<String> parts = new java.util.HashSet<>();
        for (ChadCoord.Row r : ChadCoord.TABLE) {
            parts.add(r.part());
            for (String k : r.ourKeys()) { known.accept("ChadCoord " + r.part(), k); sides.computeIfAbsent(k, x -> new java.util.HashSet<>()).add(r.winner()); }
        }
        for (var e : sides.entrySet())
            assert !(e.getValue().contains(ChadCoord.Side.CHAD) && e.getValue().contains(ChadCoord.Side.PZB)) : "key " + e.getKey() + " is forced off by a CHAD row and needed by a PZB row";
        for (ChadCoord.Row r : ChadCoord.TABLE)
            assert r.winner() != ChadCoord.Side.KEEP || !ChadCoord.WHY.getOrDefault(r.part(), "").isBlank() : "both run without a reason: " + r.part();
        for (var e : ChadCoord.HOLDER_PARTS.entrySet())
            for (String p : e.getValue()) assert parts.contains(p) : "HOLDER_PARTS " + e.getKey() + ": unknown part " + p;
        assert LugliCoord.TABLE.size() == 27 : "LugliCoord rows " + LugliCoord.TABLE.size();
        for (LugliCoord.Row r : LugliCoord.TABLE) {
            assert r.ourKeys().stream().distinct().count() == r.ourKeys().size() : r.lugliProp() + ": duplicate key";
            for (String k : r.ourKeys()) known.accept("LugliCoord " + r.lugliProp(), k);
        }
        for (String k : LuajitCoord.YIELD) known.accept("LuajitCoord.YIELD", k);
        for (String k : LuajitCoord.INSTRUMENTS) known.accept("LuajitCoord.INSTRUMENTS", k);
    }

    public static void run() throws Exception {
        zbAccessSingleOwner();
        noDoublePrefix();
        coordTablesConsistent();
        stateRules();
        tableLineFormat();
        rawgetOnlyObjectOverload();
        chunkPacerLineIgnoresLocale();
        emptyBlockHasNoBlankLine();
        armReadsItsKey();
        armRejectsNonKey();
        autoGuards();
        offGuardSaysRepeatedFailures();
        deliveryWrongThreadIsNoop();
        targetModes();
        keysOfReadsOwnOrOuter();
        outersCoverEveryPatchFile();
        skippingAValueMethodWritesTheReturn();
        patchTableOverlaps();
        patchTableCount();
        patchTableCost();
        featuresAfter();
        featuresReadsDeclared();
        featureInitThrowsGuardOff();
        featureRunOk();
        featureInitFailureRunsTripActions();
        templateGolden();
        upgradeGolden();
        keysDerivedSets();
        everyReadKeyIsDeclared();
        keySetsOnlyNameTemplateKeys();
        forcedAnswers();
        onTripOnce();
        onTripNotWhenOff();
        onTripThrowsIsSwallowed();
        batchBailIsNoFailure();
        rearmCountsAgain();
        guardRegistered();
        threadsMain();
        threadsUnset();
        threadsAssert();
        fmtValues();
        fmtIgnoresDefaultLocale();
        appendWrites();
        dirsPaths();
        cacheDirFollowed();
        logSay();
        logLine();
        logFmtIgnoresDefaultLocale();
        guardTripLine();
    }
}
