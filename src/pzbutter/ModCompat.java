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
 * stock for the PZ Butter keys of the holders involved (Settings.forcedOff). Runs once, from Main, before any feature
 * init reads its key. Every failure ends in one log line and no change.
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
    static final Class<?>[] OUTERS = {SmPatchesModels.class, VpPatches.class, XegPatches.class, ShelfPatches.class, AtmPatches.class, VhPatches.class, VppPatches.class, PrPatches.class, Patches.class, DeliveryPatches.class, LuaPatches.class, CorePatches.class, ScriptPatches.class, EnumPatches.class, UiPatches.class, MapPatches.class,
        TexPatches.class,
        CharacterTexPatches.class,
        SoundPatches.class, WorldPatches.class, ChunkPatches.class, LogPatches.class, ZombiePatches.class, GpuPatches.class, CensusPatches.class,
        VehiclePatches.class, StreamPatches.class, LoadPatches.class, RuntimePatches.class, DevPatches.class, CameraPatches.class, ClockPatches.class, ShaderBinaryPatches.class,
        ServerPatches.class, HostPatches.class, MpClientPatches.class, NetStatsPatches.class, ThirdPartyPatches.class, TsarPatches.class,
        DistributionInsertPatches.class, ModelPatches.class, ModScanPatches.class, BootDirPatches.class, LightingPatches.class, BootPatches.class,
        CpuPatches.class, GlPatches.class, TelemetryPatches.class, PathPatches.class, SquareDeferPatches.class, PipePatches.class, WindGate.class,
        LateGlobals.class};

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

    /** scanClass over every class entry of a jar; an entry that does not parse is skipped. */
    static List<Target> scanJar(Path jar) throws IOException {
        List<Target> out = new ArrayList<>();
        String where = String.valueOf(jar.getFileName());
        try (ZipFile z = new ZipFile(jar.toFile())) {
            for (var en = z.entries(); en.hasMoreElements(); ) {
                ZipEntry e = en.nextElement();
                if (e.isDirectory() || !e.getName().endsWith(".class")) continue;
                try (InputStream in = z.getInputStream(e)) { out.addAll(scanClass(in.readAllBytes(), where)); }
                catch (RuntimeException | LinkageError bad) { /* a class this parser cannot read patches nothing we can see */ }
            }
        }
        return out;
    }

    /** PZ Butter's own holders, from the class files of the nested classes of OUTERS. */
    private static volatile List<Target> oursMemo;

    static void resetOursForTest() { oursMemo = null; }

    /** Computed once: the holder scan reads about 300 class files. */
    static List<Target> ours() {
        List<Target> m = oursMemo;
        if (m == null) oursMemo = m = List.copyOf(scanOurs());
        return m;
    }

    private static List<Target> scanOurs() {
        List<Target> out = new ArrayList<>();
        for (Class<?> outer : OUTERS)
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

    /** {ourWhere, class.method, theirWhere, side} for each pair on one game method where at least one side replaces stock. */
    static List<String[]> conflicts(List<Target> ours, List<Target> theirs) {
        List<String[]> out = new ArrayList<>();
        for (Target o : ours)
            for (Target t : theirs) {
                if (!o.className().equals(t.className()) || !nameMatches(t.methodName(), o.methodName())) continue;
                if (!o.replaces() && !t.replaces()) continue;   // two observing advices compose
                out.add(new String[] {o.where(), o.className() + "." + o.methodName(), t.where(), o.replaces() && t.replaces() ? "both" : o.replaces() ? "ours" : "theirs"});
            }
        return out;
    }

    /**
     * off: nothing. report: one log line per overlap. auto: the same, plus the keys of every holder involved, returned for
     * Settings.forcedOff and listed in a last line. report returns an empty set.
     */
    static Set<String> apply(String mode, List<Target> ours, List<Target> theirs, Consumer<String> log) {
        if (!mode.equals("report") && !mode.equals("auto")) return Set.of();
        Set<String> lines = new LinkedHashSet<>();
        Set<String> keys = new TreeSet<>();
        for (String[] c : conflicts(ours, theirs)) {
            String[] held = HolderParts.of(c[0], KEYS.get(c[0]));
            if (held == null) held = new String[0];
            String who = c[3].equals("ours") ? "PZ Butter replaces" : c[3].equals("theirs") ? "the other mod replaces" : "both replace";
            lines.add(Log.PREFIX + "modCompat: " + c[2] + " patches " + c[1] + " (" + who + " the game method); PZ Butter " + c[0] + ": "
                + (held.length == 0 ? "no key" : String.join(", ", held)));
            keys.addAll(List.of(held));
        }
        lines.forEach(log);
        if (!mode.equals("auto")) return Set.of();
        if (!keys.isEmpty()) log.accept(Log.PREFIX + "modCompat: switched off " + String.join(", ", keys) + " (modCompat=auto)");
        return keys;
    }

    // ---- Plan 32: the Lugli mods ----

    /** Marker class of each Lugli jar -> display name and the keys of ours that cover the same code through class-file rewrites (the holder scan cannot see those). */
    static final String[][] LUGLI = {
        {"lugli/optimizations/Main.class", "Lugli - Optimizations", "windGate", "roomSquareIndex"},
        {"lugli/fastloading/Main.class", "Lugli - Fast Loading", "modInfoPrefetch", "logoSkip"},
    };

    /**
     * One line per (Lugli mod, key of ours that is on) pair. auto: the keys are returned for Settings.forcedOff and listed in a last line;
     * report returns an empty set. {@code has} says whether a jar holds a marker class, {@code keyOn} whether a key is on.
     */
    static Set<String> lugli(String mode, List<Path> jars, java.util.function.BiPredicate<Path, String> has, java.util.function.Predicate<String> keyOn, Consumer<String> log) {
        if (!mode.equals("report") && !mode.equals("auto")) return Set.of();
        Set<String> keys = new TreeSet<>();
        for (Path jar : jars)
            for (String[] l : LUGLI) {
                if (!has.test(jar, l[0])) continue;
                for (int i = 2; i < l.length; i++) {
                    if (!keyOn.test(l[i])) continue;
                    log.accept(Log.PREFIX + "modCompat: " + l[1] + " is installed and patches the same game code as PZ Butter " + l[i] + " (a class-file rewrite, so the patch list above does not show it)");
                    keys.add(l[i]);
                }
            }
        if (!mode.equals("auto")) return Set.of();
        if (!keys.isEmpty()) log.accept(Log.PREFIX + "modCompat: switched off " + String.join(", ", keys) + " (modCompat=auto, Lugli mod installed)");
        return keys;
    }

    static boolean jarHas(Path jar, String entry) {
        try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(jar.toFile())) { return z.getEntry(entry) != null; }
        catch (Throwable t) { return false; }
    }

    // ---- ZombieBuddy's jar list ----

    /** off without the master switch; else modCompat as report or auto, anything else off (the profile may set it). */
    static String mode() {
        if (!Settings.enabled) return "off";
        String v = Settings.raw("modCompat");
        v = v == null ? "off" : v.trim().toLowerCase(java.util.Locale.ROOT);
        return v.equals("report") || v.equals("auto") ? v : "off";
    }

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

    /** Main, before any feature init: scan, report, and for auto answer stock for the keys of the holders involved. */
    private static volatile List<Target> theirsMemo = List.of();

    /** The other mods' targets modCompat found at init; empty with modCompat=off. */
    static List<Target> theirs() { return theirsMemo; }

    static void init() {
        String m = mode();
        if (!m.equals("off")) {
            try {
                List<Path> jars = jarList();
                if (jars != null) {
                    List<Target> theirs = new ArrayList<>();
                    for (Path p : jars) {
                        try { theirs.addAll(scanJar(p)); }
                        catch (Throwable t) { Log.say("modCompat: cannot scan " + p.getFileName() + ": " + t); }
                    }
                    theirsMemo = List.copyOf(theirs);
                    Set<String> off = new TreeSet<>(apply(m, ours(), theirs, System.out::println));
                    off.addAll(lugli(m, jars, ModCompat::jarHas, Settings::flag, System.out::println));
                    Settings.force(off);
                    Log.say("modCompat=" + m + ": " + jars.size() + " other Java mod" + (jars.size() == 1 ? "" : "s") + " scanned"
                        + (off.isEmpty() ? "" : ", " + off.size() + " key" + (off.size() == 1 ? "" : "s") + " switched off"));
                }
            } catch (Throwable t) {
                Log.say("modCompat failed: " + t);
            }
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

    private static boolean reads(String k) {
        Keys.Key key = Keys.BY_NAME.get(k);
        if (key == null) return false;
        return switch (key.type()) {
            case FLAG -> Settings.flag(k);
            case NUM -> Settings.num(k) != Integer.parseInt(key.dflt());
            case MODE -> !Settings.mode(k).equals(key.dflt());
            case TEXT -> !Settings.text(k).equals(key.dflt());
        };
    }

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
