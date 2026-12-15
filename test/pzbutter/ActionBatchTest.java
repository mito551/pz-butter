package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.instruction.InvokeInstruction;
import java.util.ArrayList;
import java.util.List;

/** K9 actionEvalParallel: queue, flush order, stamping, bail-outs, dev check, and the five class rewrites on the real bytes. */
final class ActionBatchTest {
    private ActionBatchTest() {}

    /** Zombie i is an int[]{i}; context i is an Object[]{i}. i%7==3 bails, i%7==4 throws, i%7==5 is refused at queue time. */
    static final class Fake implements ActionBatch.Access {
        final List<String> log = java.util.Collections.synchronizedList(new ArrayList<>());
        final List<String> rest = new ArrayList<>();
        boolean sameResult = true;
        @Override public Object context(Object z) { int i = ((int[]) z)[0]; return i % 7 == 5 ? null : ctxs.computeIfAbsent(i, k -> new Object[] {k}); }
        @Override public void eval(Object c) {
            int i = (Integer) ((Object[]) c)[0];
            if (i % 7 == 3) PostBatch.hazard();
            if (i % 7 == 4) throw new IllegalStateException("boom");
            log.add("eval " + i);
        }
        @Override public void rest(Object z) {
            int i = ((int[]) z)[0];
            rest.add(i + (ActionBatch.stamped(ctxs.get(i)) ? ":stamped" : ":stock"));
        }
        final java.util.Map<Integer, Object> ctxs = new java.util.HashMap<>();
        @Override public void keep(Object c, int slot) { }
        @Override public boolean sameAsKept(Object c, int slot) { return sameResult; }
        @Override public void ensure(int n) { }
        // K10
        @Override public void restA(Object z) { rest.add(((int[]) z)[0] + (ActionBatch.stamped(ctxs.get(((int[]) z)[0])) ? ":A-stamped" : ":A-stock")); }
        @Override public void anim(Object z) {
            int i = ((int[]) z)[0];
            String where = PostBatch.inTask() ? "worker" : "game";
            log.add("anim " + i + " " + where);
            if (i % 6 == 2 && PostBatch.inTask()) throw new IllegalStateException("anim boom");
            if (PostBatch.inTask()) ActionBatch.captureEvent(z, "layer", "track", "ev" + i + "a");
            if (PostBatch.inTask()) ActionBatch.captureEvent(z, "layer", "track", "ev" + i + "b");
        }
        @Override public void restB(Object z) { rest.add(((int[]) z)[0] + ":B"); }
        @Override public void tail(Object z) { if (z == null) { emptyTails++; return; } tails.add(((int[]) z)[0]); }
        int emptyTails;
        final List<Integer> tails = java.util.Collections.synchronizedList(new ArrayList<>());
        @Override public boolean armed(Object z) { return ((int[]) z)[0] % 6 != 1; }
        @Override public void snapshot(Object z) { snaps.add(((int[]) z)[0]); }
        final List<Integer> snaps = new ArrayList<>();
        @Override public void dispatch(Object[] e) { rest.add(((int[]) e[0])[0] + ":" + e[3]); }
    }

    static void run() throws Exception {
        branchOverCut();
        pureSetUsesSlotKeys();
        everyUnsafeAnimationValueIsSnapshotted();
        corpseTargetStaysOnTheGameThread();
        guardedValuesNeedTheirGuards();
        guardRewrites();
        everyRuleValueIsRunnable();
        batch();
        animator(false);
        animator(true);   // animatorPipeline: the same order and the same results
        rewrites();
        System.out.println("ActionBatchTest ok");
    }

    /** Slot keys are lower case (AnimationVariableSlot's constructor), whatever the registration wrote. In game (2026-11-29) a pure
     * "AttackOutcome" was refused as "attackoutcome": the animator switched itself off, and the evaluation bailed 98 % of zombies. */
    static void pureSetUsesSlotKeys() {
        ActionBatch.pureForTest(null);
        java.util.Set<String> pure = ActionBatch.pure();
        assert pure.contains("attackoutcome") : "a plain read, looked up by the slot's key";
        // plain field getters declared outside the registering class: in game they bailed the evaluation (bonfloor most of all)
        assert pure.contains("bonfloor") && pure.contains("bknockeddown") : "two field reads";
        for (String k : new String[] {"bmovingnetwork", "idle", "realstate", "reanimatetimer", "previousstate", "stateeventdelaytimer", "bbeinggrappled", "sharedgrappleanimnode"})
            assert pure.contains(k) : "traced: writes nothing: " + k;
        // the transition-rule values whose reading writes game data: the evaluation must keep bailing on these
        for (String k : new String[] {"activeanimfinishing", "battack", "beatbodytarget", "bgetupfromcrawl", "bhastarget", "blunge", "bthump", "bundervehicle", "isfacingtarget", "turndirection"})
            assert !pure.contains(k) : "reading it writes: " + k;
        for (String k : pure) assert k.equals(k.toLowerCase(java.util.Locale.ROOT).trim()) : "not a slot key: " + k;
        assert !pure.contains("bhastarget") && !pure.contains("shouldsprint") : "the two that set the target stay refused";
    }

    /** Every callback value the zombie animation files name is either a plain read or read on the game thread before the batch:
     * anything else ends an animator task. From the installed game, so a game update that adds one fails the build. */
    static void everyUnsafeAnimationValueIsSnapshotted() throws Exception {
        String game = System.getProperty("pz.game");
        java.util.Set<String> registered = new java.util.HashSet<>();
        try (var jar = new java.util.jar.JarFile(game + "/projectzomboid.jar")) {
            for (var entry : java.util.Collections.list(jar.entries())) {
                if (!entry.getName().startsWith("zombie/") || !entry.getName().endsWith(".class")) continue;
                for (var m : java.lang.classfile.ClassFile.of().parse(jar.getInputStream(entry).readAllBytes()).methods()) {
                    if (m.code().isEmpty()) continue;
                    String key = null;
                    for (var e : m.code().get()) {
                        if (e instanceof java.lang.classfile.instruction.ConstantInstruction.LoadConstantInstruction l
                                && l.constantEntry() instanceof java.lang.classfile.constantpool.StringEntry s) { if (key == null) key = s.stringValue(); }
                        else if (e instanceof java.lang.classfile.instruction.InvokeInstruction i
                                && (i.name().equalsString("setVariable") || i.name().equalsString("setSlot"))) {
                            String d = i.type().stringValue();
                            if (key != null && d.startsWith("(Ljava/lang/String;") && (d.contains("Callback") || d.contains("Supplier") || d.contains("Getter")))
                                registered.add(key.toLowerCase(java.util.Locale.ROOT));
                            key = null;
                        }
                    }
                }
            }
        }
        var word = java.util.regex.Pattern.compile(">\\s*([A-Za-z_][A-Za-z0-9_.]*)\\s*<|=\"([A-Za-z_][A-Za-z0-9_.]*)\"");
        java.util.Set<String> named = new java.util.TreeSet<>();
        java.util.Map<String, java.util.Set<String>> states = new java.util.HashMap<>();   // word -> "set/state" dirs
        for (String set : new String[] {"zombie", "zombie-crawler"})
            try (var files = java.nio.file.Files.walk(java.nio.file.Path.of(game, "media", "AnimSets", set))) {
                for (var p : files.filter(x -> x.toString().endsWith(".xml")).toList()) {
                    var m = word.matcher(java.nio.file.Files.readString(p));
                    while (m.find()) {
                        String k = (m.group(1) != null ? m.group(1) : m.group(2)).toLowerCase(java.util.Locale.ROOT);
                        named.add(k);
                        states.computeIfAbsent(k, x -> new java.util.TreeSet<>()).add(set + "/" + p.getParent().getFileName());
                    }
                }
            }
        named.retainAll(registered);
        assert named.size() > 20 : "the scan found the callbacks: " + named;
        named.removeAll(ActionBatch.pure());
        // reading these writes game data (a target, a skin, vehicle and pool state): never pre-read for every zombie
        java.util.Set<String> pre = new java.util.HashSet<>();
        for (String k : ActionBatch.SNAP_KEYS) pre.add(k.toLowerCase(java.util.Locale.ROOT));
        for (String k : new String[] {"battack", "bbeingsteppedon", "bgetupfromcrawl", "bpassengerexposed", "bundervehicle", "turndirection"})
            assert !pre.contains(k) : k + " is not a plain read and is pre-read";
        for (String k : new String[] {"canragdoll", "useragdollvehiclecollision"}) assert pre.contains(k) : k + " creates objects when read and is not pre-read";
        named.removeAll(pre);
        // what is neither plain nor pre-read may only be named by states whose animator stays on the game thread
        for (String k : named)
            for (String dir : states.get(k)) {
                String[] d = dir.split("/");
                assert !ActionBatch.animatesOnWorker(d[0].equals("zombie-crawler"), d[1]) : k + " is read in " + dir + ", which animates on a worker";
            }
        assert ActionBatch.animatesOnWorker(false, "idle") && ActionBatch.animatesOnWorker(false, "walktoward") && ActionBatch.animatesOnWorker(false, "lunge");
    }

    /** A guarded value runs on a task only with every guard in place, and never on an animator task's word. */
    static void guardedValuesNeedTheirGuards() throws Exception {
        for (String k : ActionGuards.GUARDED) assert !ActionBatch.pure().contains(k) : k + " must not count as a plain read: the animator would run it unguarded";
        Boolean was = ActionGuards.ready;
        try {
            ActionGuards.ready = false;
            assert !ActionBatch.mayRun("battack") && ActionBatch.mayRun("idle") : "without the guards only plain reads run";
            ActionGuards.ready = true;
            for (String k : ActionGuards.GUARDED) assert ActionBatch.mayRun(k) : k;
            assert !ActionBatch.mayRun("nosuchvalue") : "an unknown value stays refused";
        } finally { ActionGuards.ready = was; }
    }

    /** The game's own zombie transition rules: every registered value they name is a plain read or a guarded one. */
    static void everyRuleValueIsRunnable() throws Exception {
        String game = System.getProperty("pz.game");
        var registered = new java.util.HashSet<String>();
        for (String c : new String[] {"zombie/characters/IsoGameCharacter", "zombie/characters/IsoZombie"})
            for (String k : CallbackPurity.classify(FastTest.bytes(c + ".class")).keySet()) registered.add(k.toLowerCase(java.util.Locale.ROOT).trim());
        var word = java.util.regex.Pattern.compile(">\\s*([A-Za-z_][A-Za-z0-9_.]*)\\s*<|=\"([A-Za-z_][A-Za-z0-9_.]*)\"");
        var left = new java.util.TreeSet<String>();
        for (String set : new String[] {"zombie", "zombie-crawler"}) {
            var dir = java.nio.file.Path.of(game, "media", "actiongroups", set);
            if (!java.nio.file.Files.isDirectory(dir)) continue;
            try (var files = java.nio.file.Files.walk(dir)) {
                for (var p : files.filter(x -> x.toString().endsWith(".xml")).toList()) {
                    var m = word.matcher(java.nio.file.Files.readString(p));
                    while (m.find()) {
                        String k = (m.group(1) != null ? m.group(1) : m.group(2)).toLowerCase(java.util.Locale.ROOT);
                        if (registered.contains(k)) left.add(k);
                    }
                }
            }
        }
        assert left.size() > 20 : "the scan found the rules: " + left;
        left.removeAll(ActionBatch.pure());
        assert left.equals(new java.util.TreeSet<>(ActionGuards.GUARDED)) : "refused values without a guard (or guards for nothing): " + left;
    }

    /** The transformer lists a rewrite when it hands out the bytes; a rejected retransform means the JVM never took them. */
    static void rejectedRetransformIsNotApplied() {
        String cls = "test/Rejected", id = "actionEvalParallel|" + cls, other = "actionEvalParallel|test/Taken";
        FastTransform.applied.add(id);
        FastTransform.applied.add(other);
        try {
            FastTransform.rejected("actionEvalParallel", cls, new UnsupportedOperationException("schema"));
            assert !FastTransform.applied.contains(id) : "a gate reading applied would run without its hooks";
            assert FastTransform.applied.contains(other) : "other classes stay";
        } finally {
            FastTransform.applied.remove(id);
            FastTransform.applied.remove(other);
            FastTransform.mark("actionEvalParallel", cls, "on");
        }
    }

    static void guardRewrites() {
        rejectedRetransformIsNotApplied();
        var cl = ClassLoader.getSystemClassLoader();
        guarded(ActionGuards.zombie(FastTest.bytes(ActionGuards.ZOMBIE + ".class"), cl), "setTarget", "updateEatBodyTarget");
        guarded(ActionGuards.movingObject(FastTest.bytes(ActionGuards.MOVING + ".class"), cl), "setThumpTarget");
        guarded(ActionGuards.vehicle(FastTest.bytes(ActionGuards.VEHICLE + ".class"), cl), "testCollisionWithCharacter", "getPoly", "getPolyPlusRadius");
        skinningGuard(ActionGuards.animationPlayer(FastTest.bytes(ActionGuards.PLAYER + ".class"), cl));
        // every lungeTimer write inside a callback is behind the comparison
        int timers = 0;
        for (var m : java.lang.classfile.ClassFile.of().parse(ActionGuards.zombie(FastTest.bytes(ActionGuards.ZOMBIE + ".class"), cl)).methods()) {
            if (m.code().isEmpty() || !m.methodName().stringValue().startsWith("lambda$registerVariableCallbacks$")) continue;
            boolean hazard = false;
            for (var e : m.code().get().elementList()) {
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i) hazard = i.name().equalsString("hazard");
                if (e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.PUTFIELD
                        && !f.owner().asInternalName().equals("zombie/iso/Vector2")) {   // turnDirection's scratch vector, checked below
                    assert f.name().equalsString("lungeTimer") : "a callback writes a field without a guard: " + f.name().stringValue();
                    assert hazard : "unguarded timer write";
                    timers++;
                }
            }
        }
        assert timers >= 1 : "blunge resets the lunge timer";
        // the vectors the guarded values write into are per thread whenever frame workers run
        String lists = "";
        try (var in = ActionBatch.class.getResourceAsStream("workers-3d39148846.txt")) {
            lists = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) { throw new AssertionError(e); }
        for (String v : new String[] {"IsoZombie tempo ", "IsoZombie tempo2 ", "IsoGameCharacter tempo "})
            assert lists.contains("zombie/characters/" + v) : v + "is not a per-thread vector";
        assert ActionGuards.zombie(FastTest.bytes("zombie/GameWindow.class"), cl) == null : "another class";
    }

    /** AnimationPlayer.isReady() calls initSkinningData() every time: only a real change may bail, so the guard sits at the
     * two writes. The pooled replacement body skips them and needs its own; the game thread initialises before the animator. */
    private static void skinningGuard(byte[] out) {
        assert out != null && ZombieMemoTest.verified(out) : "rewritten and verifies: initSkinningData";
        int writes = 0;
        for (var m : java.lang.classfile.ClassFile.of().parse(out).methods()) {
            if (!m.methodName().equalsString("initSkinningData") || m.code().isEmpty()) continue;
            String last = null;
            boolean called = false;
            for (var e : m.code().get().elementList()) {
                if (e instanceof java.lang.classfile.instruction.InvokeInstruction i) {
                    assert called || !i.name().equalsString("hazard") : "a guard before the early returns bails on every isReady()";
                    called = true;
                    last = i.name().stringValue();
                }
                if (e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.PUTFIELD
                        && f.name().equalsString("skinningData")) {
                    assert "hazard".equals(last) : "unguarded skinningData write after " + last;
                    last = null;
                    writes++;
                }
            }
        }
        assert writes == 2 : "skinningData writes: " + writes;
        var pooled = calls("pzbutter/ModelPatches", "initSkinning");
        assert pooled.indexOf("hazard") >= 0 && pooled.indexOf("hazard") < pooled.indexOf("set") : "pooled body writes unguarded: " + pooled;
        assert calls("pzbutter/ActionBatch$Real", "snapshot").contains("isReady") : "the animator's models are initialised on the game thread";
    }

    private static java.util.List<String> calls(String cls, String method) {
        var names = new java.util.ArrayList<String>();
        for (var m : java.lang.classfile.ClassFile.of().parse(FastTest.bytes(cls + ".class")).methods())
            if (m.methodName().equalsString(method) && m.code().isPresent())
                for (var e : m.code().get().elementList())
                    if (e instanceof java.lang.classfile.instruction.InvokeInstruction i) names.add(i.name().stringValue());
        return names;
    }

    private static void guarded(byte[] out, String... methods) {
        assert out != null && ZombieMemoTest.verified(out) : "rewritten and verifies: " + methods[0];
        for (String name : methods) {
            int found = 0;
            for (var m : java.lang.classfile.ClassFile.of().parse(out).methods()) {
                if (!m.methodName().equalsString(name) || m.code().isEmpty()) continue;
                found++;
                // the guard comes before the method's first call or write
                String first = null;
                for (var e : m.code().get().elementList()) {
                    if (e instanceof java.lang.classfile.instruction.InvokeInstruction i) { first = i.name().stringValue(); break; }
                    if (e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.PUTFIELD) { first = "write"; break; }
                }
                assert "hazard".equals(first) : name + " starts with " + first;
            }
            assert found > 0 : "no " + name;
        }
    }

    static void corpseTargetStaysOnTheGameThread() throws Exception {
        var field = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
        field.setAccessible(true);
        var allocate = field.get(null).getClass().getMethod("allocateInstance", Class.class);
        var target = (zombie.characters.IsoZombie) allocate.invoke(field.get(null), zombie.characters.IsoZombie.class);
        assert !ActionBatch.targetReadWrites(null) && !ActionBatch.targetReadWrites(target) : "a live target is a plain read";
        target.reanimatedCorpse = target;
        assert ActionBatch.targetReadWrites(target) : "reading bHasTarget with this target calls setTarget(null)";
    }

    /** C-324: a branch over a cut point makes the range unsafe to split (its target would be unbound in the piece). */
    static void branchOverCut() throws Exception {
        byte[] cls = ClassFile.of().build(java.lang.constant.ClassDesc.of("t.Branchy"), cb -> cb.withMethod("m", java.lang.constant.MethodTypeDesc.of(java.lang.constant.ConstantDescs.CD_void), ClassFile.ACC_STATIC,
            mb -> mb.withCode(code -> {
                java.lang.classfile.Label skip = code.newLabel();
                code.iconst_0().ifeq(skip).nop().labelBinding(skip).return_();
            })));
        var m = ClassFile.of().parse(cls).methods().get(0);
        List<java.lang.classfile.CodeElement> els = m.code().get().elementList();
        int nop = -1;
        for (int i = 0; i < els.size(); i++) if (els.get(i) instanceof java.lang.classfile.instruction.NopInstruction) nop = i;
        assert nop > 0;
        assert ActionRewrites.closed(els, 0, els.size()) : "whole body: every target bound inside";
        assert !ActionRewrites.closed(els, 0, nop + 1) : "cut between the branch and its label: refused";
    }

    static void batch() throws Exception {
        LuaGate.resetForTest(); LuaGate.guard.on = true; LuaGate.claim();
        FrameBatch.start(4);
        boolean wasDev = ActionBatch.dev;
        try {
            ActionBatch.dev = false;
            Fake f = new Fake();
            ActionBatch.access = f;
            ActionBatch.collecting = false;
            assert !ActionBatch.queue(new int[] {0}) : "nothing is queued outside a bucket loop";
            ActionBatch.collecting = true;
            int n = 30;
            int queued = 0;
            for (int i = 0; i < n; i++) {
                int[] z = {i};
                Object c = f.context(z);   // the test thread is not the game thread, so the queue is filled by the seam (queue() itself is main-thread only)
                if (c != null) { ActionBatch.queueForTest(z, c); queued++; }
            }
            assert queued == n - 4 : "zombies 5, 12, 19, 26 are refused: " + queued;
            ActionBatch.flush();
            assert f.rest.size() == queued : "every queued zombie gets its second part: " + f.rest;
            assert f.tails.size() == queued && f.tails.equals(new ArrayList<>(new java.util.TreeSet<>(f.tails))) : "every queued zombie's tail runs after its second part, in queue order: " + f.tails;
            List<Integer> order = new ArrayList<>();
            for (String r : f.rest) order.add(Integer.parseInt(r.substring(0, r.indexOf(':'))));
            for (int i = 1; i < order.size(); i++) assert order.get(i) > order.get(i - 1) : "queue order";
            for (String r : f.rest) {
                int i = Integer.parseInt(r.substring(0, r.indexOf(':')));
                boolean stamped = r.endsWith(":stamped");
                assert stamped == (i % 7 != 3 && i % 7 != 4) : "only a worker-evaluated context is stamped: " + r;
            }
            assert !ActionBatch.stamped(f.ctxs.get(0)) : "a stamp is consumed";
            assert ActionBatch.queuedForTest() == 0;
        } finally { ActionBatch.access = null; ActionBatch.collecting = false; ActionBatch.dev = wasDev; FrameBatch.stopForTest(); LuaGate.resetForTest(); }
    }

    static void animator(boolean pipe) throws Exception {
        ActionBatch.animFailed = 0;
        ActionBatch.pipeOn = pipe;
        LuaGate.resetForTest(); LuaGate.guard.on = true; LuaGate.claim();
        FrameBatch.start(4);
        boolean wasDev = ActionBatch.dev, wasAnim = ActionBatch.animGuard.on;
        try {
            ActionBatch.dev = false;
            ActionBatch.animGuard.on = true;
            Fake f = new Fake();
            ActionBatch.access = f;
            ActionBatch.collecting = true;
            int n = 18;
            for (int i = 0; i < n; i++) { int[] z = {i}; Object c = f.context(z); if (c != null) ActionBatch.queueForTest(z, c); }
            int queued = ActionBatch.queuedForTest();
            ActionBatch.flush();
            // per zombie, in queue order: A, then (events replayed) and B; a failed task has no B; a zombie that is not armed runs its animator inline
            int lastIdx = -1;
            java.util.Map<Integer, List<String>> by = new java.util.TreeMap<>();
            for (String r : f.rest) by.computeIfAbsent(Integer.parseInt(r.substring(0, r.indexOf(':'))), k -> new ArrayList<>()).add(r.substring(r.indexOf(':') + 1));
            for (var e : by.entrySet()) {
                int i = e.getKey();
                List<String> got = e.getValue();
                assert got.get(0).startsWith("A-") : "the first piece first: " + i + " " + got;
                if (i % 6 == 2) assert got.equals(List.of(got.get(0))) : "a failed task skips the last piece and replays nothing: " + i + " " + got;
                else if (i % 6 == 1) assert got.size() == 2 && got.get(1).equals("B") : "an unarmed zombie runs its animator itself: " + i + " " + got;
                else assert got.size() == 4 && got.get(1).equals("ev" + i + "a") && got.get(2).equals("ev" + i + "b") && got.get(3).equals("B") : "events replayed in order before the last piece: " + i + " " + got;
            }
            List<Integer> order = new ArrayList<>(by.keySet());
            for (int i = 1; i < order.size(); i++) lastIdx = order.get(i) > order.get(i - 1) ? order.get(i) : -2;
            assert lastIdx != -2 : "queue order";
            assert f.log.contains("anim 0 worker") && f.log.contains("anim 1 game") : f.log;
            assert f.snaps.contains(0) && !f.snaps.contains(1) : "only armed zombies are snapshotted: " + f.snaps;
            assert ActionBatch.SNAP.isEmpty() : "snapshots are dropped";
            assert f.tails.size() == queued : "the tails of all queued zombies, failed or not: " + f.tails.size() + " " + queued;
            assert f.emptyTails == 0 : "the tails run once, not again on the emptied queue: " + f.emptyTails;
            assert ActionBatch.animFailed == 3 : "zombies 2, 8, 14: " + ActionBatch.animFailed;
        } finally { ActionBatch.access = null; ActionBatch.collecting = false; ActionBatch.dev = wasDev; ActionBatch.animGuard.on = wasAnim; ActionBatch.pipeOn = false; FrameBatch.stopForTest(); LuaGate.resetForTest(); }
    }

    /** Every call the rewrite put into a class to one of our own classes resolves to a real public static method with that exact descriptor. */
    static void resolves(byte[] cls) {
        for (var m : ClassFile.of().parse(cls).methods()) {
            if (m.code().isEmpty()) continue;
            for (var e : m.code().get().elementList()) {
                if (!(e instanceof InvokeInstruction i) || !i.owner().asInternalName().startsWith("pzbutter/")) continue;
                try {
                    Class<?> c = Class.forName(i.owner().asInternalName().replace('/', '.'));
                    var mt = java.lang.invoke.MethodType.fromMethodDescriptorString(i.type().stringValue(), ClassLoader.getSystemClassLoader());
                    java.lang.reflect.Method rm = c.getDeclaredMethod(i.name().stringValue(), mt.parameterArray());
                    assert java.lang.reflect.Modifier.isPublic(rm.getModifiers()) && java.lang.reflect.Modifier.isStatic(rm.getModifiers()) && rm.getReturnType() == mt.returnType()
                        : "not a public static " + i;
                } catch (ReflectiveOperationException ex) { throw new AssertionError("the rewrite calls " + i.owner().asInternalName() + "." + i.name() + i.type().stringValue() + " which does not exist", ex); }
            }
        }
    }

    static void rewrites() {
        var cl = ClassLoader.getSystemClassLoader();
        // split
        byte[] igc = ActionRewrites.split(FastTest.bytes("zombie/characters/IsoGameCharacter.class"), cl);
        assert igc != null && ZombieMemoTest.verified(igc) : "IsoGameCharacter split verifies";
        resolves(igc);
        int firstUpdate = 0, firstQueue = 0, firstRest = 0, restUpdate = 0, restAnimator = 0;
        for (var m : ClassFile.of().parse(igc).methods()) {
            if (m.code().isEmpty()) continue;
            String n = m.methodName().stringValue();
            for (var e : m.code().get().elementList()) {
                if (!(e instanceof InvokeInstruction i)) continue;
                boolean upd = i.owner().asInternalName().equals("zombie/characters/action/ActionContext") && i.name().equalsString("update");
                if (n.equals("postUpdateAnimating")) {
                    if (upd) firstUpdate++;
                    if (i.name().equalsString("queue")) firstQueue++;
                    if (i.name().equalsString("pzb$rest")) firstRest++;
                } else if (n.equals("pzb$rest")) {
                    if (upd) restUpdate++;
                    if (i.name().equalsString("update") && i.owner().asInternalName().endsWith("AdvancedAnimator")) restAnimator++;
                }
            }
        }
        assert firstUpdate == 0 && firstQueue == 1 && firstRest == 1 : "the first part queues or runs the rest: " + firstUpdate + " " + firstQueue + " " + firstRest;
        assert restUpdate == 0 && restAnimator == 0 : "the rest wrapper only calls the pieces: " + restUpdate + " " + restAnimator;
        int a = 0, an = 0, b = 0;
        for (var m : ClassFile.of().parse(igc).methods()) {
            if (m.code().isEmpty()) continue;
            for (var e : m.code().get().elementList()) {
                if (!(e instanceof InvokeInstruction i)) continue;
                boolean upd = i.owner().asInternalName().equals("zombie/characters/action/ActionContext") && i.name().equalsString("update");
                boolean animator = i.owner().asInternalName().endsWith("AdvancedAnimator") && i.name().equalsString("update");
                if (m.methodName().equalsString("pzb$restA") && upd) a++;
                if (m.methodName().equalsString("pzb$anim") && animator) an++;
                if (m.methodName().equalsString("pzb$restB") && i.name().equalsString("applyDeltas")) b++;
            }
        }
        int catchesB = 0, catchesA = 0, catchesFirst = 0;
        for (var m : ClassFile.of().parse(igc).methods()) {
            if (m.code().isEmpty()) continue;
            long c = m.code().get().elementList().stream().filter(e -> e instanceof java.lang.classfile.instruction.ExceptionCatch).count();
            if (m.methodName().equalsString("pzb$restB")) catchesB = (int) c;
            else if (m.methodName().equalsString("pzb$restA") || m.methodName().equalsString("pzb$anim")) catchesA += (int) c;
            else if (m.methodName().equalsString("postUpdateAnimating")) catchesFirst = (int) c;
        }
        assert catchesB == 6 && catchesA == 0 && catchesFirst == 0 : "the profile-area handlers live in the last piece: " + catchesB + " " + catchesA + " " + catchesFirst;
        boolean tailCalls = false, tailBody = false, directClear = false;
        for (var m : ClassFile.of().parse(igc).methods()) {
            if (m.code().isEmpty()) continue;
            for (var e : m.code().get().elementList()) {
                if (!(e instanceof InvokeInstruction i)) continue;
                if (m.methodName().equalsString("postUpdateInternal") && m.methodType().equalsString("()V")) {
                    if (i.name().equalsString("pzb$tail")) tailCalls = true;
                    if (i.name().equalsString("clearHitInfo") || i.name().equalsString("clearAttackVars")) directClear = true;
                }
                if (m.methodName().equalsString("pzb$tail") && i.name().equalsString("clearHitInfo")) tailBody = true;
            }
        }
        assert tailCalls && tailBody && !directClear : "the hit and attack clearing moved into pzb$tail: " + tailCalls + " " + tailBody + " " + directClear;
        assert a == 1 && an == 1 && b == 1 : "the context update, the animator and the deltas are in their own pieces: " + a + " " + an + " " + b;
        assert ActionRewrites.split(igc, cl) == null : "not twice";
        // context
        byte[] ctx = ActionRewrites.context(FastTest.bytes("zombie/characters/action/ActionContext.class"), cl);
        assert ctx != null && ZombieMemoTest.verified(ctx) : "ActionContext rewrite verifies";
        resolves(ctx);
        boolean stampFirst = false;
        for (var m : ClassFile.of().parse(ctx).methods()) {
            if (m.methodName().equalsString("updateInternal") && m.methodType().equalsString("()V"))
                for (var e : m.code().get().elementList()) if (e instanceof InvokeInstruction i) { stampFirst = i.name().equalsString("stamped"); break; }
        }
        assert stampFirst : "updateInternal asks for the stamp first";
        assert ClassFile.of().parse(ctx).methods().size() == ClassFile.of().parse(FastTest.bytes("zombie/characters/action/ActionContext.class")).methods().size()
            : "no added method (ActionContext may load before premain; a retransform cannot add one)";
        assert ActionRewrites.context(ctx, cl) == null : "not twice";
        // slots
        for (String c : ActionRewrites.SLOT_CLASSES) {
            byte[] s = ActionRewrites.slots(FastTest.bytes(c + ".class"), cl);
            assert s != null && ZombieMemoTest.verified(s) : c + " rewrite verifies";
            resolves(s);
            int getters = 0, guarded = 0;
            for (var m : ClassFile.of().parse(s).methods()) {
                if (!m.methodName().stringValue().startsWith("getValue") || !m.methodType().stringValue().startsWith("()") || m.code().isEmpty()) continue;
                if ((m.flags().flagsMask() & (ClassFile.ACC_STATIC | ClassFile.ACC_BRIDGE)) != 0) continue;
                getters++;
                for (var e : m.code().get().elementList()) if (e instanceof InvokeInstruction i) { if (i.name().equalsString("callback")) guarded++; break; }
            }
            assert getters >= 1 && getters == guarded : c + ": every value getter starts with the callback check: " + getters + " " + guarded;
        }
        // Lua condition
        byte[] lua = ActionRewrites.luaCall(FastTest.bytes("zombie/characters/action/conditions/LuaCall.class"), cl);
        assert lua != null && ZombieMemoTest.verified(lua) : "LuaCall rewrite verifies";
        resolves(lua);
        boolean hazardFirst = false;
        for (var m : ClassFile.of().parse(lua).methods())
            if (m.methodName().equalsString("passes"))
                for (var e : m.code().get().elementList()) if (e instanceof InvokeInstruction i) { hazardFirst = i.name().equalsString("hazard"); break; }
        assert hazardFirst : "a Lua condition bails on a worker";
        byte[] ev = ActionRewrites.events(FastTest.bytes("zombie/characters/IsoGameCharacter.class"), cl);
        assert ev != null && ZombieMemoTest.verified(ev) : "OnAnimEvent capture verifies";
        resolves(ev);
        byte[] ids = ActionRewrites.nodeIds(FastTest.bytes("zombie/core/skinnedmodel/advancedanimation/LiveAnimNode.class"), cl);
        assert ids != null && ZombieMemoTest.verified(ids) : "LiveAnimNode ids verify";
        boolean sync = false;
        for (var m : ClassFile.of().parse(ids).methods()) if (m.methodName().equalsString("pzb$nextId")) sync = (m.flags().flagsMask() & ClassFile.ACC_SYNCHRONIZED) != 0 && (m.flags().flagsMask() & ClassFile.ACC_STATIC) != 0;
        assert sync : "the counter is behind a static synchronized method";
        byte[] snap = ActionRewrites.slotSnapshot(FastTest.bytes(ActionRewrites.SLOT + ".class"), cl);
        assert snap != null && ZombieMemoTest.verified(snap) : "slot snapshot verifies";
        resolves(snap);
        // the earlier rewrites call into our classes too
        resolves(PostRewrites.move(FastTest.bytes("zombie/iso/IsoMovingObject.class"), cl));
        resolves(ZombieRewrites.losPeek(FastTest.bytes("zombie/characters/IsoPlayer.class"), cl));
        assert ActionRewrites.context(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null && ActionRewrites.slots(FastTest.bytes("zombie/characters/IsoZombie.class"), cl) == null;
    }
}
