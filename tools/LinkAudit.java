import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.AnnotationValue;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.zip.ZipFile;

/**
 * Which members other mods' jars use that the running game no longer has, or no longer lets them use. The JVM only finds out when the
 * line runs (NoSuchFieldError, NoSuchMethodError, IllegalAccessError, IncompatibleClassChangeError), so a feature dies late and quietly.
 *   java tools/LinkAudit.java BASE_JAR[:BASE_JAR...] OVERLAY_JAR|- MOD_JAR...
 * BASE: the game jar and ZombieBuddy.jar. OVERLAY: pz-luajit's jar, whose shadow/ classes replace the game's (- for none).
 * One line per finding: jar TAB kind TAB class.method TAB member; kinds: missing, class-missing, private, protected, package, kind
 * (interface called as class or the other way), target (a @Patch whose class or method is not there). "advice" is added when the
 * using class is a @Patch: ZombieBuddy inlines its body into the target class, where private members can be fine. Exit 0 always.
 */
public class LinkAudit {
    record Member(String owner, int flags) {}

    static final Map<String, byte[]> BYTES = new HashMap<>();     // internal name -> class file, base and overlay and all mods
    static final Map<String, ClassModel> MODELS = new HashMap<>();
    static final String PATCH = "Lme/zed_0xff/zombie_buddy/Patch;";

    public static void main(String[] a) throws Exception {
        for (String j : a[0].split(":")) read(Path.of(j), "", false);
        if (!a[1].equals("-")) read(Path.of(a[1]), "shadow/", true);
        Map<String, List<String>> own = new java.util.LinkedHashMap<>();
        for (int i = 2; i < a.length; i++) own.put(a[i], read(Path.of(a[i]), "", false));
        for (var e : own.entrySet()) {
            var out = new TreeSet<String>();
            for (String c : e.getValue()) audit(c, out);
            String jar = Path.of(e.getKey()).getFileName().toString();
            for (String l : out) System.out.println(jar + "\t" + l);
        }
    }

    /** Adds the jar's classes under prefix; a class that is already known stays unless replace. Returns the names it added. */
    static List<String> read(Path jar, String prefix, boolean replace) throws Exception {
        var names = new ArrayList<String>();
        try (ZipFile z = new ZipFile(jar.toFile())) {
            for (var en = z.entries(); en.hasMoreElements(); ) {
                var x = en.nextElement();
                String n = x.getName();
                if (!n.startsWith(prefix) || !n.endsWith(".class") || n.startsWith("META-INF/")) continue;
                n = n.substring(prefix.length(), n.length() - 6);
                byte[] b = z.getInputStream(x).readAllBytes();
                if (replace) BYTES.put(n, b);
                else if (BYTES.putIfAbsent(n, b) != null) continue;
                names.add(n);
            }
        }
        return names;
    }

    static ClassModel model(String n) throws Exception {
        ClassModel m = MODELS.get(n);
        if (m != null) return m;
        byte[] b = BYTES.get(n);
        if (b == null && !n.startsWith("[")) try (var in = ClassLoader.getSystemResourceAsStream(n + ".class")) { if (in != null) b = in.readAllBytes(); }
        if (b == null) return null;
        MODELS.put(n, m = ClassFile.of().parse(b));
        return m;
    }

    /** The declaration the JVM would resolve to, searching superclasses and interfaces; null when there is none. */
    static Member find(String owner, String name, String desc, boolean method) throws Exception {
        ClassModel m = model(owner);
        if (m == null) return new Member(owner, 1);   // outside the audited jars: no opinion
        if (method) {
            for (MethodModel x : m.methods())
                if (x.methodName().equalsString(name) && (x.methodType().equalsString(desc) || signaturePolymorphic(owner))) return new Member(owner, x.flags().flagsMask());
        } else for (var x : m.fields())
            if (x.fieldName().equalsString(name) && x.fieldType().equalsString(desc)) return new Member(owner, x.flags().flagsMask());
        for (var i : m.interfaces()) {
            Member r = find(i.asInternalName(), name, desc, method);
            if (r != null) return r;
        }
        if (m.superclass().isPresent()) return find(m.superclass().get().asInternalName(), name, desc, method);
        return method && isInterface(m) ? find("java/lang/Object", name, desc, true) : null;
    }

    static boolean signaturePolymorphic(String owner) { return owner.equals("java/lang/invoke/MethodHandle") || owner.equals("java/lang/invoke/VarHandle"); }

    static boolean isInterface(ClassModel m) { return (m.flags().flagsMask() & ClassFile.ACC_INTERFACE) != 0; }

    static String pkg(String n) { return n.substring(0, Math.max(0, n.lastIndexOf('/'))); }

    static boolean isSubclass(String c, String of) throws Exception {
        for (String x = c; x != null; ) {
            if (x.equals(of)) return true;
            ClassModel m = model(x);
            x = m == null || m.superclass().isEmpty() ? null : m.superclass().get().asInternalName();
        }
        return false;
    }

    static String host(String n) { int i = n.indexOf('$'); return i < 0 ? n : n.substring(0, i); }

    static void audit(String cls, TreeSet<String> out) throws Exception {
        ClassModel m;
        try { m = model(cls); } catch (IllegalArgumentException bad) { return; }
        String advice = target(m, cls, out) ? " advice" : "";
        for (MethodModel mm : m.methods()) {
            if (mm.code().isEmpty()) continue;
            String at = cls + "." + mm.methodName().stringValue();
            for (CodeElement e : mm.code().get()) {
                String owner, name, desc;
                boolean method = e instanceof InvokeInstruction;
                if (e instanceof InvokeInstruction i) { owner = i.owner().asInternalName(); name = i.name().stringValue(); desc = i.type().stringValue(); }
                else if (e instanceof FieldInstruction f) { owner = f.owner().asInternalName(); name = f.name().stringValue(); desc = f.type().stringValue(); }
                else continue;
                if (owner.startsWith("[") || host(owner).equals(host(cls))) continue;
                String member = owner + "." + name + (method ? desc : ":" + desc);
                ClassModel om = model(owner);
                if (om == null) {
                    if (owner.startsWith("zombie/") || owner.startsWith("se/krka/") || owner.startsWith("viewpoint/")) out.add("class-missing" + advice + "\t" + at + "\t" + member);
                    continue;
                }
                Member r = find(owner, name, desc, method);
                if (r == null) { out.add("missing" + advice + "\t" + at + "\t" + member); continue; }
                if (e instanceof InvokeInstruction i && i.isInterface() != isInterface(om)) out.add("kind" + advice + "\t" + at + "\t" + member);
                int f = r.flags();
                if ((f & ClassFile.ACC_PUBLIC) != 0 || r.owner().startsWith("java/")) continue;
                if ((f & ClassFile.ACC_PRIVATE) != 0) out.add("private" + advice + "\t" + at + "\t" + member);
                else if (!pkg(r.owner()).equals(pkg(cls)) && (f & ClassFile.ACC_PROTECTED) == 0) out.add("package" + advice + "\t" + at + "\t" + member);
                else if (!pkg(r.owner()).equals(pkg(cls)) && !isSubclass(cls, r.owner())) out.add("protected" + advice + "\t" + at + "\t" + member);
            }
        }
    }

    /** True for a @Patch class; adds a target line when what it patches is not there (exact names only, a pattern is not judged). */
    static boolean target(ClassModel m, String cls, TreeSet<String> out) throws Exception {
        var ann = m.findAttribute(Attributes.runtimeVisibleAnnotations());
        if (ann.isEmpty()) return false;
        for (var an : ann.get().annotations()) {
            if (!an.className().equalsString(PATCH)) continue;
            String c = null, me = null;
            for (var e : an.elements()) {
                if (!(e.value() instanceof AnnotationValue.OfString s)) continue;
                if (e.name().equalsString("className")) c = s.stringValue().replace('.', '/');
                if (e.name().equalsString("methodName")) me = s.stringValue();
            }
            if (c == null || me == null) return true;
            ClassModel t = model(c);
            String want = me;
            if (t == null) out.add("target\t" + cls + "\t" + c + "." + me);
            else if (!me.contains("*") && !me.startsWith("/") && t.methods().stream().noneMatch(x -> x.methodName().equalsString(want))) out.add("target\t" + cls + "\t" + c + "." + me);
            return true;
        }
        return false;
    }
}
