package pzbutter;

import java.io.IOException;
import java.io.InputStream;
import java.lang.classfile.Annotation;
import java.lang.classfile.AnnotationValue;
import java.lang.classfile.Attribute;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.attribute.RuntimeVisibleAnnotationsAttribute;
import java.lang.classfile.attribute.RuntimeVisibleParameterAnnotationsAttribute;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * modCompat (SPEC 3.10): other Java mods that patch a game method PZ Butter's holders patch, where at least one side
 * replaces stock. ZombieBuddy already knows every approved jar when our main runs (Loader.g_jarLoadStatus); their @Patch
 * annotations are read straight from the class files, nothing is loaded. report lists the overlaps; auto also answers
 * stock for the PZ Butter keys of the holders involved (Settings.forcedOff) and saves them, with the keys of the rewrites
 * that edit a method the other mod replaces, for the next premain. Scans once, from Main, before any feature init reads its key. Every failure ends in one log line and no change.
 */
final class ModCompat {
    private ModCompat() {}

    /** A @Patch class: the game class and method pattern it targets; where = the jar file name, or Outer.Holder for ours. */
    /**
     * mode: replace (isAdvice false), skip (an OnEnter with skipOn), else enter, exit or enter+exit. owner: the settings keys of an
     * own holder, joined by commas; "" for another mod's jar.
     */
    record Target(String className, String methodName, boolean replaces, String where, String mode, String owner) {
        Target(String className, String methodName, boolean replaces, String where) { this(className, methodName, replaces, where, replaces ? "replace" : "enter", ""); }
    }

    /** The classes whose nested classes are PZ Butter's holders. */
    static final Class<?>[] OUTERS = {VpChunkPacer.class, VehicleEdgeHold.class, AnimalFleeSound.class, ClimbTop.class, OffScreenIdle.class, UniformNames.class, XmlDirect.class, VehicleBatch.class, PhysicsEarly.class, WorldGenVeins.class, ShadowBatch.class, ItemTexCache.class, JobBracket.class, VboMerge.class, LosColumns.class, PendingSaves.class, RecalcOnce.class, FlatPair.class, LootOdds.class, GrassTrailGuard.class, BigSounds.class, DepthPages.class, ZoneLists.class, EntityTagRepair.class, RegionNullGuard.class, BikeLamp.class, PoolReturnGuard.class, LogBuffer.class, VehicleAskOnce.class, ApplianceIdle.class, TileValues.class, MapCells.class, RecipeItems.class, AnimReload.class, WornSlot.class, SaveNoPause.class, ChunkEdge.class, AnimRecorderIdle.class, ChatShowing.class, LootDefer.class, ChunkLeave.class, LuaChecksumSkip.class, VboRunCensus.class, SmPatchesModels.class, VpPatches.class, XegPatches.class, ShelfPatches.class, KjewPatches.class, CaseFs.class, VpRawget.class, VpLightNeighbour.class, VpMeshBudget.class, AtmPatches.class, VhPatches.class, VppPatches.class, PrPatches.class, Patches.class, DeliveryPatches.class, LuaPatches.class, CorePatches.class, ScriptPatches.class, EnumPatches.class, UiPatches.class, MapPatches.class,
        ConeTime.class,   // @dev
        TexPatches.class,
        CharacterTexPatches.class,
        SoundPatches.class, WorldPatches.class, ChunkPatches.class, LogPatches.class, ZombiePatches.class, GpuPatches.class, CensusPatches.class,
        VehiclePatches.class, StreamPatches.class, LoadPatches.class, RuntimePatches.class, DevPatches.class, CameraPatches.class, ClockPatches.class, ShaderBinaryPatches.class,
        ServerPatches.class, HostPatches.class, MpClientPatches.class, NetStatsPatches.class, TsarPatches.class,
        DistributionInsertPatches.class, ModelPatches.class, ModScanPatches.class, BootDirPatches.class, LightingPatches.class, BootPatches.class,
        CpuPatches.class, GlPatches.class, TelemetryPatches.class, PathPatches.class, SquareDeferPatches.class, PipePatches.class, WindGate.class,
        LateGlobals.class,
        pzbutter.horde.HordeCorePatches.class, MetaGridBounds.class, EmptyTick.class, DeadBodyFast.class, WorldExit.class, WorldExitCleanup.class, ChunkCrcFast.class, DebugDumpSkip.class, StatIdleGate.class, MpStreamWake.class, MapVisitedUpload.class, GlRestoreBatch.class, BlendAttribCache.class, WhitelistIndex.class, XmlShare.class, VisPolyOrphan.class, TranslatorFast.class, WorldMapFast.class, pzbutter.horde.HordeSchedPatches.class, pzbutter.horde.HordeAnimPatches.class, pzbutter.horde.HordeRenderPatches.class, pzbutter.horde.HordePerfPatches.class, NativeLeakFixes.class, ServerLeakFixes.class, FboPoolTrim.class, RenderPoolFixes.class, ProcessItemsFast.class};

    private static final String PATCH = "Lme/zed_0xff/zombie_buddy/Patch;";
    private static final String ON_ENTER = "Lme/zed_0xff/zombie_buddy/Patch$OnEnter;";
    private static final String ON_EXIT = "Lme/zed_0xff/zombie_buddy/Patch$OnExit;";
    private static final String RETURN = "Lme/zed_0xff/zombie_buddy/Patch$Return;";
    private static final String ARGUMENT = "Lme/zed_0xff/zombie_buddy/Patch$Argument;";
    private static final String THIS = "Lme/zed_0xff/zombie_buddy/Patch$This;";
    private static final String ALL_ARGUMENTS = "Lme/zed_0xff/zombie_buddy/Patch$AllArguments;";
    private static final String THROWN = "Lme/zed_0xff/zombie_buddy/Patch$Thrown;";
    private static final byte[] PATCH_ASCII = "me/zed_0xff/zombie_buddy/Patch".getBytes(StandardCharsets.US_ASCII);

    // ---- the keys each holder's advice reaches (the feature switches only: never enabled or frameLog): @Uses on the holder or its outer class ----

    /** The holder's @Uses, else its declaring class's, else empty. */
    static String[] keysOf(Class<?> holder) {
        Uses u = holder.getAnnotation(Uses.class);
        if (u == null && holder.getDeclaringClass() != null) u = holder.getDeclaringClass().getAnnotation(Uses.class);
        return u == null ? new String[0] : u.value();
    }

    /**
     * Outer.Holder to the settings keys whose code path that holder's advice reaches, read from @Uses. Forcing these off makes the
     * holder's advice a pass-through (a key that is stock-true, such as driveTreeCutaway, is answered true; see
     * Settings.STOCK_ON). A new holder without @Uses fails keysTableCoversEveryHolder.
     */
    static final Map<String, String[]> KEYS = keysFromHolders();

    private static Map<String, String[]> keysFromHolders() {
        Map<String, String[]> m = new java.util.HashMap<>();
        for (Class<?> outer : OUTERS)
            for (Class<?> c : outer.getDeclaredClasses())
                if (c.isAnnotationPresent(me.zed_0xff.zombie_buddy.Patch.class)) m.put(outer.getSimpleName() + "." + c.getSimpleName(), keysOf(c));
        return java.util.Collections.unmodifiableMap(m);
    }

    // ---- reading @Patch annotations without loading the class ----

    /**
     * The @Patch of one class file: className and methodName, and whether the patch replaces stock (isAdvice false, an
     * OnEnter with skipOn true, a Return, Argument, This or AllArguments with readOnly false). Empty for a class without @Patch.
     */
    static List<Target> scanClass(byte[] classFile, String where) {
        if (classFile == null || indexOf(classFile, PATCH_ASCII) < 0) return List.of();   // most classes: skip the parse
        ClassModel cm = ClassFile.of().parse(classFile);
        String cls = null, method = null;
        boolean replaces = false, patched = false, advice = true, skips = false, enters = false, exits = false;
        for (Attribute<?> a : cm.attributes()) {
            if (!(a instanceof RuntimeVisibleAnnotationsAttribute rva)) continue;
            for (Annotation an : rva.annotations()) {
                if (!an.className().stringValue().equals(PATCH)) continue;
                patched = true;
                for (var e : an.elements()) {
                    String n = e.name().stringValue();
                    if (n.equals("className") && e.value() instanceof AnnotationValue.OfString s) cls = s.stringValue();
                    else if (n.equals("methodName") && e.value() instanceof AnnotationValue.OfString s) method = s.stringValue();
                    else if (n.equals("isAdvice") && e.value() instanceof AnnotationValue.OfBoolean b && !b.booleanValue()) { replaces = true; advice = false; }
                }
            }
        }
        if (!patched || cls == null || method == null) return List.of();
        for (MethodModel mm : cm.methods()) {
            for (Attribute<?> a : mm.attributes()) {
                if (a instanceof RuntimeVisibleAnnotationsAttribute rva) {
                    for (Annotation an : rva.annotations()) {
                        String cn = an.className().stringValue();
                        if (cn.equals(ON_ENTER)) {
                            enters = true;
                            if (flagIs(an, "skipOn", true, false)) { replaces = true; skips = true; }
                        } else if (cn.equals(ON_EXIT)) exits = true;
                    }
                } else if (a instanceof RuntimeVisibleParameterAnnotationsAttribute rpa) {
                    for (List<Annotation> one : rpa.parameterAnnotations())
                        for (Annotation an : one) {
                            String n = an.className().stringValue();
                            if ((n.equals(RETURN) || n.equals(ARGUMENT) || n.equals(THIS) || n.equals(ALL_ARGUMENTS) || n.equals(THROWN)) && flagIs(an, "readOnly", false, true)) replaces = true;
                        }
                }
            }
        }
        String mode = !advice ? "replace" : skips ? "skip" : enters && exits ? "enter+exit" : exits ? "exit" : "enter";
        return List.of(new Target(cls, method, replaces, where, mode, ""));
    }

    /** True when the annotation's boolean element has the wanted value; dflt is the element's declared default. */
    private static boolean flagIs(Annotation an, String element, boolean wanted, boolean dflt) {
        for (var e : an.elements())
            if (e.name().stringValue().equals(element) && e.value() instanceof AnnotationValue.OfBoolean b) return b.booleanValue() == wanted;
        return dflt == wanted;
    }

    private static int indexOf(byte[] hay, byte[] needle) {
        outer:
        for (int i = 0, last = hay.length - needle.length; i <= last; i++) {
            for (int j = 0; j < needle.length; j++) if (hay[i + j] != needle[j]) continue outer;
            return i;
        }
        return -1;
    }

    /** Results of scanning one third-party mod jar: its @Patch targets and any classes calling glPopAttrib/glPopClientAttrib. */
    record JarScan(List<Target> targets, List<String> glPopClasses) {}

    /** scanClass over every class entry of a jar; an entry that does not parse is skipped. */
    static List<Target> scanJar(Path jar) throws IOException {
        return scanJarAll(jar).targets();
    }

    /** Single-pass jar scan collecting both @Patch targets and non-patch classes that call glPopAttrib/glPopClientAttrib. */
    static JarScan scanJarAll(Path jar) throws IOException {
        List<Target> out = new ArrayList<>();
        Set<String> pops = new TreeSet<>();
        String where = String.valueOf(jar.getFileName());
        try (ZipFile z = new ZipFile(jar.toFile())) {
            for (var en = z.entries(); en.hasMoreElements(); ) {
                ZipEntry e = en.nextElement();
                String name = e.getName();
                if (e.isDirectory() || !name.endsWith(".class")) continue;
                try (InputStream in = z.getInputStream(e)) {
                    byte[] bytes = in.readAllBytes();
                    out.addAll(scanClass(bytes, where));
                    if (GlPops.callsPop(bytes)) pops.add(name.substring(0, name.length() - 6).replace('/', '.'));
                }
                catch (RuntimeException | LinkageError bad) { /* a class this parser cannot read patches nothing we can see */ }
            }
        }
        return new JarScan(out, List.copyOf(pops));
    }

    /** PZ Butter's own holders, from the class files of the nested classes of OUTERS. */
    private static volatile List<Target> oursMemo;

    static void resetOursForTest() { oursMemo = null; }

    /** Computed once: the holder scan reads about 300 class files. */
    static List<Target> ours() {
        List<Target> m = oursMemo;
        if (m == null) oursMemo = m = List.copyOf(scanOuters(OUTERS));
        return m;
    }

    private static List<Target> scanOuters(Class<?>[] outers) {
        List<Target> out = new ArrayList<>();
        for (Class<?> outer : outers)
            for (Class<?> c : outer.getDeclaredClasses()) {
                try {
                    String owner = String.join(",", keysOf(c));
                    for (Target t : scanClass(classBytes(c), outer.getSimpleName() + "." + c.getSimpleName()))
                        out.add(new Target(t.className(), t.methodName(), t.replaces(), t.where(), t.mode(), owner));
                }
                catch (IOException | RuntimeException | LinkageError e) { Log.say("modCompat: cannot read " + c.getName() + ": " + e); }
            }
        return out;
    }

    private static byte[] classBytes(Class<?> c) throws IOException {
        String n = c.getName();
        try (InputStream in = c.getResourceAsStream(n.substring(n.lastIndexOf('.') + 1) + ".class")) { return in == null ? null : in.readAllBytes(); }
    }

    // ---- conflicts ----

    /** ZombieBuddy's method pattern (SyntaxSugar.methodMatcher): * all, &lt;init&gt;, /regex/, *x*, *x, x*, else equal. */
    static boolean nameMatches(String pattern, String method) {
        if (pattern.equals("*")) return true;
        if (pattern.equals("<init>")) return method.equals("<init>");
        int n = pattern.length();
        if (n >= 2 && pattern.startsWith("*") && pattern.endsWith("*")) return method.contains(pattern.substring(1, n - 1));
        if (pattern.startsWith("*")) return method.endsWith(pattern.substring(1));
        if (pattern.endsWith("*")) return method.startsWith(pattern.substring(0, n - 1));
        if (n >= 2 && pattern.startsWith("/") && pattern.endsWith("/")) {
            try { return method.matches(pattern.substring(1, n - 1)); }
            catch (RuntimeException badRegex) { return false; }
        }
        return method.equals(pattern);
    }

    /** {ourWhere, class.method, theirWhere, side, theirMode} for each pair on one game method where at least one side replaces stock. */
    static List<String[]> conflicts(List<Target> ours, List<Target> theirs) {
        List<String[]> out = new ArrayList<>();
        if (ours.isEmpty() || theirs.isEmpty()) return out;
        Map<String, List<Target>> byClass = java.util.HashMap.newHashMap(theirs.size());
        for (Target t : theirs) byClass.computeIfAbsent(t.className(), k -> new ArrayList<>(2)).add(t);
        for (Target o : ours) {
            List<Target> bucket = byClass.get(o.className());
            if (bucket == null) continue;
            for (int i = 0, n = bucket.size(); i < n; i++) {
                Target t = bucket.get(i);
                if (!o.replaces() && !t.replaces()) continue;   // two observing advices compose
                if (!nameMatches(t.methodName(), o.methodName())) continue;
                out.add(new String[] {o.where(), o.className() + "." + o.methodName(), t.where(), o.replaces() && t.replaces() ? "both" : o.replaces() ? "ours" : "theirs", t.mode()});
            }
        }
        return out;
    }

    /**
     * off: nothing. report: one log line per overlap. auto: the same, plus the keys of every holder where the other mod
     * replaces stock (both replace or theirs replaces; a read-only observer on our skipOn hook is reported without switching off
     * our optimization). report returns an empty set.
     */
    static Set<String> apply(String mode, List<Target> ours, List<Target> theirs, Consumer<String> log) {
        if (!mode.equals("report") && !mode.equals("auto")) return Set.of();
        Set<String> lines = new LinkedHashSet<>();
        Set<String> keys = new TreeSet<>();
        for (String[] c : conflicts(ours, theirs)) {
            String[] held = HolderKeys.narrow(c[0], KEYS.get(c[0]));   // the parts the bytecode reads, read now: only a conflict pays for it
            if (held == null) held = new String[0];
            // Expand FrameEnd only when the other mod fully replaces frameStep (isAdvice=false), not for a ByteBuddy skip/observer advice
            if (c[0].equals("Patches.Frame") && (c.length < 5 || c[4].isEmpty() || c[4].equals("replace")))
                held = java.util.stream.Stream.concat(java.util.Arrays.stream(held), HolderKeys.frameEnd().stream()).distinct().toArray(String[]::new);
            String who = c[3].equals("ours") ? "PZ Butter replaces" : c[3].equals("theirs") ? "the other mod replaces" : "both replace";
            lines.add(Log.PREFIX + "modCompat: " + c[2] + " patches " + c[1] + " (" + who + " the game method); PZ Butter " + c[0] + ": "
                + (held.length == 0 ? "no key" : String.join(", ", held)));
            if (c[3].equals("ours")) continue;   // read-only observer on our optimization: report without sacrificing FPS
            for (String k : held) {
                Keys.Key key = Keys.BY_NAME.get(k);
                if (key == null || key.group() != Keys.Group.DEV) keys.add(k);   // harness switches are no feature (R-383: devAutoContinue stood down)
            }
        }
        lines.forEach(log);
        if (!mode.equals("auto")) return Set.of();
        if (!keys.isEmpty()) log.accept(Log.PREFIX + "modCompat: switched off " + String.join(", ", keys) + " (modCompat=auto)");
        return keys;
    }

    /** {theirWhere, class.method, replaces|observes, rewriteKeys} for each third-party @Patch targeting a class in Rewrites.ALL. */
    static List<String[]> rewriteConflicts(List<Rewrites.R> rewrites, List<Target> theirs) {
        Map<String, Set<String>> byClass = new java.util.HashMap<>();
        for (Rewrites.R r : rewrites) {
            if ("hordeOpen".equals(r.key())) continue;   // visibility widening only, no method-body change
            Set<String> ks = byClass.computeIfAbsent(r.cls().replace('/', '.'), k -> new TreeSet<>());
            ks.add(r.key());
            ks.addAll(r.alsoBy());   // a rewrite another key switches on is still a rewrite of the class
        }
        List<String[]> out = new ArrayList<>();
        for (Target t : theirs) {
            Set<String> keys = byClass.get(t.className());
            if (keys == null || keys.isEmpty()) continue;
            out.add(new String[] {t.where(), t.className() + "." + t.methodName(), t.replaces() ? "replaces" : "observes", String.join(", ", keys)});
        }
        return out;
    }

    /** Reports third-party @Patch targets on classes rewritten by Rewrites.ALL (report-only: FastTransform already ran in premain). */
    static void reportRewrites(String mode, List<Rewrites.R> rewrites, List<Target> theirs, Consumer<String> log) {
        if (!mode.equals("report") && !mode.equals("auto")) return;
        Set<String> lines = new LinkedHashSet<>();
        for (String[] c : rewriteConflicts(rewrites, theirs))
            lines.add(Log.PREFIX + "modCompat: " + c[0] + " patches " + c[1] + " (" + c[2] + " on class rewritten by PZ Butter): " + c[3]);
        lines.forEach(log);
    }

    /** Reports third-party jars whose bytecode calls glPopAttrib/glPopClientAttrib (handled at load by GlPops). */
    static void reportGlPops(String mode, Map<String, List<String>> popsByJar, Consumer<String> log) {
        if (!mode.equals("report") && !mode.equals("auto")) return;
        for (var e : popsByJar.entrySet()) {
            if (e.getValue().isEmpty()) continue;
            log.accept(Log.PREFIX + "modCompat: " + e.getKey() + " calls glPopAttrib/glPopClientAttrib in "
                + String.join(", ", e.getValue()) + " (GL state shadow invalidated by GlPops)");
        }
    }

    static boolean jarHas(Path jar, String entry) {
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(jar.toFile())) { return z.getEntry(entry) != null; }
        catch (Throwable t) { return false; }
    }

    // ---- ZombieBuddy's jar list ----

    /**
     * The approved Java mod jars ZombieBuddy knows (Loader.g_jarLoadStatus values with decision TRUE) except ours; null,
     * after one log line, when ZombieBuddy has no such list (another version).
     */
    static List<Path> jarList() {
        try {
            Map<?, ?> status = ZbAccess.jarLoadStatus();
            if (status == null) { Log.say("modCompat: no ZombieBuddy jar list"); return null; }
            return jarsFrom(status, ownJar());
        } catch (Throwable t) {
            Log.say("modCompat: no ZombieBuddy jar list");
            return null;
        }
    }

    /** jarList, empty when there is none. */
    static List<Path> otherJars() {
        List<Path> l = jarList();
        return l == null ? List.of() : l;
    }

    /** The jars of the JavaModLoadState values (record accessors decision() and jarPath()) that were loaded, minus own. */
    static List<Path> jarsFrom(Map<?, ?> status, Path own) throws Throwable {
        List<Path> out = new ArrayList<>();
        Collection<?> states = status.values();
        MethodHandle decision = null, jarPath = null;
        for (Object s : states) {
            if (s == null) continue;
            if (decision == null) {
                MethodHandles.Lookup l = Game.lookup(s.getClass());
                decision = l.findVirtual(s.getClass(), "decision", MethodType.methodType(Boolean.class));
                jarPath = l.findVirtual(s.getClass(), "jarPath", MethodType.methodType(Path.class));
            }
            if (!Boolean.TRUE.equals((Boolean) decision.invoke(s))) continue;
            Path p = (Path) jarPath.invoke(s);
            if (p != null && !isOurs(p, own)) out.add(p);
        }
        return out;
    }

    /** The jar (or directory) this class was loaded from, or null. */
    static Path ownJar() {
        try { return Path.of(ModCompat.class.getProtectionDomain().getCodeSource().getLocation().toURI()); }
        catch (Throwable t) { return null; }
    }

    private static boolean isOurs(Path p, Path own) {
        try {
            if (own != null && (p.toAbsolutePath().normalize().equals(own.toAbsolutePath().normalize()) || p.toRealPath().equals(own.toRealPath()))) return true;
            if (java.nio.file.Files.isRegularFile(p))   // a copy of our jar under another path
                try (ZipFile z = new ZipFile(p.toFile())) { return z.getEntry("pzbutter/ModCompat.class") != null; }
        } catch (Throwable t) { /* unreadable: scanned (and reported) later */ }
        return false;
    }

    // ---- stand down by default (C-444): rewrites are in before Main can scan, so Main saves what stands down and the next premain forces it ----

    /** The keys this launch's premain forced; WovenManifest.runtime records them, so a change rebuilds the woven jar. */
    static volatile Set<String> stoodDown = Set.of();

    private static Path saved() { return Dirs.state("stand-down.properties").toPath(); }

    /** Premain, before any rewrite arms. A missing or damaged file forces nothing. */
    static void premain() {
        try {
            if (!Settings.mode("modCompat").equals("auto")) return;
            stoodDown = readSaved(saved());
            Settings.force(stoodDown);
            if (!stoodDown.isEmpty()) Log.say("modCompat: standing down as saved last launch: " + String.join(", ", stoodDown));
        } catch (Throwable t) {
            Log.say("modCompat premain failed: " + t);
        }
    }

    /** One known key per line; anything else is ignored. */
    static Set<String> readSaved(Path f) {
        try {
            Set<String> out = new TreeSet<>();
            for (String l : java.nio.file.Files.readAllLines(f)) if (Keys.BY_NAME.containsKey(l.trim())) out.add(l.trim());
            return out;
        } catch (IOException | RuntimeException e) { return Set.of(); }
    }

    static void writeSaved(Path f, Set<String> keys) {
        try {
            if (keys.isEmpty()) java.nio.file.Files.deleteIfExists(f);
            else {
                java.nio.file.Files.createDirectories(f.toAbsolutePath().getParent());
                java.nio.file.Files.write(f, new TreeSet<>(keys));
            }
        } catch (IOException | RuntimeException e) { Log.say("modCompat: cannot save " + f + ": " + e); }
    }

    /**
     * Forces at Main what can still be taken back, and returns it: a key that would switch off a rewrite already in the classes, read directly
     * or through its unit, waits for the next launch (R-295: a later retransform without the rewrite changes the class shape and fails).
     */
    static Set<String> forceLate(Set<String> keys, List<Rewrites.R> rewrites) {
        List<Rewrites.R> armed = rewrites.stream().filter(Rewrites.R::enabled).toList();
        Set<String> took = new TreeSet<>();
        for (String k : keys) {
            if (Settings.forced(k)) continue;
            Settings.force(List.of(k));
            if (armed.stream().allMatch(Rewrites.R::enabled)) took.add(k);
            else Settings.unforce(k);
        }
        return took;
    }

    /** The keys that switch a rewrite on. */
    private static Set<String> rewriteKeys(Rewrites.R r) {
        Set<String> out = new TreeSet<>(r.alsoBy());
        out.add(r.key());
        return out;
    }

    /**
     * Keys of the rewrites that edit a method another mod replaces (an observing patch composes). The edited methods are read off the rewrite
     * itself, run on the stock bytes; a rewrite that cannot be run here counts as overlapping.
     */
    static Set<String> replacedRewrites(List<Rewrites.R> rewrites, List<Target> theirs, java.util.function.Function<String, byte[]> stock,
            Consumer<String> log) {
        Set<String> out = new TreeSet<>();
        for (Target t : theirs) {
            if (!t.replaces()) continue;
            for (Rewrites.R r : rewrites) {
                if (r.key().equals("hordeOpen") || !r.cls().replace('/', '.').equals(t.className())) continue;
                boolean hit = true;
                try {
                    byte[] in = stock.apply(r.cls());
                    byte[] after = r.fn().apply(in, ModCompat.class.getClassLoader());
                    if (after != null) hit = editedMethods(in, after).stream().anyMatch(name -> nameMatches(t.methodName(), name));
                } catch (Throwable cannotTell) { /* hit stays true */ }
                if (!hit) continue;
                log.accept(Log.PREFIX + "modCompat: " + t.where() + " replaces " + t.className() + "." + t.methodName()
                    + ", which our rewrite edits: " + String.join(", ", rewriteKeys(r)));
                out.addAll(rewriteKeys(r));
            }
        }
        return out;
    }

    /** Names of the methods of the stock class whose bytecode the rewrite changed or removed. */
    private static Set<String> editedMethods(byte[] stock, byte[] after) {
        Map<String, byte[]> now = new java.util.HashMap<>();
        for (MethodModel m : ClassFile.of().parse(after).methods()) now.put(m.methodName().stringValue() + m.methodType().stringValue(), code(m));
        Set<String> out = new TreeSet<>();
        for (MethodModel m : ClassFile.of().parse(stock).methods())
            if (!java.util.Arrays.equals(code(m), now.get(m.methodName().stringValue() + m.methodType().stringValue())))
                out.add(m.methodName().stringValue());
        return out;
    }

    private static byte[] code(MethodModel m) {
        return m.code().map(c -> ((java.lang.classfile.attribute.CodeAttribute) c).codeArray()).orElse(new byte[0]);
    }

    private static byte[] stockBytes(String internalName) {
        try (InputStream in = ClassLoader.getSystemResourceAsStream(internalName + ".class")) { return in == null ? null : in.readAllBytes(); }
        catch (IOException e) { return null; }
    }

    /** Main, before any feature init: scan, report, and for auto answer stock for the keys of the holders involved. */
    private static volatile List<Target> theirsMemo = List.of();

    /** The other mods' targets modCompat found at init; empty with modCompat=off. */
    static List<Target> theirs() { return theirsMemo; }

    /** Whether {@link #theirs} was looked up: not with modCompat=off. */
    static boolean scanned() { return scanned; }
    private static volatile boolean scanned;

    /** Whether another mod hooks this method. */
    static boolean hooks(List<Target> theirs, String cls, String method) {
        if (theirs == null) return false;
        for (Target t : theirs) if (t.className().equals(cls) && nameMatches(t.methodName(), method)) return true;
        return false;
    }

    static void init() {
        Log.replayEarly();    // C-296: in case ZombieBuddy's loadMods hook did not run
        ModCoords.mainAll();   // before the modCompat=off return: the yield must be forced again after Main's Settings.load (R-294: with off these never ran)
        String m = Settings.mode("modCompat");
        if (m.equals("auto")) Settings.force(stoodDown);   // Main's Settings.load cleared the forced set
        else writeSaved(saved(), Set.of());
        if (m.equals("off")) return;
        try {
            List<Path> jars = jarList();
            if (jars == null) return;
            List<Target> theirs = new ArrayList<>();
            Map<String, List<String>> glPops = new java.util.LinkedHashMap<>();
            for (Path p : jars) {
                if (jarHas(p, LugliCoord.OPT_MARKER) || jarHas(p, LugliCoord.FL_MARKER)) continue;
                try {
                    JarScan scan = scanJarAll(p);
                    theirs.addAll(scan.targets());
                    if (!scan.glPopClasses().isEmpty()) glPops.put(String.valueOf(p.getFileName()), scan.glPopClasses());
                }
                catch (Throwable t) { Log.say("modCompat: cannot scan " + p.getFileName() + ": " + t); }
            }
            theirsMemo = List.copyOf(theirs);
            scanned = true;
            Set<String> off = new TreeSet<>(apply(m, ours(), theirs, System.out::println));
            reportRewrites(m, Rewrites.ALL, theirs, System.out::println);
            reportGlPops(m, glPops, System.out::println);
            if (m.equals("auto")) {
                Set<String> save = new TreeSet<>(off);
                save.addAll(replacedRewrites(Rewrites.ALL, theirs, ModCompat::stockBytes, System.out::println));
                writeSaved(saved(), save);
                Set<String> later = new TreeSet<>(save);
                later.removeAll(forceLate(off, Rewrites.ALL));
                later.removeAll(stoodDown);
                if (!later.isEmpty()) Log.say("modCompat: stand down from the next launch: " + String.join(", ", later));
            }
            Log.say("modCompat=" + m + ": " + jars.size() + " other Java mod" + (jars.size() == 1 ? "" : "s") + " scanned"
                + (off.isEmpty() ? "" : ", " + off.size() + " key" + (off.size() == 1 ? "" : "s") + " switched off"));
        } catch (Throwable t) {
            Log.say("modCompat failed: " + t);
        }
    }

    // ---- Patch table & own-overlap report (folded from PatchTable) ----

    /** yielded: owner key forced off. foreign: another jar replaces stock on the same method. on: owner key active. Else off. */
    static String patchState(Target t, List<Target> theirs) {
        String[] keys = t.owner().isEmpty() ? new String[0] : t.owner().split(",");
        for (String k : keys) if (Settings.forced(k)) return "yielded";
        for (Target o : theirs)
            if (o.replaces() && o.className().equals(t.className()) && nameMatches(o.methodName(), t.methodName())) return "foreign";
        for (String k : keys) if (reads(k)) return "on";
        return "off";
    }

    private static boolean reads(String k) { return Keys.BY_NAME.containsKey(k) && Settings.active(k); }

    /** One line per own target, sorted: patch: class.method | mode | owner keys | state. */
    static List<String> patchTable(List<Target> ours, List<Target> theirs) {
        TreeSet<String> out = new TreeSet<>();
        for (Target t : ours)
            out.add("patch: " + t.className() + "." + t.methodName() + " | " + t.mode() + " | " + t.owner() + " | " + patchState(t, theirs));
        return new ArrayList<>(out);
    }

    /** Lines without the prefix: one per unordered pair of own holders on one method where one replaces stock, then the count. */
    static List<String> patchReport() {
        List<Target> ours = ours();
        TreeSet<String> overlaps = new TreeSet<>();
        for (String[] c : conflicts(ours, ours)) {
            if (c[0].compareTo(c[2]) >= 0) continue;
            overlaps.add("patches: overlap " + c[1] + ": " + c[0] + " + " + c[2] + " (" + (c[3].equals("both") ? "both" : "one") + ")");
        }
        int on = 0, off = 0, yielded = 0, foreign = 0;
        List<Target> theirs = theirs();
        for (Target t : ours) {
            switch (patchState(t, theirs)) {
                case "on" -> on++;
                case "yielded" -> yielded++;
                case "foreign" -> foreign++;
                default -> off++;
            }
        }
        List<String> out = new ArrayList<>(overlaps);
        out.add("patches: " + ours.size() + " targets (" + on + " on, " + off + " off, " + yielded + " yielded, " + foreign + " foreign), " + overlaps.size() + " overlaps");
        return out;
    }

    static void reportPatchTable() {
        try {
            if (Settings.flag("patchTable")) for (String l : patchTable(ours(), theirs())) Log.say(l);
            for (String l : patchReport()) Log.say(l);
        } catch (Throwable ignored) {}
    }
}
