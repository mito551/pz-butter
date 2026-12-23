package pzbutter;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Label;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.security.ProtectionDomain;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Plan 24 Stage C + C-246: single premain bytecode-rewrite driver for every entry in {@link Rewrites#ALL}. */
public final class FastTransform implements ClassFileTransformer {
    /** Seam over {@link Instrumentation} so premain registration and retransform logic can be tested in-process. */
    interface Registrar {
        void addTransformer(ClassFileTransformer t, boolean canRetransform);
        Class<?>[] allLoadedClasses();
        void retransform(Class<?> c) throws Exception;

        static Registrar of(Instrumentation inst) {
            if (inst == null) return null;
            return new Registrar() {
                @Override public void addTransformer(ClassFileTransformer t, boolean canRetransform) { inst.addTransformer(t, canRetransform); }
                @Override public Class<?>[] allLoadedClasses() { return inst.getAllLoadedClasses(); }
                @Override public void retransform(Class<?> c) throws Exception { inst.retransformClasses(c); }
            };
        }
    }

    /** Per key: "on", "off", "waiting", or "failed: <reason>". */
    static final Map<String, String> status = new ConcurrentHashMap<>();
    /** "key|class" of every rewrite that applied (a key spread over several classes uses it to check that all of them did). */
    static final java.util.Set<String> applied = ConcurrentHashMap.newKeySet();

    /** "key|class" of each Rewrites entry whose last attempt failed, with its reason. */
    private static final Map<String, String> failures = new ConcurrentHashMap<>();

    static boolean active(String key) { return "on".equals(status.get(key)); }

    static String reason(String key) {
        String s = status.get(key);
        return s == null ? "off" : "on".equals(s) ? "" : s;
    }

    static void setForTest(String key, boolean ok, String why) {
        failures.keySet().removeIf(id -> id.startsWith(key + "|"));
        status.put(key, ok ? "on" : (why == null || why.isEmpty() ? "off" : why));
    }

    /** Stack-map resolver shared across all bytecode transforms. Never loads a class. */
    public static ClassFile classFile(ClassLoader loader) {
        return ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(
            loader == null || loader == ClassLoader.getSystemClassLoader() ? SYSTEM_HIERARCHY : hierarchy(loader)));
    }

    private static ClassHierarchyResolver hierarchy(ClassLoader l) {
        return ClassHierarchyResolver.ofResourceParsing(l).orElse(ClassHierarchyResolver.defaultResolver());
    }

    /**
     * The game's loader, remembered for the whole run: ofResourceParsing keeps nothing, so every stack map and every verify opened and
     * parsed the same class files again. Only found classes are kept (not the JDK's cached(), which keeps misses too): a class that is
     * missing now can come with a mod jar that joins the class path later.
     */
    private static final ClassHierarchyResolver SYSTEM_HIERARCHY = keepFound(hierarchy(ClassLoader.getSystemClassLoader()));

    static ClassHierarchyResolver keepFound(ClassHierarchyResolver from) {
        Map<ClassDesc, ClassHierarchyResolver.ClassHierarchyInfo> found = new ConcurrentHashMap<>();
        return c -> {
            var info = found.get(c);
            if (info == null && (info = from.getClassInfo(c)) != null) found.put(c, info);
            return info;
        };
    }

    /** A Rewrites result for one class. A key spread over several classes shows a class's failure until that class applies, not a later class's "on". */
    static void mark(String key, String cls, String result) {
        String id = key + "|" + cls;
        if ("on".equals(result)) failures.remove(id); else failures.put(id, result);
        String bad = null;
        for (var e : failures.entrySet()) if (e.getKey().startsWith(key + "|")) { bad = e.getValue() + " (" + e.getKey().substring(key.length() + 1) + ")"; break; }
        status.put(key, bad != null ? bad : result);
    }

    /** The JVM refused to retransform an already loaded class: none of that class's rewrites are in it. */
    static void rejected(String key, String cls, Throwable why) {
        applied.removeIf(id -> id.endsWith("|" + cls));
        mark(key, cls, "failed: loaded before premain (" + why + ")");
    }

    /** "key|class" of the field-adding rewrites applied at a class's first definition. */
    private static final Set<String> ADDED = ConcurrentHashMap.newKeySet();
    /** "key|class" of the field-adding rewrites this transformer was called for at a first definition (a class defined inside another transformer's call never gets here). */
    private static final Set<String> SEEN = ConcurrentHashMap.newKeySet();

    static final String ECS = "zombie/characters/ecs/ECSComponent", PROFILER = "zombie/GameProfiler", PLAYER = "zombie/characters/IsoPlayer",
        SWITCH = "zombie/iso/objects/IsoLightSwitch", ANIM = "zombie/core/skinnedmodel/animation/AnimationPlayer",
        PUDDLE = "zombie/iso/IsoPuddles$RenderData", DEPTH = "zombie/iso/IsoDepthHelper",
        WORLD_STREAMER = "zombie/iso/WorldStreamer", FILE_SYSTEM = "zombie/fileSystem/FileSystemImpl", TEXTURE_ID = "zombie/core/textures/TextureID",
        UI_ELEMENT = "zombie/ui/UIElement";

    FastTransform() {}

    /** The classes this transformer does something for. */
    static boolean armsOn(String name) {
        return name != null && !Rewrites.forClass(name).isEmpty();
    }

    /** One line with every rewrite's state; silent when all keys are off. A rewrite shows "waiting" until its class loads, so a scene logs it again at its end. */
    static void report(String prefix) {
        if (!status.values().stream().allMatch("off"::equals)) { Log.say(prefix + status); Log.say(prefix + verifyLine()); }
        try {
            var missed = neverOffered(registrar);
            if (!missed.isEmpty()) Log.say(prefix + "loaded but never offered: " + missed);
        } catch (Throwable ignored) { }
    }

    private static volatile Registrar registrar;

    /** Still "waiting" although the class is loaded: it was defined where this transformer is not asked (inside another transformer's call). */
    static java.util.List<String> neverOffered(Registrar reg) {
        var out = new java.util.ArrayList<String>();
        if (reg == null) return out;
        var live = new java.util.HashSet<String>();
        for (Class<?> c : reg.allLoadedClasses()) live.add(c.getName());
        for (Rewrites.R r : Rewrites.ALL)
            if ("waiting".equals(status.get(r.key())) && live.contains(r.cls().replace('/', '.')) && !applied.contains(r.key() + "|" + r.cls()))
                out.add(r.key() + " " + r.cls());
        return out;
    }

    @Override public byte[] transform(Module module, ClassLoader loader, String className, Class<?> redefining, ProtectionDomain pd, byte[] bytes) {
        Side.enterTransform();   // the side must be read from the command line in here: reflecting on GameServer loads IsoPlayer and IsoGameCharacter, which then miss their first-definition rewrites (C-157)
        try { return transform0(module, loader, className, redefining, pd, bytes); } finally { Side.exitTransform(); }
    }

    private byte[] transform0(Module module, ClassLoader loader, String className, Class<?> redefining, ProtectionDomain pd, byte[] bytes) {
        try {
            if (className == null) return null;
            ClassLoader l = loader == null ? ClassLoader.getSystemClassLoader() : loader;
            byte[] out = null;
            for (Rewrites.R r : Rewrites.forClass(className)) {
                String id = r.key() + "|" + className;
                if (!r.enabled()) { if (r.addsFields()) Log.say("fastTransform " + r.key() + " " + className + (redefining == null ? " first definition" : " retransform") + ": rewrite not enabled"); continue; }
                if (r.addsFields() && redefining == null) { SEEN.add(id); Log.say("fastTransform " + r.key() + " " + className + " first definition: enabled, rewriting"); }
                // A field-adding rewrite works at the first definition only; a later retransform of a class we did add to must add the same members again.
                if (r.addsFields() && redefining != null && !ADDED.contains(id)) {
                    String why = SEEN.contains(id) ? "first definition seen, rewrite did not apply (" + failures.get(id) + ")" : "first definition never reached this transformer (class defined before it ran or inside another transformer's call)";
                    Log.say("fastTransform " + r.key() + " " + className + " retransform refused: " + why);
                    if (!failures.containsKey(id)) mark(r.key(), className, "failed: " + why);
                    continue;
                }
                try {
                    Miss.take(null);   // drop a reason an earlier, successful rewrite left behind
                    byte[] o = r.fn().apply(out != null ? out : bytes, l);
                    byte[] made = o;
                    String bad = o == null ? null : WovenJar.checked(className, () -> verifyError(made, l));
                    if (bad != null) { o = null; Log.say("fastTransform " + r.key() + " " + className + " does not verify, left stock: " + bad); }
                    String why = o == null && bad == null ? Miss.take("method not found") : null;
                    if (why != null) Log.say("fastTransform " + r.key() + " " + className + " left stock: " + why);
                    mark(r.key(), className, bad != null ? "failed: verify" : why != null ? "failed: " + why : "on");
                    if (r.addsFields() && redefining == null) Log.say("fastTransform " + r.key() + " " + className + " first definition: result " + (o == null ? "null" : "returned") + ", verify " + (bad == null ? "ok" : bad));
                    // A retransform that does not give an added member back is refused as a schema change (IsoMovingObject at Main).
                    if (r.addsFields() && redefining != null) Log.say("fastTransform " + r.key() + " " + className + " redefined: " + (o != null ? "members added again" : "nothing returned"));
                    if (o != null) { out = o; applied.add(id); if (r.addsFields()) ADDED.add(id); }
                } catch (Rewrites.Mismatch e) { mark(r.key(), className, "failed: " + e.getMessage()); Log.say("fastTransform " + r.key() + " " + className + " left stock: " + e.getMessage()); }
                  catch (Throwable t) { mark(r.key(), className, "failed: " + t); Log.say("fastTransform " + r.key() + " " + t); }
            }
            if (out != null) sums(className, bytes, out);
            return out;
        } catch (Throwable t) {
            try { Log.say("fastTransform " + className + " " + t); } catch (Throwable ignored) {}
            return null;
        }
    }

    /** Per-bytecode SHA-256 verification cache (C-283 follow-up): avoids re-running ClassFile.verify on repeated retransforms. */
    private static final Map<String, String> VERIFY_CACHE = new ConcurrentHashMap<>();
    private static final String VERIFY_OK = "";

    private static String verifyKey(byte[] cf) {
        try {
            var md = java.security.MessageDigest.getInstance("SHA-256");
            return java.util.HexFormat.of().formatHex(md.digest(cf));
        } catch (Throwable t) { return null; }
    }

    /** The first verifier error of a rewritten class, or null when it verifies (a bad local slot would otherwise show as a VerifyError when the class links, and the game would not boot). */
    public static String verifyError(byte[] cf, ClassLoader l) {
        String key = verifyKey(cf);
        if (key != null) {
            String cached = VERIFY_CACHE.get(key);
            if (cached != null) return cached.isEmpty() ? null : cached;
        }
        if (key != null && okOnDisk().contains(key)) { VERIFY_CACHE.put(key, VERIFY_OK); fromDisk.incrementAndGet(); return null; }   // C-330: verified OK by an earlier launch of this build
        String res;
        try {
            var errs = FastTransform.classFile(l).verify(cf);
            res = errs.isEmpty() ? staleLocals(cf) : errs.get(0).getMessage();
        } catch (Throwable t) { res = "verify failed: " + t; }
        if (key != null && VERIFY_CACHE.size() < 4096) VERIFY_CACHE.put(key, res == null ? VERIFY_OK : res);
        checkedNow.incrementAndGet();
        if (key != null && res == null) rememberOk(key);
        return res;
    }

    private static final java.util.concurrent.atomic.AtomicInteger fromDisk = new java.util.concurrent.atomic.AtomicInteger(), checkedNow = new java.util.concurrent.atomic.AtomicInteger();
    private static final Map<String, long[]> SUMS = new ConcurrentHashMap<>();   // class -> CRC32 of the bytes it came with and of ours, first time only

    static void sums(String className, byte[] in, byte[] out) {
        if (!SUMS.containsKey(className)) SUMS.putIfAbsent(className, new long[] {crc(in), crc(out)});
    }

    private static long crc(byte[] b) {
        var c = new java.util.zip.CRC32();
        c.update(b);
        return c.getValue();
    }

    /** C-334: two launches with the same "in" and another "out" have a rewrite that is not repeatable; another "in" means the classes came changed already. The sums do not depend on the order. */
    static String verifyLine() {
        long in = 0, out = 0;
        for (long[] s : SUMS.values()) { in += s[0]; out += s[1]; }
        return "verify cache: " + fromDisk + " known from an earlier launch, " + checkedNow + " checked now; " + SUMS.size() + " classes, in " + Long.toHexString(in) + ", out " + Long.toHexString(out);
    }

    /** C-330: where the SHA-256s of rewritten classes that verified OK are kept between launches (emptied with the build: game revision or jar). Test seam. */
    static java.util.function.Supplier<java.nio.file.Path> okFile = () -> { java.nio.file.Path d = CacheDir.of("verify"); return d == null ? null : d.resolve("ok.txt"); };
    private static java.util.Set<String> okDisk;

    private static synchronized java.util.Set<String> okOnDisk() {
        if (okDisk == null) {
            java.util.Set<String> set = ConcurrentHashMap.newKeySet();
            try {
                java.nio.file.Path f = okFile.get();
                if (f != null && java.nio.file.Files.isRegularFile(f)) set.addAll(java.nio.file.Files.readAllLines(f));
            } catch (Throwable ignored) { }
            okDisk = set;
        }
        return okDisk;
    }

    private static synchronized void rememberOk(String key) {
        if (!okOnDisk().add(key)) return;
        try {
            java.nio.file.Path f = okFile.get();
            if (f != null) java.nio.file.Files.writeString(f, key + "\n", java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
        } catch (Throwable ignored) { }
    }

    /** Test seam: forget the loaded disk set and the memory cache. */
    static synchronized void resetVerifyCaches() { okDisk = null; VERIFY_CACHE.clear(); fromDisk.set(0); checkedNow.set(0); SUMS.clear(); }

    /** ClassFile.verify passes a local-variable table that names a slot past max_locals; the JVM then refuses the whole class. */
    private static String staleLocals(byte[] cf) {
        for (var m : java.lang.classfile.ClassFile.of().parse(cf).methods()) {
            if (!(m.code().orElse(null) instanceof java.lang.classfile.attribute.CodeAttribute code)) continue;
            int max = code.maxLocals();
            for (var t : code.findAttributes(java.lang.classfile.Attributes.localVariableTable()))
                for (var v : t.localVariables())
                    if (v.slot() + java.lang.classfile.TypeKind.fromDescriptor(v.type().stringValue()).slotSize() > max)
                        return "local-variable table of " + m.methodName().stringValue() + " names slot " + v.slot() + " of " + max;
        }
        return null;
    }

    /**
     * Registers the single rewrite transformer and returns the second step, which Preload runs after the worker transformer has defined its classes:
     * those are offered to this transformer because it is already registered; our own targets are defined and retransformed only then.
     */
    static Runnable install(Instrumentation inst, Set<String> loaded) {
        return install(Registrar.of(inst), loaded);
    }

    static Runnable install(Registrar reg, Set<String> loaded) {
        boolean any = false;
        // wovenJar serving (wovenSkipRedone): the served classes already hold these rewrites and FastTransform is not run on them again, so the
        // status would stay "waiting" for good (R-310 bake L3: 89 features "waiting", active() false); WovenJar put their ids in applied
        var servedKeys = new java.util.HashSet<String>();
        for (String id : applied) { int bar = id.indexOf('|'); if (bar > 0) servedKeys.add(id.substring(0, bar)); }
        for (Rewrites.R r : Rewrites.ALL) {
            boolean on = r.enabled();
            if (on || !status.containsKey(r.key())) status.put(r.key(), on ? (servedKeys.contains(r.key()) ? "on" : "waiting") : "off");
            any |= on;
        }
        if (!any || reg == null) return () -> {};
        registrar = reg;
        var woven = WovenJar.wrap(new FastTransform(), FastTransform::armsOn);
        try { reg.addTransformer(woven, true); }
        catch (Throwable t) {
            for (Rewrites.R r : Rewrites.ALL) if (r.enabled()) status.put(r.key(), "failed: " + t);
            return () -> {};
        }
        return () -> finish(reg, loaded, woven);
    }

    private static void finish(Registrar reg, Set<String> loaded, ClassFileTransformer woven) {
        predefine(loaded);   // before any retransform below
        Map<String, Class<?>> live = new HashMap<>();
        try { for (Class<?> c : reg.allLoadedClasses()) live.put(c.getName(), c); } catch (Throwable ignored) {}
        Set<String> retransformed = new java.util.HashSet<>();
        for (Rewrites.R r : Rewrites.ALL) {
            String dotted = r.cls().replace('/', '.');
            if (!r.enabled()) continue;
            boolean alreadyLoaded = loaded.contains(dotted);
            Class<?> liveCls = live.get(dotted);
            // Also catch a body-only target defined between the initial loaded snapshot and addTransformer (C-195).
            if (!alreadyLoaded && (r.addsFields() || liveCls == null || applied.contains(r.key() + "|" + r.cls()))) continue;
            if (WovenJar.keep(r.cls())) { WovenJar.arm(woven, r.cls()); continue; }
            if (r.addsFields()) { mark(r.key(), r.cls(), "failed: loaded before premain"); continue; }
            if (!retransformed.add(dotted)) continue;
            try {
                Class<?> c = liveCls != null ? liveCls : Class.forName(dotted, false, ClassLoader.getSystemClassLoader());
                reg.retransform(c);
            } catch (Throwable t) { rejected(r.key(), r.cls(), t); }
        }
    }

    /**
     * A class first defined while another transformer runs is never offered to this one, so a rewrite that only works at first definition
     * (a field, a synchronized flag) is lost: ZombieBuddy's retransform of IsoGridSquare at Main loads PropertyContainer, and its transform
     * during our own retransforms loads IsoGameCharacter (C-157). So define those targets here, outside any transformer, before the first
     * retransform, and only after the worker transformer has defined its classes (defining them earlier would skip its marker field).
     * Body-only targets too: one first defined there is never offered and nothing retransforms it later (AttachmentsHandler, RoomDef,
     * ZombieVoronoi and Coroutine stayed stock for whole sessions, R378).
     */
    static void predefine(Set<String> loaded) {
        for (Rewrites.R r : Rewrites.ALL) {
            String dotted = r.cls().replace('/', '.');
            if (!r.enabled() || loaded.contains(dotted) || r.cls().equals(VpTableMiss.CLS)) continue;   // a mod's class: its jar is not there yet
            try { Class.forName(dotted, false, ClassLoader.getSystemClassLoader()); }
            catch (Throwable t) { Log.say("fastTransform " + r.key() + " " + r.cls() + " predefine: " + t); }
        }
    }

    static byte[] ecs(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ECS)) return pzbutter.Miss.because("FastTransform.ecs: !m.thisClass().asInternalName().equals(ECS)");
        ClassDesc fast = ClassDesc.of("pzbutter.EcsFast"), cls = ConstantDescs.CD_Class;
        return replaceBody(m, loader, "getECSClass", "(Ljava/lang/Class;)Ljava/lang/Class;",
            cb -> cb.aload(0).invokestatic(fast, "root", MethodTypeDesc.of(cls, cls)).areturn());
    }

    /** The class with the one method's body replaced by what emit writes; null when the method is missing. */
    static byte[] replaceBody(ClassModel m, ClassLoader loader, String name, String desc, java.util.function.Consumer<CodeBuilder> emit) {
        if (m.methods().stream().noneMatch(mm -> mm.methodName().equalsString(name) && mm.methodType().equalsString(desc))) return null;
        CodeTransform ct = new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) { emit.accept(cb); }
            @Override public void accept(CodeBuilder cb, CodeElement e) {}
        };
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            mm -> mm.methodName().equalsString(name) && mm.methodType().equalsString(desc), ct));
    }

    static byte[] profiler(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(PROFILER)) return pzbutter.Miss.because("FastTransform.profiler: !m.thisClass().asInternalName().equals(PROFILER)");
        var mm = Rewrites.method(m, "getInstance", "()Lzombie/GameProfiler;");
        if (mm == null || mm.code().isEmpty()) return pzbutter.Miss.because("FastTransform.profiler: mm == null || mm.code().isEmpty()");
        long calls = mm.code().get().elementList().stream().filter(FastTransform::isThreadLocalGet).count();
        if (calls != 1) return pzbutter.Miss.because("FastTransform.profiler: calls != 1");
        CodeTransform ct = (cb, e) -> {
            if (isThreadLocalGet(e)) cb.invokestatic(ClassDesc.of("pzbutter.ProfilerFast"), "get",
                MethodTypeDesc.of(ConstantDescs.CD_Object, ClassDesc.of("java.lang.ThreadLocal")));
            else cb.with(e);
        };
        var cf = FastTransform.classFile(loader);
        byte[] out = cf.transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("getInstance") && x.methodType().equalsString("()Lzombie/GameProfiler;"), ct));
        ClassModel m2 = cf.parse(out);
        if (Rewrites.method(m2, "isValidThread", "()Z") != null
                && m2.fields().stream().anyMatch(f -> f.fieldName().equalsString("m_validThreadNames"))) {
            out = replaceBody(m2, loader, "isValidThread", "()Z", cb -> cb
                .getstatic(ClassDesc.of("zombie.GameProfiler"), "m_validThreadNames", ClassDesc.of("java.util.ArrayList"))
                .invokestatic(ClassDesc.of("pzbutter.ProfilerFast"), "isValidThread",
                    MethodTypeDesc.of(ConstantDescs.CD_boolean, ClassDesc.of("java.util.ArrayList")))
                .ireturn());
        }
        return out;
    }

    private static boolean isThreadLocalGet(CodeElement e) {
        return e instanceof java.lang.classfile.instruction.InvokeInstruction i && i.opcode() == java.lang.classfile.Opcode.INVOKEVIRTUAL
            && i.owner().asInternalName().equals("java/lang/ThreadLocal") && i.name().equalsString("get") && i.type().equalsString("()Ljava/lang/Object;");
    }

    static byte[] sleep(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(PLAYER)) return pzbutter.Miss.because("FastTransform.sleep: !m.thisClass().asInternalName().equals(PLAYER)");
        if (m.methods().stream().noneMatch(x -> x.methodName().equalsString("allPlayersAsleep") && x.methodType().equalsString("()Z"))) return pzbutter.Miss.because("FastTransform.sleep: m.methods().stream().noneMatch(x -> x.methodName().equalsString(\"allPlayersAsleep\") && x.m");
        ClassDesc memo = ClassDesc.of("pzbutter.SleepMemo");
        CodeTransform ct = new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) {
                java.lang.classfile.Label ask = cb.newLabel();
                cb.invokestatic(memo, "cached", MethodTypeDesc.of(ConstantDescs.CD_int)).dup().iflt(ask).ireturn().labelBinding(ask).pop();
            }
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (e instanceof java.lang.classfile.instruction.ReturnInstruction r && r.opcode() == java.lang.classfile.Opcode.IRETURN)
                    cb.dup().invokestatic(memo, "store", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_boolean));
                cb.with(e);
            }
        };
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("allPlayersAsleep") && x.methodType().equalsString("()Z"), ct));
    }

    /** Plan 27: addSquare's two IsoDepthHelper call + depthStart read pairs become one call each. */
    static byte[] puddle(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(PUDDLE)) return pzbutter.Miss.because("FastTransform.puddle: !m.thisClass().asInternalName().equals(PUDDLE)");
        String desc = "(ILzombie/iso/IsoPuddlesGeometry;Lzombie/tileDepth/TileSeamManager$Tiles;)V";
        var mm = Rewrites.method(m, "addSquare", desc);
        if (mm == null || mm.code().isEmpty()) return pzbutter.Miss.because("FastTransform.puddle: mm == null || mm.code().isEmpty()");
        java.util.List<CodeElement> els = mm.code().get().elementList();
        int square = -1, chunk = -1, squareField = -1, chunkField = -1;
        for (int i = 0; i < els.size(); i++) {
            if (!(els.get(i) instanceof java.lang.classfile.instruction.InvokeInstruction inv) || inv.opcode() != java.lang.classfile.Opcode.INVOKESTATIC) continue;
            boolean isSquare = inv.owner().asInternalName().equals(DEPTH) && inv.name().equalsString("getSquareDepthData") && inv.type().equalsString("(IIFFF)Lzombie/iso/IsoDepthHelper$Results;");
            boolean isChunk = inv.owner().asInternalName().equals(DEPTH) && inv.name().equalsString("getChunkDepthData") && inv.type().equalsString("(IIIII)Lzombie/iso/IsoDepthHelper$Results;");
            if (!isSquare && !isChunk) continue;
            int j = i + 1;
            // only line numbers pass through: a Label is a PseudoInstruction too, and one in the three bytes the
            // rewrite deletes could be a branch target, which would take the class out of verification
            while (j < els.size() && els.get(j) instanceof java.lang.classfile.PseudoInstruction p
                    && !(p instanceof java.lang.classfile.Label)) j++;
            if (j >= els.size() || els.get(j) instanceof java.lang.classfile.Label) return pzbutter.Miss.because("FastTransform.puddle: j >= els.size() || els.get(j) instanceof java.lang.classfile.Label");
            if (!isDepthStart(els.get(j))) return pzbutter.Miss.because("FastTransform.puddle: !isDepthStart(els.get(j))");
            if (isSquare) { if (square != -1) return pzbutter.Miss.because("FastTransform.puddle: isSquare) { if (square != -1"); square = i; squareField = j; }
            else { if (chunk != -1) return pzbutter.Miss.because("FastTransform.puddle: else { if (chunk != -1)"); chunk = i; chunkField = j; }
        }
        if (square == -1 || chunk == -1) return pzbutter.Miss.because("FastTransform.puddle: square == -1 || chunk == -1");
        int sq = square, sqf = squareField, ch = chunk, chf = chunkField;
        ClassDesc helper = ClassDesc.of("pzbutter.PuddleDepth");
        MethodTypeDesc sqDesc = MethodTypeDesc.of(ConstantDescs.CD_float, ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_float, ConstantDescs.CD_float, ConstantDescs.CD_float);
        MethodTypeDesc chDesc = MethodTypeDesc.of(ConstantDescs.CD_float, ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_int, ConstantDescs.CD_int);
        int[] at = {0};
        CodeTransform ct = (cb, e) -> {
            int i = at[0]++;
            if (i == sq) cb.invokestatic(helper, "square", sqDesc);
            else if (i == ch) cb.invokestatic(helper, "chunk", chDesc);
            else if (i != sqf && i != chf) cb.with(e);
        };
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("addSquare") && x.methodType().equalsString(desc), ct));
    }

    private static boolean isDepthStart(CodeElement e) {
        return e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == java.lang.classfile.Opcode.GETFIELD
            && f.owner().asInternalName().equals(DEPTH + "$Results") && f.name().equalsString("depthStart") && f.type().equalsString("F");
    }

    static byte[] lightSwitch(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(SWITCH) || m.fields().stream().anyMatch(f -> f.fieldName().equalsString("pzb$elec"))) return pzbutter.Miss.because("FastTransform.lightSwitch: !m.thisClass().asInternalName().equals(SWITCH) || m.fields().stream().anyMatch(f -> f.fiel");
        return FastTransform.classFile(loader).transformClass(m, ClassTransform.endHandler(cb ->
            cb.withField("pzb$elec", ConstantDescs.CD_long, ClassFile.ACC_PUBLIC | ClassFile.ACC_TRANSIENT | ClassFile.ACC_SYNTHETIC)));
    }

    private static boolean isBoneCall(CodeElement e) {
        return e instanceof InvokeInstruction i && i.opcode() == Opcode.INVOKEVIRTUAL
            && i.owner().asInternalName().equals(ANIM) && i.name().equalsString("updateAnimation_StandardAnimation") && i.type().equalsString("(F)V");
    }

    static byte[] anim(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(ANIM) || m.fields().stream().anyMatch(f -> f.fieldName().equalsString("pzb$pending"))) return pzbutter.Miss.because("FastTransform.anim: !m.thisClass().asInternalName().equals(ANIM) || m.fields().stream().anyMatch(f -> f.fieldN");
        if (m.methods().stream().noneMatch(x -> x.methodName().equalsString("updateAnimation_StandardAnimation") && x.methodType().equalsString("(F)V"))) return pzbutter.Miss.because("FastTransform.anim: m.methods().stream().noneMatch(x -> x.methodName().equalsString(\"updateAnimation_StandardA");
        MethodModel internal = Rewrites.method(m, "updateInternal", "(F)V");
        if (internal == null || internal.code().isEmpty()) return pzbutter.Miss.because("FastTransform.anim: internal == null || internal.code().isEmpty()");
        long calls = internal.code().get().elementList().stream().filter(FastTransform::isBoneCall).count();
        if (calls != 1) return pzbutter.Miss.because("FastTransform.anim: calls != 1");
        ClassDesc ap = ClassDesc.of("zombie.core.skinnedmodel.animation.AnimationPlayer"), batch = ClassDesc.of("pzbutter.AnimBatch");
        MethodTypeDesc standard = MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_float);
        CodeTransform defer = (cb, e) -> {
            if (!isBoneCall(e)) { cb.with(e); return; }
            Label done = cb.newLabel();
            cb.invokestatic(batch, "defer", MethodTypeDesc.of(ConstantDescs.CD_boolean, ConstantDescs.CD_Object, ConstantDescs.CD_float))
                .ifne(done).aload(0).fload(1).with(e).labelBinding(done);
        };
        CodeTransform guard = new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) {
                Label go = cb.newLabel();
                cb.aload(0).getfield(ap, "pzb$pending", ConstantDescs.CD_boolean).ifeq(go).aload(0)
                    .invokestatic(batch, "touch", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object)).labelBinding(go);
            }
            @Override public void accept(CodeBuilder cb, CodeElement e) { cb.with(e); }
        };
        ClassTransform bodies = ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("updateInternal") && x.methodType().equalsString("(F)V"), defer);
        ClassTransform guards = ClassTransform.transformingMethodBodies(x -> {
            int f = x.flags().flagsMask();
            String n = x.methodName().stringValue();
            return (f & (ClassFile.ACC_STATIC | ClassFile.ACC_PRIVATE | ClassFile.ACC_ABSTRACT | ClassFile.ACC_NATIVE)) == 0
                && !n.equals("<init>") && !n.equals("getIsoGameCharacter") && !n.equals("releaseRagdollController") && !n.equals("pzb$bones");
        }, guard);
        ClassTransform members = ClassTransform.endHandler(cb -> {
            cb.withField("pzb$pending", ConstantDescs.CD_boolean, ClassFile.ACC_PUBLIC | ClassFile.ACC_TRANSIENT | ClassFile.ACC_SYNTHETIC);
            cb.withField("pzb$claim", ConstantDescs.CD_int, ClassFile.ACC_PUBLIC | ClassFile.ACC_TRANSIENT | ClassFile.ACC_SYNTHETIC);
            cb.withField("pzb$dt", ConstantDescs.CD_float, ClassFile.ACC_PUBLIC | ClassFile.ACC_TRANSIENT | ClassFile.ACC_SYNTHETIC);
            cb.withMethodBody("pzb$bones", standard, ClassFile.ACC_PUBLIC | ClassFile.ACC_SYNTHETIC,
                code -> code.aload(0).fload(1).invokevirtual(ap, "updateAnimation_StandardAnimation", standard).return_());
        });
        ClassFile cf = FastTransform.classFile(loader);
        byte[] out = cf.transformClass(m, bodies.andThen(members));
        // Separate pass: a second method-body transform in the same chain would restore the original updateInternal.
        return cf.transformClass(cf.parse(out), guards);
    }

    /**
     * animBatchAsync: readers outside AnimationPlayer's guarded methods. BallisticsTarget reads the public boneTransforms array directly (3 sites);
     * with a batch in flight each read first waits for that player's bones (AnimBatch.touch). Null when no site is found.
     */
    static byte[] ballisticsReaders(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals("zombie/core/physics/BallisticsTarget")) return pzbutter.Miss.because("FastTransform.ballisticsReaders: !m.thisClass().asInternalName().equals(\"zombie/core/physics/BallisticsTarget\")");
        int[] sites = new int[1];
        boolean[] done = new boolean[1];
        CodeTransform t = (cb, e) -> {
            if (e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == Opcode.GETFIELD && f.owner().asInternalName().equals(ANIM) && f.name().equalsString("boneTransforms")) {
                sites[0]++;
                cb.dup().invokestatic(ClassDesc.of("pzbutter.AnimBatch"), "touch", MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_Object));
            }
            if (e instanceof InvokeInstruction i && i.owner().asInternalName().equals("pzbutter/AnimBatch")) done[0] = true;
            cb.with(e);
        };
        byte[] out = classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(x -> true, t));
        return sites[0] > 0 && !done[0] ? out : null;
    }

    /** wake: rewrites Thread.sleep(J)V in WorldStreamer.threadLoop to StreamWake.sleep and calls StreamWake.loopStart at entry. */
    static byte[] wake(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(WORLD_STREAMER)) return pzbutter.Miss.because("FastTransform.wake: !m.thisClass().asInternalName().equals(WORLD_STREAMER)");
        java.util.function.Predicate<MethodModel> pred = mm -> mm.methodName().equalsString("threadLoop") && mm.methodType().equalsString("()V");
        if (m.methods().stream().noneMatch(pred)) return pzbutter.Miss.because("FastTransform.wake: m.methods().stream().noneMatch(pred)");
        ClassDesc sw = ClassDesc.of("pzbutter.StreamWake");
        MethodTypeDesc sleep = MethodTypeDesc.of(ConstantDescs.CD_void, ConstantDescs.CD_long);
        MethodTypeDesc loop = MethodTypeDesc.of(ConstantDescs.CD_void);
        CodeTransform ct = new CodeTransform() {
            @Override public void atStart(CodeBuilder cb) { cb.invokestatic(sw, "loopStart", loop); }
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                if (e instanceof InvokeInstruction inv && inv.opcode() == Opcode.INVOKESTATIC
                        && inv.owner().asInternalName().equals("java/lang/Thread")
                        && inv.name().stringValue().equals("sleep") && inv.type().stringValue().equals("(J)V")) {
                    cb.invokestatic(sw, "sleep", sleep);
                } else {
                    cb.with(e);
                }
            }
        };
        return classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(pred, ct));
    }

    /** fileInflight: counts the two bipush 16 sites in FileSystemImpl.updateAsyncTransactions. */
    static int fileInflightSites(MethodModel mm) {
        int[] n = {0};
        mm.code().ifPresent(c -> { for (var e : c)
            if (e instanceof ConstantInstruction ci && ci.opcode() == Opcode.BIPUSH && ci.constantValue() instanceof Integer i && i == 16) n[0]++; });
        return n[0];
    }

    /** fileInflight: rewrites the two bipush 16 in-flight limits in FileSystemImpl.updateAsyncTransactions to FileKnobs.inflight(). */
    static byte[] fileInflight(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(FILE_SYSTEM)) return pzbutter.Miss.because("FastTransform.fileInflight: !m.thisClass().asInternalName().equals(FILE_SYSTEM)");
        java.util.function.Predicate<MethodModel> pred = mm -> mm.methodName().equalsString("updateAsyncTransactions") && mm.methodType().equalsString("()V");
        var target = m.methods().stream().filter(pred).findFirst();
        if (target.isEmpty() || fileInflightSites(target.get()) != 2) return pzbutter.Miss.because("FastTransform.fileInflight: target.isEmpty() || fileInflightSites(target.get()) != 2");
        ClassDesc fk = ClassDesc.of("pzbutter.FileKnobs");
        MethodTypeDesc inflight = MethodTypeDesc.of(ConstantDescs.CD_int);
        CodeTransform ct = (cb, e) -> {
            if (e instanceof ConstantInstruction ci && ci.opcode() == Opcode.BIPUSH && ci.constantValue() instanceof Integer i && i == 16)
                cb.invokestatic(fk, "inflight", inflight);
            else cb.with(e);
        };
        return classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(pred, ct));
    }

    /** texCompress: rewrites TextureID.generateHwId(Z)'s three GL11.glTexImage2D calls to TexCompress.texImage2D. */
    static byte[] texCompress(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(TEXTURE_ID)) return pzbutter.Miss.because("FastTransform.texCompress: !m.thisClass().asInternalName().equals(TEXTURE_ID)");
        java.util.function.Predicate<MethodModel> pred = mm -> mm.methodName().equalsString("generateHwId") && mm.methodType().equalsString("(Z)V");
        var target = m.methods().stream().filter(pred).findFirst();
        if (target.isEmpty()) return pzbutter.Miss.because("FastTransform.texCompress: target.isEmpty()");
        int[] sites = {0};
        target.get().code().ifPresent(c -> { for (var e : c)
            if (e instanceof InvokeInstruction inv && inv.opcode() == Opcode.INVOKESTATIC
                    && inv.owner().asInternalName().equals("org/lwjgl/opengl/GL11")
                    && inv.name().stringValue().equals("glTexImage2D")
                    && inv.type().stringValue().equals("(IIIIIIIILjava/nio/ByteBuffer;)V")) sites[0]++; });
        if (sites[0] != 3) return pzbutter.Miss.because("FastTransform.texCompress: sites[0] != 3");
        ClassDesc tc = ClassDesc.of("pzbutter.TexCompress");
        MethodTypeDesc desc = MethodTypeDesc.ofDescriptor("(IIIIIIIILjava/nio/ByteBuffer;)V");
        CodeTransform ct = (cb, e) -> {
            if (e instanceof InvokeInstruction inv && inv.opcode() == Opcode.INVOKESTATIC
                    && inv.owner().asInternalName().equals("org/lwjgl/opengl/GL11")
                    && inv.name().stringValue().equals("glTexImage2D")
                    && inv.type().stringValue().equals("(IIIIIIIILjava/nio/ByteBuffer;)V")) {
                cb.invokestatic(tc, "texImage2D", desc);
            } else {
                cb.with(e);
            }
        };
        return classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(pred, ct));
    }

    /**
     * UIElement.update() skips the controls/toTop scan and PZArrayUtil.addAll when toTop is empty (99.9%+ of frames).
     * Leaves the UIManager.doTick .. LuaManager.caller.pcallvoid block untouched so pz-luajit's UiFastPath composes cleanly.
     */
    static byte[] uiElementUpdate(byte[] classFile, ClassLoader loader) {
        ClassModel m = ClassFile.of().parse(classFile);
        if (!m.thisClass().asInternalName().equals(UI_ELEMENT)) return pzbutter.Miss.because("FastTransform.uiElementUpdate: wrong class");
        var mm = Rewrites.method(m, "update", "()V");
        if (mm == null || mm.code().isEmpty()) return pzbutter.Miss.because("FastTransform.uiElementUpdate: update()V missing");
        var els = mm.code().get().elementList();
        int retIdx = -1, bodyStartIdx = -1, doTickIdx = -1;
        boolean hasToTopContains = false;
        for (int i = 0; i < els.size(); i++) {
            CodeElement e = els.get(i);
            if (retIdx < 0) {
                if (e instanceof java.lang.classfile.instruction.ReturnInstruction r && r.opcode() == Opcode.RETURN) retIdx = i;
                continue;
            }
            if (bodyStartIdx < 0 && e instanceof java.lang.classfile.Instruction) bodyStartIdx = i;
            if (e instanceof java.lang.classfile.instruction.FieldInstruction f && f.opcode() == Opcode.GETSTATIC
                    && f.owner().asInternalName().equals("zombie/ui/UIManager") && f.name().equalsString("doTick") && f.type().equalsString("Z")) {
                if (doTickIdx >= 0) return pzbutter.Miss.because("FastTransform.uiElementUpdate: multiple doTick reads");
                doTickIdx = i;
            }
            if (doTickIdx < 0 && e instanceof InvokeInstruction inv && inv.owner().asInternalName().equals("java/util/ArrayList")) {
                if (inv.name().equalsString("isEmpty")) return pzbutter.Miss.because("FastTransform.uiElementUpdate: already guarded");
                if (inv.name().equalsString("contains")) hasToTopContains = true;
            }
        }
        if (retIdx < 0 || bodyStartIdx < 0 || doTickIdx <= bodyStartIdx || !hasToTopContains) return pzbutter.Miss.because("FastTransform.uiElementUpdate: anchor not found");
        final int startIdx = bodyStartIdx, dIdx = doTickIdx;
        ClassDesc ui = ClassDesc.of("zombie.ui.UIElement"), list = ClassDesc.of("java.util.ArrayList");
        CodeTransform ct = CodeTransform.ofStateful(() -> new CodeTransform() {
            int i;
            Label skip;
            @Override public void accept(CodeBuilder cb, CodeElement e) {
                int cur = i++;
                if (cur == startIdx) {
                    skip = cb.newLabel();
                    cb.aload(0).getfield(ui, "toTop", list).invokevirtual(list, "isEmpty", MethodTypeDesc.of(ConstantDescs.CD_boolean)).ifne(skip);
                }
                if (cur == dIdx && skip != null) cb.labelBinding(skip);
                cb.with(e);
            }
        });
        return classFile(loader).transformClass(m, ClassTransform.transformingMethodBodies(
            x -> x.methodName().equalsString("update") && x.methodType().equalsString("()V"), ct));
    }
}
